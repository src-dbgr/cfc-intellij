package io.github.srcdbgr.cfc.services

import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import io.github.srcdbgr.cfc.CfcBundle
import io.github.srcdbgr.cfc.client.model.CfcErrorKind
import io.github.srcdbgr.cfc.client.model.CfcException
import io.github.srcdbgr.cfc.client.model.CfcFailedException
import io.github.srcdbgr.cfc.client.model.ConcatResult
import io.github.srcdbgr.cfc.client.model.PlanResult
import io.github.srcdbgr.cfc.context.ContextRequest
import io.github.srcdbgr.cfc.context.NothingToEmbedException
import io.github.srcdbgr.cfc.context.ProgressListener
import io.github.srcdbgr.cfc.notification.CfcNotifier
import io.github.srcdbgr.cfc.notification.UserPrompts
import io.github.srcdbgr.cfc.presentation.Presentation
import io.github.srcdbgr.cfc.settings.CfcSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.annotations.Nls
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicBoolean

/**
 * What the plugin does for a project, for the actions and the tool window alike: copy a document,
 * save one, preview one, count its tokens. It puts the parts together and does none of their work:
 * the [ContextRequestResolver] says what to run, the generator of [CfcService] runs it, as a
 * [BackgroundProgress] task, and the [CfcNotifier] reports.
 *
 * **One run at a time.** A project has one clipboard and one user: while a run is under way, a
 * second one is refused with a notification, whoever asks for it. (The first can be cancelled at
 * its progress indicator.)
 *
 * Failures do not leave this class as exceptions: the user is told, and the operation yields
 * nothing.
 */
@Service(Service.Level.PROJECT)
class LlmContextService(private val project: Project, private val coroutineScope: CoroutineScope) {
    private val notifier = CfcNotifier(project, project.service<UserPrompts>())
    private val resolver = ContextRequestResolver(project, cfc = { CfcService.getInstance().client.version() })
    private val progress = BackgroundProgress(project)
    private val running = AtomicBoolean()

    /**
     * Whether the changed files can be asked for in this project, as far as that is known without
     * waiting: if not, the user is told why, and nothing is to be asked of them or read of the
     * repository. (A cfc that has not said yet what it can do is asked by the run, which then says.)
     */
    fun changesAvailable(): Boolean = when {
        !ProjectTrust.allowsGit(project) -> false.also { notifier.changesUntrusted() }
        CfcService.getInstance().knownCapabilities()?.changed == false -> false.also { notifier.changesUnsupported() }
        else -> true
    }

    /** Generates the document and puts it on the clipboard, unless it is larger than the settings (or the memory) allow. */
    fun copyToClipboard(spec: ContextSpec): Job = launchExclusively {
        val limit = CfcSettings.getInstance().maxClipboardBytes
        val key = if (spec.changes != null) "progress.copy.changed" else "progress.copy"
        val result = run(CfcBundle.message(key), spec, onTooLarge = { request, limit -> offerAlternatives(spec, request, limit) }) { request, listener ->
            CfcService.getInstance().generator.render(request, limit, listener)
        } ?: return@launchExclusively
        ClipboardWriter.write(result.document.orEmpty())
        // What a budget left out is listed by a preview of the tool window. (The changed files of a root are not
        // a source the tool window has.)
        notifier.copied(result, spec.changes, narrow = if (spec.changes == null) ({ notifier.narrow(narrowable(spec)) }) else null)
    }

    /**
     * The document does not fit the clipboard: say how large it is and what can be done. cfc gives up
     * at the limit without knowing the size, so the size is the estimate of a plan: a scan, for which
     * no file is read. If that cannot be had, the notification does without. It also does without
     * for a request with a budget of tokens: a plan of that reads every file, which would be a second
     * run of the whole, after the progress of the first has gone, for one number.
     */
    private suspend fun offerAlternatives(spec: ContextSpec, request: ContextRequest, limit: Long?) {
        val estimated = try {
            CfcService.getInstance().generator.estimate(request)?.takeIf { limit == null || it > limit }
        } catch (_: CfcException) {
            null
        }
        notifier.tooLargeForClipboard(limit, estimated, spec.filters.format, narrowable(spec)) { file -> saveToFile(spec, file) }
    }

