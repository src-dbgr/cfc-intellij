package io.github.srcdbgr.cfc.client.binary

import io.github.srcdbgr.cfc.client.model.CfcCapabilities
import io.github.srcdbgr.cfc.client.model.VersionInfo
import java.nio.file.Path

/** A cfc executable that was asked what it is and found usable. */
data class VerifiedBinary(val path: Path, val bundled: Boolean, val version: VersionInfo) {
    /** What this cfc can do; what the plugin asks of it follows from this and from nothing else. */
    val capabilities: CfcCapabilities get() = version.capabilities
}

/** Hands out the cfc executable to run; resolving and verifying it is its business. */
fun interface CfcBinaryProvider {
    /** @throws io.github.srcdbgr.cfc.client.model.CfcBinaryException if there is no usable cfc */
    suspend fun binary(): VerifiedBinary
}
