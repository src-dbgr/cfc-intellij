package io.github.srcdbgr.cfc.settings

import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.RoamingType
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.service
import com.intellij.util.xmlb.XmlSerializerUtil
import io.github.srcdbgr.cfc.client.model.CfcFormat
import io.github.srcdbgr.cfc.context.ContextFilters

/**
 * The settings of the plugin (Settings | Tools | cfc), for the application.
 *
 * They are the defaults: the actions of the Project view run with them, and a project whose tool
 * window was never used starts from them ([defaultFilters]). The path of the executable belongs
 * to this machine, so the settings do not roam.
 */
@Service(Service.Level.APP)
@State(name = "CfcSettings", storages = [Storage("cfc.xml", roamingType = RoamingType.DISABLED)])
class CfcSettings : PersistentStateComponent<CfcSettings.State> {
    class State {
        /** The cfc executable to run; empty means the bundled one. */
        @JvmField var customBinaryPath: String = ""

        @JvmField var defaultFormat: CfcFormat = CfcFormat.PLAIN

        /** The largest document that is copied to the clipboard, in bytes; 0 is no limit. */
        @JvmField var maxClipboardBytes: Long = DEFAULT_MAX_CLIPBOARD_BYTES

        @JvmField var respectGitignore: Boolean = true

        @JvmField var includeTree: Boolean = true

        /** Patterns (gitignore syntax) every run ignores, one per line. */
        @JvmField var alwaysIgnore: String = DEFAULT_ALWAYS_IGNORE
    }

    private var state = State()

    override fun getState(): State = state

    override fun loadState(state: State) {
        XmlSerializerUtil.copyBean(state, this.state)
    }

    var customBinaryPath: String
        get() = state.customBinaryPath
        set(value) {
            state.customBinaryPath = value.trim()
        }

    var defaultFormat: CfcFormat
        get() = state.defaultFormat
        set(value) {
            state.defaultFormat = value
        }

    /** `null` is no limit. */
    var maxClipboardBytes: Long?
        get() = state.maxClipboardBytes.takeIf { it > 0 }
        set(value) {
            state.maxClipboardBytes = value?.coerceAtLeast(0) ?: 0
        }

    var respectGitignore: Boolean
        get() = state.respectGitignore
        set(value) {
            state.respectGitignore = value
        }

    var includeTree: Boolean
        get() = state.includeTree
        set(value) {
            state.includeTree = value
        }

    var alwaysIgnore: List<String>
        get() = state.alwaysIgnore.lines().map { it.trim() }.filter { it.isNotEmpty() }
        set(value) {
            state.alwaysIgnore = value.joinToString("\n")
        }

    /** The filters a run has when nobody chose any: no filter, the default layout. */
    fun defaultFilters(): ContextFilters =
        ContextFilters(format = defaultFormat, respectGitignore = respectGitignore, includeTree = includeTree)

    companion object {
        const val DEFAULT_MAX_CLIPBOARD_BYTES: Long = 8L * 1024 * 1024

        /** cfc scans hidden files, and the repository itself is never context. */
        const val DEFAULT_ALWAYS_IGNORE: String = ".git/"

        fun getInstance(): CfcSettings = service()
    }
}
