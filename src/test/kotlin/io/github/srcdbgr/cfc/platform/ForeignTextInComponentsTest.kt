package io.github.srcdbgr.cfc.platform

import com.intellij.openapi.util.Disposer
import com.intellij.platform.util.progress.SequentialProgressReporter
import com.intellij.testFramework.LightVirtualFile
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBRadioButton
import com.intellij.util.ui.UIUtil
import io.github.srcdbgr.cfc.client.model.ChangedFiles
import io.github.srcdbgr.cfc.client.model.CfcWarning
import io.github.srcdbgr.cfc.client.model.FileEntry
import io.github.srcdbgr.cfc.client.model.PlanResult
import io.github.srcdbgr.cfc.client.model.ProgressEvent
import io.github.srcdbgr.cfc.client.model.SkipReason
import io.github.srcdbgr.cfc.client.model.Skipped
import io.github.srcdbgr.cfc.client.model.TokenCount
import io.github.srcdbgr.cfc.client.model.WarningKind
import io.github.srcdbgr.cfc.presentation.Presentation
import io.github.srcdbgr.cfc.services.ProgressDisplay
import io.github.srcdbgr.cfc.settings.ToolWindowFilesListener
import io.github.srcdbgr.cfc.settings.ui.CfcConfigurable
import io.github.srcdbgr.cfc.testing.IdeTestCase
import io.github.srcdbgr.cfc.toolwindow.FileTable
import io.github.srcdbgr.cfc.toolwindow.LlmContextPanel
import io.github.srcdbgr.cfc.testing.shown
import io.github.srcdbgr.cfc.ui.PlainTableCellRenderer
import io.github.srcdbgr.cfc.ui.plainLabel
import io.github.srcdbgr.cfc.ui.plainText
import java.lang.reflect.Proxy
import javax.swing.JButton
import javax.swing.JCheckBox
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JRadioButton
import javax.swing.plaf.basic.BasicHTML
import javax.swing.table.DefaultTableCellRenderer
import javax.swing.table.TableCellRenderer

/**
 * Somebody else's text (the name of a file, what cfc said, a revision that was typed) is text in
 * every component that shows it: none renders it as HTML, a tooltip shows it letter by letter,
 * and a character that turns the direction of writing is written out.
 */
class ForeignTextInComponentsTest : IdeTestCase() {
    /** What turns the direction of writing: the embeddings and overrides (U+202A to U+202E), the isolates (U+2066 to U+2069). */
    private val turns: List<String> = ((0x202A..0x202E) + (0x2066..0x2069)).map { String(Character.toChars(it)) }

    /** A name of two lines: the second would be taken for something the plugin says. */
    private val twoLines = "first line\nsecond line"

    /** A name that is HTML and longer than any place for a name. */
    private val long = "<html>" + "x".repeat(200)

    /** Texts made to be shown as something else than they are. */
    private val hostile: List<String> = listOf(
        "<html><img src=http://x>",
        "</b>",
        "<html><b>spoof</b>",
        "<HTML><img src=http://x>",
        "<html>",
        "a<br>b&amp;\"'c",
        "<html><img src=x>",
        "a</b><a href=\"#x\">.md",
        twoLines,
        long,
        "name" + turns.joinToString(""),
    ) + turns.map { "invoice${it}fdp.exe" } + turns.map { "<html>$it<b>spoof</b>" }

    /** Whether a component renders its text as HTML: Swing then keeps a view of it in this property. */
    private fun rendersHtml(component: JComponent): Boolean = component.getClientProperty(BasicHTML.propertyKey) != null

    /** Whether nothing in a text is out of sight: it is as [Presentation.visible] would write it. */
    private fun assertInView(text: String) {
        assertEquals(text, Presentation.visible(text), text)
        assertFalse(text, turns.any { it in text })
    }

    /** What a text reads as once it is rendered as HTML, as a tooltip is. */
    private fun rendered(html: String): String = BasicHTML.createHTMLView(JLabel(), html).document.let { it.getText(0, it.length).trim() }

    /** A tooltip is HTML for the IDE: it holds no markup of somebody else, and reads as the text it is of. */
    private fun assertTooltip(of: String, tooltip: String) {
        assertTrue(tooltip, tooltip.startsWith("<html>") && tooltip.endsWith("</html>"))
        val inside = tooltip.removePrefix("<html>").removeSuffix("</html>")
        assertFalse(tooltip, inside.any { it == '<' || it == '>' || it == '"' || it == '\'' })
        assertInView(inside)
        assertEquals(tooltip, Presentation.visible(of), rendered(tooltip))
    }

