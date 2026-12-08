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
 * - The selection never becomes arguments: it goes to standard input (`--files-from=- --null`),
 *   so that a selection of any size fits.
 */
object CfcArguments {
    fun of(command: CfcCommand<*>, progress: Boolean = false): CfcInvocation = when (command) {
        is CfcCommand.Concat -> concat(command, progress)
        is CfcCommand.Plan -> plan(command, progress)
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
        with(options.filters) {
            arguments += "--format=${format.cliName}"
            extensions.forEach { arguments += "--ext=$it" }
            includePatterns.forEach { arguments += "--include=$it" }
            ignorePatterns.forEach { arguments += "--ignore=$it" }
            if (nameContains.isNotEmpty()) arguments += "--name=$nameContains"
            if (contentContains.isNotEmpty()) arguments += "--grep=$contentContains"
            if (caseSensitive) arguments += "--case-sensitive"
            if (!respectIgnoreFiles) arguments += "--no-ignore-files"
            if (maxFileSizeBytes != 0L) arguments += "--max-file-size=$maxFileSizeBytes"
            if (!includeTree) arguments += "--no-tree"
            if (!includeHeader) arguments += "--no-header"
        }
        // `--tree` and `--no-tree` exclude each other; the default scope (the project) is not written.
        if (options.treeOfSelection && options.filters.includeTree) arguments += "--tree=selection"
        options.changed?.let { changed ->
            arguments += "--changed"
            changed.since?.let { arguments += "--since=$it" }
            if (changed.diff) arguments += "--diff"
        }
        options.tokenBudget?.let { arguments += "--token-budget=$it" }
        if (options.keepToProject) arguments += KEEP_TO_PROJECT
        if (options.files != null) {
            arguments += "--files-from=-"
            arguments += "--null"
        }
        arguments += "--"
        arguments += options.root.toString()
        return CfcInvocation(arguments, options.files?.let(::nulTerminated))
    }

    /** The option of a cfc that has the ability `keep_to_project`. The one place that names it, should it get another name. */
    private const val KEEP_TO_PROJECT = "--keep-to-project"

    /** The list `--files-from - --null` reads: every path ends with a NUL byte. */
    private fun nulTerminated(files: List<String>): ByteArray =
        buildString(files.sumOf { it.length + 1 }) { files.forEach { append(it).append('\u0000') } }.toByteArray(Charsets.UTF_8)
}
