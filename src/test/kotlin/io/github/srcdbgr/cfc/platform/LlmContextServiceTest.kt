package io.github.srcdbgr.cfc.platform

import com.intellij.notification.Notification
import com.intellij.notification.NotificationType
import com.intellij.notification.Notifications
import com.intellij.openapi.application.PathManager
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.github.srcdbgr.cfc.CfcPlugin
import io.github.srcdbgr.cfc.client.model.CfcFormat
import io.github.srcdbgr.cfc.context.ContextFilters
import io.github.srcdbgr.cfc.services.CfcService
import io.github.srcdbgr.cfc.services.ContextSource
import io.github.srcdbgr.cfc.services.ContextSpec
import io.github.srcdbgr.cfc.services.LlmContextService
import io.github.srcdbgr.cfc.settings.CfcSettings
import io.github.srcdbgr.cfc.testing.SampleProject
import io.github.srcdbgr.cfc.testing.TestCfc
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration.Companion.seconds

/**
 * The operations of the plugin from end to end inside the IDE: a selection of virtual files, the
 * real cfc, the clipboard, the notifications.
 */
class LlmContextServiceTest : BasePlatformTestCase() {
    private lateinit var sample: SampleProject
    private val notifications = CopyOnWriteArrayList<Notification>()
    private val service get() = LlmContextService.getInstance(project)

    // The operations switch to the UI thread themselves; a test that waited for them on it would wait forever.
    override fun runInDispatchThread(): Boolean = false

    override fun setUp() {
        super.setUp()
        TestCfc.executable() // skips the test on a machine without a cfc
        // No path in the settings: the cfc that is bundled with the plugin, found as an installed plugin finds it.
        CfcSettings.getInstance().customBinaryPath = System.getenv("CFC_TEST_BINARY").orEmpty()
        sample = SampleProject(temporaryDirectory("cfc-service"))
        project.messageBus.connect(testRootDisposable).subscribe(
            Notifications.TOPIC,
            object : Notifications {
                override fun notify(notification: Notification) {
                    if (notification.groupId == CfcPlugin.NOTIFICATION_GROUP) notifications += notification
                }
            },
        )
        CopyPasteManager.getInstance().setContents(StringSelection("what was on the clipboard before"))
    }

    override fun tearDown() {
        try {
            CfcSettings.getInstance().loadState(CfcSettings.State())
        } finally {
            super.tearDown()
        }
    }

    /** A directory on the real disk (the files of the test project are in memory) that the test may read through the VFS. */
    private fun temporaryDirectory(prefix: String): Path =
        Files.createTempDirectory(prefix).toRealPath().also { directory ->
            VfsRootAccess.allowRootAccess(testRootDisposable, directory.toString())
            Disposer.register(testRootDisposable) { directory.toFile().deleteRecursively() }
        }

