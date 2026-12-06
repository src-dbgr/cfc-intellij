package io.github.srcdbgr.cfc.client.process

import io.github.srcdbgr.cfc.client.args.CfcInvocation
import java.nio.file.Path

/** What a finished process left: its exit code and its standard output and error, as text. */
data class ProcessResult(val exitCode: Int, val stdout: String, val stderr: String)

/** Follows a process while it runs. Called on a background thread, in the order of the events. */
interface ProcessObserver {
    /** A complete line of standard error, without its line end. */
    fun onStderrLine(line: String) {}

    /**
     * The run was cancelled and the process did not end the way a cancelled cfc does (exit code
     * 130): it was killed, or ended on its own. A killed process could not tidy up after itself.
     */
    fun onKilled(pid: Long) {}

    companion object {
        val NONE: ProcessObserver = object : ProcessObserver {}
    }
}

/**
 * Runs cfc as a process. The seam between the client and the operating system: the client is
 * tested against a fake, the real one is [PlatformProcessRunner].
 */
fun interface CfcProcessRunner {
    /**
     * Runs [executable] with [invocation] and suspends until the process has ended.
     *
     * Cancelling the caller asks the process to end the way cfc cancels cleanly (an interrupt, not
     * a kill) and still waits for it, so that when the `CancellationException` reaches the caller
     * the process is gone and has removed its temporary file.
     *
     * @throws io.github.srcdbgr.cfc.client.model.CfcProtocolException if the process cannot be started
     */
    suspend fun run(executable: Path, invocation: CfcInvocation, observer: ProcessObserver): ProcessResult
}
