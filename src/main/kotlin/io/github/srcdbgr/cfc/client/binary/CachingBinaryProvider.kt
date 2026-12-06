package io.github.srcdbgr.cfc.client.binary

import io.github.srcdbgr.cfc.client.CfcBinaryProvider
import io.github.srcdbgr.cfc.client.VerifiedBinary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime

/**
 * Resolves and verifies the cfc executable once and remembers the answer for as long as it holds:
 * until the path of the settings changes or the file itself does (another size or modification
 * time, as after an update of cfc). A failure is not remembered: the next call tries again, so
 * that a problem the user has fixed is gone without a restart.
 *
 * @param customPath reads the path of the settings at the time of a call
 */
class CachingBinaryProvider(
    private val resolver: CfcBinaryResolver,
    private val verifier: CfcBinaryVerifier,
    private val customPath: () -> String,
) : CfcBinaryProvider {
    private data class Fingerprint(val size: Long, val modified: FileTime)

    private class Entry(val customPath: String, val fingerprint: Fingerprint, val binary: VerifiedBinary)

    private val mutex = Mutex()
    private var cached: Entry? = null

    override suspend fun binary(): VerifiedBinary = mutex.withLock {
        val wanted = customPath().trim()
        withContext(Dispatchers.IO) {
            cached?.takeIf { it.customPath == wanted && fingerprint(it.binary.path) == it.fingerprint }?.binary
                ?: probe(wanted).also { binary -> cached = fingerprint(binary.path)?.let { Entry(wanted, it, binary) } }
        }
    }

    /** Resolves and verifies the executable for a path of the settings without remembering it: for checking a path that is not saved yet. */
    suspend fun probe(customPath: String): VerifiedBinary = withContext(Dispatchers.IO) {
        val resolved = resolver.resolve(customPath)
        VerifiedBinary(resolved.path, bundled = resolved.source == BinarySource.BUNDLED, version = verifier.verify(resolved.path))
    }

    private fun fingerprint(file: Path): Fingerprint? = try {
        Fingerprint(Files.size(file), Files.getLastModifiedTime(file))
    } catch (_: IOException) {
        null
    }
}
