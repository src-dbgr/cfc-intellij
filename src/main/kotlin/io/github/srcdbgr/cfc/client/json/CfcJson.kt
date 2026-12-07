package io.github.srcdbgr.cfc.client.json

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import io.github.srcdbgr.cfc.client.model.CfcCommand
import io.github.srcdbgr.cfc.client.model.CfcError
import io.github.srcdbgr.cfc.client.model.CfcErrorKind
import io.github.srcdbgr.cfc.client.model.CfcProtocolException
import io.github.srcdbgr.cfc.client.model.CfcSchemaException
import io.github.srcdbgr.cfc.client.model.CfcWarning
import io.github.srcdbgr.cfc.client.model.ChangeKind
import io.github.srcdbgr.cfc.client.model.ConcatDestination
import io.github.srcdbgr.cfc.client.model.ConcatResult
import io.github.srcdbgr.cfc.client.model.FileChange
import io.github.srcdbgr.cfc.client.model.FileEntry
import io.github.srcdbgr.cfc.client.model.FileFilter
import io.github.srcdbgr.cfc.client.model.PlanResult
import io.github.srcdbgr.cfc.client.model.ProgressEvent
import io.github.srcdbgr.cfc.client.model.SkipReason
import io.github.srcdbgr.cfc.client.model.Skipped
import io.github.srcdbgr.cfc.client.model.TokenCount
import io.github.srcdbgr.cfc.client.model.VersionInfo
import io.github.srcdbgr.cfc.client.model.WarningKind
import java.io.IOException
import java.io.Reader
import java.io.StringReader

/** What cfc wrote to standard output with `--json`: a result, or the error object. */
sealed interface CfcOutput<out R> {
    data class Success<R>(val result: R) : CfcOutput<R>

    data class Failure(val error: CfcError) : CfcOutput<Nothing>
}

/**
 * How many characters of an output are read before the reader gives up; `null` is no limit.
 *
 * @param total of the whole output
 * @param document of the field `document`, the one value of an output whose size the files of a
 *   project do not bound: it is read in one piece
 */
data class OutputLimits(val total: Long? = null, val document: Long? = null) {
    companion object {
        val NONE = OutputLimits()
    }
}

/**
 * Reads the JSON of cfc (`docs/cli.md`, schema version [SCHEMA_VERSION]) into the typed model.
 *
 * The object is read as a stream and never held as a text or as a tree: the list of files of a
 * large project is megabytes of JSON. A file is read, offered to the [FileFilter] and forgotten
 * unless that keeps it. A field the schema does not describe is passed over unread, which is how
 * fields that were added are tolerated; enumeration values that were added become "something
 * else" ([SkipReason.OTHER], [ChangeKind.OTHER], [CfcErrorKind.UNKNOWN], an event that is skipped), as the stability
 * rules of the schema ask of a reader.
 */
object CfcJson {
    const val SCHEMA_VERSION: Int = 1

    /**
     * Reads the one object of standard output: the result of [command], or the failure.
     *
     * @param limits how much of it is read before giving up
     * @throws CfcProtocolException if what is read is not what the schema promises
     * @throws CfcSchemaException if it is of another schema version
     * @throws io.github.srcdbgr.cfc.client.model.CfcOutputLimitException beyond [limit]
     */
    fun <R : Any> readOutput(
        command: CfcCommand<R>,
        reader: Reader,
        keep: FileFilter,
        limits: OutputLimits = OutputLimits.NONE,
    ): CfcOutput<R> {
        val limited = LimitedReader(reader, limits.total)
        val wantsDocument = (command as? CfcCommand.Concat)?.destination == ConcatDestination.InResult
        val fields = try {
            readTopLevel(JsonReader(limited), limited, if (wantsDocument) limits.document ?: Long.MAX_VALUE else null, keep)
        } catch (e: IOException) {
            throw CfcProtocolException("The cfc output is not JSON (${e.message})", e)
        } catch (e: JsonParseException) {
            throw CfcProtocolException("The cfc output is not JSON (${e.message})", e)
        } catch (e: IllegalStateException) {
            // The reader met another kind of value than the one that was asked for.
            throw CfcProtocolException("The cfc output is not the JSON of cfc (${e.message})", e)
        }

        fields.scalars.objOrNull("error")?.let { return CfcOutput.Failure(error(it)) }

        @Suppress("UNCHECKED_CAST") // each branch returns the result type its command declares
        val result = when (command) {
            is CfcCommand.Concat -> concat(fields)
            is CfcCommand.Plan -> plan(fields)
            CfcCommand.Version -> version(fields.scalars)
        } as R
        return CfcOutput.Success(result)
    }

    /** [readOutput] of a text that is already in memory. */
    fun <R : Any> parseOutput(command: CfcCommand<R>, stdout: String, keep: FileFilter = FileFilter { true }): CfcOutput<R> =
        readOutput(command, StringReader(stdout), keep)