    fun `test a component is told that its text is text before it is given one, and would render it otherwise`() {
        val spoof = "<html><b>spoof</b>"
        val components = listOf<() -> JComponent>({ JLabel() }, { JBLabel() }, { JRadioButton() }, { JBRadioButton() }, { JButton() }, { JCheckBox() }, { DefaultTableCellRenderer() })
        fun JComponent.show(text: String) = when (this) {
            is JLabel -> this.text = text
            is javax.swing.AbstractButton -> this.text = text
            else -> error(this)
        }

        components.forEach { make ->
            // That the test would see it: left to itself, every one of them renders the text.
            assertTrue(make().javaClass.name, rendersHtml(make().apply { show(spoof) }))
            hostile.forEach { text ->
                val told = make().plainText().apply { show(text) }
                assertFalse("${told.javaClass.name}: $text", rendersHtml(told))
            }
        }
    }

    fun `test the label and the cell renderer the plugin makes show text, also the one they are made with`() {
        hostile.forEach { text ->
            assertFalse(text, rendersHtml(plainLabel(text)))
            assertEquals(text, plainLabel(text).text)
            assertFalse(text, rendersHtml(plainLabel().apply { this.text = text }))
            assertFalse(text, rendersHtml(PlainTableCellRenderer().apply { this.text = text }))
        }
        assertEquals("", plainLabel().text)
    }

    fun `test a tooltip and a text for a notification hold no markup and read as the text they are of`() {
        hostile.forEach { text ->
            assertTooltip(text, Presentation.tooltip(text))
            val escaped = Presentation.html(text)
            assertFalse(escaped, escaped.any { it == '<' || it == '>' || it == '"' || it == '\'' })
            assertInView(escaped)
            assertEquals(Presentation.visible(text), rendered("<html>$escaped</html>"))
        }
    }

    fun `test every cell of the table of files shows text, and its tooltip reads as that text`() {
        val table = FileTable()
        table.show(hostile.map { FileEntry("/p/$it", it, "p/$it", 1, inDocument = false, Skipped(SkipReason.UNREADABLE, "unreadable", message = it)) })
        val view = table.component
        fun cell(row: Int, column: Int) = view.prepareRenderer(view.getCellRenderer(row, column), row, column) as JLabel

        assertEquals(hostile.size, view.rowCount)
        val rows = (0 until view.rowCount).associateBy { cell(it, 0).text }
        // A name is shown as it is, but for what does not show in it.
        listOf("<html><img src=x>", shown("a</b><a href=\"#x\">.md"), "<html><b>spoof</b>", "invoice\\u202Efdp.exe", "first line\\nsecond line").forEach { assertTrue(it, it in rows.keys) }
        assertEquals("<html>/p/&lt;html&gt;&lt;img src=x&gt;</html>", cell(rows.getValue("<html><img src=x>"), 0).toolTipText)
        assertEquals("<html>/p/first line\\nsecond line</html>", cell(rows.getValue("first line\\nsecond line"), 0).toolTipText)
        // A cell holds a long name whole (the table cuts what it has no room for), as text.
        assertFalse(rendersHtml(cell(rows.getValue(long), 0)))
        (0 until view.rowCount).forEach { row ->
            val file = view.getRow(row)
            (0..2).forEach { column ->
                val text = cell(row, column).text
                assertFalse("row $row, column $column: $text", rendersHtml(cell(row, column)))
                assertEquals(true, cell(row, column).getClientProperty("html.disable"))
                assertInView(text)
            }
            assertTooltip(checkNotNull(file.path), cell(row, 0).toolTipText)
            // The status says in its tooltip what the system said of the file: also somebody else's text.
            assertTooltip(Presentation.status(file), cell(row, 1).toolTipText)
            assertTrue(cell(row, 1).toolTipText, Presentation.html(checkNotNull(file.skipped?.message)) in cell(row, 1).toolTipText)
            assertNull(cell(row, 2).toolTipText)
        }
    }

    fun `test a reason for a skip in words of cfc's own is text in its cell and in its tooltip`() {
        val table = FileTable()
        table.show(hostile.mapIndexed { index, reason -> FileEntry("/p/$index", "$index", "p/$index", 1, inDocument = false, Skipped(SkipReason.OTHER, reason)) })
        val view = table.component

        (0 until view.rowCount).forEach { row ->
            val status = view.prepareRenderer(view.getCellRenderer(row, 1), row, 1) as JLabel
            assertFalse(status.text, rendersHtml(status))
            assertInView(status.text)
            assertTooltip(Presentation.status(view.getRow(row)), status.toolTipText)
        }
        assertTrue((0 until view.rowCount).any { (view.prepareRenderer(view.getCellRenderer(it, 1), it, 1) as JLabel).text == "skipped: <html><img src=x>" })
    }

