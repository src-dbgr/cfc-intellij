package io.github.srcdbgr.cfc.notification

import com.intellij.ide.actions.RevealFileAction
import com.intellij.notification.Notification
import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import io.github.srcdbgr.cfc.CfcBundle
import io.github.srcdbgr.cfc.CfcPlugin
import io.github.srcdbgr.cfc.client.model.CfcBinaryException
import io.github.srcdbgr.cfc.client.model.CfcException
import io.github.srcdbgr.cfc.client.model.CfcFormat
import io.github.srcdbgr.cfc.client.model.ConcatResult
import io.github.srcdbgr.cfc.presentation.Presentation
import org.jetbrains.annotations.Nls
import java.nio.file.Path

/**
 * Tells the user what a run did or why it did not: the notifications of the plugin. What an action
 * of a notification asks the user for goes through [prompts].
 *
 * A notification is small: a title of some thirty characters, and a body of two lines before it
 * is cut off. So every text here says the essence first and names at most a few things ([listed]);
 * what needs more room is an action, or in the README.
 */
class CfcNotifier(private val project: Project, private val prompts: UserPrompts) {

    fun copied(result: ConcatResult) {
        notify(CfcBundle.message("notification.copied.title"), summary(result), NotificationType.INFORMATION)
    }

    fun saved(result: ConcatResult, file: Path) {
        // The name of the file is in the body: a title is cut off after some thirty characters.
        val text = CfcBundle.message("notification.saved.text", StringUtil.escapeXmlEntities(file.fileName.toString()), summary(result))
        val notification = create(CfcBundle.message("notification.saved.title"), text, NotificationType.INFORMATION)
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
        warn(CfcBundle.message("notification.nothing.selected.title"), CfcBundle.message("notification.nothing.selected.text"))
    }

    /** The selection has no root of its own; [roots] are the roots its parts belong to. */
    fun severalRoots(roots: List<Path>) {
        val named = listed(roots.map { Presentation.path(it.toString()) })
        warn(CfcBundle.message("notification.several.roots.title"), CfcBundle.message("notification.several.roots.text", named))
    }

    /**
     * No file passes the filters and the ignore files: nothing was copied or written.
     *
     * @param emptyDirectories the selected folders that are known to hold nothing for a document (they are ignored)
     * @param ignoreFilesAbove the ignore files above the root that hide everything in it, if that is the reason
     */
    fun nothingToEmbed(emptyDirectories: List<String>, ignoreFilesAbove: List<String>) {
        val text = buildString {
            append(CfcBundle.message("notification.nothing.to.embed.text"))
            // The one reason cfc gives, in a line: the ignore file that hides everything, else the folders that are ignored.
            when {
                ignoreFilesAbove.isNotEmpty() ->
                    append("<br>").append(CfcBundle.message("notification.nothing.to.embed.ignore.files", listed(ignoreFilesAbove.map(Presentation::path))))
                emptyDirectories.isNotEmpty() ->
                    append("<br>").append(CfcBundle.message("notification.nothing.to.embed.folders", listed(emptyDirectories)))
            }
        }
        warn(CfcBundle.message("notification.nothing.to.embed.title"), text)
    }

    /** A run was asked for while another one of this project is under way. */
    fun busy() {
        warn(CfcBundle.message("notification.busy.title"), CfcBundle.message("notification.busy.text"))
    }

