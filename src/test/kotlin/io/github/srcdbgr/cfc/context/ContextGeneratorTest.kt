package io.github.srcdbgr.cfc.context

import io.github.srcdbgr.cfc.client.CfcClient
import io.github.srcdbgr.cfc.client.args.CfcInvocation
import io.github.srcdbgr.cfc.client.binary.VerifiedBinary
import io.github.srcdbgr.cfc.client.exec.CfcExecutor
import io.github.srcdbgr.cfc.client.model.CfcCapabilities
import io.github.srcdbgr.cfc.client.model.CfcFilters
import io.github.srcdbgr.cfc.client.model.CfcFormat
import io.github.srcdbgr.cfc.client.model.ChangedFiles
import io.github.srcdbgr.cfc.client.model.VersionInfo
import io.github.srcdbgr.cfc.testing.FakeProcessRunner
import io.github.srcdbgr.cfc.testing.Fixtures
import io.github.srcdbgr.cfc.testing.shown
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.Path

/** How a request becomes cfc invocations; cfc itself is a fake that answers with real outputs. */
class ContextGeneratorTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val root = Path.of("/work/project")

    /** The answers of the fake cfc; a test replaces what it needs another answer for. */
    private var planOutput = Fixtures.text("plan.json")
    private var concatOutput = Fixtures.text("concat-file.json")
    private val runner = FakeProcessRunner { invocation ->
        FakeProcessRunner.Answer(0, if (invocation.arguments.first() == "plan") planOutput else concatOutput)
    }

    /** What the cfc of the requests of a test can do; as 0.6.0, none of the later abilities, unless a test says otherwise. */
    private var capabilities = CfcCapabilities(CfcCapabilities.REQUIRED)

    private val generator: ContextGenerator = run {
        val version = VersionInfo(1, "0.0.0", emptySet(), emptySet(), emptySet(), CfcCapabilities.REQUIRED)
        ContextGenerator(CfcClient({ VerifiedBinary(Path.of("/opt/cfc"), bundled = false, version) }, CfcExecutor(runner)))
    }

    /** The generator, for requests to a cfc that has these abilities as well. */
    private fun generator(vararg features: String): ContextGenerator {
        capabilities = CfcCapabilities(CfcCapabilities.REQUIRED + features)
        return generator
    }

    private val invocations: List<CfcInvocation> get() = runner.calls.map { it.invocation }
    private val commands: List<String> get() = invocations.map { it.arguments.first() }

    private fun named(invocation: CfcInvocation): List<String>? =
        invocation.stdin?.toString(Charsets.UTF_8)?.split('\u0000')?.filter { it.isNotEmpty() }

    private fun selection(files: List<String> = emptyList(), directories: List<String> = emptyList(), filters: CfcFilters = CfcFilters()) =
        ContextRequest(ContextScope.Selection(root, files, directories), filters, capabilities = capabilities)

    private val wholeRoot get() = ContextRequest(ContextScope.Directory(root), CfcFilters(), capabilities = capabilities)

    // --- a directory as a whole ------------------------------------------------------------------

    @Test
    fun `a directory is one run without a selection, with its tree`() = runBlocking<Unit> {
        generator.measure(wholeRoot)

        val invocation = invocations.single()
        assertEquals("concat", invocation.arguments.first())
        assertNull(invocation.stdin)
        assertFalse("--no-tree" in invocation.arguments)
        assertEquals(root.toString(), invocation.arguments.last())
    }

    // --- a selection, with a cfc that takes files only -------------------------------------------

    @Test
    fun `selected files are handed over as they are, without asking cfc first`() = runBlocking<Unit> {
        generator.measure(selection(files = listOf("src/main.rs", "debug.log")))

        assertEquals(listOf("src/main.rs", "debug.log"), named(invocations.single()))
    }

    @Test
    fun `selected folders are resolved by a plan of cfc, and only what lies below them is kept`() = runBlocking<Unit> {
        // The plan of the fixture: .gitignore, big.txt, docs/guide.md, logo.png (left out), src/main.rs, src/sub/a.txt
        generator.measure(selection(files = listOf("big.txt"), directories = listOf("src")))

        assertEquals(listOf("plan", "concat"), commands)
        assertNull("the plan is one of the whole root", invocations[0].stdin)
        assertEquals(listOf("big.txt", "src/main.rs", "src/sub/a.txt"), named(invocations[1]))
    }

    @Test
    fun `a file the plan leaves out is not named, so it gets no marker in the document`() = runBlocking<Unit> {
        // As if src/main.rs were beyond the size limit: listed by the plan, but not for the document.
        val listed = "\"relative_path\":\"src/main.rs\",\"display_path\":\"project/src/main.rs\",\"size\":13,"
        planOutput = planOutput.replace(
            "$listed\"in_document\":true,\"skipped\":null",
            "$listed\"in_document\":false,\"skipped\":{\"reason\":\"too_large\",\"size\":13}",
        )
        assertTrue(planOutput.contains("too_large"))

        generator.measure(selection(directories = listOf("src")))

        assertEquals(listOf("src/sub/a.txt"), named(invocations.last()))
    }

    @Test
    fun `a folder is matched by its whole name, at any depth`() = runBlocking<Unit> {
        // "src/s" is no prefix of "src/sub/a.txt" as a path, and "sub" alone is not "src/sub".
        generator.measure(selection(directories = listOf("src/s", "sub", "doc")))
        assertEquals(emptyList<String>(), named(invocations.last()))

        generator.measure(selection(directories = listOf("src/sub")))
        assertEquals(listOf("src/sub/a.txt"), named(invocations.last()))
    }

    @Test
    fun `a file that is selected and lies below a selected folder is named once`() = runBlocking<Unit> {
        generator.measure(selection(files = listOf("src/main.rs"), directories = listOf("src")))

        assertEquals(listOf("src/main.rs", "src/sub/a.txt"), named(invocations.last()))
    }

    @Test
    fun `the plan that resolves the folders and the run have the same filters`() = runBlocking<Unit> {
        val filters = CfcFilters(
            format = CfcFormat.XML,
            extensions = listOf("rs"),
            ignorePatterns = listOf("target/"),
            contentContains = "main",
            respectIgnoreFiles = false,
            maxFileSizeBytes = 2048,
        )

        generator.measure(ContextRequest(ContextScope.Selection(root, emptyList(), listOf("src")), filters, alwaysIgnore = listOf(".git")))

        val shared = listOf("--format=xml", "--ext=rs", "--ignore=.git", "--ignore=target/", "--grep=main", "--no-ignore-files", "--max-file-size=2048")
        assertEquals(2, invocations.size)
        invocations.forEach { assertTrue("${it.arguments}", it.arguments.containsAll(shared)) }
    }

    // --- the tree --------------------------------------------------------------------------------

    @Test
    fun `a selection gets no tree from a cfc that knows only the tree of its root`() = runBlocking<Unit> {
        generator.measure(selection(files = listOf("src/main.rs"), filters = CfcFilters(includeTree = true)))
        generator.measure(selection(directories = listOf("src"), filters = CfcFilters(includeTree = true)))

        invocations.forEach { invocation ->
            assertTrue("${invocation.arguments}", "--no-tree" in invocation.arguments)
            assertFalse(invocation.arguments.any { it.startsWith("--tree") })
        }
    }

    @Test
    fun `a selection gets the tree of the selection from a cfc that can restrict it`() = runBlocking<Unit> {
        val later = generator(CfcCapabilities.TREE_SELECTION)
        later.measure(selection(files = listOf("src/main.rs")))

        val arguments = invocations.single().arguments
        assertTrue("--tree=selection" in arguments)
        assertFalse("--no-tree" in arguments)
    }

    @Test
    fun `no tree stays no tree, whatever cfc can do`() = runBlocking<Unit> {
        val later = generator(CfcCapabilities.TREE_SELECTION)
        later.measure(selection(files = listOf("a"), filters = CfcFilters(includeTree = false)))

        val arguments = invocations.single().arguments
        assertTrue("--no-tree" in arguments)
        assertFalse(arguments.any { it.startsWith("--tree") })
    }

    // --- a selection, with a cfc that takes directories ------------------------------------------

    @Test
    fun `a cfc that takes directories is handed them as they are, in one run`() = runBlocking<Unit> {
        val later = generator(CfcCapabilities.DIRECTORIES_IN_FILES)
        later.measure(selection(files = listOf("big.txt"), directories = listOf("src", "docs")))

        assertEquals(listOf("concat"), commands)
        assertEquals(listOf("big.txt", "src", "docs"), named(invocations.single()))
    }

    @Test
    fun `the request says what its cfc can do, and the cfc is not asked again`() = runBlocking<Unit> {
        // The client of this test is a cfc without the later abilities; the request was made for one that has them.
        generator(CfcCapabilities.DIRECTORIES_IN_FILES).measure(selection(directories = listOf("src")))

        assertEquals(listOf("concat"), commands)
        assertEquals(listOf("src"), named(invocations.single()))
    }

    @Test
    fun `a whole root needs no list, whatever cfc can do`() = runBlocking<Unit> {
        val later = generator(CfcCapabilities.DIRECTORIES_IN_FILES, CfcCapabilities.TREE_SELECTION)
        later.measure(wholeRoot)

        val invocation = invocations.single()
        assertNull(invocation.stdin)
        assertFalse("the tree of a whole root is the tree of the project", invocation.arguments.any { it.startsWith("--tree") || it == "--no-tree" })
    }

    @Test
    fun `folders that cfc reports as ignored are named when there is nothing to embed`() {
        // The answers of a real cfc that was given nothing but a directory an ignore file names.
        val later = generator(CfcCapabilities.DIRECTORIES_IN_FILES, CfcCapabilities.TREE_SELECTION)
        concatOutput = Fixtures.text("next-concat-ignored.json")
        planOutput = Fixtures.text("next-plan-directories.json").replace("\"selected\":3", "\"selected\":0")
        val ignored = selection(directories = listOf("target"))

        val copied = assertThrows(NothingToEmbedException::class.java) { runBlocking { later.render(ignored, maxOutputBytes = null) } }
        val saved = assertThrows(NothingToEmbedException::class.java) { runBlocking { later.save(ignored, earlierFile()) } }

        assertEquals(listOf("project/target"), copied.emptyDirectories)
        assertEquals(listOf("project/.git", "project/target"), saved.emptyDirectories)
        assertEquals("the document was asked for once, the file never", listOf("concat", "plan"), commands)
    }

    @Test
    fun `an ignore file above the root that hides everything is named when there is nothing to embed`() {
        concatOutput = Fixtures.text("next-concat-ignored-from-above.json")
        planOutput = Fixtures.text("next-plan-ignored-from-above.json")

        val copied = assertThrows(NothingToEmbedException::class.java) { runBlocking { generator.render(wholeRoot, maxOutputBytes = null) } }
        val saved = assertThrows(NothingToEmbedException::class.java) { runBlocking { generator.save(wholeRoot, earlierFile()) } }
        val savedNew = assertThrows(NothingToEmbedException::class.java) { runBlocking { generator.save(wholeRoot, newFile()) } }

        listOf(copied, saved, savedNew).forEach { failure ->
            assertEquals(listOf("/work/above/.gitignore"), failure.ignoreFilesAbove)
            assertEquals(emptyList<String>(), failure.emptyDirectories)
        }
        // A preview is still answered, and carries the warning for whoever shows it.
        assertEquals("/work/above/.gitignore", runBlocking { generator.preview(wholeRoot) }.warnings.single().path)
    }

    @Test
    fun `folders without a file in the plan are named when there is nothing to embed, by a cfc that takes files only`() {
        val failure = assertThrows(NothingToEmbedException::class.java) {
            runBlocking { generator.render(selection(directories = listOf("build", "node_modules")), maxOutputBytes = null) }
        }

        // Shown as cfc would show them: from the name of the root, with the separators of the platform.
        assertEquals(listOf(shown("project/build"), shown("project/node_modules")), failure.emptyDirectories)
    }

    // --- nothing to embed ------------------------------------------------------------------------

    @Test
    fun `folders that hold no file for a document are not made a document of`() {
        // The plan lists nothing below "build": as for a folder an ignore file names.
        val nothing = selection(directories = listOf("build"))

        assertThrows(NothingToEmbedException::class.java) { runBlocking { generator.render(nothing, maxOutputBytes = null) } }
        assertThrows(NothingToEmbedException::class.java) { runBlocking { generator.save(nothing, newFile()) } }

        assertEquals("only the plans that resolved the folder ran", listOf("plan", "plan"), commands)
    }

    @Test
    fun `a preview and a count of nothing are still answered, with nothing`() = runBlocking<Unit> {
        generator.preview(selection(directories = listOf("build")))

        assertEquals(listOf("plan", "plan"), commands)
        assertEquals(emptyList<String>(), named(invocations.last()))
    }

    // --- saving: an earlier file is never replaced by a document without a file ------------------

    private fun earlierFile(): Path = temporary.newFile("out.txt").toPath().also { Files.writeString(it, "the document of an earlier run") }

    private fun newFile(): Path = temporary.root.toPath().resolve("new.txt")

    @Test
    fun `where there is an earlier file, cfc is asked what it would select before it is asked to write`() = runBlocking<Unit> {
        generator.save(wholeRoot, earlierFile())

        assertEquals(listOf("plan", "concat"), commands)
    }

    @Test
    fun `an earlier file is not written over if the run would select nothing`() {
        planOutput = planOutput.replace("\"selected\":5", "\"selected\":0")
        val earlier = earlierFile()

        assertThrows(NothingToEmbedException::class.java) { runBlocking { generator.save(wholeRoot, earlier) } }
        assertThrows(NothingToEmbedException::class.java) {
            runBlocking { generator.save(selection(files = listOf("a.txt"), filters = CfcFilters(extensions = listOf("rs"))), earlier) }
        }

        assertEquals("cfc was asked what it would select, and not to write", listOf("plan", "plan"), commands)
        assertEquals("the document of an earlier run", Files.readString(earlier))
    }

    @Test
    fun `where there is no earlier file, the run is made at once, without a plan`() = runBlocking<Unit> {
        generator.save(wholeRoot, newFile())
        generator.save(selection(files = listOf("a.txt"), filters = CfcFilters(contentContains = "TODO")), newFile())

        assertEquals("the project is scanned, and searched, once", listOf("concat", "concat"), commands)
    }

    @Test
    fun `a new file that turned out to hold no file is removed again`() {
        concatOutput = concatOutput.replace(Regex("\"embedded\":\\d+"), "\"embedded\":0")
        val file = newFile()
        // What cfc does when it is asked to write: the fake writes nothing, so the test does.
        val writing = FakeProcessRunner { invocation ->
            if (invocation.arguments.first() == "concat") Files.writeString(file, "a header and a tree")
            FakeProcessRunner.Answer(0, concatOutput)
        }
        val version = VersionInfo(1, "0.0.0", emptySet(), emptySet(), emptySet(), CfcCapabilities.REQUIRED)
        val generator = ContextGenerator(CfcClient({ VerifiedBinary(Path.of("/opt/cfc"), bundled = false, version) }, CfcExecutor(writing)))

        assertThrows(NothingToEmbedException::class.java) { runBlocking { generator.save(wholeRoot, file) } }

        assertFalse(Files.exists(file))
    }

    @Test
    fun `folders that were resolved to files need no second question, whatever is there`() = runBlocking<Unit> {
        generator.save(selection(directories = listOf("src")), earlierFile())

        assertEquals(listOf("plan", "concat"), commands)
    }

    @Test
    fun `a document that holds the content of no file is not handed out`() {
        concatOutput = Fixtures.text("concat-document.json").replace(Regex("\"embedded\":\\d+"), "\"embedded\":0")

        assertThrows(NothingToEmbedException::class.java) { runBlocking { generator.render(wholeRoot, maxOutputBytes = null) } }
    }

    // --- the use cases ---------------------------------------------------------------------------

    @Test
    fun `the patterns that are always ignored come on top of the filters, each once`() = runBlocking<Unit> {
        val request = ContextRequest(ContextScope.Directory(root), CfcFilters(ignorePatterns = listOf("build/", ".git")), alwaysIgnore = listOf(".git", ".idea/"))

        generator.preview(request)

        assertEquals(listOf("--ignore=.git", "--ignore=.idea/", "--ignore=build/"), invocations.single().arguments.filter { it.startsWith("--ignore") })
    }

    @Test
    fun `each use case is the cfc run it stands for`() = runBlocking<Unit> {
        val output = earlierFile()
        concatOutput = Fixtures.text("concat-document.json")

        generator.preview(wholeRoot)
        generator.measure(wholeRoot)
        generator.render(wholeRoot, maxOutputBytes = 1000)
        generator.save(wholeRoot, output)

        val (preview, measure, render, _, save) = invocations.map { it.arguments }
        assertEquals("plan", preview.first())
        assertFalse(measure.any { it == "--include-document" || it.startsWith("--output") })
        assertTrue(render.containsAll(listOf("--include-document", "--tokens", "--max-output=1000")))
        assertTrue(save.containsAll(listOf("--output=$output", "--tokens")))
        assertFalse("a file has no size limit", save.any { it.startsWith("--max-output") })
        assertTrue("the tokens are always counted", measure.contains("--tokens"))
    }

    @Test
    fun `a result lists what its use needs, not every file`() = runBlocking<Unit> {
        concatOutput = Fixtures.text("concat-document.json")

        assertEquals(6, generator.preview(wholeRoot).files.size)
        assertEquals(listOf("project/logo.png"), generator.render(wholeRoot, maxOutputBytes = null).files.map { it.displayPath })
    }
    // --- the changed files, and a budget of tokens ------------------------------------------------

    private fun changedFiles(changes: ChangedFiles = ChangedFiles(), tokenBudget: Long? = null) =
        ContextRequest(ContextScope.Directory(root), CfcFilters(), capabilities = capabilities, changed = changes, tokenBudget = tokenBudget)

    @Test
    fun `the changed files of a root are one run of the root, which cfc narrows down itself`() = runBlocking<Unit> {
        concatOutput = Fixtures.text("changed-concat.json")

        generator.render(changedFiles(ChangedFiles(since = "main", diff = true)), maxOutputBytes = null)

        val invocation = invocations.single()
        assertTrue(invocation.arguments.containsAll(listOf("--changed", "--since=main", "--diff")))
        assertNull("git tells the files; the plugin names none", invocation.stdin)
        assertFalse("the tree is the one cfc gives such a run: that of the changed files", invocation.arguments.any { it.startsWith("--tree") || it == "--no-tree" })
    }

    @Test
    fun `a preview, a count, a copy and a save of the changed files ask for the same changes`() = runBlocking<Unit> {
        concatOutput = Fixtures.text("changed-concat.json")
        planOutput = Fixtures.text("changed-plan.json")
        val request = changedFiles(ChangedFiles(since = "v1"), tokenBudget = 8000)

        generator.preview(request)
        generator.measure(request)
        generator.render(request, maxOutputBytes = null)
        generator.save(request, earlierFile())

        assertEquals(5, invocations.size)
        invocations.forEach { invocation ->
            assertTrue(invocation.toString(), invocation.arguments.containsAll(listOf("--changed", "--since=v1", "--token-budget=8000")))
        }
    }

    @Test
    fun `where nothing has changed there is no document, and the failure says that this is why`() {
        concatOutput = Fixtures.text("changed-concat.json").replace(Regex("\"files\":\\[.*?],\"warnings\""), "\"files\":[],\"warnings\"")
            .replace("\"embedded\":4,\"skipped\":1", "\"embedded\":0,\"skipped\":0")
        planOutput = Fixtures.text("changed-plan.json").replace("\"selected\":4,\"left_out\":1", "\"selected\":0,\"left_out\":0")
        val changes = ChangedFiles(since = "main")

        val copied = assertThrows(NothingToEmbedException::class.java) { runBlocking { generator.render(changedFiles(changes), maxOutputBytes = null) } }
        val saved = assertThrows(NothingToEmbedException::class.java) { runBlocking { generator.save(changedFiles(changes), earlierFile()) } }

        assertEquals(changes, copied.changed)
        assertEquals(changes, saved.changed)
        assertNull(copied.tokenBudget)
        assertEquals("the file was not asked for", listOf("concat", "plan"), commands)
    }

    @Test
    fun `changes without a file as it is now are still a document, as it says what has changed`() = runBlocking<Unit> {
        // All that changed was deleted: the document has the list of the changes, and the diff, and no file.
        concatOutput = Fixtures.text("changed-concat.json").replace("\"embedded\":4,\"skipped\":1", "\"embedded\":0,\"skipped\":1")
        planOutput = Fixtures.text("changed-plan.json").replace("\"selected\":4,\"left_out\":1", "\"selected\":0,\"left_out\":1")

        assertEquals(0, generator.render(changedFiles(ChangedFiles(diff = true)), maxOutputBytes = null).embeddedCount)
        generator.save(changedFiles(ChangedFiles(diff = true)), earlierFile())

        assertEquals(listOf("concat", "plan", "concat"), commands)
    }

    @Test
    fun `no other run says that nothing has changed`() {
        concatOutput = Fixtures.text("concat-document.json").replace(Regex("\"embedded\":\\d+"), "\"embedded\":0")

        val failure = assertThrows(NothingToEmbedException::class.java) { runBlocking { generator.render(wholeRoot, maxOutputBytes = null) } }

        assertNull(failure.changed)
        assertNull(failure.tokenBudget)
    }

    @Test
    fun `a budget is the budget of every run of a request, and no run has one unasked`() = runBlocking<Unit> {
        concatOutput = Fixtures.text("budget-concat.json")
        planOutput = Fixtures.text("budget-plan.json")
        val request = wholeRoot.copy(tokenBudget = 150)

        generator.preview(request)
        generator.measure(request)
        generator.save(request, newFile())
        generator.measure(wholeRoot)

        assertEquals(listOf(true, true, true, false), invocations.map { "--token-budget=150" in it.arguments })
    }

    @Test
    fun `a run with a budget tells how many files did not fit, also where it keeps none of them`() = runBlocking<Unit> {
        concatOutput = Fixtures.text("budget-concat.json")
        planOutput = Fixtures.text("budget-plan.json")
        val request = wholeRoot.copy(tokenBudget = 150)

        val copied = generator.render(request, maxOutputBytes = null)

        assertEquals(2, copied.overBudgetCount)
        assertEquals(150L, copied.tokenBudget)
        assertEquals(2, generator.preview(request).overBudgetCount)
    }

    @Test
    fun `where not one file fits the budget there is no document, and the failure names the budget`() {
        concatOutput = Fixtures.text("budget-concat.json").replace("\"embedded\":3", "\"embedded\":0")
        planOutput = Fixtures.text("budget-plan.json").replace("\"selected\":3", "\"selected\":0")
        val request = wholeRoot.copy(tokenBudget = 150)

        val copied = assertThrows(NothingToEmbedException::class.java) { runBlocking { generator.render(request, maxOutputBytes = null) } }
        val saved = assertThrows(NothingToEmbedException::class.java) { runBlocking { generator.save(request, earlierFile()) } }

        assertEquals(150L, copied.tokenBudget)
        assertEquals(150L, saved.tokenBudget)
    }

    @Test
    fun `the plan that resolves the folders of a selection lists every file below them, changed and fitting or not`() = runBlocking<Unit> {
        val request = selection(directories = listOf("src")).copy(changed = ChangedFiles(), tokenBudget = 150)

        generator.measure(request)

        val (resolving, run) = invocations
        assertFalse(resolving.arguments.any { it == "--changed" || it.startsWith("--token-budget") })
        assertTrue(run.arguments.containsAll(listOf("--changed", "--token-budget=150")))
        assertEquals(listOf("src/main.rs", "src/sub/a.txt"), named(run))
    }
    @Test
    fun `no estimate is made of a request with a budget, whose plan would read every file again`() = runBlocking<Unit> {
        assertNull(generator.estimate(wholeRoot.copy(tokenBudget = 150)))
        assertEquals("cfc was not run", emptyList<String>(), commands)

        assertEquals(5185L, generator.estimate(wholeRoot))
    }
    @Test
    fun `the files a copy names are those that were skipped, not those a budget left out`() = runBlocking<Unit> {
        concatOutput = Fixtures.text("budget-concat.json")

        val copied = generator.render(wholeRoot.copy(tokenBudget = 150), maxOutputBytes = null)

        assertEquals(listOf("logo.png"), copied.files.map { it.relativePath })
        assertEquals("and how many it left out is known all the same", 2, copied.overBudgetCount)
    }
    // --- a project that is not trusted: no link is followed out of it -----------------------------

    @Test
    fun `a request that keeps to its project keeps to it in every run, also in the plan that only resolves folders`() = runBlocking<Unit> {
        val kept = selection(directories = listOf("src")).copy(keepToProject = true)

        generator.preview(kept)
        generator.measure(kept)
        generator.render(kept, maxOutputBytes = null)
        generator.save(kept, earlierFile())
        generator.estimate(wholeRoot.copy(keepToProject = true))

        assertEquals(9, invocations.size)
        invocations.forEach { assertTrue(it.toString(), "--keep-to-project" in it.arguments) }
    }

    @Test
    fun `no other request has a run keep to its project`() = runBlocking<Unit> {
        generator.preview(selection(directories = listOf("src")))
        generator.render(wholeRoot, maxOutputBytes = null)

        assertFalse(invocations.any { "--keep-to-project" in it.arguments })
    }
}
