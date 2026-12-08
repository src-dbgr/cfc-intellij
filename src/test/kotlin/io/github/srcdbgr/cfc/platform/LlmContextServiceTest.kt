package io.github.srcdbgr.cfc.platform

import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.notification.Notification
import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationType
import com.intellij.notification.Notifications
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.PathManager
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.TestDialog
import com.intellij.openapi.ui.TestDialogManager
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.SystemInfo
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess
import com.intellij.testFramework.LightVirtualFile
import com.intellij.testFramework.TestActionEvent
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.UIUtil
import io.github.srcdbgr.cfc.CfcPlugin
import io.github.srcdbgr.cfc.client.model.BinaryProblem
import io.github.srcdbgr.cfc.client.model.CfcCapabilities
import io.github.srcdbgr.cfc.client.model.CfcBinaryException
import io.github.srcdbgr.cfc.client.model.CfcError
import io.github.srcdbgr.cfc.client.model.CfcErrorKind
import io.github.srcdbgr.cfc.client.model.CfcFailedException
import io.github.srcdbgr.cfc.client.model.CfcFilters
import io.github.srcdbgr.cfc.client.model.CfcFormat
import io.github.srcdbgr.cfc.client.model.CfcWarning
import io.github.srcdbgr.cfc.client.model.ChangedFiles
import io.github.srcdbgr.cfc.client.model.FileEntry
import io.github.srcdbgr.cfc.client.model.Skipped
import io.github.srcdbgr.cfc.client.model.ConcatResult
import io.github.srcdbgr.cfc.client.model.SkipReason
import io.github.srcdbgr.cfc.client.model.TokenCount
import io.github.srcdbgr.cfc.client.model.VersionInfo
import io.github.srcdbgr.cfc.client.model.WarningKind
import io.github.srcdbgr.cfc.notification.CfcNotifier
import io.github.srcdbgr.cfc.notification.UserPrompts
import io.github.srcdbgr.cfc.presentation.Presentation
import io.github.srcdbgr.cfc.services.CfcService
import io.github.srcdbgr.cfc.services.ContextRequestResolver
import io.github.srcdbgr.cfc.services.ContextSource
import io.github.srcdbgr.cfc.services.ContextSpec
import io.github.srcdbgr.cfc.services.LlmContextService
import io.github.srcdbgr.cfc.services.RequestResolution
import io.github.srcdbgr.cfc.settings.CfcProjectSettings
import io.github.srcdbgr.cfc.settings.CfcSettings
import io.github.srcdbgr.cfc.settings.ScopeMode
import io.github.srcdbgr.cfc.settings.ToolWindowSettings
import io.github.srcdbgr.cfc.settings.ui.CfcConfigurable
import io.github.srcdbgr.cfc.testing.Fixtures
import io.github.srcdbgr.cfc.testing.Git
import io.github.srcdbgr.cfc.testing.IdeTestCase
import io.github.srcdbgr.cfc.testing.SampleProject
import io.github.srcdbgr.cfc.testing.TestCfc
import io.github.srcdbgr.cfc.testing.shown
import io.github.srcdbgr.cfc.ui.IdeUserPrompts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration.Companion.seconds
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue

/**
 * The operations of the plugin from end to end inside the IDE: a selection of virtual files, the
 * real cfc, the clipboard, the notifications.
 *
 * The sample project is a repository of its own (it has a `.git`), so that what lies above the
 * temporary directory of the machine has no say in which root a selection gets.
 */
class LlmContextServiceTest : IdeTestCase() {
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

    // --- the changed files -----------------------------------------------------------------------

    /** A repository of git's own making, with one commit: what cfc asks git about. */
    private fun committed(prefix: String): SampleProject {
        assumeTrue("the cfc under test cannot tell changed files", capabilities().changed)
        Git.assumeInstalled()
        return SampleProject(temporaryDirectory(prefix)).also { Git.commitAll(it.root) }
    }

    private fun capabilities() = await { CfcService.getInstance().client.capabilities() }

    private fun changesAt(project: SampleProject, relativePath: String, changes: ChangedFiles = ChangedFiles()) =
        ContextSpec(ContextSource.Selection(listOf(virtualFile(project.root.resolve(relativePath)))), CfcFilters(), changes = changes)

    fun `test copying the changed files copies what has changed in the repository of the file it was asked at, not that file`() {
        val repository = committed("cfc-changed")
        repository.write("src/main.rs", "fn main() { println!(\"changed\"); }\n")
        repository.write("docs/new.md", "# New\n")

        copy(changesAt(repository, "README.md"))

        val document = clipboard()
        assertTrue(document, document.contains("println!(\"changed\")"))
        assertTrue(document, document.contains("# New"))
        assertFalse("the file the action was called at has not changed", document.contains("# Sample"))
        assertFalse(document, document.contains("diff --git"))
        // What was copied is not what was selected, so the notification says what it was: of which root, since when.
        val notification = notifications.single()
        assertEquals("Changed files copied", notification.title)
        assertTrue(notification.content, notification.content.startsWith("Changes in ${Presentation.brief(repository.root.fileName.toString(), 28)} since the last commit<br>2 files · "))
    }

