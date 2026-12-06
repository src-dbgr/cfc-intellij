package io.github.srcdbgr.cfc.notification

import com.intellij.openapi.vfs.VirtualFile
import io.github.srcdbgr.cfc.client.model.CfcFormat
import java.nio.file.Path

/**
 * What a notification may ask the user for through its actions. The notifications do not know the
 * dialogs of the plugin; whoever does implements this (a project service, see `plugin.xml`).
 * Called on the UI thread.
 */
interface UserPrompts {
    /** Shows the settings page of the plugin. */
    fun openSettings()

    /**
     * Shows the tool window of the plugin, for narrowing a document down with filters.
     *
     * @param files the files and folders the document was to be made of; the tool window takes them
     *   as its source. `null` if the request came from the tool window itself: it is then shown as
     *   it is, with the source and everything that was typed into it.
     */
    fun narrowInToolWindow(files: List<VirtualFile>?)

    /** Asks for the file to save a document of [format] to; `null` if the user changed their mind. */
    fun chooseSaveFile(format: CfcFormat): Path?
}
