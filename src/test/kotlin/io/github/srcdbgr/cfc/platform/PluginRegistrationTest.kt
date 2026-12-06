package io.github.srcdbgr.cfc.platform

import com.intellij.notification.NotificationGroupManager
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.options.Configurable
import com.intellij.openapi.options.ConfigurableEP
import com.intellij.openapi.wm.ToolWindowEP
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.github.srcdbgr.cfc.CfcIcons
import io.github.srcdbgr.cfc.CfcPlugin
import io.github.srcdbgr.cfc.actions.CopyAsLlmContextAction
import io.github.srcdbgr.cfc.actions.SaveLlmContextAsAction
import io.github.srcdbgr.cfc.settings.CfcConfigurable
import io.github.srcdbgr.cfc.toolwindow.LlmContextToolWindowFactory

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
}
