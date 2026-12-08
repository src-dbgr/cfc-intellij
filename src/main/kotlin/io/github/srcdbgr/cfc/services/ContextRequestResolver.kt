package io.github.srcdbgr.cfc.services

import com.intellij.openapi.application.readAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.vfs.VirtualFile
import io.github.srcdbgr.cfc.client.model.CfcCapabilities
import io.github.srcdbgr.cfc.context.ContextRequest
import io.github.srcdbgr.cfc.context.ContextScopes
import io.github.srcdbgr.cfc.context.ProjectPlaces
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

    /** The changed files were asked for, and the cfc in use cannot tell them ([CfcCapabilities.changed]). */
    data object ChangesUnsupported : RequestResolution
}

/**
 * Turns what the user asks for into a request for the generator: the virtual files become paths
 * (in a read action), the root is chosen for the cfc in use (which looks for the repository on
 * disk, off the UI thread), and what the settings say of every run is added: the patterns that are
 * always ignored, and the budget of tokens, for a cfc that keeps one.
 */
class ContextRequestResolver(
    private val project: Project,
    private val capabilities: suspend () -> CfcCapabilities,
    private val scopes: ContextScopes = ContextScopes(),
) {
    /**
     * To be called inside the background task of the run: the first call of a session asks the
     * executable what it is, which takes as long as that executable takes to answer.
     *
     * @throws io.github.srcdbgr.cfc.client.model.CfcBinaryException if there is no usable cfc to ask what it does with ignore files
     */
    suspend fun resolve(spec: ContextSpec): RequestResolution {
        // Asked once: which root is right depends on whether the cfc in use reads the ignore files above its root,
        // and how the request is run on the rest of what it can do.
        val capabilities = capabilities()
        val ignoreFilesAbove = capabilities.ignoreFilesAbove
        if (spec.changes != null && !capabilities.changed) return RequestResolution.ChangesUnsupported
        val resolution = when (val source = spec.source) {
            is ContextSource.Directory ->
                withContext(Dispatchers.IO) { ScopeResolution.Resolved(scopes.ofDirectory(source.directory, ignoreFilesAbove)) }
            is ContextSource.Selection -> {
                val (items, places) = readAction {
                    val contentRoots = ProjectRootManager.getInstance(project).contentRoots.mapNotNull(LocalFiles::pathOf)
                    source.files.mapNotNull(::selectedItem) to ProjectPlaces(ProjectDirectory.of(project), contentRoots)
                }
                withContext(Dispatchers.IO) {
                    if (spec.changes != null) scopes.ofRootOf(items, places, ignoreFilesAbove) else scopes.ofSelection(items, places, ignoreFilesAbove)
                }
            }
        }
        return when (resolution) {
            ScopeResolution.Empty -> RequestResolution.NothingSelected
            is ScopeResolution.SeveralRoots -> RequestResolution.SeveralRoots(resolution.roots)
            is ScopeResolution.Resolved -> {
                val settings = CfcSettings.getInstance()
                RequestResolution.Resolved(
                    ContextRequest(
                        resolution.scope,
                        spec.filters,
                        settings.alwaysIgnore,
                        capabilities,
                        changed = spec.changes,
                        // A cfc that keeps no budget is not asked to: the setting then waits for one that does.
                        tokenBudget = settings.tokenBudget.takeIf { capabilities.tokenBudget },
                        // In a project that is not trusted no link is followed out of it, by a cfc that can be told so.
                        // One that cannot reads such a link as ever: the README says so.
                        keepToProject = capabilities.keepToProject && !ProjectTrust.isTrusted(project),
                    ),
                )
            }
        }
    }

    private fun selectedItem(file: VirtualFile): SelectedItem? =
        if (file.isValid) LocalFiles.pathOf(file)?.let { SelectedItem(it, file.isDirectory) } else null
}
