package io.github.srcdbgr.cfc.context

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.file.Path

class ContextScopesTest {
    private val project = Path.of("/work/project").toAbsolutePath()

    private fun file(path: String) = SelectedItem(project.resolve(path), isDirectory = false)

    private fun directory(path: String) = SelectedItem(project.resolve(path), isDirectory = true)

    private fun scope(vararg items: SelectedItem) = ContextScopes.ofSelection(items.toList(), project)

    @Test
    fun `nothing selected is no scope`() {
        assertNull(scope())
    }

    @Test
    fun `files of the project are taken from the project root, by their relative paths`() {
        assertEquals(
            ContextScope.Selection(project, files = listOf("README.md", "src/main/App.kt"), directories = emptyList()),
            scope(file("src/main/App.kt"), file("README.md")),
        )
    }

    @Test
    fun `a folder of the project is a selection below the project root, not a root of its own`() {
        // The .gitignore of the project applies only to a run from the project root.
        assertEquals(
            ContextScope.Selection(project, files = emptyList(), directories = listOf("src/main")),
            scope(directory("src/main")),
        )
    }

    @Test
    fun `files and folders mix`() {
        assertEquals(
            ContextScope.Selection(project, files = listOf("build.gradle.kts"), directories = listOf("docs", "src")),
            scope(directory("src"), file("build.gradle.kts"), directory("docs")),
        )
    }

    @Test
    fun `what lies below a selected folder is already selected`() {
        assertEquals(
            ContextScope.Selection(project, files = listOf("README.md"), directories = listOf("src")),
            scope(directory("src"), file("src/main/App.kt"), directory("src/main"), file("README.md")),
        )
    }

    @Test
    fun `the project root itself is everything`() {
        assertEquals(ContextScope.Directory(project), scope(directory("")))
        assertEquals(ContextScope.Directory(project), scope(file("README.md"), directory(""), directory("src")))
    }

    @Test
    fun `an item that is selected twice counts once, however its path is written`() {
        val twice = SelectedItem(project.resolve("src/../src/App.kt"), isDirectory = false)

        assertEquals(
            ContextScope.Selection(project, files = listOf("src/App.kt"), directories = emptyList()),
            scope(file("src/App.kt"), twice),
        )
    }

    @Test
    fun `a single folder outside the project is a project of its own`() {
        val elsewhere = Path.of("/elsewhere/library").toAbsolutePath()

        assertEquals(ContextScope.Directory(elsewhere), ContextScopes.ofSelection(listOf(SelectedItem(elsewhere, true)), project))
    }

    @Test
    fun `a selection outside the project is taken from the deepest directory that holds all of it`() {
        val elsewhere = Path.of("/elsewhere").toAbsolutePath()
        val items = listOf(
            SelectedItem(elsewhere.resolve("library/src/a/A.kt"), isDirectory = false),
            SelectedItem(elsewhere.resolve("library/src/b"), isDirectory = true),
            SelectedItem(elsewhere.resolve("library/README.md"), isDirectory = false),
        )

        assertEquals(
            ContextScope.Selection(elsewhere.resolve("library"), files = listOf("README.md", "src/a/A.kt"), directories = listOf("src/b")),
            ContextScopes.ofSelection(items, project),
        )
    }

    @Test
    fun `a selection that reaches out of the project is taken from the common directory`() {
        val root = Path.of("/work").toAbsolutePath()
        val items = listOf(file("src/App.kt"), SelectedItem(root.resolve("other/Lib.kt"), isDirectory = false))

        assertEquals(
            ContextScope.Selection(root, files = listOf("other/Lib.kt", "project/src/App.kt"), directories = emptyList()),
            ContextScopes.ofSelection(items, project),
        )
    }

    @Test
    fun `without a project directory the selection alone decides`() {
        assertEquals(
            ContextScope.Selection(project.resolve("src"), files = listOf("App.kt"), directories = emptyList()),
            ContextScopes.ofSelection(listOf(file("src/App.kt")), projectDirectory = null),
        )
    }
}
