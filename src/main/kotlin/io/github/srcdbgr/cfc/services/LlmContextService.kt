package io.github.srcdbgr.cfc.services

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.readAction
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.guessProjectDir
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.platform.ide.progress.withBackgroundProgress
import com.intellij.platform.util.coroutines.childScope
import com.intellij.platform.util.progress.reportSequentialProgress
import io.github.srcdbgr.cfc.CfcBundle
import io.github.srcdbgr.cfc.client.model.CfcException
import io.github.srcdbgr.cfc.client.model.ConcatResult
import io.github.srcdbgr.cfc.client.model.PlanResult
import io.github.srcdbgr.cfc.client.model.ProgressEvent
import io.github.srcdbgr.cfc.context.ContextRequest
import io.github.srcdbgr.cfc.context.ContextScope
import io.github.srcdbgr.cfc.context.ContextScopes
import io.github.srcdbgr.cfc.context.ProgressListener
import io.github.srcdbgr.cfc.context.SelectedItem
import io.github.srcdbgr.cfc.notification.CfcNotifier
import io.github.srcdbgr.cfc.settings.CfcSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.annotations.Nls
import java.awt.datatransfer.StringSelection
import java.nio.file.Path

/**
 * What the plugin does for a project, for the actions and the tool window alike: copy a document,
 * save one, preview one, count its tokens.
 *
 * Threading: every operation runs in a coroutine as a cancellable background task with progress
 * and never blocks the UI thread. The virtual file system is read in a read action; the clipboard
 * is written on the UI thread. Cancelling the task cancels cfc cleanly.
 *
 * Failures do not leave this class as exceptions: the user is told ([CfcNotifier]), and the
 * operation yields nothing.
 */
@Service(Service.Level.PROJECT)
class LlmContextService(private val project: Project, private val coroutineScope: CoroutineScope) {
    private val notifier = CfcNotifier(project)

    /** Generates the document and puts it on the clipboard, unless it is larger than the settings allow. */
    fun copyToClipboard(spec: ContextSpec): Job = coroutineScope.launch {
        val limit = CfcSettings.getInstance().maxClipboardBytes
        val result = run(CfcBundle.message("progress.copy"), spec, onTooLarge = { offerSaveInstead(spec, it) }) { request, progress ->
            CfcService.getInstance().generator.render(request, limit, progress)
        } ?: return@launch
        withContext(Dispatchers.EDT) {
            CopyPasteManager.getInstance().setContents(StringSelection(result.document.orEmpty()))
        }
        notifier.copied(result)
    }

    private fun offerSaveInstead(spec: ContextSpec, limit: Long?) {
        notifier.tooLargeForClipboard(limit, spec.filters.format) { file -> saveToFile(spec, file) }
    }

    /** Generates the document into [file]. A file has no size limit. */
    fun saveToFile(spec: ContextSpec, file: Path): Job = coroutineScope.launch {
        val result = run(CfcBundle.message("progress.save", file.fileName), spec) { request, progress ->
            CfcService.getInstance().generator.save(request, file, progress)
        } ?: return@launch
        // The IDE learns of the new file now, not at its next scan.
        withContext(Dispatchers.IO) { LocalFileSystem.getInstance().refreshAndFindFileByNioFile(file) }
        notifier.saved(result, file)
    }

    /** What a run would embed; `null` if that could not be found out (the user was told). */
    suspend fun preview(spec: ContextSpec): PlanResult? =
        run(CfcBundle.message("progress.preview"), spec) { request, progress ->
            CfcService.getInstance().generator.preview(request, progress)
        }

    /** The exact size and token count of the document; `null` if that could not be found out (the user was told). */
    suspend fun measure(spec: ContextSpec): ConcatResult? =
        run(CfcBundle.message("progress.tokens"), spec) { request, progress ->
            CfcService.getInstance().generator.measure(request, progress)
        }

    /** A scope for the coroutines of a UI that belongs to this project; cancelled when [owner] is disposed. */
    fun childScope(owner: Disposable): CoroutineScope =
        coroutineScope.childScope("cfc UI").also { scope -> Disposer.register(owner) { scope.cancel() } }

    private suspend fun <T : Any> run(
        @Nls title: String,
        spec: ContextSpec,
        onTooLarge: ((limit: Long?) -> Unit)? = null,
        operation: suspend (ContextRequest, ProgressListener) -> T,
    ): T? {
        val request = request(spec) ?: run {
            notifier.nothingSelected()
            return null
        }
        return try {
            withBackgroundProgress(project, title, cancellable = true) {
                reportSequentialProgress(ProgressDisplay.STEPS) { reporter -> withDisplay(ProgressDisplay(reporter)) { operation(request, it) } }
            }
        } catch (e: CfcException) {
            notifier.failed(e, onTooLarge)
            null
        }
    }

    private suspend fun request(spec: ContextSpec): ContextRequest? {
        val scope = when (val source = spec.source) {
            is ContextSource.Directory -> ContextScope.Directory(source.directory)
            is ContextSource.Selection -> readAction {
                ContextScopes.ofSelection(source.files.mapNotNull(::selectedItem), project.guessProjectDir()?.let(LocalFiles::pathOf))
            }
        } ?: return null
        return ContextRequest(scope, spec.filters, CfcSettings.getInstance().alwaysIgnore)
    }

    private fun selectedItem(file: VirtualFile): SelectedItem? =
        if (file.isValid) LocalFiles.pathOf(file)?.let { SelectedItem(it, file.isDirectory) } else null

    /**
     * Runs [operation] off the caller's thread (which may be the UI thread: a button of the tool
     * window) and shows its progress. cfc reports from the thread that reads its output, and faster
     * than anybody can read: the events go through a conflated channel to one coroutine that shows
     * the latest.
     */
    private suspend fun <T> withDisplay(display: ProgressDisplay, operation: suspend (ProgressListener) -> T): T = coroutineScope {
        val events = Channel<ProgressEvent>(Channel.CONFLATED)
        launch { for (event in events) display.show(event) }
        try {
            withContext(Dispatchers.Default) { operation { event -> events.trySend(event) } }
        } finally {
            events.close()
        }
    }

    companion object {
        fun getInstance(project: Project): LlmContextService = project.service()
    }
}
