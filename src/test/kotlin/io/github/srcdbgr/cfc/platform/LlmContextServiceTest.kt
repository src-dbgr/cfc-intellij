package io.github.srcdbgr.cfc.platform

import com.intellij.notification.Notification
import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationType
import com.intellij.notification.Notifications
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.PathManager
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.SystemInfo
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess
import com.intellij.testFramework.TestActionEvent
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.github.srcdbgr.cfc.CfcPlugin
import io.github.srcdbgr.cfc.client.model.CfcFilters
import io.github.srcdbgr.cfc.client.model.CfcFormat
import io.github.srcdbgr.cfc.client.model.CfcWarning
import io.github.srcdbgr.cfc.client.model.FileEntry
import io.github.srcdbgr.cfc.client.model.WarningKind
import io.github.srcdbgr.cfc.notification.CfcNotifier
import io.github.srcdbgr.cfc.notification.UserPrompts
import io.github.srcdbgr.cfc.presentation.Presentation
import io.github.srcdbgr.cfc.services.CfcService
import io.github.srcdbgr.cfc.services.ContextSource
import io.github.srcdbgr.cfc.services.ContextSpec
import io.github.srcdbgr.cfc.services.LlmContextService
import io.github.srcdbgr.cfc.settings.CfcProjectSettings
import io.github.srcdbgr.cfc.settings.CfcSettings
import io.github.srcdbgr.cfc.settings.ScopeMode
import io.github.srcdbgr.cfc.settings.ToolWindowSettings
import io.github.srcdbgr.cfc.testing.SampleProject
import io.github.srcdbgr.cfc.testing.TestCfc
import io.github.srcdbgr.cfc.testing.shown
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
 *
 * The sample project is a repository of its own (it has a `.git`), so that what lies above the
 * temporary directory of the machine has no say in which root a selection gets.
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
        sample = repository("cfc-service")
        project.messageBus.connect(testRootDisposable).subscribe(
            Notifications.TOPIC,
            object : Notifications {
                override fun notify(notification: Notification) {
                    if (notification.groupId == CfcPlugin.NOTIFICATION_GROUP) notifications += notification
                }
            },
        )
        CopyPasteManager.getInstance().setContents(StringSelection(BEFORE))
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

    private fun repository(prefix: String): SampleProject = SampleProject(temporaryDirectory(prefix)).apply {
        write(".git/HEAD", "ref: refs/heads/main\n")
    }

    private fun virtualFile(path: Path): VirtualFile = checkNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(path)) { path }

    private fun selection(vararg relativePaths: String, filters: CfcFilters = CfcFilters()) =
        ContextSpec(ContextSource.Selection(relativePaths.map { virtualFile(sample.root.resolve(it)) }), filters)

    private fun clipboard(): String = CopyPasteManager.getInstance().getContents<String>(DataFlavor.stringFlavor).orEmpty()

    private fun <T> await(operation: suspend () -> T): T = runBlocking { withTimeout(60.seconds) { operation() } }

    private fun copy(spec: ContextSpec) = await { service.copyToClipboard(spec).join() }

    fun `test the plugin finds the cfc that is bundled with it, beside its jar`() {
        if (System.getenv("CFC_TEST_BINARY") != null) return

        val binary = await { CfcService.getInstance().probe("") }

        assertTrue(binary.bundled)
        assertEquals(CfcService.getInstance().bundle.cfcVersion, binary.version.version)
        val plugin = PathManager.getJarForClass(CfcService::class.java)!!.parent.parent
        assertTrue("${binary.path} is not below $plugin", binary.path.startsWith(plugin.resolve("bin")))
    }

    // --- copy ------------------------------------------------------------------------------------

    fun `test copying a selection of a folder and a file puts their document on the clipboard and says what it holds`() {
        copy(selection("src", "README.md", "logo.png"))

        val document = clipboard()
        assertTrue(document, document.contains("fn main() {}"))
        assertTrue(document, document.contains("pub fn shout"))
        assertTrue(document, document.contains("# Sample"))
        assertFalse(document, document.contains("# Guide"))

        val notification = notifications.single()
        assertEquals(NotificationType.INFORMATION, notification.type)
        assertEquals("LLM context copied", notification.title)
        assertTrue(notification.content, notification.content.startsWith("3 files · "))
        assertTrue(notification.content, notification.content.contains(" tokens (cl100k_base)"))
        assertTrue(notification.content, notification.content.endsWith("<br>Skipped 1: logo.png (binary)"))
    }

    fun `test the document of one file is that file, not the listing of its repository`() {
        sample.grow(directories = 10, filesPerDirectory = 100, bytesPerFile = 8)

        copy(selection("README.md"))

        val document = clipboard()
        assertTrue(document, document.contains("# Sample"))
        assertTrue("${document.length} characters for a file of 9", document.length < 600)
        assertFalse(document.contains("f99.txt"))
    }

    fun `test the whole repository is copied with its tree, and without the data of the repository`() {
        copy(selection(""))

        val document = clipboard()
        assertTrue(document, document.contains("DIRECTORY TREE"))
        assertTrue(document, document.contains("fn main() {}"))
        assertFalse(document, document.contains("refs/heads"))
        assertFalse(document, document.contains(".git/"))
    }

    fun `test a folder below the root of a repository is copied without what the repository ignores`() {
        // The .gitignore of the sample names *.log and build/; "src" is what a project opened below the root would hold.
        sample.write("src/debug.log", "SECRET in a log\n")
        sample.write("src/build/out.txt", "build output\n")

        copy(selection("src"))

        val document = clipboard()
        assertTrue(document, document.contains("fn main() {}"))
        assertFalse(document, document.contains("SECRET in a log"))
        assertFalse(document, document.contains("build output"))
    }

    fun `test a selection that yields no file leaves the clipboard alone and says so`() {
        copy(selection("build"))

        assertEquals(BEFORE, clipboard())
        val notification = notifications.single()
        assertEquals(NotificationType.WARNING, notification.type)
        assertEquals("No file to embed", notification.title)
        // The essence first, then which folder: two short lines, with every cfc.
        assertEquals(
            "Everything selected is ignored or filtered out.<br>Ignored: ${Presentation.brief(shown("${sample.root.fileName}/build"), 28)}",
            notification.content,
        )
        assertTrue(notification.content, notification.content.endsWith("build"))
    }

    fun `test an ignored folder beside a folder with files is named among what was skipped, by a cfc that reports it`() {
        val reportsIgnored = await { CfcService.getInstance().probe(CfcSettings.getInstance().customBinaryPath) }.capabilities.directoriesInFiles

        copy(selection("src", "build"))

        assertTrue(clipboard().contains("fn main() {}"))
        assertFalse(clipboard().contains("ignored by .gitignore"))
        val content = notifications.single().content
        assertTrue(content, content.startsWith("2 files · "))
        // cfc 0.6.0 is not given the folder (its files are resolved beforehand), so it has nothing to say about it.
        assertEquals(content, reportsIgnored, content.endsWith("<br>Skipped 1: build (ignored)"))
    }

    fun `test a selection across two repositories is refused with the two, and nothing is run`() {
        val other = repository("cfc-other")
        val spec = ContextSpec(
            ContextSource.Selection(listOf(virtualFile(sample.root.resolve("README.md")), virtualFile(other.root.resolve("README.md")))),
            CfcFilters(),
        )

        copy(spec)

        assertEquals(BEFORE, clipboard())
        val notification = notifications.single()
        assertEquals("Selection spans several roots", notification.title)
        // The two roots, each by where it begins and what it ends with: the temporary directories are long.
        assertTrue(notification.content, notification.content.contains(sample.root.fileName.toString().takeLast(8)))
        assertTrue(notification.content, notification.content.contains(other.root.fileName.toString().takeLast(8)))
    }

    fun `test a document beyond the clipboard limit is not copied, and saving it instead is offered`() {
        CfcSettings.getInstance().maxClipboardBytes = 64

        copy(selection("src"))

        assertEquals(BEFORE, clipboard())
        val notification = notifications.single()
        assertEquals(NotificationType.WARNING, notification.type)
        assertEquals("Too large for the clipboard", notification.title)
        // The size of the document (an estimate) and the limit, in the units of the settings, and nothing else:
        // it has to fit a notification without being cut off.
        assertTrue(notification.content, Regex("About \\d+ B; the limit is 64 B\\.").matches(notification.content))
        assertEquals(listOf("Save to File Instead…", "Narrow in LLM Context", "Configure…"), notification.actions.map { it.templateText })
    }

    fun `test without a clipboard limit a document is copied`() {
        CfcSettings.getInstance().maxClipboardBytes = null

        copy(selection("src"))

        assertTrue(clipboard().contains("fn main() {}"))
    }

    fun `test a second run while one is under way is refused, and the first is not disturbed`() {
        val large = selection("")
        val small = selection("README.md")
        // A run takes its turn when it is asked for, so the second finds the first under way however fast that is.
        val first = service.copyToClipboard(large)
        val second = service.copyToClipboard(small)
        await { second.join() }
        assertEquals("Already generating a context", notifications.first().title)

        await { first.join() }
        assertTrue(clipboard().contains("fn main() {}"))
        assertEquals(listOf("Already generating a context", "LLM context copied"), notifications.map { it.title })

        // And when it is done, the next one has its turn.
        copy(selection("README.md"))
        assertEquals("LLM context copied", notifications.last().title)
    }

    // --- save ------------------------------------------------------------------------------------

    fun `test saving writes the document to the file, in the format of the filters`() {
        val output = temporaryDirectory("cfc-out").resolve("context.xml")

        await { service.saveToFile(selection("src", filters = CfcFilters(format = CfcFormat.XML)), output).join() }

        val document = Files.readString(output)
        assertTrue(document, document.contains("fn main() {}"))
        assertTrue(document, document.trimStart().startsWith("<"))
        val notification = notifications.single()
        // The name of the file is in the body: a long one would be cut off in a title.
        assertEquals("LLM context saved", notification.title)
        assertTrue(notification.content, notification.content.startsWith("context.xml · 2 files · "))
        assertTrue(notification.actions.map { it.templateText }.contains("Open"))
        assertNotNull("the IDE knows the new file", LocalFileSystem.getInstance().findFileByNioFile(output))
    }

    fun `test saving a selection that yields no file leaves an earlier document as it is`() {
        val output = temporaryDirectory("cfc-out").resolve("context.txt")
        Files.writeString(output, "the document of an earlier run")

        await { service.saveToFile(selection("build"), output).join() }

        assertEquals("the document of an earlier run", Files.readString(output))
        assertEquals("No file to embed", notifications.single().title)
    }

    // --- preview and count -----------------------------------------------------------------------

    fun `test a directory is previewed and measured as a whole, without what is always ignored`() {
        val spec = ContextSpec(ContextSource.Directory(sample.root), CfcFilters())

        val plan = checkNotNull(await { service.preview(spec) })
        val measured = checkNotNull(await { service.measure(spec) })

        assertEquals(listOf(".gitignore", "README.md", "docs/guide.md", "logo.png", "src/main.rs", "src/util/strings.rs"), plan.files.map { it.relativePath })
        assertEquals(plan.files.map { it.relativePath }, measured.files.map { it.relativePath })
        assertNotNull(measured.tokens)
        assertNull(measured.document)
        assertTrue(notifications.isEmpty())
    }

    fun `test a directory below the root of a repository is previewed with the ignore files of the repository`() {
        sample.write("src/debug.log", "ignored by the .gitignore of the root\n")
        val spec = ContextSpec(ContextSource.Directory(sample.root.resolve("src")), CfcFilters())

        val plan = checkNotNull(await { service.preview(spec) })

        // Either way the file the .gitignore of the root names is not listed; what differs is from where cfc is run.
        assertEquals(listOf("main.rs", "strings.rs"), plan.files.map { it.relativePath!!.substringAfterLast('/') })
        val readsAbove = await { CfcService.getInstance().probe(CfcSettings.getInstance().customBinaryPath) }.capabilities.ignoreFilesAbove
        assertEquals((if (readsAbove) sample.root.resolve("src") else sample.root).toString(), plan.root)
    }

    // --- failures --------------------------------------------------------------------------------

    fun `test a failure of cfc is told, and the operation yields nothing`() {
        val spec = ContextSpec(ContextSource.Directory(sample.root), CfcFilters(ignorePatterns = listOf("[")))

        assertNull(await { service.preview(spec) })

        val notification = notifications.single()
        assertEquals(NotificationType.ERROR, notification.type)
        assertEquals("Invalid pattern", notification.title)
    }

    fun `test an executable that is no cfc is told, with the way to the settings`() {
        CfcSettings.getInstance().customBinaryPath = sample.root.resolve("no-such-cfc").toString()

        copy(selection("src"))

        assertEquals(BEFORE, clipboard())
        val notification = notifications.single()
        assertEquals("cfc cannot be run", notification.title)
        assertEquals(listOf("Configure…"), notification.actions.map { it.templateText })
    }

    fun `test an empty selection is told`() {
        copy(ContextSpec(ContextSource.Selection(emptyList()), CfcFilters()))

        assertEquals("Nothing selected", notifications.single().title)
    }

    private companion object {
        const val BEFORE = "what was on the clipboard before"
    }

    // --- the wording of what cfc says about an empty run -----------------------------------------

    fun `test an ignore file above the root that hides everything is named, with what to do about it`() {
        val prompts = object : UserPrompts {
            override fun openSettings() = Unit
            override fun narrowInToolWindow(files: List<VirtualFile>?) = Unit
            override fun chooseSaveFile(format: CfcFormat): Path? = null
        }

        CfcNotifier(project, prompts).nothingToEmbed(emptyDirectories = emptyList(), ignoreFilesAbove = listOf("/home/me/.gitignore"))

        val notification = notifications.single()
        assertEquals("No file to embed", notification.title)
        assertEquals("Everything selected is ignored or filtered out.<br>Hidden by /home/me/.gitignore", notification.content)
    }

    fun `test a warning is worded by its kind, and one of an unknown kind as cfc worded it`() {
        fun warning(kind: String, path: String?) = CfcWarning(WarningKind.fromWireName(kind), kind, "as cfc said it", path)

        assertEquals("Everything is hidden by /repo/.gitignore.", Presentation.warning(warning("ignored_from_above", "/repo/.gitignore")))
        assertTrue(Presentation.warning(warning("output_in_project", "/p/out.txt")).contains("/p/out.txt"))
        assertEquals("as cfc said it", Presentation.warning(warning("something_new", "/p")))
        assertEquals("as cfc said it", Presentation.warning(warning("ignored_from_above", null)))
    }

    fun `test a shown path is read whichever separator it is written with`() {
        // cfc on Windows writes project\build, cfc elsewhere project/build: the name of the file is the same.
        assertEquals("logo.png", Presentation.fileName("project/assets/logo.png"))
        assertEquals("logo.png", Presentation.fileName("project\\assets\\logo.png"))
        assertEquals("logo.png", Presentation.fileName("logo.png"))
        assertEquals("…\\backend\\build", Presentation.brief("sample-service-ingestion-connector\\backend\\build", 28))

        val file = FileEntry("/work/p/src/main.rs", "src/main.rs", shown("p/src/main.rs"), 1, inDocument = true, skipped = null)
        assertEquals(shown("src/main.rs"), Presentation.pathFromRoot(file))
        assertEquals("what has no relative path is shown as cfc shows it", "p/\ufffd", Presentation.pathFromRoot(file.copy(relativePath = null, displayPath = "p/\ufffd")))
    }

    fun `test a size is said in the units the settings are typed in, everywhere`() {
        fun decimal(value: Double) = java.text.DecimalFormat("#,##0.##").format(value)

        assertEquals("0 B", Presentation.size(0))
        assertEquals("1023 B", Presentation.size(1023))
        assertEquals("1 KiB", Presentation.size(1024))
        assertEquals("${decimal(1.5)} KiB", Presentation.size(1536))
        // The default limit of the clipboard: 8M in the settings, 8 MiB wherever it is shown (not 8.39 MB).
        assertEquals("8 MiB", Presentation.size(CfcSettings.DEFAULT_MAX_CLIPBOARD_BYTES))
        assertEquals("32 MiB", Presentation.size(CfcService.MAX_DOCUMENT_BYTES))
        assertEquals("${decimal(12.38)} MiB", Presentation.size(12_981_322))
        assertEquals("3 GiB", Presentation.size(3L shl 30))
    }

    fun `test the notification of a document that is too large is short, with or without its size`() {
        val prompts = object : UserPrompts {
            override fun openSettings() = Unit
            override fun narrowInToolWindow(files: List<VirtualFile>?) = Unit
            override fun chooseSaveFile(format: CfcFormat): Path? = null
        }
        val notifier = CfcNotifier(project, prompts)

        notifier.tooLargeForClipboard(limit = 8L shl 20, estimated = 20L shl 20, CfcFormat.PLAIN, files = null) {}
        notifier.tooLargeForClipboard(limit = 8L shl 20, estimated = null, CfcFormat.PLAIN, files = null) {}
        notifier.tooLargeForClipboard(limit = null, estimated = null, CfcFormat.PLAIN, files = null) {}
        // An estimate just over the limit reads like the limit: then the limit alone is said.
        notifier.tooLargeForClipboard(limit = 8L shl 20, estimated = (8L shl 20) + 2000, CfcFormat.PLAIN, files = null) {}

        assertEquals(
            listOf("About 20 MiB; the limit is 8 MiB.", "More than the limit of 8 MiB.", "More than the clipboard limit.", "More than the limit of 8 MiB."),
            notifications.map { it.content },
        )
        assertTrue(notifications.all { it.title == "Too large for the clipboard" && it.content.length < 40 })
    }

    fun `test a size just below a unit is said in that unit, not as 1,024 of the one below`() {
        fun decimal(value: Double) = java.text.DecimalFormat("#,##0.##").format(value)

        assertEquals("1 MiB", Presentation.size((1L shl 20) - 1))
        assertEquals("1 GiB", Presentation.size((1L shl 30) - 1))
        assertEquals("1 KiB", Presentation.size(1024))
        assertEquals("1023 B", Presentation.size(1023))
        // What does not round up stays in its unit.
        assertEquals("${decimal(1023.99)} KiB", Presentation.size(1023L * 1024 + 1013))
        assertEquals("${decimal(1023.5)} MiB", Presentation.size((1023L shl 20) + (1L shl 19)))
    }

    fun `test narrowing hands the tool window the files of the request, or nothing if the tool window made it`() {
        val handed = mutableListOf<List<VirtualFile>?>()
        val prompts = object : UserPrompts {
            override fun openSettings() = Unit
            override fun narrowInToolWindow(files: List<VirtualFile>?) {
                handed += files
            }
            override fun chooseSaveFile(format: CfcFormat): Path? = null
        }
        val files = listOf(virtualFile(sample.root.resolve("README.md")))
        val notifier = CfcNotifier(project, prompts)
        notifier.tooLargeForClipboard(limit = 1, estimated = 9, CfcFormat.PLAIN, files) {}
        notifier.tooLargeForClipboard(limit = 1, estimated = 9, CfcFormat.PLAIN, files = null) {}

        ApplicationManager.getApplication().invokeAndWait {
            notifications.forEach { notification ->
                val narrow = notification.actions.single { it.templateText == "Narrow in LLM Context" }
                (narrow as NotificationAction).actionPerformed(TestActionEvent.createTestEvent(narrow, SimpleDataContext.getProjectContext(project)), notification)
            }
        }

        assertEquals(listOf(files, null), handed)
    }

    fun `test files that were handed to the tool window are those of a session, and are not remembered as a source`() {
        val settings = CfcProjectSettings.getInstance(project)
        try {
            settings.toolWindow = ToolWindowSettings(ScopeMode.GIVEN_FILES, "", CfcFilters(extensions = listOf("kt")))

            assertEquals(ToolWindowSettings(ScopeMode.PROJECT_VIEW_SELECTION, "", CfcFilters(extensions = listOf("kt"))), settings.toolWindow)
        } finally {
            settings.loadState(CfcProjectSettings.State())
        }
    }

    fun `test what a notification lists is a few names and a count, so that it stays two lines`() {
        val prompts = object : UserPrompts {
            override fun openSettings() = Unit
            override fun narrowInToolWindow(files: List<VirtualFile>?) = Unit
            override fun chooseSaveFile(format: CfcFormat): Path? = null
        }
        val notifier = CfcNotifier(project, prompts)

        notifier.nothingToEmbed(emptyDirectories = listOf("p/build", "p/target", "p/node_modules", "p/dist"), ignoreFilesAbove = emptyList())
        notifier.severalRoots(listOf("/a/one", "/a/two", "/a/three").map(Path::of))

        assertEquals(
            listOf(
                "Everything selected is ignored or filtered out.<br>Ignored: p/build, p/target, +2 more",
                "Select from one repository or project: ${Path.of("/a/one")}, ${Path.of("/a/two")}, +1 more",
            ),
            notifications.map { it.content },
        )
    }

    fun `test long paths are shortened in the middle, so that a body with two of them stays two lines`() {
        val prompts = object : UserPrompts {
            override fun openSettings() = Unit
            override fun narrowInToolWindow(files: List<VirtualFile>?) = Unit
            override fun chooseSaveFile(format: CfcFormat): Path? = null
        }
        val notifier = CfcNotifier(project, prompts)
        val deep = "/Users/somebody/development/customers/acme/sample-service-ingestion-connector"

        notifier.severalRoots(listOf("$deep/backend-services", "$deep/frontend-application", "$deep/docs").map(Path::of))
        notifier.nothingToEmbed(listOf("sample-service-ingestion-connector/backend-services/build/generated-sources", "connector/target"), emptyList())
        notifier.nothingToEmbed(emptyList(), listOf("$deep/.gitignore"))

        // Some 55 characters make a line of a notification.
        notifications.forEach { notification ->
            val lines = notification.content.split("<br>")
            assertTrue(notification.content, lines.sumOf { (it.length + 54) / 55 } <= 3 && lines.all { it.length <= 110 })
        }
        // Where a path begins and what it ends with can still be read.
        val roots = notifications[0].content
        assertTrue(roots, roots.contains("…") && roots.contains("backend-services") && roots.contains("frontend-application") && roots.endsWith("+1 more"))
        assertTrue(notifications[1].content, notifications[1].content.contains("generated-sources") && notifications[1].content.contains("connector/target"))
        assertTrue(notifications[2].content, notifications[2].content.endsWith(".gitignore"))
        // A short name is left as it is; a path keeps its beginning and whole names of its end; a long name its two ends.
        assertEquals("p/build", Presentation.brief("p/build", 28))
        assertEquals("/…/backend-services", Presentation.brief("$deep/backend-services", 28))
        assertEquals("~/…/acme/connector/target", Presentation.brief("~/development/customers/acme/connector/target", 28))
        assertEquals("C:\\…\\project\\target", Presentation.brief("C:\\Users\\somebody\\development\\project\\target", 28))
        assertEquals("sample-service…ion-connector", Presentation.brief("sample-service-ingestion-and-normalisation-connector", 28))
    }

    fun `test a path below the home directory is said the way the system writes it`() {
        val home = System.getProperty("user.home")

        val ignoreFile = Path.of(home, "dev", "repo", ".gitignore").toString()

        // On Windows a path is not written from ~ (neither by the system nor by the IDE): it is shown as it is.
        val expected = if (SystemInfo.isWindows) ignoreFile else "~/dev/repo/.gitignore"
        assertEquals(expected, Presentation.path(ignoreFile))
        assertEquals(
            "Everything is hidden by $expected.",
            Presentation.warning(CfcWarning(WarningKind.IGNORED_FROM_ABOVE, "ignored_from_above", "m", ignoreFile)),
        )
    }
}
