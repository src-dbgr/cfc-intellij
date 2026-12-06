package io.github.srcdbgr.cfc.client.binary

/** The operating system and processor the IDE runs on, as the JVM names them (`os.name`, `os.arch`). */
data class HostPlatform(val osName: String, val osArch: String) {
    companion object {
        fun current(): HostPlatform = HostPlatform(System.getProperty("os.name").orEmpty(), System.getProperty("os.arch").orEmpty())
    }
}

/**
 * The platforms a cfc is bundled for. [triple] is the Rust target of the release archive and the
 * name of the folder the binary lies in (`bin/<triple>/`).
 *
 * The Linux binary is the static one (musl): it runs on every x64 distribution, whatever its libc.
 */
enum class BundledTarget(val triple: String, val executableName: String) {
    MACOS_ARM64("aarch64-apple-darwin", "cfc"),
    MACOS_X64("x86_64-apple-darwin", "cfc"),
    WINDOWS_X64("x86_64-pc-windows-msvc", "cfc.exe"),
    LINUX_X64("x86_64-unknown-linux-musl", "cfc"),
    ;

    companion object {
        private val ARM64 = setOf("aarch64", "arm64")
        private val X64 = setOf("x86_64", "amd64")

        /** The target for a platform; `null` if none is bundled for it (Linux on arm64, Windows on arm64, …). */
        fun forPlatform(platform: HostPlatform): BundledTarget? {
            val os = platform.osName.lowercase()
            val arch = platform.osArch.lowercase()
            return when {
                os.startsWith("mac") && arch in ARM64 -> MACOS_ARM64
                os.startsWith("mac") && arch in X64 -> MACOS_X64
                os.startsWith("windows") && arch in X64 -> WINDOWS_X64
                os.startsWith("linux") && arch in X64 -> LINUX_X64
                else -> null
            }
        }
    }
}
