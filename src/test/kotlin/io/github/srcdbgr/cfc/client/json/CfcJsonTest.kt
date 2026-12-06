package io.github.srcdbgr.cfc.client.json

import io.github.srcdbgr.cfc.client.model.CfcCommand
import io.github.srcdbgr.cfc.client.model.CfcError
import io.github.srcdbgr.cfc.client.model.CfcErrorKind
import io.github.srcdbgr.cfc.client.model.CfcOptions
import io.github.srcdbgr.cfc.client.model.CfcProtocolException
import io.github.srcdbgr.cfc.client.model.CfcSchemaException
import io.github.srcdbgr.cfc.client.model.CfcWarning
import io.github.srcdbgr.cfc.client.model.ConcatDestination
import io.github.srcdbgr.cfc.client.model.ConcatResult
import io.github.srcdbgr.cfc.client.model.FileEntry
import io.github.srcdbgr.cfc.client.model.PlanResult
import io.github.srcdbgr.cfc.client.model.SkipReason
import io.github.srcdbgr.cfc.client.model.Skipped
import io.github.srcdbgr.cfc.client.model.TokenCount
import io.github.srcdbgr.cfc.client.model.TokensResult
import io.github.srcdbgr.cfc.client.model.VersionInfo
import io.github.srcdbgr.cfc.testing.Fixtures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Path

/** Parses what a real cfc 0.6.0 wrote (the fixtures) and what a later cfc may write within schema version 1. */
class CfcJsonTest {
    private val options = CfcOptions(Path.of("/work/project"))
    private val concat = CfcCommand.Concat(options, ConcatDestination.Measure)
    private val plan = CfcCommand.Plan(options)
    private val tokens = CfcCommand.Tokens(Path.of("/work/project/docs/guide.md"))

    private fun <R : Any> result(command: CfcCommand<R>, fixture: String): R =
        (CfcJson.parseOutput(command, Fixtures.text(fixture)) as CfcOutput.Success<R>).result

    private fun error(fixture: String): CfcError =
        (CfcJson.parseOutput(concat, Fixtures.text(fixture)) as CfcOutput.Failure).error

    // --- results ---------------------------------------------------------------------------------

    @Test
    fun `version`() {
        assertEquals(
            VersionInfo(
                schemaVersion = 1,
                version = "0.6.0",
                commands = setOf("concat", "plan", "tokens", "version"),
                formats = setOf("plain", "markdown", "xml"),
                tokenEncodings = setOf("cl100k_base"),
                features = setOf("files_from", "progress", "include_document"),
            ),
            result(CfcCommand.Version, "version.json"),
        )
    }

    @Test
    fun `tokens`() {
        assertEquals(
            TokensResult(input = "/work/project/docs/guide.md", bytes = 8, tokens = TokenCount("cl100k_base", 3)),
            result(tokens, "tokens.json"),
        )
    }

    @Test
    fun `plan`() {
        val result: PlanResult = result(plan, "plan.json")

        assertEquals("/work/project", result.root)
        assertEquals("plain", result.format)
        assertEquals(5, result.selectedCount)
        assertEquals(1, result.leftOutCount)
        assertEquals(result.files.filter { it.inDocument }.sumOf { it.size ?: 0 }, result.totalBytes)
        assertTrue(result.estimatedBytes > result.totalBytes)
        assertEquals(
            listOf(".gitignore", "big.txt", "docs/guide.md", "logo.png", "src/main.rs", "src/sub/a.txt"),
            result.files.map { it.relativePath },
        )
        assertEquals(
            FileEntry(
                path = "/work/project/docs/guide.md",
                relativePath = "docs/guide.md",
                displayPath = "project/docs/guide.md",
                size = 8,
                inDocument = true,
                skipped = null,
            ),
            result.files[2],
        )
        assertEquals(Skipped(SkipReason.BINARY, "binary"), result.files[3].skipped)
        assertEquals(false, result.files[3].inDocument)
    }

    @Test
    fun `concat into a file`() {
        val result: ConcatResult = result(concat, "concat-file.json")

        assertEquals("/work/project", result.root)
        assertEquals("plain", result.format)
        assertEquals("/work/context.txt", result.output)
        assertEquals(4769, result.bytes)
        assertEquals(TokenCount("cl100k_base", 723), result.tokens)
        assertEquals(5, result.embeddedCount)
        assertEquals(1, result.skippedCount)
        assertEquals(6, result.files.size)
        assertEquals(listOf("project/logo.png"), result.skippedFiles.map { it.displayPath })
        assertEquals(emptyList<CfcWarning>(), result.warnings)
        assertNull(result.document)
    }

