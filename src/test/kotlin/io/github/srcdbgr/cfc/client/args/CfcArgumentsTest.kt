package io.github.srcdbgr.cfc.client.args

import io.github.srcdbgr.cfc.client.model.CfcCommand
import io.github.srcdbgr.cfc.client.model.CfcFilters
import io.github.srcdbgr.cfc.client.model.CfcFormat
import io.github.srcdbgr.cfc.client.model.CfcOptions
import io.github.srcdbgr.cfc.client.model.ChangedFiles
import io.github.srcdbgr.cfc.client.model.ConcatDestination
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Path

class CfcArgumentsTest {
    private val root = Path.of("/work/project")
    private val output = Path.of("/work/out.txt")
    private val defaults = CfcOptions(root)

    // As the platform writes the paths: the separators differ on Windows.
    private val rootArgument = root.toString()

    private fun options(filters: CfcFilters) = CfcOptions(root, filters = filters)

    @Test
    fun `a plan with the defaults is the command, the format and the root`() {
        val invocation = CfcArguments.of(CfcCommand.Plan(defaults))

        assertEquals(listOf("plan", "--json", "--format=plain", "--", rootArgument), invocation.arguments)
        assertNull(invocation.stdin)
    }

    @Test
    fun `every filter maps to its argument`() {
        val filters = CfcFilters(
            format = CfcFormat.MARKDOWN,
            extensions = listOf("rs", ".toml"),
            includePatterns = listOf("src/", "*.md"),
            ignorePatterns = listOf("target/"),
            nameContains = "main",
            contentContains = "TODO",
            caseSensitive = true,
            respectIgnoreFiles = false,
            maxFileSizeBytes = 1024,
            includeTree = false,
            includeHeader = false,
        )

        assertEquals(
            listOf(
                "plan", "--json",
                "--format=markdown",
                "--ext=rs", "--ext=.toml",
                "--include=src/", "--include=*.md",
                "--ignore=target/",
                "--name=main",
                "--grep=TODO",
                "--case-sensitive",
                "--no-ignore-files",
                "--max-file-size=1024",
                "--no-tree",
                "--no-header",
                "--", rootArgument,
            ),
            CfcArguments.of(CfcCommand.Plan(options(filters))).arguments,
        )
    }

    @Test
    fun `plan and concat share the options of the document`() {
        val options = options(CfcFilters(format = CfcFormat.XML, extensions = listOf("kt"), includeTree = false))
        val shared = listOf("--format=xml", "--ext=kt", "--no-tree", "--", rootArgument)

        assertEquals(listOf("plan", "--json") + shared, CfcArguments.of(CfcCommand.Plan(options)).arguments)
        assertEquals(listOf("concat", "--json") + shared, CfcArguments.of(CfcCommand.Concat(options, ConcatDestination.Measure)).arguments)
    }

    @Test
    fun `the destination of a concat decides between output file, document in the result, and neither`() {
        fun arguments(destination: ConcatDestination) = CfcArguments.of(CfcCommand.Concat(defaults, destination)).arguments

        assertTrue("--output=$output" in arguments(ConcatDestination.ToFile(output)))
        assertTrue("--include-document" in arguments(ConcatDestination.InResult))
        arguments(ConcatDestination.Measure).let { measure ->
            assertFalse(measure.any { it.startsWith("--output") || it == "--include-document" })
        }
    }

    @Test
    fun `tokens and the output limit belong to concat`() {
        val arguments = CfcArguments.of(
            CfcCommand.Concat(defaults, ConcatDestination.InResult, countTokens = true, maxOutputBytes = 4096),
        ).arguments

        assertEquals(
            listOf("concat", "--json", "--include-document", "--tokens", "--max-output=4096", "--format=plain", "--", rootArgument),
            arguments,
        )
    }

    @Test
    fun `the selection goes to standard input, NUL-terminated, and never into the arguments`() {
        val files = listOf("src/main.rs", "docs/with space.md", "odd\nname.txt", "ümlaut.txt")
        val invocation = CfcArguments.of(CfcCommand.Plan(defaults.copy(files = files)))

        assertEquals(listOf("plan", "--json", "--format=plain", "--files-from=-", "--null", "--", rootArgument), invocation.arguments)
        assertArrayEquals("src/main.rs\u0000docs/with space.md\u0000odd\nname.txt\u0000ümlaut.txt\u0000".toByteArray(Charsets.UTF_8), invocation.stdin)
    }

    @Test
    fun `an empty selection is a list that names nothing, not the absence of a list`() {
        val invocation = CfcArguments.of(CfcCommand.Plan(defaults.copy(files = emptyList())))

        assertTrue("--files-from=-" in invocation.arguments)
        assertArrayEquals(ByteArray(0), invocation.stdin)
    }

    @Test
    fun `the command line does not grow with the selection`() {
        val few = CfcArguments.of(CfcCommand.Plan(defaults.copy(files = listOf("a"))))
        val many = CfcArguments.of(CfcCommand.Plan(defaults.copy(files = List(100_000) { "dir/file$it.txt" })))

        assertEquals(few.arguments, many.arguments)
    }

