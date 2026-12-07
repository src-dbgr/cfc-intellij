package io.github.srcdbgr.cfc.client.model

/** Why the content of a file is not in the document. */
enum class SkipReason(val wireName: String?) {
    BINARY("binary"),
    TOO_LARGE("too_large"),
    UNREADABLE("unreadable"),
    DIRECTORY("directory"),
    LINK_OUT_OF_PROJECT("link_out_of_project"),
    SPECIAL_FILE("special_file"),

    /** A symbolic link into what a version control system keeps for itself (`.git`, …), which no scan lists. */
    VCS_METADATA("vcs_metadata"),

    /** A directory that was named and that the scan does not list: an ignore file or a pattern hides it. It stands for no file. */
    IGNORED("ignored"),

    /** The run had a budget of tokens and the block of the file did not fit into what was left of it. */
    OVER_BUDGET("over_budget"),

    /** The file has changed by being deleted, in a run of the changed files: there is no content. */
    DELETED("deleted"),

    /** A reason this plugin does not know: cfc may add reasons within a schema version. */
    OTHER(null),
    ;

    companion object {
        fun fromWireName(name: String): SkipReason = entries.firstOrNull { it.wireName == name } ?: OTHER
    }
}

data class Skipped(
    val reason: SkipReason,
    /** The reason as cfc wrote it, also where [reason] is [SkipReason.OTHER]. */
    val wireReason: String,
    /** Only for [SkipReason.TOO_LARGE]: the size of the file in bytes. */
    val size: Long? = null,
    /** Only for [SkipReason.UNREADABLE]: what the system said. */
    val message: String? = null,
)

/** What became of a file, as git tells it. */
enum class ChangeKind(val wireName: String?) {
    ADDED("added"),
    MODIFIED("modified"),
    DELETED("deleted"),
    RENAMED("renamed"),
    UNTRACKED("untracked"),

    /** A kind this plugin does not know: cfc may add kinds within a schema version. */
    OTHER(null),
    ;

    companion object {
        fun fromWireName(name: String): ChangeKind = entries.firstOrNull { it.wireName == name } ?: OTHER
    }
}

/** What became of a file in a run of the changed files. */
data class FileChange(
    val kind: ChangeKind,
    /** The kind as cfc wrote it, also where [kind] is [ChangeKind.OTHER]. */
    val wireKind: String,
    /** Only for [ChangeKind.RENAMED]: the path the file had, from the root with `/` between the names. */
    val from: String? = null,
)

/** A file that passed the filters, in a plan or in the report of a run. */
data class FileEntry(
    /** Absolute; `null` if the name is not valid Unicode. */
    val path: String?,
    /** From the root with `/` between the names: what [CfcOptions.files] takes. `null` if not valid Unicode. */
    val relativePath: String?,
    /** The path the document shows; always text. */
    val displayPath: String,
    /** Bytes on disk; `null` if not known. */
    val size: Long?,
    /** Whether the document has a block for the file (with its content, or a marker if [skipped] is set). */
    val inDocument: Boolean,
    val skipped: Skipped?,
    /** What became of the file; `null` unless the run was one of the changed files. */
    val change: FileChange? = null,
)

data class TokenCount(val encoding: String, val count: Long)

/** What a warning is about, as its `kind` tells it. */
enum class WarningKind(val wireName: String?) {
    /** The output file is a file of the project and was left out of the document; `path` is the file. */
    OUTPUT_IN_PROJECT("output_in_project"),

    /**
     * The run has nothing to embed because an ignore file above its root hides every entry of it;
     * `path` is that ignore file. One warning per file.
     */
    IGNORED_FROM_ABOVE("ignored_from_above"),

    /** A kind this plugin does not know: cfc may add kinds within a schema version. Its message still says what it is about. */
    OTHER(null),
    ;

    companion object {
        fun fromWireName(name: String): WarningKind = entries.firstOrNull { it.wireName == name } ?: OTHER
    }
}

/** Something a run did, or found, that its caller may not expect. */
data class CfcWarning(
    val kind: WarningKind,
    /** The kind as cfc wrote it, also where [kind] is [WarningKind.OTHER]. */
    val wireKind: String,
    /** One sentence for a person, as cfc worded it. */
    val message: String,
    val path: String?,
)

data class ConcatResult(
    val root: String,
    val format: String,
    /** The file the document was written to; `null` without one. */
    val output: String?,
    /** The size of the document in bytes. */
    val bytes: Long,
    /** `null` unless the tokens were counted. */
    val tokens: TokenCount?,
    val embeddedCount: Int,
    val skippedCount: Int,
    /** The files that passed the filters, as far as the [FileFilter] of the run kept them. */
    val files: List<FileEntry>,
    val warnings: List<CfcWarning>,
    /** The document; `null` unless it was asked for with [ConcatDestination.InResult]. */
    val document: String?,
    /** The budget of tokens the document was fitted into; `null` for a run without one. */
    val tokenBudget: Long? = null,
    /** How many files were left out because they did not fit the budget: of all files, whatever the [FileFilter] kept. */
    val overBudgetCount: Int = 0,
    /** How many of the changed files were deleted and so have no content: of all files, whatever the [FileFilter] kept. */
    val deletedCount: Int = 0,
) {
    /** Those of [files] whose content is not in the document, with their reason. */
    val skippedFiles: List<FileEntry> get() = files.filter { it.skipped != null }
}

data class PlanResult(
    val root: String,
    val format: String,
    /** What the document would weigh. */
    val estimatedBytes: Long,
    /** The sum of the sizes of the selected files. */
    val totalBytes: Long,
    val selectedCount: Int,
    val leftOutCount: Int,
    /** The files that passed the filters, as far as the [FileFilter] of the run kept them. */
    val files: List<FileEntry>,
    /** What the run would warn about, as far as a plan can know; empty with a cfc whose plan has no warnings. */
    val warnings: List<CfcWarning> = emptyList(),
    /** The tokens of the document; `null` unless the plan had a budget, for which it reads the files as the run would. */
    val tokens: TokenCount? = null,
    /** The budget of tokens of the plan; `null` without one. */
    val tokenBudget: Long? = null,
    /** How many files would be left out because they do not fit the budget: of all files, whatever the [FileFilter] kept. */
    val overBudgetCount: Int = 0,
)

/** What a cfc can do, as `cfc version --json` tells. */
data class VersionInfo(
    val schemaVersion: Int,
    val version: String,
    val commands: Set<String>,
    val formats: Set<String>,
    val tokenEncodings: Set<String>,
    val features: Set<String>,
) {
    val capabilities: CfcCapabilities get() = CfcCapabilities(features)
}

/** A line of `--progress`. */
sealed interface ProgressEvent {
    data class Scan(val entries: Long, val path: String?) : ProgressEvent

    data class File(
        val index: Int,
        val total: Int,
        val displayPath: String,
        /** The size of the document so far. */
        val bytes: Long,
        /** The `skipped.reason` if the document does not hold the content of the file. */
        val skippedReason: String?,
    ) : ProgressEvent

    /** The files are read and fitted into a budget of tokens, between the scan and the files of the document. */
    data class Fit(
        /** How many of the [total] selected files have been offered a place. */
        val offered: Int,
        val total: Int,
        /** How many of them fit so far. */
        val taken: Int,
    ) : ProgressEvent

    data class Warning(val warning: CfcWarning) : ProgressEvent

    data object Cancelling : ProgressEvent

    data class Failed(val error: CfcError) : ProgressEvent
}
