package io.github.srcdbgr.cfc.ui

import com.intellij.openapi.fileChooser.FileChooserFactory
import com.intellij.openapi.fileChooser.FileSaverDescriptor
import com.intellij.openapi.project.Project
import io.github.srcdbgr.cfc.CfcBundle
import io.github.srcdbgr.cfc.client.model.CfcFormat
import io.github.srcdbgr.cfc.presentation.Presentation
import java.nio.file.Path

/** The "Save As" dialog for a document. To be called on the UI thread. */
object SaveTargetChooser {
    /**
     * The dialog opens **outside the project**, in the user's home directory: a document that is
     * saved into the project is a file of the project, and the next document would embed it.
     * (Whoever chooses a place in the project all the same is taken at their word.)
     *
     * @return the file to write, or `null` if the user changed their mind
     */
    fun choose(project: Project, format: CfcFormat): Path? {
        val descriptor = FileSaverDescriptor(
            CfcBundle.message("save.dialog.title"),
            CfcBundle.message("save.dialog.description"),
            format.fileExtension,
        )
        val dialog = FileChooserFactory.getInstance().createSaveFileDialog(descriptor, project)
        val wrapper = dialog.save(Path.of(System.getProperty("user.home")), "${Presentation.inFileName(project.name)}-context.${format.fileExtension}") ?: return null
        return wrapper.file.toPath()
    }
}
