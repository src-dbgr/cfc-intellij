package io.github.srcdbgr.cfc.client.json

import io.github.srcdbgr.cfc.client.model.CfcCapabilities
import io.github.srcdbgr.cfc.client.model.CfcCommand
import io.github.srcdbgr.cfc.client.model.CfcError
import io.github.srcdbgr.cfc.client.model.CfcErrorKind
import io.github.srcdbgr.cfc.client.model.CfcOptions
import io.github.srcdbgr.cfc.client.model.CfcOutputLimitException
import io.github.srcdbgr.cfc.client.model.CfcProtocolException
import io.github.srcdbgr.cfc.client.model.CfcSchemaException
import io.github.srcdbgr.cfc.client.model.CfcWarning
import io.github.srcdbgr.cfc.client.model.ChangeKind
import io.github.srcdbgr.cfc.client.model.ConcatDestination
import io.github.srcdbgr.cfc.client.model.ConcatResult
import io.github.srcdbgr.cfc.client.model.FileChange
import io.github.srcdbgr.cfc.client.model.FileEntry
import io.github.srcdbgr.cfc.client.model.FileFilter
import io.github.srcdbgr.cfc.client.model.PlanResult
import io.github.srcdbgr.cfc.client.model.SkipReason
import io.github.srcdbgr.cfc.client.model.Skipped
import io.github.srcdbgr.cfc.client.model.TokenCount
import io.github.srcdbgr.cfc.client.model.VersionInfo
import io.github.srcdbgr.cfc.client.model.WarningKind
import io.github.srcdbgr.cfc.testing.Fixtures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.StringReader
import java.nio.file.Path

/** Parses what a real cfc 0.6.0 wrote (the fixtures) and what a later cfc may write within schema version 1. */
class CfcJsonTest {
    private val options = CfcOptions(Path.of("/work/project"))
    private val concat = CfcCommand.Concat(options, ConcatDestination.Measure)
    private val plan = CfcCommand.Plan(options)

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
        val result: ConcatResult = result(CfcCommand.Concat(options, ConcatDestination.InResult), "concat-document.json")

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
                    kind = WarningKind.OUTPUT_IN_PROJECT,
                    wireKind = "output_in_project",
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
            CfcErrorKind.TOKEN_BUDGET_TOO_SMALL to "error-token-budget-too-small.json",
            CfcErrorKind.INVALID_REVISION to "error-invalid-revision.json",
            CfcErrorKind.GIT to "error-git.json",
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
        // `vcs_metadata` is reported only by a run that keeps to its project (the MCP server), which the plugin never makes.
        assertEquals(CfcErrorKind.entries.toSet() - CfcErrorKind.INTERNAL - CfcErrorKind.VCS_METADATA - CfcErrorKind.UNKNOWN, fixtures.keys)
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
        assertEquals(WarningKind.OTHER, result.warnings.single().kind)
        assertEquals("new_warning", result.warnings.single().wireKind)
        assertEquals(SkipReason.VCS_METADATA, SkipReason.fromWireName("vcs_metadata"))
        assertEquals(CfcErrorKind.VCS_METADATA, CfcErrorKind.fromWireName("vcs_metadata"))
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
        val withoutBytes = Fixtures.text("plan.json").replace(Regex("\"total_bytes\":\\d+,"), "")

        val failure = assertThrows(CfcProtocolException::class.java) { CfcJson.parseOutput(plan, withoutBytes) }