    @Test
    fun `concat with the document in the result`() {
        val result: ConcatResult = result(concat, "concat-document.json")

        assertEquals("markdown", result.format)
        assertNull(result.output)
        val document = checkNotNull(result.document)
        assertEquals(result.bytes, document.toByteArray(Charsets.UTF_8).size.toLong())
        assertTrue(document.contains("fn main() {}\n"))
    }

    @Test
    fun `concat without tokens has none`() {
        assertNull(result(concat, "concat-skipped.json").tokens)
    }

    @Test
    fun `the skip reasons carry their further fields`() {
        val skipped = result(concat, "concat-skipped.json").files.associate { it.relativePath to it.skipped }

        assertEquals(Skipped(SkipReason.TOO_LARGE, "too_large", size = 4096), skipped["big.txt"])
        assertEquals(Skipped(SkipReason.BINARY, "binary"), skipped["logo.png"])
        assertEquals(
            Skipped(SkipReason.UNREADABLE, "unreadable", message = "No such file or directory (os error 2)"),
            skipped["missing.txt"],
        )
        assertNull(skipped["src/main.rs"])
    }

    @Test
    fun `a file that is not there has no size, and a marker in the document`() {
        val missing = result(concat, "concat-skipped.json").files.single { it.relativePath == "missing.txt" }

        assertNull(missing.size)
        assertTrue(missing.inDocument)
    }

    @Test
    fun `a warning`() {
        assertEquals(
            listOf(
                CfcWarning(
                    kind = "output_in_project",
                    message = "The output file is a file of the project and was left out of the document: /work/project/context.txt",
                    path = "/work/project/context.txt",
                ),
            ),
            result(concat, "concat-warning.json").warnings,
        )
    }

    // --- errors ----------------------------------------------------------------------------------

    @Test
    fun `every error kind of cfc is known by its name`() {
        val fixtures = mapOf(
            CfcErrorKind.USAGE to "error-usage.json",
            CfcErrorKind.INVALID_PATTERN to "error-invalid-pattern.json",
            CfcErrorKind.OUTSIDE_PROJECT to "error-outside-project.json",
            CfcErrorKind.NOT_A_FILE to "error-not-a-file.json",
            CfcErrorKind.OUTPUT_TOO_LARGE to "error-output-too-large.json",
            CfcErrorKind.CANCELLED to "error-cancelled.json",
            CfcErrorKind.IO to "error-io.json",
            CfcErrorKind.WRITE to "error-write.json",
            CfcErrorKind.INVALID_UTF8 to "error-invalid-utf8.json",
        )

        fixtures.forEach { (kind, fixture) ->
            val error = error(fixture)
            assertEquals(fixture, kind, error.kind)
            assertEquals(fixture, kind.wireName, error.wireKind)
            assertTrue(fixture, error.message.isNotBlank())
        }
        // `internal` cannot be provoked; every other kind of docs/cli.md has a fixture.
        assertEquals(CfcErrorKind.entries.toSet() - CfcErrorKind.INTERNAL - CfcErrorKind.UNKNOWN, fixtures.keys)
        assertEquals(CfcErrorKind.INTERNAL, CfcErrorKind.fromWireName("internal"))
    }

    @Test
    fun `an invalid pattern names the pattern`() {
        val error = error("error-invalid-pattern.json")

        assertEquals("[", error.pattern)
        assertNull(error.path)
        assertNull(error.limit)
    }

    @Test
    fun `an output that is too large names the limit`() {
        assertEquals(10L, error("error-output-too-large.json").limit)
    }

    @Test
    fun `an error about a path names the path`() {
        assertEquals("/work/project/src", error("error-not-a-file.json").path)
        assertEquals("/work/no-such-directory", error("error-io.json").path)
        assertEquals("/work/no-such-directory/context.txt", error("error-write.json").path)
    }

    // --- what a later cfc may write within the schema version ------------------------------------

