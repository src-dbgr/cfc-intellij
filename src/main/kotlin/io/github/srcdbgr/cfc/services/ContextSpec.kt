package io.github.srcdbgr.cfc.services

import com.intellij.openapi.vfs.VirtualFile
import io.github.srcdbgr.cfc.client.model.CfcFilters
import io.github.srcdbgr.cfc.client.model.ChangedFiles
import java.nio.file.Path

/** Where the user wants a document taken from, as the IDE knows it. */
sealed interface ContextSource {
    /** Files and directories that are selected in the IDE. */
    data class Selection(val files: List<VirtualFile>) : ContextSource

    /** A directory, all of it; absolute. */
    data class Directory(val directory: Path) : ContextSource
}

/**
 * What the user asks for: a source and the filters. Resolved to a request when the run starts.
 *
 * @param fromToolWindow whether the tool window asks, with what is set in it; else an action does, on a selection
 * @param changes if set, what is asked for are the files that have changed, as git tells them, in
 *   the whole root the source belongs to (with nothing selected: in the directory of the project)
 */
data class ContextSpec(
    val source: ContextSource,
    val filters: CfcFilters,
    val fromToolWindow: Boolean = false,
    val changes: ChangedFiles? = null,
)