        assertTrue(failure.message, failure.message!!.contains("'total_bytes'"))
    }

    @Test
    fun `a field of another type is a protocol failure`() {
        val text = Fixtures.text("plan.json")
        listOf(
            text.replace(Regex("\"total_bytes\":\\d+"), "\"total_bytes\":\"many\""),
            text.replace(Regex("\"total_bytes\":\\d+"), "\"total_bytes\":1.5"),
            text.replace(Regex("\"total_bytes\":\\d+"), "\"total_bytes\":NaN"),
            text.replace("\"files\":[", "\"files\":[7,"),
            text.replace("\"in_document\":true", "\"in_document\":\"yes\""),
        ).forEach { mistyped ->
            assertThrows(mistyped.take(120), CfcProtocolException::class.java) { CfcJson.parseOutput(plan, mistyped) }
        }
    }

    @Test
    fun `what is not a JSON object is a protocol failure`() {
        listOf("", "cfc 0.5.0", "[1,2]", "{\"schema_version\":1", "null", "y\ny\ny\n").forEach { text ->
            assertThrows(text, CfcProtocolException::class.java) { CfcJson.parseOutput(CfcCommand.Version, text) }
        }
    }

    // --- reading it as a stream ------------------------------------------------------------------

    @Test
    fun `only the files the caller keeps are held, and the counts are those of cfc`() {
        val output = CfcJson.parseOutput(plan, Fixtures.text("plan.json")) { it.relativePath!!.startsWith("src/") }

        val result = (output as CfcOutput.Success).result
        assertEquals(listOf("src/main.rs", "src/sub/a.txt"), result.files.map { it.relativePath })
        assertEquals(5, result.selectedCount)
        assertEquals(1, result.leftOutCount)
    }

    @Test
    fun `a filter that counts keeps the first files only`() {
        val result = (CfcJson.parseOutput(plan, Fixtures.text("plan.json"), FileFilter.first(2)) as CfcOutput.Success).result

        assertEquals(listOf(".gitignore", "big.txt"), result.files.map { it.relativePath })
    }

    @Test
    fun `a document that was not asked for is not read, whatever cfc sends`() {
        val result = (CfcJson.parseOutput(concat, Fixtures.text("concat-document.json")) as CfcOutput.Success).result

        assertNull(result.document)
        assertTrue(result.bytes > 0)
    }

    @Test
    fun `the fields may come in any order`() {
        val json = """
            {"files":[{"skipped":null,"in_document":true,"size":4,"display_path":"p/a","relative_path":"a","path":"/p/a"}],
             "counts":{"left_out":0,"selected":1},"total_bytes":4,"estimated_bytes":10,"format":"plain","root":"/p",
             "command":"plan","schema_version":1}
        """.trimIndent()

        assertEquals("a", (CfcJson.parseOutput(plan, json) as CfcOutput.Success).result.files.single().relativePath)
    }

    @Test
    fun `a field that was added is passed over without being held, however large it is`() {
        val large = "x".repeat(200_000)
        val json = Fixtures.text("version.json").replace("\"command\":", "\"added\":{\"deep\":[\"$large\"]},\"command\":")

        // Passed over, so the limit of the whole output still counts it: nothing is hidden from it.
        assertThrows(CfcOutputLimitException::class.java) {
            CfcJson.readOutput(CfcCommand.Version, StringReader(json), { true }, OutputLimits(total = 100_000))
        }
        assertEquals("0.6.0", (CfcJson.readOutput(CfcCommand.Version, StringReader(json), { true }) as CfcOutput.Success).result.version)
    }

    @Test
    fun `an output beyond its limit is given up on, not read to its end`() {
        val endless = generateSequence { "y\n" }.take(1_000_000).joinToString("")
        val limits = OutputLimits(total = 64 * 1024)

        // What is no JSON is refused at its first character ...
        assertThrows(CfcProtocolException::class.java) { CfcJson.readOutput(CfcCommand.Version, StringReader(endless), { true }, limits) }
        // ... and what looks like it for a while, at the limit.
        val failure = assertThrows(CfcOutputLimitException::class.java) {
            CfcJson.readOutput(CfcCommand.Version, StringReader("{\"schema_version\":1,\"junk\":\"" + "j".repeat(1_000_000)), { true }, limits)
        }
        assertEquals(64L * 1024, failure.limit)
    }

    @Test
    fun `a document has a limit of its own, which the list of files does not count against`() {
        val document = "line of a document\\n".repeat(500)
        val files = (1..400).joinToString(",") { """{"path":"/p/f$it","relative_path":"f$it","display_path":"p/f$it","size":1,"in_document":true,"skipped":null}""" }
        val text = """{"schema_version":1,"command":"concat","root":"/p","format":"plain","output":null,"bytes":1,"tokens":null,""" +
            """"counts":{"embedded":400,"skipped":0},"document":"$document","files":[$files],"warnings":[]}"""
        val inResult = CfcCommand.Concat(options, ConcatDestination.InResult)

        assertThrows(CfcOutputLimitException::class.java) {
            CfcJson.readOutput(inResult, StringReader(text), { true }, OutputLimits(document = document.length / 2L))
        }
        // The whole output is far longer than the limit of the document; the document alone is within it.
        assertTrue(text.length > 3 * document.length)
        val read = CfcJson.readOutput(inResult, StringReader(text), { true }, OutputLimits(document = document.length + 4096L))
        assertEquals(500, (read as CfcOutput.Success).result.document!!.lines().count { it.isNotEmpty() })
        assertEquals(400, read.result.files.size)
    }

    // --- what a cfc after 0.6.0 writes (captured from one: capture.sh --next) ---------------------

    @Test
    fun `the later abilities are in the features`() {
        val version = result(CfcCommand.Version, "next-version.json")

        assertTrue(version.capabilities.directoriesInFiles)
        assertTrue(version.capabilities.treeSelection)
        assertEquals(emptySet<String>(), version.capabilities.missingRequired)
        // And cfc 0.6.0 has neither.
        result(CfcCommand.Version, "version.json").capabilities.let {
            assertEquals(false, it.directoriesInFiles)
            assertEquals(false, it.treeSelection)
        }
    }

    @Test
    fun `a named directory stands for the files below it, and one the scan does not list is ignored`() {
        // Named: src, docs/guide.md, target (an ignore file names it), .git
        val plan = result(plan, "next-plan-directories.json")

        assertEquals(listOf("docs/guide.md", "src/main.rs", "src/sub/a.txt"), plan.files.filter { it.inDocument }.map { it.relativePath })
        val ignored = plan.files.filter { it.skipped?.reason == SkipReason.IGNORED }
        assertEquals(listOf(".git", "target"), ignored.map { it.relativePath })
        ignored.forEach { directory ->
            assertEquals(Skipped(SkipReason.IGNORED, "ignored"), directory.skipped)
            assertNull(directory.size)
            assertEquals(false, directory.inDocument)
        }
        assertEquals(3, plan.selectedCount)
        assertEquals(2, plan.leftOutCount)
    }

    @Test
    fun `a run of nothing but an ignored directory embeds no file and says why`() {
        val result = result(concat, "next-concat-ignored.json")

        assertEquals(0, result.embeddedCount)
        assertEquals(listOf("project/target"), result.skippedFiles.map { it.displayPath })
        assertEquals(SkipReason.IGNORED, result.files.single().skipped?.reason)
    }

    @Test
    fun `a plan and a run say so when an ignore file above the root hides everything`() {
        val expected = CfcWarning(
            kind = WarningKind.IGNORED_FROM_ABOVE,
            wireKind = "ignored_from_above",
            message = "Every entry of the project is hidden by an ignore file above it, which git applies to a directory of its repository: " +
                "/work/above/.gitignore. Without the ignore files the entries are listed.",
            path = "/work/above/.gitignore",
        )

        val plan = result(plan, "next-plan-ignored-from-above.json")
        val run = result(concat, "next-concat-ignored-from-above.json")

        assertEquals(listOf(expected), plan.warnings)
        assertEquals(0, plan.selectedCount)
        assertEquals(listOf(expected), run.warnings)
        assertEquals(0, run.embeddedCount)
    }

    @Test
    fun `a plan of a cfc from before plans had warnings has none`() {
        assertFalse(Fixtures.text("plan.json").contains("warnings"))
        assertEquals(emptyList<CfcWarning>(), result(plan, "plan.json").warnings)
        assertEquals(emptyList<CfcWarning>(), result(plan, "next-plan-directories.json").warnings)
    }
    // --- the changed files and a budget of tokens (captured from cfc 0.8.0: capture.sh --changes) ---

    @Test
    fun `the abilities of cfc 0_8_0 are in the features, and no cfc before has them`() {
        val capabilities = result(CfcCommand.Version, "changes-version.json").capabilities

        assertTrue(capabilities.changed)
        assertTrue(capabilities.tokenBudget)
        assertEquals(emptySet<String>(), capabilities.missingRequired)
        listOf("version.json", "next-version.json").forEach { earlier ->
            result(CfcCommand.Version, earlier).capabilities.let {
                assertFalse(earlier, it.changed)
                assertFalse(earlier, it.tokenBudget)
            }
        }
    }

    @Test
    fun `a run of the changed files says what became of each file`() {
        val run = result(concat, "changed-concat.json")

        assertEquals(
            mapOf(
                "docs/guide.md" to FileChange(ChangeKind.DELETED, "deleted"),
                "src/added.rs" to FileChange(ChangeKind.ADDED, "added"),
                "src/main.rs" to FileChange(ChangeKind.MODIFIED, "modified"),
                "src/new.rs" to FileChange(ChangeKind.UNTRACKED, "untracked"),
                "src/sub/b.txt" to FileChange(ChangeKind.RENAMED, "renamed", from = "src/sub/a.txt"),
            ),
            run.files.associate { it.relativePath to it.change },
        )
        assertEquals(run.files.map { it.change }, result(plan, "changed-plan.json").files.map { it.change })
    }

    @Test
    fun `a deleted file has no content, no size and no block, and counts as skipped`() {
        val run = result(concat, "changed-concat.json")

        val deleted = run.skippedFiles.single()
        assertEquals("docs/guide.md", deleted.relativePath)
        assertEquals(Skipped(SkipReason.DELETED, "deleted"), deleted.skipped)
        assertNull(deleted.size)
        assertFalse(deleted.inDocument)
        assertEquals(4, run.embeddedCount)
        assertEquals(1, run.skippedCount)
        assertEquals(1, result(plan, "changed-plan.json").leftOutCount)
    }

    @Test
    fun `no other run says anything of a change`() {
        assertEquals(listOf(null), result(concat, "concat-file.json").files.map { it.change }.distinct())
        assertEquals(listOf(null), result(plan, "plan.json").files.map { it.change }.distinct())
    }

    @Test
    fun `a run with a budget names the budget, has counted the tokens, and lists what did not fit`() {
        val run = result(concat, "budget-concat.json")

        assertEquals(150L, run.tokenBudget)
        assertEquals(TokenCount("cl100k_base", 141), run.tokens)
        assertEquals(listOf("big.txt", "src/sub/a.txt"), run.files.filter { it.skipped?.reason == SkipReason.OVER_BUDGET }.map { it.relativePath })
        assertEquals(2, run.overBudgetCount)
        run.files.filter { it.skipped?.reason == SkipReason.OVER_BUDGET }.forEach { file ->
            assertEquals(Skipped(SkipReason.OVER_BUDGET, "over_budget"), file.skipped)
            assertFalse(file.inDocument)
        }
        // What is left out for another reason keeps its reason, and both count as skipped.
        assertEquals(SkipReason.BINARY, run.files.single { it.relativePath == "logo.png" }.skipped?.reason)
        assertEquals(3, run.skippedCount)
    }

    @Test
    fun `a plan with a budget has read the files, and says what the run will say`() {
        val plan = result(plan, "budget-plan.json")
        val run = result(concat, "budget-concat.json")

        assertEquals(150L, plan.tokenBudget)
        assertEquals(run.tokens, plan.tokens)
        assertEquals(run.bytes, plan.estimatedBytes)
        assertEquals(2, plan.overBudgetCount)
        assertEquals(run.files, plan.files)
    }

    @Test
    fun `a run without a budget has none, and a plan without one has counted no tokens`() {
        result(concat, "concat-file.json").let {
            assertNull(it.tokenBudget)
            assertEquals(0, it.overBudgetCount)
        }
        result(plan, "plan.json").let {
            assertNull(it.tokenBudget)
            assertNull(it.tokens)
            assertEquals(0, it.overBudgetCount)
        }
    }

    @Test
    fun `how many files did not fit is counted over all of them, whatever the caller keeps`() {
        val keepsNothing = (CfcJson.parseOutput(concat, Fixtures.text("budget-concat.json")) { false } as CfcOutput.Success).result

        assertEquals(emptyList<FileEntry>(), keepsNothing.files)
        assertEquals(2, keepsNothing.overBudgetCount)
    }

    @Test
    fun `a budget that is too small names the budget and what the document takes without a file`() {
        val error = error("error-token-budget-too-small.json")

        assertEquals(5L, error.tokenBudget)
        assertEquals(40L, error.tokensNeeded)
        assertNull(error.limit)
        // And no other failure has the two.
        error("error-output-too-large.json").let {
            assertNull(it.tokenBudget)
            assertNull(it.tokensNeeded)
        }
    }

    @Test
    fun `git that cannot tell names the root, and a revision that is none is told in the message`() {
        assertEquals("/work/project", error("error-git.json").path)
        assertTrue(error("error-invalid-revision.json").message.contains("no-such-branch"))
    }

    @Test
    fun `a kind of change that was added is something else, and fields that were added to a change are passed over`() {
        val later = Fixtures.text("changed-concat.json")
            .replace("{\"kind\":\"modified\"}", "{\"kind\":\"type_changed\",\"mode\":\"120000\",\"more\":{\"a\":[1]}}")

        val change = (CfcJson.parseOutput(concat, later) as CfcOutput.Success).result.files.single { it.relativePath == "src/main.rs" }.change

        assertEquals(FileChange(ChangeKind.OTHER, "type_changed"), change)
    }

    @Test
    fun `a change without its kind is a protocol failure that names the field`() {
        val broken = Fixtures.text("changed-concat.json").replace("{\"kind\":\"modified\"}", "{}")

        val failure = assertThrows(CfcProtocolException::class.java) { CfcJson.parseOutput(concat, broken) }

        assertTrue(failure.message, failure.message!!.contains("'kind'"))
    }
    @Test
    fun `how many changed files were deleted is counted over all of them, whatever the caller keeps`() {
        val keepsNothing = (CfcJson.parseOutput(concat, Fixtures.text("changed-concat.json")) { false } as CfcOutput.Success).result

        assertEquals(emptyList<FileEntry>(), keepsNothing.files)
        assertEquals(1, keepsNothing.deletedCount)
        assertEquals(0, keepsNothing.overBudgetCount)
        assertEquals(0, result(concat, "budget-concat.json").deletedCount)
    }
    @Test
    fun `a cfc that can keep to its project says so in its features, and none before 0_9_0 does`() {
        val capabilities = result(CfcCommand.Version, "keep-version.json").capabilities

        assertTrue(capabilities.keepToProject)
        assertTrue(CfcCapabilities.KEEP_TO_PROJECT in capabilities.features)
        // And it still can do what the ones before it could.
        assertTrue(capabilities.changed && capabilities.tokenBudget && capabilities.ignoreFilesAbove)
        listOf("version.json", "next-version.json", "changes-version.json").forEach { assertFalse(it, result(CfcCommand.Version, it).capabilities.keepToProject) }
    }

    @Test
    fun `a run that keeps to its project reports a link that leads out of it, and has no block for it`() {
        listOf(result(plan, "keep-plan.json").files, result(concat, "keep-concat.json").files).forEach { files ->
            val link = files.single { it.relativePath == "notes.txt" }

            assertEquals(Skipped(SkipReason.LINK_OUT_OF_PROJECT, "link_out_of_project"), link.skipped)
            assertFalse(link.inDocument)
            // Every other file is as it is without the option: the binary one is left out as binary, the rest is embedded.
            assertEquals(listOf(SkipReason.BINARY), (files - link).mapNotNull { it.skipped?.reason })
        }
        assertEquals("the link and the binary file", 2, result(plan, "keep-plan.json").leftOutCount)
    }
}
