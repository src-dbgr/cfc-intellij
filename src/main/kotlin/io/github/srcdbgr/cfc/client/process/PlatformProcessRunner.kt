package io.github.srcdbgr.cfc.client.process

import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.process.KillableProcessHandler
import com.intellij.execution.process.ProcessEvent
import com.intellij.execution.process.ProcessListener
import com.intellij.execution.process.ProcessOutputTypes
import com.intellij.openapi.util.Key
import com.intellij.util.io.BaseOutputReader
import io.github.srcdbgr.cfc.client.args.CfcInvocation
import io.github.srcdbgr.cfc.client.model.CfcExitCodes
import io.github.srcdbgr.cfc.client.model.CfcProtocolException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.nio.file.Path
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Runs cfc with the process API of the IntelliJ Platform.
 *
 * [KillableProcessHandler] is what makes a cancellation graceful on every system: it interrupts
 * the process (SIGINT on Unix, Ctrl-C on Windows), which cfc answers by ending its run, removing
 * its temporary file and exiting with 130. Only a process that does not end within [gracePeriod]
 * is killed. If a cancelled process ended in any other way than with 130, the observer is told.
 */
class PlatformProcessRunner(private val gracePeriod: Duration = 10.seconds) : CfcProcessRunner {

    override suspend fun run(executable: Path, invocation: CfcInvocation, observer: ProcessObserver): ProcessResult =
        withContext(Dispatchers.IO) {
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

            val collector = OutputCollector(observer)
            handler.addProcessListener(collector)
            handler.startNotify()
            try {
                feedStdin(handler, invocation.stdin)
                collector.result.await()
            } catch (e: CancellationException) {
                withContext(NonCancellable) { stop(handler, collector, observer) }
                throw e
            }
        }

    /**
     * Writes the standard input and closes it; always closes, so that a cfc that reads standard
     * input never waits for one that does not come. A process that ended before it read its input
     * (a usage error) has closed the pipe: that is its business, its exit code tells the story.
     */
    private fun feedStdin(handler: KillableProcessHandler, stdin: ByteArray?) {
        try {
            handler.processInput.use { input -> if (stdin != null) input.write(stdin) }
        } catch (_: IOException) {
            // The process no longer reads; see above.
        }
    }

    private suspend fun stop(handler: CfcProcessHandler, collector: OutputCollector, observer: ProcessObserver) {
        val pid = handler.process.pid()
        handler.destroyProcess() // graceful where the platform can: an interrupt
        val ended = withTimeoutOrNull(gracePeriod) { collector.result.await() } ?: run {
            handler.killProcess()
            collector.result.await()
        }
        // Whoever ended it (this timeout, or a platform that could not interrupt and killed instead):
        // only the exit code of a clean cancellation says that cfc tidied up.
        if (ended.exitCode != CfcExitCodes.CANCELLED) observer.onKilled(pid)
    }

    private class CfcProcessHandler(commandLine: GeneralCommandLine) : KillableProcessHandler(commandLine) {
        init {
            setShouldKillProcessSoftly(true)
        }

        // cfc writes its result once and its progress now and then: block on the pipes instead of polling them.
        override fun readerOptions(): BaseOutputReader.Options = BaseOutputReader.Options.forMostlySilentProcess()
    }

    private class OutputCollector(private val observer: ProcessObserver) : ProcessListener {
        val result = CompletableDeferred<ProcessResult>()
        private val stdout = StringBuilder()
        private val stderr = StringBuilder()
        private val stderrLines = LineSplitter(observer::onStderrLine)

        // The handler reports standard output and standard error from two threads.
        override fun onTextAvailable(event: ProcessEvent, outputType: Key<*>) {
            when {
                ProcessOutputTypes.STDOUT == outputType -> synchronized(stdout) { stdout.append(event.text) }
                ProcessOutputTypes.STDERR == outputType -> synchronized(stderr) {
                    if (stderr.length < MAX_KEPT_STDERR) stderr.append(event.text)
                    stderrLines.append(event.text)
                }
            }
        }

        override fun processTerminated(event: ProcessEvent) {
            val error = synchronized(stderr) {
                stderrLines.finish()
                stderr.toString()
            }
            result.complete(ProcessResult(event.exitCode, synchronized(stdout) { stdout.toString() }, error))
        }
    }

    private companion object {
        /** Standard error is kept for a failure message only; the observer still sees every line. */
        const val MAX_KEPT_STDERR = 64 * 1024
    }
}