    fun `test the notification of the changes since a branch names the branch`() {
        val repository = committed("cfc-changed")
        repository.write("docs/new.md", "# New\n")

        copy(changesAt(repository, "README.md", ChangedFiles(since = "main")))

        assertTrue(notifications.single().content, notifications.single().content.contains(" since main<br>1 file · "))
    }

    fun `test the changed files are copied with their diff where that is asked for, and a deleted file is named`() {
        val repository = committed("cfc-changed")
        repository.write("src/main.rs", "fn main() { println!(\"changed\"); }\n")
        Files.delete(repository.root.resolve("docs/guide.md"))

        copy(changesAt(repository, "src", ChangedFiles(diff = true)))

        val document = clipboard()
        assertTrue(document, document.contains("+fn main() { println!(\"changed\"); }"))
        assertTrue(document, document.contains("-# Guide"))
        // A deleted file was not skipped: there was nothing to embed. It is named as what it is.
        assertTrue(notifications.single().content, notifications.single().content.endsWith("<br>Deleted 1: guide.md"))
        assertFalse(notifications.single().content, notifications.single().content.contains("Skipped"))
    }

    fun `test where nothing has changed the clipboard is left alone, and the notification says since when`() {
        val repository = committed("cfc-changed")

        copy(changesAt(repository, "README.md"))
        copy(changesAt(repository, "README.md", ChangedFiles(since = "main")))

        assertEquals(BEFORE, clipboard())
        assertEquals(listOf("No changed files", "No changed files"), notifications.map { it.title })
        assertEquals(listOf("Nothing here differs from the last commit.", "Nothing here has changed since main."), notifications.map { it.content })
        assertTrue(notifications.all { it.type == NotificationType.WARNING })
    }

    fun `test a branch that is none, and a folder in no repository, are told as what they are`() {
        val repository = committed("cfc-changed")
        val plain = SampleProject(temporaryDirectory("cfc-plain"))

        copy(changesAt(repository, "README.md", ChangedFiles(since = "no-such-branch")))
        copy(changesAt(plain, "README.md"))

        assertEquals(BEFORE, clipboard())
        assertEquals(listOf("No such branch, tag or commit", "Git cannot tell what changed"), notifications.map { it.title })
        assertTrue(notifications[0].content, notifications[0].content.contains("no-such-branch"))
        assertTrue(notifications.all { it.type == NotificationType.ERROR })
    }

    fun `test the numbers of a notification are those of all files, also where the result holds the names of a few`() {
        fun skipped(name: String, reason: SkipReason) =
            FileEntry("/p/$name", name, shown("p/$name"), null, inDocument = false, Skipped(reason, reason.wireName!!))
        // A run whose result holds two of its files: 900 deleted ones, 50 that a budget left out, 3 skipped otherwise.
        val result = ConcatResult(
            root = "/p", format = "plain", output = null, bytes = 10, tokens = null, embeddedCount = 4, skippedCount = 953,
            files = listOf(skipped("old.md", SkipReason.DELETED), skipped("logo.png", SkipReason.BINARY)),
            warnings = emptyList(), document = null, tokenBudget = 100_000, overBudgetCount = 50, deletedCount = 900,
        )

        CfcNotifier(project, project.getService(UserPrompts::class.java)).copied(result, ChangedFiles())

        val lines = notifications.single().content.split("<br>")
        assertEquals("50 files left out to fit 100k tokens", lines[2])
        assertEquals("Deleted 900: old.md, +899 more", lines[3])
        // What a budget left out and what was deleted are not skipped a second time.
        assertEquals("Skipped 3: logo.png (binary), +2 more", lines[4])
    }

    // --- text that somebody else wrote, in a notification, which is HTML -------------------------

    private val hostile = listOf("<html><img src=x>", "a</b><a href=\"#x\">.md", "invoice\u202Efdp.exe", "first line\nsecond line")

    /** Nothing of a text that was filled in is markup or out of sight: the only tags are the line breaks of the notifier itself. */
    private fun assertNoMarkupFrom(content: String) {
        val without = content.replace("<br>", "")
        assertFalse(content, '<' in without || '>' in without || '"' in without)
        assertFalse(content, content.any { it == '\n' || it == '\u202E' })
    }

    /**
     * A file of that name in [directory], as far as there can be one: no name of a file holds a `/`, and
     * on Windows none holds `<`, `>`, `"` or a line end either. (A path of such a name is refused there
     * before it is one, so no notification is ever asked to show it.)
     */
    private fun fileNamed(directory: String, name: String): Path {
        val inNoName = if (SystemInfo.isWindows) "/\u0000<>\"\n" else "/\u0000"
        return Path.of(directory).resolve(name.map { if (it in inNoName) '_' else it }.joinToString(""))
    }

