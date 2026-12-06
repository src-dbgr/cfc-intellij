package io.github.srcdbgr.cfc.context

import java.nio.file.Path

/** Where a document is taken from. */
sealed interface ContextScope {
    /** The project root cfc scans (`ROOT`). */
    val root: Path

    /** Everything below [root] that passes the filters. */
    data class Directory(override val root: Path) : ContextScope

    /**
     * A selection below [root]: the named [files], and everything below the named [directories]
     * that passes the filters. Paths are relative to [root] with `/` between their names.
     */
    data class Selection(
        override val root: Path,
        val files: List<String>,
        val directories: List<String>,
    ) : ContextScope
}

/** A file or directory the user selected. */
data class SelectedItem(val path: Path, val isDirectory: Boolean)

/**
 * Turns what the user selected into a [ContextScope].
 *
 * The root is the project directory whenever the selection lies in it, not the selected folder:
 * cfc reads the ignore files from its root downwards, so only a run from the project root respects
 * the `.gitignore` of the project, and only then do the paths in the document begin with the name
 * of the project. A selection outside the project is taken from the deepest directory that holds
 * all of it.
 */
object ContextScopes {
    /**
     * @param projectDirectory the base directory of the project, if it has one
     * @return `null` for an empty selection and for one without a common directory (two drives)
     */
    fun ofSelection(items: Collection<SelectedItem>, projectDirectory: Path?): ContextScope? {
        val selected = withoutNested(items.map { it.copy(path = it.path.toAbsolutePath().normalize()) }.distinct())
        if (selected.isEmpty()) return null

        val project = projectDirectory?.toAbsolutePath()?.normalize()
        val root = when {
            project != null && selected.all { it.path.startsWith(project) } -> project
            // A single directory outside the project is a project of its own.
            selected.size == 1 && selected.single().isDirectory -> selected.single().path
            else -> commonDirectory(selected.map { it.path.parent ?: return null }) ?: return null
        }

        // The root itself is selected: the whole of it, no restriction.
        if (selected.any { it.isDirectory && it.path == root }) return ContextScope.Directory(root)

        val (directories, files) = selected.partition { it.isDirectory }
        return ContextScope.Selection(
            root = root,
            files = files.map { relative(root, it.path) }.sorted(),
            directories = directories.map { relative(root, it.path) }.sorted(),
        )
    }

    /** Drops what lies below a selected directory: the directory already stands for it. */
    private fun withoutNested(items: List<SelectedItem>): List<SelectedItem> {
        val directories = items.filter { it.isDirectory }.map { it.path }.toSet()
        return items.filter { item -> generateSequence(item.path.parent) { it.parent }.none { it in directories } }
    }

    private fun commonDirectory(directories: List<Path>): Path? =
        directories.reduce { common, next ->
            if (common.root != next.root) return null
            var candidate: Path? = common
            while (candidate != null && !next.startsWith(candidate)) candidate = candidate.parent
            candidate ?: return null
        }

    private fun relative(root: Path, path: Path): String = root.relativize(path).joinToString("/") { it.toString() }
}
