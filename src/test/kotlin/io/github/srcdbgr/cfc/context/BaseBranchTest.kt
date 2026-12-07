package io.github.srcdbgr.cfc.context

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.Path

/** Which branch is suggested to tell the changes from, read from the files of a repository as git lays them out. */
class BaseBranchTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val repository: Path by lazy { temporary.newFolder("repo").toPath() }

    private fun write(relativePath: String, content: String): Path {
        val file = repository.resolve(relativePath)
        Files.createDirectories(file.parent)
        return Files.writeString(file, content)
    }

    private fun suggestion(directory: Path = repository) = BaseBranch().suggest(directory)

    @Test
    fun `the default branch of the remote is suggested under its local name`() {
        write(".git/refs/remotes/origin/HEAD", "ref: refs/remotes/origin/develop\n")
        write(".git/refs/heads/develop", "0123456789012345678901234567890123456789\n")
        write(".git/refs/heads/main", "0123456789012345678901234567890123456789\n")

        assertEquals("develop", suggestion())
    }

    @Test
    fun `a default branch that was never checked out is suggested as the branch of the remote`() {
        write(".git/refs/remotes/origin/HEAD", "ref: refs/remotes/origin/trunk\n")
        write(".git/refs/heads/feature", "0123456789012345678901234567890123456789\n")

        assertEquals("origin/trunk", suggestion())
    }

    @Test
    fun `a branch may have a path for a name, and may be a line of packed-refs instead of a file`() {
        write(".git/refs/remotes/origin/HEAD", "ref: refs/remotes/origin/release/next\n")
        write(
            ".git/packed-refs",
            "# pack-refs with: peeled fully-peeled sorted\n" +
                "0123456789012345678901234567890123456789 refs/heads/release/next\n" +
                "0123456789012345678901234567890123456789 refs/remotes/origin/release/next\n",
        )

        assertEquals("release/next", suggestion())
    }

    @Test
    fun `without a remote the usual names are looked for, main before master`() {
        write(".git/HEAD", "ref: refs/heads/feature\n")
        write(".git/refs/heads/master", "0123456789012345678901234567890123456789\n")
        assertEquals("master", suggestion())

        write(".git/packed-refs", "0123456789012345678901234567890123456789 refs/heads/main\n")
        assertEquals("main", suggestion())
    }

    @Test
    fun `a branch whose name only ends like a usual one is not that branch`() {
        write(".git/packed-refs", "0123456789012345678901234567890123456789 refs/heads/not/main\n")
        write(".git/refs/heads/feature/master", "0123456789012345678901234567890123456789\n")

        assertEquals(BaseBranch.FALLBACK, suggestion())
    }

    @Test
    fun `the repository is found from a directory inside it`() {
        write(".git/refs/remotes/origin/HEAD", "ref: refs/remotes/origin/trunk\n")
        val inside = Files.createDirectories(repository.resolve("backend/src"))

        assertEquals("origin/trunk", suggestion(inside))
    }

    @Test
    fun `a work tree shares the branches of the repository it belongs to`() {
        write(".git/refs/remotes/origin/HEAD", "ref: refs/remotes/origin/develop\n")
        write(".git/refs/heads/develop", "0123456789012345678901234567890123456789\n")
        write(".git/worktrees/feature/commondir", "../..\n")
        val workTree = temporary.newFolder("feature").toPath()
        Files.writeString(workTree.resolve(".git"), "gitdir: ${repository.resolve(".git/worktrees/feature")}\n")

        assertEquals("develop", suggestion(workTree))
    }

    @Test
    fun `a submodule has branches of its own, where its git file points`() {
        write(".git/modules/library/refs/remotes/origin/HEAD", "ref: refs/remotes/origin/stable\n")
        val submodule = Files.createDirectories(repository.resolve("library"))
        Files.writeString(submodule.resolve(".git"), "gitdir: ../.git/modules/library\n")

        assertEquals("origin/stable", suggestion(submodule))
    }

    @Test
    fun `where the repository tells nothing, or there is none, the usual name is suggested`() {
        write(".git/HEAD", "ref: refs/heads/feature\n")
        assertEquals("main", suggestion())

        assertEquals("main", BaseBranch(repositories = { null }).suggest(temporary.newFolder("plain").toPath()))
    }

    @Test
    fun `what a repository says is never suggested as an option of git`() {
        write(".git/refs/remotes/origin/HEAD", "ref: refs/remotes/origin/--output=x\n")

        assertEquals("main", suggestion())
    }

    @Test
    fun `a git file that points nowhere, or says something else, is no reason to fail`() {
        val broken = temporary.newFolder("broken").toPath()
        Files.writeString(broken.resolve(".git"), "gitdir: /no/such/directory\n")
        val odd = temporary.newFolder("odd").toPath()
        Files.write(odd.resolve(".git"), byteArrayOf(0, 1, 2, 3))

        assertEquals("main", suggestion(broken))
        assertEquals("main", suggestion(odd))
    }
}
