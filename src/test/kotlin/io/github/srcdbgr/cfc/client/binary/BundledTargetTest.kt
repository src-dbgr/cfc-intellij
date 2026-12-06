package io.github.srcdbgr.cfc.client.binary

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BundledTargetTest {
    private fun target(osName: String, osArch: String) = BundledTarget.forPlatform(HostPlatform(osName, osArch))

    @Test
    fun `macOS on Apple silicon and on Intel`() {
        assertEquals(BundledTarget.MACOS_ARM64, target("Mac OS X", "aarch64"))
        assertEquals(BundledTarget.MACOS_X64, target("Mac OS X", "x86_64"))
        assertEquals(BundledTarget.MACOS_X64, target("Mac OS X", "amd64"))
    }

    @Test
    fun `Windows on x64, whatever the edition`() {
        assertEquals(BundledTarget.WINDOWS_X64, target("Windows 11", "amd64"))
        assertEquals(BundledTarget.WINDOWS_X64, target("Windows Server 2022", "amd64"))
    }

    @Test
    fun `Linux on x64 gets the static binary`() {
        assertEquals(BundledTarget.LINUX_X64, target("Linux", "amd64"))
        assertEquals("x86_64-unknown-linux-musl", BundledTarget.LINUX_X64.triple)
    }

    @Test
    fun `a platform nothing is bundled for has no target`() {
        assertNull(target("Linux", "aarch64"))
        assertNull(target("Windows 11", "aarch64"))
        assertNull(target("Linux", "riscv64"))
        assertNull(target("FreeBSD", "amd64"))
        assertNull(target("", ""))
    }

    @Test
    fun `only the Windows executable has an extension`() {
        assertEquals(
            mapOf(
                BundledTarget.MACOS_ARM64 to "cfc",
                BundledTarget.MACOS_X64 to "cfc",
                BundledTarget.WINDOWS_X64 to "cfc.exe",
                BundledTarget.LINUX_X64 to "cfc",
            ),
            BundledTarget.entries.associateWith { it.executableName },
        )
    }
}
