package io.github.srcdbgr.cfc.platform

import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.ui.SimpleToolWindowPanel
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.ui.components.JBRadioButton
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.UIUtil
import io.github.srcdbgr.cfc.client.model.CfcFormat
import io.github.srcdbgr.cfc.client.model.FileEntry
import io.github.srcdbgr.cfc.client.model.TokenCount
import io.github.srcdbgr.cfc.client.model.PlanResult
import io.github.srcdbgr.cfc.client.model.ConcatResult
import io.github.srcdbgr.cfc.client.model.SkipReason
import io.github.srcdbgr.cfc.client.model.Skipped
import io.github.srcdbgr.cfc.presentation.Presentation
import io.github.srcdbgr.cfc.services.ProjectDirectory
import io.github.srcdbgr.cfc.client.model.CfcFilters
import io.github.srcdbgr.cfc.settings.CfcProjectSettings
import io.github.srcdbgr.cfc.settings.CfcSettings
import io.github.srcdbgr.cfc.settings.ScopeMode
import io.github.srcdbgr.cfc.settings.ToolWindowSettings
import io.github.srcdbgr.cfc.settings.ui.CfcConfigurable
import io.github.srcdbgr.cfc.testing.shown
import io.github.srcdbgr.cfc.toolwindow.ContextForm
import io.github.srcdbgr.cfc.toolwindow.FileTable
import io.github.srcdbgr.cfc.toolwindow.FormSections
import io.github.srcdbgr.cfc.toolwindow.LlmContextPanel
import io.github.srcdbgr.cfc.ui.RevisionValidator
import java.nio.file.Path
import javax.swing.JButton
import javax.swing.JCheckBox
import javax.swing.JLabel
import javax.swing.JTable

/** The form of the tool window and the settings page are built, and what they show is what they hold. */
class UserInterfaceTest : BasePlatformTestCase() {
    /** The project of the test has no directory on disk, so a directory has to be named, and absolutely. */
    private val somewhere = Path.of("work").toAbsolutePath().toString()

    private val everythingSet = ToolWindowSettings(
        scopeMode = ScopeMode.PROJECT_VIEW_SELECTION,
        directory = somewhere,
        filters = CfcFilters(
            format = CfcFormat.MARKDOWN,
            extensions = listOf("kt", "md"),
            includePatterns = listOf("src/", "docs/**/*.md"),
            ignorePatterns = listOf("build/"),
            nameContains = "Test",
            contentContains = "TODO: fix",
            caseSensitive = true,
            respectIgnoreFiles = false,
            maxFileSizeBytes = 512 * 1024,
            includeTree = false,
            includeHeader = false,
        ),
    )

    override fun tearDown() {
        try {
            CfcSettings.getInstance().loadState(CfcSettings.State())
            CfcProjectSettings.getInstance(project).loadState(CfcProjectSettings.State())
        } finally {
            super.tearDown()
        }
    }

    private fun form(initial: ToolWindowSettings) = ContextForm(project, testRootDisposable, initial)

    fun `test the form reads back what it was given, field by field`() {
        assertEquals(everythingSet, form(everythingSet).read())
        assertEquals(ToolWindowSettings(directory = somewhere), form(ToolWindowSettings(directory = somewhere)).read())
    }

    fun `test the form reads what is typed into it`() {
        val form = form(ToolWindowSettings(directory = somewhere, filters = CfcFilters(extensions = listOf("kt"))))
        val extensions = UIUtil.findComponentsOfType(form.component, JBTextField::class.java).single { it.text == "kt" }

        extensions.text = " rs, toml "

        assertEquals(listOf("rs", "toml"), form.read()?.filters?.extensions)
    }

    fun `test the form does not hand out settings while a field is invalid`() {
        val form = form(everythingSet)
        val maxFileSize = UIUtil.findComponentsOfType(form.component, JBTextField::class.java).single { it.text == "512K" }

        maxFileSize.text = "half a megabyte"
        assertNull(form.read())

        maxFileSize.text = "2M"
        assertEquals(2L * 1024 * 1024, form.read()?.filters?.maxFileSizeBytes)
    }

    fun `test a directory has to be a path, and one that does not need a project directory where there is none`() {
        val form = form(ToolWindowSettings(directory = somewhere))
        val directory = UIUtil.findComponentsOfType(form.component, JBTextField::class.java).single { it.text == somewhere }

        directory.text = "  $somewhere  "
        assertEquals(somewhere, form.read()?.directory)

        listOf("bad\u0000path", "relative/to/nothing", "").forEach { text ->
            directory.text = text
            assertNull(text, form.read())
        }
    }

