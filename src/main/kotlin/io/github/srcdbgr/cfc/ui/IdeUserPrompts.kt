package io.github.srcdbgr.cfc.ui

import com.intellij.openapi.options.SearchableConfigurable
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.wm.ToolWindowManager
import io.github.srcdbgr.cfc.CfcPlugin
import io.github.srcdbgr.cfc.client.model.CfcFormat
import io.github.srcdbgr.cfc.notification.UserPrompts
import io.github.srcdbgr.cfc.settings.ToolWindowFilesListener
import java.nio.file.Path

/** The prompts of the notifications, with the dialogs of the IDE. */
class IdeUserPrompts(private val project: Project) : UserPrompts {
    override fun openSettings() {
        // By the id the page is registered with in plugin.xml; a name may be translated, or be that of another page.
        ShowSettingsUtil.getInstance().showSettingsDialog(project, { (it as? SearchableConfigurable)?.id == CfcPlugin.SETTINGS_ID }, null)
    }

    override fun narrowInToolWindow(files: List<VirtualFile>?) {
        val toolWindow = ToolWindowManager.getInstance(project).getToolWindow(CfcPlugin.TOOL_WINDOW_ID) ?: return
        // Told when the tool window is there: its content is made when it is first shown.
        toolWindow.activate {
            if (files != null) project.messageBus.syncPublisher(ToolWindowFilesListener.TOPIC).filesGiven(files)
        }
    }

    override fun chooseSaveFile(format: CfcFormat): Path? = SaveTargetChooser.choose(project, format)
}
