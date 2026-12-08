package io.github.srcdbgr.cfc.toolwindow

import com.intellij.icons.AllIcons
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionToolbar
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.ex.ActionUtil
import com.intellij.openapi.application.EDT
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.SimpleToolWindowPanel
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.ScrollPaneFactory
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBUI
import io.github.srcdbgr.cfc.CfcBundle
import io.github.srcdbgr.cfc.client.model.CfcWarning
import io.github.srcdbgr.cfc.client.model.ConcatResult
import io.github.srcdbgr.cfc.client.model.PlanResult
import io.github.srcdbgr.cfc.presentation.Presentation
import io.github.srcdbgr.cfc.services.ContextSource
import io.github.srcdbgr.cfc.services.ContextSpec
import io.github.srcdbgr.cfc.services.LlmContextService
import io.github.srcdbgr.cfc.services.ProjectDirectory
import io.github.srcdbgr.cfc.settings.CfcProjectSettings
import io.github.srcdbgr.cfc.settings.CfcSettings
import io.github.srcdbgr.cfc.settings.ScopeMode
import io.github.srcdbgr.cfc.settings.ToolWindowFilesListener
import io.github.srcdbgr.cfc.ui.ProjectViewSelection
import io.github.srcdbgr.cfc.ui.SaveTargetChooser
import io.github.srcdbgr.cfc.ui.plainText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.jetbrains.annotations.Nls
import java.awt.BorderLayout
import java.awt.Dimension
import javax.swing.Icon
import javax.swing.JComponent
import javax.swing.JPanel

/**
 * The content of the tool window. From top to bottom:
 *
 * - a **toolbar** with what can be done (Preview, Count Tokens, Copy, Save…), which is always in
 *   view, however the rest is scrolled;
 * - the **form** ([ContextForm]): it takes the height it needs, up to a part of the window, and
 *   scrolls beyond that;
 * - the **result** of the last preview or token count: one line of summary and the table of the
 *   files ([FileTable]), which takes all the height that is left.
 *
 * It holds no logic of its own: an action reads the form, remembers it for the project and asks
 * the [LlmContextService].
 */
class LlmContextPanel(private val project: Project, parentDisposable: Disposable) {
    private val service = LlmContextService.getInstance(project)
    private val coroutineScope = ToolWindowScope.getInstance(project).forPanel(parentDisposable)
    private val summary = JBLabel(CfcBundle.message("toolwindow.summary.none")).apply {
        border = JBUI.Borders.empty(6, 8)
        // It may end with what cfc warned of, in cfc's words: text, never markup.
        plainText()
    }
    private val table = FileTable()

    /** Whether an operation of this tool window is under way: its actions are disabled meanwhile. */
    private var busy = false

    private val form = CfcProjectSettings.getInstance(project).let { remembered ->
        ContextForm(
            project,
            parentDisposable,
            remembered.toolWindow,
            FormSections(moreFilters = remembered.moreFiltersExpanded, document = remembered.documentExpanded),
            defaults = CfcSettings.getInstance().defaultFilters(),
            onSectionsChanged = { sections ->
                remembered.moreFiltersExpanded = sections.moreFilters
                remembered.documentExpanded = sections.document
            },
        )
    }

    private fun setBusy(value: Boolean) {
        busy = value
        // A toolbar asks its actions when it sees fit; it is told that there is something to ask.
        actionToolbar.updateActionsAsync()
    }

    /** What the toolbar offers, in its order. */
    val actions: List<AnAction> = listOf(
        action(CfcBundle.message("toolwindow.button.preview"), CfcBundle.message("toolwindow.button.preview.description"), AllIcons.Actions.Preview) { preview() },
        action(CfcBundle.message("toolwindow.button.tokens"), CfcBundle.message("toolwindow.button.tokens.description"), AllIcons.Actions.ListFiles) { countTokens() },
        action(CfcBundle.message("toolwindow.button.copy"), CfcBundle.message("toolwindow.button.copy.description"), AllIcons.Actions.Copy) { copy() },
        action(CfcBundle.message("toolwindow.button.save"), CfcBundle.message("toolwindow.button.save.description"), AllIcons.Actions.MenuSaveall) { save() },
    )

