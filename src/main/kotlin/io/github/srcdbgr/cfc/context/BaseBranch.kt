package io.github.srcdbgr.cfc.context

import java.io.IOException
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path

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
 */
class BaseBranch(private val repositories: RepositoryLocator = RepositoryLocator.GIT) {
    /** Reads the disk. */
    fun suggest(directory: Path): String {
        val refs = repositories.repositoryRoot(directory.toAbsolutePath().normalize())?.let(::refsDirectory) ?: return FALLBACK
        val remote = firstLine(refs.resolve("refs/remotes/origin/HEAD"))?.removePrefix("ref:")?.trim()?.removePrefix(REMOTE_PREFIX)
            ?.takeIf { it.isNotEmpty() && !it.startsWith("-") }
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
        if (path(refs, ref)?.let(Files::isRegularFile) == true) return true
        // A branch that was not touched for a while has no file of its own: it is a line of packed-refs, "<hash> <ref>".
        return try {
            Files.newBufferedReader(refs.resolve("packed-refs")).useLines { lines -> lines.any { it.substringAfter(' ', "") == ref } }
        } catch (_: IOException) {
            false
        }
    }

    private fun path(base: Path, text: String): Path? = try {
        base.resolve(text).normalize()
    } catch (_: InvalidPathException) {
        null
    }

    /** The first line of a small file; `null` if there is no such file, or it is no text. */
    private fun firstLine(file: Path?): String? = try {
        file?.takeIf(Files::isRegularFile)?.let { Files.newBufferedReader(it).use { reader -> reader.readLine() } }
    } catch (_: IOException) {
        null
    }

    companion object {
        /** What is suggested where the repository tells nothing: the usual name of a default branch. */
        const val FALLBACK: String = "main"

        private const val REMOTE_PREFIX = "refs/remotes/origin/"
        private val USUAL_NAMES = listOf("main", "master")
    }
}
