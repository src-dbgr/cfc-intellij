package io.github.srcdbgr.cfc.context

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.Path

/**
 * Which root a selection gets, for a cfc that reads the ignore files above its root and for one
 * that does not. The repositories are those of a fake locator, except where the disk is read.
 */
class ContextScopesTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val home = Path.of("/home/me").toAbsolutePath()
    private val repository = home.resolve("dev/repo")
    private val project = repository.resolve("backend")
    private val other = home.resolve("dev/other-repo")
    private val plain = home.resolve("dev/plain")

    /** The repositories of the tests. A test may add one; the nearest one upwards is the answer, as on disk. */
    private val repositories = mutableListOf(repository, other)
    private val scopes = ContextScopes(
        repositories = { directory -> repositories.filter { directory.startsWith(it) }.maxByOrNull { it.nameCount } },
        home = home,
    )

    private fun file(path: Path) = SelectedItem(path, isDirectory = false)

    private fun directory(path: Path) = SelectedItem(path, isDirectory = true)

    /** With a cfc that reads ignore files from its root downwards only (0.6.0). */
    private fun downwards(projectDirectory: Path?, vararg items: SelectedItem) =
        scopes.ofSelection(items.toList(), ProjectPlaces(projectDirectory), ignoreFilesAbove = false)

    /** With a cfc that applies the ignore files above its root. */
    private fun above(projectDirectory: Path?, vararg items: SelectedItem) =
        scopes.ofSelection(items.toList(), ProjectPlaces(projectDirectory), ignoreFilesAbove = true)

    private fun resolved(scope: ContextScope) = ScopeResolution.Resolved(scope)

    private fun selection(root: Path, files: List<String> = emptyList(), directories: List<String> = emptyList()) =
        resolved(ContextScope.Selection(root, files, directories))

    @Test
    fun `nothing selected is no scope`() {
        assertEquals(ScopeResolution.Empty, downwards(project))
        assertEquals(ScopeResolution.Empty, above(project))
    }

    // --- a project below the root of its repository ----------------------------------------------

    @Test
    fun `a cfc that reads no ignore file above its root is run from the repository, so that its ignore files apply`() {
        assertEquals(
            selection(repository, files = listOf("backend/.env", "backend/src/App.kt")),
            downwards(project, file(project.resolve("src/App.kt")), file(project.resolve(".env"))),
        )
        assertEquals(selection(repository, directories = listOf("backend")), downwards(project, directory(project)))
    }

    @Test
    fun `a cfc that applies the ignore files above its root is run from the project, and nothing outside of it is scanned`() {
        assertEquals(
            selection(project, files = listOf(".env", "src/App.kt")),
            above(project, file(project.resolve("src/App.kt")), file(project.resolve(".env"))),
        )
        assertEquals(selection(project, directories = listOf("src")), above(project, directory(project.resolve("src"))))
        assertEquals(resolved(ContextScope.Directory(project)), above(project, directory(project)))
    }

    // --- the project is the repository, or holds one ---------------------------------------------

    @Test
    fun `a project that is a repository is the root, for every cfc`() {
        val items = arrayOf(file(repository.resolve("README.md")), directory(repository.resolve("docs")))
        val expected = selection(repository, files = listOf("README.md"), directories = listOf("docs"))

        assertEquals(expected, downwards(repository, *items))
        assertEquals(expected, above(repository, *items))
        assertEquals(resolved(ContextScope.Directory(repository)), above(repository, directory(repository)))
        assertEquals(resolved(ContextScope.Directory(repository)), downwards(repository, file(repository.resolve("a")), directory(repository)))
    }

    @Test
    fun `a repository in the project is a root of its own, for every cfc`() {
        val nested = plain.resolve("vendor/library")
        repositories.add(nested)
        val item = file(nested.resolve("src/Lib.kt"))

        assertEquals(selection(nested, files = listOf("src/Lib.kt")), downwards(plain, item))
        assertEquals(selection(nested, files = listOf("src/Lib.kt")), above(plain, item))
        // Together with a file of the project around it, the selection has two roots.
        assertEquals(ScopeResolution.SeveralRoots(listOf(plain, nested)), above(plain, item, file(plain.resolve("README.md"))))
    }

    // --- the home directory is a repository ------------------------------------------------------

    @Test
    fun `a repository that is the home directory is never the root, whatever cfc can do`() {
        repositories.clear()
        repositories.add(home) // dotfiles kept in git
        val notes = home.resolve("dev/notes")
        val item = file(notes.resolve("todo.md"))

        // Not the home directory: the project. (With a cfc that reads no ignore file above its root, those of
        // the home directory then do not apply; a run over the home directory would be the alternative.)
        assertEquals(selection(notes, files = listOf("todo.md")), downwards(notes, item))
        assertEquals(selection(notes, files = listOf("todo.md")), above(notes, item))
        assertEquals(ContextScope.Directory(notes), scopes.ofDirectory(notes, ignoreFilesAbove = false))
        assertEquals(ContextScope.Directory(notes.resolve("sub")), scopes.ofDirectory(notes.resolve("sub"), ignoreFilesAbove = false))
    }

    @Test
    fun `a repository that holds the home directory is never the root either`() {
        repositories.clear()
        repositories.add(home.parent)
        val notes = home.resolve("dev/notes")

        assertEquals(selection(notes, files = listOf("todo.md")), downwards(notes, file(notes.resolve("todo.md"))))
        // Outside of the project as well: the folder of the file, not the home directory.
        assertEquals(selection(home.resolve("Downloads"), files = listOf("a.txt")), downwards(notes, file(home.resolve("Downloads/a.txt"))))
    }

    @Test
    fun `a home directory behind a link is the same home directory, by whichever name the project was opened`() {
        // /…/users/me is the directory, /…/home/me a link to it; the dotfiles repository is the home directory.
        val base = temporary.root.toPath().toRealPath()
        val realHome = Files.createDirectories(base.resolve("users/me"))
        Files.createDirectories(base.resolve("home"))
        val linkedHome = try {
            Files.createSymbolicLink(base.resolve("home/me"), realHome)
        } catch (e: java.io.IOException) {
            org.junit.Assume.assumeNoException("needs symbolic links", e)
            throw e
        }
        Files.createDirectory(realHome.resolve(".git"))
        Files.createDirectories(realHome.resolve("dev/notes"))
        val item = { home: Path -> file(home.resolve("dev/notes/todo.md")) }

        // Home is known by the one name and the project by the other, both ways round: the repository on disk is found
        // under the name the project has, and is still the home directory.
        listOf(linkedHome to realHome, realHome to linkedHome).forEach { (knownHome, opened) ->
            val scopes = ContextScopes(home = knownHome)
            val notes = opened.resolve("dev/notes")
            assertEquals(
                "home as $knownHome, project as $notes",
                selection(notes, files = listOf("todo.md")),
                scopes.ofSelection(listOf(item(opened)), ProjectPlaces(notes), ignoreFilesAbove = false),
            )
        }
    }

    @Test
    fun `a repository below the home directory is a root as ever`() {
        // The limit is the home directory itself, not what lies in it: the first tests of this class are below it.
        assertEquals(selection(repository, files = listOf("backend/App.kt")), downwards(project, file(project.resolve("App.kt"))))
    }

    @Test
    fun `without a known home directory there is no limit`() {
        val unlimited = ContextScopes(repositories = { home }, home = null)

        assertEquals(
            selection(home, files = listOf("dev/notes/todo.md")),
            unlimited.ofSelection(listOf(file(home.resolve("dev/notes/todo.md"))), ProjectPlaces(home.resolve("dev/notes")), ignoreFilesAbove = false),
        )
    }

    // --- details of a selection ------------------------------------------------------------------

    @Test
    fun `files and folders mix, and what lies below a selected folder is already selected`() {
        assertEquals(
            selection(repository, files = listOf("README.md"), directories = listOf("backend/src", "docs")),
            downwards(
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
            selection(project, files = listOf("App.kt")),
            above(project, file(project.resolve("App.kt")), file(project.resolve("src/../App.kt"))),
        )
    }

    // --- outside of any repository, and outside of the project -----------------------------------

    @Test
    fun `without a repository the project directory is the root`() {
        listOf(::downwards, ::above).forEach { resolve ->
            assertEquals(
                selection(plain, files = listOf("src/App.kt"), directories = listOf("docs")),
                resolve(plain, arrayOf(file(plain.resolve("src/App.kt")), directory(plain.resolve("docs")))),
            )
            assertEquals(resolved(ContextScope.Directory(plain)), resolve(plain, arrayOf(directory(plain))))
        }
    }

    @Test
    fun `a content root outside of the project directory is a place of the project`() {
        val shared = home.resolve("dev/shared-module")
        val places = ProjectPlaces(plain, contentRoots = listOf(plain.resolve("module"), shared, shared.resolve("nested")))

        // In the project directory, that is the root, whatever content roots lie in it ...
        assertEquals(
            selection(plain, files = listOf("module/A.kt")),
            scopes.ofSelection(listOf(file(plain.resolve("module/A.kt"))), places, ignoreFilesAbove = true),
        )
        // ... and outside of it, the outermost content root that holds the selection.
        assertEquals(
            selection(shared, files = listOf("nested/B.kt")),
            scopes.ofSelection(listOf(file(shared.resolve("nested/B.kt"))), places, ignoreFilesAbove = true),
        )
        // Two places of a project are two roots.
        assertEquals(
            ScopeResolution.SeveralRoots(listOf(plain, shared)),
            scopes.ofSelection(listOf(file(plain.resolve("A.kt")), file(shared.resolve("B.kt"))), places, ignoreFilesAbove = true),
        )
    }

    @Test
    fun `a content root above the project directory is the place of all that is in it`() {
        // The project directory is repo/ide; the whole of repo is a content root of the project.
        val ide = plain.resolve("ide")
        val places = ProjectPlaces(ide, contentRoots = listOf(plain))

        assertEquals(plain, places.holding(ide.resolve("settings.xml")))
        assertEquals(
            selection(plain, files = listOf("README.md", "ide/settings.xml")),
            scopes.ofSelection(listOf(file(ide.resolve("settings.xml")), file(plain.resolve("README.md"))), places, ignoreFilesAbove = true),
        )
    }

    @Test
    fun `outside of the project a repository is the root, and without one what was selected`() {
        val elsewhere = Path.of("/elsewhere/library").toAbsolutePath()
        listOf(::downwards, ::above).forEach { resolve ->
            assertEquals(selection(other, files = listOf("src/Lib.kt")), resolve(plain, arrayOf(file(other.resolve("src/Lib.kt")))))
            assertEquals(resolved(ContextScope.Directory(elsewhere)), resolve(plain, arrayOf(directory(elsewhere))))
            assertEquals(
                selection(elsewhere, files = listOf("a.md", "b.md")),
                resolve(plain, arrayOf(file(elsewhere.resolve("b.md")), file(elsewhere.resolve("a.md")))),
            )
            assertEquals(selection(elsewhere, files = listOf("a.md")), resolve(null, arrayOf(file(elsewhere.resolve("a.md")))))
        }
    }

    // --- a selection without a root of its own ---------------------------------------------------

    @Test
    fun `a selection across two repositories is refused, with the two`() {
        assertEquals(
            ScopeResolution.SeveralRoots(listOf(other, repository)),
            downwards(project, file(project.resolve("App.kt")), file(other.resolve("Lib.kt"))),
        )
        assertEquals(
            ScopeResolution.SeveralRoots(listOf(other, project)),
            above(project, file(project.resolve("App.kt")), file(other.resolve("Lib.kt"))),
        )
    }

    @Test
    fun `the root is never a directory that merely holds the selection`() {
        // Two folders in the home directory: the home directory is not what was selected.
        assertEquals(
            ScopeResolution.SeveralRoots(listOf(home.resolve("a"), home.resolve("b"))),
            downwards(plain, directory(home.resolve("a")), directory(home.resolve("b"))),
        )
        assertEquals(
            ScopeResolution.SeveralRoots(listOf(home.resolve("a"), home.resolve("b"))),
            above(plain, file(home.resolve("a/x.txt")), file(home.resolve("b/y.txt"))),
        )
    }

    // --- a directory that is named ---------------------------------------------------------------

    @Test
    fun `a named directory in a repository is a part of the repository for a cfc that reads no ignore file above its root`() {
        assertEquals(ContextScope.Selection(repository, emptyList(), listOf("backend")), scopes.ofDirectory(project, ignoreFilesAbove = false))
        assertEquals(
            ContextScope.Selection(repository, emptyList(), listOf("backend/src")),
            scopes.ofDirectory(project.resolve("src/../src"), ignoreFilesAbove = false),
        )
    }

    @Test
    fun `a named directory is the root for a cfc that applies the ignore files above it`() {
        assertEquals(ContextScope.Directory(project), scopes.ofDirectory(project, ignoreFilesAbove = true))
        assertEquals(ContextScope.Directory(project.resolve("src")), scopes.ofDirectory(project.resolve("src/../src"), ignoreFilesAbove = true))
    }

    @Test
    fun `a named directory that is a repository, or in none, is a root`() {
        listOf(false, true).forEach { ignoreFilesAbove ->
            assertEquals(ContextScope.Directory(repository), scopes.ofDirectory(repository, ignoreFilesAbove))
            assertEquals(ContextScope.Directory(plain.resolve("docs")), scopes.ofDirectory(plain.resolve("docs"), ignoreFilesAbove))
        }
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
    // --- what has changed here: the root of what is selected, all of it ---------------------------

    private fun rootOf(projectDirectory: Path?, vararg items: SelectedItem) =
        scopes.ofRootOf(items.toList(), ProjectPlaces(projectDirectory), ignoreFilesAbove = true)

    @Test
    fun `the changes asked for at a file are those of the root the file belongs to, not of the file`() {
        assertEquals(resolved(ContextScope.Directory(project)), rootOf(project, file(project.resolve("src/App.kt"))))
        assertEquals(resolved(ContextScope.Directory(project)), rootOf(project, directory(project.resolve("src")), file(project.resolve(".env"))))
        // A repository in the project is a root of its own, as for every document.
        val nested = project.resolve("vendor/library").also { repositories.add(it) }
        assertEquals(resolved(ContextScope.Directory(nested)), rootOf(project, file(nested.resolve("lib.rs"))))
    }

    @Test
    fun `asked nowhere in particular, the changes are those of the directory of the project`() {
        assertEquals(resolved(ContextScope.Directory(project)), rootOf(project))
        assertEquals(ScopeResolution.Empty, rootOf(null))
    }

    @Test
    fun `asked at files of two repositories, the changes of neither are taken`() {
        assertEquals(
            ScopeResolution.SeveralRoots(listOf(other, repository)),
            rootOf(repository, file(repository.resolve("a.txt")), file(other.resolve("b.txt"))),
        )
    }
}
