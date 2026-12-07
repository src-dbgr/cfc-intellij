package io.github.srcdbgr.cfc.platform

import com.intellij.notification.NotificationGroupManager
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.KeyboardShortcut
import com.intellij.openapi.keymap.KeymapManager
import com.intellij.openapi.options.Configurable
import com.intellij.openapi.options.ConfigurableEP
import com.intellij.openapi.wm.ToolWindowEP
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.github.srcdbgr.cfc.CfcIcons
import io.github.srcdbgr.cfc.CfcPlugin
import io.github.srcdbgr.cfc.actions.CopyAsLlmContextAction
import io.github.srcdbgr.cfc.actions.CopyChangedAsLlmContextAction
import io.github.srcdbgr.cfc.actions.CopyChangedSinceAsLlmContextAction
import io.github.srcdbgr.cfc.actions.SaveLlmContextAsAction
import io.github.srcdbgr.cfc.notification.UserPrompts
import io.github.srcdbgr.cfc.settings.ui.CfcConfigurable
import io.github.srcdbgr.cfc.toolwindow.LlmContextToolWindowFactory
import io.github.srcdbgr.cfc.ui.IdeUserPrompts
import javax.swing.KeyStroke

/** What `plugin.xml` declares is what the code refers to, and it loads. */
class PluginRegistrationTest : BasePlatformTestCase() {
    fun `test the actions are registered with their texts`() {
        val actions = ActionManager.getInstance()

        val copy = actions.getAction("io.github.srcdbgr.cfc.CopyAsLlmContext")
        val save = actions.getAction("io.github.srcdbgr.cfc.SaveLlmContextAs")

        assertInstanceOf(copy, CopyAsLlmContextAction::class.java)
        assertInstanceOf(save, SaveLlmContextAsAction::class.java)
        assertEquals("Copy as LLM Context", copy.templatePresentation.text)
        assertEquals("Save LLM Context As…", save.templatePresentation.text)
        assertNotNull(copy.templatePresentation.description)
    }

    fun `test the actions are in the context menu of the Project view`() {
        val group = ActionManager.getInstance().getAction("io.github.srcdbgr.cfc.ProjectViewGroup")
        val menu = ActionManager.getInstance().getAction("ProjectViewPopupMenu") as DefaultActionGroup

        assertTrue(menu.getChildActionsOrStubs().contains(group))
    }

    fun `test the actions on the changed files are registered with their texts, in the Project view and in the editor`() {
        val actions = ActionManager.getInstance()
        val changed = actions.getAction("io.github.srcdbgr.cfc.CopyChangedAsLlmContext")
        val since = actions.getAction("io.github.srcdbgr.cfc.CopyChangedSinceAsLlmContext")

        assertInstanceOf(changed, CopyChangedAsLlmContextAction::class.java)
        assertInstanceOf(since, CopyChangedSinceAsLlmContextAction::class.java)
        assertEquals("Copy Changed Files as LLM Context", changed.templatePresentation.text)
        // It asks for something before it runs, and says so with its dots.
        assertEquals("Copy Files Changed Since Branch as LLM Context…", since.templatePresentation.text)
        listOf(changed, since).forEach { assertFalse(it.templatePresentation.description.isNullOrBlank()) }

        // By their ids: a group holds an action it has not been asked for yet as a stub.
        fun ids(group: DefaultActionGroup) = group.getChildActionsOrStubs().mapNotNull(actions::getId)
        val ours = listOf("io.github.srcdbgr.cfc.CopyChangedAsLlmContext", "io.github.srcdbgr.cfc.CopyChangedSinceAsLlmContext")
        val projectView = actions.getAction("io.github.srcdbgr.cfc.ProjectViewGroup") as DefaultActionGroup
        assertEquals(listOf("io.github.srcdbgr.cfc.CopyAsLlmContext", "io.github.srcdbgr.cfc.SaveLlmContextAs") + ours, ids(projectView))
        val editorGroup = actions.getAction("io.github.srcdbgr.cfc.EditorGroup") as DefaultActionGroup
        assertEquals(ours, ids(editorGroup))
        assertTrue((actions.getAction("EditorPopupMenu") as DefaultActionGroup).getChildActionsOrStubs().contains(editorGroup))
    }

