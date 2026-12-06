package io.github.srcdbgr.cfc.notification

import com.intellij.ide.actions.RevealFileAction
import com.intellij.notification.Notification
import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.vfs.LocalFileSystem
import io.github.srcdbgr.cfc.CfcBundle
import io.github.srcdbgr.cfc.CfcPlugin
import io.github.srcdbgr.cfc.client.model.CfcBinaryException
import io.github.srcdbgr.cfc.client.model.CfcErrorKind
import io.github.srcdbgr.cfc.client.model.CfcException
import io.github.srcdbgr.cfc.client.model.CfcFailedException
import io.github.srcdbgr.cfc.client.model.CfcFormat
import io.github.srcdbgr.cfc.client.model.ConcatResult
import io.github.srcdbgr.cfc.settings.CfcConfigurable
import io.github.srcdbgr.cfc.ui.SaveTargetChooser
import org.jetbrains.annotations.Nls
import java.nio.file.Path

/** Tells the user what a run did or why it did not: the notifications of the plugin. */
class CfcNotifier(private val project: Project) {

    fun copied(result: ConcatResult) {
        notify(CfcBundle.message("notification.copied.title"), summary(result), NotificationType.INFORMATION)
    }

    fun saved(result: ConcatResult, file: Path) {
        val title = CfcBundle.message("notification.saved.title", StringUtil.escapeXmlEntities(file.fileName.toString()))
        val notification = create(title, summary(result), NotificationType.INFORMATION)
        notification.addAction(
            NotificationAction.createSimple(CfcBundle.message("notification.action.open")) {
                LocalFileSystem.getInstance().findFileByNioFile(file)?.let { OpenFileDescriptor(project, it).navigate(true) }
            },
        )
        if (RevealFileAction.isSupported()) {
            notification.addAction(
                NotificationAction.createSimple(RevealFileAction.getActionName()) { RevealFileAction.openFile(file) },
            )
        }
        notification.notify(project)
    }

    fun nothingSelected() {
        notify(
            CfcBundle.message("notification.nothing.selected.title"),
            CfcBundle.message("notification.nothing.selected.text"),
            NotificationType.WARNING,
        )
    }

    /** The document is larger than the clipboard may take: offer to write it to a file, which has no limit. */
    fun tooLargeForClipboard(limit: Long?, format: CfcFormat, saveInstead: (Path) -> Unit) {
        val text = limit?.let { CfcBundle.message("notification.too.large.text", Presentation.size(it)) }
            ?: CfcBundle.message("notification.too.large.text.unknown")
        val notification = create(CfcBundle.message("failure.title.too.large"), text, NotificationType.WARNING)
        notification.addAction(
            NotificationAction.createSimpleExpiring(CfcBundle.message("notification.action.save.instead")) {
                SaveTargetChooser.choose(project, format)?.let(saveInstead)
            },
        )
        notification.addAction(settingsAction())
        notification.notify(project)
    }

    /**
     * @param onTooLarge what to do instead of the plain failure if the document exceeded its limit
     */
    fun failed(failure: CfcException, onTooLarge: ((limit: Long?) -> Unit)? = null) {
        if (failure is CfcFailedException && failure.error.kind == CfcErrorKind.OUTPUT_TOO_LARGE && onTooLarge != null) {
            onTooLarge(failure.error.limit)
            return
        }
        val text = StringUtil.escapeXmlEntities(Presentation.failureText(failure))
        val notification = create(Presentation.failureTitle(failure), text, NotificationType.ERROR)
        if (failure is CfcBinaryException) notification.addAction(settingsAction())
        notification.notify(project)
    }

    @Nls
    private fun summary(result: ConcatResult): String = buildString {
        append(CfcBundle.message("notification.summary.files", result.embeddedCount))
        append(SEPARATOR).append(Presentation.size(result.bytes))
        result.tokens?.let { append(SEPARATOR).append(CfcBundle.message("notification.summary.tokens", Presentation.count(it.count), it.encoding)) }

        val skipped = result.skippedFiles
        if (skipped.isNotEmpty()) {
            append("<br>").append(CfcBundle.message("notification.summary.skipped", skipped.size))
            skipped.take(MAX_LISTED_SKIPPED).forEach { file ->
                append("<br>&nbsp;&nbsp;")
                append(StringUtil.escapeXmlEntities(file.displayPath))
                file.skipped?.let { append(" (").append(StringUtil.escapeXmlEntities(Presentation.skipReason(it))).append(')') }
            }
            if (skipped.size > MAX_LISTED_SKIPPED) {
                append("<br>&nbsp;&nbsp;").append(CfcBundle.message("notification.summary.more", skipped.size - MAX_LISTED_SKIPPED))
            }
        }
        result.warnings.forEach { append("<br>").append(StringUtil.escapeXmlEntities(it.message)) }
    }

    private fun settingsAction(): NotificationAction =
        NotificationAction.createSimple(CfcBundle.message("notification.action.settings")) {
            ShowSettingsUtil.getInstance().showSettingsDialog(project, CfcConfigurable::class.java)
        }

    private fun notify(@Nls title: String, @Nls content: String, type: NotificationType) {
        create(title, content, type).notify(project)
    }

    private fun create(@Nls title: String, @Nls content: String, type: NotificationType): Notification =
        NotificationGroupManager.getInstance().getNotificationGroup(CfcPlugin.NOTIFICATION_GROUP).createNotification(title, content, type)

    private companion object {
        const val SEPARATOR = " · "
        const val MAX_LISTED_SKIPPED = 5
    }
}
