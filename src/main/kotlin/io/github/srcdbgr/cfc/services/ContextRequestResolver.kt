package io.github.srcdbgr.cfc.services

import com.intellij.openapi.application.readAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import io.github.srcdbgr.cfc.context.ContextRequest
import io.github.srcdbgr.cfc.context.ContextScopes
import io.github.srcdbgr.cfc.context.ScopeResolution
import io.github.srcdbgr.cfc.context.SelectedItem
import io.github.srcdbgr.cfc.settings.CfcSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.file.Path

/** What became of a [ContextSpec]. */
sealed interface RequestResolution {
    data class Resolved(val request: ContextRequest) : RequestResolution

    /** Nothing that cfc could read is selected. */
    data object NothingSelected : RequestResolution

    /** The selection belongs to several roots; see [ScopeResolution.SeveralRoots]. */
    data class SeveralRoots(val roots: List<Path>) : RequestResolution
}

/**
 * Turns what the user asks for into a request for the generator: the virtual files become paths
 * (in a read action), the root is chosen (which looks for the repository on disk, off the UI
 * thread), and the patterns of the settings that are always ignored are added.
 */
class ContextRequestResolver(private val project: Project, private val scopes: ContextScopes = ContextScopes()) {
    suspend fun resolve(spec: ContextSpec): RequestResolution {
        val resolution = when (val source = spec.source) {
            is ContextSource.Directory -> withContext(Dispatchers.IO) { ScopeResolution.Resolved(scopes.ofDirectory(source.directory)) }
            is ContextSource.Selection -> {
                val items = readAction { source.files.mapNotNull(::selectedItem) }
                val projectDirectory = ProjectDirectory.of(project)
                withContext(Dispatchers.IO) { scopes.ofSelection(items, projectDirectory) }
            }
        }
        return when (resolution) {
            ScopeResolution.Empty -> RequestResolution.NothingSelected
            is ScopeResolution.SeveralRoots -> RequestResolution.SeveralRoots(resolution.roots)
            is ScopeResolution.Resolved ->
                RequestResolution.Resolved(ContextRequest(resolution.scope, spec.filters, CfcSettings.getInstance().alwaysIgnore))
        }
    }

    private fun selectedItem(file: VirtualFile): SelectedItem? =
        if (file.isValid) LocalFiles.pathOf(file)?.let { SelectedItem(it, file.isDirectory) } else null
}
