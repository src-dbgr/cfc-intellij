package io.github.srcdbgr.cfc.ui

import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.Project
import io.github.srcdbgr.cfc.CfcBundle
import io.github.srcdbgr.cfc.client.model.CfcFormat
import io.github.srcdbgr.cfc.notification.UserPrompts
import java.nio.file.Path

/** The prompts of the notifications, with the dialogs of the IDE. */
class IdeUserPrompts(private val project: Project) : UserPrompts {
    override fun openSettings() {
        // By the name of the page, which is the same text the page is registered with.
        ShowSettingsUtil.getInstance().showSettingsDialog(project, CfcBundle.message("settings.title"))
    }

    override fun chooseSaveFile(format: CfcFormat): Path? = SaveTargetChooser.choose(project, format)
}