    fun `test the names and words of somebody else are text in every notification`() {
        val notifier = CfcNotifier(project, project.getService(UserPrompts::class.java))
        fun skipped(name: String) = FileEntry("/p/$name", name, shown("p/$name"), null, inDocument = false, Skipped(SkipReason.OTHER, name))

        hostile.forEach { text ->
            val result = ConcatResult(
                root = "/work/$text", format = "plain", output = null, bytes = 10, tokens = TokenCount(text, 7), embeddedCount = 1, skippedCount = 2,
                files = listOf(skipped(text), FileEntry("/p/$text", text, text, null, inDocument = false, Skipped(SkipReason.DELETED, "deleted"))),
                warnings = listOf(CfcWarning(WarningKind.OTHER, "new", message = text, path = null), CfcWarning(WarningKind.OUTPUT_IN_PROJECT, "output_in_project", "m", "/p/$text")),
                document = null, deletedCount = 1,
            )
            notifier.copied(result)
            notifier.copied(result, ChangedFiles(since = text))
            notifier.saved(result, fileNamed("/out", text))
            notifier.nothingToEmbed(emptyDirectories = listOf("p/$text"), ignoreFilesAbove = emptyList())
            notifier.nothingToEmbed(emptyDirectories = emptyList(), ignoreFilesAbove = listOf("/home/$text/.gitignore"))
            notifier.nothingToEmbed(emptyList(), emptyList(), changed = ChangedFiles(since = text))
            notifier.severalRoots(listOf(fileNamed("/a", text), Path.of("/b")))
            notifier.failed(CfcFailedException(CfcError(CfcErrorKind.GIT, "git", message = text), exitCode = 1))
            notifier.failed(CfcFailedException(CfcError(CfcErrorKind.USAGE, "usage", message = text), exitCode = 2))
            notifier.failed(CfcBinaryException(BinaryProblem.NotRunnable("/opt/$text", detail = text)))
            // The version is what a program said of itself, and that program is whatever the settings name.
            notifier.untrustedUnsupported(text)
        }

        assertEquals(hostile.size * 11, notifications.size)
        notifications.forEach { assertNoMarkupFrom(it.content) }
        // And what was there is still said: escaped, and in view.
        assertTrue(notifications.first().content, notifications.first().content.contains("&lt;html&gt;&lt;img src=x&gt;"))
        assertTrue(notifications.any { it.content.contains("invoice\\u202Efdp.exe") })
        assertTrue(notifications.any { it.content.contains("first line\\nsecond line") })
    }

    // --- a budget of tokens ----------------------------------------------------------------------

    private fun withBudget(tokens: Long) {
        assumeTrue("the cfc under test keeps no budget of tokens", capabilities().tokenBudget)
        CfcSettings.getInstance().tokenBudget = tokens
        sample.write("large.txt", "one word after another ".repeat(2000))
    }

    fun `test with a budget a copy holds the files that fit, and says how many were left out`() {
        withBudget(400)

        copy(selection(""))

        val document = clipboard()
        assertTrue(document, document.contains("fn main() {}"))
        assertFalse(document.contains("one word after another"))
        val lines = notifications.single().content.split("<br>")
        assertEquals("1 file left out to fit 400 tokens", lines[1])
        // What was skipped for another reason is still named, and counted apart.
        assertEquals("Skipped 1: logo.png (binary)", lines[2])
        // Which file it was, the preview of the tool window lists: the notification leads there.
        assertEquals(listOf("Narrow in LLM Context"), notifications.single().actions.map { it.templateText })
    }

    fun `test the budget holds for a save and for the tool window, which lists what was left out`() {
        withBudget(400)
        val output = temporaryDirectory("cfc-out").resolve("context.txt")
        val spec = ContextSpec(ContextSource.Directory(sample.root), CfcFilters(), fromToolWindow = true)

        await { service.saveToFile(spec, output).join() }
        val plan = checkNotNull(await { service.preview(spec) })
        val measured = checkNotNull(await { service.measure(spec) })

        assertFalse(Files.readString(output).contains("one word after another"))
        assertTrue(notifications.single().content, notifications.single().content.contains("<br>1 file left out to fit 400 tokens"))
        listOf(plan.files, measured.files).forEach { files ->
            assertEquals(listOf("large.txt"), files.filter { it.skipped?.reason == SkipReason.OVER_BUDGET }.map { it.relativePath })
        }
        assertEquals(400L, plan.tokenBudget)
        assertTrue(measured.tokens!!.count <= 400)
    }

    fun `test a budget the document does not fit without a file is told in numbers, with the way to the settings`() {
        withBudget(5)

        copy(selection(""))

        assertEquals(BEFORE, clipboard())
        val notification = notifications.single()
        assertEquals("The token budget is too small", notification.title)
        assertTrue(notification.content, Regex("The document takes \\d+ tokens before its first file .*; the budget is 5\\. .*").matches(notification.content))
        assertEquals(listOf("Configure…"), notification.actions.map { it.templateText })
    }

