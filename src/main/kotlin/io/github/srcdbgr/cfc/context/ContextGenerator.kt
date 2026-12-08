package io.github.srcdbgr.cfc.context

import io.github.srcdbgr.cfc.client.CfcClient
import io.github.srcdbgr.cfc.client.exec.CfcExecutor
import io.github.srcdbgr.cfc.client.model.CfcCapabilities
import io.github.srcdbgr.cfc.client.model.CfcCommand
import io.github.srcdbgr.cfc.client.model.CfcFilters
import io.github.srcdbgr.cfc.client.model.CfcOptions
import io.github.srcdbgr.cfc.client.model.CfcWarning
import io.github.srcdbgr.cfc.client.model.ChangedFiles
import io.github.srcdbgr.cfc.client.model.ConcatDestination
import io.github.srcdbgr.cfc.client.model.ConcatResult
import io.github.srcdbgr.cfc.client.model.FileEntry
import io.github.srcdbgr.cfc.client.model.FileFilter
import io.github.srcdbgr.cfc.client.model.PlanResult
import io.github.srcdbgr.cfc.client.model.ProgressEvent
import io.github.srcdbgr.cfc.client.model.SkipReason
import io.github.srcdbgr.cfc.client.model.WarningKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.nio.file.Path

/** Everything that determines a document: where it is taken from and what it is made of. */
data class ContextRequest(
    val scope: ContextScope,
    val filters: CfcFilters,
    /** Patterns that are ignored on top of [CfcFilters.ignorePatterns] (the "always ignore" of the settings). */
    val alwaysIgnore: List<String> = emptyList(),
    /**
     * What the cfc that is going to run this can do. It was asked when the root was chosen, and the
     * request is made for it; the default is a cfc that can do no more than the plugin requires,
     * which is right for every cfc.
     */
    val capabilities: CfcCapabilities = CfcCapabilities(CfcCapabilities.REQUIRED),
    /**
     * Take only the files of the scope that have changed, as git tells them; `null` is all of
     * them. Only for a cfc that can ([CfcCapabilities.changed]): whoever makes the request has asked.
     */
    val changed: ChangedFiles? = null,
    /**
     * Fit the document into this many tokens; `null` is no budget. Only for a cfc that can
     * ([CfcCapabilities.tokenBudget]).
     */
    val tokenBudget: Long? = null,
    /**
     * Read nothing outside of the root of the scope: no symbolic link is followed out of it. For
     * a project whose files are not trusted to be what they seem. Only for a cfc that can
     * ([CfcCapabilities.keepToProject]).
     */
    val keepToProject: Boolean = false,
)

typealias ProgressListener = (ProgressEvent) -> Unit

/**
 * A document was asked for and there is no file to put into it: nothing of what was selected
 * passes the filters and the ignore files. Such a document (a header and perhaps a tree) is not
 * produced: it would replace what is on the clipboard, or an earlier file, with nothing.
 */
class NothingToEmbedException(
    /**
     * The selected directories that stand for no file, as far as that is known: cfc reports them
     * as ignored, or (with a cfc that takes files only) no file of the plan lies below them. As
     * the document would show them.
     */
    val emptyDirectories: List<String> = emptyList(),
    /**
     * The ignore files above the root that hide every entry of it, if cfc says that this is why
     * there is nothing: absolute paths.
     */
    val ignoreFilesAbove: List<String> = emptyList(),
    /** The budget of tokens, if there are files and not one of them fits into it: that is then why there is nothing. */
    val tokenBudget: Long? = null,
    /** What was asked for, if the run was one of the changed files and nothing has changed. */
    val changed: ChangedFiles? = null,
) : Exception("No file to embed")

/**
 * The use cases of the plugin, in terms of cfc commands: what the actions and the tool window
 * ask for. It is the one place where a [ContextRequest] becomes [CfcOptions], so a preview, a
 * token count, a copy and a save of the same request are runs over the same files.
 *
 * It is also the place that decides, by what the cfc of a request can do ([CfcCapabilities]), how a
 * selection is run, and falls back where cfc cannot.
 *
 * It knows no IDE: it is given a [CfcClient] and returns results or throws the client's failures.
 */
