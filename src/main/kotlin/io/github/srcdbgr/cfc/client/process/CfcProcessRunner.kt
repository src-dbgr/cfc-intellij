package io.github.srcdbgr.cfc.client.process

import io.github.srcdbgr.cfc.client.args.CfcInvocation
import java.io.Reader
import java.nio.file.Path

/**
 * What a finished process left: its exit code, what was made of its standard output (or why
 * nothing could be made of it), and the end of its standard error, as text.
 */
class ProcessResult<T>(val exitCode: Int, val output: Result<T>, val stderr: String)

/** Follows a process while it runs. Called on a background thread, in the order of the events. */
interface ProcessObserver {
    /** A complete line of standard error, without its line end. */
    fun onStderrLine(line: String) {}

    /**
     * The process cannot have tidied up after itself. Its run was to be ended before it was done (the
     * caller was cancelled, or its output was not what was expected), and it neither ended the way a
     * cancelled cfc does (exit code 130) nor completed (0): it was killed, or it had died by itself
     * before it could be asked. Whoever knows what it may have left behind removes it.
     */
    fun onLeftUntidy(pid: Long) {}

    companion object {
        val NONE: ProcessObserver = object : ProcessObserver {}
    }
}

/**
 * Runs cfc as a process. The seam between the client and the operating system: the client is
 * tested against a fake, the real one is [PlatformProcessRunner].
 */
interface CfcProcessRunner {
    /**
     * Runs [executable] with [invocation] and suspends until the process has ended.
     *
     * Standard output is not collected: [readStdout] is handed the stream while the process runs
     * and reads from it what it needs, on a background thread, blocking. If it throws, the process
     * is ended and the failure is in the result.
     *
     * Cancelling the caller asks the process to end the way cfc cancels cleanly (a signal to end, not
     * a kill) and still waits for it, so that when the `CancellationException` reaches the caller
     * the process is gone and has removed its temporary file.
     *
     * @throws io.github.srcdbgr.cfc.client.model.CfcProtocolException if the process cannot be started
     */
    suspend fun <T> run(executable: Path, invocation: CfcInvocation, observer: ProcessObserver, readStdout: (Reader) -> T): ProcessResult<T>
}
