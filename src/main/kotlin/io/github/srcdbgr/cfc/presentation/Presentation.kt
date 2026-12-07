package io.github.srcdbgr.cfc.presentation

import com.intellij.openapi.util.NlsSafe
import com.intellij.openapi.util.io.FileUtil
import io.github.srcdbgr.cfc.CfcBundle
import io.github.srcdbgr.cfc.client.model.BinaryProblem
import io.github.srcdbgr.cfc.client.model.CfcBinaryException
import io.github.srcdbgr.cfc.client.model.CfcErrorKind
import io.github.srcdbgr.cfc.client.model.CfcException
import io.github.srcdbgr.cfc.client.model.CfcFailedException
import io.github.srcdbgr.cfc.client.model.CfcOutputLimitException
import io.github.srcdbgr.cfc.client.model.CfcProtocolException
import io.github.srcdbgr.cfc.client.model.CfcSchemaException
import io.github.srcdbgr.cfc.client.model.CfcWarning
import io.github.srcdbgr.cfc.client.model.ChangedFiles
import io.github.srcdbgr.cfc.client.model.FileEntry
import io.github.srcdbgr.cfc.client.model.SkipReason
import io.github.srcdbgr.cfc.client.model.Skipped
import io.github.srcdbgr.cfc.client.model.WarningKind
import io.github.srcdbgr.cfc.context.TokenText
import org.jetbrains.annotations.Nls
import java.io.File
import java.text.DecimalFormat
import java.text.NumberFormat

/**
 * How the values of the client are worded for a person: the one place that maps a skip reason, an
 * error kind or a binary problem to a text of the bundle. Notifications, the tool window and the
 * settings page all word them here, so they say the same.
 */
object Presentation {
    /**
     * A size in the units the plugin uses everywhere: powers of 1024 (`8 MiB`, `1.5 KiB`, `512 B`),
     * as cfc counts and as the settings are typed (`8M` is 8 MiB). One unit system, so that a limit
     * reads the same in the settings, in a notification and in the tool window.
     */
    @NlsSafe
    fun size(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        // The unit is chosen for the number as it is shown, rounded to two digits after the point: a byte less
        // than 1 MiB is 1 MiB, not 1,024 KiB.
        val unit = SIZE_UNITS.firstOrNull { rounded(bytes, it.first) < 1024 } ?: SIZE_UNITS.last()
        // Two digits after the point at most, and none that say nothing: 8 MiB, 1.5 KiB, 12.38 MiB.
        return SIZE_FORMAT.format(rounded(bytes, unit.first)) + " " + unit.second
    }

    private fun rounded(bytes: Long, unit: Long): Double = Math.round(bytes.toDouble() / unit * 100) / 100.0

    private val SIZE_UNITS = listOf(1L shl 10 to "KiB", 1L shl 20 to "MiB", 1L shl 30 to "GiB")
    private val SIZE_FORMAT get() = DecimalFormat("#,##0.##")

    @NlsSafe
    fun count(number: Long): String = NumberFormat.getIntegerInstance().format(number)

    /**
     * A number of tokens that somebody chose (a budget), as it is typed in the settings where that
     * is shorter: `100k`, `1M`, and `99,500` for what is no round number.
     */
    @NlsSafe
    fun tokens(number: Long): String = TokenText.format(number).takeIf { it.last().isLetter() } ?: count(number)

    /** A thing said twice: in a word or two, for a list or a narrow column, and in full, for a tooltip. */
    private class Words(@Nls val short: String, @Nls val long: String)

    /**
     * Why the content of a file is not in the document. The one table from a reason to its texts:
     * a reason that is added to the model does not compile until it has both.
     */
    private fun words(skipped: Skipped): Words = when (skipped.reason) {
        SkipReason.BINARY -> Words(CfcBundle.message("skip.short.binary"), CfcBundle.message("skip.binary"))
        SkipReason.TOO_LARGE -> Words(
            CfcBundle.message("skip.short.too.large"),
            skipped.size?.let { CfcBundle.message("skip.too.large.size", size(it)) } ?: CfcBundle.message("skip.too.large"),
        )
        SkipReason.UNREADABLE -> Words(
            CfcBundle.message("skip.short.unreadable"),
            skipped.message?.let { CfcBundle.message("skip.unreadable.message", it) } ?: CfcBundle.message("skip.unreadable"),
        )
        SkipReason.DIRECTORY -> Words(CfcBundle.message("skip.short.directory"), CfcBundle.message("skip.directory"))
        SkipReason.LINK_OUT_OF_PROJECT -> Words(CfcBundle.message("skip.short.link.out.of.project"), CfcBundle.message("skip.link.out.of.project"))
        SkipReason.SPECIAL_FILE -> Words(CfcBundle.message("skip.short.special.file"), CfcBundle.message("skip.special.file"))
        SkipReason.VCS_METADATA -> Words(CfcBundle.message("skip.short.vcs.metadata"), CfcBundle.message("skip.vcs.metadata"))
        SkipReason.IGNORED -> Words(CfcBundle.message("skip.short.ignored"), CfcBundle.message("skip.ignored"))
        SkipReason.OVER_BUDGET -> Words(CfcBundle.message("skip.short.over.budget"), CfcBundle.message("skip.over.budget"))
        SkipReason.DELETED -> Words(CfcBundle.message("skip.short.deleted"), CfcBundle.message("skip.deleted"))
        SkipReason.OTHER -> Words(skipped.wireReason, skipped.wireReason)
    }

