package io.github.srcdbgr.cfc.client.process

import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.process.KillableProcessHandler
import com.intellij.execution.process.ProcessEvent
import com.intellij.execution.process.ProcessListener
import com.intellij.execution.process.ProcessOutputTypes
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.SystemInfo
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
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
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
 * **Ending a process** (the caller was cancelled, or the output is not what was expected) asks it
 * to end the way cfc cancels cleanly, waits [gracePeriod], kills it, and waits [killPeriod]; no
 * wait is without a limit, and none is for more than the process itself. cfc answers the request by ending its run, removing its temporary file
 * and exiting with 130; if a process that was made to end exited in another way, the observer is
 * told, and so it is if the process had died by itself before it could be asked: in both cases it
 * cannot have tidied up. The request is made without touching the standard input of the process (see [stop]):
 *
 * - on Unix it is SIGTERM, sent to the process itself (and to what it started, if anything);
 * - on Windows it is what [KillableProcessHandler] can do: Ctrl-C if the platform can deliver one
 *   to the process, else the process is ended outright.
 *
 * **A process has ended when it has exited**, not when its output has: the two differ where it
 * started another that outlives it and holds its pipes open (cfc starts none; a script that stands
 * in for it may). The handler reports the end only when the output has ended too, which is what a
 * run waits for, so that what the process wrote last to standard error is there. Once the process
 * has exited, that wait is [drainPeriod] and no more: what it wrote is in the pipes already, and
 * only what somebody else may still write is not waited for.
 *
 * **Standard output** is not collected: the handler reads it, and what it reads goes through a
 * bounded pipe ([ChunkPipe]) to whoever knows what it holds, as a stream. (It is the handler that
 * reads, not this class: the handler closes the streams of a process when it has ended.)
 *
 * **A cancellation that comes as cfc finishes** is still a cancellation for the caller: a coroutine
 * that was cancelled cannot be handed a result (returning one from here would be turned into the
 * `CancellationException` again where the caller resumes). What cfc completed stays completed: a
 * process that exited with 0 has written its whole output file, and nothing is removed.
 */
class PlatformProcessRunner(
    private val gracePeriod: Duration = 10.seconds,
    private val killPeriod: Duration = 5.seconds,
    private val drainPeriod: Duration = 2.seconds,
) : CfcProcessRunner {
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

        // The blocking reads and writes of the pipes of this run. They are no children of the caller, which is
        // not to wait for a pipe of a process that cannot be ended; they end when the process does, and the
        // scope ends with the run.
        val pipes = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val output = CompletableDeferred<Result<T>>()
        // The exit of the process itself. (Not the future of the JDK awaited directly: a wait that runs out
        // would cancel it, and the next wait would have nothing to wait for.)
        val exited = CompletableDeferred<Int>()
        handler.process.onExit().thenAccept { exited.complete(it.exitValue()) }
        pipes.launch { feedStdin(handler, invocation.stdin) }
        pipes.launch {
            output.complete(runCatching { readStdout(stdout.reader) })
            // What follows what was read (the line end after the JSON; anything, after a failure) is passed over.
            stdout.discard()
        }
        try {
            val read = output.await()
            // Output that is not what was expected: nobody is going to read the rest, so the process is not let run
            // on. And a process whose output was read is given a moment to end, not for ever.
            val exitCode = (if (read.isSuccess) awaitEnd(watcher, exited) else null)
                ?: stop(handler, exited, stdout, observer)
                ?: throw CfcProtocolException("$executable did not end, also not after it was killed")
            ProcessResult(exitCode, read, watcher.stderr())
        } catch (e: CancellationException) {
            withContext(NonCancellable) { stop(handler, exited, stdout, observer) }
            throw e
        } finally {
            // The run is over: what a process that outlives it still writes is nobody's any more.
            handler.removeProcessListener(watcher)
            pipes.cancel()
        }
    }

    /**
     * Waits for a process that was not asked to end: for the handler to report its end, which
     * comes when its output has ended too, or for its exit. After the exit the output is given
     * [drainPeriod] to end, and then the exit is the end.
     *
     * @return the exit code, or `null` if the process has not exited within [gracePeriod]
     */
    private suspend fun awaitEnd(watcher: ProcessWatcher, exited: CompletableDeferred<Int>): Int? = withTimeoutOrNull(gracePeriod) {
        val reported = select<Int?> {
            watcher.exitCode.onAwait { it }
            exited.onAwait { null }
        }
        reported ?: withTimeoutOrNull(drainPeriod) { watcher.exitCode.await() } ?: exited.await()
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

    /**
     * Ends the process: asks it to, waits, kills it if it does not, and tells the observer if it
     * could not tidy up.
     *
     * Nothing here touches the standard input of the process. A write of the selection may be
     * blocked in it (a process that does not read), and closing or flushing a stream waits for the
     * lock that write holds: the request to end would never be made. So the stream is left to its
     * writer, which fails and ends as soon as the process is gone, and the process is signalled
     * directly. (`ProcessHandler.destroyProcess` flushes the stream first, which is why it is not
     * used.)
     *
     * What is waited for is the exit of the process, not the end of its output (see the class).
     * A process that had exited already is not signalled, and is told of to the observer like one
     * that was killed: it did not complete and was not cancelled, so it tidied up nothing.
     *
     * @return the exit code, or `null` if the process did not end even after it was killed
     */
    private suspend fun stop(handler: CfcProcessHandler, exited: CompletableDeferred<Int>, stdout: ChunkPipe, observer: ProcessObserver): Int? {
        val process = handler.process
        val pid = process.pid()
        stdout.discard() // whatever it still writes is not waited for by anybody
        if (process.isAlive) handler.askToEnd()
        val exitCode = withTimeoutOrNull(gracePeriod) { exited.await() } ?: run {
            // With its descendants: they are not to run on when the process they belong to was killed.
            process.toHandle().descendants().forEach(ProcessHandle::destroyForcibly)
            process.toHandle().destroyForcibly()
            withTimeoutOrNull(killPeriod) { exited.await() }
        }
        when (exitCode) {
            null -> LOG.warn("cfc (pid $pid) did not end within $killPeriod after it was killed; no longer waiting for it")
            // It tidied up (cancelled cleanly), or it was done before it was asked to end: nothing is left behind.
            CfcExitCodes.CANCELLED, CfcExitCodes.SUCCESS -> Unit
            // Killed, or dead before it could be asked: either way it removed nothing.
            else -> observer.onLeftUntidy(pid)
        }
        return exitCode
    }

    private class CfcProcessHandler(commandLine: GeneralCommandLine) : KillableProcessHandler(commandLine) {
        init {
            setShouldKillProcessSoftly(true)
        }

        /**
         * Asks the process to end, without waiting and without its standard input (see [stop]).
         *
         * On Unix the JDK sends SIGTERM to the process, which cfc answers as it answers an interrupt.
         * On Windows the JDK could only end the process outright, so the handler is asked: it sends
         * Ctrl-C if the platform can deliver one, and ends the process if it cannot.
         */
        fun askToEnd() {
            if (SystemInfo.isWindows) {
                doDestroyProcess()
            } else {
                // cfc starts no process; a script that stands in for it may, and a shell does not pass the signal on.
                process.toHandle().descendants().forEach(ProcessHandle::destroy)
                process.toHandle().destroy()
            }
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
