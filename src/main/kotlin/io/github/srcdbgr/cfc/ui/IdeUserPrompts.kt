package io.github.srcdbgr.cfc.ui

import com.intellij.openapi.options.SearchableConfigurable
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.Project
import io.github.srcdbgr.cfc.CfcPlugin
import io.github.srcdbgr.cfc.client.model.CfcFormat
import io.github.srcdbgr.cfc.notification.UserPrompts
import java.nio.file.Path

/** The prompts of the notifications, with the dialogs of the IDE. */
class IdeUserPrompts(private val project: Project) : UserPrompts {
    override fun openSettings() {
        // By the id the page is registered with in plugin.xml; a name may be translated, or be that of another page.
        ShowSettingsUtil.getInstance().showSettingsDialog(project, { (it as? SearchableConfigurable)?.id == CfcPlugin.SETTINGS_ID }, null)
    }

    override fun chooseSaveFile(format: CfcFormat): Path? = SaveTargetChooser.choose(project, format)
}
