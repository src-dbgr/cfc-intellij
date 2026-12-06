package io.github.srcdbgr.cfc.context

import io.github.srcdbgr.cfc.client.CfcClient
import io.github.srcdbgr.cfc.client.model.CfcCommand
import io.github.srcdbgr.cfc.client.model.CfcOptions
import io.github.srcdbgr.cfc.client.model.ConcatDestination
import io.github.srcdbgr.cfc.client.model.ConcatResult
import io.github.srcdbgr.cfc.client.model.PlanResult
import io.github.srcdbgr.cfc.client.model.ProgressEvent
import java.nio.file.Path

/** Everything that determines a document: where it is taken from and what it is made of. */
data class ContextRequest(
    val scope: ContextScope,
    val filters: ContextFilters,
    /** Patterns that are ignored on top of [ContextFilters.ignorePatterns] (the "always ignore" of the settings). */
    val alwaysIgnore: List<String> = emptyList(),
)

typealias ProgressListener = (ProgressEvent) -> Unit

/**
 * The use cases of the plugin, in terms of cfc commands: what the actions and the tool window
 * ask for. It is the one place where a [ContextRequest] becomes [CfcOptions], so a preview, a
 * token count, a copy and a save of the same request are runs over the same files.
 *
 * It knows no IDE: it is given a [CfcClient] and returns results or throws the client's failures.
 */
class ContextGenerator(private val client: CfcClient) {
    /** What a run would embed and how large it would be (`cfc plan`). */
    suspend fun preview(request: ContextRequest, onProgress: ProgressListener? = null): PlanResult =
        client.plan(options(request, onProgress), onProgress)

    /** The exact size and token count of the document, which is written nowhere. */
    suspend fun measure(request: ContextRequest, onProgress: ProgressListener? = null): ConcatResult =
        concat(request, ConcatDestination.Measure, maxOutputBytes = null, onProgress)

    /**
     * The document itself, in [ConcatResult.document].
     *
     * @param maxOutputBytes fail with `output_too_large` instead of holding a larger document in memory
     */
    suspend fun render(request: ContextRequest, maxOutputBytes: Long?, onProgress: ProgressListener? = null): ConcatResult =
        concat(request, ConcatDestination.InResult, maxOutputBytes, onProgress)

    /** Writes the document to [file], which is replaced only by a complete document. */
    suspend fun save(request: ContextRequest, file: Path, onProgress: ProgressListener? = null): ConcatResult =
        concat(request, ConcatDestination.ToFile(file), maxOutputBytes = null, onProgress)

    private suspend fun concat(
        request: ContextRequest,
        destination: ConcatDestination,
        maxOutputBytes: Long?,
        onProgress: ProgressListener?,
    ): ConcatResult = client.concat(
        CfcCommand.Concat(options(request, onProgress), destination, countTokens = true, maxOutputBytes = maxOutputBytes),
        onProgress,
    )

    /**
     * The options of the run for a request.
     *
     * cfc takes a selection as a list of files. Selected directories are therefore resolved to
     * their files first, by cfc itself: a plan of the root with the same filters lists every file
     * that would be embedded (ignore files respected), and those below a selected directory are
     * kept. The plugin decides nothing about a file but whether it lies below such a directory.
     */
    private suspend fun options(request: ContextRequest, onProgress: ProgressListener?): CfcOptions {
        val unrestricted = baseOptions(request)
        return when (val scope = request.scope) {
            is ContextScope.Directory -> unrestricted
            is ContextScope.Selection -> {
                val below = if (scope.directories.isEmpty()) emptyList() else filesBelow(scope.directories, client.plan(unrestricted, onProgress))
                unrestricted.copy(files = (scope.files + below).distinct())
            }
        }
    }

    private fun filesBelow(directories: List<String>, plan: PlanResult): List<String> {
        val selected = directories.toSet()
        return plan.files.mapNotNull { it.relativePath }.filter { path -> ancestors(path).any { it in selected } }
    }

    /** `a/b/c.txt` gives `a/b`, `a`. */
    private fun ancestors(relativePath: String): Sequence<String> =
        generateSequence(relativePath.substringBeforeLast('/', "")) { it.substringBeforeLast('/', "") }.takeWhile { it.isNotEmpty() }

    private fun baseOptions(request: ContextRequest): CfcOptions = with(request.filters) {
        CfcOptions(
            root = request.scope.root,
            files = null,
            format = format,
            extensions = extensions,
            includePatterns = includePatterns,
            ignorePatterns = (request.alwaysIgnore + ignorePatterns).distinct(),
            nameContains = nameContains.ifEmpty { null },
            contentContains = contentContains.ifEmpty { null },
            caseSensitive = caseSensitive,
            respectIgnoreFiles = respectGitignore,
            maxFileSizeBytes = maxFileSizeBytes,
            includeTree = includeTree,
            includeHeader = includeHeader,
        )
    }
}
