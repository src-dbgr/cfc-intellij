package io.github.srcdbgr.cfc.toolwindow

import com.intellij.openapi.Disposable
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.platform.util.coroutines.childScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel

/** The coroutines of the tool window live as long as the project, at most; a panel takes a scope of its own from here. */
@Service(Service.Level.PROJECT)
class ToolWindowScope(private val coroutineScope: CoroutineScope) {
    /** A scope that is cancelled when [owner] is disposed. */
    fun forPanel(owner: Disposable): CoroutineScope =
        coroutineScope.childScope("cfc tool window").also { scope -> Disposer.register(owner) { scope.cancel() } }

    companion object {
        fun getInstance(project: Project): ToolWindowScope = project.service()
    }
}