    /** Whether a file is in the document, and if not, why: the one table for the status of a file. */
    private fun words(file: FileEntry): Words {
        val reason = file.skipped?.let(::words) ?: return Words(CfcBundle.message("status.embedded"), CfcBundle.message("status.in.document"))
        return Words(CfcBundle.message("status.skipped.short", reason.short), CfcBundle.message("status.skipped", reason.long))
    }

    /** Why the content of a file is not in the document, in full. */
    @Nls
    fun skipReason(skipped: Skipped): String = words(skipped).long

    /** Why the content of a file is not in the document, in a word or two. */
    @Nls
    fun skipReasonShort(skipped: Skipped): String = words(skipped).short

    /** `In document`, or why not, in full. */
    @Nls
    fun status(file: FileEntry): String = words(file).long

    /** `embedded`, or `skipped:` and why, in a word or two. */
    @Nls
    fun statusShort(file: FileEntry): String = words(file).short

    /*
     * Paths. What is shown is in the form of the platform: cfc writes `path` and `display_path` with the
     * separators of the system it runs on (`project\src\main.rs` on Windows), and so does the plugin for
     * what it shows of its own. What is compared is never a shown path: selections and the files of a run
     * are compared by `relative_path`, which has `/` between its names on every system.
     */

    /**
     * An absolute path as a person names it on this system: on Unix below the home directory from
     * `~`, on Windows as it is (there `~` is no way to write a path, and the IDE does not use it).
     */
    @NlsSafe
    fun path(path: String): String = FileUtil.getLocationRelativeToUserHome(path)

    /** The last name of a shown path, whichever separator it is written with. */
    @NlsSafe
    fun fileName(shownPath: String): String = shownPath.substringAfterLast('/').substringAfterLast('\\')

    /**
     * The path of a file from the root of its run, for showing: with the separators of the
     * platform. (`relative_path` has `/` on every system, which is right for comparing and for
     * handing back to cfc, and looks foreign in a table on Windows.)
     */
    @NlsSafe
    fun pathFromRoot(file: FileEntry): String = file.relativePath?.replace('/', File.separatorChar) ?: file.displayPath

    /**
     * A name or a path for a place with little room: at most [maxLength] characters, the middle
     * left out where it is longer (`~/…/project/target`), so that where it begins and what it ends
     * with can still be read.
     */
    @NlsSafe
    fun brief(text: String, maxLength: Int): String {
        if (text.length <= maxLength) return text
        val separator = if ('/' in text || '\\' !in text) '/' else '\\'
        val names = text.split(separator)
        // A path: where it begins (~, a drive, the first folder) if that leaves room, and as many of its last
        // names as fit, whole.
        if (names.size > 1) {
            val tails = names.drop(1).asReversed().runningFold("") { kept, name -> separator + name + kept }.drop(1)
            for (head in listOf(names.first() + separator + ELLIPSIS, ELLIPSIS)) {
                tails.lastOrNull { head.length + it.length <= maxLength }?.let { return head + it }
            }
        }
        // One long name (or a last name too long to keep whole): its beginning and its end.
        val last = names.last()
        val kept = maxLength - 1
        return last.take(kept - kept / 2) + ELLIPSIS + last.takeLast(kept / 2)
    }

    private const val ELLIPSIS = "…"

    /**
     * What a document of the changed files is of: the root, by its name, and since when.
     *
     * @param root the root of the run, as cfc names it
     * @param maxLength as long as the name of the root and the revision each get
     */
    @Nls
    fun changesOf(root: String, changes: ChangedFiles, maxLength: Int): String {
        val name = brief(fileName(root), maxLength)
        return changes.since?.let { CfcBundle.message("changes.of.since", name, brief(it, maxLength)) } ?: CfcBundle.message("changes.of", name)
    }