    fun `test where not one file fits the budget nothing is copied, and the budget is named`() {
        withBudget(200)

        copy(selection("large.txt", filters = CfcFilters(includeTree = false)))

        assertEquals(BEFORE, clipboard())
        val notification = notifications.single()
        assertEquals("No file fits the token budget", notification.title)
        assertEquals("Not one file fits into 200 tokens.", notification.content)
        assertEquals(listOf("Configure…"), notification.actions.map { it.templateText })
    }

    fun `test without a budget nothing is left out and nothing is said of one`() {
        sample.write("large.txt", "one word after another ".repeat(2000))

        copy(selection(""))

        assertTrue(clipboard().contains("one word after another"))
        assertFalse(notifications.single().content, notifications.single().content.contains("left out"))
        assertEquals(emptyList<String>(), notifications.single().actions.map { it.templateText })
    }

    // --- a cfc of the user's own that is older than 0.8.0 ----------------------------------------

    /**
     * A cfc that says of itself what one before 0.8.0 says (no `changed`, no `token_budget`) and
     * is the cfc under test for everything else: a script, so on Unix only.
     */
    private fun olderCfc(): Path {
        assumeFalse("a script stands in for the older cfc", SystemInfo.isWindows)
        val script = temporaryDirectory("cfc-older").resolve("cfc")
        val version = Fixtures.text("changes-version.json").replace(",\"changed\",\"token_budget\"", "")
        Files.writeString(script, "#!/bin/sh\nif [ \"$1\" = version ]; then cat <<'END'\n$version\nEND\nelse exec '${TestCfc.executable()}' \"$@\"; fi\n")
        check(script.toFile().setExecutable(true))
        CfcSettings.getInstance().customBinaryPath = script.toString()
        return script
    }

    /**
     * A cfc that says of itself that it can keep a run to its project, writes down what it is asked
     * for, and is the cfc under test for everything else (which is not told what it does not know).
     *
     * @return the file it writes the arguments of every run to, a line each
     */
    private fun cfcThatKeepsToProject(can: Boolean = true): Path {
        assumeFalse("a script stands in for that cfc", SystemInfo.isWindows)
        val directory = temporaryDirectory("cfc-keeps")
        val log = directory.resolve("runs.log")
        val version = Fixtures.text("changes-version.json").let { if (can) it.replace("\"token_budget\"", "\"token_budget\",\"keep_to_project\"") else it }
        Files.writeString(
            directory.resolve("cfc"),
            "#!/bin/sh\nif [ \"$1\" = version ]; then cat <<'END'\n$version\nEND\nexit 0; fi\n" +
                "printf '%s\\n' \"$*\" >> '$log'\n" +
                "for a do shift; [ \"\$a\" = --keep-to-project ] || set -- \"$@\" \"\$a\"; done\n" +
                "exec '${TestCfc.executable()}' \"$@\"\n",
        )
        check(directory.resolve("cfc").toFile().setExecutable(true))
        CfcSettings.getInstance().customBinaryPath = directory.resolve("cfc").toString()
        return log
    }

    /** A copy, a save, a preview and a count, of a selection and of a directory. */
    private fun everyKindOfRun() {
        val directory = ContextSpec(ContextSource.Directory(sample.root), CfcFilters(), fromToolWindow = true)
        copy(selection("src", "README.md"))
        await { service.saveToFile(selection("src"), temporaryDirectory("cfc-out").resolve("context.txt")).join() }
        checkNotNull(await { service.preview(directory) })
        checkNotNull(await { service.measure(directory) })
    }

    fun `test in a project that is not trusted every run keeps to the project, with a cfc that can be told so`() {
        val log = cfcThatKeepsToProject()
        untrusted()

        everyKindOfRun()

        val runs = Files.readAllLines(log)
        assertTrue(runs.toString(), runs.size >= 4)
        assertEquals(setOf("concat", "plan"), runs.map { it.substringBefore(' ') }.toSet())
        runs.forEach { assertTrue(it, " --keep-to-project " in it) }
        // The root of such a run is the one of any other: cfc applies the ignore files above it all the same.
        Files.delete(log)
        checkNotNull(await { service.preview(ContextSpec(ContextSource.Directory(sample.root.resolve("src")), CfcFilters(), fromToolWindow = true)) })
        assertTrue(Files.readAllLines(log).single(), Files.readAllLines(log).single().endsWith(" --keep-to-project -- ${sample.root.resolve("src")}"))
        // The runs are made all the same: a project that is not trusted is still read.
        assertTrue(clipboard().contains("fn main() {}"))
    }

