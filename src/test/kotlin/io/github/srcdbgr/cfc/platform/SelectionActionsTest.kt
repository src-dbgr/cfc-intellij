package io.github.srcdbgr.cfc.platform

import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.Presentation
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess
import com.intellij.testFramework.LightVirtualFile
import com.intellij.testFramework.TestActionEvent
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.nio.file.Files

/** When the actions of the context menu are there: for a selection of local files and folders in a project. */
class SelectionActionsTest : BasePlatformTestCase() {
    private val actions: List<AnAction>
        get() = listOf("io.github.srcdbgr.cfc.CopyAsLlmContext", "io.github.srcdbgr.cfc.SaveLlmContextAs")
            .map { ActionManager.getInstance().getAction(it) }

    private lateinit var localFile: VirtualFile
    private lateinit var localDirectory: VirtualFile

    override fun setUp() {
        super.setUp()
        val directory = Files.createTempDirectory("cfc-actions").toRealPath()
        VfsRootAccess.allowRootAccess(testRootDisposable, directory.toString())
        Files.writeString(directory.resolve("a.txt"), "a")
        localDirectory = checkNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(directory))
        localFile = checkNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(directory.resolve("a.txt")))
    }

    private fun presentation(action: AnAction, project: Project?, files: Array<VirtualFile>?): Presentation {
        val context = SimpleDataContext.builder()
            .add(CommonDataKeys.PROJECT, project)
            .add(CommonDataKeys.VIRTUAL_FILE_ARRAY, files)
            .build()
        val event = TestActionEvent.createTestEvent(action, context)
        action.update(event)
        return event.presentation
    }

    private fun assertAvailable(expected: Boolean, project: Project?, files: Array<VirtualFile>?) {
        actions.forEach { action ->
            val presentation = presentation(action, project, files)
            assertEquals(action.javaClass.simpleName, expected, presentation.isEnabled)
            assertEquals(action.javaClass.simpleName, expected, presentation.isVisible)
        }
    }

    fun `test available for a local file, a local folder, and several of them`() {
        assertAvailable(true, project, arrayOf(localFile))
        assertAvailable(true, project, arrayOf(localDirectory))
        assertAvailable(true, project, arrayOf(localDirectory, localFile))
    }

    fun `test not available without a selection`() {
        assertAvailable(false, project, null)
        assertAvailable(false, project, emptyArray())
    }

    fun `test not available without a project`() {
        assertAvailable(false, null, arrayOf(localFile))
    }

    fun `test not available for files cfc cannot read from the disk`() {
        val inMemory = LightVirtualFile("scratch.txt", "not on disk")
        val inTemporaryFileSystem = myFixture.addFileToProject("src/App.kt", "class App").virtualFile

        assertAvailable(false, project, arrayOf(inMemory))
        assertAvailable(false, project, arrayOf(inTemporaryFileSystem))
        assertAvailable(false, project, arrayOf(localFile, inMemory))
    }

    fun `test the actions work while the IDE is indexing and update off the UI thread`() {
        actions.forEach { action ->
            assertTrue(action.isDumbAware)
            assertEquals(ActionUpdateThread.BGT, action.actionUpdateThread)
        }
    }

    fun `test in an editor the actions take the file of the editor`() {
        // An editor offers its file, not an array of files.
        fun available(file: VirtualFile) = actions.map { action ->
            val context = SimpleDataContext.builder().add(CommonDataKeys.PROJECT, project).add(CommonDataKeys.VIRTUAL_FILE, file).build()
            TestActionEvent.createTestEvent(action, context).also(action::update).presentation.isEnabledAndVisible
        }

        assertEquals(listOf(true, true), available(localFile))
        assertEquals(listOf(false, false), available(LightVirtualFile("scratch.txt", "not on disk")))
    }
}
