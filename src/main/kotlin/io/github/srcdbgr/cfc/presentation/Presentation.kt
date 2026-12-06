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
import io.github.srcdbgr.cfc.client.model.FileEntry
import io.github.srcdbgr.cfc.client.model.SkipReason
import io.github.srcdbgr.cfc.client.model.Skipped
import io.github.srcdbgr.cfc.client.model.WarningKind
import org.jetbrains.annotations.Nls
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

    @Nls
    fun skipReason(skipped: Skipped): String = when (skipped.reason) {
        SkipReason.BINARY -> CfcBundle.message("skip.binary")
        SkipReason.TOO_LARGE -> skipped.size?.let { CfcBundle.message("skip.too.large.size", size(it)) } ?: CfcBundle.message("skip.too.large")
        SkipReason.UNREADABLE -> skipped.message?.let { CfcBundle.message("skip.unreadable.message", it) } ?: CfcBundle.message("skip.unreadable")
        SkipReason.DIRECTORY -> CfcBundle.message("skip.directory")
        SkipReason.LINK_OUT_OF_PROJECT -> CfcBundle.message("skip.link.out.of.project")
        SkipReason.SPECIAL_FILE -> CfcBundle.message("skip.special.file")
        SkipReason.IGNORED -> CfcBundle.message("skip.ignored")
        SkipReason.VCS_METADATA -> CfcBundle.message("skip.vcs.metadata")
        SkipReason.OTHER -> skipped.wireReason
    }

    /** Why the content of a file is not in the document, in a word or two: for a list or a narrow column. */
    @Nls
    fun skipReasonShort(skipped: Skipped): String = when (skipped.reason) {
        SkipReason.BINARY -> CfcBundle.message("skip.short.binary")
        SkipReason.TOO_LARGE -> CfcBundle.message("skip.short.too.large")
        SkipReason.UNREADABLE -> CfcBundle.message("skip.short.unreadable")
        SkipReason.DIRECTORY -> CfcBundle.message("skip.short.directory")
        SkipReason.LINK_OUT_OF_PROJECT -> CfcBundle.message("skip.short.link.out.of.project")
        SkipReason.SPECIAL_FILE -> CfcBundle.message("skip.short.special.file")
        SkipReason.VCS_METADATA -> CfcBundle.message("skip.short.vcs.metadata")
        SkipReason.IGNORED -> CfcBundle.message("skip.short.ignored")
        SkipReason.OTHER -> skipped.wireReason
    }

    /** `embedded`, or `skipped:` and why, in a word or two. */
    @Nls
    fun statusShort(file: FileEntry): String =
        file.skipped?.let { CfcBundle.message("status.skipped.short", skipReasonShort(it)) } ?: CfcBundle.message("status.embedded")

    /** A path as a person names it: below the home directory, from `~`. */
    @NlsSafe
    fun path(path: String): String = FileUtil.getLocationRelativeToUserHome(path)

    /** `In document`, or why not, in full. */
    @Nls
    fun status(file: FileEntry): String {
        val skipped = file.skipped ?: return CfcBundle.message("status.in.document")
        return CfcBundle.message("status.skipped", skipReason(skipped))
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
