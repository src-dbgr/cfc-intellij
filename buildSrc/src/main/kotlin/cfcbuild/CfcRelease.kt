package cfcbuild

import java.io.File
import java.util.Properties

/**
 * The cfc release the plugin bundles, as `gradle/cfc-binaries.properties` pins it: the version,
 * where its archives are downloaded from, and the SHA-256 every archive must have.
 */
data class CfcRelease(
    val version: String,
    val baseUrl: String,
    /** Rust target triple to the SHA-256 of its archive, in the order of the triples. */
    val checksums: Map<String, String>,
) {
    val targets: List<String> get() = checksums.keys.toList()

    companion object {
        private const val CHECKSUM_PREFIX = "sha256."
        private val SHA256 = Regex("[0-9a-f]{64}")

        fun load(file: File): CfcRelease {
            val properties = Properties().apply { file.inputStream().use(::load) }
            fun required(key: String): String =
                properties.getProperty(key)?.trim()?.takeIf { it.isNotEmpty() }
                    ?: error("${file.name}: '$key' is missing")

            val checksums = properties.stringPropertyNames()
                .filter { it.startsWith(CHECKSUM_PREFIX) }
                .sorted()
                .associate { key ->
                    val checksum = required(key)
                    require(SHA256.matches(checksum)) { "${file.name}: '$key' is not a SHA-256 in lower-case hex" }
                    key.removePrefix(CHECKSUM_PREFIX) to checksum
                }
            require(checksums.isNotEmpty()) { "${file.name}: no '$CHECKSUM_PREFIX<target>' entry" }
            return CfcRelease(required("version"), required("baseUrl").trimEnd('/'), checksums)
        }

        /** The name of the release archive of a target: a zip for Windows, a gzipped tar otherwise. */
        fun archiveName(version: String, target: String): String =
            "cfc-$version-$target." + if (isWindows(target)) "zip" else "tar.gz"

        /** The name of the executable inside the archive of a target. */
        fun executableName(target: String): String = if (isWindows(target)) "cfc.exe" else "cfc"

        private fun isWindows(target: String): Boolean = "windows" in target
    }
}

/** The Rust target triple of the machine the build runs on, as the release names it; `null` if cfc has no archive for it. */
fun hostCfcTarget(
    osName: String = System.getProperty("os.name"),
    osArch: String = System.getProperty("os.arch"),
): String? {
    val os = osName.lowercase()
    val arm64 = osArch.lowercase() in setOf("aarch64", "arm64")
    val x64 = osArch.lowercase() in setOf("x86_64", "amd64")
    return when {
        os.startsWith("mac") && arm64 -> "aarch64-apple-darwin"
        os.startsWith("mac") && x64 -> "x86_64-apple-darwin"
        os.startsWith("windows") && x64 -> "x86_64-pc-windows-msvc"
        os.startsWith("linux") && x64 -> "x86_64-unknown-linux-musl"
        else -> null
    }
}
