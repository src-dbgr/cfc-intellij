package io.github.srcdbgr.cfc.client.process

import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.process.KillableProcessHandler
import com.intellij.execution.process.ProcessEvent
import com.intellij.execution.process.ProcessListener
import com.intellij.execution.process.ProcessOutputTypes
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.util.Key
import com.intellij.util.io.BaseOutputReader
import io.github.srcdbgr.cfc.client.args.CfcInvocation
import io.github.srcdbgr.cfc.client.model.CfcExitCodes
import io.github.srcdbgr.cfc.client.model.CfcProtocolException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.io.Reader
import java.nio.file.Path
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Runs cfc with the process API of the IntelliJ Platform.
 *
 * [KillableProcessHandler] is what makes a cancellation graceful where the platform can: it
 * interrupts the process (SIGINT on Unix; on Windows Ctrl-C, if the platform can deliver one to the
 * process, else it ends the process outright), which cfc answers by ending its run, removing its
 * temporary file and exiting with 130. A process that does not end within [gracePeriod] is killed.
 * If a process that was made to end did not exit with 130, the observer is told.
 *
 * Standard output is not collected: the handler reads it, and what it reads goes through a bounded
 * pipe ([ChunkPipe]) to whoever knows what it holds, as a stream. (It is the handler that reads,
 * not this class: the handler closes the streams of a process when it has ended.)
 */
class PlatformProcessRunner(
    private val gracePeriod: Duration = 10.seconds,
    private val killPeriod: Duration = 5.seconds,
) : CfcProcessRunner {
    /**
     * The blocking reads and writes of the pipes. They are no children of a caller: a caller is not
     * to wait for a pipe of a process that cannot be ended. They end when the process does.
     */
    private val pipes = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override suspend fun <T> run(
        executable: Path,
        invocation: CfcInvocation,
        observer: ProcessObserver,
        readStdout: (Reader) -> T,
    ): ProcessResult<T> = withContext(Dispatchers.IO) {
        // The environment is the one of the user's terminal (the default of GeneralCommandLine), so that
        // cfc finds the global gitignore where git finds it.
        val commandLine = GeneralCommandLine(listOf(executable.toString()) + invocation.arguments)
            .withCharset(Charsets.UTF_8)
            .withWorkingDirectory(executable.parent)
        val handler = try {
            CfcProcessHandler(commandLine)
        } catch (e: ExecutionException) {
            throw CfcProtocolException("Cannot start $executable: ${e.message}", e)
        }
        val stdout = ChunkPipe()
        val watcher = ProcessWatcher(observer, stdout)
        handler.addProcessListener(watcher)
        handler.startNotify()

        val output = CompletableDeferred<Result<T>>()
        pipes.launch { feedStdin(handler, invocation.stdin) }
        pipes.launch {
            output.complete(runCatching { readStdout(stdout.reader) })
            // What follows what was read (the line end after the JSON; anything, after a failure) is passed over.
            stdout.discard()
        }
        try {
            val read = output.await()
            // Output that is not what was expected: nobody is going to read the rest, so the process is not let run on.
            if (read.isFailure) stop(handler, watcher, observer)
            ProcessResult(watcher.exitCode.await(), read, watcher.stderr())
        } catch (e: CancellationException) {
            withContext(NonCancellable) { stop(handler, watcher, observer) }
            throw e
        }
    }

    /**
     * Writes the standard input and closes it; always closes, so that a cfc that reads standard
     * input never waits for one that does not come. A process that ended before it read its input
     * (a usage error, a cancellation) has closed the pipe: that is its business, its exit code
     * tells the story.
     */
    private fun feedStdin(handler: KillableProcessHandler, stdin: ByteArray?) {
        try {
            handler.processInput.use { input -> if (stdin != null) input.write(stdin) }
        } catch (_: IOException) {
            // The process no longer reads; see above.
        }
    }

    /** Ends the process: asks it to, waits, kills it if it does not, and tells the observer if it could not tidy up. */
    private suspend fun stop(handler: CfcProcessHandler, watcher: ProcessWatcher, observer: ProcessObserver) {
        val pid = handler.process.pid()
        try {
            handler.processInput.close() // a write of the selection that is still under way ends
        } catch (_: IOException) {
            // Closed already.
        }
        handler.destroyProcess() // graceful where the platform can: an interrupt
        val exitCode = withTimeoutOrNull(gracePeriod) { watcher.exitCode.await() } ?: run {
            handler.killProcess()
            withTimeoutOrNull(killPeriod) { watcher.exitCode.await() }
        }
        when (exitCode) {
            null -> LOG.warn("cfc (pid $pid) did not end within $killPeriod after it was killed; no longer waiting for it")
            // It tidied up (cancelled cleanly), or it was done before it was asked to end: nothing is left behind.
            CfcExitCodes.CANCELLED, CfcExitCodes.SUCCESS -> Unit
            else -> observer.onKilled(pid)
        }
    }

    private class CfcProcessHandler(commandLine: GeneralCommandLine) : KillableProcessHandler(commandLine) {
        init {
            setShouldKillProcessSoftly(true)
        }

        // cfc writes its progress now and then, and its result once: block on the pipes instead of polling them.
        override fun readerOptions(): BaseOutputReader.Options = BaseOutputReader.Options.forMostlySilentProcess()
    }

    /** Hears of the end of the process and of what it writes: standard output goes on into the pipe, standard error to the observer. */
    private class ProcessWatcher(observer: ProcessObserver, private val stdout: ChunkPipe) : ProcessListener {
        val exitCode = CompletableDeferred<Int>()
        private val kept = StringBuilder()
        private val lines = LineSplitter(onLine = observer::onStderrLine)

        override fun onTextAvailable(event: ProcessEvent, outputType: Key<*>) {
            if (ProcessOutputTypes.STDOUT == outputType) return stdout.write(event.text)
            if (ProcessOutputTypes.STDERR != outputType) return
            synchronized(kept) {
                if (kept.length < MAX_KEPT_STDERR) kept.append(event.text, 0, minOf(event.text.length, MAX_KEPT_STDERR - kept.length))
                lines.append(event.text)
            }
        }

        override fun processTerminated(event: ProcessEvent) {
            synchronized(kept) { lines.finish() }
            stdout.end()
            exitCode.complete(event.exitCode)
        }

        fun stderr(): String = synchronized(kept) { kept.toString() }
    }

    private companion object {
        val LOG = logger<PlatformProcessRunner>()

        /** Standard error is kept for a failure message only; the observer still sees every line. */
        const val MAX_KEPT_STDERR = 64 * 1024
    }
}
