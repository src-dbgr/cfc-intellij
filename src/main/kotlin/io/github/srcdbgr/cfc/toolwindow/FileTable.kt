package io.github.srcdbgr.cfc.toolwindow

import com.intellij.ui.table.TableView
import com.intellij.util.ui.ColumnInfo
import com.intellij.util.ui.ListTableModel
import io.github.srcdbgr.cfc.CfcBundle
import io.github.srcdbgr.cfc.client.model.FileEntry
import io.github.srcdbgr.cfc.notification.Presentation
import javax.swing.SwingConstants
import javax.swing.table.DefaultTableCellRenderer
import javax.swing.table.TableCellRenderer

/** The table of the files of a plan or a run: the file, whether it is in the document or why not, its size. */
class FileTable {
    private val model = ListTableModel<FileEntry>(PathColumn, StatusColumn, SizeColumn)

    val component: TableView<FileEntry> = TableView(model).apply {
        setShowGrid(false)
        emptyText.text = CfcBundle.message("toolwindow.table.empty")
    }

    fun show(files: List<FileEntry>) {
        model.items = files
    }

    private object PathColumn : ColumnInfo<FileEntry, String>(CfcBundle.message("toolwindow.table.file")) {
        override fun valueOf(item: FileEntry): String = item.displayPath
        override fun getComparator(): Comparator<FileEntry> = compareBy { it.displayPath }
    }

    private object StatusColumn : ColumnInfo<FileEntry, String>(CfcBundle.message("toolwindow.table.status")) {
        override fun valueOf(item: FileEntry): String = Presentation.status(item)
        override fun getComparator(): Comparator<FileEntry> = compareBy { Presentation.status(it) }
    }

    private object SizeColumn : ColumnInfo<FileEntry, String>(CfcBundle.message("toolwindow.table.size")) {
        private val renderer = DefaultTableCellRenderer().apply { horizontalAlignment = SwingConstants.RIGHT }

        override fun valueOf(item: FileEntry): String = item.size?.let(Presentation::size).orEmpty()
        override fun getComparator(): Comparator<FileEntry> = compareBy { it.size ?: -1 }
        override fun getRenderer(item: FileEntry): TableCellRenderer = renderer
    }
}
