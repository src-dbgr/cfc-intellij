package io.github.srcdbgr.cfc.settings

import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.StoragePathMacros
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.util.xmlb.XmlSerializerUtil
import io.github.srcdbgr.cfc.client.model.CfcFormat
import io.github.srcdbgr.cfc.context.ContextFilters

/** Where the tool window takes a document from. */
enum class ScopeMode { DIRECTORY, PROJECT_VIEW_SELECTION }

/** What the tool window remembers: where the document is taken from, and the filters. */
data class ToolWindowSettings(
    val scopeMode: ScopeMode = ScopeMode.DIRECTORY,
    /** The root directory; empty means the base directory of the project. */
    val directory: String = "",
    val filters: ContextFilters = ContextFilters(),
)

/**
 * The last settings of the tool window, per project. They are this user's way of working with the
 * project, not a property of the project, so they live in the workspace file and are not shared.
 *
 * Until the tool window is used for the first time there is nothing to remember, and the
 * defaults of [CfcSettings] apply.
 */
@Service(Service.Level.PROJECT)
@State(name = "CfcProjectSettings", storages = [Storage(StoragePathMacros.WORKSPACE_FILE)])
class CfcProjectSettings : PersistentStateComponent<CfcProjectSettings.State> {
    class State {
        /** Whether the fields below were ever written; if not, the application defaults apply. */
        @JvmField var remembered: Boolean = false
        @JvmField var scopeMode: ScopeMode = ScopeMode.DIRECTORY
        @JvmField var directory: String = ""
        @JvmField var format: CfcFormat = CfcFormat.PLAIN
        @JvmField var extensions: MutableList<String> = mutableListOf()
        @JvmField var includePatterns: MutableList<String> = mutableListOf()
        @JvmField var ignorePatterns: MutableList<String> = mutableListOf()
        @JvmField var nameContains: String = ""
        @JvmField var contentContains: String = ""
        @JvmField var caseSensitive: Boolean = false
        @JvmField var respectGitignore: Boolean = true

        /** 0: the default of cfc. */
        @JvmField var maxFileSizeBytes: Long = 0
        @JvmField var includeTree: Boolean = true
        @JvmField var includeHeader: Boolean = true
    }

    private var state = State()

    override fun getState(): State = state

    override fun loadState(state: State) {
        XmlSerializerUtil.copyBean(state, this.state)
    }

    var toolWindow: ToolWindowSettings
        get() = with(state) {
            if (!remembered) return ToolWindowSettings(filters = CfcSettings.getInstance().defaultFilters())
            ToolWindowSettings(
                scopeMode = scopeMode,
                directory = directory,
                filters = ContextFilters(
                    format = format,
                    extensions = extensions.toList(),
                    includePatterns = includePatterns.toList(),
                    ignorePatterns = ignorePatterns.toList(),
                    nameContains = nameContains,
                    contentContains = contentContains,
                    caseSensitive = caseSensitive,
                    respectGitignore = respectGitignore,
                    maxFileSizeBytes = maxFileSizeBytes.takeIf { it > 0 },
                    includeTree = includeTree,
                    includeHeader = includeHeader,
                ),
            )
        }
        set(value) {
            state = State().apply {
                remembered = true
                scopeMode = value.scopeMode
                directory = value.directory
                with(value.filters) {
                    this@apply.format = format
                    this@apply.extensions = extensions.toMutableList()
                    this@apply.includePatterns = includePatterns.toMutableList()
                    this@apply.ignorePatterns = ignorePatterns.toMutableList()
                    this@apply.nameContains = nameContains
                    this@apply.contentContains = contentContains
                    this@apply.caseSensitive = caseSensitive
                    this@apply.respectGitignore = respectGitignore
                    this@apply.maxFileSizeBytes = maxFileSizeBytes ?: 0
                    this@apply.includeTree = includeTree
                    this@apply.includeHeader = includeHeader
                }
            }
        }

    companion object {
        fun getInstance(project: Project): CfcProjectSettings = project.service()
    }
}
