package io.github.srcdbgr.cfc.toolwindow

import com.intellij.openapi.Disposable
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.observable.properties.AtomicBooleanProperty
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogPanel
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.ui.components.JBRadioButton
import com.intellij.ui.components.JBTextField
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.Cell
import com.intellij.ui.dsl.builder.CollapsibleRow
import com.intellij.ui.dsl.builder.bind
import com.intellij.ui.dsl.builder.bindSelected
import com.intellij.ui.dsl.builder.bindText
import com.intellij.ui.dsl.builder.panel
import com.intellij.ui.dsl.builder.selected
import io.github.srcdbgr.cfc.CfcBundle
import io.github.srcdbgr.cfc.client.model.CfcFilters
import io.github.srcdbgr.cfc.client.model.CfcFormat
import io.github.srcdbgr.cfc.services.ProjectDirectory
import io.github.srcdbgr.cfc.settings.ScopeMode
import io.github.srcdbgr.cfc.settings.ToolWindowSettings
import io.github.srcdbgr.cfc.ui.formatComboBox
import io.github.srcdbgr.cfc.ui.listField
import io.github.srcdbgr.cfc.ui.plainText
import io.github.srcdbgr.cfc.ui.sizeField

/** Which of the sections of the form that are folded by default are open. */
data class FormSections(val moreFilters: Boolean = false, val document: Boolean = false)

/**
 * The form of the tool window: where the document is taken from, the filters and the layout.
 * Every field shows and changes one property of the [ToolWindowSettings] it holds, and it is the
 * one place that validates what is typed. (Whether the directory exists is not validated here:
 * that would read the disk on the UI thread, and cfc says so itself when it is run.)
 *
 * What is used every time is in view: the source, the extensions, the ignore files. The other
 * filters and the layout of the document are in two sections that are folded until they are
 * opened; which of them are open is told to [onSectionsChanged], for remembering.
 *
 * A folded section must not hide that it is at work: its title counts what in it is set to
 * something else than [defaults] ("More filters (2)"). The count is of what was applied, so it
 * says what the last run was made with. (The sections do not open themselves instead: a form that
 * rearranges itself between two looks is harder to use than one that says what it holds.)
 *
 * @param defaults the filters of a form nobody has touched: what a count of a title is counted against
 */