    /** The files a notification handed over for narrowing a document down; the source "given files" of the form. */
    private var givenFiles: List<VirtualFile> = emptyList()

    init {
        project.messageBus.connect(parentDisposable).subscribe(
            ToolWindowFilesListener.TOPIC,
            ToolWindowFilesListener { files ->
                givenFiles = files
                form.useGivenFiles(CfcBundle.message("toolwindow.source.given", files.size - 1, Presentation.brief(files.firstOrNull()?.name.orEmpty(), MAX_GIVEN_NAME)))
            },
        )
    }

    private val actionToolbar: ActionToolbar = ActionManager.getInstance().createActionToolbar(TOOLBAR_PLACE, DefaultActionGroup(actions), true)

    val component: JComponent = SimpleToolWindowPanel(true, true).apply {
        actionToolbar.targetComponent = this
        toolbar = actionToolbar.component
        setContent(
            JPanel(BorderLayout()).apply {
                add(FormPane(form.component.apply { border = JBUI.Borders.empty(4, 10) }), BorderLayout.NORTH)
                add(
                    JPanel(BorderLayout()).apply {
                        add(summary, BorderLayout.NORTH)
                        add(ScrollPaneFactory.createScrollPane(table.component, true), BorderLayout.CENTER)
                    },
                    BorderLayout.CENTER,
                )
            },
        )
    }

    /**
     * The form in a scroll pane that is as high as the form, as long as that is no more than
     * [MAX_FORM_SHARE] of the window: so a form with its sections folded takes a few rows and leaves
     * the rest to the table, and one with every section open scrolls instead of pushing the table out.
     */
    private class FormPane(private val form: JComponent) : JBScrollPane(form) {
        init {
            border = JBUI.Borders.empty()
            horizontalScrollBarPolicy = HORIZONTAL_SCROLLBAR_NEVER
        }

        override fun getPreferredSize(): Dimension {
            val wanted = form.preferredSize.height
            val available = parent?.height?.takeIf { it > 0 } ?: return Dimension(super.getPreferredSize().width, wanted)
            return Dimension(super.getPreferredSize().width, minOf(wanted, (available * MAX_FORM_SHARE).toInt()))
        }
    }

    /** An action of the toolbar, with its text beside its icon: the four are few, and a word says more than an icon. */
    private fun action(@Nls text: String, @Nls description: String, icon: Icon, perform: () -> Unit): AnAction =
        object : DumbAwareAction(text, description, icon) {
            init {
                templatePresentation.putClientProperty(ActionUtil.SHOW_TEXT_IN_TOOLBAR, true)
            }

            override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.EDT

            override fun update(event: AnActionEvent) {
                event.presentation.isEnabled = !busy
            }

            override fun actionPerformed(event: AnActionEvent) = perform()
        }

    private fun preview() {
        val spec = spec() ?: return
        whileBusy {
            service.preview(spec)?.let(::show)
        }
    }

    private fun countTokens() {
        val spec = spec() ?: return
        whileBusy {
            service.measure(spec)?.let(::show)
        }
    }

    private fun copy() {
        val spec = spec() ?: return
        whileBusy { service.copyToClipboard(spec).join() }
    }

    private fun save() {
        val spec = spec() ?: return
        val file = SaveTargetChooser.choose(project, spec.filters.format) ?: return
        whileBusy { service.saveToFile(spec, file).join() }
    }

    /** Reads the form, remembers it, and says what to run; `null` if a field is invalid (the form shows which). */
    private fun spec(): ContextSpec? {
        val settings = form.read() ?: return null
        CfcProjectSettings.getInstance(project).toolWindow = settings
        val source = when (settings.scopeMode) {
            ScopeMode.PROJECT_VIEW_SELECTION -> ContextSource.Selection(ProjectViewSelection.current(project))
            ScopeMode.GIVEN_FILES -> ContextSource.Selection(givenFiles)
            // The form has validated that the text names a directory.
            ScopeMode.DIRECTORY -> ContextSource.Directory(ProjectDirectory.resolve(project, settings.directory) ?: return null)
        }
        return ContextSpec(source, settings.filters, fromToolWindow = true)
    }