class ContextGenerator(private val client: CfcClient) {
    /**
     * What a run would embed and how large it would be (`cfc plan`). The result lists the first [MAX_LISTED_FILES] files.
     *
     * Without a budget of tokens that is a scan, for which no file is read (unless a filter
     * searches their content). With one, cfc reads the files as the run would, since only that
     * tells which of them fit: the plan then costs what the run costs, and says exactly what the
     * run will say.
     */
    suspend fun preview(request: ContextRequest, onProgress: ProgressListener? = null): PlanResult =
        client.plan(resolve(request, onProgress).options, FileFilter.first(MAX_LISTED_FILES), onProgress)

    /**
     * About how large the document would be, in bytes: the estimate of a plan, for which no file
     * is read. `null` for a request with a budget of tokens: its plan would read every file a
     * second time to tell, and that is not worth an estimate.
     */
    suspend fun estimate(request: ContextRequest): Long? =
        if (request.tokenBudget != null) null else client.plan(resolve(request, null).options, FileFilter { false }).estimatedBytes

    /** The exact size and token count of the document, which is written nowhere. The result lists the first [MAX_LISTED_FILES] files. */
    suspend fun measure(request: ContextRequest, onProgress: ProgressListener? = null): ConcatResult =
        concat(resolve(request, onProgress).options, ConcatDestination.Measure, null, FileFilter.first(MAX_LISTED_FILES), onProgress)

    /**
     * The document itself, in [ConcatResult.document]. The result lists the files that were skipped.
     *
     * @param maxOutputBytes fail with `output_too_large` instead of holding a larger document in
     *   memory; `null` is the ceiling of the client ([CfcExecutor.MAX_DOCUMENT_BYTES])
     * @throws NothingToEmbedException if the document would hold the content of no file
     */
    suspend fun render(request: ContextRequest, maxOutputBytes: Long?, onProgress: ProgressListener? = null): ConcatResult {
        val resolved = resolve(request, onProgress)
        if (resolved.selectsFiles == false) throw NothingToEmbedException(resolved.emptyDirectories)
        // Whether the document holds anything shows in the document: it is in memory and is simply not handed out.
        val result = concat(resolved.options, ConcatDestination.InResult, maxOutputBytes, skippedFiles(), onProgress)
        if (holdsNothing(request, result.embeddedCount, result.skippedCount)) throw nothingToEmbed(request, result)
        return result
    }

    /**
     * Writes the document to [file], which is replaced only by a complete document. The result lists the files that were skipped.
     *
     * A document without a file is not to replace an earlier one, and cfc writes whatever it is
     * asked for. So where there is an earlier file, cfc is asked first what the run would select
     * (unless that is known). Where there is none, the run is simply made, and a document that
     * turns out to hold no file is removed again: nothing was there to keep, and the project is
     * not scanned (nor, with a content filter, searched) twice.
     *
     * With a budget of tokens the question costs more: whether any file fits can only be told by
     * reading the files, so over an earlier file they are read twice, once by the plan and once
     * by the run. That is the price of never replacing a document by one that holds no file; it
     * is paid only where there is a file to keep, and a save to a new file reads them once.
     *
     * @throws NothingToEmbedException if no file is selected; [file] is then as it was before
     */
    suspend fun save(request: ContextRequest, file: Path, onProgress: ProgressListener? = null): ConcatResult {
        val resolved = resolve(request, onProgress)
        // A file is written by cfc itself, so whether there is anything to write is asked beforehand, unless it is known.
        if (resolved.selectsFiles == false) throw NothingToEmbedException(resolved.emptyDirectories)
        val replaces = withContext(Dispatchers.IO) { Files.exists(file) }
        if (replaces && resolved.selectsFiles == null) {
            // The plan of exactly that run: with a budget it reads the files, as that is the only way to know
            // whether one of them fits (see above). It is no estimate; it is what keeps the earlier file.
            val plan = client.plan(resolved.options, FileFilter.first(MAX_LISTED_FILES) { it.skipped?.reason == SkipReason.IGNORED }, onProgress)
            if (holdsNothing(request, plan.selectedCount, plan.leftOutCount)) {
                throw nothingToEmbed(request, plan.files, plan.warnings, plan.tokenBudget.takeIf { plan.overBudgetCount > 0 })
            }
        }
        val result = concat(resolved.options, ConcatDestination.ToFile(file), null, skippedFiles(), onProgress)
        if (!replaces && holdsNothing(request, result.embeddedCount, result.skippedCount)) {
            withContext(Dispatchers.IO) { Files.deleteIfExists(file) }
            throw nothingToEmbed(request, result)
        }
        return result
    }

