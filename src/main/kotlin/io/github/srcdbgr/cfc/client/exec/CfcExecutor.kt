package io.github.srcdbgr.cfc.client.exec

import io.github.srcdbgr.cfc.client.args.CfcArguments
import io.github.srcdbgr.cfc.client.json.CfcJson
import io.github.srcdbgr.cfc.client.json.CfcOutput
import io.github.srcdbgr.cfc.client.json.OutputLimits
import io.github.srcdbgr.cfc.client.model.CfcCommand
import io.github.srcdbgr.cfc.client.model.CfcException
import io.github.srcdbgr.cfc.client.model.CfcExitCodes
import io.github.srcdbgr.cfc.client.model.CfcFailedException
import io.github.srcdbgr.cfc.client.model.CfcProtocolException
import io.github.srcdbgr.cfc.client.model.ConcatDestination
import io.github.srcdbgr.cfc.client.model.FileFilter
import io.github.srcdbgr.cfc.client.model.ProgressEvent
import io.github.srcdbgr.cfc.client.process.CfcProcessRunner
import io.github.srcdbgr.cfc.client.process.ProcessObserver
import io.github.srcdbgr.cfc.client.process.ProcessResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.file.Path

/**
 * Runs one command of cfc on a given executable and turns what comes back into the typed result
 * or the typed failure: arguments from [CfcArguments], the process from the [CfcProcessRunner],
 * the answer from [CfcJson], read as a stream while the process writes it. It holds no state and
 * knows no IDE, and it never works on the thread of its caller.
 */
class CfcExecutor(private val runner: CfcProcessRunner) {
    /**
     * @param keep which of the listed files the result holds
     * @param onProgress receives the events of `--progress` (`concat` and `plan`), on a background thread
     * @throws CfcException if cfc fails, cannot be started, or answers with what is not its schema
     * @throws kotlinx.coroutines.CancellationException if the caller is cancelled; the process has ended by then
     */
    suspend fun <R : Any> execute(
        executable: Path,
        command: CfcCommand<R>,
        keep: FileFilter = FileFilter { true },
        onProgress: ((ProgressEvent) -> Unit)? = null,
    ): R = withContext(Dispatchers.Default) {
        val bounded = bounded(command)
        val reportsProgress = bounded is CfcCommand.Concat || bounded is CfcCommand.Plan
        val invocation = CfcArguments.of(bounded, progress = reportsProgress && onProgress != null)
        val observer = object : ProcessObserver {
            override fun onStderrLine(line: String) {
                if (onProgress != null) CfcJson.parseProgressLine(line)?.let(onProgress)
            }

            override fun onLeftUntidy(pid: Long) {
                (bounded as? CfcCommand.Concat)?.let { OutputFileCleanup.removeLeftovers(it.destination, pid) }
            }
        }
        val limits = outputLimits(bounded)
        decode(runner.run(executable, invocation, observer) { stdout -> CfcJson.readOutput(bounded, stdout, keep, limits) })
    }

    private fun <R : Any> decode(result: ProcessResult<CfcOutput<R>>): R {
        val output = result.output.getOrElse { failure ->
            throw when (failure) {
                is CfcProtocolException -> CfcProtocolException(describeUnreadable(result, failure), failure)
                is CfcException -> failure
                else -> CfcProtocolException(describeUnreadable(result, failure), failure)
            }
        }
        return when (output) {
            is CfcOutput.Failure -> throw CfcFailedException(output.error, result.exitCode)
            is CfcOutput.Success ->
                if (result.exitCode == CfcExitCodes.SUCCESS) {
                    output.result
                } else {
                    throw CfcProtocolException("cfc ended with exit code ${result.exitCode} and reported no error")
                }
        }
    }

    private fun describeUnreadable(result: ProcessResult<*>, cause: Throwable): String {
        val said = result.stderr.trim().lineSequence().lastOrNull { it.isNotBlank() }
        return buildString {
            append(cause.message ?: cause.javaClass.simpleName).append(" (exit code ").append(result.exitCode).append(')')
            if (said != null) append(": ").append(said.take(MAX_QUOTED_STDERR))
        }
    }

    companion object {
        private const val MAX_QUOTED_STDERR = 500

        /** The answer of `version` is a few hundred characters. */
        const val MAX_VERSION_OUTPUT: Long = 64L * 1024

        /**
         * The largest document that is ever held in memory ([ConcatDestination.InResult]), in bytes:
         * a run that asks for more is refused before it starts.
         */
        const val MAX_DOCUMENT_BYTES: Long = 32L * 1024 * 1024

        /**
         * A command that hands the document over in memory never asks for more than
         * [MAX_DOCUMENT_BYTES], whatever its caller allows: cfc then refuses a larger one itself.
         */
        @Suppress("UNCHECKED_CAST") // a Concat stays a Concat
        internal fun <R : Any> bounded(command: CfcCommand<R>): CfcCommand<R> =
            if (command is CfcCommand.Concat && command.destination == ConcatDestination.InResult) {
                command.copy(maxOutputBytes = minOf(command.maxOutputBytes ?: MAX_DOCUMENT_BYTES, MAX_DOCUMENT_BYTES)) as CfcCommand<R>
            } else {
                command
            }

        /**
         * How much of an output is read. The answer of `version` is small as a whole. The other
         * outputs are lists of files, which are read one at a time and held only as far as the
         * caller keeps them; only a document is bounded, by what the run allowed it to be (a
         * character of it takes up to six in JSON).
         */
        internal fun outputLimits(command: CfcCommand<*>): OutputLimits = when (command) {
            CfcCommand.Version -> OutputLimits(total = MAX_VERSION_OUTPUT)
            is CfcCommand.Concat -> OutputLimits(document = command.maxOutputBytes?.let { 6 * it + MAX_VERSION_OUTPUT })
            is CfcCommand.Plan -> OutputLimits.NONE
        }
    }
}
