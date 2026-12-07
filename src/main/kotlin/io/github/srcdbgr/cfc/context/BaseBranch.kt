package io.github.srcdbgr.cfc.context

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.Channels
import java.nio.channels.SeekableByteChannel
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * The branch the work of a repository is usually compared with: what "the files changed since
 * a branch" suggests as that branch. It is read from the files of the repository, as the
 * [RepositoryLocator] finds the repository: whatever the IDE knows of version control, and
 * without running git. It is a suggestion for a field the user may overwrite; cfc and git decide
 * what a revision is.
 *
 * In this order: the branch `origin/HEAD` points to (the default branch of the remote, as a clone
 * records it), under its local name if there is a local branch of that name, else as
 * `origin/<name>`; then a local `main`, then a local `master`; then [FALLBACK].
 *
 * **A repository is somebody else's files.** It may have been made to be opened, so nothing in it
 * is trusted to be what git would have written:
 *
 * - Only regular files are read, and a link is not followed to one: a ref that is a FIFO would
 *   keep whoever opens it waiting for ever, and a link may lead to a device or to a file of any size.
 * - What is read is bounded: of a ref its first line, which has to end within [MAX_LINE_BYTES],
 *   and `packed-refs` only up to [MAX_PACKED_REFS_BYTES] (beyond that the branch is taken as not
 *   packed, and the suggestion is the one without it).
 * - A name is suggested only if git could have given it to a branch ([isBranchName]); what
 *   `origin/HEAD` says otherwise is as if it said nothing.
 * - The whole of it has a time limit where a person waits for it ([suggestInTime]).
 */
class BaseBranch(private val repositories: RepositoryLocator = RepositoryLocator.GIT) {
    /**
     * [suggest] off the caller's thread and within [timeout]; [FALLBACK] if the disk does not
     * answer in time (a network volume, a file that is not what it was a moment ago). For a
     * dialog that is not to wait for a repository.
     */
    suspend fun suggestInTime(directory: Path, timeout: Duration = TIMEOUT): String =
        withTimeoutOrNull(timeout) { runInterruptible(Dispatchers.IO) { suggest(directory) } } ?: FALLBACK

    /** Reads the disk. */
    fun suggest(directory: Path): String {
        val refs = repositories.repositoryRoot(directory.toAbsolutePath().normalize())?.let(::refsDirectory) ?: return FALLBACK
        val remote = firstLine(refs.resolve("refs/remotes/origin/HEAD"))?.removePrefix("ref:")?.trim()
            ?.takeIf { it.startsWith(REMOTE_PREFIX) }?.removePrefix(REMOTE_PREFIX)?.takeIf(::isBranchName)
        if (remote != null) return if (hasBranch(refs, remote)) remote else "origin/$remote"
        return USUAL_NAMES.firstOrNull { hasBranch(refs, it) } ?: FALLBACK
    }

    /**
     * Where the repository keeps its branches: `.git` itself in a clone; for a work tree or a
     * submodule, whose `.git` is a file that names a directory, the directory that one shares its
     * branches with (`commondir`), or itself.
     */
    private fun refsDirectory(repository: Path): Path? {
        val entry = repository.resolve(".git")
        if (Files.isDirectory(entry)) return entry
        val own = firstLine(entry)?.removePrefix("gitdir:")?.trim()?.let { path(repository, it) } ?: return null
        return firstLine(own.resolve("commondir"))?.trim()?.let { path(own, it) } ?: own
    }

    private fun hasBranch(refs: Path, name: String): Boolean {
        val ref = "refs/heads/$name"
        if (path(refs, ref)?.let(::isFile) == true) return true
        // A branch that was not touched for a while has no file of its own: it is a line of packed-refs, "<hash> <ref>".
        return try {
            open(refs.resolve("packed-refs"))?.use { channel ->
                if (channel.size() > MAX_PACKED_REFS_BYTES) return false
                Channels.newInputStream(channel).bufferedReader().useLines { lines -> lines.any { it.substringAfter(' ', "") == ref } }
            } ?: false
        } catch (_: IOException) {
            false
        }
    }

    private fun path(base: Path, text: String): Path? = try {
        base.resolve(text).normalize()
    } catch (_: InvalidPathException) {
        null
    }

    /** A file as git writes one: no link, no directory, nothing that is opened at a price (a FIFO, a device). */
    private fun isFile(file: Path): Boolean = Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)

    /**
     * Opens a regular file for reading, and a link not at all (also not one that took the place
     * of the file since it was looked at); `null` if there is no such file. The channel is one a
     * read of which ends when its thread is interrupted.
     */
    private fun open(file: Path): SeekableByteChannel? =
        if (isFile(file)) Files.newByteChannel(file, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS) else null

    /**
     * The first line of a small file; `null` if there is no such file, if it is no text, or if
     * its first line does not end within [MAX_LINE_BYTES] (no ref and no `gitdir` is that long).
     */
    private fun firstLine(file: Path?): String? = try {
        file?.let(::open)?.use { channel ->
            val buffer = ByteBuffer.allocate(MAX_LINE_BYTES + 1)
            var read = 0
            while (read >= 0 && buffer.hasRemaining()) read = channel.read(buffer)
            val text = String(buffer.array(), 0, buffer.position(), Charsets.UTF_8)
            val line = text.substringBefore('\n')
            // A line that fills what was read may go on: it is not taken by its beginning.
            line.removeSuffix("\r").takeIf { line.length < text.length || buffer.position() <= MAX_LINE_BYTES }
        }
    } catch (_: IOException) {
        null
    }

    companion object {
        /** What is suggested where the repository tells nothing: the usual name of a default branch. */
        const val FALLBACK: String = "main"

        /** As long as a ref, or the path a `.git` file names, is read to be. */
        const val MAX_LINE_BYTES: Int = 4096

        /** As large a `packed-refs` as is searched: some hundred thousand refs. */
        const val MAX_PACKED_REFS_BYTES: Long = 32L * 1024 * 1024

        /** As long as a dialog waits for a suggestion. */
        val TIMEOUT: Duration = 500.milliseconds

        private const val MAX_NAME_LENGTH = 200
        private const val REMOTE_PREFIX = "refs/remotes/origin/"
        private val USUAL_NAMES = listOf("main", "master")
        private const val FORBIDDEN = " ~^:?*[\\"

        /**
         * Whether [name] could be the name of a branch, by the rules of `git check-ref-format`:
         * no control character, no blank, none of `~^:?*[\`, no `..`, no `@{`, no empty part, no
         * part that begins with a dot or ends with `.lock`, no dot at its end, and not `@`. On top
         * of them: it does not begin with `-` (it would read as an option), is of a length a
         * person would give a branch, and holds no character that a field would not show as it is
         * (git allows those; a suggestion somebody is to read and confirm does not).
         */
        /**
         * A character that does not show, or shows as another text than it is: the format
         * characters of Unicode (those that turn the direction of writing, those of no width, the
         * byte order mark), and the replacement character, which stands for bytes that were no text.
         */
        private fun isUnseen(character: Char): Boolean =
            Character.getType(character) == Character.FORMAT.toInt() || character == '\uFFFD'

        fun isBranchName(name: String): Boolean =
            name.isNotEmpty() && name.length <= MAX_NAME_LENGTH && name != "@" &&
                !name.startsWith("-") && !name.endsWith(".") && ".." !in name && "@{" !in name &&
                name.none { it.code < 0x20 || it.code == 0x7f || it in FORBIDDEN || isUnseen(it) } &&
                name.split('/').none { it.isEmpty() || it.startsWith(".") || it.endsWith(".lock") }
    }
}
