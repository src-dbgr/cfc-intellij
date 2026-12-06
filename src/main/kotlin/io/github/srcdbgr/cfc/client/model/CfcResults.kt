package io.github.srcdbgr.cfc.client.model

/** Why the content of a file is not in the document. */
enum class SkipReason(val wireName: String?) {
    BINARY("binary"),
    TOO_LARGE("too_large"),
    UNREADABLE("unreadable"),
    DIRECTORY("directory"),
    LINK_OUT_OF_PROJECT("link_out_of_project"),
    SPECIAL_FILE("special_file"),

    /** A directory that was named and that the scan does not list: an ignore file or a pattern hides it. It stands for no file. */
    IGNORED("ignored"),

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
)

data class TokenCount(val encoding: String, val count: Long)

/** Something a run did that its caller may not expect. */
data class CfcWarning(val kind: String, val message: String, val path: String?)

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

    data class Warning(val warning: CfcWarning) : ProgressEvent

    data object Cancelling : ProgressEvent

    data class Failed(val error: CfcError) : ProgressEvent
}
