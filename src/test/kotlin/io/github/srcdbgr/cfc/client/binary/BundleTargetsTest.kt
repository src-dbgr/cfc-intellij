package io.github.srcdbgr.cfc.client.binary

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.util.Properties

/** Which bundled binary a platform gets, over a manifest as the build writes it. */
class BundleTargetsTest {
    private val manifest = BundleManifest.parse(
        Properties().apply {
            setProperty("version", "9.9.9")
            setProperty("target.aarch64-apple-darwin", "macos,arm64,cfc")
            setProperty("target.x86_64-apple-darwin", "macos,x64,cfc")
            setProperty("target.x86_64-pc-windows-msvc", "windows,x64,cfc.exe")
            setProperty("target.x86_64-unknown-linux-musl", "linux,x64,cfc")
        },
    )

    private fun triple(osName: String, osArch: String) = manifest.targetFor(HostPlatform(osName, osArch))?.triple

    @Test
    fun `the manifest is read as the build writes it`() {
        assertEquals("9.9.9", manifest.cfcVersion)
        assertEquals(
            BundledTarget("x86_64-pc-windows-msvc", OsFamily.WINDOWS, CpuFamily.X64, "cfc.exe"),
            manifest.targets.single { it.os == OsFamily.WINDOWS },
        )
        assertEquals(4, manifest.targets.size)
    }

    @Test
    fun `macOS on Apple silicon and on Intel`() {
        assertEquals("aarch64-apple-darwin", triple("Mac OS X", "aarch64"))
        assertEquals("x86_64-apple-darwin", triple("Mac OS X", "x86_64"))
        assertEquals("x86_64-apple-darwin", triple("Mac OS X", "amd64"))
    }

    @Test
    fun `Windows on x64, whatever the edition`() {
        assertEquals("x86_64-pc-windows-msvc", triple("Windows 11", "amd64"))
        assertEquals("x86_64-pc-windows-msvc", triple("Windows Server 2022", "amd64"))
    }

    @Test
    fun `Windows on arm64 runs the x64 binary through its emulation`() {
        assertEquals("x86_64-pc-windows-msvc", triple("Windows 11", "aarch64"))
    }

    @Test
    fun `Windows on arm64 gets a binary of its own once one is bundled`() {
        val withArm = manifest.copy(targets = manifest.targets + BundledTarget("aarch64-pc-windows-msvc", OsFamily.WINDOWS, CpuFamily.ARM64, "cfc.exe"))

        assertEquals("aarch64-pc-windows-msvc", withArm.targetFor(HostPlatform("Windows 11", "aarch64"))?.triple)
    }

    @Test
    fun `Linux on x64`() {
        assertEquals("x86_64-unknown-linux-musl", triple("Linux", "amd64"))
    }

    @Test
    fun `a platform nothing is bundled for has no target`() {
        assertNull(triple("Linux", "aarch64")) // no emulation to count on
        assertNull(triple("Linux", "riscv64"))
        assertNull(triple("FreeBSD", "amd64"))
        assertNull(triple("", ""))
    }

    @Test
    fun `a manifest that is not what the build writes is refused with the reason`() {
        fun manifest(key: String, value: String) = Properties().apply {
            setProperty("version", "1.0.0")
            setProperty(key, value)
        }

        assertThrows(IllegalStateException::class.java) { BundleManifest.parse(manifest("target.x", "beos,x64,cfc")) }
        assertThrows(IllegalStateException::class.java) { BundleManifest.parse(manifest("target.x", "linux,mips,cfc")) }
        assertThrows(IllegalArgumentException::class.java) { BundleManifest.parse(manifest("target.x", "linux,x64")) }
        assertThrows(IllegalStateException::class.java) { BundleManifest.parse(Properties()) }
    }
}
