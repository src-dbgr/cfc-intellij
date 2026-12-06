package io.github.srcdbgr.cfc.client.args

import io.github.srcdbgr.cfc.client.model.CfcCommand
import io.github.srcdbgr.cfc.client.model.CfcOptions
import io.github.srcdbgr.cfc.client.model.ConcatDestination

/**
 * Turns a typed command into the arguments of cfc: the one place that knows the names of its
 * options (`docs/cli.md`).
 *
 * - Every invocation asks for `--json`.
 * - An option with a value is written as `--name=value`, so that a value that begins with `-`
 *   (a pattern, a text to search) is never taken for an option.
 * - The selected files never become arguments: they go to standard input (`--files-from=- --null`),
 *   so that a selection of any size fits.
 */
object CfcArguments {
    fun of(command: CfcCommand<*>, progress: Boolean = false): CfcInvocation = when (command) {
        is CfcCommand.Concat -> concat(command, progress)
        is CfcCommand.Plan -> plan(command, progress)
        is CfcCommand.Tokens -> CfcInvocation(listOf("tokens", "--json", "--", command.file.toString()), stdin = null)
        CfcCommand.Version -> CfcInvocation(listOf("version", "--json"), stdin = null)
    }

    private fun concat(command: CfcCommand.Concat, progress: Boolean): CfcInvocation {
        val arguments = start("concat", progress)
        when (val destination = command.destination) {
            ConcatDestination.Measure -> Unit
            ConcatDestination.InResult -> arguments += "--include-document"
            is ConcatDestination.ToFile -> arguments += "--output=${destination.file}"
        }
        if (command.countTokens) arguments += "--tokens"
        command.maxOutputBytes?.let { arguments += "--max-output=$it" }
        return finish(arguments, command.options)
    }

    private fun plan(command: CfcCommand.Plan, progress: Boolean): CfcInvocation =
        finish(start("plan", progress), command.options)

    private fun start(name: String, progress: Boolean): MutableList<String> =
        mutableListOf(name, "--json").apply { if (progress) add("--progress") }

    /** Appends what `plan` and `concat` share, and the root. */
    private fun finish(arguments: MutableList<String>, options: CfcOptions): CfcInvocation {
        with(options) {
            arguments += "--format=${format.cliName}"
            extensions.forEach { arguments += "--ext=$it" }
            includePatterns.forEach { arguments += "--include=$it" }
            ignorePatterns.forEach { arguments += "--ignore=$it" }
            nameContains?.let { arguments += "--name=$it" }
            contentContains?.let { arguments += "--grep=$it" }
            if (caseSensitive) arguments += "--case-sensitive"
            if (!respectIgnoreFiles) arguments += "--no-ignore-files"
            maxFileSizeBytes?.let { arguments += "--max-file-size=$it" }
            if (!includeTree) arguments += "--no-tree"
            if (!includeHeader) arguments += "--no-header"
            if (files != null) {
                arguments += "--files-from=-"
                arguments += "--null"
            }
            arguments += "--"
            arguments += root.toString()
        }
        return CfcInvocation(arguments, options.files?.let(::nulTerminated))
    }

    /** The list `--files-from - --null` reads: every path ends with a NUL byte. */
    private fun nulTerminated(files: List<String>): ByteArray =
        buildString(files.sumOf { it.length + 1 }) { files.forEach { append(it).append('\u0000') } }.toByteArray(Charsets.UTF_8)
}
