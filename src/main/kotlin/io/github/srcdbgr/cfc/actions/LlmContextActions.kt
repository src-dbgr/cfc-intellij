package io.github.srcdbgr.cfc.actions

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import io.github.srcdbgr.cfc.services.ContextSource
import io.github.srcdbgr.cfc.services.ContextSpec
import io.github.srcdbgr.cfc.services.LlmContextService
import io.github.srcdbgr.cfc.services.LocalFiles
import io.github.srcdbgr.cfc.settings.CfcSettings
import io.github.srcdbgr.cfc.ui.SaveTargetChooser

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

    protected abstract fun perform(project: Project, spec: ContextSpec)

    /**
     * What the action acts on: the files that are selected where the focus is (the Project view,
     * a list of changes, …), and in an editor the file of that editor. So the keyboard shortcut
     * takes the selection of the Project view while that has the focus, and the current file while
     * an editor has it, as every action on files does.
     */
    private fun selection(event: AnActionEvent): List<VirtualFile>? {
        val files = event.getData(CommonDataKeys.VIRTUAL_FILE_ARRAY)?.toList()?.takeIf { it.isNotEmpty() }
            ?: listOfNotNull(event.getData(CommonDataKeys.VIRTUAL_FILE))
        return files.takeIf { it.isNotEmpty() && it.all(LocalFiles::isLocal) }
    }
}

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
