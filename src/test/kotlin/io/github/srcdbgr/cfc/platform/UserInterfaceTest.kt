package io.github.srcdbgr.cfc.platform

import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.ui.SimpleToolWindowPanel
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.LightVirtualFile
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.ui.components.JBRadioButton
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.UIUtil
import io.github.srcdbgr.cfc.client.model.CfcFormat
import io.github.srcdbgr.cfc.client.model.CfcWarning
import io.github.srcdbgr.cfc.client.model.FileEntry
import io.github.srcdbgr.cfc.client.model.TokenCount
import io.github.srcdbgr.cfc.client.model.PlanResult
import io.github.srcdbgr.cfc.client.model.ConcatResult
import io.github.srcdbgr.cfc.client.model.SkipReason
import io.github.srcdbgr.cfc.client.model.Skipped
import io.github.srcdbgr.cfc.client.model.WarningKind
import io.github.srcdbgr.cfc.presentation.Presentation
import io.github.srcdbgr.cfc.services.ProjectDirectory
import io.github.srcdbgr.cfc.client.model.CfcFilters
import io.github.srcdbgr.cfc.settings.CfcProjectSettings
import io.github.srcdbgr.cfc.settings.CfcSettings
import io.github.srcdbgr.cfc.settings.ScopeMode
import io.github.srcdbgr.cfc.settings.ToolWindowFilesListener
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
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JTable
import javax.swing.plaf.basic.BasicHTML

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
        assertEquals("<html>/work/project/src/main.rs</html>", cell(1, 0).toolTipText)
        assertEquals("<html>Skipped: too large, 3 MiB</html>", cell(0, 1).toolTipText)
        assertEquals("<html>In document</html>", cell(1, 1).toolTipText)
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
        assertEquals("<html>Skipped: over the token budget</html>", cell(0, 1).toolTipText)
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
        assertEquals("<html>${summary().text}</html>", summary().toolTipText)

        window.show(PlanResult("/p", "plain", estimatedBytes = 2048, totalBytes = 1024, selectedCount = 2, leftOutCount = 0, files = emptyList(), tokenBudget = 5000))
        assertTrue(summary().text, summary().text.startsWith("Within the budget of 5k; all files fit · 2 files (1 KiB), 0 left out"))

        // Without a budget nothing is said of one.
        window.show(counted.copy(tokenBudget = null, overBudgetCount = 0))
        assertTrue(summary().text, summary().text.startsWith("512 tokens (cl100k_base) · "))
        Disposer.dispose(disposable)
    }
    // --- text that somebody else wrote: the name of a file, what cfc said -------------------------

    /** Names a repository may hold, made to be shown as something else than they are. */
    private val hostile = listOf(
        "<html><img src=x>",
        "a</b><a href=\"#x\">.md",
        "invoice\u202Efdp.exe",
        "first line\nsecond line",
    )

    /** Whether a component renders its text as HTML: Swing then keeps a view of it in this property. */
    private fun rendersHtml(component: JComponent): Boolean = component.getClientProperty(BasicHTML.propertyKey) != null

    /** A tooltip is HTML for the IDE: what is inside of it has to be text. */
    private fun assertEscaped(tooltip: String) {
        assertTrue(tooltip, tooltip.startsWith("<html>") && tooltip.endsWith("</html>"))
        val inside = tooltip.removePrefix("<html>").removeSuffix("</html>")
        assertFalse(tooltip, '<' in inside || '>' in inside || '"' in inside)
        assertFalse(tooltip, inside.any { it == '\n' || it == '\u202E' })
    }

    fun `test a cell shows the name of a file as text, whatever the name is, and its tooltip holds no markup`() {
        val table = FileTable()
        table.show(hostile.map { FileEntry("/p/$it", it, shown("p/$it"), 1, inDocument = false, Skipped(SkipReason.UNREADABLE, "unreadable", message = it)) })
        val view = table.component
        fun cell(row: Int, column: Int) = view.prepareRenderer(view.getCellRenderer(row, column), row, column) as JLabel
        val rows = (0 until view.rowCount).associateBy { cell(it, 0).text }

        assertEquals(setOf("<html><img src=x>", shown("a</b><a href=\"#x\">.md"), "invoice\\u202Efdp.exe", "first line\\nsecond line"), rows.keys)
        rows.values.forEach { row ->
            (0..2).forEach { column -> assertFalse("row $row, column $column", rendersHtml(cell(row, column))) }
            assertEscaped(cell(row, 0).toolTipText)
            // The status says in its tooltip what the system said of the file: also somebody else's text.
            assertEscaped(cell(row, 1).toolTipText)
        }
        assertEquals("<html>/p/&lt;html&gt;&lt;img src=x&gt;</html>", cell(rows.getValue("<html><img src=x>"), 0).toolTipText)
    }

    fun `test a reason cfc gives in words of its own is shown as text`() {
        val table = FileTable()
        table.show(listOf(FileEntry("/p/a", "a", shown("p/a"), 1, inDocument = false, Skipped(SkipReason.OTHER, "<html><img src=x>"))))
        val view = table.component
        val status = view.prepareRenderer(view.getCellRenderer(0, 1), 0, 1) as JLabel

        assertEquals("skipped: <html><img src=x>", status.text)
        assertFalse(rendersHtml(status))
        assertEscaped(status.toolTipText)
    }

    fun `test the summary shows what cfc warned of as text, and its tooltip holds no markup`() {
        val disposable = Disposer.newDisposable(testRootDisposable, "tool window")
        val window = LlmContextPanel(project, disposable)
        fun summary() = UIUtil.findComponentsOfType(window.component, JLabel::class.java).single { it.toolTipText != null && it !is javax.swing.table.TableCellRenderer }

        hostile.forEach { text ->
            val warnings = listOf(
                CfcWarning(WarningKind.OTHER, "something_new", message = text, path = null),
                CfcWarning(WarningKind.OUTPUT_IN_PROJECT, "output_in_project", message = "as cfc said it", path = "/p/$text"),
            )
            window.show(PlanResult("/p", "plain", estimatedBytes = 1, totalBytes = 1, selectedCount = 1, leftOutCount = 0, files = emptyList(), warnings = warnings))

            assertFalse(text, rendersHtml(summary()))
            assertFalse(text, summary().text.any { it == '\n' || it == '\u202E' })
            assertEscaped(summary().toolTipText)
        }
        // A summary that is nothing but somebody else's text from its first character on would be the one a label takes for HTML.
        assertEquals(true, summary().getClientProperty("html.disable"))
        Disposer.dispose(disposable)
    }

    fun `test the source of files that were handed over is named by a file, as text`() {
        val disposable = Disposer.newDisposable(testRootDisposable, "tool window")
        val window = LlmContextPanel(project, disposable)
        fun source() = UIUtil.findComponentsOfType(window.component, JBRadioButton::class.java).single { it.text.contains("handed over") }

        listOf("<html><img src=x>", "invoice\u202Efdp.exe", "<html>" + "x".repeat(200)).forEach { name ->
            project.messageBus.syncPublisher(ToolWindowFilesListener.TOPIC).filesGiven(listOf(LightVirtualFile(name), LightVirtualFile("other.txt")))

            assertTrue(name, source().text.startsWith("<html>") || source().text.startsWith("invoice\\u202Efdp.exe"))
            assertFalse(name, rendersHtml(source()))
            assertFalse(name, source().text.contains('\u202E'))
            assertTrue("a long name is cut short", source().text.length < 100)
        }
        Disposer.dispose(disposable)
    }

    fun `test a text of somebody else has every character in view`() {
        assertEquals("plain.txt", Presentation.visible("plain.txt"))
        assertEquals("a\\nb\\rc\\td", Presentation.visible("a\nb\rc\td"))
        // What turns the direction of writing, what has no width, a byte order mark, a soft hyphen, a control character, a line separator.
        assertEquals("\\u202E\\u2066\\u200B\\uFEFF\\u00AD\\u001B\\u0085\\u2028", Presentation.visible("\u202E\u2066\u200B\uFEFF\u00AD\u001B\u0085\u2028"))
        // What shows as it is stays: other scripts, a character of two places, a backslash, the mark of what was no text.
        listOf("grüße/日本語.md", "😀.txt", "C:\\Users\\me", "p/\uFFFD").forEach { assertEquals(it, Presentation.visible(it)) }
        // Half of a character is no character.
        assertEquals("a\\uD83Db", Presentation.visible("a\uD83Db"))
        assertEquals("\\uDE00a", Presentation.visible("\uDE00a"))
        // Made visible twice, a text is as visible as once.
        hostile.forEach { assertEquals(Presentation.visible(it), Presentation.visible(Presentation.visible(it))) }
    }

    fun `test every path and name that is shown is shown with every character in view`() {
        val name = "invoice\u202Efdp.exe"
        val file = FileEntry("/p/$name", name, "p/$name", 1, inDocument = true, skipped = null)

        listOf(Presentation.pathFromRoot(file), Presentation.fileName("p/$name"), Presentation.path("/p/$name"), Presentation.brief(name, 100)).forEach { shown ->
            assertTrue(shown, shown.endsWith("invoice\\u202Efdp.exe"))
        }
        assertEquals("&lt;b&gt;\\u202E&amp;", Presentation.html("<b>\u202E&"))
    }

    fun `test a text that is cut short is made visible first, and no character of two places is cut in two`() {
        // 20 characters of two places each: wherever the cut falls, it falls between two of them.
        val faces = "😀".repeat(20)
        (3..39).forEach { length ->
            val brief = Presentation.brief(faces, length)

            assertTrue("$length: $brief", brief.length <= length)
            assertEquals("$length: $brief", brief, Presentation.visible(brief))
            assertTrue(brief.contains("…"))
        }
        // A hidden character counts by what is shown of it.
        assertEquals(Presentation.brief("a\\u202E" + "b".repeat(40), 20), Presentation.brief("a\u202E" + "b".repeat(40), 20))
    }
    fun `test a character beyond the first 65,536 is judged as the character it is, not by its two places`() {
        // The tag characters spell a text nobody sees ("ASCII smuggling"): here "AB", after a visible name.
        assertEquals("readme\\u{E0041}\\u{E0042}.md", Presentation.visible("readme\uDB40\uDC41\uDB40\uDC42.md"))
        assertEquals("\\u{E0001}\\u{E0020}\\u{E007F}", Presentation.visible("\uDB40\uDC01\uDB40\uDC20\uDB40\uDC7F"))
        // And one that shows is left as it is, with both of its places.
        assertEquals("😀𝒳𠀀", Presentation.visible("😀𝒳𠀀"))
        assertEquals("&lt;\\u{E0041}&gt;", Presentation.html("<\uDB40\uDC41>"))
    }

    fun `test the fillers, which show as nothing, are written out`() {
        assertEquals("a\\u3164\\u115F\\u1160\\u2800\\uFFA0b", Presentation.visible("a\u3164\u115F\u1160\u2800\uFFA0b"))
        // A name that is nothing but one of them would be a row without a name.
        assertEquals("\\u3164", Presentation.visible("\u3164"))
    }

    fun `test a joiner stays where it joins two characters that show, and is written out anywhere else`() {
        // A family, a flag (with a variation selector before the joiner), Persian with a non-joiner, Hindi with a joiner.
        listOf("👨\u200D👩\u200D👧", "🏳\uFE0F\u200D🌈", "می\u200Cخواهم", "क्\u200Dष", "family-👨\u200D👩\u200D👧.png").forEach { assertEquals(it, Presentation.visible(it)) }
        // At the beginning, at the end, beside a blank, and one after another, a joiner joins nothing.
        assertEquals("\\u200Dname", Presentation.visible("\u200Dname"))
        assertEquals("name\\u200C", Presentation.visible("name\u200C"))
        assertEquals("a \\u200Db", Presentation.visible("a \u200Db"))
        assertEquals("a\\u200D\\u200D\\u200Cb", Presentation.visible("a\u200D\u200D\u200Cb"))
        // Nor between a character that shows and one that does not.
        assertEquals("a\\u200D\\u202Eb", Presentation.visible("a\u200D\u202Eb"))
        // The other characters of no width are no joiners, wherever they stand.
        assertEquals("a\\u200Bb\\u2060c", Presentation.visible("a\u200Bb\u2060c"))
        // Made visible twice, a text is as visible as once.
        listOf("\u200Dname", "a\u200D\u200Db", "👨\u200D👩").forEach { assertEquals(Presentation.visible(it), Presentation.visible(Presentation.visible(it))) }
    }

    fun `test the name of a project is a part of the name of a file, with every character in view and none that makes it a path`() {
        assertEquals("my-project", Presentation.inFileName("my-project"))
        assertEquals(".._.._etc_passwd", Presentation.inFileName("../../etc/passwd"))
        assertEquals("a_b_u202Ec", Presentation.inFileName("a\\b\u202Ec"))
    }
}
