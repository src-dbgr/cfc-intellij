package io.github.srcdbgr.cfc.client

import io.github.srcdbgr.cfc.client.model.CfcCommand
import io.github.srcdbgr.cfc.client.model.CfcOptions
import io.github.srcdbgr.cfc.client.model.ConcatResult
import io.github.srcdbgr.cfc.client.model.PlanResult
import io.github.srcdbgr.cfc.client.model.ProgressEvent
import io.github.srcdbgr.cfc.client.model.TokensResult
import io.github.srcdbgr.cfc.client.model.VersionInfo
import java.nio.file.Path

/** A cfc executable that was asked what it is and found usable. */
data class VerifiedBinary(val path: Path, val bundled: Boolean, val version: VersionInfo)

/** Hands out the cfc executable to run; resolving and verifying it is its business. */
fun interface CfcBinaryProvider {
    /** @throws io.github.srcdbgr.cfc.client.model.CfcBinaryException if there is no usable cfc */
    suspend fun binary(): VerifiedBinary
}

/**
 * The cfc client: the commands of cfc as suspending functions with typed arguments, results and
 * failures. Everything the plugin wants of cfc goes through here.
 *
 * Failures are [io.github.srcdbgr.cfc.client.model.CfcException]s. Cancelling the calling
 * coroutine cancels the run cleanly (see [io.github.srcdbgr.cfc.client.process.CfcProcessRunner]).
 */
class CfcClient(private val binaries: CfcBinaryProvider, private val executor: CfcExecutor) {
    suspend fun concat(command: CfcCommand.Concat, onProgress: ((ProgressEvent) -> Unit)? = null): ConcatResult =
        executor.execute(binaries.binary().path, command, onProgress)

    suspend fun plan(options: CfcOptions, onProgress: ((ProgressEvent) -> Unit)? = null): PlanResult =
        executor.execute(binaries.binary().path, CfcCommand.Plan(options), onProgress)

    suspend fun tokens(file: Path): TokensResult = executor.execute(binaries.binary().path, CfcCommand.Tokens(file))

    /** What the cfc in use is; it was asked when it was verified. */
    suspend fun version(): VersionInfo = binaries.binary().version
}