    @Test
    fun `fields that were added are passed over`() {
        val json = """
            {"schema_version":1,"command":"plan","root":"/p","format":"plain","estimated_bytes":10,"total_bytes":4,
             "new_top_level":{"anything":[1,2,3]},
             "counts":{"selected":1,"left_out":0,"new_count":7},
             "files":[{"path":"/p/a","relative_path":"a","display_path":"p/a","size":4,"in_document":true,"skipped":null,
                       "new_file_field":"x"}]}
        """.trimIndent()

        val result = (CfcJson.parseOutput(plan, json) as CfcOutput.Success).result

        assertEquals(1, result.selectedCount)
        assertEquals("a", result.files.single().relativePath)
    }

    @Test
    fun `values that were added to the enumerations are something else, not a failure`() {
        val json = """
            {"schema_version":1,"command":"concat","root":"/p","format":"yaml","output":null,"bytes":1,
             "tokens":{"encoding":"o200k_base","count":1},"counts":{"embedded":0,"skipped":1},
             "files":[{"path":"/p/a","relative_path":"a","display_path":"p/a","size":4,"in_document":false,
                       "skipped":{"reason":"quarantined","detail":"new"}}],
             "warnings":[{"kind":"new_warning","message":"m","path":null}],"document":null}
        """.trimIndent()

        val result = (CfcJson.parseOutput(concat, json) as CfcOutput.Success).result

        assertEquals("yaml", result.format)
        assertEquals("o200k_base", result.tokens?.encoding)
        assertEquals(Skipped(SkipReason.OTHER, "quarantined"), result.files.single().skipped)
        assertEquals("new_warning", result.warnings.single().kind)
    }

    @Test
    fun `an error kind that was added is still a failure`() {
        val json = """{"schema_version":1,"error":{"kind":"quota_exceeded","message":"No more","path":null,"quota":5}}"""

        val error = (CfcJson.parseOutput(plan, json) as CfcOutput.Failure).error

        assertEquals(CfcErrorKind.UNKNOWN, error.kind)
        assertEquals("quota_exceeded", error.wireKind)
        assertEquals("No more", error.message)
    }

    @Test
    fun `a cfc from before warnings existed has none`() {
        val json = """
            {"schema_version":1,"command":"concat","root":"/p","format":"plain","output":null,"bytes":0,"tokens":null,
             "counts":{"embedded":0,"skipped":0},"files":[],"document":null}
        """.trimIndent()

        assertEquals(emptyList<CfcWarning>(), (CfcJson.parseOutput(concat, json) as CfcOutput.Success).result.warnings)
    }

    @Test
    fun `a path that is not valid Unicode is null, the display path is still there`() {
        val json = """
            {"schema_version":1,"command":"plan","root":"/p","format":"plain","estimated_bytes":1,"total_bytes":1,
             "counts":{"selected":1,"left_out":0},
             "files":[{"path":null,"relative_path":null,"display_path":"p/�","size":1,"in_document":true,"skipped":null}]}
        """.trimIndent()

        val file = (CfcJson.parseOutput(plan, json) as CfcOutput.Success).result.files.single()

        assertNull(file.path)
        assertNull(file.relativePath)
        assertEquals("p/�", file.displayPath)
    }

    // --- what is not the schema ------------------------------------------------------------------

    @Test
    fun `another schema version is refused, whatever the object holds`() {
        val failure = assertThrows(CfcSchemaException::class.java) {
            CfcJson.parseOutput(CfcCommand.Version, Fixtures.text("version.json").replace("\"schema_version\":1", "\"schema_version\":2"))
        }

        assertEquals(2, failure.found)
        assertEquals(1, failure.supported)
    }

    @Test
    fun `a missing field is a protocol failure that names the field`() {
        val withoutBytes = Fixtures.text("tokens.json").replace("\"bytes\":8,", "")

        val failure = assertThrows(CfcProtocolException::class.java) { CfcJson.parseOutput(tokens, withoutBytes) }

        assertTrue(failure.message, failure.message!!.contains("'bytes'"))
    }

    @Test
    fun `a field of another type is a protocol failure`() {
        val mistyped = Fixtures.text("tokens.json").replace("\"bytes\":8", "\"bytes\":\"eight\"")

        assertThrows(CfcProtocolException::class.java) { CfcJson.parseOutput(tokens, mistyped) }
    }

    @Test
    fun `what is not a JSON object is a protocol failure`() {
        listOf("", "cfc 0.5.0", "[1,2]", "{\"schema_version\":1", "null").forEach { text ->
            assertThrows(text, CfcProtocolException::class.java) { CfcJson.parseOutput(CfcCommand.Version, text) }
        }
    }
}
