package io.github.srcdbgr.cfc.client.model

/** What went wrong, as `error.kind` tells it. */
enum class CfcErrorKind(val wireName: String?) {
    USAGE("usage"),
    INVALID_PATTERN("invalid_pattern"),
    OUTSIDE_PROJECT("outside_project"),
    NOT_A_FILE("not_a_file"),
    OUTPUT_TOO_LARGE("output_too_large"),

    /** The document does not fit the budget of tokens even without a file: its header, its tree, the changes and their diff take more. */
    TOKEN_BUDGET_TOO_SMALL("token_budget_too_small"),

    /** The revision the changes were to be told from names no commit they can be told from. */
    INVALID_REVISION("invalid_revision"),

    /** Git could not tell what has changed: it is not installed, the root lies in no repository, or it failed. */
    GIT("git"),
    CANCELLED("cancelled"),
    IO("io"),
    WRITE("write"),
    INVALID_UTF8("invalid_utf8"),
    INTERNAL("internal"),

    /** The root lies in what a version control system keeps for itself, for a run that keeps to its project. cfc itself does not report it. */
    VCS_METADATA("vcs_metadata"),

    /** A kind this plugin does not know: cfc may add kinds within a schema version. Still a failure. */
    UNKNOWN(null),
    ;

    companion object {
        fun fromWireName(name: String): CfcErrorKind = entries.firstOrNull { it.wireName == name } ?: UNKNOWN
    }
}

/** The error object of cfc. */
data class CfcError(
    val kind: CfcErrorKind,
    /** The kind as cfc wrote it, also where [kind] is [CfcErrorKind.UNKNOWN]. */
    val wireKind: String,
    /** One sentence for a person. */
    val message: String,
    val path: String? = null,
    /** Only for [CfcErrorKind.INVALID_PATTERN]. */
    val pattern: String? = null,
    /** Only for [CfcErrorKind.OUTPUT_TOO_LARGE]: the limit in bytes. */
    val limit: Long? = null,
    /** Only for [CfcErrorKind.TOKEN_BUDGET_TOO_SMALL]: the budget in tokens. */
    val tokenBudget: Long? = null,
    /** Only for [CfcErrorKind.TOKEN_BUDGET_TOO_SMALL]: the tokens the document takes before its first file. */
    val tokensNeeded: Long? = null,
)

/** Every failure of the cfc client. Cancellation is not one: it is a `CancellationException`. */
sealed class CfcException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** cfc ran and reported a failure. */
class CfcFailedException(val error: CfcError, val exitCode: Int) : CfcException(error.message)

/** cfc could not be started, or what it wrote is not what `docs/cli.md` promises. */
class CfcProtocolException(message: String, cause: Throwable? = null) : CfcException(message, cause)

/** cfc wrote more than a command of its kind may: the output was not read to its end, and the process was ended. */
class CfcOutputLimitException(val limit: Long) : CfcException("cfc wrote more than $limit characters")

/** cfc writes a JSON schema this plugin does not read. */
class CfcSchemaException(val found: Int, val supported: Int) :
    CfcException("cfc writes schema version $found, this plugin reads $supported")

/** No usable cfc executable; [problem] says why. */
class CfcBinaryException(val problem: BinaryProblem, cause: Throwable? = null) :
    CfcException(problem.toString(), cause)

/** Why there is no usable cfc executable. A value for the UI to word, not a text. */
sealed interface BinaryProblem {
    /** The path of the settings names no file. */
    data class CustomNotFound(val path: String) : BinaryProblem

    /** The file of the settings may not be executed. */
    data class CustomNotExecutable(val path: String) : BinaryProblem

    /** No cfc is bundled for this operating system and processor. */
    data class UnsupportedPlatform(val osName: String, val osArch: String) : BinaryProblem

    /** The plugin should hold a cfc for this target and does not: the installation is damaged. */
    data class BundleMissing(val target: String, val expectedAt: String?) : BinaryProblem

    /** The bundled cfc could not be made executable or copied to where it can run. */
    data class InstallFailed(val path: String, val detail: String) : BinaryProblem

    /** The executable does not answer `version --json`: it is no cfc, too old, or cannot run here. */
    data class NotRunnable(val path: String, val detail: String) : BinaryProblem

    data class IncompatibleSchema(val path: String, val found: Int, val supported: Int) : BinaryProblem

    /** A cfc that lacks abilities the plugin relies on. */
    data class MissingFeatures(val path: String, val version: String, val missing: Set<String>) : BinaryProblem
}
