package io.github.srcdbgr.cfc.client.exec

import io.github.srcdbgr.cfc.client.model.ConcatDestination
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files

class OutputFileCleanupTest {
    @get:Rule
    val temporary = TemporaryFolder()

    @Test
    fun `only the temporary files of the killed process beside its output file are removed`() {
        val directory = temporary.root.toPath()
        val output = directory.resolve("context.txt")
        val kept = listOf(
            "context.txt", // the document of an earlier run
            ".context.txt.4712.0.tmp", // another process, perhaps still writing
            ".context.txt.4711.x.tmp", // not the name cfc gives
            ".context.txt.4711.0.tmp.bak",
            ".other.txt.4711.0.tmp", // another output file
        )
        val removed = listOf(".context.txt.4711.0.tmp", ".context.txt.4711.12.tmp")
        (kept + removed).forEach { Files.writeString(directory.resolve(it), "x") }

        OutputFileCleanup.removeLeftovers(ConcatDestination.ToFile(output), pid = 4711)

        assertEquals(kept.sorted(), Files.list(directory).use { files -> files.map { it.fileName.toString() }.sorted().toList() })
    }

    @Test
    fun `a run without an output file leaves nothing to tidy up`() {
        OutputFileCleanup.removeLeftovers(ConcatDestination.Measure, pid = 1)
        OutputFileCleanup.removeLeftovers(ConcatDestination.InResult, pid = 1)
        OutputFileCleanup.removeLeftovers(ConcatDestination.ToFile(temporary.root.toPath().resolve("no/such/dir/out.txt")), pid = 1)
    }
}