    private suspend fun concat(
        options: CfcOptions,
        destination: ConcatDestination,
        maxOutputBytes: Long?,
        keep: FileFilter,
        onProgress: ProgressListener?,
    ): ConcatResult = client.concat(CfcCommand.Concat(options, destination, countTokens = true, maxOutputBytes = maxOutputBytes), keep, onProgress)

    /**
     * The options of a run.
     *
     * @param selectsFiles whether the run selects at least one file, if resolving it has already shown that; else `null`
     * @param emptyDirectories the selected directories that resolving has shown to stand for no file
     */
    private class Resolved(val options: CfcOptions, val selectsFiles: Boolean?, val emptyDirectories: List<String> = emptyList())

    private suspend fun resolve(request: ContextRequest, onProgress: ProgressListener?): Resolved {
        val filters = request.filters.copy(ignorePatterns = (request.alwaysIgnore + request.filters.ignorePatterns).distinct())
        // Whether a run keeps to its project holds for every run of the request, also for a plan that only resolves folders.
        val options = CfcOptions(request.scope.root, files = null, filters, keepToProject = request.keepToProject)
        val resolved = when (val scope = request.scope) {
            is ContextScope.Directory -> Resolved(options, selectsFiles = null)
            is ContextScope.Selection -> resolveSelection(scope, options, request.capabilities, onProgress)
        }
        // What narrows the run of a scope down, whatever the scope is: added last, so that a plan that only
        // resolves the folders of a selection (above) lists every file below them, changed or not, fitting or not.
        return Resolved(
            resolved.options.copy(changed = request.changed, tokenBudget = request.tokenBudget),
            // Files that are known to be selected may still not have changed.
            selectsFiles = resolved.selectsFiles.takeIf { it == false || request.changed == null },
            emptyDirectories = resolved.emptyDirectories,
        )
    }

    /**
     * Whether a document would hold nothing worth having. That is one without the content of any
     * file; but a document of the changed files says what has changed (its list of the changes, and
     * the diff) also where it holds no file as it is now: all that changed was deleted, or is
     * binary, or did not fit a budget. Such a document holds nothing only if nothing has changed.
     *
     * @param inDocument the files with their content in the document
     * @param leftOut the files that pass the filters and whose content is not in it
     */
    private fun holdsNothing(request: ContextRequest, inDocument: Int, leftOut: Int): Boolean =
        if (request.changed != null) inDocument + leftOut == 0 else inDocument == 0

