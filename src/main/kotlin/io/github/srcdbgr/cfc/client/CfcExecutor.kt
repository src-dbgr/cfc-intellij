package io.github.srcdbgr.cfc.client

import io.github.srcdbgr.cfc.client.args.CfcArguments
import io.github.srcdbgr.cfc.client.json.CfcJson
import io.github.srcdbgr.cfc.client.json.CfcOutput
import io.github.srcdbgr.cfc.client.model.CfcCommand
import io.github.srcdbgr.cfc.client.model.CfcException
import io.github.srcdbgr.cfc.client.model.CfcExitCodes
import io.github.srcdbgr.cfc.client.model.CfcFailedException
import io.github.srcdbgr.cfc.client.model.CfcProtocolException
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
 * the answer from [CfcJson]. It holds no state and knows no IDE, and it never works on the thread
 * of its caller.
 */
class CfcExecutor(private val runner: CfcProcessRunner) {
    /**
     * @param onProgress receives the events of `--progress` (`concat` and `plan`), on a background thread
     * @throws CfcException if cfc fails, cannot be started, or answers with what is not its schema
     * @throws kotlinx.coroutines.CancellationException if the caller is cancelled; the process has ended by then
     */
    suspend fun <R : Any> execute(
        executable: Path,
        command: CfcCommand<R>,
        onProgress: ((ProgressEvent) -> Unit)? = null,
    ): R = withContext(Dispatchers.Default) {
        // Building the arguments and above all reading the answer (a plan of a large project is megabytes
        // of JSON) is work: it is done here, off whatever thread the caller is on.
        val reportsProgress = command is CfcCommand.Concat || command is CfcCommand.Plan
        val invocation = CfcArguments.of(command, progress = reportsProgress && onProgress != null)
        val observer = object : ProcessObserver {
            override fun onStderrLine(line: String) {
                if (onProgress != null) CfcJson.parseProgressLine(line)?.let(onProgress)
            }

            override fun onKilled(pid: Long) {
                (command as? CfcCommand.Concat)?.let { OutputFileCleanup.afterKill(it.destination, pid) }
            }
        }
        decode(command, runner.run(executable, invocation, observer))
    }

    private fun <R : Any> decode(command: CfcCommand<R>, result: ProcessResult): R {
        val output = try {
            CfcJson.parseOutput(command, result.stdout)
        } catch (e: CfcProtocolException) {
            throw CfcProtocolException(describeUnreadable(result, e), e)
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

    private fun describeUnreadable(result: ProcessResult, cause: CfcProtocolException): String {
        val said = result.stderr.trim().lineSequence().lastOrNull { it.isNotBlank() }
        return buildString {
            append(cause.message).append(" (exit code ").append(result.exitCode).append(')')
            if (said != null) append(": ").append(said.take(MAX_QUOTED_STDERR))
        }
    }

    private companion object {
        const val MAX_QUOTED_STDERR = 500
    }
}
