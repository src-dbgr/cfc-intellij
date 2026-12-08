package io.github.srcdbgr.cfc.integration

import com.intellij.testFramework.ApplicationRule
import io.github.srcdbgr.cfc.client.CfcClient
import io.github.srcdbgr.cfc.client.args.CfcInvocation
import io.github.srcdbgr.cfc.client.binary.BundleManifest
import io.github.srcdbgr.cfc.client.binary.CfcBinaryVerifier
import io.github.srcdbgr.cfc.client.binary.VerifiedBinary
import io.github.srcdbgr.cfc.client.exec.CfcExecutor
import io.github.srcdbgr.cfc.client.model.BinaryProblem
import io.github.srcdbgr.cfc.client.model.CfcBinaryException
import io.github.srcdbgr.cfc.client.model.CfcCapabilities
import io.github.srcdbgr.cfc.client.model.CfcCommand
import io.github.srcdbgr.cfc.client.model.CfcErrorKind
import io.github.srcdbgr.cfc.client.model.CfcFailedException
import io.github.srcdbgr.cfc.client.model.CfcFilters
import io.github.srcdbgr.cfc.client.model.CfcFormat
import io.github.srcdbgr.cfc.client.model.CfcOptions
import io.github.srcdbgr.cfc.client.model.ChangeKind
import io.github.srcdbgr.cfc.client.model.ChangedFiles
import io.github.srcdbgr.cfc.client.model.ConcatDestination
import io.github.srcdbgr.cfc.client.model.FileChange
import io.github.srcdbgr.cfc.client.model.FileFilter
import io.github.srcdbgr.cfc.client.model.ProgressEvent
import io.github.srcdbgr.cfc.client.model.SkipReason
import io.github.srcdbgr.cfc.client.model.WarningKind
import io.github.srcdbgr.cfc.client.process.CfcProcessRunner
import io.github.srcdbgr.cfc.client.process.PlatformProcessRunner
import io.github.srcdbgr.cfc.client.process.ProcessObserver
import io.github.srcdbgr.cfc.client.process.ProcessResult
import io.github.srcdbgr.cfc.context.ContextGenerator
import io.github.srcdbgr.cfc.context.ContextRequest
import io.github.srcdbgr.cfc.context.ContextScope
import io.github.srcdbgr.cfc.context.ContextScopes
import io.github.srcdbgr.cfc.context.NothingToEmbedException
import io.github.srcdbgr.cfc.context.ProjectPlaces
import io.github.srcdbgr.cfc.context.ScopeResolution
import io.github.srcdbgr.cfc.context.SelectedItem
import io.github.srcdbgr.cfc.testing.Git
import io.github.srcdbgr.cfc.testing.SampleProject
import io.github.srcdbgr.cfc.testing.TestCfc
import io.github.srcdbgr.cfc.testing.shown
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.ClassRule
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.Reader
import java.nio.file.Files
import java.nio.file.Path
import kotlin.time.Duration.Companion.seconds

/**
 * The client against the real cfc: the binary the build bundles for this machine (see [TestCfc]),
 * run as the plugin runs it, on a project in a temporary directory.
 *
 * The application is needed by the process API of the platform (interrupting a process goes
 * through one of its services), not by the client.
 */
class CfcIntegrationTest {
    companion object {
        @ClassRule
        @JvmField
        val application = ApplicationRule()

        private val WINDOWS = System.getProperty("os.name").startsWith("Windows")
        private val ALL = FileFilter { true }
    }

    @get:Rule
    val temporary = TemporaryFolder()

    private lateinit var project: SampleProject
    private lateinit var outside: Path
    private lateinit var executable: Path
    private lateinit var binary: VerifiedBinary

    /** The process ids of runs that were made to end and did not end the way a cancelled cfc does. */
    private val killed = mutableListOf<Long>()

    /** What was run, in order: the arguments of every invocation. */
    private val invocations = mutableListOf<List<String>>()
    private val runner = PlatformProcessRunner()
    private val executor = CfcExecutor(
        object : CfcProcessRunner {
            override suspend fun <T> run(
                executable: Path,
                invocation: CfcInvocation,
                observer: ProcessObserver,
                readStdout: (Reader) -> T,
            ): ProcessResult<T> = runner.run(
                executable.also { synchronized(invocations) { invocations += invocation.arguments } },
                invocation,
                object : ProcessObserver by observer {
                    override fun onLeftUntidy(pid: Long) {
                        synchronized(killed) { killed += pid }
                        observer.onLeftUntidy(pid)
                    }
                },
                readStdout,
            )
        },
    )
    private lateinit var client: CfcClient

    @Before
    fun setUp() {
        executable = TestCfc.executable()
        // The real path: cfc names the root as it was given, and the comparisons below are exact.
        val base = temporary.root.toPath().toRealPath()
        project = SampleProject(Files.createDirectory(base.resolve("project")))
        outside = Files.createDirectory(base.resolve("outside"))
        binary = runBlocking { VerifiedBinary(executable, bundled = true, CfcBinaryVerifier(executor).verify(executable)) }
        client = CfcClient({ binary }, executor)
    }

    private val options get() = CfcOptions(project.root, filters = CfcFilters(ignorePatterns = listOf(".git")))

    private fun CfcOptions.with(change: CfcFilters.() -> CfcFilters) = copy(filters = filters.change())

    private suspend fun plan(options: CfcOptions) = client.plan(options, ALL)

    private suspend fun concat(
        options: CfcOptions,
        destination: ConcatDestination,
        countTokens: Boolean = false,
        maxOutputBytes: Long? = null,
        onProgress: ((ProgressEvent) -> Unit)? = null,
    ) = client.concat(CfcCommand.Concat(options, destination, countTokens, maxOutputBytes), ALL, onProgress)