    fun `test a relative directory starts at the directory of the project, and no directory is that directory`() {
        val project = Path.of("work", "project").toAbsolutePath()

        assertEquals(project, ProjectDirectory.resolve(project, ""))
        assertEquals(project, ProjectDirectory.resolve(project, "  "))
        assertEquals(project.resolve("docs/guides"), ProjectDirectory.resolve(project, " docs/guides "))
        assertEquals(project.resolveSibling("other"), ProjectDirectory.resolve(project, "../other"))
        assertEquals(Path.of(somewhere), ProjectDirectory.resolve(project, somewhere))
        assertNull(ProjectDirectory.resolve(null as Path?, "docs"))
        assertNull(ProjectDirectory.resolve(project, "bad\u0000path"))
    }

    fun `test the tool window has its four actions in a toolbar, the form the project remembers, and its table`() {
        CfcProjectSettings.getInstance(project).toolWindow = everythingSet
        val disposable = Disposer.newDisposable(testRootDisposable, "tool window")

        val window = LlmContextPanel(project, disposable)
        val panel = window.component

        assertEquals(listOf("Preview", "Count Tokens", "Copy", "Save…"), window.actions.map { it.templateText })
        assertTrue("the actions are a toolbar above the form, not buttons in it", (panel as SimpleToolWindowPanel).toolbar != null)
        assertEquals(emptyList<String>(), UIUtil.findComponentsOfType(panel.content, JButton::class.java).map { it.text }.filter { it == "Preview" || it == "Copy" })
        assertEquals(listOf("File", "Status", "Size"), UIUtil.findComponentOfType(panel, JTable::class.java)!!.let { table -> (0 until table.columnCount).map(table::getColumnName) })
        assertTrue(UIUtil.findComponentsOfType(panel, JBTextField::class.java).any { it.text == "kt, md" })
        Disposer.dispose(disposable)
    }

    fun `test the filters that are seldom used and the layout are folded, and which are open is remembered`() {
        val changes = mutableListOf<FormSections>()
        val form = ContextForm(project, testRootDisposable, ToolWindowSettings(directory = somewhere), FormSections(), onSectionsChanged = changes::add)
        fun field(emptyText: String) = UIUtil.findComponentsOfType(form.component, JBTextField::class.java).first { it.emptyText.text == emptyText }

        // In view: the extensions. Folded: the patterns and the largest file (and the fields without a hint beside them).
        assertTrue(field("As in kt, md").isVisible)
        assertFalse(field("gitignore syntax, as in src/, *.md").isVisible)
        assertFalse(field("As in 512K or 2M").isVisible)

        val opened = ContextForm(project, testRootDisposable, ToolWindowSettings(directory = somewhere), FormSections(moreFilters = true, document = false))
        assertTrue(UIUtil.findComponentsOfType(opened.component, JBTextField::class.java).first { it.emptyText.text == "As in 512K or 2M" }.isVisible)

        // The project remembers them on their own: opening a section sets no filter.
        val settings = CfcProjectSettings.getInstance(project)
        settings.moreFiltersExpanded = true
        assertFalse(settings.state.remembered)
        settings.toolWindow = everythingSet
        assertTrue("the sections survive what the form is set to", settings.moreFiltersExpanded)
        assertFalse(settings.documentExpanded)
        assertEquals(emptyList<FormSections>(), changes)
    }

    fun `test a folded section says in its title how many of its filters are at work`() {
        fun titles(form: ContextForm) = UIUtil.findComponentsOfType(form.component, JLabel::class.java).map { it.text }
            .filter { it.startsWith("More filters") || it.startsWith("Document") }

        // Nothing set: the plain names. Extensions and the ignore files are in view and are not counted.
        assertEquals(listOf("More filters", "Document"), titles(form(ToolWindowSettings(directory = somewhere, filters = CfcFilters(extensions = listOf("kt"))))))

        // everythingSet: both pattern lists, both texts, case, the largest file; and format, tree, header.
        val form = form(everythingSet)
        assertEquals(listOf("More filters (6)", "Document (3)"), titles(form))

        // The count follows what is applied.
        UIUtil.findComponentsOfType(form.component, JBTextField::class.java).single { it.text == "Test" }.text = ""
        form.read()
        assertEquals(listOf("More filters (5)", "Document (3)"), titles(form))

        // What counts as set is counted against the defaults of the settings, which a project starts from.
        val withDefaults = ContextForm(project, testRootDisposable, everythingSet, defaults = CfcFilters(format = CfcFormat.MARKDOWN, includeTree = false))
        assertEquals(listOf("More filters (6)", "Document (1)"), titles(withDefaults))
    }