    private fun virtualFile(relativePath: String): VirtualFile =
        checkNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(sample.root.resolve(relativePath)))

    private fun selection(vararg relativePaths: String, filters: ContextFilters = ContextFilters()) =
        ContextSpec(ContextSource.Selection(relativePaths.map(::virtualFile)), filters)

    private fun clipboard(): String = CopyPasteManager.getInstance().getContents<String>(DataFlavor.stringFlavor).orEmpty()

    private fun <T> await(operation: suspend () -> T): T = runBlocking { withTimeout(60.seconds) { operation() } }

    fun `test the plugin finds the cfc that is bundled with it, beside its jar`() {
        if (System.getenv("CFC_TEST_BINARY") != null) return

        val binary = await { CfcService.getInstance().probe("") }

        assertTrue(binary.bundled)
        assertEquals(CfcService.getInstance().bundle.cfcVersion, binary.version.version)
        val plugin = PathManager.getJarForClass(CfcService::class.java)!!.parent.parent
        assertTrue("${binary.path} is not below $plugin", binary.path.startsWith(plugin.resolve("bin")))
    }

    fun `test copying a selection of a folder and a file puts their document on the clipboard and says what it holds`() {
        await { service.copyToClipboard(selection("src", "README.md", "logo.png")).join() }

        val document = clipboard()
        assertTrue(document, document.contains("fn main() {}"))
        assertTrue(document, document.contains("pub fn shout"))
        assertTrue(document, document.contains("# Sample"))
        assertFalse(document, document.contains("# Guide"))

        val notification = notifications.single()
        assertEquals(NotificationType.INFORMATION, notification.type)
        assertEquals("LLM context copied to the clipboard", notification.title)
        assertTrue(notification.content, notification.content.startsWith("3 files · "))
        assertTrue(notification.content, notification.content.contains(" tokens (cl100k_base)"))
        assertTrue(notification.content, notification.content.contains("1 file was skipped:"))
        assertTrue(notification.content, notification.content.contains("logo.png (binary)"))
    }

    fun `test a document beyond the clipboard limit is not copied, and saving it instead is offered`() {
        CfcSettings.getInstance().maxClipboardBytes = 64

        await { service.copyToClipboard(selection("src")).join() }

        assertEquals("what was on the clipboard before", clipboard())
        val notification = notifications.single()
        assertEquals(NotificationType.WARNING, notification.type)
        assertEquals("The document is too large", notification.title)
        assertTrue(notification.content, notification.content.contains("64 B"))
        assertEquals(listOf("Save to File Instead…", "Configure…"), notification.actions.map { it.templateText })
    }

    fun `test without a clipboard limit any document is copied`() {
        CfcSettings.getInstance().maxClipboardBytes = null

        await { service.copyToClipboard(selection("src")).join() }

        assertTrue(clipboard().contains("fn main() {}"))
    }

    fun `test saving writes the document to the file, in the format of the filters`() {
        val output = temporaryDirectory("cfc-out").resolve("context.xml")

        await { service.saveToFile(selection("src", filters = ContextFilters(format = CfcFormat.XML)), output).join() }

        val document = Files.readString(output)
        assertTrue(document, document.contains("fn main() {}"))
        assertTrue(document, document.trimStart().startsWith("<"))
        val notification = notifications.single()
        assertEquals("LLM context saved to context.xml", notification.title)
        assertTrue(notification.content, notification.content.startsWith("2 files · "))
        assertTrue(notification.actions.map { it.templateText }.contains("Open"))
        assertNotNull("the IDE knows the new file", LocalFileSystem.getInstance().findFileByNioFile(output))
    }

    fun `test a directory is previewed and measured as a whole, with the patterns that are always ignored`() {
        Files.createDirectories(sample.root.resolve(".git"))
        sample.write(".git/config", "[core]\n")
        val spec = ContextSpec(ContextSource.Directory(sample.root), ContextFilters())

        val plan = checkNotNull(await { service.preview(spec) })
        val measured = checkNotNull(await { service.measure(spec) })

        assertEquals(listOf(".gitignore", "README.md", "docs/guide.md", "logo.png", "src/main.rs", "src/util/strings.rs"), plan.files.map { it.relativePath })
        assertEquals(plan.files.map { it.relativePath }, measured.files.map { it.relativePath })
        assertNotNull(measured.tokens)
        assertNull(measured.document)
        assertTrue(notifications.isEmpty())
    }

    fun `test a failure of cfc is told, and the operation yields nothing`() {
        val spec = ContextSpec(ContextSource.Directory(sample.root), ContextFilters(ignorePatterns = listOf("[")))

        assertNull(await { service.preview(spec) })

        val notification = notifications.single()
        assertEquals(NotificationType.ERROR, notification.type)
        assertEquals("Invalid pattern", notification.title)
    }

    fun `test an executable that is no cfc is told, with the way to the settings`() {
        CfcSettings.getInstance().customBinaryPath = Path.of(sample.root.toString(), "no-such-cfc").toString()

        await { service.copyToClipboard(selection("src")).join() }

        assertEquals("what was on the clipboard before", clipboard())
        val notification = notifications.single()
        assertEquals("cfc cannot be run", notification.title)
        assertEquals(listOf("Configure…"), notification.actions.map { it.templateText })
    }

    fun `test an empty selection is told`() {
        await { service.copyToClipboard(ContextSpec(ContextSource.Selection(emptyList()), ContextFilters())).join() }

        assertEquals("Nothing to generate a context from", notifications.single().title)
    }
}