    /**
     * The actions are disabled until the operation has ended, however it ends. They are disabled
     * here and now, on the UI thread that an action runs on, not when the coroutine gets its turn:
     * a second click cannot come in between. (That only one runs at a time is the service's rule.)
     */
    private fun whileBusy(operation: suspend () -> Unit) {
        setBusy(true)
        coroutineScope.launch(Dispatchers.EDT) {
            try {
                operation()
            } finally {
                setBusy(false)
            }
        }
    }

    /** Shows what a preview found. */
    internal fun show(plan: PlanResult) {
        val counts = CfcBundle.message(
            "toolwindow.summary.plan",
            plan.selectedCount,
            Presentation.size(plan.totalBytes),
            plan.leftOutCount,
            Presentation.size(plan.estimatedBytes),
        ) + plan.tokens?.let { SEPARATOR + CfcBundle.message("notification.summary.tokens", Presentation.count(it.count), Presentation.visible(it.encoding)) }.orEmpty()
        summarize(
            budget(counted = false, plan.tokenBudget, plan.overBudgetCount) + counts +
                listed(plan.files.size, plan.selectedCount + plan.leftOutCount) + said(plan.warnings),
        )
        table.show(plan.files)
    }

    /** Shows what a count of the tokens found. */
    internal fun show(result: ConcatResult) {
        val tokens = result.tokens
        val counts = if (tokens != null) {
            CfcBundle.message(
                "toolwindow.summary.tokens",
                Presentation.count(tokens.count),
                Presentation.visible(tokens.encoding),
                Presentation.size(result.bytes),
                result.embeddedCount,
                result.skippedCount,
            )
        } else {
            CfcBundle.message("toolwindow.summary.measured", Presentation.size(result.bytes), result.embeddedCount, result.skippedCount)
        }
        summarize(
            budget(counted = true, result.tokenBudget, result.overBudgetCount) + counts +
                listed(result.files.size, result.embeddedCount + result.skippedCount) + said(result.warnings),
        )
        table.show(result.files)
    }

    /**
     * Shows the summary of a result. It is one line, and a tool window is narrow: what does not
     * fit is cut off at the end of the line, so the line begins with what must not be missed (see
     * [budget]), and its tooltip says all of it.
     */
    private fun summarize(@Nls text: String) {
        summary.text = text
        summary.toolTipText = Presentation.tooltip(text)
    }

    /**
     * What became of the budget of tokens, if the run had one: that the numbers after it are
     * those of a document within the budget (what Copy would give), not of everything that is
     * selected, and how many files were left out for it. Which ones, the table says (the status of
     * each is "over budget"). It is what a summary begins with: read without it, the numbers of
     * such a run are taken for those of the selection, and the end of the line is the part that a
     * narrow tool window cuts off.
     *
     * @param counted whether the run counted the tokens of the document (Count Tokens), or planned it (Preview)
     */
    private fun budget(counted: Boolean, tokenBudget: Long?, overBudget: Int): String {
        if (tokenBudget == null) return ""
        val key = if (counted) "toolwindow.summary.budget.count" else "toolwindow.summary.budget.plan"
        return CfcBundle.message(key, Presentation.tokens(tokenBudget), overBudget) + SEPARATOR
    }

    /** What the run warns about: why there is nothing, for one. */
    private fun said(warnings: List<CfcWarning>): String = warnings.joinToString("") { " " + Presentation.warning(it) }

    /** Says so if the table holds fewer files than the run has: a result keeps a bounded number of them. */
    private fun listed(shown: Int, total: Int): String =
        if (shown < total) " " + CfcBundle.message("toolwindow.summary.listed", shown) else ""

    private companion object {
        const val TOOLBAR_PLACE = "CfcLlmContextToolbar"
        const val SEPARATOR = " · "

        /** As long as the name of a file gets in the source "handed over". */
        const val MAX_GIVEN_NAME = 40

        /** The most of the height of the window the form takes before it scrolls. */
        const val MAX_FORM_SHARE = 0.6
    }
}
