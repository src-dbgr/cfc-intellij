package io.github.srcdbgr.cfc.platform

import com.intellij.configurationStore.deserialize
import com.intellij.configurationStore.serialize
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.github.srcdbgr.cfc.client.model.CfcFilters
import io.github.srcdbgr.cfc.client.model.CfcFormat
import io.github.srcdbgr.cfc.settings.CfcProjectSettings
import io.github.srcdbgr.cfc.settings.CfcSettings
import io.github.srcdbgr.cfc.settings.ScopeMode
import io.github.srcdbgr.cfc.settings.ToolWindowSettings

/** The settings of the application and what the tool window remembers per project: defaults and persistence. */
class SettingsStateTest : BasePlatformTestCase() {
    private val settings get() = CfcSettings.getInstance()
    private val projectSettings get() = CfcProjectSettings.getInstance(project)

    private val everythingSet = ToolWindowSettings(
        scopeMode = ScopeMode.PROJECT_VIEW_SELECTION,
        directory = "/work/project/sub",
        filters = CfcFilters(
            format = CfcFormat.XML,
            extensions = listOf("kt", "md"),
            includePatterns = listOf("src/"),
            ignorePatterns = listOf("build/", "*.log", """a\,b"""),
            nameContains = "Test",
            contentContains = "TODO",
            caseSensitive = true,
            respectIgnoreFiles = false,
            maxFileSizeBytes = 512 * 1024,
            includeTree = false,
            includeHeader = false,
        ),
    )

    override fun tearDown() {
        try {
            settings.loadState(CfcSettings.State())
            projectSettings.loadState(CfcProjectSettings.State())
        } finally {
            super.tearDown()
        }
    }

    /** What the IDE does between two sessions: writes the state as XML and reads it into a fresh component. */
    private fun reloaded(): CfcSettings = CfcSettings().apply {
        serialize(settings.state)?.let { loadState(it.deserialize(CfcSettings.State::class.java)) }
    }

    private fun reloadedProject(): CfcProjectSettings = CfcProjectSettings().apply {
        serialize(projectSettings.state)?.let { loadState(it.deserialize(CfcProjectSettings.State::class.java)) }
    }

    fun `test the defaults`() {
        assertEquals("", settings.customBinaryPath)
        assertEquals(CfcFormat.PLAIN, settings.defaultFormat)
        assertEquals(8L * 1024 * 1024, settings.maxClipboardBytes)
        assertTrue(settings.respectGitignore)
        assertTrue(settings.includeTree)
        assertEquals(listOf(".git"), settings.alwaysIgnore)
        assertNull("no budget of tokens unless one is set", settings.tokenBudget)
        assertFalse(settings.changesWithDiff)
        assertEquals(CfcFilters(), settings.defaultFilters())
    }

    fun `test the settings survive a restart`() {
        settings.customBinaryPath = "  /opt/cfc/bin/cfc "
        settings.defaultFormat = CfcFormat.XML
        settings.maxClipboardBytes = 1024
        settings.respectGitignore = false
        settings.includeTree = false
        settings.alwaysIgnore = listOf(".git", "node_modules/", "with space/")
        settings.tokenBudget = 100_000
        settings.changesWithDiff = true

        val reloaded = reloaded()

        assertEquals(100_000L, reloaded.tokenBudget)
        assertTrue(reloaded.changesWithDiff)

        assertEquals("/opt/cfc/bin/cfc", reloaded.customBinaryPath)
        assertEquals(CfcFormat.XML, reloaded.defaultFormat)
        assertEquals(1024L, reloaded.maxClipboardBytes)
        assertFalse(reloaded.respectGitignore)
        assertFalse(reloaded.includeTree)
        assertEquals(listOf(".git", "node_modules/", "with space/"), reloaded.alwaysIgnore)
    }

    fun `test no clipboard limit and no pattern survive a restart as that, not as the defaults`() {
        settings.maxClipboardBytes = null
        settings.alwaysIgnore = emptyList()
        settings.tokenBudget = 8000
        settings.tokenBudget = null

        val reloaded = reloaded()

        assertNull(reloaded.tokenBudget)

        assertNull(reloaded.maxClipboardBytes)
        assertEquals(emptyList<String>(), reloaded.alwaysIgnore)
    }

    fun `test the defaults of the settings are the filters of a run nobody configured`() {
        settings.defaultFormat = CfcFormat.MARKDOWN
        settings.respectGitignore = false
        settings.includeTree = false

        assertEquals(CfcFilters(format = CfcFormat.MARKDOWN, respectIgnoreFiles = false, includeTree = false), settings.defaultFilters())
    }

    fun `test a project whose tool window was never used starts from the defaults of the settings`() {
        settings.defaultFormat = CfcFormat.MARKDOWN
        settings.includeTree = false

        assertEquals(
            ToolWindowSettings(ScopeMode.DIRECTORY, "", CfcFilters(format = CfcFormat.MARKDOWN, includeTree = false)),
            projectSettings.toolWindow,
        )
        assertEquals(ToolWindowSettings(filters = settings.defaultFilters()), reloadedProject().toolWindow)
    }

    fun `test what the tool window was last set to is remembered for the project, every field of it`() {
        projectSettings.toolWindow = everythingSet

        assertEquals(everythingSet, projectSettings.toolWindow)
        assertEquals(everythingSet, reloadedProject().toolWindow)
    }

    fun `test the state the IDE stores has every property of the filters, so that none is forgotten`() {
        // The model is immutable and knows no IDE; the state repeats its properties for the serializer.
        // A filter that is added to the one and not to the other would silently not be remembered.
        fun properties(type: Class<*>) = type.declaredFields.filterNot { java.lang.reflect.Modifier.isStatic(it.modifiers) }.map { it.name }.toSet()

        assertEquals(properties(CfcFilters::class.java), properties(CfcProjectSettings.FiltersState::class.java))
        // And each of them makes the round trip (every value of this one differs from its default).
        val defaults = CfcFilters()
        assertEquals(
            emptyList<String>(),
            CfcFilters::class.java.declaredFields.filterNot { java.lang.reflect.Modifier.isStatic(it.modifiers) }
                .onEach { it.isAccessible = true }
                .filter { it.get(everythingSet.filters) == it.get(defaults) }
                .map { it.name },
        )
        assertEquals(everythingSet.filters, CfcProjectSettings.FiltersState.of(everythingSet.filters).toFilters())
    }

    fun `test once remembered, the project keeps its filters when the defaults change`() {
        projectSettings.toolWindow = ToolWindowSettings(filters = CfcFilters(format = CfcFormat.PLAIN))
        settings.defaultFormat = CfcFormat.XML

        assertEquals(CfcFormat.PLAIN, reloadedProject().toolWindow.filters.format)
    }

    fun `test filters that equal the defaults are remembered as chosen`() {
        // Everything at its default value is written as nothing but the mark that it was chosen.
        projectSettings.toolWindow = ToolWindowSettings()
        settings.defaultFormat = CfcFormat.XML

        assertEquals(ToolWindowSettings(), reloadedProject().toolWindow)
    }
}