    fun `test the table says little in a cell and the rest in its tooltip`() {
        val embedded = FileEntry("/work/project/src/main.rs", "src/main.rs", "project/src/main.rs", 2048, inDocument = true, skipped = null)
        val skipped = FileEntry("/work/project/big.bin", "big.bin", "project/big.bin", 3L shl 20, inDocument = false, Skipped(SkipReason.TOO_LARGE, "too_large", size = 3L shl 20))
        val table = FileTable().apply { show(listOf(embedded, skipped)) }.component

        fun cell(row: Int, column: Int) = table.prepareRenderer(table.getCellRenderer(row, column), row, column) as JLabel

        // The path from the root of the run, without the name of the root that every row would repeat; sorted by it.
        assertEquals(listOf("big.bin", "skipped: too large", "3 MiB"), (0..2).map { cell(0, it).text })
        assertEquals(listOf(shown("src/main.rs"), "embedded", "2 KiB"), (0..2).map { cell(1, it).text })
        assertEquals("/work/project/src/main.rs", cell(1, 0).toolTipText)
        assertEquals("Skipped: too large, 3 MiB", cell(0, 1).toolTipText)
        assertEquals("In document", cell(1, 1).toolTipText)
    }

    fun `test the settings page shows the settings and writes back what it shows`() {
        val settings = CfcSettings.getInstance()
        settings.customBinaryPath = "/opt/cfc"
        settings.defaultFormat = CfcFormat.XML
        settings.maxClipboardBytes = 3L * 1024 * 1024
        settings.alwaysIgnore = listOf(".git", "node_modules/")
        val page = CfcConfigurable()
        try {
            val component = checkNotNull(page.createComponent())
            page.reset()
            assertFalse(page.isModified)
            assertTrue(UIUtil.findComponentsOfType(component, JBTextField::class.java).any { it.text == "3M" })

            UIUtil.findComponentsOfType(component, JBTextField::class.java).single { it.text == "3M" }.text = "16K"
            assertTrue(page.isModified)
            page.apply()

            assertEquals(16L * 1024, settings.maxClipboardBytes)
            assertEquals("/opt/cfc", settings.customBinaryPath)
            assertEquals(CfcFormat.XML, settings.defaultFormat)
            assertEquals(listOf(".git", "node_modules/"), settings.alwaysIgnore)
        } finally {
            page.disposeUIResources()
        }
    }

    fun `test the settings page takes an empty size as no limit and refuses what is no size`() {
        val page = CfcConfigurable()
        try {
            val component = checkNotNull(page.createComponent())
            page.reset()
            val size = UIUtil.findComponentsOfType(component, JBTextField::class.java).single { it.text == "8M" }

            size.text = "lots"
            assertThrows(ConfigurationException::class.java) { page.apply() }
            assertEquals("nothing was applied", 8L * 1024 * 1024, CfcSettings.getInstance().maxClipboardBytes)

            size.text = ""
            page.apply()
            assertNull(CfcSettings.getInstance().maxClipboardBytes)
        } finally {
            page.disposeUIResources()
        }
    }

    fun `test files that are handed over become the source, and nothing that was set or typed is lost`() {
        val form = form(ToolWindowSettings(directory = somewhere, filters = CfcFilters(extensions = listOf("kt"), includeTree = false)))
        UIUtil.findComponentsOfType(form.component, JBTextField::class.java).single { it.text == "kt" }.text = "kt, typed and not applied"
        val sources = { UIUtil.findComponentsOfType(form.component, JBRadioButton::class.java).filter { it.isVisible }.map { it.text } }
        assertEquals("the source is not offered before there are files", 2, sources().size)

        form.useGivenFiles("README.md and 2 more")

        assertEquals("README.md and 2 more", sources().last())
        assertEquals(
            ToolWindowSettings(ScopeMode.GIVEN_FILES, somewhere, CfcFilters(extensions = listOf("kt", "typed and not applied"), includeTree = false)),
            form.read(),
        )
    }
    // --- the budget of tokens, the changed files ---------------------------------------------------

