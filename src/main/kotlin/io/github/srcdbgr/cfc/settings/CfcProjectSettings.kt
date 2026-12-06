package io.github.srcdbgr.cfc.settings

import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.StoragePathMacros
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.util.xmlb.annotations.OptionTag
import com.intellij.util.xmlb.annotations.Property
import io.github.srcdbgr.cfc.client.model.CfcFilters

/** Where the tool window takes a document from. */
enum class ScopeMode { DIRECTORY, PROJECT_VIEW_SELECTION }

/**
 * What the tool window is set to: where the document is taken from, and the filters. The form
 * edits one, and the project remembers one as it is (hence the fields: see [CfcFilters]).
 */
data class ToolWindowSettings(
    @JvmField @OptionTag val scopeMode: ScopeMode = ScopeMode.DIRECTORY,
    /** The directory, absolute or relative to the directory of the project; empty means the directory of the project. */
    @JvmField @OptionTag val directory: String = "",
    @JvmField @Property(surroundWithTag = false) val filters: CfcFilters = CfcFilters(),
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
    data class State(
        /** Whether [toolWindow] was ever written; if not, the application defaults apply. */
        @JvmField @OptionTag val remembered: Boolean = false,
        @JvmField @Property(surroundWithTag = false) val toolWindow: ToolWindowSettings = ToolWindowSettings(),
    )

    private var state = State()

    override fun getState(): State = state

    override fun loadState(state: State) {
        this.state = state
    }

    var toolWindow: ToolWindowSettings
        get() = if (state.remembered) state.toolWindow else ToolWindowSettings(filters = CfcSettings.getInstance().defaultFilters())
        set(value) {
            state = State(remembered = true, toolWindow = value)
        }

    companion object {
        fun getInstance(project: Project): CfcProjectSettings = project.service()
    }
}
