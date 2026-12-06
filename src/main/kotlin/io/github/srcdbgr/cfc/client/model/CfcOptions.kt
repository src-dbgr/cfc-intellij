package io.github.srcdbgr.cfc.client.model

import java.nio.file.Path

/** The layouts of a document, as `--format` names them. */
enum class CfcFormat(val cliName: String, val fileExtension: String) {
    PLAIN("plain", "txt"),
    MARKDOWN("markdown", "md"),
    XML("xml", "xml"),
}

/**
 * What a document is made of: the project, the selection and the layout. It is the one model
 * every caller (an action, the tool window) describes a run with, and `plan` and `concat` take the
 * same one, so that a plan is the plan of exactly that run.
 */
data class CfcOptions(
    /** The directory of the project (`ROOT`). */
    val root: Path,
    /**
     * Embed only these files: paths relative to [root] with `/` between their names. `null` is no
     * restriction; an empty list selects no file. Handed over on standard input, never as arguments.
     */
    val files: List<String>? = null,
    val format: CfcFormat = CfcFormat.PLAIN,
    /** Embed only files with one of these extensions (`rs` or `.rs`). */
    val extensions: List<String> = emptyList(),
    /** Embed only files these patterns match (gitignore syntax). */
    val includePatterns: List<String> = emptyList(),
    /** Ignore what these patterns match (gitignore syntax): not embedded, not in the tree. */
    val ignorePatterns: List<String> = emptyList(),
    val nameContains: String? = null,
    val contentContains: String? = null,
    /** Whether [nameContains] and [contentContains] tell upper case from lower case. */
    val caseSensitive: Boolean = false,
    /** Whether `.gitignore` and `.ignore` files are respected. */
    val respectIgnoreFiles: Boolean = true,
    /** Leave out files larger than this many bytes; `null` is the default of cfc. */
    val maxFileSizeBytes: Long? = null,
    val includeTree: Boolean = true,
    val includeHeader: Boolean = true,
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

    /** Counts the tokens of a file. */
    data class Tokens(val file: Path) : CfcCommand<TokensResult>

    data object Version : CfcCommand<VersionInfo>
}