    fun `test the settings page takes a budget of tokens as it is typed, an empty one as none, and refuses what is none`() {
        CfcSettings.getInstance().tokenBudget = 100_000
        val page = CfcConfigurable()
        try {
            val component = checkNotNull(page.createComponent())
            page.reset()
            val budget = UIUtil.findComponentsOfType(component, JBTextField::class.java).single { it.text == "100k" }

            budget.text = "2M"
            assertTrue(page.isModified)
            page.apply()
            assertEquals(2_000_000L, CfcSettings.getInstance().tokenBudget)

            budget.text = "plenty"
            assertThrows(ConfigurationException::class.java) { page.apply() }
            assertEquals("nothing was applied", 2_000_000L, CfcSettings.getInstance().tokenBudget)

            budget.text = ""
            page.apply()
            assertNull(CfcSettings.getInstance().tokenBudget)
        } finally {
            page.disposeUIResources()
        }
    }

    fun `test the settings page says whether the changed files are copied with their diff`() {
        val page = CfcConfigurable()
        try {
            val component = checkNotNull(page.createComponent())
            page.reset()
            val diff = UIUtil.findComponentsOfType(component, JCheckBox::class.java).single { it.text == "Show the diff when copying changed files" }
            assertFalse(diff.isSelected)

            diff.isSelected = true
            page.apply()

            assertTrue(CfcSettings.getInstance().changesWithDiff)
        } finally {
            page.disposeUIResources()
        }
    }

    fun `test a file that did not fit the budget, and a deleted one, say so in the table`() {
        val table = FileTable()
        table.show(
            listOf(
                FileEntry("/p/big.sql", "big.sql", shown("p/big.sql"), 3L * 1024 * 1024, inDocument = false, Skipped(SkipReason.OVER_BUDGET, "over_budget")),
                FileEntry("/p/old.md", "old.md", shown("p/old.md"), null, inDocument = false, Skipped(SkipReason.DELETED, "deleted")),
            ),
        )
        val view = table.component
        fun cell(row: Int, column: Int) = view.prepareRenderer(view.getCellRenderer(row, column), row, column) as JLabel

        assertEquals(listOf("skipped: over budget", "skipped: deleted"), (0..1).map { cell(it, 1).text })
        assertEquals("Skipped: over the token budget", cell(0, 1).toolTipText)
    }

    fun `test a revision is some text that cannot be read as an option`() {
        listOf("main", "origin/main", "v1.2.0", "HEAD~3", " main ").forEach { assertNull(it, RevisionValidator.getErrorText(it)) }
        listOf("", "   ", "-x", " --output=file").forEach { text ->
            assertEquals(text, "Name a branch, a tag or a commit", RevisionValidator.getErrorText(text))
            assertFalse(RevisionValidator.canClose(text))
        }
    }

    fun `test a budget is said as it is typed where that is shorter, and as a number where it is not`() {
        assertEquals("100k", Presentation.tokens(100_000))
        assertEquals("1M", Presentation.tokens(1_000_000))
        assertEquals(Presentation.count(99_500), Presentation.tokens(99_500))
        assertEquals("150", Presentation.tokens(150))
    }

    fun `test the summary of a run with a budget begins with the budget, and says all of it in its tooltip`() {
        val disposable = Disposer.newDisposable(testRootDisposable, "tool window")
        val window = LlmContextPanel(project, disposable)
        fun summary() = UIUtil.findComponentsOfType(window.component, JLabel::class.java).single { it.toolTipText != null && it !is javax.swing.table.TableCellRenderer }
        val counted = ConcatResult(
            root = "/p", format = "plain", output = null, bytes = 2048, tokens = TokenCount("cl100k_base", 512), embeddedCount = 2, skippedCount = 1,
            files = emptyList(), warnings = emptyList(), document = null, tokenBudget = 5000, overBudgetCount = 1,
        )

        window.show(counted)
        // A narrow tool window cuts the line off at its end: what must not be missed is at its beginning.
        assertEquals("Counted within the budget of 5k; 1 file left out · 512 tokens (cl100k_base) · 2 KiB · 2 embedded, 1 skipped (first 0 listed)", summary().text)
        assertEquals(summary().text, summary().toolTipText)

        window.show(PlanResult("/p", "plain", estimatedBytes = 2048, totalBytes = 1024, selectedCount = 2, leftOutCount = 0, files = emptyList(), tokenBudget = 5000))
        assertTrue(summary().text, summary().text.startsWith("Within the budget of 5k; all files fit · 2 files (1 KiB), 0 left out"))

        // Without a budget nothing is said of one.
        window.show(counted.copy(tokenBudget = null, overBudgetCount = 0))
        assertTrue(summary().text, summary().text.startsWith("512 tokens (cl100k_base) · "))
        Disposer.dispose(disposable)
    }
}
