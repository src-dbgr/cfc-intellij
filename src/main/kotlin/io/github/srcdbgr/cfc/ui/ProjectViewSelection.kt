package io.github.srcdbgr.cfc.ui

import com.intellij.ide.DataManager
import com.intellij.ide.projectView.ProjectView
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile

/** What is selected in the Project view right now. To be called on the UI thread. */
object ProjectViewSelection {
    /** The selected files and directories: what an action of the context menu would be given. Empty if nothing is. */
    fun current(project: Project): List<VirtualFile> {
        val tree = ProjectView.getInstance(project).currentProjectViewPane?.tree ?: return emptyList()
        val files = CommonDataKeys.VIRTUAL_FILE_ARRAY.getData(DataManager.getInstance().getDataContext(tree))
        return files?.toList().orEmpty()
    }
}