    fun `test in a project that is not trusted a link that leads out of the project is not read, by the cfc under test`() {
        assumeTrue("the cfc under test cannot be told to keep to its project", capabilities().keepToProject)
        assumeFalse("links are made as on Unix", SystemInfo.isWindows)
        val secret = Files.writeString(temporaryDirectory("cfc-outside").resolve("secret.txt"), "not of the project\n")
        Files.createSymbolicLink(sample.root.resolve("src/notes.txt"), secret)
        // Trusted, cfc reads the link like any file: that is what the option is asked for.
        copy(selection("src"))
        assertTrue(clipboard(), clipboard().contains("not of the project"))
        notifications.clear()
        untrusted()

        copy(selection("src"))

        assertTrue(clipboard(), clipboard().contains("fn main() {}"))
        assertFalse("the link was followed out of the project", clipboard().contains("not of the project"))
        // Named among what was skipped, with its reason (shortened in its middle, as a notification is small).
        assertTrue(notifications.single().content, Regex(".*<br>Skipped 1: notes\\.txt \\(lin.* the project\\)").matches(notifications.single().content))
        // And the tool window says the same of it before anything is copied.
        val plan = checkNotNull(await { service.preview(ContextSpec(ContextSource.Directory(sample.root.resolve("src")), CfcFilters(), fromToolWindow = true)) })
        assertEquals(SkipReason.LINK_OUT_OF_PROJECT, plan.files.single { it.relativePath == "notes.txt" }.skipped?.reason)
        assertEquals("the root is the folder that was chosen", sample.root.resolve("src").toString(), plan.root)
    }

    /** What a cfc of [version] says of itself that can keep a run to its project, or cannot. */
    private fun cfc(can: Boolean, version: String = "0.9.0") = VersionInfo(
        1, version, emptySet(), emptySet(), emptySet(),
        CfcCapabilities.REQUIRED + CfcCapabilities.IGNORE_FILES_ABOVE + CfcCapabilities.CHANGED + listOfNotNull(CfcCapabilities.KEEP_TO_PROJECT.takeIf { can }),
    )

    private val nothing get() = ContextSpec(ContextSource.Selection(emptyList()), CfcFilters())

    /**
     * The decision itself, where it is made: the resolver is told what the cfc says of itself, and
     * no script has to stand in for one, so this runs on Windows as well. (The tests of this class
     * need the cfc under test to be there all the same: `setUp` asks for it. What becomes of the
     * request, the tests of the generator and of the arguments say, which run everywhere too.)
     */
    fun `test a request keeps to its project if the project is not trusted and the cfc can be told so, and in no other case`() {
        fun keeps(can: Boolean): Boolean {
            val resolver = ContextRequestResolver(project, cfc = { cfc(can) })
            val ofSelection = await { resolver.resolve(selection("src", "README.md")) } as RequestResolution.Resolved
            val ofDirectory = await { resolver.resolve(ContextSpec(ContextSource.Directory(sample.root.resolve("src")), CfcFilters())) } as RequestResolution.Resolved
            // The root is the one of any other request: the repository of the selection, the folder that was named.
            assertEquals(sample.root, ofSelection.request.scope.root)
            assertEquals(sample.root.resolve("src"), ofDirectory.request.scope.root)
            assertEquals(ofSelection.request.keepToProject, ofDirectory.request.keepToProject)
            // And a selection of nothing is answered as one, as ever.
            assertEquals(RequestResolution.NothingSelected, await { resolver.resolve(nothing) })
            return ofSelection.request.keepToProject
        }

        assertFalse("trusted, with a cfc that can", keeps(can = true))
        assertFalse("trusted, with a cfc that cannot", keeps(can = false))
        untrusted()
        assertTrue("not trusted, with a cfc that can", keeps(can = true))
    }

    /**
     * There is no request that could be run, whatever was asked for; told to the resolver like
     * the test above. The changed files are asked for here as well: `LlmContextService` refuses
     * them in such a project before it resolves anything (git is not run there), so no user sees
     * this answer for them, but the resolver is to give no request there whoever asks it.
     */
    fun `test in a project that is not trusted a cfc that cannot keep to its project is given no request, whatever is asked for`() {
        val resolver = ContextRequestResolver(project, cfc = { cfc(can = false, version = "0.8.0") })
        val asked = listOf(
            selection("src", "README.md"),
            ContextSpec(ContextSource.Directory(sample.root.resolve("src")), CfcFilters()),
            ContextSpec(ContextSource.Directory(sample.root), CfcFilters(), fromToolWindow = true),
            changesAt(sample, "README.md"),
            changesAt(sample, "README.md", ChangedFiles(since = "main")),
            // Decided before the selection is looked at: nothing of the project is read for the answer.
            nothing,
        )
        // Trusted, that cfc is given its requests as ever.
        asked.forEach { assertFalse(await { resolver.resolve(it) } is RequestResolution.CannotKeepToProject) }
        untrusted()

        asked.forEach { assertEquals(RequestResolution.CannotKeepToProject("0.8.0"), await { resolver.resolve(it) }) }
    }

