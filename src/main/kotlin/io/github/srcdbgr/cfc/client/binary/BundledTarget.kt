package io.github.srcdbgr.cfc.client.binary

/** The operating systems a cfc may be bundled for, as the bundle manifest names them. */
enum class OsFamily(val manifestName: String) {
    MACOS("macos"),
    WINDOWS("windows"),
    LINUX("linux"),
    ;

    companion object {
        /** From `os.name` of the JVM. */
        fun ofJvmName(osName: String): OsFamily? {
            val name = osName.lowercase()
            return when {
                name.startsWith("mac") -> MACOS
                name.startsWith("windows") -> WINDOWS
                name.startsWith("linux") -> LINUX
                else -> null
            }
        }
    }
}

/** The processors a cfc may be bundled for, as the bundle manifest names them. */
enum class CpuFamily(val manifestName: String, private val jvmNames: Set<String>) {
    ARM64("arm64", setOf("aarch64", "arm64")),
    X64("x64", setOf("x86_64", "amd64")),
    ;

    companion object {
        /** From `os.arch` of the JVM. */
        fun ofJvmName(osArch: String): CpuFamily? = entries.firstOrNull { osArch.lowercase() in it.jvmNames }
    }
}

/** The operating system and processor the IDE runs on, as the JVM names them (`os.name`, `os.arch`). */
data class HostPlatform(val osName: String, val osArch: String) {
    val os: OsFamily? get() = OsFamily.ofJvmName(osName)
    val cpu: CpuFamily? get() = CpuFamily.ofJvmName(osArch)

    companion object {
        fun current(): HostPlatform = HostPlatform(System.getProperty("os.name").orEmpty(), System.getProperty("os.arch").orEmpty())
    }
}

/**
 * A platform a cfc is bundled for. Which ones there are is not written down in the code: the
 * build pins them (`gradle/cfc-binaries.properties`) and tells the plugin in its [BundleManifest].
 *
 * @param triple the Rust target of the release archive, and the name of the folder the binary lies in (`bin/<triple>/`)
 */
data class BundledTarget(val triple: String, val os: OsFamily, val cpu: CpuFamily, val executableName: String)
