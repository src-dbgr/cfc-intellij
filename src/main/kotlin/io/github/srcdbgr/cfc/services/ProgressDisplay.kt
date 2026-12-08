package io.github.srcdbgr.cfc.services

import com.intellij.platform.util.progress.SequentialProgressReporter
import io.github.srcdbgr.cfc.CfcBundle
import io.github.srcdbgr.cfc.client.model.ProgressEvent
import io.github.srcdbgr.cfc.presentation.Presentation

/**
 * Shows the progress events of cfc in the progress indicator of a background task: the scan, and
 * the fitting of the files into a budget of tokens, as steps without a known end, the files as the
 * fraction of the document that is written.
 *
 * Not thread-safe: the events are shown by one coroutine, in their order.
 */
internal class ProgressDisplay(private val reporter: SequentialProgressReporter) {
    private var shown = 0

    fun show(event: ProgressEvent) {
        when (event) {
            is ProgressEvent.Scan -> if (shown == 0) reporter.indeterminateStep(CfcBundle.message("progress.scanning", event.entries))
            is ProgressEvent.Fit -> if (shown == 0) reporter.indeterminateStep(CfcBundle.message("progress.fitting", event.offered, event.total))
            is ProgressEvent.File -> {
                // The reporter only moves forward, a step at a time: a file that does not reach the next step is not shown.
                val reached = if (event.total > 0) (event.index.toLong() * STEPS / event.total).toInt().coerceIn(0, STEPS) else 0
                if (reached > shown) {
                    shown = reached
                    reporter.nextStep(reached, CfcBundle.message("progress.file", event.index, event.total, Presentation.visible(event.displayPath)))
                }
            }
            ProgressEvent.Cancelling, is ProgressEvent.Warning, is ProgressEvent.Failed -> Unit // the task says so itself; the rest is in the result
        }
    }

    companion object {
        /** The resolution of the fraction: what [reportSequentialProgress][com.intellij.platform.util.progress.reportSequentialProgress] is opened with. */
        const val STEPS: Int = 1000
    }
}