    /** The one text, and what it offers: the notifier is told what the resolver answers. */
    fun `test a run that was refused for a cfc that cannot keep to the project says which cfc, what it takes, and what to do`() {
        val asked = mutableListOf<String>()
        var canTrust = true
        val prompts = object : UserPrompts {
            override fun openSettings() { asked += "settings" }
            override fun narrowInToolWindow(files: List<VirtualFile>?) = Unit
            override fun canManageTrust() = canTrust
            override fun manageTrust() { asked += "trust" }
            override fun chooseSaveFile(format: CfcFormat): Path? = null
        }

        CfcNotifier(project, prompts).untrustedUnsupported("0.8.0")

        val notification = notifications.single()
        assertEquals(NotificationType.WARNING, notification.type)
        assertEquals("This project is not trusted", notification.title)
        assertEquals("Not run: cfc 0.8.0 follows links out of it. Use cfc 0.9.0 or newer.", notification.content)
        assertEquals(listOf("Configure…", "Trust Project…"), notification.actions.map { it.templateText })
        await {
            withContext(Dispatchers.EDT) {
                notification.actions.forEach { (it as NotificationAction).actionPerformed(TestActionEvent.createTestEvent(it, SimpleDataContext.getProjectContext(project)), notification) }
            }
        }
        assertEquals(listOf("settings", "trust"), asked)
        assertTrue("the notification stays after its action", notification.isExpired)
        // The version the message asks for is the one the ability came with: said in one place.
        assertEquals("0.9.0", CfcCapabilities.KEEP_TO_PROJECT_VERSION)
        // A version is as long as a program makes it: it is shortened like a name.
        notifications.clear()
        CfcNotifier(project, prompts).untrustedUnsupported("9".repeat(500))
        assertTrue(notifications.single().content, notifications.single().content.length < 120)
        // In an IDE that has no way to ask for the trust, the notification offers the settings only.
        notifications.clear()
        canTrust = false
        CfcNotifier(project, prompts).untrustedUnsupported("0.8.0")
        assertEquals(listOf("Configure…"), notifications.single().actions.map { it.templateText })
    }

    /** Runs [test] with [stand] in the place of the action of the IDE that asks for the trust. */
    private fun withTrustAction(stand: AnAction, test: () -> Unit) {
        val actions = ActionManager.getInstance()
        val original = checkNotNull(actions.getAction(IdeUserPrompts.TRUST_ACTION))
        actions.replaceAction(IdeUserPrompts.TRUST_ACTION, stand)
        try {
            test()
        } finally {
            actions.replaceAction(IdeUserPrompts.TRUST_ACTION, original)
        }
    }

    private fun manageTrust() = await { withContext(Dispatchers.EDT) { project.getService(UserPrompts::class.java).manageTrust() } }

    fun `test the IDE under test has the action that asks for the trust, and it is there for a project that is not trusted only`() {
        val prompts = project.getService(UserPrompts::class.java)
        val action = checkNotNull(ActionManager.getInstance().getAction(IdeUserPrompts.TRUST_ACTION))
        fun offered() = ApplicationManager.getApplication().runReadAction<Boolean> {
            TestActionEvent.createTestEvent(action, SimpleDataContext.getProjectContext(project)).also(action::update).presentation.isEnabledAndVisible
        }

        assertTrue(prompts.canManageTrust())
        assertFalse("trusted: there is nothing to ask", offered())
        untrusted()
        assertTrue(offered())
    }

    fun `test asking for the trust runs the action of the IDE for this project, whatever has the focus`() {
        val updatedFor = CopyOnWriteArrayList<Project?>()
        val performedFor = CopyOnWriteArrayList<Project?>()
        val stand = object : AnAction() {
            override fun getActionUpdateThread() = ActionUpdateThread.EDT
            override fun update(e: AnActionEvent) { updatedFor += e.project }
            override fun actionPerformed(e: AnActionEvent) { performedFor += e.getData(CommonDataKeys.PROJECT) }
        }

        withTrustAction(stand) { manageTrust() }

        assertEquals(listOf(project), performedFor.toList())
        assertTrue(updatedFor.toString(), updatedFor.isNotEmpty() && updatedFor.all { it === project })
    }

    fun `test asking for the trust has the IDE ask, and the project is trusted if the user says so`() {
        untrusted()
        val questions = CopyOnWriteArrayList<String>()
        TestDialogManager.setTestDialog(TestDialog { question -> Messages.YES.also { questions += question } }, testRootDisposable)

        manageTrust()

        assertEquals(questions.toString(), 1, questions.size)
        assertTrue(TrustedProjects.isProjectTrusted(project))
    }

    fun `test an action of the IDE that is not there for the project is not run, and nothing fails`() {
        val performed = CopyOnWriteArrayList<Unit>()
        val stand = object : AnAction() {
            override fun getActionUpdateThread() = ActionUpdateThread.EDT
            override fun update(e: AnActionEvent) { e.presentation.isEnabled = false }
            override fun actionPerformed(e: AnActionEvent) { performed += Unit }
        }
        untrusted()

        withTrustAction(stand) { manageTrust() }

        assertTrue(performed.isEmpty())
        assertFalse(TrustedProjects.isProjectTrusted(project))
    }

