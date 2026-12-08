package io.github.srcdbgr.cfc.client.model

import java.nio.file.Path

/** The layouts of a document, as `--format` names them. */
enum class CfcFormat(val cliName: String, val fileExtension: String) {
    PLAIN("plain", "txt"),
    MARKDOWN("markdown", "md"),
    XML("xml", "xml"),
}

/**
 * The filters and the layout of a document: what a user chooses apart from where the document is
 * taken from. This is the one definition of these options. The form of the tool window edits one,
 * the project remembers one, and [CfcOptions] carries one to cfc.
 *
 * It is plain data and knows no IDE; how a project remembers one is the business of the settings.
 */
data class CfcFilters(
    val format: CfcFormat = CfcFormat.PLAIN,
    /** Embed only files with one of these extensions (`rs` or `.rs`). */
    val extensions: List<String> = emptyList(),
    /** Embed only files these patterns match (gitignore syntax). */
    val includePatterns: List<String> = emptyList(),
    /** Ignore what these patterns match (gitignore syntax): not embedded, not in the tree. */
    val ignorePatterns: List<String> = emptyList(),
    /** Embed only files whose name contains this text; empty is no filter. */
    val nameContains: String = "",
    /** Embed only files whose content contains this text; empty is no filter. */
    val contentContains: String = "",
    /** Whether [nameContains] and [contentContains] tell upper case from lower case. */
    val caseSensitive: Boolean = false,
    /** Whether `.gitignore` and `.ignore` files are respected. */
    val respectIgnoreFiles: Boolean = true,
    /** Leave out files larger than this many bytes; 0 is the default of cfc. */
    val maxFileSizeBytes: Long = 0,
    val includeTree: Boolean = true,
    val includeHeader: Boolean = true,
)

/**
 * The files git tells as changed (`--changed`): what differs from the last commit in the working
 * tree, staged or not, and the files git has not been told about and does not ignore.
 */
data class ChangedFiles(
    /**
     * Tell the changes from this revision (a branch, a tag, a commit) instead of the last commit:
     * from where the history of the working tree left it. `null` is the last commit.
     */
    val since: String? = null,
    /** Show how the files have changed as well, as a unified diff in the document. */
    val diff: Boolean = false,
)

/**
 * What a run of cfc is made of: the project, the selection, and the filters and layout. `plan` and
 * `concat` take the same one, so that a plan is the plan of exactly that run.
 */
data class CfcOptions(
    /** The directory of the project (`ROOT`). */
    val root: Path,
    /**
     * Embed only what these paths name: paths relative to [root] with `/` between their names.
     * `null` is no restriction; an empty list selects nothing. Handed over on standard input, never
     * as arguments. Directories may be named only to a cfc that has
     * [CfcCapabilities.directoriesInFiles].
     */
    val files: List<String>? = null,
    val filters: CfcFilters = CfcFilters(),
    /**
     * Show in the directory tree only what is selected, not the whole of [root]. Only for a cfc
     * that has [CfcCapabilities.treeSelection].
     */
    val treeOfSelection: Boolean = false,
    /**
     * Embed only the files that have changed, of those the rest of the options select. `null` is no
     * such restriction. Only for a cfc that has [CfcCapabilities.changed].
     */
    val changed: ChangedFiles? = null,
    /**
     * Make the document of the files that fit into this many tokens; `null` is no budget. Only for
     * a cfc that has [CfcCapabilities.tokenBudget].
     */
    val tokenBudget: Long? = null,
    /**
     * Read nothing outside of [root]: a symbolic link that leads out of it is reported and not
     * followed. Only for a cfc that has [CfcCapabilities.keepToProject].
     */
    val keepToProject: Boolean = false,
)

/** Where the document of a `concat` goes. */
sealed interface ConcatDestination {
    /** Nowhere: the run only tells how large the document is (and how many tokens). */
    data object Measure : ConcatDestination

    /** Into the result ([ConcatResult.document]); the document is held in memory. */
    data object InResult : ConcatDestination

    /** Into a file, which is replaced only by a complete document. */
    data class ToFile(val file: Path) : ConcatDestination
}

/** A command of cfc with everything it needs; [R] is the type of its result. */
sealed interface CfcCommand<R : Any> {
    data class Concat(
        val options: CfcOptions,
        val destination: ConcatDestination,
        val countTokens: Boolean = false,
        /** Give up if the document would be larger than this many bytes; `null` is no limit. */
        val maxOutputBytes: Long? = null,
    ) : CfcCommand<ConcatResult>

    data class Plan(val options: CfcOptions) : CfcCommand<PlanResult>

    data object Version : CfcCommand<VersionInfo>
}

/**
 * Which of the files a result lists are kept in memory. A project may have hundreds of thousands
 * of files; a caller keeps the ones it is going to use. The counts of a result are those of cfc
 * and do not depend on it.
 */
fun interface FileFilter {
    fun keep(file: FileEntry): Boolean

    companion object {
        /** Keeps the first [limit] files that [wanted] accepts. A new one for every run: it counts. */
        fun first(limit: Int, wanted: (FileEntry) -> Boolean = { true }): FileFilter {
            var kept = 0
            return FileFilter { file -> kept < limit && wanted(file) && ++kept > 0 }
        }
    }
}