    /**
     * The document is larger than the clipboard may take. The text is the two numbers and nothing
     * else, so that it fits a notification; what can be done about it is in the actions: write it
     * to a file (which has no limit), narrow it down, or raise the limit.
     *
     * @param limit the limit in bytes, if cfc named it
     * @param estimated about how large the document would be, if that could be found out
     * @param files what the document was to be made of, for narrowing it down; `null` if the tool window asked for it
     */
    fun tooLargeForClipboard(limit: Long?, estimated: Long?, format: CfcFormat, files: List<VirtualFile>?, saveInstead: (Path) -> Unit) {
        val text = when {
            // An estimate that reads like the limit ("About 8 MiB; the limit is 8 MiB.") says nothing but the limit.
            limit != null && estimated != null && Presentation.size(estimated) != Presentation.size(limit) ->
                CfcBundle.message("notification.too.large.text", Presentation.size(estimated), Presentation.size(limit))
            limit != null -> CfcBundle.message("notification.too.large.text.limit", Presentation.size(limit))
            else -> CfcBundle.message("notification.too.large.text.unknown")
        }
        val notification = create(CfcBundle.message("notification.too.large.title"), text, NotificationType.WARNING)
        notification.addAction(
            NotificationAction.createSimpleExpiring(CfcBundle.message("notification.action.save.instead")) {
                prompts.chooseSaveFile(format)?.let(saveInstead)
            },
        )
        notification.addAction(
            NotificationAction.createSimpleExpiring(CfcBundle.message("notification.action.narrow")) { prompts.narrowInToolWindow(files) },
        )
        notification.addAction(settingsAction())
        notification.notify(project)
    }

    fun failed(failure: CfcException) {
        val text = StringUtil.escapeXmlEntities(Presentation.failureText(failure))
        val notification = create(Presentation.failureTitle(failure), text, NotificationType.ERROR)
        if (failure is CfcBinaryException) notification.addAction(settingsAction())
        notification.notify(project)
    }

    /** What a document holds, in one line, and in a second what was skipped and what cfc warned of. */
    @Nls
    private fun summary(result: ConcatResult): String = buildString {
        append(CfcBundle.message("notification.summary.files", result.embeddedCount))
        append(SEPARATOR).append(Presentation.size(result.bytes))
        result.tokens?.let { append(SEPARATOR).append(CfcBundle.message("notification.summary.tokens", Presentation.count(it.count), it.encoding)) }

        if (result.skippedCount > 0) {
            val named = result.skippedFiles.map { file -> file.displayPath.substringAfterLast('/') + file.skipped?.let { " (${Presentation.skipReasonShort(it)})" }.orEmpty() }
            append("<br>").append(CfcBundle.message("notification.summary.skipped", result.skippedCount, listed(named, result.skippedCount)))
        }
        result.warnings.forEach { append("<br>").append(StringUtil.escapeXmlEntities(Presentation.warning(it))) }
    }

    /**
     * The first few of [names], and how many more there are: `a, b, +3 more`. A long name is
     * shortened in its middle, so that the line is no longer than a couple of short names make it.
     *
     * @param total how many there are in all, if [names] does not hold every one of them
     */
    @Nls
    private fun listed(names: List<String>, total: Int = names.size): String {
        val shown = names.take(MAX_LISTED).map { StringUtil.escapeXmlEntities(Presentation.brief(it, MAX_NAME_LENGTH)) }
        val more = total - shown.size
        return (shown + listOfNotNull(CfcBundle.message("notification.summary.more", more).takeIf { more > 0 })).joinToString(", ")
    }

    private fun settingsAction(): NotificationAction =
        NotificationAction.createSimple(CfcBundle.message("notification.action.settings")) { prompts.openSettings() }

    private fun warn(@Nls title: String, @Nls content: String) {
        notify(title, content, NotificationType.WARNING)
    }

    private fun notify(@Nls title: String, @Nls content: String, type: NotificationType) {
        create(title, content, type).notify(project)
    }

    private fun create(@Nls title: String, @Nls content: String, type: NotificationType): Notification =
        NotificationGroupManager.getInstance().getNotificationGroup(CfcPlugin.NOTIFICATION_GROUP).createNotification(title, content, type)

    private companion object {
        const val SEPARATOR = " · "
        const val MAX_LISTED = 2

        /** As long as a listed name gets: two of them and what is said around them are about two lines. */
        const val MAX_NAME_LENGTH = 28
    }
}
