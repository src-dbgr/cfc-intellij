package io.github.srcdbgr.cfc.integration

import com.intellij.testFramework.ApplicationRule
import io.github.srcdbgr.cfc.client.CfcClient
import io.github.srcdbgr.cfc.client.CfcExecutor
import io.github.srcdbgr.cfc.client.VerifiedBinary
import io.github.srcdbgr.cfc.client.binary.BundleManifest
import io.github.srcdbgr.cfc.client.binary.CfcBinaryVerifier
import io.github.srcdbgr.cfc.client.model.BinaryProblem
import io.github.srcdbgr.cfc.client.model.CfcBinaryException
import io.github.srcdbgr.cfc.client.model.CfcCommand
import io.github.srcdbgr.cfc.client.model.CfcErrorKind
import io.github.srcdbgr.cfc.client.model.CfcFailedException
import io.github.srcdbgr.cfc.client.model.CfcFormat
import io.github.srcdbgr.cfc.client.model.CfcOptions
import io.github.srcdbgr.cfc.client.model.ConcatDestination
import io.github.srcdbgr.cfc.client.model.ProgressEvent
import io.github.srcdbgr.cfc.client.model.SkipReason
import io.github.srcdbgr.cfc.client.process.CfcProcessRunner
import io.github.srcdbgr.cfc.client.process.PlatformProcessRunner
import io.github.srcdbgr.cfc.client.process.ProcessObserver
import io.github.srcdbgr.cfc.context.ContextFilters
import io.github.srcdbgr.cfc.context.ContextGenerator
import io.github.srcdbgr.cfc.context.ContextRequest
import io.github.srcdbgr.cfc.context.ContextScope
import io.github.srcdbgr.cfc.testing.SampleProject
import io.github.srcdbgr.cfc.testing.TestCfc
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
import org.junit.Before
import org.junit.ClassRule
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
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
    }

    @get:Rule
    val temporary = TemporaryFolder()

    private lateinit var project: SampleProject
    private lateinit var outside: Path
    private lateinit var executable: Path

    /** The process ids of runs that were cancelled and did not end the way a cancelled cfc does. */
    private val killed = mutableListOf<Long>()
    private val runner = PlatformProcessRunner()
    private val executor = CfcExecutor(
        CfcProcessRunner { executable, invocation, observer ->
            runner.run(
                executable,
                invocation,
                object : ProcessObserver by observer {
                    override fun onKilled(pid: Long) {
                        synchronized(killed) { killed += pid }
                        observer.onKilled(pid)
                    }
                },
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
        val binary = runBlocking { VerifiedBinary(executable, bundled = true, CfcBinaryVerifier(executor).verify(executable)) }
        client = CfcClient({ binary }, executor)
    }

    private val options get() = CfcOptions(project.root, ignorePatterns = listOf(".git/"))

    private fun temporaryFiles(directory: Path): List<String> =
        Files.list(directory).use { files -> files.map { it.fileName.toString() }.filter { it.endsWith(".tmp") }.toList() }

    // --- version ---------------------------------------------------------------------------------

    @Test
    fun `the bundled cfc is the version the build pins, and passes the verification`() = runBlocking<Unit> {
        val version = client.version()

        assertEquals(1, version.schemaVersion)
        assertTrue(version.features.containsAll(CfcBinaryVerifier.REQUIRED_FEATURES))
        if (System.getenv("CFC_TEST_BINARY") == null) {
            assertEquals(BundleManifest.load().cfcVersion, version.version)
        }
    }

    @Test
    fun `a program that is no cfc does not pass the verification`() {
        val impostor = Path.of(System.getProperty("java.home"), "bin", if (System.getProperty("os.name").startsWith("Windows")) "java.exe" else "java")

        val problem = assertThrows(CfcBinaryException::class.java) { runBlocking { CfcBinaryVerifier(executor).verify(impostor) } }.problem

        assertTrue(problem.toString(), problem is BinaryProblem.NotRunnable)
    }

    // --- plan ------------------------------------------------------------------------------------

    @Test
    fun `plan lists what a run would embed, with the ignore files respected`() = runBlocking<Unit> {
        val plan = client.plan(options)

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
        fun CfcOptions.selected() = runBlocking { client.plan(this@selected).files.filter { it.inDocument }.map { it.relativePath } }

        assertEquals(listOf("src/main.rs", "src/util/strings.rs"), options.copy(extensions = listOf("rs")).selected())
        assertEquals(listOf("docs/guide.md"), options.copy(includePatterns = listOf("docs/")).selected())
        assertEquals(listOf(".gitignore", "README.md", "docs/guide.md"), options.copy(ignorePatterns = listOf(".git/", "src/")).selected())
        assertEquals(listOf("docs/guide.md"), options.copy(nameContains = "GUIDE").selected())
        assertEquals(emptyList<String>(), options.copy(nameContains = "GUIDE", caseSensitive = true).selected())
        assertEquals(listOf("src/util/strings.rs"), options.copy(contentContains = "TODO").selected())
        assertEquals(listOf("README.md", "docs/guide.md"), options.copy(maxFileSizeBytes = 12).selected())
        assertTrue("debug.log" in options.copy(respectIgnoreFiles = false).selected())
    }

    // --- concat ----------------------------------------------------------------------------------

    @Test
    fun `concat writes the document to a file and reports what it holds`() = runBlocking<Unit> {
        val output = outside.resolve("context.md")

        val result = client.concat(CfcCommand.Concat(options.copy(format = CfcFormat.MARKDOWN), ConcatDestination.ToFile(output), countTokens = true))

        assertEquals(output.toString(), result.output)
        assertEquals("markdown", result.format)
        assertEquals(Files.size(output), result.bytes)
        assertEquals(5, result.embeddedCount)
        assertEquals(listOf("project/logo.png"), result.skippedFiles.map { it.displayPath })
        assertNull(result.document)
        val document = Files.readString(output)
        assertTrue(document.contains("fn main() {}"))
        assertFalse(document.contains("ignored by .gitignore"))
        assertEquals(emptyList<String>(), temporaryFiles(outside))

        // The token count of the run is the one cfc counts for the finished file.
        assertEquals(client.tokens(output).tokens, result.tokens)
    }

    @Test
    fun `concat hands the document over in the result`() = runBlocking<Unit> {
        val result = client.concat(CfcCommand.Concat(options.copy(includeTree = false, includeHeader = false), ConcatDestination.InResult))

        val document = checkNotNull(result.document)
        assertEquals(result.bytes, document.toByteArray(Charsets.UTF_8).size.toLong())
        assertTrue(document.contains("project/src/main.rs"))
        assertFalse(document.contains("DIRECTORY TREE"))
        assertNull(result.output)
        assertNull("tokens are counted only when asked for", result.tokens)
    }

    @Test
    fun `concat without a destination measures the same document`() = runBlocking<Unit> {
        val pinned = options.copy(includeHeader = false)

        val measured = client.concat(CfcCommand.Concat(pinned, ConcatDestination.Measure, countTokens = true))
        val rendered = client.concat(CfcCommand.Concat(pinned, ConcatDestination.InResult, countTokens = true))

        assertNull(measured.document)
        assertEquals(rendered.bytes, measured.bytes)
        assertEquals(rendered.tokens, measured.tokens)
    }

    @Test
    fun `progress reports every file of the document, in order`() = runBlocking<Unit> {
        val events = mutableListOf<ProgressEvent>()

        val result = client.concat(CfcCommand.Concat(options, ConcatDestination.Measure)) { synchronized(events) { events += it } }

        val files = events.filterIsInstance<ProgressEvent.File>()
        assertEquals((1..5).toList(), files.map { it.index })
        assertTrue(files.all { it.total == 5 })
        assertEquals(result.files.filter { it.inDocument }.map { it.displayPath }, files.map { it.displayPath })
        assertEquals(result.bytes, files.last().bytes)
    }

    // --- files-from ------------------------------------------------------------------------------

    @Test
    fun `a selection is embedded as named, whatever the names hold`() = runBlocking<Unit> {
        val names = buildList {
            add("src/main.rs")
            add("docs/with space.md")
            add("docs/ümläut ✓.md")
            add("-starts-with-dash.md")
            // A line end in a name is why the list is NUL-terminated; Windows has no such names.
            if (!System.getProperty("os.name").startsWith("Windows")) add("docs/two\nlines.md")
        }
        names.drop(1).forEach { project.write(it, "content of a selected file\n") }

        val result = client.concat(CfcCommand.Concat(options.copy(files = names), ConcatDestination.InResult))

        assertEquals(names.sorted(), result.files.map { it.relativePath!! }.sorted())
        assertEquals(names.size, result.embeddedCount)
        assertFalse(result.document!!.contains("# Sample"))
    }

    @Test
    fun `a selection of thousands of files fits, as it is not a command line`() = runBlocking<Unit> {
        project.grow(directories = 10, filesPerDirectory = 500, bytesPerFile = 16)
        val names = (0 until 10).flatMap { d -> (0 until 500).map { f -> "large/d$d/f$f.txt" } }
        assertTrue("longer than any command line may be", names.sumOf { it.length + 1 } > 64 * 1024)

        val plan = client.plan(options.copy(files = names))

        assertEquals(5000, plan.selectedCount)
    }

    @Test
    fun `a selection reports what could not be embedded`() = runBlocking<Unit> {
        val result = client.concat(
            CfcCommand.Concat(options.copy(files = listOf("logo.png", "gone.txt", "debug.log", "src/main.rs")), ConcatDestination.Measure),
        )

        val reasons = result.files.associate { it.relativePath to it.skipped?.reason }
        assertEquals(SkipReason.BINARY, reasons["logo.png"])
        assertEquals(SkipReason.UNREADABLE, reasons["gone.txt"])
        assertNull("a file that is named is taken, also if an ignore file names it", reasons["debug.log"])
        assertNull(reasons["src/main.rs"])
        assertNotNull(result.files.single { it.relativePath == "gone.txt" }.skipped?.message)
    }

    @Test
    fun `an empty selection selects no file`() = runBlocking<Unit> {
        assertEquals(0, client.plan(options.copy(files = emptyList())).selectedCount)
    }

    // --- the use cases over a selection ----------------------------------------------------------

    @Test
    fun `a selected folder is embedded as cfc sees it from the project root, with files added`() = runBlocking<Unit> {
        project.write("src/generated.log", "ignored by the .gitignore of the root\n")
        val generator = ContextGenerator(client)
        val scope = ContextScope.Selection(project.root, files = listOf("README.md"), directories = listOf("src"))

        val result = generator.render(ContextRequest(scope, ContextFilters(), alwaysIgnore = listOf(".git/")), maxOutputBytes = null)

        assertEquals(listOf("README.md", "src/main.rs", "src/util/strings.rs"), result.files.map { it.relativePath })
        assertEquals(result.files.map { it.relativePath }, generator.preview(ContextRequest(scope, ContextFilters())).files.map { it.relativePath })
        assertNotNull(result.tokens)
    }

    // --- failures --------------------------------------------------------------------------------

    @Test
    fun `a document beyond the limit is refused with the limit, and nothing is written`() = runBlocking<Unit> {
        val output = outside.resolve("context.txt")

        val failure = failure { client.concat(CfcCommand.Concat(options, ConcatDestination.ToFile(output), maxOutputBytes = 64)) }

        assertEquals(CfcErrorKind.OUTPUT_TOO_LARGE, failure.error.kind)
        assertEquals(3, failure.exitCode)
        assertEquals(64L, failure.error.limit)
        assertFalse(Files.exists(output))
        assertEquals(emptyList<String>(), temporaryFiles(outside))
    }

    @Test
    fun `a document within the limit passes`() = runBlocking<Unit> {
        val size = client.concat(CfcCommand.Concat(options.copy(includeHeader = false), ConcatDestination.Measure)).bytes

        client.concat(CfcCommand.Concat(options.copy(includeHeader = false), ConcatDestination.InResult, maxOutputBytes = size))
    }

    @Test
    fun `arguments cfc does not accept are a usage error`() = runBlocking<Unit> {
        // The typed options cannot express a wrong option name; a size that is none is as far as they go.
        val failure = failure { client.plan(options.copy(maxFileSizeBytes = -1)) }

        assertEquals(CfcErrorKind.USAGE, failure.error.kind)
        assertEquals(2, failure.exitCode)
    }

    @Test
    fun `a pattern that is no glob is refused with the pattern`() = runBlocking<Unit> {
        val failure = failure { client.plan(options.copy(ignorePatterns = listOf("["))) }

        assertEquals(CfcErrorKind.INVALID_PATTERN, failure.error.kind)
        assertEquals("[", failure.error.pattern)
    }

    @Test
    fun `a selection outside the project, and a directory named as a file, are refused`() = runBlocking<Unit> {
        assertEquals(CfcErrorKind.OUTSIDE_PROJECT, failure { client.plan(options.copy(files = listOf("../outside/x.txt"))) }.error.kind)
        assertEquals(CfcErrorKind.NOT_A_FILE, failure { client.plan(options.copy(files = listOf("src"))) }.error.kind)
    }

    @Test
    fun `a root that is no directory, and an output that cannot be written`() = runBlocking<Unit> {
        assertEquals(CfcErrorKind.IO, failure { client.plan(CfcOptions(project.root.resolve("no-such-directory"))) }.error.kind)

        val unwritable = outside.resolve("no-such-directory/context.txt")
        assertEquals(CfcErrorKind.WRITE, failure { client.concat(CfcCommand.Concat(options, ConcatDestination.ToFile(unwritable))) }.error.kind)
    }

    @Test
    fun `tokens of a text that is not UTF-8 cannot be counted`() = runBlocking<Unit> {
        val file = Files.write(outside.resolve("latin1.txt"), byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0xFD.toByte()))

        assertEquals(CfcErrorKind.INVALID_UTF8, failure { client.tokens(file) }.error.kind)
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
    fun `cancelling a run ends cfc cleanly, with no output file and no temporary file left`() = runBlocking<Unit> {
        project.grow()
        val output = outside.resolve("context.txt")
        Files.writeString(output, "the document of an earlier run")
        val started = CompletableDeferred<Unit>()

        val run = CoroutineScope(Dispatchers.Default).async {
            client.concat(CfcCommand.Concat(options, ConcatDestination.ToFile(output), countTokens = true)) { event ->
                if (event is ProgressEvent.File) started.complete(Unit)
            }
        }
        withTimeout(60.seconds) { started.await() }
        // cfc is writing its temporary file beside the output file now.
        assertEquals(1, temporaryFiles(outside).size)

        withTimeout(30.seconds) { run.cancelAndJoin() }

        assertTrue(run.isCancelled)
        assertEquals("cfc was interrupted and ended by itself; it was not killed", emptyList<Long>(), killed)
        assertThrows(CancellationException::class.java) { runBlocking { run.await() } }
        assertEquals("no temporary file is left", emptyList<String>(), temporaryFiles(outside))
        assertEquals("the earlier document is untouched", "the document of an earlier run", Files.readString(output))
    }

    @Test
    fun `cancelling a plan ends it as well`() = runBlocking<Unit> {
        project.grow()
        val run = CoroutineScope(Dispatchers.Default).async { client.plan(options.copy(contentContains = "no file holds this")) }

        delay(100)
        withTimeout(30.seconds) { run.cancelAndJoin() }

        // Either it was cancelled, or it was done before the cancellation came; it never hangs or fails otherwise.
        assertTrue(run.isCancelled || run.isCompleted)
    }
}