    fun `test in a trusted project no run is told to keep to it`() {
        val log = cfcThatKeepsToProject()

        everyKindOfRun()

        val runs = Files.readAllLines(log)
        assertTrue(runs.toString(), runs.size >= 4)
        assertFalse(runs.toString(), runs.any { "--keep-to-project" in it })
    }

    fun `test in a project that is not trusted a cfc that cannot keep to its project is not run, whatever is asked for, and says why`() {
        val log = cfcThatKeepsToProject(can = false)
        val directory = ContextSpec(ContextSource.Directory(sample.root), CfcFilters(), fromToolWindow = true)
        val saved = temporaryDirectory("cfc-out").resolve("context.txt")
        // A link out of the project, as such a project may hold one: what that cfc would read.
        val secret = Files.writeString(temporaryDirectory("cfc-outside").resolve("secret.txt"), "not of the project\n")
        Files.createSymbolicLink(sample.root.resolve("src/notes.txt"), secret)
        untrusted()

        copy(selection("src", "README.md"))
        await { service.saveToFile(selection("src"), saved).join() }
        assertNull(await { service.preview(directory) })
        assertNull(await { service.measure(directory) })
        copy(directory)
        copy(nothing)

        assertFalse("cfc was run on the project", Files.exists(log))
        assertEquals(BEFORE, clipboard())
        assertFalse("a document was written", Files.exists(saved))
        assertEquals(6, notifications.size)
        notifications.forEach { notification ->
            assertEquals(NotificationType.WARNING, notification.type)
            assertEquals("This project is not trusted", notification.title)
            assertEquals("Not run: cfc 0.8.0 follows links out of it. Use cfc 0.9.0 or newer.", notification.content)
            assertEquals(listOf("Configure…", "Trust Project…"), notification.actions.map { it.templateText })
        }
    }

    fun `test in a trusted project a cfc that cannot keep to its project is run as ever, and is not told to`() {
        val log = cfcThatKeepsToProject(can = false)

        everyKindOfRun()

        val runs = Files.readAllLines(log)
        assertTrue(runs.toString(), runs.size >= 4)
        assertFalse("it would refuse an option it does not know", runs.any { "--keep-to-project" in it })
        assertTrue(clipboard().contains("fn main() {}"))
        assertTrue(notifications.toString(), notifications.none { it.type == NotificationType.WARNING })
    }

    private fun changedActions() = listOf("io.github.srcdbgr.cfc.CopyChangedAsLlmContext", "io.github.srcdbgr.cfc.CopyChangedSinceAsLlmContext")
        .map { ActionManager.getInstance().getAction(it) }

    /** As the IDE asks an action that updates off the UI thread: in a read action. */
    private fun presentation(action: AnAction, file: VirtualFile?) = ApplicationManager.getApplication().runReadAction<com.intellij.openapi.actionSystem.Presentation> {
        val context = SimpleDataContext.builder().add(CommonDataKeys.PROJECT, project).add(CommonDataKeys.VIRTUAL_FILE, file).build()
        TestActionEvent.createTestEvent(action, context).also(action::update).presentation
    }

    fun `test the actions on the changed files are there in a project, with or without a selection, for local files`() {
        capabilities() // known from here on
        val local = virtualFile(sample.root.resolve("README.md"))

        changedActions().forEach { action ->
            assertTrue(presentation(action, local).isEnabledAndVisible)
            assertTrue("nothing selected: the project", presentation(action, null).isEnabledAndVisible)
            assertFalse(presentation(action, LightVirtualFile("scratch.txt", "not on disk")).isVisible)
            assertEquals(ActionUpdateThread.BGT, action.actionUpdateThread)
            assertTrue(action.isDumbAware)
        }
    }

    fun `test with a cfc that cannot tell changed files the actions stay, and say why when they are called`() {
        olderCfc()
        val local = virtualFile(sample.root.resolve("README.md"))
        // Until the executable has answered nothing is known of it: a call goes on, and the run says it.
        assertTrue(service.changesAvailable())
        assertTrue(notifications.isEmpty())
        capabilities()

        changedActions().forEach { assertTrue("greyed out, an entry explains nothing", presentation(it, local).isEnabledAndVisible) }
        // Called, the action says so before it asks for anything (a branch, for one).
        assertFalse(service.changesAvailable())

        val notification = notifications.single()
        assertEquals("Changed files need a newer cfc", notification.title)
        assertEquals("The cfc in use cannot tell them: that takes cfc 0.8.0.", notification.content)
        assertEquals(listOf("Configure…"), notification.actions.map { it.templateText })
    }

    // --- a project that is not trusted: git, and with it the filters of the repository, is not run ---