    /**
     * Parses a line of `--progress`. `null` for an event this plugin does not know, and for a line
     * that is no event at all: progress is for showing, a line that cannot be read fails nothing.
     */
    fun parseProgressLine(line: String): ProgressEvent? {
        if (line.isBlank()) return null
        return try {
            val event = JsonParser.parseString(line).takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return null
            when (event.string("event")) {
                "scan" -> ProgressEvent.Scan(event.long("entries"), event.stringOrNull("path"))
                "fit" -> ProgressEvent.Fit(offered = event.int("offered"), total = event.int("total"), taken = event.int("taken"))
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
        } catch (_: JsonParseException) {
            null
        }
    }

    /**
     * The top level of an output: its small fields as a tree, its files as the filter kept them.
     *
     * @param overBudget how many of all its files did not fit a budget of tokens, kept or not
     * @param deleted how many of all its files are changed files that were deleted, kept or not
     */
    private class TopLevel(val scalars: JsonObject, val files: List<FileEntry>?, val overBudget: Int, val deleted: Int)

    /** The fields that are read; every other is skipped without being held. */
    private val SMALL_FIELDS = setOf(
        "schema_version", "command", "error",
        "root", "format", "output", "bytes", "tokens", "token_budget", "counts", "warnings",
        "estimated_bytes", "total_bytes",
        "version", "commands", "formats", "token_encodings", "features",
    )

    /** @param documentLimit how many characters the document may take in the JSON; `null` if it is not wanted and passed over */
    private fun readTopLevel(json: JsonReader, input: LimitedReader, documentLimit: Long?, keep: FileFilter): TopLevel {
        val scalars = JsonObject()
        var files: MutableList<FileEntry>? = null
        var overBudget = 0
        var deleted = 0
        json.beginObject()
        while (json.hasNext()) {
            val name = json.nextName()
            when {
                name == "files" && json.peek() == JsonToken.BEGIN_ARRAY -> {
                    val kept = files ?: mutableListOf<FileEntry>().also { files = it }
                    json.beginArray()
                    while (json.hasNext()) {
                        val entry = JsonParser.parseReader(json)
                        if (!entry.isJsonObject) throw CfcProtocolException("The field 'files' of the cfc output is not an array of objects")
                        fileEntry(entry.asJsonObject).let {
                            when (it.skipped?.reason) {
                                SkipReason.OVER_BUDGET -> overBudget++
                                SkipReason.DELETED -> deleted++
                                else -> Unit
                            }
                            if (keep.keep(it)) kept += it
                        }
                    }
                    json.endArray()
                }
                name == "document" && documentLimit != null ->
                    scalars.add(name, input.within(documentLimit) { JsonParser.parseReader(json) })
                name in SMALL_FIELDS -> {
                    scalars.add(name, JsonParser.parseReader(json))
                    // Another schema may have other types anywhere: say what is wrong, not what it tripped over.
                    if (name == "schema_version") checkSchemaVersion(scalars)
                }
                else -> json.skipValue()
            }
        }
        json.endObject()
        checkSchemaVersion(scalars)
        return TopLevel(scalars, files, overBudget, deleted)
    }

    private fun checkSchemaVersion(fields: JsonObject) {
        val schemaVersion = fields.int("schema_version")
        if (schemaVersion != SCHEMA_VERSION) throw CfcSchemaException(schemaVersion, SCHEMA_VERSION)
    }

    private fun files(fields: TopLevel): List<FileEntry> =
        fields.files ?: throw CfcProtocolException("The cfc output lacks the field 'files'")

    private fun concat(fields: TopLevel): ConcatResult = with(fields.scalars) {
        val counts = obj("counts")
        ConcatResult(
            root = string("root"),
            format = string("format"),
            output = stringOrNull("output"),
            bytes = long("bytes"),
            tokens = objOrNull("tokens")?.let(::tokenCount),
            embeddedCount = counts.int("embedded"),
            skippedCount = counts.int("skipped"),
            files = files(fields),
            warnings = warnings(this),
            document = stringOrNull("document"),
            tokenBudget = longOrNull("token_budget"),
            overBudgetCount = fields.overBudget,
            deletedCount = fields.deleted,
        )
    }

    private fun plan(fields: TopLevel): PlanResult = with(fields.scalars) {
        val counts = obj("counts")
        PlanResult(
            root = string("root"),
            format = string("format"),
            estimatedBytes = long("estimated_bytes"),
            totalBytes = long("total_bytes"),
            selectedCount = counts.int("selected"),
            leftOutCount = counts.int("left_out"),
            files = files(fields),
            warnings = warnings(this),
            tokens = objOrNull("tokens")?.let(::tokenCount),
            tokenBudget = longOrNull("token_budget"),
            overBudgetCount = fields.overBudget,
        )
    }

    /** `warnings` was added within schema version 1, to `concat` first and to `plan` later: a cfc from before has none. */
    private fun warnings(root: JsonObject): List<CfcWarning> =
        if (root.present("warnings") != null) root.objects("warnings").map(::warning) else emptyList()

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
        change = file.objOrNull("change")?.let(::change),
    )

    private fun change(change: JsonObject): FileChange {
        val kind = change.string("kind")
        return FileChange(ChangeKind.fromWireName(kind), kind, from = change.stringOrNull("from"))
    }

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

    private fun warning(warning: JsonObject): CfcWarning {
        val kind = warning.string("kind")
        return CfcWarning(WarningKind.fromWireName(kind), kind, message = warning.string("message"), path = warning.stringOrNull("path"))
    }

    private fun error(error: JsonObject): CfcError {
        val kind = error.string("kind")
        return CfcError(
            kind = CfcErrorKind.fromWireName(kind),
            wireKind = kind,
            message = error.string("message"),
            path = error.stringOrNull("path"),
            pattern = error.stringOrNull("pattern"),
            limit = error.longOrNull("limit"),
            tokenBudget = error.longOrNull("token_budget"),
            tokensNeeded = error.longOrNull("tokens_needed"),
        )
    }
}
