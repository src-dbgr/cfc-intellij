package io.github.srcdbgr.cfc.context

import io.github.srcdbgr.cfc.client.CfcClient
import io.github.srcdbgr.cfc.client.CfcExecutor
import io.github.srcdbgr.cfc.client.VerifiedBinary
import io.github.srcdbgr.cfc.client.args.CfcInvocation
import io.github.srcdbgr.cfc.client.model.CfcFormat
import io.github.srcdbgr.cfc.client.model.VersionInfo
import io.github.srcdbgr.cfc.testing.FakeProcessRunner
import io.github.srcdbgr.cfc.testing.Fixtures
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Path

/** How a request becomes cfc invocations; cfc itself is a fake that answers with real outputs. */
class ContextGeneratorTest {
    private val root = Path.of("/work/project")
    private val runner = FakeProcessRunner { invocation ->
        FakeProcessRunner.Answer(0, Fixtures.text(if (invocation.arguments.first() == "plan") "plan.json" else "concat-file.json"))
    }
    private val binary = VerifiedBinary(Path.of("/opt/cfc"), bundled = false, VersionInfo(1, "0.6.0", emptySet(), emptySet(), emptySet(), emptySet()))
    private val generator = ContextGenerator(CfcClient({ binary }, CfcExecutor(runner)))

    private val invocations: List<CfcInvocation> get() = runner.calls.map { it.invocation }

    private fun files(invocation: CfcInvocation): List<String>? =
        invocation.stdin?.toString(Charsets.UTF_8)?.split('\u0000')?.filter { it.isNotEmpty() }

    @Test
    fun `a directory is one run without a selection`() = runBlocking<Unit> {
        generator.measure(ContextRequest(ContextScope.Directory(root), ContextFilters()))

        val invocation = invocations.single()
        assertEquals("concat", invocation.arguments.first())
        assertNull(invocation.stdin)
        assertEquals(root.toString(), invocation.arguments.last())
    }

    @Test
    fun `selected files are handed over as they are, without asking cfc first`() = runBlocking<Unit> {
        generator.measure(ContextRequest(ContextScope.Selection(root, listOf("src/main.rs", "debug.log"), emptyList()), ContextFilters()))

        assertEquals(listOf("src/main.rs", "debug.log"), files(invocations.single()))
    }

    @Test
    fun `selected folders are resolved by a plan of cfc, and only what lies below them is kept`() = runBlocking<Unit> {
        // The plan of the fixture: .gitignore, big.txt, docs/guide.md, logo.png, src/main.rs, src/sub/a.txt
        val scope = ContextScope.Selection(root, files = listOf("big.txt"), directories = listOf("src"))

        generator.measure(ContextRequest(scope, ContextFilters()))

        assertEquals(listOf("plan", "concat"), invocations.map { it.arguments.first() })
        assertNull("the plan is one of the whole root", invocations[0].stdin)
        assertEquals(listOf("big.txt", "src/main.rs", "src/sub/a.txt"), files(invocations[1]))
    }

    @Test
    fun `a folder is matched by its whole name, at any depth`() = runBlocking<Unit> {
        // "src/s" is no prefix of "src/sub/a.txt" as a path, and "sub" alone is not "src/sub".
        generator.measure(ContextRequest(ContextScope.Selection(root, emptyList(), listOf("src/s", "sub", "doc")), ContextFilters()))
        assertEquals(emptyList<String>(), files(invocations.last()))

        generator.measure(ContextRequest(ContextScope.Selection(root, emptyList(), listOf("src/sub")), ContextFilters()))
        assertEquals(listOf("src/sub/a.txt"), files(invocations.last()))
    }

    @Test
    fun `a file that is selected and lies below a selected folder is named once`() = runBlocking<Unit> {
        val scope = ContextScope.Selection(root, files = listOf("src/main.rs"), directories = listOf("src"))

        generator.measure(ContextRequest(scope, ContextFilters()))

        assertEquals(listOf("src/main.rs", "src/sub/a.txt"), files(invocations.last()))
    }

    @Test
    fun `the plan that resolves the folders and the run have the same filters`() = runBlocking<Unit> {
        val filters = ContextFilters(
            format = CfcFormat.XML,
            extensions = listOf("rs"),
            ignorePatterns = listOf("target/"),
            contentContains = "main",
            respectGitignore = false,
            maxFileSizeBytes = 2048,
            includeTree = false,
        )

        generator.measure(ContextRequest(ContextScope.Selection(root, emptyList(), listOf("src")), filters, alwaysIgnore = listOf(".git/")))

        val shared = listOf("--format=xml", "--ext=rs", "--ignore=.git/", "--ignore=target/", "--grep=main", "--no-ignore-files", "--max-file-size=2048", "--no-tree")
        invocations.forEach { assertTrue("${it.arguments}", it.arguments.containsAll(shared)) }
    }

    @Test
    fun `the patterns that are always ignored come on top of the filters, each once`() = runBlocking<Unit> {
        val request = ContextRequest(ContextScope.Directory(root), ContextFilters(ignorePatterns = listOf("build/", ".git/")), alwaysIgnore = listOf(".git/", ".idea/"))

        generator.preview(request)

        assertEquals(listOf("--ignore=.git/", "--ignore=.idea/", "--ignore=build/"), invocations.single().arguments.filter { it.startsWith("--ignore") })
    }

    @Test
    fun `empty texts are no filters`() = runBlocking<Unit> {
        generator.preview(ContextRequest(ContextScope.Directory(root), ContextFilters(nameContains = "", contentContains = "")))

        assertFalse(invocations.single().arguments.any { it.startsWith("--name") || it.startsWith("--grep") })
    }

    @Test
    fun `each use case is the cfc run it stands for`() = runBlocking<Unit> {
        val request = ContextRequest(ContextScope.Directory(root), ContextFilters())
        val output = Path.of("/work/out.txt")

        generator.preview(request)
        generator.measure(request)
        generator.render(request, maxOutputBytes = 1000)
        generator.render(request, maxOutputBytes = null)
        generator.save(request, output)

        val (preview, measure, limited, unlimited, save) = invocations.map { it.arguments }
        assertEquals("plan", preview.first())
        assertFalse(measure.any { it == "--include-document" || it.startsWith("--output") })
        assertTrue(limited.containsAll(listOf("--include-document", "--tokens", "--max-output=1000")))
        assertFalse(unlimited.any { it.startsWith("--max-output") })
        assertTrue(save.containsAll(listOf("--output=$output", "--tokens")))
        assertFalse("a file has no size limit", save.any { it.startsWith("--max-output") })
        assertTrue("the tokens are always counted", measure.contains("--tokens"))
    }
}