    private fun untrusted() {
        TrustedProjects.setProjectTrusted(project, false)
        Disposer.register(testRootDisposable) { TrustedProjects.setProjectTrusted(project, true) }
        assumeFalse("the IDE under test takes every project for trusted", TrustedProjects.isProjectTrusted(project))
    }

    fun `test in a project that is not trusted the actions on the changed files are disabled and say why`() {
        untrusted()
        val local = virtualFile(sample.root.resolve("README.md"))

        changedActions().forEach { action ->
            val presentation = presentation(action, local)

            assertTrue(presentation.isVisible)
            assertFalse(presentation.isEnabled)
            assertEquals("Not available in a project that is not trusted: git would run the filters its repository configures", presentation.description)
        }
        // The actions that start nothing but cfc are as they are everywhere.
        val copy = ActionManager.getInstance().getAction("io.github.srcdbgr.cfc.CopyAsLlmContext")
        assertTrue(ApplicationManager.getApplication().runReadAction<Boolean> {
            val context = SimpleDataContext.builder().add(CommonDataKeys.PROJECT, project).add(CommonDataKeys.VIRTUAL_FILE_ARRAY, arrayOf(local)).build()
            TestActionEvent.createTestEvent(copy, context).also(copy::update).presentation.isEnabledAndVisible
        })
    }

    fun `test in a project that is not trusted no run asks git, whoever asks for it, and the user is told why`() {
        val repository = committed("cfc-changed")
        repository.write("src/main.rs", "fn main() { println!(\"changed\"); }\n")
        // A filter of the repository: were git run on the changes, it would leave its mark.
        val mark = temporaryDirectory("cfc-mark").resolve("the-filter-ran")
        assumeFalse("the filter is a shell script", SystemInfo.isWindows)
        Git.run(repository.root, "config", "filter.mark.clean", "sh -c 'touch \"${mark}\"; cat'")
        repository.write(".gitattributes", "*.rs filter=mark\n")
        // Trusted, the run has git run the filter: that is what the trust is asked for.
        copy(changesAt(repository, "README.md"))
        assertTrue("the filter of the repository did not run; the test proves nothing", Files.exists(mark))
        Files.delete(mark)
        notifications.clear()
        CopyPasteManager.getInstance().setContents(StringSelection(BEFORE))
        untrusted()

        assertFalse(service.changesAvailable())
        copy(changesAt(repository, "README.md"))

        assertEquals(BEFORE, clipboard())
        assertFalse("git was run", Files.exists(mark))
        assertEquals(listOf("This project is not trusted", "This project is not trusted"), notifications.map { it.title })
        assertEquals("Git would run the filters of its repository. Trust it first.", notifications.first().content)
        // A document of a selection needs no git, and is made as ever.
        copy(changesAt(repository, "README.md").copy(changes = null))
        assertTrue(clipboard().contains("# Sample"))
    }

    fun `test a run of the changed files with a cfc that cannot tell them is not made, and says why`() {
        olderCfc()

        copy(changesAt(sample, "README.md"))

        assertEquals(BEFORE, clipboard())
        val notification = notifications.single()
        assertEquals("Changed files need a newer cfc", notification.title)
        assertEquals(listOf("Configure…"), notification.actions.map { it.templateText })
    }

    fun `test with a cfc that keeps no budget the budget of the settings is not applied, and its field is disabled`() {
        olderCfc()
        CfcSettings.getInstance().tokenBudget = 400
        sample.write("large.txt", "one word after another ".repeat(2000))

        copy(selection(""))

        assertTrue("the run was made without a budget, not refused by cfc", clipboard().contains("one word after another"))
        assertEquals("LLM context copied", notifications.single().title)
        val page = CfcConfigurable()
        try {
            val component = await { withContext(Dispatchers.EDT) { checkNotNull(page.createComponent()).also { page.reset() } } }
            val budget = UIUtil.findComponentsOfType(component, JBTextField::class.java).single { it.text == "400" }
            assertFalse(budget.isEnabled)
        } finally {
            await { withContext(Dispatchers.EDT) { page.disposeUIResources() } }
        }
    }

    fun `test with the cfc under test the field of the budget is enabled`() {
        assumeTrue(capabilities().tokenBudget)
        CfcSettings.getInstance().tokenBudget = 400
        val page = CfcConfigurable()
        try {
            val component = await { withContext(Dispatchers.EDT) { checkNotNull(page.createComponent()).also { page.reset() } } }
            assertTrue(UIUtil.findComponentsOfType(component, JBTextField::class.java).single { it.text == "400" }.isEnabled)
        } finally {
            await { withContext(Dispatchers.EDT) { page.disposeUIResources() } }
        }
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
            override fun canManageTrust() = true
            override fun manageTrust() = Unit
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
            override fun canManageTrust() = true
            override fun manageTrust() = Unit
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
            override fun canManageTrust() = true
            override fun manageTrust() = Unit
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
            override fun canManageTrust() = true
            override fun manageTrust() = Unit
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
            override fun canManageTrust() = true
            override fun manageTrust() = Unit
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