class ContextForm(
    private val project: Project,
    parentDisposable: Disposable,
    initial: ToolWindowSettings,
    sections: FormSections = FormSections(),
    private val defaults: CfcFilters = CfcFilters(),
    private val onSectionsChanged: (FormSections) -> Unit = {},
) {
    /** What the fields were last applied to. */
    private var settings = initial
    private var sections = sections

    // The properties the fields are bound to: each reads one property of the settings and replaces it.
    private var scopeMode: ScopeMode
        get() = settings.scopeMode
        set(value) = update { copy(scopeMode = value) }
    private var directory: String
        get() = settings.directory
        set(value) = update { copy(directory = value.trim()) }
    private var format: CfcFormat
        get() = settings.filters.format
        set(value) = filter { copy(format = value) }
    private var nameContains: String
        get() = settings.filters.nameContains
        set(value) = filter { copy(nameContains = value) }
    private var contentContains: String
        get() = settings.filters.contentContains
        set(value) = filter { copy(contentContains = value) }
    private var caseSensitive: Boolean
        get() = settings.filters.caseSensitive
        set(value) = filter { copy(caseSensitive = value) }
    private var respectIgnoreFiles: Boolean
        get() = settings.filters.respectIgnoreFiles
        set(value) = filter { copy(respectIgnoreFiles = value) }
    private var includeTree: Boolean
        get() = settings.filters.includeTree
        set(value) = filter { copy(includeTree = value) }
    private var includeHeader: Boolean
        get() = settings.filters.includeHeader
        set(value) = filter { copy(includeHeader = value) }

    private fun update(change: ToolWindowSettings.() -> ToolWindowSettings) {
        settings = settings.change()
    }

    private fun filter(change: CfcFilters.() -> CfcFilters) = update { copy(filters = filters.change()) }

    private fun sections(change: FormSections.() -> FormSections) {
        sections = sections.change()
        onSectionsChanged(sections)
    }

    private lateinit var moreFilters: CollapsibleRow
    private lateinit var document: CollapsibleRow

    /** The source "the files that were handed over", which is there only once files were. */
    private lateinit var givenFiles: JBRadioButton
    private val hasGivenFiles = AtomicBooleanProperty(false)

    val component: DialogPanel = panel {
        lateinit var directoryMode: Cell<JBRadioButton>
        buttonsGroup(CfcBundle.message("toolwindow.source")) {
            row {
                directoryMode = radioButton(CfcBundle.message("toolwindow.source.directory"), ScopeMode.DIRECTORY)
                textFieldWithBrowseButton(
                    FileChooserDescriptorFactory.createSingleFolderDescriptor().withTitle(CfcBundle.message("toolwindow.source.directory.browse")),
                    project,
                )
                    .bindText(::directory)
                    .align(AlignX.FILL)
                    .validationOnApply { directoryError(it.text) }
                    .enabledIf(directoryMode.selected)
                    .applyToComponent {
                        (textField as? JBTextField)?.emptyText?.text = CfcBundle.message("toolwindow.source.directory.comment")
                    }
            }
            row {
                radioButton(CfcBundle.message("toolwindow.source.selection"), ScopeMode.PROJECT_VIEW_SELECTION)
            }
            row {
                // Its text begins with the name of a file: text, whatever that name begins with.
                givenFiles = radioButton("", ScopeMode.GIVEN_FILES).component.plainText()
            }.visibleIf(hasGivenFiles)
        }.bind(::scopeMode)

        row(CfcBundle.message("toolwindow.extensions")) {
            listField({ settings.filters.extensions }, { filter { copy(extensions = it) } }).align(AlignX.FILL)
                .applyToComponent { emptyText.text = CfcBundle.message("toolwindow.extensions.comment") }
        }
        row {
            checkBox(CfcBundle.message("settings.respect.gitignore")).bindSelected(::respectIgnoreFiles)
        }

        collapsibleGroup(CfcBundle.message("toolwindow.more.filters")) {
            row(CfcBundle.message("toolwindow.include")) {
                listField({ settings.filters.includePatterns }, { filter { copy(includePatterns = it) } }).align(AlignX.FILL)
                    .applyToComponent { emptyText.text = CfcBundle.message("toolwindow.patterns.comment") }
            }
            row(CfcBundle.message("toolwindow.ignore")) {
                listField({ settings.filters.ignorePatterns }, { filter { copy(ignorePatterns = it) } }).align(AlignX.FILL)
                    .applyToComponent { emptyText.text = CfcBundle.message("toolwindow.patterns.comment") }
            }
            row(CfcBundle.message("toolwindow.name")) {
                textField().bindText(::nameContains).align(AlignX.FILL)
            }
            row(CfcBundle.message("toolwindow.content")) {
                textField().bindText(::contentContains).align(AlignX.FILL)
            }
            row {
                checkBox(CfcBundle.message("toolwindow.case.sensitive")).bindSelected(::caseSensitive)
            }
            row(CfcBundle.message("toolwindow.max.file.size")) {
                sizeField({ settings.filters.maxFileSizeBytes }, { filter { copy(maxFileSizeBytes = it) } })
                    .applyToComponent { emptyText.text = CfcBundle.message("toolwindow.max.file.size.comment") }
            }
        }.apply {
            expanded = sections.moreFilters
            addExpandedListener { open -> sections { copy(moreFilters = open) } }
            moreFilters = this
        }

        collapsibleGroup(CfcBundle.message("toolwindow.document")) {
            row(CfcBundle.message("settings.format")) {
                formatComboBox(::format)
            }
            row {
                checkBox(CfcBundle.message("toolwindow.tree")).bindSelected(::includeTree)
                    .applyToComponent { toolTipText = CfcBundle.message("settings.include.tree.comment") }
                checkBox(CfcBundle.message("toolwindow.header")).bindSelected(::includeHeader)
            }
        }.apply {
            expanded = sections.document
            addExpandedListener { open -> sections { copy(document = open) } }
            document = this
        }
    }.also {
        it.registerValidators(parentDisposable)
        retitleSections()
    }

    /** How many of the filters of the section "More filters" are set to something else than the default. */
    private fun activeFilters(): Int = with(settings.filters) {
        listOf(
            includePatterns != defaults.includePatterns,
            ignorePatterns != defaults.ignorePatterns,
            nameContains != defaults.nameContains,
            contentContains != defaults.contentContains,
            caseSensitive != defaults.caseSensitive,
            maxFileSizeBytes != defaults.maxFileSizeBytes,
        ).count { it }
    }

    /** The same for the section "Document". */
    private fun changedLayout(): Int = with(settings.filters) {
        listOf(format != defaults.format, includeTree != defaults.includeTree, includeHeader != defaults.includeHeader).count { it }
    }

    private fun retitleSections() {
        fun title(name: String, count: Int) = if (count > 0) CfcBundle.message("toolwindow.section.count", name, count) else name
        moreFilters.setTitle(title(CfcBundle.message("toolwindow.more.filters"), activeFilters()))
        document.setTitle(title(CfcBundle.message("toolwindow.document"), changedLayout()))
    }

    /**
     * Makes files that were handed over the source, under the name [description]. Nothing else
     * changes: the filters, and whatever was typed and not yet applied, stay as they are.
     */
    fun useGivenFiles(description: String) {
        givenFiles.text = description
        hasGivenFiles.set(true)
        givenFiles.isSelected = true
    }

    /**
     * What the fields say now. `null` if a field is invalid: its error is shown at the field, and
     * the first such field gets the focus. (A field in a folded section is still a field.)
     */
    fun read(): ToolWindowSettings? {
        val errors = component.validateAll()
        if (errors.isNotEmpty()) {
            val invalid = errors.first().component
            // An error at a field nobody sees helps nobody: the folded sections are opened to show it.
            if (invalid != null && !invalid.isShowing) {
                moreFilters.expanded = true
                document.expanded = true
            }
            invalid?.requestFocusInWindow()
            return null
        }
        component.apply()
        retitleSections()
        return settings
    }

    /** A directory has to be a path, and a relative one (or none) needs a project directory to start from. */
    private fun directoryError(text: String): ValidationInfo? =
        if (ProjectDirectory.resolve(project, text) != null) null else ValidationInfo(CfcBundle.message("validation.directory"))
}