    private fun temporaryFiles(directory: Path): List<String> =
        Files.list(directory).use { files -> files.map { it.fileName.toString() }.filter { it.endsWith(".tmp") }.toList() }

    // --- the executable --------------------------------------------------------------------------

    @Test
    fun `the bundled cfc is the version the build pins, and passes the verification`() {
        assertEquals(1, binary.version.schemaVersion)
        assertEquals(emptySet<String>(), binary.capabilities.missingRequired)
        if (System.getenv("CFC_TEST_BINARY") == null) assertEquals(BundleManifest.load().cfcVersion, binary.version.version)
    }

    @Test
    fun `a program that is no cfc does not pass the verification`() {
        val impostor = Path.of(System.getProperty("java.home"), "bin", if (WINDOWS) "java.exe" else "java")

        val problem = assertThrows(CfcBinaryException::class.java) { runBlocking { CfcBinaryVerifier(executor).verify(impostor) } }.problem

        assertTrue(problem.toString(), problem is BinaryProblem.NotRunnable)
    }

    @Test
    fun `a program that writes without end is given up on at once, ended, and not collected`() {
        val endless = Path.of("/usr/bin/yes")
        assumeTrue("needs a program that never stops writing", Files.isExecutable(endless))
        val before = Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() }

        val problem = runBlocking {
            withTimeout(30.seconds) {
                try {
                    CfcBinaryVerifier(executor).verify(endless)
                    null
                } catch (e: CfcBinaryException) {
                    e.problem
                }
            }
        }

