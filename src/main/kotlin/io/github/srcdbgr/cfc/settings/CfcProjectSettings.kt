package io.github.srcdbgr.cfc.settings

import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.StoragePathMacros
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.util.messages.Topic
import com.intellij.util.xmlb.XmlSerializerUtil
import com.intellij.util.xmlb.annotations.Property
import io.github.srcdbgr.cfc.client.model.CfcFilters
import io.github.srcdbgr.cfc.client.model.CfcFormat

/** Where the tool window takes a document from. */
enum class ScopeMode { DIRECTORY, PROJECT_VIEW_SELECTION }

/** What the tool window is set to: where the document is taken from, and the filters. */
data class ToolWindowSettings(
    val scopeMode: ScopeMode = ScopeMode.DIRECTORY,
    /** The directory, absolute or relative to the directory of the project; empty means the directory of the project. */
    val directory: String = "",
    val filters: CfcFilters = CfcFilters(),
)

/** Hears that the settings of the tool window were changed by somebody other than the tool window. On the UI thread. */
fun interface ToolWindowSettingsListener {
    fun settingsChanged(settings: ToolWindowSettings)

    companion object {
        @Topic.ProjectLevel
        val TOPIC: Topic<ToolWindowSettingsListener> = Topic.create("cfc tool window settings", ToolWindowSettingsListener::class.java)
    }
}

/**
 * The last settings of the tool window, per project. They are this user's way of working with the
 * project, not a property of the project, so they live in the workspace file and are not shared.
 *
 * Until the tool window is used for the first time there is nothing to remember, and the
 * defaults of [CfcSettings] apply.
 *
 * The model ([ToolWindowSettings], [CfcFilters]) is immutable and knows no IDE. What the IDE
 * stores is a state of its own kind, with properties its serializer can assign ([State],
 * [FiltersState]); this file is the one place that knows both and converts between them.
 */
@Service(Service.Level.PROJECT)
@State(name = "CfcProjectSettings", storages = [Storage(StoragePathMacros.WORKSPACE_FILE)])
class CfcProjectSettings : PersistentStateComponent<CfcProjectSettings.State> {
    /** [CfcFilters] as the IDE stores them. */
    class FiltersState {
        @JvmField var format: CfcFormat = CfcFormat.PLAIN
        @JvmField var extensions: MutableList<String> = mutableListOf()
        @JvmField var includePatterns: MutableList<String> = mutableListOf()
        @JvmField var ignorePatterns: MutableList<String> = mutableListOf()
        @JvmField var nameContains: String = ""
        @JvmField var contentContains: String = ""
        @JvmField var caseSensitive: Boolean = false
        @JvmField var respectIgnoreFiles: Boolean = true
        @JvmField var maxFileSizeBytes: Long = 0
        @JvmField var includeTree: Boolean = true
        @JvmField var includeHeader: Boolean = true

        fun toFilters(): CfcFilters = CfcFilters(
            format = format,
            extensions = extensions.toList(),
            includePatterns = includePatterns.toList(),
            ignorePatterns = ignorePatterns.toList(),
            nameContains = nameContains,
            contentContains = contentContains,
            caseSensitive = caseSensitive,
            respectIgnoreFiles = respectIgnoreFiles,
            maxFileSizeBytes = maxFileSizeBytes,
            includeTree = includeTree,
            includeHeader = includeHeader,
        )

        companion object {
            fun of(filters: CfcFilters): FiltersState = FiltersState().apply {
                format = filters.format
                extensions = filters.extensions.toMutableList()
                includePatterns = filters.includePatterns.toMutableList()
                ignorePatterns = filters.ignorePatterns.toMutableList()
                nameContains = filters.nameContains
                contentContains = filters.contentContains
                caseSensitive = filters.caseSensitive
                respectIgnoreFiles = filters.respectIgnoreFiles
                maxFileSizeBytes = filters.maxFileSizeBytes
                includeTree = filters.includeTree
                includeHeader = filters.includeHeader
            }
        }
    }

    class State {
        /** Whether the properties below were ever written; if not, the application defaults apply. */
        @JvmField var remembered: Boolean = false
        @JvmField var scopeMode: ScopeMode = ScopeMode.DIRECTORY
        @JvmField var directory: String = ""

        @Property(surroundWithTag = false)
        @JvmField
        var filters: FiltersState = FiltersState()
    }

    private var state = State()

    override fun getState(): State = state

    override fun loadState(state: State) {
        XmlSerializerUtil.copyBean(state, this.state)
    }

    /**
     * Sets what the tool window is set to from outside of it, and tells it so ([ToolWindowSettingsListener]):
     * the form of an open tool window then shows the new settings.
     */
    fun showInToolWindow(project: Project, change: (ToolWindowSettings) -> ToolWindowSettings) {
        toolWindow = change(toolWindow)
        project.messageBus.syncPublisher(ToolWindowSettingsListener.TOPIC).settingsChanged(toolWindow)
    }

    var toolWindow: ToolWindowSettings
        get() = with(state) {
            if (remembered) {
                ToolWindowSettings(scopeMode, directory, filters.toFilters())
            } else {
                ToolWindowSettings(filters = CfcSettings.getInstance().defaultFilters())
            }
        }
        set(value) {
            state = State().apply {
                remembered = true
                scopeMode = value.scopeMode
                directory = value.directory
                filters = FiltersState.of(value.filters)
            }
        }

    companion object {
        fun getInstance(project: Project): CfcProjectSettings = project.service()
    }
}
