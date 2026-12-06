package io.github.srcdbgr.cfc.services

import com.intellij.openapi.project.Project
import com.intellij.platform.ide.progress.withBackgroundProgress
import com.intellij.platform.util.progress.reportSequentialProgress
import io.github.srcdbgr.cfc.client.model.ProgressEvent
import io.github.srcdbgr.cfc.context.ProgressListener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.annotations.Nls

/**
 * Runs an operation of cfc as a cancellable background task of a project, with its progress in the
 * progress indicator of the IDE. Cancelling the task (the cross of the indicator) cancels the
 * operation.
 */
class BackgroundProgress(private val project: Project) {
    /**
     * Runs [operation] off the caller's thread (which may be the UI thread: a button of the tool
     * window). cfc reports from the thread that reads its output, and faster than anybody can
     * read: the events go through a conflated channel to one coroutine that shows the latest.
     */
    suspend fun <T> run(@Nls title: String, operation: suspend (ProgressListener) -> T): T =
        withBackgroundProgress(project, title, cancellable = true) {
            reportSequentialProgress(ProgressDisplay.STEPS) { reporter ->
                val display = ProgressDisplay(reporter)
                coroutineScope {
                    val events = Channel<ProgressEvent>(Channel.CONFLATED)
                    launch { for (event in events) display.show(event) }
                    try {
                        withContext(Dispatchers.Default) { operation { event -> events.trySend(event) } }
                    } finally {
                        events.close()
                    }
                }
            }
        }
}