        assertTrue(problem.toString(), problem is BinaryProblem.NotRunnable)
        val grown = Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() } - before
        assertTrue("the heap grew by $grown bytes", grown < 64L * 1024 * 1024)
    }

    // --- plan ------------------------------------------------------------------------------------

    @Test
    fun `plan lists what a run would embed, with the ignore files respected`() = runBlocking<Unit> {
        val plan = plan(options)

        assertEquals(project.root.toString(), plan.root)
        assertEquals(
            listOf(".gitignore", "README.md", "docs/guide.md", "logo.png", "src/main.rs", "src/util/strings.rs"),
            plan.files.map { it.relativePath },
        )
        assertEquals(5, plan.selectedCount)
        assertEquals(1, plan.leftOutCount)
        assertEquals(SkipReason.BINARY, plan.files.single { it.relativePath == "logo.png" }.skipped?.reason)
        assertEquals(project.root.resolve("src/main.rs").toString(), plan.files.single { it.relativePath == "src/main.rs" }.path)
    }

    @Test
    fun `the filters select`() = runBlocking<Unit> {
        fun selected(change: CfcFilters.() -> CfcFilters) =
            runBlocking { plan(options.with(change)).files.filter { it.inDocument }.map { it.relativePath } }

        assertEquals(listOf("src/main.rs", "src/util/strings.rs"), selected { copy(extensions = listOf("rs")) })
        assertEquals(listOf("docs/guide.md"), selected { copy(includePatterns = listOf("docs/")) })
        assertEquals(listOf(".gitignore", "README.md", "docs/guide.md"), selected { copy(ignorePatterns = listOf(".git", "src/")) })
        assertEquals(listOf("docs/guide.md"), selected { copy(nameContains = "GUIDE") })
        assertEquals(emptyList<String>(), selected { copy(nameContains = "GUIDE", caseSensitive = true) })
        assertEquals(listOf("src/util/strings.rs"), selected { copy(contentContains = "TODO") })
        assertEquals(listOf("README.md", "docs/guide.md"), selected { copy(maxFileSizeBytes = 12) })
        assertTrue("debug.log" in selected { copy(respectIgnoreFiles = false) })
    }

    @Test
    fun `a plan of thousands of files is read as a stream, and holds what the caller keeps`() = runBlocking<Unit> {
        project.grow(directories = 20, filesPerDirectory = 500, bytesPerFile = 8)

        val plan = client.plan(options, FileFilter.first(3))

        assertEquals(10_005, plan.selectedCount)
        assertEquals(3, plan.files.size)
    }

    // --- concat ----------------------------------------------------------------------------------

    @Test
    fun `concat writes the document to a file and reports what it holds`() = runBlocking<Unit> {
        val output = outside.resolve("context.md")

        val result = concat(options.with { copy(format = CfcFormat.MARKDOWN) }, ConcatDestination.ToFile(output), countTokens = true)

        assertEquals(output.toString(), result.output)
        assertEquals("markdown", result.format)
        assertEquals(Files.size(output), result.bytes)
        assertEquals(5, result.embeddedCount)
        assertEquals(listOf(shown("project/logo.png")), result.skippedFiles.map { it.displayPath })
        assertNull(result.document)
        assertNotNull(result.tokens)
        val document = Files.readString(output)
        assertTrue(document.contains("fn main() {}"))
        assertFalse(document.contains("ignored by .gitignore"))
        assertEquals(emptyList<String>(), temporaryFiles(outside))
    }

    @Test
    fun `concat hands the document over in the result`() = runBlocking<Unit> {
        val result = concat(options.with { copy(includeTree = false, includeHeader = false) }, ConcatDestination.InResult)

        val document = checkNotNull(result.document)
        assertEquals(result.bytes, document.toByteArray(Charsets.UTF_8).size.toLong())
        assertTrue(document, document.contains(shown("project/src/main.rs")))
        assertFalse(document.contains("DIRECTORY TREE"))
        assertNull(result.output)
        assertNull("tokens are counted only when asked for", result.tokens)
    }

    @Test
    fun `concat without a destination measures the same document`() = runBlocking<Unit> {
        val pinned = options.with { copy(includeHeader = false) }

        val measured = concat(pinned, ConcatDestination.Measure, countTokens = true)
        val rendered = concat(pinned, ConcatDestination.InResult, countTokens = true)

        assertNull(measured.document)
        assertEquals(rendered.bytes, measured.bytes)
        assertEquals(rendered.tokens, measured.tokens)
    }

    @Test
    fun `progress reports every file of the document, in order`() = runBlocking<Unit> {
        val events = mutableListOf<ProgressEvent>()

        val result = concat(options, ConcatDestination.Measure) { synchronized(events) { events += it } }

        val files = events.filterIsInstance<ProgressEvent.File>()
        assertEquals((1..5).toList(), files.map { it.index })
        assertTrue(files.all { it.total == 5 })
        assertEquals(result.files.filter { it.inDocument }.map { it.displayPath }, files.map { it.displayPath })
        assertEquals(result.bytes, files.last().bytes)
    }

    // --- a selection -----------------------------------------------------------------------------

    @Test
    fun `a selection is embedded as named, whatever the names hold`() = runBlocking<Unit> {
        val names = buildList {
            add("src/main.rs")
            add("docs/with space.md")
            add("docs/ümläut ✓.md")
            add("-starts-with-dash.md")
            // A line end in a name is why the list is NUL-terminated; Windows has no such names.
            if (!WINDOWS) add("docs/two\nlines.md")
        }
        names.drop(1).forEach { project.write(it, "content of a selected file\n") }

        val result = concat(options.copy(files = names), ConcatDestination.InResult)

        assertEquals(names.sorted(), result.files.map { it.relativePath!! }.sorted())
        assertEquals(names.size, result.embeddedCount)
        assertFalse(result.document!!.contains("# Sample"))
    }

    @Test
    fun `a selection of thousands of files fits, as it is not a command line`() = runBlocking<Unit> {
        project.grow(directories = 10, filesPerDirectory = 500, bytesPerFile = 16)
        val names = (0 until 10).flatMap { d -> (0 until 500).map { f -> "large/d$d/f$f.txt" } }
        assertTrue("longer than any command line may be", names.sumOf { it.length + 1 } > 64 * 1024)

        assertEquals(5000, client.plan(options.copy(files = names), FileFilter { false }).selectedCount)
    }

    @Test
    fun `a selection reports what could not be embedded`() = runBlocking<Unit> {
        val result = concat(options.copy(files = listOf("logo.png", "gone.txt", "debug.log", "src/main.rs")), ConcatDestination.Measure)

        val reasons = result.files.associate { it.relativePath to it.skipped?.reason }
        assertEquals(SkipReason.BINARY, reasons["logo.png"])
        assertEquals(SkipReason.UNREADABLE, reasons["gone.txt"])
        assertNull("a file that is named is taken, also if an ignore file names it", reasons["debug.log"])
        assertNull(reasons["src/main.rs"])
        assertNotNull(result.files.single { it.relativePath == "gone.txt" }.skipped?.message)
    }

    @Test
    fun `an empty selection selects no file`() = runBlocking<Unit> {
        assertEquals(0, plan(options.copy(files = emptyList())).selectedCount)
    }

    // --- the use cases, from a selection on disk to the document ---------------------------------

    /** `repo/` with a `.gitignore`, and in it `backend/`, the directory a project would be opened at. */
    private fun repositoryWithBackend(): Pair<Path, Path> {
        val repository = Files.createDirectory(outside.resolve("repo"))
        Files.createDirectory(repository.resolve(".git"))
        Files.writeString(repository.resolve(".git/HEAD"), "ref: refs/heads/main\n")
        Files.writeString(repository.resolve(".gitignore"), ".env\ntarget/\n*.pem\n")
        Files.writeString(repository.resolve("README.md"), "# Repository\n")
        val backend = SampleProject(Files.createDirectory(repository.resolve("backend"))).apply {
            write(".env", "SECRET=1\n")
            write("target/out.txt", "build output\n")
            write("certs/server.pem", "-----BEGIN PRIVATE KEY-----\n")
        }
        return repository to backend.root
    }

    private fun request(scope: ContextScope, filters: CfcFilters = CfcFilters()) =
        ContextRequest(scope, filters, alwaysIgnore = listOf(".git"), capabilities = binary.capabilities)

    @Test
    fun `a project below the root of its repository does not leak what the repository ignores`() = runBlocking<Unit> {
        val (repository, backend) = repositoryWithBackend()
        val generator = ContextGenerator(client)

        // "This directory", as the tool window says it, for the cfc under test: a part of the repository for one
        // that reads no ignore file above its root, the root itself for one that does.
        val readsAbove = binary.capabilities.ignoreFilesAbove
        val asDirectory = ContextScopes().ofDirectory(backend, readsAbove)
        assertEquals(if (readsAbove) ContextScope.Directory(backend) else ContextScope.Selection(repository, emptyList(), listOf("backend")), asDirectory)

        val result = generator.render(request(asDirectory), maxOutputBytes = null)

        val document = checkNotNull(result.document)
        assertTrue(document.contains("fn main() {}"))
        listOf("SECRET=1", "build output", "PRIVATE KEY", "ref: refs/heads").forEach { ignored ->
            assertFalse("the document holds '$ignored'", document.contains(ignored))
        }
        assertEquals(5, result.embeddedCount)

        // cfc 0.6.0 reads no ignore file above its root, which is why the plugin must not root a run below the
        // repository; a later cfc reads them, and for it the root of the repository is the root that names
        // the files as the repository does. Either way the document above is the same.
        val fromBelow = concat(CfcOptions(backend, filters = CfcFilters(ignorePatterns = listOf(".git"))), ConcatDestination.InResult)
        assertEquals(!binary.capabilities.directoriesInFiles, fromBelow.document!!.contains("SECRET=1"))
    }

    @Test
    fun `a selected folder is embedded as cfc sees it from the root, with named files added`() = runBlocking<Unit> {
        project.write("src/generated.log", "ignored by the .gitignore of the root\n")
        val generator = ContextGenerator(client)
        val scope = ContextScope.Selection(project.root, files = listOf("README.md"), directories = listOf("src"))

        val result = generator.render(request(scope), maxOutputBytes = null)

        assertEquals(3, result.embeddedCount)
        assertEquals(listOf("README.md", "src/main.rs", "src/util/strings.rs"), generator.preview(request(scope)).files.map { it.relativePath })
        assertNotNull(result.tokens)
    }

    @Test
    fun `a document of one small file is small and does not carry the tree of the root`() = runBlocking<Unit> {
        project.grow(directories = 20, filesPerDirectory = 200, bytesPerFile = 8)
        val generator = ContextGenerator(client)
        val oneFile = ContextScope.Selection(project.root, files = listOf("README.md"), directories = emptyList())

        val result = generator.render(request(oneFile, CfcFilters(includeTree = true, includeHeader = false)), maxOutputBytes = null)

        assertTrue("${result.bytes} bytes for a file of 9", result.bytes < 512)
        // The whole root, which is what a tree is for, has it.
        val whole = generator.measure(request(ContextScope.Directory(project.root), CfcFilters(includeTree = true)))
        assertTrue(whole.bytes > 50_000)
    }

    @Test
    fun `a folder that an ignore file names holds nothing for a document, and none is produced`() = runBlocking<Unit> {
        val generator = ContextGenerator(client)
        val ignoredFolder = request(ContextScope.Selection(project.root, files = emptyList(), directories = listOf("build")))
        val output = outside.resolve("context.txt")
        Files.writeString(output, "the document of an earlier run")

        assertThrows(NothingToEmbedException::class.java) { runBlocking { generator.render(ignoredFolder, maxOutputBytes = null) } }
        assertThrows(NothingToEmbedException::class.java) { runBlocking { generator.save(ignoredFolder, output) } }

        assertEquals("the document of an earlier run", Files.readString(output))
        assertEquals(0, generator.preview(ignoredFolder).selectedCount)

        // A file of that folder that is named is embedded: who names a file means it.
        val namedFile = request(ContextScope.Selection(project.root, files = listOf("build/out.txt"), directories = emptyList()))
        assertTrue(generator.render(namedFile, maxOutputBytes = null).document!!.contains("ignored by .gitignore"))
    }

    @Test
    fun `filters that leave nothing of a selection produce no document either`() = runBlocking<Unit> {
        val generator = ContextGenerator(client)
        val output = outside.resolve("context.txt")
        val nothing = request(ContextScope.Selection(project.root, listOf("README.md"), emptyList()), CfcFilters(extensions = listOf("rs")))

        assertThrows(NothingToEmbedException::class.java) { runBlocking { generator.render(nothing, maxOutputBytes = null) } }
        assertThrows(NothingToEmbedException::class.java) { runBlocking { generator.save(nothing, output) } }

        assertFalse(Files.exists(output))
    }

    // --- a cfc that takes directories and restricts its tree (the tests of the other branch) -----

    @Test
    fun `a cfc that takes directories is handed the selection as it is, in one run that does not plan the root`() = runBlocking<Unit> {
        assumeTrue("needs a cfc with directories_in_files", binary.capabilities.directoriesInFiles)
        project.write("src/generated.log", "ignored by the .gitignore of the root\n")
        val generator = ContextGenerator(client)
        val scope = ContextScope.Selection(project.root, files = listOf("README.md"), directories = listOf("src", "docs"))
        invocations.clear()

        val result = generator.render(request(scope), maxOutputBytes = null)

        assertEquals(listOf("concat"), invocations.map { it.first() })
        assertEquals(4, result.embeddedCount)
        val document = checkNotNull(result.document)
        assertTrue(document.contains("fn main() {}"))
        assertTrue(document.contains("# Guide"))
        assertFalse(document.contains("ignored by the .gitignore of the root"))
    }

    @Test
    fun `a selection gets the tree of what is embedded from a cfc that can restrict it`() = runBlocking<Unit> {
        assumeTrue("needs a cfc with tree_selection", binary.capabilities.treeSelection)
        project.grow(directories = 20, filesPerDirectory = 200, bytesPerFile = 8)
        val generator = ContextGenerator(client)
        val scope = ContextScope.Selection(project.root, files = listOf("README.md"), directories = listOf("src/util"))
        invocations.clear()

        val result = generator.render(request(scope, CfcFilters(includeTree = true, includeHeader = false)), maxOutputBytes = null)

        assertTrue(invocations.single().toString(), "--tree=selection" in invocations.single())
        val document = checkNotNull(result.document)
        assertTrue(document, document.contains("DIRECTORY TREE"))
        assertTrue(document, document.contains("strings.rs"))
        assertFalse("the tree lists what is not embedded", document.contains("main.rs") || document.contains("large"))
        assertTrue("${result.bytes} bytes", result.bytes < 1024)

        // Without a tree the same selection is the same run minus the tree.
        val bare = generator.render(request(scope, CfcFilters(includeTree = false, includeHeader = false)), maxOutputBytes = null)
        assertTrue("--no-tree" in invocations.last())
        assertFalse(bare.document!!.contains("DIRECTORY TREE"))
    }

    @Test
    fun `a folder that an ignore file names is reported as ignored by a cfc that takes directories`() = runBlocking<Unit> {
        assumeTrue("needs a cfc with directories_in_files", binary.capabilities.directoriesInFiles)
        val generator = ContextGenerator(client)
        val output = outside.resolve("context.txt")

        // Beside a folder that holds files, the ignored one is a skipped entry of the result ...
        val mixed = generator.render(request(ContextScope.Selection(project.root, emptyList(), listOf("src", "build"))), maxOutputBytes = null)
        assertEquals(2, mixed.embeddedCount)
        assertEquals(listOf(shown("project/build") to SkipReason.IGNORED), mixed.skippedFiles.map { it.displayPath to it.skipped?.reason })
        assertEquals("what is compared has / on every system", listOf("build"), mixed.skippedFiles.map { it.relativePath })

        // ... and alone it is the reason why there is no document.
        val alone = request(ContextScope.Selection(project.root, emptyList(), listOf("build")))
        val copied = assertThrows(NothingToEmbedException::class.java) { runBlocking { generator.render(alone, maxOutputBytes = null) } }
        val saved = assertThrows(NothingToEmbedException::class.java) { runBlocking { generator.save(alone, output) } }
        assertEquals(listOf(shown("project/build")), copied.emptyDirectories)
        assertEquals(listOf(shown("project/build")), saved.emptyDirectories)
        assertFalse(Files.exists(output))
    }

    @Test
    fun `a project in a home directory that is a repository is run from the project, and an ignore file there that hides everything is named`() = runBlocking<Unit> {
        assumeTrue("needs a cfc with ignore_files_above", binary.capabilities.ignoreFilesAbove)
        // home/ is a repository (dotfiles) whose .gitignore ignores everything; the project has no .git of its own.
        val home = Files.createDirectory(outside.resolve("home"))
        Files.createDirectory(home.resolve(".git"))
        val ignoreFile = Files.writeString(home.resolve(".gitignore"), "*\n")
        Files.writeString(home.resolve("private.txt"), "not for a document\n")
        val notes = SampleProject(Files.createDirectories(home.resolve("dev/notes"))).root
        val scopes = ContextScopes(home = home)
        val generator = ContextGenerator(client)

        val resolution = scopes.ofSelection(listOf(SelectedItem(notes.resolve("src"), isDirectory = true)), ProjectPlaces(notes), ignoreFilesAbove = true)

        val scope = (resolution as ScopeResolution.Resolved).scope
        assertEquals("the root is the project, not the home directory", notes, scope.root)
        invocations.clear()
        val failure = assertThrows(NothingToEmbedException::class.java) { runBlocking { generator.render(request(scope), maxOutputBytes = null) } }
        assertEquals(listOf(ignoreFile.toString()), failure.ignoreFilesAbove)
        assertTrue("cfc was run on the home directory: $invocations", invocations.all { it.last() == notes.toString() })

        // Without that rule in the ignore file, the document is headed by the project, not by the home directory.
        Files.writeString(ignoreFile, "private.txt\n")
        val document = generator.render(request(scope, CfcFilters(includeHeader = false)), maxOutputBytes = null).document!!
        assertTrue(document, document.contains(shown("notes/src/main.rs")))
        assertFalse(document, document.contains(shown("home/dev/notes")))
        assertFalse(document, document.contains("private.txt"))
    }

    @Test
    fun `a root whose every entry is hidden by an ignore file above it yields no document, and the ignore file is named`() = runBlocking<Unit> {
        assumeTrue("needs a cfc that reads the ignore files above its root", binary.capabilities.directoriesInFiles)
        // The plugin roots a run at the repository, so it does not make such a run itself; a cfc may still say so.
        val repository = Files.createDirectory(outside.resolve("above"))
        Files.createDirectory(repository.resolve(".git"))
        val ignoreFile = Files.writeString(repository.resolve(".gitignore"), "*\n")
        val inner = SampleProject(Files.createDirectory(repository.resolve("inner"))).root
        val generator = ContextGenerator(client)
        val everything = request(ContextScope.Directory(inner))

        val copied = assertThrows(NothingToEmbedException::class.java) { runBlocking { generator.render(everything, maxOutputBytes = null) } }
        val saved = assertThrows(NothingToEmbedException::class.java) { runBlocking { generator.save(everything, outside.resolve("new.txt")) } }

        assertEquals(listOf(ignoreFile.toString()), copied.ignoreFilesAbove)
        assertEquals(listOf(ignoreFile.toString()), saved.ignoreFilesAbove)
        assertFalse(Files.exists(outside.resolve("new.txt")))
        val preview = generator.preview(everything)
        assertEquals(0, preview.selectedCount)
        assertEquals(WarningKind.IGNORED_FROM_ABOVE, preview.warnings.single().kind)
    }

    @Test
    fun `the data of a repository is not listed by a cfc that knows it, with or without the pattern`() = runBlocking<Unit> {
        assumeTrue("needs a cfc after 0.6.0", binary.capabilities.directoriesInFiles)
        project.write(".git/HEAD", "ref: refs/heads/main\n")

        val withoutPattern = plan(CfcOptions(project.root))
        val withPattern = plan(options)

        assertFalse(withoutPattern.files.any { it.relativePath!!.startsWith(".git/") })
        assertEquals(withoutPattern.files.map { it.relativePath }, withPattern.files.map { it.relativePath })
    }

    @Test
    fun `what the cfc under test can do is what the client knows about`() {
        // A cfc that announces an ability the plugin has a use for runs through the other branch of the
        // tests above; this only keeps the names in view when the bundled version is raised.
        val known = CfcCapabilities.REQUIRED + CfcCapabilities.DIRECTORIES_IN_FILES + CfcCapabilities.TREE_SELECTION + CfcCapabilities.IGNORE_FILES_ABOVE +
            CfcCapabilities.CHANGED + CfcCapabilities.TOKEN_BUDGET + CfcCapabilities.KEEP_TO_PROJECT
        println("cfc ${binary.version.version} features: ${binary.version.features}; unknown to the plugin: ${binary.version.features - known}")
    }

    // --- the changed files (a cfc that can tell them, and the git of the machine) ------------------

    /** Makes the project a repository with one commit, then changes it: a file of every kind of change. */
    private fun changedProject() {
        assumeTrue("the cfc under test cannot tell changed files", binary.capabilities.changed)
        Git.assumeInstalled()
        Git.commitAll(project.root)
        project.write("src/main.rs", "fn main() { println!(\"changed\"); }\n")
        Files.delete(project.root.resolve("docs/guide.md"))
        Git.run(project.root, "mv", "src/util/strings.rs", "src/util/text.rs")
        project.write("src/new.rs", "pub fn new() {}\n")
        project.write("src/added.rs", "pub fn added() {}\n")
        Git.run(project.root, "add", "src/added.rs")
        project.write("build/changed.txt", "ignored by .gitignore\n")
    }

    private fun changed(since: String? = null, diff: Boolean = false) = options.copy(changed = ChangedFiles(since, diff))

    @Test
    fun `the changed files are those git tells, each with what became of it, and nothing that has not changed`() = runBlocking<Unit> {
        changedProject()

        val result = concat(changed(), ConcatDestination.InResult)

        assertEquals(
            mapOf(
                "docs/guide.md" to FileChange(ChangeKind.DELETED, "deleted"),
                "src/added.rs" to FileChange(ChangeKind.ADDED, "added"),
                "src/main.rs" to FileChange(ChangeKind.MODIFIED, "modified"),
                "src/new.rs" to FileChange(ChangeKind.UNTRACKED, "untracked"),
                "src/util/text.rs" to FileChange(ChangeKind.RENAMED, "renamed", from = "src/util/strings.rs"),
            ),
            result.files.associate { it.relativePath to it.change },
        )
        assertEquals(SkipReason.DELETED, result.files.single { it.skipped != null }.skipped?.reason)
        assertEquals(4, result.embeddedCount)
        val document = result.document!!
        assertTrue(document, document.contains("println!(\"changed\")"))
        assertFalse("a file that has not changed", document.contains("# Sample"))
        assertFalse("no diff unless it is asked for", document.contains("diff --git"))
        // The plan of the run lists the same files.
        assertEquals(result.files.map { it.relativePath to it.change }, plan(changed()).files.map { it.relativePath to it.change })
    }

    @Test
    fun `the diff shows how the files have changed, in the document`() = runBlocking<Unit> {
        changedProject()

        val document = concat(changed(diff = true), ConcatDestination.InResult).document!!

        assertTrue(document, document.contains("diff --git a/src/main.rs b/src/main.rs"))
        assertTrue(document, document.contains("-fn main() {}"))
        assertTrue(document, document.contains("+fn main() { println!(\"changed\"); }"))
    }

    @Test
    fun `since a branch, the changes are what the work has committed since it left the branch, and what is not committed yet`() = runBlocking<Unit> {
        assumeTrue("the cfc under test cannot tell changed files", binary.capabilities.changed)
        Git.assumeInstalled()
        Git.commitAll(project.root)
        Git.run(project.root, "checkout", "-q", "-b", "work")
        project.write("src/main.rs", "fn main() { /* committed on the branch */ }\n")
        Git.run(project.root, "commit", "-q", "-am", "work")
        project.write("README.md", "# Sample, not committed yet\n")

        val sinceLastCommit = plan(changed())
        val sinceMain = plan(changed(since = "main"))

        assertEquals(listOf("README.md"), sinceLastCommit.files.map { it.relativePath })
        assertEquals(listOf("README.md", "src/main.rs"), sinceMain.files.map { it.relativePath })
    }

    @Test
    fun `where nothing has changed the run lists no file, and the use case makes no document of it`() = runBlocking<Unit> {
        assumeTrue("the cfc under test cannot tell changed files", binary.capabilities.changed)
        Git.assumeInstalled()
        Git.commitAll(project.root)
        val request = ContextRequest(ContextScope.Directory(project.root), CfcFilters(), capabilities = binary.capabilities, changed = ChangedFiles())

        assertEquals(emptyList<String?>(), plan(changed()).files.map { it.relativePath })
        val failure = runCatching { ContextGenerator(client).render(request, maxOutputBytes = null) }.exceptionOrNull()

        assertEquals(ChangedFiles(), (failure as NothingToEmbedException).changed)
    }

    @Test
    fun `changes that leave no file as it is now are still a document of the changes`() = runBlocking<Unit> {
        assumeTrue("the cfc under test cannot tell changed files", binary.capabilities.changed)
        Git.assumeInstalled()
        Git.commitAll(project.root)
        Files.delete(project.root.resolve("docs/guide.md"))
        val request = ContextRequest(ContextScope.Directory(project.root), CfcFilters(), capabilities = binary.capabilities, changed = ChangedFiles(diff = true))

        val result = ContextGenerator(client).render(request, maxOutputBytes = null)

        assertEquals(0, result.embeddedCount)
        assertTrue(result.document, result.document!!.contains("-# Guide"))
    }

    @Test
    fun `a revision that names no commit is refused, also one that reads like an option`() = runBlocking<Unit> {
        changedProject()

        listOf("no-such-branch", "--output=${outside.resolve("written-by-git.txt")}").forEach { revision ->
            val failure = failure { plan(changed(since = revision)) }

            assertEquals(revision, CfcErrorKind.INVALID_REVISION, failure.error.kind)
            assertEquals(2, failure.exitCode)
        }
        assertEquals(emptyList<Path>(), Files.list(outside).use { it.toList() })
    }

    @Test
    fun `outside of a repository git cannot tell what has changed, and the failure says so`() = runBlocking<Unit> {
        assumeTrue("the cfc under test cannot tell changed files", binary.capabilities.changed)
        Git.assumeInstalled()
        assumeTrue("the temporary directory lies in a repository", generateSequence(project.root) { it.parent }.none { Files.exists(it.resolve(".git")) })

        val failure = failure { plan(changed()) }

        assertEquals(CfcErrorKind.GIT, failure.error.kind)
        assertEquals(1, failure.exitCode)
        assertEquals(project.root.toString(), failure.error.path)
    }

    // --- a run that keeps to its project (a cfc that can: 0.9.0 or newer) --------------------------

    @Test
    fun `a run that keeps to its project has the folder that was chosen for its root, and the ignore files of the repository above it still apply`() = runBlocking<Unit> {
        assumeTrue("the cfc under test cannot be told to keep to its project", binary.capabilities.keepToProject)
        // repo/.gitignore names .env; the project that is not trusted is repo/sub.
        val repository = Files.createDirectory(outside.resolve("repo"))
        Files.createDirectory(repository.resolve(".git"))
        Files.writeString(repository.resolve(".gitignore"), ".env\n")
        val sub = Files.createDirectory(repository.resolve("sub"))
        Files.writeString(sub.resolve(".env"), "SECRET=1\n")
        Files.writeString(sub.resolve("app.txt"), "the application\n")
        val scope = ContextScopes(home = outside.resolve("no-home")).ofDirectory(sub, ignoreFilesAbove = binary.capabilities.ignoreFilesAbove)
        val request = request(scope).copy(keepToProject = true)
        invocations.clear()

        val plan = ContextGenerator(client).preview(request)
        val document = ContextGenerator(client).render(request, maxOutputBytes = null).document!!

        assertEquals("the root is the folder, not its repository", sub, scope.root)
        assertTrue(invocations.toString(), invocations.all { "--keep-to-project" in it && it.last() == sub.toString() })
        assertEquals(listOf("app.txt"), plan.files.filter { it.inDocument }.map { it.relativePath })
        assertTrue(document, document.contains("the application"))
        assertFalse("what the repository ignores was embedded", document.contains("SECRET"))
    }

    @Test
    fun `a run that keeps to its project does not read a link that leads out of it, and says so`() = runBlocking<Unit> {
        assumeTrue("the cfc under test cannot be told to keep to its project", binary.capabilities.keepToProject)
        assumeFalse("links are made as on Unix", WINDOWS)
        val secret = Files.writeString(outside.resolve("secret.txt"), "not of the project\n")
        Files.createSymbolicLink(project.root.resolve("notes.txt"), secret)

        val kept = concat(options.copy(keepToProject = true), ConcatDestination.InResult)
        val followed = concat(options, ConcatDestination.InResult)

        assertFalse(kept.document, kept.document!!.contains("not of the project"))
        assertEquals(SkipReason.LINK_OUT_OF_PROJECT, kept.files.single { it.relativePath == "notes.txt" }.skipped?.reason)
        // Without the option cfc reads the link, which is why the option is asked for.
        assertTrue(followed.document, followed.document!!.contains("not of the project"))
    }

    // --- a budget of tokens (a cfc that keeps one) -------------------------------------------------

    private fun budgetProject() {
        assumeTrue("the cfc under test keeps no budget of tokens", binary.capabilities.tokenBudget)
        project.write("large.txt", "one word after another ".repeat(2000))
    }

    @Test
    fun `a document with a budget holds the files that fit, and the run tells which did not`() = runBlocking<Unit> {
        budgetProject()
        val events = mutableListOf<ProgressEvent>()

        val result = concat(options.copy(tokenBudget = 400), ConcatDestination.InResult) { synchronized(events) { events += it } }

        assertEquals(400L, result.tokenBudget)
        assertTrue("the run has counted the tokens, unasked", result.tokens!!.count in 1..400)
        assertEquals(listOf("large.txt"), result.files.filter { it.skipped?.reason == SkipReason.OVER_BUDGET }.map { it.relativePath })
        assertEquals(1, result.overBudgetCount)
        assertFalse(result.document!!.contains("one word after another"))
        assertTrue(result.document, result.document!!.contains("fn main() {}"))
        // The fitting is a phase of the progress, before the files of the document.
        val fit = events.filterIsInstance<ProgressEvent.Fit>().last()
        assertEquals(fit.total, fit.offered)
        assertEquals(result.embeddedCount, fit.taken)
    }

    @Test
    fun `a plan with a budget says what the run will say`() = runBlocking<Unit> {
        budgetProject()
        val budget = options.with { copy(includeHeader = false) }.copy(tokenBudget = 400)

        val plan = plan(budget)
        val run = concat(budget, ConcatDestination.Measure)

        assertEquals(run.files, plan.files)
        assertEquals(run.tokens, plan.tokens)
        assertEquals(run.bytes, plan.estimatedBytes)
        assertEquals(400L, plan.tokenBudget)
        assertEquals(1, plan.overBudgetCount)
    }

    @Test
    fun `a budget the document does not fit even without a file is refused, with what it takes`() = runBlocking<Unit> {
        budgetProject()
        val output = outside.resolve("context.txt")

        val failure = failure { concat(options.copy(tokenBudget = 5), ConcatDestination.ToFile(output)) }

        assertEquals(CfcErrorKind.TOKEN_BUDGET_TOO_SMALL, failure.error.kind)
        assertEquals(3, failure.exitCode)
        assertEquals(5L, failure.error.tokenBudget)
        assertTrue(failure.error.tokensNeeded!! > 5)
        assertFalse(Files.exists(output))
    }

    @Test
    fun `where not one file fits the budget no document is made, and the budget is named as the reason`() = runBlocking<Unit> {
        budgetProject()
        // Room for the header and nothing else: no tree, and one file that is far too large.
        val request = ContextRequest(
            ContextScope.Selection(project.root, files = listOf("large.txt"), directories = emptyList()),
            CfcFilters(includeTree = false),
            capabilities = binary.capabilities,
            tokenBudget = 200,
        )
        val earlier = Files.writeString(outside.resolve("earlier.txt"), "the document of an earlier run")

        val copied = runCatching { ContextGenerator(client).render(request, maxOutputBytes = null) }.exceptionOrNull()
        val saved = runCatching { ContextGenerator(client).save(request, earlier) }.exceptionOrNull()

        assertEquals(200L, (copied as NothingToEmbedException).tokenBudget)
        assertEquals(200L, (saved as NothingToEmbedException).tokenBudget)
        assertEquals("the document of an earlier run", Files.readString(earlier))
    }

    // --- failures --------------------------------------------------------------------------------

    @Test
    fun `a document beyond the limit is refused with the limit, and nothing is written`() = runBlocking<Unit> {
        val output = outside.resolve("context.txt")

        val failure = failure { concat(options, ConcatDestination.ToFile(output), maxOutputBytes = 64) }

        assertEquals(CfcErrorKind.OUTPUT_TOO_LARGE, failure.error.kind)
        assertEquals(3, failure.exitCode)
        assertEquals(64L, failure.error.limit)
        assertFalse(Files.exists(output))
        assertEquals(emptyList<String>(), temporaryFiles(outside))
    }

    @Test
    fun `a document within the limit passes`() = runBlocking<Unit> {
        val size = concat(options.with { copy(includeHeader = false) }, ConcatDestination.Measure).bytes

        concat(options.with { copy(includeHeader = false) }, ConcatDestination.InResult, maxOutputBytes = size)
    }

    @Test
    fun `arguments cfc does not accept are a usage error`() = runBlocking<Unit> {
        // The typed options cannot express a wrong option name; a size that is none is as far as they go.
        val failure = failure { plan(options.with { copy(maxFileSizeBytes = -1) }) }

        assertEquals(CfcErrorKind.USAGE, failure.error.kind)
        assertEquals(2, failure.exitCode)
    }

    @Test
    fun `a pattern that is no glob is refused with the pattern`() = runBlocking<Unit> {
        val failure = failure { plan(options.with { copy(ignorePatterns = listOf("[")) }) }

        assertEquals(CfcErrorKind.INVALID_PATTERN, failure.error.kind)
        assertEquals("[", failure.error.pattern)
    }

    @Test
    fun `a selection outside the project is refused`() = runBlocking<Unit> {
        assertEquals(CfcErrorKind.OUTSIDE_PROJECT, failure { plan(options.copy(files = listOf("../outside/x.txt"))) }.error.kind)
    }

    @Test
    fun `a directory named as a file is refused by a cfc that takes files only`() = runBlocking<Unit> {
        assumeTrue(!binary.capabilities.directoriesInFiles)

        assertEquals(CfcErrorKind.NOT_A_FILE, failure { plan(options.copy(files = listOf("src"))) }.error.kind)
    }

    @Test
    fun `a root that is no directory, and an output that cannot be written`() = runBlocking<Unit> {
        assertEquals(CfcErrorKind.IO, failure { plan(CfcOptions(project.root.resolve("no-such-directory"))) }.error.kind)

        val unwritable = outside.resolve("no-such-directory/context.txt")
        assertEquals(CfcErrorKind.WRITE, failure { concat(options, ConcatDestination.ToFile(unwritable)) }.error.kind)
    }

    private suspend fun failure(action: suspend () -> Unit): CfcFailedException =
        try {
            action()
            throw AssertionError("cfc did not fail")
        } catch (e: CfcFailedException) {
            e
        }

    // --- cancellation ----------------------------------------------------------------------------

    @Test
    fun `cancelling a run ends cfc, with no output file and no temporary file left`() = runBlocking<Unit> {
        project.grow()
        val output = outside.resolve("context.txt")
        Files.writeString(output, "the document of an earlier run")
        val started = CompletableDeferred<Unit>()

        val run = CoroutineScope(Dispatchers.Default).async {
            concat(options, ConcatDestination.ToFile(output), countTokens = true) { event ->
                if (event is ProgressEvent.File) started.complete(Unit)
            }
        }
        withTimeout(60.seconds) { started.await() }
        // cfc is writing its temporary file beside the output file now.
        assertEquals(1, temporaryFiles(outside).size)

        withTimeout(30.seconds) { run.cancelAndJoin() }

        assertTrue(run.isCancelled)
        assertThrows(CancellationException::class.java) { runBlocking { run.await() } }
        // What counts, on every system: nothing is left behind, and the earlier document is whole.
        assertEquals("no temporary file is left", emptyList<String>(), temporaryFiles(outside))
        assertEquals("the earlier document is untouched", "the document of an earlier run", Files.readString(output))
        // How it got there: where a process can be interrupted, cfc ended by itself and tidied up. On Windows the
        // platform may not be able to deliver Ctrl-C; then the process is ended outright and the plugin removes
        // the temporary file, which is the documented fallback and is what the two assertions above have shown.
        if (!WINDOWS) assertEquals("cfc was interrupted and ended by itself; it was not killed", emptyList<Long>(), killed)
    }

    @Test
    fun `cancelling while the selection is still being handed over ends the run as well`() = runBlocking<Unit> {
        // Far more than a pipe holds: the write of the list is under way when the cancellation comes.
        val names = List(400_000) { "no/such/directory/$it/file-with-a-rather-long-name-$it.txt" }
        val run = CoroutineScope(Dispatchers.Default).async { plan(options.copy(files = names)) }

        delay(50)
        withTimeout(30.seconds) { run.cancelAndJoin() }

        assertTrue(run.isCancelled || run.isCompleted)
    }

    @Test
    fun `cancelling a plan ends it as well`() = runBlocking<Unit> {
        project.grow()
        val run = CoroutineScope(Dispatchers.Default).async { plan(options.with { copy(contentContains = "no file holds this") }) }

        delay(100)
        withTimeout(30.seconds) { run.cancelAndJoin() }

        // Either it was cancelled, or it was done before the cancellation came; it never hangs or fails otherwise.
        assertTrue(run.isCancelled || run.isCompleted)
    }
}
