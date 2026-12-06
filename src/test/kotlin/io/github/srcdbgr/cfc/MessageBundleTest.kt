package io.github.srcdbgr.cfc

import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Path
import java.util.Properties
import kotlin.io.path.extension
import kotlin.io.path.readText

/** Every text the code asks the bundle for is there, and the bundle holds no text nobody asks for. */
class MessageBundleTest {
    private val projectDirectory = Path.of(System.getProperty("user.dir"))

    private val bundle = Properties().apply {
        Files.newBufferedReader(projectDirectory.resolve("src/main/resources/messages/CfcBundle.properties")).use(::load)
    }.stringPropertyNames()

    @Test
    fun `the keys of the bundle are the keys that are used`() {
        val sources = Files.walk(projectDirectory.resolve("src/main/kotlin")).use { files ->
            files.filter { it.extension == "kt" }.map { it.readText() }.toList()
        }
        val descriptor = projectDirectory.resolve("src/main/resources/META-INF/plugin.xml").readText()

        val inCode = sources.flatMap { Regex("""(?:message|lazyMessage)\(\s*"([^"]+)"""").findAll(it).map { match -> match.groupValues[1] } }
        // Keys that are chosen between at run time are written as `val key = if (...) "a" else "b"`.
        val chosen = sources.flatMap { Regex("""val key = if \([^)]*\) "([^"]+)" else "([^"]+)"""").findAll(it).flatMap { match -> match.groupValues.drop(1) } }
        val inDescriptor = Regex("""key="([^"]+)"""").findAll(descriptor).map { it.groupValues[1] }.toList()
        // The platform looks these up by convention: the texts of an action by its id, the stripe title of a tool window by its id.
        val actions = Regex("""<action id="([^"]+)"""").findAll(descriptor).flatMap { listOf("action.${it.groupValues[1]}.text", "action.${it.groupValues[1]}.description") }.toList()
        val toolWindows = Regex("""<toolWindow id="([^"]+)"""").findAll(descriptor).map { "toolwindow.stripe.${it.groupValues[1].replace(' ', '_')}" }.toList()

        val used = (inCode + chosen + inDescriptor + actions + toolWindows).toSet()

        assertEquals("keys that are used and missing", emptySet<String>(), used - bundle)
        assertEquals("keys that nobody uses", emptySet<String>(), bundle - used)
    }
}