    /**
     * What the tool window is given for narrowing a document down: the files of the request,
     * unless the tool window made the request itself and has them (and its filters) already, or
     * the request was for the changed files of a root, which are no selection.
     */
    private fun narrowable(spec: ContextSpec): List<VirtualFile>? =
        (spec.source as? ContextSource.Selection)?.files?.takeUnless { spec.fromToolWindow || spec.changes != null }

    /** Generates the document into [file]. A file has no size limit. */
    fun saveToFile(spec: ContextSpec, file: Path): Job = launchExclusively {
        val result = run(CfcBundle.message("progress.save", Presentation.fileName(file.toString())), spec) { request, listener ->
            CfcService.getInstance().generator.save(request, file, listener)
        } ?: return@launchExclusively
        // The IDE learns of the new file now, not at its next scan.
        withContext(Dispatchers.IO) { LocalFileSystem.getInstance().refreshAndFindFileByNioFile(file) }
        notifier.saved(result, file)
    }

    /** What a run would embed; `null` if that could not be found out (the user was told). */
    suspend fun preview(spec: ContextSpec): PlanResult? = exclusively {
        run(CfcBundle.message("progress.preview"), spec) { request, listener -> CfcService.getInstance().generator.preview(request, listener) }
    }

    /** The exact size and token count of the document; `null` if that could not be found out (the user was told). */
    suspend fun measure(spec: ContextSpec): ConcatResult? = exclusively {
        run(CfcBundle.message("progress.tokens"), spec) { request, listener -> CfcService.getInstance().generator.measure(request, listener) }
    }

    /**
     * Starts [operation] if no run is under way. The turn is taken before this returns, on the
     * caller's thread: of two requests, the one that was made first runs.
     */
    private fun launchExclusively(operation: suspend () -> Unit): Job {
        if (!takeTurn()) return Job().apply { complete() }
        return coroutineScope.launch {
            try {
                operation()
            } finally {
                running.set(false)
            }
        }
    }

    private suspend fun <T : Any> exclusively(operation: suspend () -> T?): T? {
        if (!takeTurn()) return null
        try {
            return operation()
        } finally {
            running.set(false)
        }
    }

    private fun takeTurn(): Boolean = running.compareAndSet(false, true).also { taken -> if (!taken) notifier.busy() }

    private suspend fun <T : Any> run(
        @Nls title: String,
        spec: ContextSpec,
        onTooLarge: (suspend (request: ContextRequest, limit: Long?) -> Unit)? = null,
        operation: suspend (ContextRequest, ProgressListener) -> T,
    ): T? {
        // Whoever asks: no run that has git started in a project that is not trusted.
        if (spec.changes != null && !ProjectTrust.allowsGit(project)) {
            notifier.changesUntrusted()
            return null
        }
        try {
            // Everything that may take time is inside the task, where it shows and can be cancelled: also
            // resolving, which asks the executable what it is the first time (a custom one may be slow to say).
            return progress.run(title) { listener ->
                when (val resolution = resolver.resolve(spec)) {
                    is RequestResolution.Resolved -> try {
                        operation(resolution.request, listener)
                    } catch (e: CfcFailedException) {
                        if (e.error.kind != CfcErrorKind.OUTPUT_TOO_LARGE || onTooLarge == null) throw e
                        null.also { onTooLarge(resolution.request, e.error.limit) }
                    }
                    RequestResolution.NothingSelected -> null.also { notifier.nothingSelected() }
                    is RequestResolution.SeveralRoots -> null.also { notifier.severalRoots(resolution.roots) }
                    RequestResolution.ChangesUnsupported -> null.also { notifier.changesUnsupported() }
                    is RequestResolution.CannotKeepToProject -> null.also { notifier.untrustedUnsupported(resolution.version) }
                }
            }
        } catch (e: NothingToEmbedException) {
            notifier.nothingToEmbed(e.emptyDirectories, e.ignoreFilesAbove, e.tokenBudget, e.changed)
        } catch (e: CfcException) {
            notifier.failed(e)
        }
        return null
    }

    companion object {
        fun getInstance(project: Project): LlmContextService = project.service()
    }
}
