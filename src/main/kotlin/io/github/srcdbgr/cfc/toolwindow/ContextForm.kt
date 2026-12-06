package io.github.srcdbgr.cfc.toolwindow

import com.intellij.openapi.Disposable
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogPanel
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.ui.components.JBRadioButton
import com.intellij.ui.components.JBTextField
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.COLUMNS_SHORT
import com.intellij.ui.dsl.builder.Cell
import com.intellij.ui.dsl.builder.Row
import com.intellij.ui.dsl.builder.bind
import com.intellij.ui.dsl.builder.bindItem
import com.intellij.ui.dsl.builder.bindSelected
import com.intellij.ui.dsl.builder.bindText
import com.intellij.ui.dsl.builder.columns
import com.intellij.ui.dsl.builder.panel
import com.intellij.ui.dsl.builder.selected
import com.intellij.ui.dsl.builder.toNullableProperty
import io.github.srcdbgr.cfc.CfcBundle
import io.github.srcdbgr.cfc.client.model.CfcFormat
import io.github.srcdbgr.cfc.context.ContextFilters
import io.github.srcdbgr.cfc.context.ListText
import io.github.srcdbgr.cfc.context.SizeText
import io.github.srcdbgr.cfc.settings.ScopeMode
import io.github.srcdbgr.cfc.settings.ToolWindowSettings
import io.github.srcdbgr.cfc.ui.FormatNames

/**
 * The form of the tool window: where the document is taken from, the filters and the layout.
 * It converts between [ToolWindowSettings] and what is typed into its fields, and it is the one
 * place that validates them. (Whether the directory exists is not validated here: that would read
 * the disk on the UI thread, and cfc says so itself when it is run.)
 *
 * @param actions adds the buttons below the fields
 */
class ContextForm(
    private val project: Project,
    parentDisposable: Disposable,
    initial: ToolWindowSettings,
    actions: Row.() -> Unit,
) {
    /** The fields as they are typed: texts where the settings hold lists and sizes. */
    private class Fields(settings: ToolWindowSettings) {
        var scopeMode: ScopeMode = settings.scopeMode
        var directory: String = settings.directory
        var format: CfcFormat = settings.filters.format
        var extensions: String = ListText.format(settings.filters.extensions)
        var includePatterns: String = ListText.format(settings.filters.includePatterns)
        var ignorePatterns: String = ListText.format(settings.filters.ignorePatterns)
        var nameContains: String = settings.filters.nameContains
        var contentContains: String = settings.filters.contentContains
        var caseSensitive: Boolean = settings.filters.caseSensitive
        var respectGitignore: Boolean = settings.filters.respectGitignore
        var maxFileSize: String = settings.filters.maxFileSizeBytes?.let(SizeText::format).orEmpty()
        var includeTree: Boolean = settings.filters.includeTree
        var includeHeader: Boolean = settings.filters.includeHeader

        fun toSettings(): ToolWindowSettings = ToolWindowSettings(
            scopeMode = scopeMode,
            directory = directory.trim(),
            filters = ContextFilters(
                format = format,
                extensions = ListText.parse(extensions),
                includePatterns = ListText.parse(includePatterns),
                ignorePatterns = ListText.parse(ignorePatterns),
                nameContains = nameContains,
                contentContains = contentContains,
                caseSensitive = caseSensitive,
                respectGitignore = respectGitignore,
                maxFileSizeBytes = SizeText.parse(maxFileSize)?.takeIf { it > 0 },
                includeTree = includeTree,
                includeHeader = includeHeader,
            ),
        )
    }

    private val fields = Fields(initial)

    val component: DialogPanel = panel {
        lateinit var directoryMode: Cell<JBRadioButton>
        buttonsGroup(CfcBundle.message("toolwindow.source")) {
            row {
                directoryMode = radioButton(CfcBundle.message("toolwindow.source.directory"), ScopeMode.DIRECTORY)
                    .comment(CfcBundle.message("toolwindow.source.directory.comment"))
            }
            indent {
                row {
                    textFieldWithBrowseButton(
                        FileChooserDescriptorFactory.createSingleFolderDescriptor().withTitle(CfcBundle.message("toolwindow.source.directory.browse")),
                        project,
                    )
                        .bindText(fields::directory)
                        .align(AlignX.FILL)
                        .enabledIf(directoryMode.selected)
                        .applyToComponent { (textField as? JBTextField)?.emptyText?.text = project.basePath.orEmpty() }
                }
            }
            row {
                radioButton(CfcBundle.message("toolwindow.source.selection"), ScopeMode.PROJECT_VIEW_SELECTION)
            }
        }.bind(fields::scopeMode)

        group(CfcBundle.message("toolwindow.filters")) {
            row(CfcBundle.message("toolwindow.extensions")) {
                textField().bindText(fields::extensions).align(AlignX.FILL)
                    .comment(CfcBundle.message("toolwindow.extensions.comment"))
            }
            row(CfcBundle.message("toolwindow.include")) {
                expandableTextField({ ListText.parse(it).toMutableList() }, ListText::format)
                    .bindText(fields::includePatterns).align(AlignX.FILL)
                    .comment(CfcBundle.message("toolwindow.patterns.comment"))
            }
            row(CfcBundle.message("toolwindow.ignore")) {
                expandableTextField({ ListText.parse(it).toMutableList() }, ListText::format)
                    .bindText(fields::ignorePatterns).align(AlignX.FILL)
            }
            row(CfcBundle.message("toolwindow.name")) {
                textField().bindText(fields::nameContains).align(AlignX.FILL)
            }
            row(CfcBundle.message("toolwindow.content")) {
                textField().bindText(fields::contentContains).align(AlignX.FILL)
            }
            row {
                checkBox(CfcBundle.message("toolwindow.case.sensitive")).bindSelected(fields::caseSensitive)
                    .comment(CfcBundle.message("toolwindow.case.sensitive.comment"))
            }
            row {
                checkBox(CfcBundle.message("settings.respect.gitignore")).bindSelected(fields::respectGitignore)
            }
            row(CfcBundle.message("toolwindow.max.file.size")) {
                textField().bindText(fields::maxFileSize).columns(COLUMNS_SHORT)
                    .validationOnInput { sizeError(it.text) }
                    .validationOnApply { sizeError(it.text) }
                    .comment(CfcBundle.message("toolwindow.max.file.size.comment"))
            }
        }

        group(CfcBundle.message("toolwindow.document")) {
            row(CfcBundle.message("settings.format")) {
                comboBox(CfcFormat.entries, FormatNames.renderer())
                    .bindItem(fields::format.toNullableProperty())
            }
            row {
                checkBox(CfcBundle.message("toolwindow.tree")).bindSelected(fields::includeTree)
                checkBox(CfcBundle.message("toolwindow.header")).bindSelected(fields::includeHeader)
            }
        }

        row { actions() }
    }.also { it.registerValidators(parentDisposable) }

    /**
     * What the fields say now. `null` if a field is invalid: its error is shown at the field, and
     * the first such field gets the focus.
     */
    fun read(): ToolWindowSettings? {
        val errors = component.validateAll()
        if (errors.isNotEmpty()) {
            errors.first().component?.requestFocusInWindow()
            return null
        }
        component.apply()
        return fields.toSettings()
    }

    private fun sizeError(text: String): ValidationInfo? =
        if (text.isBlank() || SizeText.parse(text) != null) null else ValidationInfo(CfcBundle.message("validation.size"))
}
