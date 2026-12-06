package io.github.srcdbgr.cfc.context

import java.nio.file.Files
import java.nio.file.Path

/** Where a document is taken from. */
sealed interface ContextScope {
    /** The root cfc scans (`ROOT`). */
    val root: Path

    /** Everything below [root] that passes the filters. */
    data class Directory(override val root: Path) : ContextScope

    /**
     * A part of [root]: the named [files], and everything below the named [directories] that
     * passes the filters. Paths are relative to [root] with `/` between their names.
     */
    data class Selection(
        override val root: Path,
        val files: List<String>,
        val directories: List<String>,
    ) : ContextScope
}

/** A file or directory the user selected. */
data class SelectedItem(val path: Path, val isDirectory: Boolean)

/** What became of a selection. */
sealed interface ScopeResolution {
    data class Resolved(val scope: ContextScope) : ScopeResolution

    /** Nothing was selected. */
    data object Empty : ScopeResolution

    /**
     * The selection belongs to several roots (two repositories, a repository and a folder outside
     * of it). A document has one root, and a root that holds all of them would be a directory
     * nobody chose (the home directory, the root of the disk).
     */
    data class SeveralRoots(val roots: List<Path>) : ScopeResolution
}

/** Tells in which repository a directory lies. */
fun interface RepositoryLocator {
    /** The root of the repository that holds [directory] (which may be the root itself); `null` if it is in none. */
    fun repositoryRoot(directory: Path): Path?

    companion object {
        /**
         * The nearest directory, from [directory] upwards, that holds a `.git` entry: a directory
         * in a clone, a file in a work tree or a submodule. That is the repository as git sees it,
         * whatever the IDE knows of version control, and it is where the ignore files of a project
         * begin. Reads the disk.
         */
        val GIT = RepositoryLocator { directory ->
            generateSequence(directory) { it.parent }.firstOrNull { Files.exists(it.resolve(".git")) }
        }
    }
}

/**
 * Turns what the user selected into a [ContextScope], which above all means choosing the root.
 *
 * cfc reads the ignore files from its root downwards. So that the `.gitignore` of a repository
 * applies to every run, the root is the **root of the repository** the selection lies in, also
 * when the project that is open is a folder below it, and also when only a folder is selected.
 * What is selected then becomes a part of that root. Outside of any repository the root is the
 * project directory, and outside of that the selected directory itself (or the directory of the
 * selected files). The root is never a directory above all of these that merely happens to hold
 * the selection: a selection that has no root of its own is refused ([ScopeResolution.SeveralRoots]).
 */
class ContextScopes(private val repositories: RepositoryLocator = RepositoryLocator.GIT) {
    /** @param projectDirectory the directory of the project, if it has one */
    fun ofSelection(items: Collection<SelectedItem>, projectDirectory: Path?): ScopeResolution {
        val selected = withoutNested(items.map { it.copy(path = it.path.toAbsolutePath().normalize()) }.distinct())
        if (selected.isEmpty()) return ScopeResolution.Empty

        val project = projectDirectory?.toAbsolutePath()?.normalize()
        val roots = selected.map { rootOf(it, project) }.distinct()
        val root = roots.singleOrNull() ?: return ScopeResolution.SeveralRoots(roots.sorted())

        // The root itself is selected: the whole of it, no restriction.
        if (selected.any { it.isDirectory && it.path == root }) return ScopeResolution.Resolved(ContextScope.Directory(root))

        val (directories, files) = selected.partition { it.isDirectory }
        return ScopeResolution.Resolved(
            ContextScope.Selection(
                root = root,
                files = files.map { relative(root, it.path) }.sorted(),
                directories = directories.map { relative(root, it.path) }.sorted(),
            ),
        )
    }

    /** The scope for "this directory, all of it": the directory as a part of its repository, or as a root of its own. */
    fun ofDirectory(directory: Path): ContextScope {
        val named = directory.toAbsolutePath().normalize()
        val repository = repositories.repositoryRoot(named)
        return if (repository == null || repository == named) {
            ContextScope.Directory(named)
        } else {
            ContextScope.Selection(repository, files = emptyList(), directories = listOf(relative(repository, named)))
        }
    }

    private fun rootOf(item: SelectedItem, project: Path?): Path {
        val directory = if (item.isDirectory) item.path else item.path.parent ?: item.path
        return repositories.repositoryRoot(directory)
            ?: project?.takeIf { item.path.startsWith(it) }
            ?: directory
    }

    /** Drops what lies below a selected directory: the directory already stands for it. */
    private fun withoutNested(items: List<SelectedItem>): List<SelectedItem> {
        val directories = items.filter { it.isDirectory }.map { it.path }.toSet()
        return items.filter { item -> generateSequence(item.path.parent) { it.parent }.none { it in directories } }
    }

    private fun relative(root: Path, path: Path): String = root.relativize(path).joinToString("/") { it.toString() }
}
