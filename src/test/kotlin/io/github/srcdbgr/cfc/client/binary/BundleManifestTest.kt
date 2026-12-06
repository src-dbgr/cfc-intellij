package io.github.srcdbgr.cfc.client.binary

import io.github.srcdbgr.cfc.testing.TestCfc
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

/** The manifest the build generates says what the build bundled: it is all the plugin knows of its binaries. */
class BundleManifestTest {
    private val manifest = BundleManifest.load()

    @Test
    fun `the build bundles a binary for the four platforms the plugin promises`() {
        assertEquals(
            setOf(OsFamily.MACOS to CpuFamily.ARM64, OsFamily.MACOS to CpuFamily.X64, OsFamily.WINDOWS to CpuFamily.X64, OsFamily.LINUX to CpuFamily.X64),
            manifest.targets.map { it.os to it.cpu }.toSet(),
        )
    }

    @Test
    fun `the manifest names a version`() {
        assertTrue(manifest.cfcVersion, Regex("""\d+\.\d+\.\d+""").matches(manifest.cfcVersion))
    }

    @Test
    fun `every target has its executable and the licenses that go with it`() {
        manifest.targets.forEach { target ->
            val directory = TestCfc.bundleDirectory.resolve(target.triple)
            assertEquals(
                target.triple,
                setOf(target.executableName, "LICENSE", "cl100k_base.vocab.LICENSE"),
                Files.list(directory).use { files -> files.map { it.fileName.toString() }.toList().toSet() },
            )
            assertTrue(target.triple, Files.size(directory.resolve(target.executableName)) > 1_000_000)
        }
    }
}