    fun `test the summary is text and its tooltip reads as it, whatever cfc warned of and however it names its tokens`() {
        val disposable = Disposer.newDisposable(testRootDisposable, "tool window")
        val window = LlmContextPanel(project, disposable)
        fun summary() = UIUtil.findComponentsOfType(window.component, JLabel::class.java).single { it.toolTipText != null && it !is TableCellRenderer }

        hostile.forEach { text ->
            val warnings = listOf(
                CfcWarning(WarningKind.OTHER, "something_new", message = text, path = null),
                CfcWarning(WarningKind.OUTPUT_IN_PROJECT, "output_in_project", message = "as cfc said it", path = "/p/$text"),
                CfcWarning(WarningKind.IGNORED_FROM_ABOVE, "ignored_from_above", message = text, path = null),
            )
            window.show(PlanResult("/p", "plain", estimatedBytes = 1, totalBytes = 1, selectedCount = 1, leftOutCount = 0, files = emptyList(), warnings = warnings, tokens = TokenCount(text, 1)))

            assertFalse(text, rendersHtml(summary()))
            assertEquals(true, summary().getClientProperty("html.disable"))
            assertInView(summary().text)
            assertTooltip(summary().text, summary().toolTipText)
        }
        Disposer.dispose(disposable)
    }

    fun `test the source of files that were handed over is a button whose text is text`() {
        val disposable = Disposer.newDisposable(testRootDisposable, "tool window")
        val window = LlmContextPanel(project, disposable)
        fun source() = UIUtil.findComponentsOfType(window.component, JBRadioButton::class.java).single { it.text.contains("handed over") }

        hostile.forEach { name ->
            project.messageBus.syncPublisher(ToolWindowFilesListener.TOPIC).filesGiven(listOf(LightVirtualFile(name), LightVirtualFile("other.txt")))

            assertTrue(source().text, source().text.startsWith(Presentation.brief(name, 40)))
            assertFalse(name, rendersHtml(source()))
            assertEquals(true, source().getClientProperty("html.disable"))
            assertInView(source().text)
            assertTrue("a long name is cut short", source().text.length < 100)
        }
        // A name of 206 characters is named by its beginning and its end, and one of two lines in one.
        project.messageBus.syncPublisher(ToolWindowFilesListener.TOPIC).filesGiven(listOf(LightVirtualFile(long)))
        assertEquals(Presentation.brief(long, 40) + " (handed over to narrow down)", source().text)
        assertTrue(source().text, source().text.startsWith("<html>xxx") && "…" in source().text && Presentation.brief(long, 40).length == 40)
        project.messageBus.syncPublisher(ToolWindowFilesListener.TOPIC).filesGiven(listOf(LightVirtualFile(twoLines)))
        assertEquals("first line\\nsecond line (handed over to narrow down)", source().text)
        assertFalse(rendersHtml(source()))
        Disposer.dispose(disposable)
    }

    fun `test what a cfc says its version is, is text in the result of Test on the settings page`() {
        hostile.forEach { version ->
            listOf(true, false).forEach { bundled -> assertInView(Presentation.binaryWorks(bundled, version)) }
        }
        assertEquals("cfc <html>\\u202E works.", Presentation.binaryWorks(bundled = false, "<html>‮"))
        assertEquals("The bundled cfc 0.9.0 works.", Presentation.binaryWorks(bundled = true, "0.9.0"))
        // A version is a few characters: what says more of itself is cut short.
        assertTrue(Presentation.binaryWorks(bundled = false, "9".repeat(5000)).length < 60)

        val page = CfcConfigurable()
        try {
            // The label of the result is the one label of the page that the plugin makes itself, and it has no text yet.
            val result = UIUtil.findComponentsOfType(checkNotNull(page.createComponent()), JBLabel::class.java).single { it.getClientProperty("html.disable") == true }
            assertEquals("", result.text.orEmpty())
            hostile.forEach { text ->
                result.text = text
                assertFalse(text, rendersHtml(result))
            }
        } finally {
            page.disposeUIResources()
        }
    }

    fun `test the progress names a file with every character in view, after words of the plugin`() {
        val texts = mutableListOf<String>()
        val reporter = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SequentialProgressReporter::class.java)) { _, _, arguments ->
            arguments?.filterIsInstance<String>()?.let(texts::addAll)
            null
        } as SequentialProgressReporter

        hostile.forEach { path ->
            ProgressDisplay(reporter).show(ProgressEvent.File(index = 1, total = 1, displayPath = path, bytes = 1, skippedReason = null))
        }

        assertEquals(hostile.size, texts.size)
        texts.forEach { text ->
            assertTrue(text, text.startsWith("File 1 of 1: "))
            assertInView(text)
        }
    }

    fun `test a revision that was typed, and the name of a root, are text where a notification says what the changes are of`() {
        hostile.forEach { text ->
            val of = Presentation.changesOf("/p/$text", ChangedFiles(since = text), 40)
            assertInView(of)
            val escaped = Presentation.html(of)
            assertFalse(escaped, escaped.any { it == '<' || it == '>' })
            assertEquals(of, rendered("<html>$escaped</html>"))
        }
    }
}
