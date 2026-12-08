package io.github.srcdbgr.cfc.ui

import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionPlaces
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.DataSink
import com.intellij.openapi.actionSystem.UiDataProvider
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.options.SearchableConfigurable
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.wm.ToolWindowManager
import io.github.srcdbgr.cfc.CfcPlugin
import io.github.srcdbgr.cfc.client.model.CfcFormat
import io.github.srcdbgr.cfc.notification.UserPrompts
import io.github.srcdbgr.cfc.services.ProjectTrust
import io.github.srcdbgr.cfc.settings.ToolWindowFilesListener
import java.nio.file.Path
import javax.swing.JPanel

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
        // The action is told the project by a component that names it and nothing else: whichever window has the
        // focus when a notification is clicked may be that of another project, or none.
        ActionManager.getInstance().tryToExecute(action, null, ProjectContext(project), ActionPlaces.NOTIFICATION, true).doWhenRejected(
            Runnable {
                // The action was not there for the project. It is not for one that is trusted by now, which needs no
                // word; anything else is written down, as nothing was shown where a dialog was asked for.
                if (!ProjectTrust.isTrusted(project)) LOG.warn("The action $TRUST_ACTION of the IDE did not ask whether to trust the project")
            },
        )
    }

    /** A component that is in no window and tells whoever asks which project an action is run for. */
    private class ProjectContext(private val project: Project) : JPanel(), UiDataProvider {
        override fun uiDataSnapshot(sink: DataSink) {
            sink[CommonDataKeys.PROJECT] = project
        }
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

        private val LOG = logger<IdeUserPrompts>()
    }
}
