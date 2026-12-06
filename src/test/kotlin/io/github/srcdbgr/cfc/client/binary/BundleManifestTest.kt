package io.github.srcdbgr.cfc.client.binary

import io.github.srcdbgr.cfc.testing.TestCfc
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

/** The bundle the build makes is the bundle the code expects: the two are written down in different places. */
class BundleManifestTest {
    private val manifest = BundleManifest.load()

    @Test
    fun `the build bundles exactly the targets the plugin knows`() {
        assertEquals(BundledTarget.entries.map { it.triple }.toSet(), manifest.targets)
    }

    @Test
    fun `the manifest names a version`() {
        assertTrue(manifest.cfcVersion, Regex("""\d+\.\d+\.\d+""").matches(manifest.cfcVersion))
    }

    @Test
    fun `every target has its executable and the licenses that go with it`() {
        BundledTarget.entries.forEach { target ->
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