    fun `test the tool window is registered`() {
        val toolWindow = ToolWindowEP.EP_NAME.extensionList.single { it.id == "LLM Context" }

        assertEquals(LlmContextToolWindowFactory::class.java.name, toolWindow.factoryClass)
        assertEquals("right", toolWindow.anchor)
    }

    fun `test the settings page is under Tools`() {
        val page = Configurable.APPLICATION_CONFIGURABLE.extensionList.single { it.id == CfcPlugin.SETTINGS_ID }

        assertEquals("tools", page.parentId)
        val configurable = (page as ConfigurableEP<*>).createConfigurable()
        assertEquals("cfc", assertInstanceOf(configurable, CfcConfigurable::class.java).displayName)
    }

    fun `test the notification group is registered`() {
        assertNotNull(NotificationGroupManager.getInstance().getNotificationGroup(CfcPlugin.NOTIFICATION_GROUP))
    }

    fun `test every icon has its file, and a variant for dark themes`() {
        assertNotNull(CfcIcons.Action)
        assertNotNull(CfcIcons.ToolWindow)
        val icons = listOf("/icons/cfc", "/icons/toolWindow", "/icons/toolWindow@20x20", "/META-INF/pluginIcon")
        icons.flatMap { listOf("$it.svg", "${it}_dark.svg") }.forEach { resource ->
            val svg = checkNotNull(CfcIcons::class.java.getResource(resource)) { "no $resource" }.readText()
            assertTrue(resource, svg.trimStart().startsWith("<svg"))
        }
    }

    fun `test the plugin needs the platform and its language-independent part, and nothing else`() {
        val descriptor = checkNotNull(javaClass.getResource("/META-INF/plugin.xml")).readText()

        assertEquals(
            listOf("com.intellij.modules.platform", "com.intellij.modules.lang"),
            Regex("<depends>([^<]+)</depends>").findAll(descriptor).map { it.groupValues[1] }.toList(),
        )
    }

    fun `test the prompts of the notifications are the dialogs of the IDE`() {
        assertInstanceOf(project.getService(UserPrompts::class.java), IdeUserPrompts::class.java)
    }

    // --- the keyboard shortcut -------------------------------------------------------------------

    private val copyAction = "io.github.srcdbgr.cfc.CopyAsLlmContext"

    private fun keymap(name: String) = checkNotNull(KeymapManager.getInstance().getKeymap(name)) { "no keymap $name" }

    fun `test Copy as LLM Context has its shortcut in the default keymap`() {
        assertEquals(
            listOf(KeyboardShortcut(KeyStroke.getKeyStroke("control alt shift Z"), null)),
            keymap("\$default").getShortcuts(copyAction).toList(),
        )
    }

    fun `test on macOS the shortcut is the same key with the Command key, and only that`() {
        listOf("Mac OS X", "Mac OS X 10.5+").forEach { name ->
            assertEquals(
                name,
                listOf(KeyboardShortcut(KeyStroke.getKeyStroke("meta alt shift Z"), null)),
                keymap(name).getShortcuts(copyAction).toList(),
            )
        }
    }

    fun `test the shortcut belongs to no other action of the IDE under test, in any of its default keymaps`() {
        mapOf(
            "\$default" to "control alt shift Z",
            "Default for XWin" to "control alt shift Z",
            "Default for GNOME" to "control alt shift Z",
            "Default for KDE" to "control alt shift Z",
            "Mac OS X" to "meta alt shift Z",
            "Mac OS X 10.5+" to "meta alt shift Z",
            "macOS System Shortcuts" to "meta alt shift Z",
        ).forEach { (name, keys) ->
            assertEquals(name, listOf(copyAction), keymap(name).getActionIdList(KeyboardShortcut(KeyStroke.getKeyStroke(keys), null)))
        }
    }

    fun `test Save and the actions on the changed files have no shortcut of their own`() {
        // No combination of this kind is free in every default keymap for a second action; it is left to the user.
        listOf("SaveLlmContextAs", "CopyChangedAsLlmContext", "CopyChangedSinceAsLlmContext").forEach { action ->
            listOf("\$default", "Mac OS X", "Mac OS X 10.5+").forEach { name ->
                assertEquals("$action in $name", 0, keymap(name).getShortcuts("io.github.srcdbgr.cfc.$action").size)
            }
        }
    }
}
