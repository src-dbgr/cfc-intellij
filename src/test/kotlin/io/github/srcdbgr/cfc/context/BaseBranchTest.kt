package io.github.srcdbgr.cfc.context

import java.io.RandomAccessFile
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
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
    // --- a repository that was made to be opened --------------------------------------------------

    private val unix = !System.getProperty("os.name").startsWith("Windows")

    private fun fifo(relativePath: String) {
        assumeTrue("FIFOs are made with mkfifo", unix)
        val file = repository.resolve(relativePath)
        Files.createDirectories(file.parent)
        assumeTrue("mkfifo is not there", runCatching { ProcessBuilder("mkfifo", file.toString()).start().waitFor() == 0 }.getOrDefault(false))
    }

    /** The suggestion, on a thread of its own: a test that waited for a FIFO would not end. */
    private fun suggestionWithin(seconds: Long): String {
        val suggestion = CompletableFuture.supplyAsync { suggestion() }
        return suggestion.get(seconds, TimeUnit.SECONDS)
    }

    @Test
    fun `a ref that is a FIFO is not opened, which nobody would return from`() {
        fifo(".git/refs/remotes/origin/HEAD")
        fifo(".git/refs/heads/main")
        fifo(".git/packed-refs")
        write(".git/refs/heads/master", "0123456789012345678901234567890123456789\n")

        assertEquals("master", suggestionWithin(seconds = 10))
    }

    @Test
    fun `a git file that is a FIFO is no repository to read`() {
        fifo(".git")

        assertEquals("main", suggestionWithin(seconds = 10))
    }

    @Test
    fun `a ref is not followed where it is a link, wherever that leads`() {
        assumeTrue("links are made as on Unix", unix)
        val large = write("elsewhere/large", "ref: refs/remotes/origin/elsewhere\n" + "x".repeat(8 * 1024 * 1024))
        Files.createDirectories(repository.resolve(".git/refs/remotes/origin"))
        Files.createSymbolicLink(repository.resolve(".git/refs/remotes/origin/HEAD"), large)
        Files.createDirectories(repository.resolve(".git/refs/heads"))
        Files.createSymbolicLink(repository.resolve(".git/refs/heads/master"), large)
        Files.createSymbolicLink(repository.resolve(".git/packed-refs"), write("elsewhere/packed", "0123456789012345678901234567890123456789 refs/heads/master\n"))

        // Followed, the links would say "origin/elsewhere", or at least "master".
        assertEquals(BaseBranch.FALLBACK, suggestion())
    }

    @Test
    fun `a first line without an end in sight is not taken by its beginning`() {
        write(".git/refs/remotes/origin/HEAD", "ref: refs/remotes/origin/" + "a".repeat(64 * 1024 * 1024 / 64) + "\n")
        write(".git/refs/heads/master", "0123456789012345678901234567890123456789\n")

        assertEquals("master", suggestion())
    }

    @Test
    fun `a line of the usual length is read whole, with or without a line end, also at the limit`() {
        val name = "a".repeat(190)
        write(".git/refs/remotes/origin/HEAD", "ref: refs/remotes/origin/$name")
        assertEquals("origin/$name", suggestion())

        // A file of exactly the limit and one byte: the line ends within it.
        val head = "ref: refs/remotes/origin/trunk\n"
        write(".git/refs/remotes/origin/HEAD", head + "#".repeat(BaseBranch.MAX_LINE_BYTES + 1 - head.length))
        assertEquals("origin/trunk", suggestion())
    }

    @Test
    fun `packed-refs beyond its limit is not searched`() {
        val file = write(".git/packed-refs", "0123456789012345678901234567890123456789 refs/heads/master\n")
        assertEquals("master", suggestion())

        RandomAccessFile(file.toFile(), "rw").use { it.setLength(BaseBranch.MAX_PACKED_REFS_BYTES + 1) }
        assertEquals("main", suggestion())
    }

    @Test
    fun `only what git would take for the name of a branch is suggested`() {
        listOf("main", "release/1.x", "feature/add-budget", "user@work", "v1.2.0", "ümlaut").forEach { assertTrue(it, BaseBranch.isBranchName(it)) }
        listOf(
            "", "-x", "--upload-pack=x", "a b", "a..b", "a~1", "a^", "a:b", "a?", "a*", "a[b", "a\\b", "a\tb", "a\u007fb", "a\u0000b",
            "@", "a@{1}", "/a", "a/", "a//b", ".hidden", "a/.b", "a.lock", "a.lock/b", "a.", "x".repeat(201),
        ).forEach { assertFalse(it, BaseBranch.isBranchName(it)) }
    }

    @Test
    fun `a default branch whose name git would not have written is as if the repository named none`() {
        write(".git/refs/heads/master", "0123456789012345678901234567890123456789\n")
        listOf("a b", "x..y", "main~1", "\$(touch x)", "refs/remotes/origin/", "trunk\u0007").forEach { name ->
            write(".git/refs/remotes/origin/HEAD", "ref: refs/remotes/origin/$name\n")
            assertEquals(name, "master", suggestion())
        }
        // And what does not point to a branch of origin at all.
        write(".git/refs/remotes/origin/HEAD", "ref: refs/heads/trunk\n")
        assertEquals("master", suggestion())
    }

    @Test
    fun `where the disk does not answer in time the dialog gets the usual name`() = runBlocking<Unit> {
        val slow = BaseBranch(repositories = { Thread.sleep(60_000); null })
        val started = System.nanoTime()

        assertEquals(BaseBranch.FALLBACK, slow.suggestInTime(repository, timeout = 100.milliseconds))

        assertTrue("it was waited for", (System.nanoTime() - started) / 1_000_000 < 10_000)
    }

    @Test
    fun `in time, the suggestion is the one of the repository`() = runBlocking<Unit> {
        write(".git/refs/remotes/origin/HEAD", "ref: refs/remotes/origin/trunk\n")

        assertEquals("origin/trunk", BaseBranch().suggestInTime(repository))
    }
    @Test
    fun `a name with a character that does not show as it is, is no name to suggest`() {
        // A change of the writing direction, characters of no width, a byte order mark, a soft hyphen, what was no text.
        listOf("\u202E", "\u2066", "\u200B", "\u200D", "\u2060", "\uFEFF", "\u00AD", "\uFFFD").forEach { unseen ->
            assertFalse(BaseBranch.isBranchName("ma${unseen}in"))
            write(".git/refs/remotes/origin/HEAD", "ref: refs/remotes/origin/ma${unseen}in\n")
            assertEquals("U+%04X".format(unseen[0].code), BaseBranch.FALLBACK, suggestion())
        }
        write(".git/refs/heads/master", "0123456789012345678901234567890123456789\n")
        assertEquals("master", suggestion())
    }
    @Test
    fun `a name is judged character by character, also beyond the first 65,536 of them`() {
        // A tag character, in which a text can be written that nobody sees; the fillers; half a character.
        listOf("\uDB40\uDC41", "\uDB40\uDC01", "\u3164", "\u115F", "\u1160", "\u2800", "\uFFA0", "\uD83D").forEach { unseen ->
            assertFalse(unseen.codePoints().toArray().joinToString { "U+%X".format(it) }, BaseBranch.isBranchName("ma${unseen}in"))
        }
        // A character of two places that shows is a character like any other.
        assertTrue(BaseBranch.isBranchName("feature/😀"))
        // What is suggested for somebody to confirm holds no joiner, wherever it stands.
        assertFalse(BaseBranch.isBranchName("می\u200Cخواهم"))
    }
}
