package io.github.srcdbgr.cfc

import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Path
import java.util.Properties

/**
 * A notification shows a title of some thirty characters and a body of two lines; what is longer
 * is cut off. The texts of the bundle keep to that.
 */
class NotificationTextsTest {
    private val texts = Properties().apply {
        Files.newBufferedReader(Path.of(System.getProperty("user.dir"), "src/main/resources/messages/CfcBundle.properties")).use(::load)
    }

    private fun texts(vararg prefixes: String) = texts.stringPropertyNames().filter { key -> prefixes.any(key::startsWith) }.associateWith(texts::getProperty)

    @Test
    fun `a title fits without being cut off`() {
        val titles = texts("notification.", "failure.title.").filterKeys { it.endsWith(".title") || it.startsWith("failure.title.") }

        assertEquals(emptyMap<String, String>(), titles.filterValues { it.length > 32 })
    }

    @Test
    fun `the fixed part of a body is short, so that two lines hold it with what is filled in`() {
        // Without its placeholders: what is filled in (a count, a size, a couple of names) comes on top.
        val bodies = texts("notification.").filterKeys { !it.endsWith(".title") && !it.startsWith("notification.action.") && !it.startsWith("notification.group.") }

        assertEquals(emptyMap<String, String>(), bodies.filterValues { it.replace(Regex("\\{[^}]*}"), "").length > 60 })
    }

    @Test
    fun `an action of a notification is a few words`() {
        assertEquals(emptyMap<String, String>(), texts("notification.action.").filterValues { it.length > 24 })
    }
}
