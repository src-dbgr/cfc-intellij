package io.github.srcdbgr.cfc.ui

import com.intellij.ui.dsl.listCellRenderer.textListCellRenderer
import io.github.srcdbgr.cfc.CfcBundle
import io.github.srcdbgr.cfc.client.model.CfcFormat
import org.jetbrains.annotations.Nls
import javax.swing.ListCellRenderer

/** The names of the formats as the UI shows them. */
object FormatNames {
    /** Renders a format by its name, for a combo box. */
    fun renderer(): ListCellRenderer<CfcFormat?> = textListCellRenderer { format -> format?.let(::of) }

    @Nls
    fun of(format: CfcFormat): String = when (format) {
        CfcFormat.PLAIN -> CfcBundle.message("format.plain")
        CfcFormat.MARKDOWN -> CfcBundle.message("format.markdown")
        CfcFormat.XML -> CfcBundle.message("format.xml")
    }
}
