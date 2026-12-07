package io.github.srcdbgr.cfc.client.json

import io.github.srcdbgr.cfc.client.model.CfcErrorKind
import io.github.srcdbgr.cfc.client.model.ProgressEvent
import io.github.srcdbgr.cfc.client.model.WarningKind
import io.github.srcdbgr.cfc.testing.Fixtures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Parses the `--progress` lines a real cfc 0.6.0 wrote. */
class ProgressParsingTest {
    private fun events(fixture: String): List<ProgressEvent?> = Fixtures.lines(fixture).map(CfcJson::parseProgressLine)

    @Test
    fun `the files of a run, in the order of the document`() {
        val events = events("progress-concat.ndjson")

        assertEquals(5, events.size)
        assertEquals(
            ProgressEvent.File(index = 1, total = 5, displayPath = "project/.gitignore", bytes = 425, skippedReason = null),
            events.first(),
        )
        assertEquals((1..5).toList(), events.map { (it as ProgressEvent.File).index })
    }

    @Test
    fun `a warning`() {
        val warning = (events("progress-warning.ndjson").first() as ProgressEvent.Warning).warning

        assertEquals(WarningKind.OUTPUT_IN_PROJECT, warning.kind)
        assertEquals("/work/project/context.txt", warning.path)
    }

    @Test
    fun `a failure is the last line and carries the fields of the error`() {
        val failed = events("progress-error.ndjson").single() as ProgressEvent.Failed

        assertEquals(CfcErrorKind.OUTPUT_TOO_LARGE, failed.error.kind)
        assertEquals(10L, failed.error.limit)
    }

    @Test
    fun `an interrupted run says that it is ending, then that it was cancelled`() {
        val events = events("progress-cancelled.ndjson")

        assertTrue(events.dropLast(2).all { it is ProgressEvent.File })
        assertEquals(ProgressEvent.Cancelling, events[events.size - 2])
        assertEquals(CfcErrorKind.CANCELLED, (events.last() as ProgressEvent.Failed).error.kind)
    }

    @Test
    fun `a file whose content is not in the document names the reason`() {
        // The line of docs/cli.md for a skipped file: a project of this size reports none on its own.
        val line = """{"event":"file","index":2,"total":3,"display_path":"proj/missing.txt","bytes":249,"skipped":"unreadable"}"""

        assertEquals("unreadable", (CfcJson.parseProgressLine(line) as ProgressEvent.File).skippedReason)
    }

    @Test
    fun `the scan`() {
        // The example of docs/cli.md: a small project reports no scan event, so there is no captured one.
        val line = """{"event":"scan","entries":1280,"path":"/home/me/path/to/project/src/app"}"""

        assertEquals(ProgressEvent.Scan(1280, "/home/me/path/to/project/src/app"), CfcJson.parseProgressLine(line))
    }

    @Test
    fun `an event that was added, and a line that is no event, are passed over`() {
        assertNull(CfcJson.parseProgressLine("""{"event":"checkpoint","files":3}"""))
        assertNull(CfcJson.parseProgressLine("""{"event":"file","index":1}"""))
        assertNull(CfcJson.parseProgressLine("cfc: 5 files embedded"))
        assertNull(CfcJson.parseProgressLine(""))
    }

    @Test
    fun `an event with added fields is still read`() {
        val line = """{"event":"file","index":1,"total":2,"display_path":"p/a","bytes":3,"skipped":null,"elapsed_ms":12}"""

        assertEquals(ProgressEvent.File(1, 2, "p/a", 3, null), CfcJson.parseProgressLine(line))
    }
    @Test
    fun `the fitting of the files into a budget comes before the files of the document`() {
        val events = events("progress-budget.ndjson")

        assertEquals(ProgressEvent.Fit(offered = 5, total = 5, taken = 3), events.first())
        assertEquals(listOf(1, 2, 3), events.drop(1).map { (it as ProgressEvent.File).index })
    }
}
