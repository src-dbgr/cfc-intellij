package io.github.srcdbgr.cfc.actions

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.platform.ide.progress.runWithModalProgressBlocking
import io.github.srcdbgr.cfc.CfcBundle
import io.github.srcdbgr.cfc.client.model.ChangedFiles
import io.github.srcdbgr.cfc.context.BaseBranch
import io.github.srcdbgr.cfc.services.ContextSource
import io.github.srcdbgr.cfc.services.ContextSpec
import io.github.srcdbgr.cfc.services.LlmContextService
import io.github.srcdbgr.cfc.services.LocalFiles
import io.github.srcdbgr.cfc.services.ProjectDirectory
import io.github.srcdbgr.cfc.services.ProjectTrust
import io.github.srcdbgr.cfc.settings.CfcSettings
import io.github.srcdbgr.cfc.ui.RevisionPrompt
import io.github.srcdbgr.cfc.ui.SaveTargetChooser
import java.nio.file.Path

/**
 * An action on the files and folders that are selected (in the Project view, or wherever files
 * are selected), or on the file of the editor that has the focus. It is there for a selection of local files: cfc reads the disk, so a file inside
 * an archive or on a remote system is none it could embed.
 *
 * The run uses the defaults of the settings and no filter: what is selected is what is embedded.
 */
abstract class SelectionContextAction : DumbAwareAction() {
    final override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    final override fun update(event: AnActionEvent) {
        event.presentation.isEnabledAndVisible = event.project != null && selection(event) != null
    }

    final override fun actionPerformed(event: AnActionEvent) {
        val project = event.project ?: return
        val files = selection(event) ?: return
        perform(project, ContextSpec(ContextSource.Selection(files), CfcSettings.getInstance().defaultFilters()))
    }

    /** What the action acts on; `null` if that is nothing, or nothing cfc could read. */
    private fun selection(event: AnActionEvent): List<VirtualFile>? = selectedFiles(event).takeIf { it.isNotEmpty() && it.all(LocalFiles::isLocal) }

    protected abstract fun perform(project: Project, spec: ContextSpec)
}

/**
 * What an action acts on: the files that are selected where the focus is (the Project view,
 * a list of changes, …), and in an editor the file of that editor. So the keyboard shortcut
 * takes the selection of the Project view while that has the focus, and the current file while
 * an editor has it, as every action on files does. Empty where nothing is selected.
 */
private fun selectedFiles(event: AnActionEvent): List<VirtualFile> =
    event.getData(CommonDataKeys.VIRTUAL_FILE_ARRAY)?.toList()?.takeIf { it.isNotEmpty() }
        ?: listOfNotNull(event.getData(CommonDataKeys.VIRTUAL_FILE))

/** Copy as LLM Context: the document of the selection goes to the clipboard. */
class CopyAsLlmContextAction : SelectionContextAction() {
    override fun perform(project: Project, spec: ContextSpec) {
        LlmContextService.getInstance(project).copyToClipboard(spec)
    }
}

/** Save LLM Context As…: the document of the selection goes to a file the user names. */
class SaveLlmContextAsAction : SelectionContextAction() {
    override fun perform(project: Project, spec: ContextSpec) {
        val file = SaveTargetChooser.choose(project, spec.filters.format) ?: return
        LlmContextService.getInstance(project).saveToFile(spec, file)
    }
}

/**
 * An action on the files that have changed, as git tells them: not on what is selected, but on
 * the whole root the selection (or the file of the editor) belongs to, and with nothing selected
 * on the directory of the project. Whoever asks what has changed means the work at hand.
 *
 * **Only in a project that is trusted.** For such a run cfc starts git, and git runs the filters
 * the repository configures (as every `git status` there does): programs the repository names.
 * In a project the user has not said to trust the action is disabled and says why, and nothing of
 * the repository is read.
 *
 * It needs a cfc that can tell the changes (`changed`, from cfc 0.8.0). With one that cannot (one
 * of the user's own) the action stays where it is and says so when it is called, with the way to
 * the settings: an entry that is greyed out explains nothing.
 */
abstract class ChangedFilesContextAction : DumbAwareAction() {
    final override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    final override fun update(event: AnActionEvent) {
        val project = event.project
        val trusted = project != null && ProjectTrust.allowsGit(project)
        event.presentation.isVisible = project != null && selection(event) != null
        event.presentation.isEnabled = event.presentation.isVisible && trusted
        event.presentation.description = if (trusted) templatePresentation.description else CfcBundle.message("changes.untrusted")
    }

    final override fun actionPerformed(event: AnActionEvent) {
        val project = event.project ?: return
        val files = selection(event) ?: return
        val service = LlmContextService.getInstance(project)
        // Said before anything is asked of the user or read of the repository.
        if (!service.changesAvailable()) return
        val changes = changes(project, files) ?: return
        service.copyToClipboard(ContextSpec(ContextSource.Selection(files), CfcSettings.getInstance().defaultFilters(), changes = changes))
    }

    /** Which changes; `null` if the user changed their mind. On the UI thread. */
    protected abstract fun changes(project: Project, files: List<VirtualFile>): ChangedFiles?

    /** Where the action was called: empty is nowhere in particular (the project); `null` if it is nothing cfc could read. */
    private fun selection(event: AnActionEvent): List<VirtualFile>? = selectedFiles(event).takeIf { it.all(LocalFiles::isLocal) }
}

/** Copy Changed Files as LLM Context: what differs from the last commit, and the new files. */
class CopyChangedAsLlmContextAction : ChangedFilesContextAction() {
    override fun changes(project: Project, files: List<VirtualFile>): ChangedFiles =
        ChangedFiles(diff = CfcSettings.getInstance().changesWithDiff)
}

/**
 * Copy Changes Since… as LLM Context: what the work has changed since it left a branch, a tag or a commit,
 * which a dialog asks for. It suggests the default branch of the
 * repository ([BaseBranch]).
 */
class CopyChangedSinceAsLlmContextAction : ChangedFilesContextAction() {
    override fun changes(project: Project, files: List<VirtualFile>): ChangedFiles? {
        val directory = files.firstNotNullOfOrNull(::directoryOf) ?: ProjectDirectory.of(project)
        // A few small files of the repository are read: off the UI thread, within a time limit, and as a rule too
        // quick for the progress to show.
        val suggestion = if (directory == null) {
            BaseBranch.FALLBACK
        } else {
            runWithModalProgressBlocking(project, CfcBundle.message("changes.since.title")) { BaseBranch().suggestInTime(directory) }
        }
        val revision = RevisionPrompt.ask(project, suggestion) ?: return null
        return ChangedFiles(since = revision, diff = CfcSettings.getInstance().changesWithDiff)
    }

    private fun directoryOf(file: VirtualFile): Path? = LocalFiles.pathOf(if (file.isDirectory) file else file.parent ?: file)
}