    @Test
    fun `a tree of the selection is asked for as the scope of the tree`() {
        val arguments = CfcArguments.of(CfcCommand.Plan(defaults.copy(files = listOf("a"), treeOfSelection = true))).arguments

        assertEquals(listOf("plan", "--json", "--format=plain", "--tree=selection", "--files-from=-", "--null", "--", rootArgument), arguments)
    }

    @Test
    fun `no tree and a scope of the tree exclude each other for cfc, so only one of them is ever written`() {
        val arguments = CfcArguments.of(
            CfcCommand.Plan(CfcOptions(root, files = listOf("a"), filters = CfcFilters(includeTree = false), treeOfSelection = true)),
        ).arguments

        assertTrue("--no-tree" in arguments)
        assertFalse(arguments.any { it.startsWith("--tree") })
        // The default scope, the project, is not written: a cfc from before the option does not know it.
        assertFalse(CfcArguments.of(CfcCommand.Plan(defaults)).arguments.any { it.startsWith("--tree") })
    }

    @Test
    fun `a value that begins with a dash stays the value of its option`() {
        val arguments = CfcArguments.of(
            CfcCommand.Plan(options(CfcFilters(ignorePatterns = listOf("-x"), contentContains = "--help", nameContains = "-n"))),
        ).arguments

        assertTrue(arguments.containsAll(listOf("--ignore=-x", "--grep=--help", "--name=-n")))
        // The root comes after the end of the options, so no path is ever read as one.
        assertEquals(listOf("--", rootArgument), arguments.takeLast(2))
    }

    @Test
    fun `progress is asked for only where it is wanted`() {
        assertEquals("--progress", CfcArguments.of(CfcCommand.Plan(defaults), progress = true).arguments[2])
        assertFalse("--progress" in CfcArguments.of(CfcCommand.Plan(defaults)).arguments)
    }

    @Test
    fun `version`() {
        assertEquals(listOf("version", "--json"), CfcArguments.of(CfcCommand.Version).arguments)
    }
    // --- the changed files, and a budget of tokens (cfc 0.8.0) ------------------------------------

    @Test
    fun `the changed files are asked for with one option, and nothing is said of a diff or a revision nobody wants`() {
        val arguments = CfcArguments.of(CfcCommand.Plan(defaults.copy(changed = ChangedFiles()))).arguments

        assertEquals(listOf("plan", "--json", "--format=plain", "--changed", "--", rootArgument), arguments)
    }

    @Test
    fun `the revision the changes are told from and the diff come with the changed files`() {
        val arguments = CfcArguments.of(CfcCommand.Plan(defaults.copy(changed = ChangedFiles(since = "origin/main", diff = true)))).arguments

        assertEquals(listOf("--changed", "--since=origin/main", "--diff"), arguments.subList(3, 6))
    }

    @Test
    fun `a revision that begins with a dash stays the value of its option`() {
        val arguments = CfcArguments.of(CfcCommand.Plan(defaults.copy(changed = ChangedFiles(since = "--output=/etc/passwd")))).arguments

        assertTrue("--since=--output=/etc/passwd" in arguments)
        assertFalse(arguments.any { it.startsWith("--output") })
    }

    @Test
    fun `a budget of tokens is a number of tokens, for a plan and for a run`() {
        val budget = defaults.copy(tokenBudget = 100_000)

        assertTrue("--token-budget=100000" in CfcArguments.of(CfcCommand.Plan(budget)).arguments)
        assertTrue("--token-budget=100000" in CfcArguments.of(CfcCommand.Concat(budget, ConcatDestination.Measure)).arguments)
    }

    @Test
    fun `without them a run is the run it was before cfc could, for a cfc that cannot`() {
        val arguments = CfcArguments.of(CfcCommand.Concat(defaults, ConcatDestination.InResult, countTokens = true)).arguments

        assertFalse(arguments.any { it.startsWith("--changed") || it.startsWith("--since") || it == "--diff" || it.startsWith("--token-budget") })
    }

    @Test
    fun `the changed files of a selection are the selection on standard input and the option`() {
        val invocation = CfcArguments.of(CfcCommand.Plan(defaults.copy(files = listOf("src"), changed = ChangedFiles(), tokenBudget = 2000)))

        assertEquals(listOf("--changed", "--token-budget=2000", "--files-from=-", "--null", "--", rootArgument), invocation.arguments.drop(3))
        assertArrayEquals("src\u0000".toByteArray(), invocation.stdin)
    }
    @Test
    fun `a run that keeps to its project is told so with one option, and no other run says anything of it`() {
        val kept = defaults.copy(keepToProject = true)

        assertEquals(listOf("plan", "--json", "--format=plain", "--keep-to-project", "--", rootArgument), CfcArguments.of(CfcCommand.Plan(kept)).arguments)
        assertTrue("--keep-to-project" in CfcArguments.of(CfcCommand.Concat(kept, ConcatDestination.InResult)).arguments)
        assertFalse(CfcArguments.of(CfcCommand.Plan(defaults)).arguments.any { it.startsWith("--keep") })
    }
}
