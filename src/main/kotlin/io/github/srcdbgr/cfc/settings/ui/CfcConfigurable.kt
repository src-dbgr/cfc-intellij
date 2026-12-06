package io.github.srcdbgr.cfc.settings.ui

import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.options.BoundSearchableConfigurable
import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.ui.DialogPanel
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.platform.ide.progress.ModalTaskOwner
import com.intellij.platform.ide.progress.runWithModalProgressBlocking
import com.intellij.ui.components.JBLabel
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.bindSelected
import com.intellij.ui.dsl.builder.bindText
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.ui.UIUtil
import io.github.srcdbgr.cfc.CfcBundle
import io.github.srcdbgr.cfc.CfcPlugin
import io.github.srcdbgr.cfc.client.model.CfcBinaryException
import io.github.srcdbgr.cfc.presentation.Presentation
import io.github.srcdbgr.cfc.services.CfcService
import io.github.srcdbgr.cfc.settings.CfcSettings
import io.github.srcdbgr.cfc.ui.formatComboBox
import io.github.srcdbgr.cfc.ui.listField
import io.github.srcdbgr.cfc.ui.sizeField

/** Settings | Tools | cfc: the page that edits [CfcSettings]. */
class CfcConfigurable : BoundSearchableConfigurable(CfcBundle.message("settings.title"), "cfc", CfcPlugin.SETTINGS_ID) {
    private val settings get() = CfcSettings.getInstance()
    private var page: DialogPanel? = null

    /** The settings dialog applies a page without asking its fields; an invalid field must not be applied as "empty". */
    override fun apply() {
        page?.validateAll()?.firstOrNull()?.let { throw ConfigurationException(it.message) }
        super.apply()
    }

    override fun disposeUIResources() {
        page = null
        super.disposeUIResources()
    }

    override fun createPanel(): DialogPanel {
        lateinit var binaryField: TextFieldWithBrowseButton
        val testResult = JBLabel()

        return panel {
            group(CfcBundle.message("settings.group.executable")) {
                row(CfcBundle.message("settings.binary.path")) {
                    binaryField = textFieldWithBrowseButton(
                        FileChooserDescriptorFactory.createSingleFileOrExecutableAppDescriptor()
                            .withTitle(CfcBundle.message("settings.binary.browse.title")),
                    )
                        .bindText(settings::customBinaryPath)
                        .align(AlignX.FILL)
                        .comment(CfcBundle.message("settings.binary.comment", CfcService.getInstance().bundle.cfcVersion))
                        .component
                }
                row {
                    button(CfcBundle.message("settings.binary.test")) { test(binaryField.text, testResult) }
                    cell(testResult)
                }
            }
            group(CfcBundle.message("settings.group.defaults")) {
                row(CfcBundle.message("settings.format")) {
                    formatComboBox(settings::defaultFormat)
                }
                row(CfcBundle.message("settings.max.clipboard")) {
                    sizeField({ settings.maxClipboardBytes ?: 0 }, { settings.maxClipboardBytes = it.takeIf { size -> size > 0 } })
                        .comment(CfcBundle.message("settings.max.clipboard.comment", Presentation.size(CfcService.MAX_DOCUMENT_BYTES)))
                }
                row {
                    checkBox(CfcBundle.message("settings.respect.gitignore")).bindSelected(settings::respectGitignore)
                }
                row {
                    checkBox(CfcBundle.message("settings.include.tree")).bindSelected(settings::includeTree)
                        .comment(CfcBundle.message("settings.include.tree.comment"))
                }
                row(CfcBundle.message("settings.always.ignore")) {
                    listField({ settings.alwaysIgnore }, { settings.alwaysIgnore = it })
                        .align(AlignX.FILL)
                        .comment(CfcBundle.message("settings.always.ignore.comment"))
                }
            }
        }.also { page = it }
    }

    /** Asks the executable of the field what it is; modal, as the page cannot be worked with meanwhile. */
    private fun test(customPath: String, result: JBLabel) {
        val (text, ok) = try {
            val binary = runWithModalProgressBlocking(ModalTaskOwner.component(result), CfcBundle.message("settings.binary.testing")) {
                CfcService.getInstance().probe(customPath)
            }
            val key = if (binary.bundled) "settings.binary.test.ok.bundled" else "settings.binary.test.ok.custom"
            CfcBundle.message(key, binary.version.version) to true
        } catch (e: CfcBinaryException) {
            Presentation.binaryProblem(e.problem) to false
        }
        result.text = text
        result.foreground = if (ok) UIUtil.getLabelSuccessForeground() else UIUtil.getErrorForeground()
    }
}
