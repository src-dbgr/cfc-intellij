package io.github.srcdbgr.cfc.toolwindow

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.EDT
import com.intellij.openapi.project.Project
import com.intellij.ui.OnePixelSplitter
import com.intellij.ui.ScrollPaneFactory
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import io.github.srcdbgr.cfc.CfcBundle
import io.github.srcdbgr.cfc.client.model.ConcatResult
import io.github.srcdbgr.cfc.client.model.PlanResult
import io.github.srcdbgr.cfc.notification.Presentation
import io.github.srcdbgr.cfc.services.ContextSource
import io.github.srcdbgr.cfc.services.ContextSpec
import io.github.srcdbgr.cfc.services.LlmContextService
import io.github.srcdbgr.cfc.settings.CfcProjectSettings
import io.github.srcdbgr.cfc.settings.ScopeMode
import io.github.srcdbgr.cfc.settings.ToolWindowSettings
import io.github.srcdbgr.cfc.ui.ProjectViewSelection
import io.github.srcdbgr.cfc.ui.SaveTargetChooser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.awt.BorderLayout
import java.nio.file.InvalidPathException
import java.nio.file.Path
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JPanel

/**
 * The content of the tool window: the form above, the result of the last preview or token count
 * below. It holds no logic of its own: a button reads the form, remembers it for the project and
 * asks the [LlmContextService].
 */
class LlmContextPanel(private val project: Project, parentDisposable: Disposable) {
    private val service = LlmContextService.getInstance(project)
    private val coroutineScope = service.childScope(parentDisposable)
    private val buttons = mutableListOf<JButton>()
    private val summary = JBLabel(CfcBundle.message("toolwindow.summary.none")).apply { border = JBUI.Borders.empty(6, 8) }
    private val table = FileTable()

    private val form = ContextForm(project, parentDisposable, CfcProjectSettings.getInstance(project).toolWindow) {
        buttons += button(CfcBundle.message("toolwindow.button.preview")) { preview() }.component
        buttons += button(CfcBundle.message("toolwindow.button.tokens")) { countTokens() }.component
        buttons += button(CfcBundle.message("toolwindow.button.copy")) { copy() }.component
        buttons += button(CfcBundle.message("toolwindow.button.save")) { save() }.component
    }

    val component: JComponent = OnePixelSplitter(true, 0.6f).apply {
        firstComponent = ScrollPaneFactory.createScrollPane(form.component.apply { border = JBUI.Borders.empty(4, 10) }, true)
        secondComponent = JPanel(BorderLayout()).apply {
            add(summary, BorderLayout.NORTH)
            add(ScrollPaneFactory.createScrollPane(table.component, true), BorderLayout.CENTER)
        }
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

    /** Reads the form, remembers it, and says what to run; `null` if a field is invalid. */
    private fun spec(): ContextSpec? {
        val settings = form.read() ?: return null
        CfcProjectSettings.getInstance(project).toolWindow = settings
        return ContextSpec(source(settings), settings.filters)
    }

    private fun source(settings: ToolWindowSettings): ContextSource = when (settings.scopeMode) {
        ScopeMode.PROJECT_VIEW_SELECTION -> ContextSource.Selection(ProjectViewSelection.current(project))
        ScopeMode.DIRECTORY -> directory(settings.directory.ifEmpty { project.basePath.orEmpty() })
            ?.let(ContextSource::Directory)
            ?: ContextSource.Selection(emptyList()) // no directory to name: reported as "nothing selected"
    }

    private fun directory(text: String): Path? = try {
        text.takeIf { it.isNotBlank() }?.let { Path.of(it).toAbsolutePath() }
    } catch (_: InvalidPathException) {
        null
    }

    /** Runs one operation at a time: the buttons are disabled until it has ended, however it ends. */
    private fun whileBusy(operation: suspend () -> Unit) {
        coroutineScope.launch(Dispatchers.EDT) {
            buttons.forEach { it.isEnabled = false }
            try {
                operation()
            } finally {
                buttons.forEach { it.isEnabled = true }
            }
        }
    }

    private fun show(plan: PlanResult) {
        summary.text = CfcBundle.message(
            "toolwindow.summary.plan",
            plan.selectedCount,
            Presentation.size(plan.totalBytes),
            plan.leftOutCount,
            Presentation.size(plan.estimatedBytes),
        )
        table.show(plan.files)
    }

    private fun show(result: ConcatResult) {
        val tokens = result.tokens
        summary.text = if (tokens != null) {
            CfcBundle.message(
                "toolwindow.summary.tokens",
                Presentation.count(tokens.count),
                tokens.encoding,
                Presentation.size(result.bytes),
                result.embeddedCount,
                result.skippedCount,
            )
        } else {
            CfcBundle.message("toolwindow.summary.measured", Presentation.size(result.bytes), result.embeddedCount, result.skippedCount)
        }
        table.show(result.files)
    }
}
