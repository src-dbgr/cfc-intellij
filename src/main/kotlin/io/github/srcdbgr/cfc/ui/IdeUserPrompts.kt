package io.github.srcdbgr.cfc.ui

import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionPlaces
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.options.SearchableConfigurable
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.openapi.wm.WindowManager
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

    override fun canManageTrust(): Boolean = trustAction() != null

    override fun manageTrust() {
        val action = trustAction() ?: return
        // As the IDE runs an action of its own: it asks the action whether it is there for this project (one that
        // is not trusted), and the action shows the dialog of the platform, which is what trusts the project.
        ActionManager.getInstance().tryToExecute(action, null, WindowManager.getInstance().getFrame(project), ActionPlaces.NOTIFICATION, true)
    }

    /**
     * The action of the platform that asks whether the project is to be trusted, by its id: the
     * dialog behind it is no API a plugin may call. `null` in an IDE that has no such action.
     */
    private fun trustAction(): AnAction? = ActionManager.getInstance().getAction(TRUST_ACTION)

    override fun chooseSaveFile(format: CfcFormat): Path? = SaveTargetChooser.choose(project, format)

    companion object {
        /** "Trust Project…" of the platform, as its `PlatformActions.xml` registers it. */
        const val TRUST_ACTION: String = "ShowTrustProjectDialog"
    }
}
