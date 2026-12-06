package io.github.srcdbgr.cfc.context

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.Path

/** Which root a selection gets. The repositories are those of a fake locator, except where the disk is read. */
class ContextScopesTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val repository = Path.of("/work/repo").toAbsolutePath()
    private val project = repository.resolve("backend")
    private val other = Path.of("/work/other-repo").toAbsolutePath()
    private val plain = Path.of("/work/plain").toAbsolutePath()

    /** `/work/repo` and `/work/other-repo` are repositories; nothing else is. */
    private val scopes = ContextScopes { directory -> listOf(repository, other).firstOrNull { directory.startsWith(it) } }

    private fun file(path: Path) = SelectedItem(path, isDirectory = false)

    private fun directory(path: Path) = SelectedItem(path, isDirectory = true)

    private fun resolve(projectDirectory: Path?, vararg items: SelectedItem) = scopes.ofSelection(items.toList(), projectDirectory)

    private fun resolved(scope: ContextScope) = ScopeResolution.Resolved(scope)

    @Test
    fun `nothing selected is no scope`() {
        assertEquals(ScopeResolution.Empty, resolve(project))
    }

    // --- the root is the repository --------------------------------------------------------------

    @Test
    fun `a project below the root of its repository is taken from the repository, so that its ignore files apply`() {
        assertEquals(
            resolved(ContextScope.Selection(repository, files = listOf("backend/.env", "backend/src/App.kt"), directories = emptyList())),
            resolve(project, file(project.resolve("src/App.kt")), file(project.resolve(".env"))),
        )
    }

    @Test
    fun `the project directory itself is a part of its repository, not a root`() {
        assertEquals(
            resolved(ContextScope.Selection(repository, files = emptyList(), directories = listOf("backend"))),
            resolve(project, directory(project)),
        )
    }

    @Test
    fun `the root of the repository is everything`() {
        assertEquals(resolved(ContextScope.Directory(repository)), resolve(project, directory(repository)))
        assertEquals(resolved(ContextScope.Directory(repository)), resolve(project, file(project.resolve("a.txt")), directory(repository)))
    }

    @Test
    fun `files and folders mix, and what lies below a selected folder is already selected`() {
        assertEquals(
            resolved(ContextScope.Selection(repository, files = listOf("README.md"), directories = listOf("backend/src", "docs"))),
            resolve(
                project,
                directory(project.resolve("src")),
                file(project.resolve("src/main/App.kt")),
                directory(project.resolve("src/main")),
                file(repository.resolve("README.md")),
                directory(repository.resolve("docs")),
            ),
        )
    }

    @Test
    fun `an item that is selected twice counts once, however its path is written`() {
        assertEquals(
            resolved(ContextScope.Selection(repository, files = listOf("backend/App.kt"), directories = emptyList())),
            resolve(project, file(project.resolve("App.kt")), file(project.resolve("src/../App.kt"))),
        )
    }

    // --- outside of any repository ---------------------------------------------------------------

    @Test
    fun `without a repository the project directory is the root`() {
        assertEquals(
            resolved(ContextScope.Selection(plain, files = listOf("src/App.kt"), directories = listOf("docs"))),
            resolve(plain, file(plain.resolve("src/App.kt")), directory(plain.resolve("docs"))),
        )
        assertEquals(resolved(ContextScope.Directory(plain)), resolve(plain, directory(plain)))
    }

    @Test
    fun `a folder outside of the project and of any repository is a root of its own`() {
        val elsewhere = Path.of("/elsewhere/library").toAbsolutePath()

        assertEquals(resolved(ContextScope.Directory(elsewhere)), resolve(plain, directory(elsewhere)))
    }

    @Test
    fun `files outside of the project and of any repository are taken from their directory`() {
        val elsewhere = Path.of("/elsewhere/notes").toAbsolutePath()

        assertEquals(
            resolved(ContextScope.Selection(elsewhere, files = listOf("a.md", "b.md"), directories = emptyList())),
            resolve(plain, file(elsewhere.resolve("b.md")), file(elsewhere.resolve("a.md"))),
        )
        assertEquals(
            resolved(ContextScope.Selection(elsewhere, files = listOf("a.md"), directories = emptyList())),
            resolve(null, file(elsewhere.resolve("a.md"))),
        )
    }

    // --- a selection without a root of its own ---------------------------------------------------

    @Test
    fun `a selection across two repositories is refused, with the two`() {
        assertEquals(
            ScopeResolution.SeveralRoots(listOf(other, repository)),
            resolve(project, file(project.resolve("App.kt")), file(other.resolve("Lib.kt"))),
        )
    }

    @Test
    fun `a selection across a repository and a folder outside of it is refused`() {
        val outside = Path.of("/elsewhere/notes").toAbsolutePath()

        assertEquals(
            ScopeResolution.SeveralRoots(listOf(outside, repository)),
            resolve(project, file(project.resolve("App.kt")), file(outside.resolve("todo.md"))),
        )
    }

    @Test
    fun `the root is never a directory that merely holds the selection`() {
        // Two folders in the home directory: the home directory is not what was selected.
        val home = Path.of("/home/me").toAbsolutePath()

        assertEquals(
            ScopeResolution.SeveralRoots(listOf(home.resolve("a"), home.resolve("b"))),
            resolve(plain, directory(home.resolve("a")), directory(home.resolve("b"))),
        )
        assertEquals(
            ScopeResolution.SeveralRoots(listOf(home.resolve("a"), home.resolve("b"))),
            resolve(plain, file(home.resolve("a/x.txt")), file(home.resolve("b/y.txt"))),
        )
    }

    // --- a directory that is named ---------------------------------------------------------------

    @Test
    fun `a named directory in a repository is a part of the repository`() {
        assertEquals(ContextScope.Selection(repository, emptyList(), listOf("backend")), scopes.ofDirectory(project))
        assertEquals(ContextScope.Selection(repository, emptyList(), listOf("backend/src")), scopes.ofDirectory(project.resolve("src/../src")))
    }

    @Test
    fun `a named directory that is a repository, or in none, is a root`() {
        assertEquals(ContextScope.Directory(repository), scopes.ofDirectory(repository))
        assertEquals(ContextScope.Directory(plain.resolve("docs")), scopes.ofDirectory(plain.resolve("docs")))
    }

    // --- where a repository is, on disk ----------------------------------------------------------

    @Test
    fun `a repository is the nearest directory upwards that holds a git entry`() {
        val base = temporary.root.toPath().toRealPath()
        val clone = Files.createDirectories(base.resolve("clone"))
        Files.createDirectory(clone.resolve(".git"))
        val deep = Files.createDirectories(clone.resolve("a/b/c"))
        // A work tree and a submodule have a file of that name, not a directory.
        val submodule = Files.createDirectories(clone.resolve("vendor/lib"))
        Files.writeString(submodule.resolve(".git"), "gitdir: ../../.git/modules/lib\n")
        val outside = Files.createDirectories(base.resolve("outside/x"))

        assertEquals(clone, RepositoryLocator.GIT.repositoryRoot(clone))
        assertEquals(clone, RepositoryLocator.GIT.repositoryRoot(deep))
        assertEquals(submodule, RepositoryLocator.GIT.repositoryRoot(Files.createDirectories(submodule.resolve("src"))))
        // Above the temporary directory there may be a repository on this machine; then that is the answer.
        assertEquals(generateSequence(base) { it.parent }.firstOrNull { Files.exists(it.resolve(".git")) }, RepositoryLocator.GIT.repositoryRoot(outside))
    }
}
