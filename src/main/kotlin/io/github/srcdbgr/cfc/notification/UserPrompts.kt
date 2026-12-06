package io.github.srcdbgr.cfc.notification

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

    /** Shows the tool window of the plugin with the selection of the Project view as its source, for narrowing a document down with filters. */
    fun narrowInToolWindow()

    /** Asks for the file to save a document of [format] to; `null` if the user changed their mind. */
    fun chooseSaveFile(format: CfcFormat): Path?
}
