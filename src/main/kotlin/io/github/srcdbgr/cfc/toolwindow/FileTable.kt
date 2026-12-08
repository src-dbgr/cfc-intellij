package io.github.srcdbgr.cfc.toolwindow

import com.intellij.ui.table.TableView
import com.intellij.util.ui.ColumnInfo
import com.intellij.util.ui.ListTableModel
import io.github.srcdbgr.cfc.CfcBundle
import io.github.srcdbgr.cfc.client.model.FileEntry
import io.github.srcdbgr.cfc.presentation.Presentation
import io.github.srcdbgr.cfc.ui.plainText
import java.awt.Component
import javax.swing.JTable
import javax.swing.SwingConstants
import javax.swing.table.DefaultTableCellRenderer
import javax.swing.table.TableCellRenderer

/**
 * The table of the files of a plan or a run: the file, whether it is embedded or why not, its size.
 *
 * A tool window is narrow, so a cell says little and its tooltip says the rest: the path is the
 * one from the root of the run (the name of the root is the same in every row and is left out;
 * the tooltip has the full path), the status is a word or two (the tooltip has the reason in full).
 */
class FileTable {
    private val model = ListTableModel<FileEntry>(PathColumn, StatusColumn, SizeColumn)

    val component: TableView<FileEntry> = TableView(model).apply {
        setShowGrid(false)
        emptyText.text = CfcBundle.message("toolwindow.table.empty")
    }

    fun show(files: List<FileEntry>) {
        model.items = files
    }

    /**
     * A cell that shows the text of its column and, as its tooltip, what [tooltip] says of the file of its row.
     *
     * What it shows is the name of a file, which whoever made the repository chose. A label takes a
     * text that begins with `<html>` for HTML (and would load the picture it names); this one is
     * told not to. A tooltip is HTML for the IDE whatever it begins with, so its text is escaped.
     */
    private class TooltipRenderer(private val tooltip: (FileEntry) -> String?, alignment: Int = SwingConstants.LEADING) : DefaultTableCellRenderer() {
        init {
            horizontalAlignment = alignment
            plainText()
        }

        override fun getTableCellRendererComponent(table: JTable, value: Any?, selected: Boolean, focused: Boolean, row: Int, column: Int): Component =
            super.getTableCellRendererComponent(table, value, selected, focused, row, column).also {
                toolTipText = ((table as? TableView<*>)?.getRow(row) as? FileEntry)?.let(tooltip)?.let(Presentation::tooltip)
            }
    }

    private object PathColumn : ColumnInfo<FileEntry, String>(CfcBundle.message("toolwindow.table.file")) {
        private val renderer = TooltipRenderer({ it.path ?: it.displayPath })

        override fun valueOf(item: FileEntry): String = Presentation.pathFromRoot(item)

        // Sorted by the path as cfc orders it (its names, whatever separates them), not by how it is shown.
        override fun getComparator(): Comparator<FileEntry> = compareBy { it.relativePath ?: it.displayPath }
        override fun getRenderer(item: FileEntry): TableCellRenderer = renderer
    }

    private object StatusColumn : ColumnInfo<FileEntry, String>(CfcBundle.message("toolwindow.table.status")) {
        private val renderer = TooltipRenderer(Presentation::status)

        override fun valueOf(item: FileEntry): String = Presentation.statusShort(item)
        override fun getComparator(): Comparator<FileEntry> = compareBy { valueOf(it) }
        override fun getRenderer(item: FileEntry): TableCellRenderer = renderer

        // Wide enough for the longest of the usual values, and no wider: the room is for the paths.
        override fun getMaxStringValue(): String = CfcBundle.message("status.skipped.short", CfcBundle.message("skip.short.unreadable"))
        override fun getAdditionalWidth(): Int = ADDITIONAL_WIDTH
    }

    private object SizeColumn : ColumnInfo<FileEntry, String>(CfcBundle.message("toolwindow.table.size")) {
        private val renderer = TooltipRenderer({ null }, SwingConstants.TRAILING)

        override fun valueOf(item: FileEntry): String = item.size?.let(Presentation::size).orEmpty()
        override fun getComparator(): Comparator<FileEntry> = compareBy { it.size ?: -1 }
        override fun getRenderer(item: FileEntry): TableCellRenderer = renderer
        override fun getMaxStringValue(): String = WIDEST_SIZE
        override fun getAdditionalWidth(): Int = ADDITIONAL_WIDTH
    }

    private companion object {
        const val ADDITIONAL_WIDTH = 16

        /** As wide as a size gets, for the width of its column. */
        const val WIDEST_SIZE = "1,023.99 MiB"
    }
}
