package io.github.srcdbgr.cfc.context

import java.io.IOException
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
 * Where the project is, for choosing a root.
 *
 * @param directory the directory of the project, if it has one
 * @param contentRoots the content roots of the project: where it keeps files outside of [directory]
 */
data class ProjectPlaces(val directory: Path?, val contentRoots: List<Path> = emptyList()) {
    /**
     * The place of the project that holds [path]: the outermost of its directory and its content
     * roots that does (a content root may lie above the directory of the project, and one place is
     * then one root for all that is in it); `null` if [path] is outside the project.
     */
    fun holding(path: Path): Path? =
        (listOfNotNull(directory) + contentRoots).map { it.toAbsolutePath().normalize() }.sortedBy { it.nameCount }.firstOrNull { path.startsWith(it) }
}

/**
 * Turns what the user selected into a [ContextScope], which above all means choosing the root.
 * The root decides which ignore files apply, what is scanned, and what the paths of the document
 * begin with. What is right depends on what the cfc in use does with the ignore files of a
 * repository:
 *
 * **A cfc that applies the ignore files above its root** (`ignore_files_above`) gets the
 * **project** as its root: the directory of the project (or the content root) that holds the
 * selection. Nothing outside the project is scanned, the paths begin with the name of the project,
 * and the rules of the repository apply all the same, because cfc reads them itself. Only a
 * repository that lies in the project (a nested clone, or the project itself) is the root instead:
 * it is a project of its own.
 *
 * **A cfc that reads ignore files from its root downwards only** (0.6.0) has to be run from the
 * **root of the repository** for the rules of the repository to apply, also when the project is a
 * folder below it; what is selected then becomes a part of that root. There is one limit: a
 * repository that is or holds the user's home directory (dotfiles kept in git) is never the root.
 * Running from there would scan the home directory for a project somewhere inside it. The root is
 * then the project, and with such a cfc the ignore files above the project do not apply: that is
 * the price, and it is paid only in this setup and only with a cfc of that kind.
 *
 * Outside of the project the root is the repository that holds the selection (not the home
 * directory, with either cfc), else the selected directory itself, or the directory of the
 * selected files. The root is never a directory that merely happens to hold everything that was
 * selected: a selection whose parts have different roots is refused
 * ([ScopeResolution.SeveralRoots]).
 *
 * @param home the home directory of the user, the upper bound for a repository that is taken as a root
 */
class ContextScopes(
    private val repositories: RepositoryLocator = RepositoryLocator.GIT,
    private val home: Path? = System.getProperty("user.home")?.let(Path::of),
) {
    /** @param ignoreFilesAbove whether the cfc in use applies the ignore files above its root (`CfcCapabilities.ignoreFilesAbove`) */
    fun ofSelection(items: Collection<SelectedItem>, project: ProjectPlaces, ignoreFilesAbove: Boolean): ScopeResolution {
        val selected = withoutNested(items.map { it.copy(path = it.path.toAbsolutePath().normalize()) }.distinct())
        if (selected.isEmpty()) return ScopeResolution.Empty

        val roots = selected.map { rootOf(it, project, ignoreFilesAbove) }.distinct()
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

    /**
     * The scope for "what has changed here": the whole root the selection belongs to, not the
     * selection. Somebody who asks what has changed means the work at hand, wherever in it the
     * file is that happens to be open or selected; the root is chosen as for the selection itself
     * ([ofSelection]), so the paths and the ignore files are those of every other document of it.
     * With nothing selected it is the directory of the project.
     */
    fun ofRootOf(items: Collection<SelectedItem>, project: ProjectPlaces, ignoreFilesAbove: Boolean): ScopeResolution {
        if (items.isEmpty()) {
            return project.directory?.let { ScopeResolution.Resolved(ofDirectory(it, ignoreFilesAbove)) } ?: ScopeResolution.Empty
        }
        return when (val selection = ofSelection(items, project, ignoreFilesAbove)) {
            is ScopeResolution.Resolved -> ScopeResolution.Resolved(ContextScope.Directory(selection.scope.root))
            else -> selection
        }
    }

    /**
     * The scope for "this directory, all of it", as the tool window names one.
     *
     * A cfc that applies the ignore files above its root is given the directory as its root: it
     * is what was named, nothing else is scanned, and the document has the tree of it. For any
     * other cfc the directory is a part of its repository (within the limit of the home
     * directory), so that the ignore files of the repository apply; outside of a repository it is
     * a root of its own.
     */
    fun ofDirectory(directory: Path, ignoreFilesAbove: Boolean): ContextScope {
        val named = directory.toAbsolutePath().normalize()
        val repository = if (ignoreFilesAbove) null else repositoryBelowHome(named)
        return if (repository == null || repository == named) {
            ContextScope.Directory(named)
        } else {
            ContextScope.Selection(repository, files = emptyList(), directories = listOf(relative(repository, named)))
        }
    }

    private fun rootOf(item: SelectedItem, project: ProjectPlaces, ignoreFilesAbove: Boolean): Path {
        val directory = if (item.isDirectory) item.path else item.path.parent ?: item.path
        val repository = repositoryBelowHome(directory)
        val place = project.holding(item.path)
        return when {
            // Outside of the project: the repository it belongs to, else what was selected.
            place == null -> repository ?: directory
            // A repository in the project is a project of its own, for every cfc.
            repository != null && repository.startsWith(place) -> repository
            // The project is a part of a repository: the root is the project if cfc reads the rules above it itself.
            repository != null && !ignoreFilesAbove -> repository
            else -> place
        }
    }

    /**
     * The repository that holds [directory], unless it is, or holds, the home directory of the user.
     *
     * The two are compared as the directories they are, not as they are written: a home directory
     * may lie behind a link (`/home/me` to a network volume, `/var` to `/private/var`), and the
     * project may have been opened by the other name.
     */
    private fun repositoryBelowHome(directory: Path): Path? {
        val repository = repositories.repositoryRoot(directory) ?: return null
        val limit = home ?: return repository
        return repository.takeUnless { real(limit).startsWith(real(repository)) }
    }

    /**
     * The directory a path leads to, links resolved. Where the path does not exist to its end,
     * the part that exists is resolved and the rest is taken as written, so that two paths of
     * which one exists further than the other are still compared by the same names.
     */
    private fun real(path: Path): Path {
        val written = path.toAbsolutePath().normalize()
        var existing: Path? = written
        while (existing != null) {
            try {
                return existing.toRealPath().resolve(existing.relativize(written)).normalize()
            } catch (_: IOException) {
                existing = existing.parent
            }
        }
        return written
    }

    /** Drops what lies below a selected directory: the directory already stands for it. */
    private fun withoutNested(items: List<SelectedItem>): List<SelectedItem> {
        val directories = items.filter { it.isDirectory }.map { it.path }.toSet()
        return items.filter { item -> generateSequence(item.path.parent) { it.parent }.none { it in directories } }
    }

    private fun relative(root: Path, path: Path): String = root.relativize(path).joinToString("/") { it.toString() }
}
