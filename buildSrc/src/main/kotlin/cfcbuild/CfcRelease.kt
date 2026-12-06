package cfcbuild

import java.io.File
import java.io.Serializable
import java.util.Properties

/** A platform cfc is bundled for, as `gradle/cfc-binaries.properties` describes it. */
data class CfcTarget(
    /** The Rust target triple of the release archive. */
    val triple: String,
    /** `macos`, `windows` or `linux`. */
    val os: String,
    /** `arm64` or `x64`. */
    val cpu: String,
    /** The SHA-256 the archive must have. */
    val sha256: String,
) : Serializable {
    /** The name of the executable inside the archive. */
    val executableName: String get() = if (os == WINDOWS) "cfc.exe" else "cfc"

    /** The name of the release archive: a zip for Windows, a gzipped tar otherwise. */
    fun archiveName(version: String): String = "cfc-$version-$triple." + if (os == WINDOWS) "zip" else "tar.gz"

    /** The line of the bundle manifest the plugin reads: `<os>,<cpu>,<executable>`. */
    val manifestValue: String get() = "$os,$cpu,$executableName"

    companion object {
        private const val WINDOWS = "windows"
        val SYSTEMS = setOf("macos", WINDOWS, "linux")
        val PROCESSORS = setOf("arm64", "x64")
    }
}

/**
 * The cfc release the plugin bundles, as `gradle/cfc-binaries.properties` pins it: the version,
 * where its archives are downloaded from, and the targets with the SHA-256 of each archive.
 */
data class CfcRelease(val version: String, val baseUrl: String, val targets: List<CfcTarget>) {
    companion object {
        private const val TARGET_PREFIX = "target."
        private val SHA256 = Regex("[0-9a-f]{64}")

        fun load(file: File): CfcRelease {
            val properties = Properties().apply { file.inputStream().use(::load) }
            fun required(key: String): String =
                properties.getProperty(key)?.trim()?.takeIf { it.isNotEmpty() }
                    ?: error("${file.name}: '$key' is missing")

            val targets = properties.stringPropertyNames().filter { it.startsWith(TARGET_PREFIX) }.sorted().map { key ->
                val parts = required(key).split(Regex("\\s+"))
                require(parts.size == 3) { "${file.name}: '$key' is not '<os> <cpu> <sha256>'" }
                val (os, cpu, sha256) = parts
                require(os in CfcTarget.SYSTEMS) { "${file.name}: '$key' names the unknown system '$os'" }
                require(cpu in CfcTarget.PROCESSORS) { "${file.name}: '$key' names the unknown processor '$cpu'" }
                require(SHA256.matches(sha256)) { "${file.name}: the checksum of '$key' is not a SHA-256 in lower-case hex" }
                CfcTarget(key.removePrefix(TARGET_PREFIX), os, cpu, sha256)
            }
            require(targets.isNotEmpty()) { "${file.name}: no '$TARGET_PREFIX<triple>' entry" }
            return CfcRelease(required("version"), required("baseUrl").trimEnd('/'), targets)
        }
    }
}
