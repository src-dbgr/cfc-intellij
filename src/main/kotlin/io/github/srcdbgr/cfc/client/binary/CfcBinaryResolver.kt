package io.github.srcdbgr.cfc.client.binary

import io.github.srcdbgr.cfc.client.model.BinaryProblem
import io.github.srcdbgr.cfc.client.model.CfcBinaryException
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path

/** Where a cfc executable comes from. */
enum class BinarySource { CUSTOM, BUNDLED }

data class ResolvedBinary(val path: Path, val source: BinarySource)

/**
 * Decides which cfc executable is run: the one the settings name, or, if they name none, the one
 * bundled for this platform. It does not run it; whether it is a cfc this plugin can talk to is
 * the question of [CfcBinaryVerifier].
 */
class CfcBinaryResolver(
    private val platform: HostPlatform,
    private val manifest: BundleManifest,
    private val installer: BundledBinaryInstaller,
) {
    /**
     * @param customPath the path of the settings; blank means the bundled binary
     * @throws CfcBinaryException with the [BinaryProblem] that says why there is none
     */
    fun resolve(customPath: String?): ResolvedBinary {
        val custom = customPath?.trim().orEmpty()
        return if (custom.isEmpty()) bundled() else custom(custom)
    }

    private fun custom(text: String): ResolvedBinary {
        val path = try {
            Path.of(text)
        } catch (_: InvalidPathException) {
            throw CfcBinaryException(BinaryProblem.CustomNotFound(text))
        }
        if (!Files.isRegularFile(path)) throw CfcBinaryException(BinaryProblem.CustomNotFound(text))
        if (!Files.isExecutable(path)) throw CfcBinaryException(BinaryProblem.CustomNotExecutable(text))
        return ResolvedBinary(path.toAbsolutePath(), BinarySource.CUSTOM)
    }

    private fun bundled(): ResolvedBinary {
        val target = manifest.targetFor(platform)
            ?: throw CfcBinaryException(BinaryProblem.UnsupportedPlatform(platform.osName, platform.osArch))
        return ResolvedBinary(installer.install(target), BinarySource.BUNDLED)
    }
}
