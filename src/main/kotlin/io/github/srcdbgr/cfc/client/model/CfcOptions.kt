package io.github.srcdbgr.cfc.client.model

import com.intellij.util.xmlb.annotations.OptionTag
import com.intellij.util.xmlb.annotations.XCollection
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
 * The properties are fields with the annotations of the IDE's serializer, which tell it that it
 * may persist them although they cannot be reassigned. So the IDE stores the class as it is,
 * without a second class that repeats every property. To cfc the annotations mean nothing.
 */
data class CfcFilters(
    @JvmField @OptionTag val format: CfcFormat = CfcFormat.PLAIN,
    /** Embed only files with one of these extensions (`rs` or `.rs`). */
    @JvmField @XCollection val extensions: List<String> = emptyList(),
    /** Embed only files these patterns match (gitignore syntax). */
    @JvmField @XCollection val includePatterns: List<String> = emptyList(),
    /** Ignore what these patterns match (gitignore syntax): not embedded, not in the tree. */
    @JvmField @XCollection val ignorePatterns: List<String> = emptyList(),
    /** Embed only files whose name contains this text; empty is no filter. */
    @JvmField @OptionTag val nameContains: String = "",
    /** Embed only files whose content contains this text; empty is no filter. */
    @JvmField @OptionTag val contentContains: String = "",
    /** Whether [nameContains] and [contentContains] tell upper case from lower case. */
    @JvmField @OptionTag val caseSensitive: Boolean = false,
    /** Whether `.gitignore` and `.ignore` files are respected. */
    @JvmField @OptionTag val respectIgnoreFiles: Boolean = true,
    /** Leave out files larger than this many bytes; 0 is the default of cfc. */
    @JvmField @OptionTag val maxFileSizeBytes: Long = 0,
    @JvmField @OptionTag val includeTree: Boolean = true,
    @JvmField @OptionTag val includeHeader: Boolean = true,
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