    /** A warning of a run, in a sentence. A kind without a text of its own is said as cfc said it. */
    @Nls
    fun warning(warning: CfcWarning): String = when (warning.kind) {
        WarningKind.IGNORED_FROM_ABOVE -> warning.path?.let { CfcBundle.message("warning.ignored.from.above", path(it)) } ?: warning.message
        WarningKind.OUTPUT_IN_PROJECT -> warning.path?.let { CfcBundle.message("warning.output.in.project", path(it)) } ?: warning.message
        WarningKind.OTHER -> warning.message
    }

    /** A short title for a failure. */
    @Nls
    fun failureTitle(failure: CfcException): String = when (failure) {
        is CfcBinaryException -> CfcBundle.message("failure.title.binary")
        is CfcFailedException -> when (failure.error.kind) {
            CfcErrorKind.INVALID_PATTERN -> CfcBundle.message("failure.title.invalid.pattern")
            CfcErrorKind.OUTPUT_TOO_LARGE -> CfcBundle.message("failure.title.too.large")
            CfcErrorKind.TOKEN_BUDGET_TOO_SMALL -> CfcBundle.message("failure.title.token.budget")
            CfcErrorKind.INVALID_REVISION -> CfcBundle.message("failure.title.revision")
            CfcErrorKind.GIT -> CfcBundle.message("failure.title.git")
            CfcErrorKind.WRITE -> CfcBundle.message("failure.title.write")
            CfcErrorKind.IO, CfcErrorKind.INVALID_UTF8 -> CfcBundle.message("failure.title.read")
            CfcErrorKind.OUTSIDE_PROJECT, CfcErrorKind.NOT_A_FILE, CfcErrorKind.VCS_METADATA -> CfcBundle.message("failure.title.selection")
            CfcErrorKind.CANCELLED -> CfcBundle.message("failure.title.cancelled")
            CfcErrorKind.USAGE, CfcErrorKind.INTERNAL, CfcErrorKind.UNKNOWN -> CfcBundle.message("failure.title.generic")
        }
        is CfcProtocolException, is CfcSchemaException, is CfcOutputLimitException -> CfcBundle.message("failure.title.protocol")
    }

    /** What went wrong, in a sentence or two. */
    @Nls
    fun failureText(failure: CfcException): String = when (failure) {
        is CfcBinaryException -> binaryProblem(failure.problem)
        is CfcFailedException -> when (failure.error.kind) {
            CfcErrorKind.OUTPUT_TOO_LARGE ->
                failure.error.limit?.let { CfcBundle.message("failure.too.large.limit", size(it)) } ?: failure.error.message
            CfcErrorKind.TOKEN_BUDGET_TOO_SMALL -> with(failure.error) {
                if (tokenBudget != null && tokensNeeded != null) {
                    CfcBundle.message("failure.token.budget", count(tokensNeeded), tokens(tokenBudget))
                } else {
                    message
                }
            }
            // A usage error is the plugin's own doing, not the user's: say so and show what cfc said.
            CfcErrorKind.USAGE -> CfcBundle.message("failure.usage", failure.error.message)
            else -> failure.error.message
        }
        is CfcSchemaException -> CfcBundle.message("failure.schema", failure.found, failure.supported)
        is CfcProtocolException -> CfcBundle.message("failure.protocol", failure.message.orEmpty())
        is CfcOutputLimitException -> CfcBundle.message("failure.output.limit", count(failure.limit))
    }

    @Nls
    fun binaryProblem(problem: BinaryProblem): String = when (problem) {
        is BinaryProblem.CustomNotFound -> CfcBundle.message("binary.custom.not.found", problem.path)
        is BinaryProblem.CustomNotExecutable -> CfcBundle.message("binary.custom.not.executable", problem.path)
        is BinaryProblem.UnsupportedPlatform -> CfcBundle.message("binary.unsupported.platform", problem.osName, problem.osArch)
        is BinaryProblem.BundleMissing -> CfcBundle.message("binary.bundle.missing", problem.target, problem.expectedAt.orEmpty())
        is BinaryProblem.InstallFailed -> CfcBundle.message("binary.install.failed", problem.path, problem.detail)
        is BinaryProblem.NotRunnable -> CfcBundle.message("binary.not.runnable", problem.path, problem.detail)
        is BinaryProblem.IncompatibleSchema -> CfcBundle.message("binary.incompatible.schema", problem.path, problem.found, problem.supported)
        is BinaryProblem.MissingFeatures ->
            CfcBundle.message("binary.missing.features", problem.path, problem.version, problem.missing.sorted().joinToString(", "))
    }
}
