package io.github.srcdbgr.cfc.client

import io.github.srcdbgr.cfc.client.binary.CfcBinaryProvider
import io.github.srcdbgr.cfc.client.exec.CfcExecutor
import io.github.srcdbgr.cfc.client.model.CfcCapabilities
import io.github.srcdbgr.cfc.client.model.CfcCommand
import io.github.srcdbgr.cfc.client.model.CfcOptions
import io.github.srcdbgr.cfc.client.model.ConcatResult
import io.github.srcdbgr.cfc.client.model.FileFilter
import io.github.srcdbgr.cfc.client.model.PlanResult
import io.github.srcdbgr.cfc.client.model.ProgressEvent
import io.github.srcdbgr.cfc.client.model.VersionInfo

/**
 * The cfc client: the commands of cfc as suspending functions with typed arguments, results and
 * failures, on the executable that was resolved and verified. Everything the plugin wants of cfc
 * goes through here.
 *
 * Failures are [io.github.srcdbgr.cfc.client.model.CfcException]s. Cancelling the calling
 * coroutine cancels the run cleanly (see [io.github.srcdbgr.cfc.client.process.CfcProcessRunner]).
 */
class CfcClient(private val binaries: CfcBinaryProvider, private val executor: CfcExecutor) {
    /** What the cfc in use can do: what a caller may ask of it. Asked of the executable once; see [CfcBinaryProvider]. */
    suspend fun capabilities(): CfcCapabilities = binaries.binary().capabilities

    /** What the cfc in use says of itself: its version, and with it what it can do. Asked of the executable once, like [capabilities]. */
    suspend fun version(): VersionInfo = binaries.binary().version

    /** @param keep which of the listed files the result holds */
    suspend fun concat(command: CfcCommand.Concat, keep: FileFilter, onProgress: ((ProgressEvent) -> Unit)? = null): ConcatResult =
        executor.execute(binaries.binary().path, command, keep, onProgress)

    /** @param keep which of the listed files the result holds */
    suspend fun plan(options: CfcOptions, keep: FileFilter, onProgress: ((ProgressEvent) -> Unit)? = null): PlanResult =
        executor.execute(binaries.binary().path, CfcCommand.Plan(options), keep, onProgress)
}
