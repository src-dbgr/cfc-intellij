package io.github.srcdbgr.cfc.client.json

import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import io.github.srcdbgr.cfc.client.model.CfcCommand
import io.github.srcdbgr.cfc.client.model.CfcError
import io.github.srcdbgr.cfc.client.model.CfcErrorKind
import io.github.srcdbgr.cfc.client.model.CfcProtocolException
import io.github.srcdbgr.cfc.client.model.CfcSchemaException
import io.github.srcdbgr.cfc.client.model.CfcWarning
import io.github.srcdbgr.cfc.client.model.ConcatResult
import io.github.srcdbgr.cfc.client.model.FileEntry
import io.github.srcdbgr.cfc.client.model.PlanResult
import io.github.srcdbgr.cfc.client.model.ProgressEvent
import io.github.srcdbgr.cfc.client.model.SkipReason
import io.github.srcdbgr.cfc.client.model.Skipped
import io.github.srcdbgr.cfc.client.model.TokenCount
import io.github.srcdbgr.cfc.client.model.TokensResult
import io.github.srcdbgr.cfc.client.model.VersionInfo

/** What cfc wrote to standard output with `--json`: a result, or the error object. */
sealed interface CfcOutput<out R> {
    data class Success<R>(val result: R) : CfcOutput<R>

    data class Failure(val error: CfcError) : CfcOutput<Nothing>
}

/**
 * Reads the JSON of cfc (`docs/cli.md`, schema version [SCHEMA_VERSION]) into the typed model.
 *
 * It reads the JSON as a tree (Gson, which every IDE ships) and takes from it the fields the
 * schema describes: fields that were added since are passed over, enumeration values that were
 * added become "something else" ([SkipReason.OTHER], [CfcErrorKind.UNKNOWN], an event that is
 * skipped), as the stability rules of the schema ask of a reader.
 */
object CfcJson {
    const val SCHEMA_VERSION: Int = 1

    /** Parses the one object of standard output: the result of [command], or the failure. */
    fun <R : Any> parseOutput(command: CfcCommand<R>, stdout: String): CfcOutput<R> {
        val root = parseObject(stdout)
        val schemaVersion = root.int("schema_version")
        if (schemaVersion != SCHEMA_VERSION) throw CfcSchemaException(schemaVersion, SCHEMA_VERSION)

        root.objOrNull("error")?.let { return CfcOutput.Failure(error(it)) }

        @Suppress("UNCHECKED_CAST") // each branch returns the result type its command declares
        val result = when (command) {
            is CfcCommand.Concat -> concat(root)
            is CfcCommand.Plan -> plan(root)
            is CfcCommand.Tokens -> tokens(root)
            CfcCommand.Version -> version(root)
        } as R
        return CfcOutput.Success(result)
    }

    /**
     * Parses a line of `--progress`. `null` for an event this plugin does not know, and for a line
     * that is no event at all: progress is for showing, a line that cannot be read fails nothing.
     */
    fun parseProgressLine(line: String): ProgressEvent? {
        if (line.isBlank()) return null
        return try {
            val event = parseObject(line)
            when (event.string("event")) {
                "scan" -> ProgressEvent.Scan(event.long("entries"), event.stringOrNull("path"))
                "file" -> ProgressEvent.File(
                    index = event.int("index"),
                    total = event.int("total"),
                    displayPath = event.string("display_path"),
                    bytes = event.long("bytes"),
                    skippedReason = event.stringOrNull("skipped"),
                )
                "warning" -> ProgressEvent.Warning(warning(event))
                "cancelling" -> ProgressEvent.Cancelling
                "error" -> ProgressEvent.Failed(error(event))
                else -> null
            }
        } catch (_: CfcProtocolException) {
            null
        }
    }

    private fun parseObject(text: String): JsonObject {
        val element = try {
            JsonParser.parseString(text)
        } catch (e: JsonParseException) {
            throw CfcProtocolException("The cfc output is not JSON", e)
        }
        if (!element.isJsonObject) throw CfcProtocolException("The cfc output is not a JSON object")
        return element.asJsonObject
    }

    private fun concat(root: JsonObject): ConcatResult {
        val counts = root.obj("counts")
        return ConcatResult(
            root = root.string("root"),
            format = root.string("format"),
            output = root.stringOrNull("output"),
            bytes = root.long("bytes"),
            tokens = root.objOrNull("tokens")?.let(::tokenCount),
            embeddedCount = counts.int("embedded"),
            skippedCount = counts.int("skipped"),
            files = root.objects("files").map(::fileEntry),
            // `warnings` was added within schema version 1: a cfc from before has none.
            warnings = if (root.present("warnings") != null) root.objects("warnings").map(::warning) else emptyList(),
            document = root.stringOrNull("document"),
        )
    }

    private fun plan(root: JsonObject): PlanResult {
        val counts = root.obj("counts")
        return PlanResult(
            root = root.string("root"),
            format = root.string("format"),
            estimatedBytes = root.long("estimated_bytes"),
            totalBytes = root.long("total_bytes"),
            selectedCount = counts.int("selected"),
            leftOutCount = counts.int("left_out"),
            files = root.objects("files").map(::fileEntry),
        )
    }

    private fun tokens(root: JsonObject): TokensResult =
        TokensResult(input = root.stringOrNull("input"), bytes = root.long("bytes"), tokens = tokenCount(root.obj("tokens")))

    private fun version(root: JsonObject): VersionInfo = VersionInfo(
        schemaVersion = root.int("schema_version"),
        version = root.string("version"),
        commands = root.strings("commands").toSet(),
        formats = root.strings("formats").toSet(),
        tokenEncodings = root.strings("token_encodings").toSet(),
        features = root.strings("features").toSet(),
    )

    private fun fileEntry(file: JsonObject): FileEntry = FileEntry(
        path = file.stringOrNull("path"),
        relativePath = file.stringOrNull("relative_path"),
        displayPath = file.string("display_path"),
        size = file.longOrNull("size"),
        inDocument = file.boolean("in_document"),
        skipped = file.objOrNull("skipped")?.let(::skipped),
    )

    private fun skipped(skipped: JsonObject): Skipped {
        val reason = skipped.string("reason")
        return Skipped(
            reason = SkipReason.fromWireName(reason),
            wireReason = reason,
            size = skipped.longOrNull("size"),
            message = skipped.stringOrNull("message"),
        )
    }

    private fun tokenCount(tokens: JsonObject): TokenCount = TokenCount(tokens.string("encoding"), tokens.long("count"))

    private fun warning(warning: JsonObject): CfcWarning =
        CfcWarning(kind = warning.string("kind"), message = warning.string("message"), path = warning.stringOrNull("path"))

    private fun error(error: JsonObject): CfcError {
        val kind = error.string("kind")
        return CfcError(
            kind = CfcErrorKind.fromWireName(kind),
            wireKind = kind,
            message = error.string("message"),
            path = error.stringOrNull("path"),
            pattern = error.stringOrNull("pattern"),
            limit = error.longOrNull("limit"),
        )
    }
}