    /**
     * A selection is a list of paths for cfc, and a tree of its own.
     *
     * **The tree.** By default the tree of cfc is the tree of its root. For a selection that is
     * the wrong tree: one small file would carry the listing of a whole repository. A cfc that can
     * restrict the tree to what is embedded is asked to (`--tree selection`); with any other, a
     * selection gets no tree. Either way cfc then need not walk the root for files that are named.
     *
     * **Directories.** A cfc that takes directories in its list is handed them as they are: a
     * directory stands for the files its scan lists below it, and one the scan does not list comes
     * back with the skip reason `ignored`.
     * For any other, a selected directory is resolved to its files first, by cfc itself: a plan of
     * the root with the same filters lists every file that would be embedded (ignore files
     * respected), and those below a selected directory are kept. The plugin decides nothing about
     * a file but whether it lies below such a directory.
     */
    private suspend fun resolveSelection(
        scope: ContextScope.Selection,
        ofRoot: CfcOptions,
        capabilities: CfcCapabilities,
        onProgress: ProgressListener?,
    ): Resolved {
        val restrictTree = ofRoot.filters.includeTree && capabilities.treeSelection
        val options = ofRoot.copy(filters = ofRoot.filters.copy(includeTree = restrictTree), treeOfSelection = restrictTree)
        if (capabilities.directoriesInFiles || scope.directories.isEmpty()) {
            return Resolved(options.copy(files = scope.files + scope.directories), selectsFiles = null)
        }
        val below = filesBelow(scope.directories, options, onProgress)
        val files = (scope.files + below).distinct()
        // The files of the directories are known to be selected. Whether files that were named beside them pass
        // the filters is open; and if there is no file at all, there is nothing to select.
        return Resolved(
            options.copy(files = files),
            selectsFiles = if (scope.files.isEmpty()) files.isNotEmpty() else null,
            emptyDirectories = scope.directories.filter { directory -> below.none { it.startsWith("$directory/") } }
                .map { shownPath(scope.root, it) },
        )
    }

    /** The files a run over the root would embed that lie below one of [directories]; only their paths are kept. */
    private suspend fun filesBelow(directories: List<String>, options: CfcOptions, onProgress: ProgressListener?): List<String> {
        val selected = directories.toSet()
        val below = FileFilter { file -> file.inDocument && file.relativePath?.let { path -> ancestors(path).any { it in selected } } == true }
        return client.plan(options, below, onProgress).files.mapNotNull { it.relativePath }
    }

    /**
     * The path the document would show for a path of the root: from the name of the root, with
     * the separators of the platform, as cfc writes its `display_path`. For telling the user; what
     * is compared are the relative paths, which have `/` on every system.
     */
    private fun shownPath(root: Path, relativePath: String): String =
        (listOfNotNull(root.fileName?.toString()) + relativePath.split('/')).joinToString(File.separator)

    /** `a/b/c.txt` gives `a/b`, `a`. */
    private fun ancestors(relativePath: String): Sequence<String> =
        generateSequence(relativePath.substringBeforeLast('/', "")) { it.substringBeforeLast('/', "") }.takeWhile { it.isNotEmpty() }

    /**
     * Nothing to embed, with what cfc says about why: the named directories its scan does not
     * list (as the document would show them), and the ignore files above the root that hide
     * everything.
     */
    private fun nothingToEmbed(request: ContextRequest, files: List<FileEntry>, warnings: List<CfcWarning>, tokenBudget: Long?) =
        NothingToEmbedException(
            emptyDirectories = files.filter { it.skipped?.reason == SkipReason.IGNORED }.map { it.displayPath },
            ignoreFilesAbove = warnings.filter { it.kind == WarningKind.IGNORED_FROM_ABOVE }.mapNotNull { it.path },
            tokenBudget = tokenBudget,
            changed = request.changed,
        )

    private fun nothingToEmbed(request: ContextRequest, result: ConcatResult) =
        nothingToEmbed(request, result.files, result.warnings, result.tokenBudget.takeIf { result.overBudgetCount > 0 })

    /**
     * The files a notification names: those whose content is not in the document. Not those a
     * budget of tokens left out: they may be most of a project, they are said as a number (which
     * the result has of all of them), and they are not to take the places of the files that are named.
     */
    private fun skippedFiles(): FileFilter = FileFilter.first(MAX_LISTED_FILES) { it.skipped != null && it.skipped.reason != SkipReason.OVER_BUDGET }

    companion object {
        /** How many files a result holds for showing; the counts of a result are those of all files. */
        const val MAX_LISTED_FILES: Int = 20_000
    }
}
