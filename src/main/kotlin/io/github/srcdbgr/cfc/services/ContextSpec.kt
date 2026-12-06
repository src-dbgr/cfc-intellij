package io.github.srcdbgr.cfc.services

import com.intellij.openapi.vfs.VirtualFile
import io.github.srcdbgr.cfc.client.model.CfcFilters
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
 */
data class ContextSpec(val source: ContextSource, val filters: CfcFilters, val fromToolWindow: Boolean = false)
