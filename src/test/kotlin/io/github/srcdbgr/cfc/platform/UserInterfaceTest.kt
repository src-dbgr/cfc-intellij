package io.github.srcdbgr.cfc.platform

import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.UIUtil
import io.github.srcdbgr.cfc.client.model.CfcFormat
import io.github.srcdbgr.cfc.context.ContextFilters
import io.github.srcdbgr.cfc.settings.CfcConfigurable
import io.github.srcdbgr.cfc.settings.CfcProjectSettings
import io.github.srcdbgr.cfc.settings.CfcSettings
import io.github.srcdbgr.cfc.settings.ScopeMode
import io.github.srcdbgr.cfc.settings.ToolWindowSettings
import io.github.srcdbgr.cfc.toolwindow.ContextForm
import io.github.srcdbgr.cfc.toolwindow.LlmContextPanel
import javax.swing.JButton
import javax.swing.JTable

/** The form of the tool window and the settings page are built, and what they show is what they hold. */
class UserInterfaceTest : BasePlatformTestCase() {
    private val everythingSet = ToolWindowSettings(
        scopeMode = ScopeMode.PROJECT_VIEW_SELECTION,
        directory = "/work/project/sub",
        filters = ContextFilters(
            format = CfcFormat.MARKDOWN,
            extensions = listOf("kt", "md"),
            includePatterns = listOf("src/", "docs/**/*.md"),
            ignorePatterns = listOf("build/"),
            nameContains = "Test",
            contentContains = "TODO: fix",
            caseSensitive = true,
            respectGitignore = false,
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

    private fun form(initial: ToolWindowSettings) = ContextForm(project, testRootDisposable, initial) {}

    fun `test the form reads back what it was given, field by field`() {
        assertEquals(everythingSet, form(everythingSet).read())
        assertEquals(ToolWindowSettings(), form(ToolWindowSettings()).read())
    }

    fun `test the form reads what is typed into it`() {
        val form = form(ToolWindowSettings(filters = ContextFilters(extensions = listOf("kt"))))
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

    fun `test the tool window shows what the project remembers and has its four buttons and its table`() {
        CfcProjectSettings.getInstance(project).toolWindow = everythingSet
        val disposable = Disposer.newDisposable(testRootDisposable, "tool window")

        val panel = LlmContextPanel(project, disposable).component

        assertEquals(
            listOf("Preview", "Count Tokens", "Copy", "Save…"),
            UIUtil.findComponentsOfType(panel, JButton::class.java).map { it.text }.filter { it in setOf("Preview", "Count Tokens", "Copy", "Save…") },
        )
        assertEquals(listOf("File", "Status", "Size"), UIUtil.findComponentOfType(panel, JTable::class.java)!!.let { table -> (0 until table.columnCount).map(table::getColumnName) })
        assertTrue(UIUtil.findComponentsOfType(panel, JBTextField::class.java).any { it.text == "kt, md" })
        Disposer.dispose(disposable)
    }

    fun `test the settings page shows the settings and writes back what it shows`() {
        val settings = CfcSettings.getInstance()
        settings.customBinaryPath = "/opt/cfc"
        settings.defaultFormat = CfcFormat.XML
        settings.maxClipboardBytes = 3L * 1024 * 1024
        settings.alwaysIgnore = listOf(".git/", "node_modules/")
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
            assertEquals(listOf(".git/", "node_modules/"), settings.alwaysIgnore)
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
}
