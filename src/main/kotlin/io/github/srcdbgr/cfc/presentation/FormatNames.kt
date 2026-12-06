package io.github.srcdbgr.cfc.presentation

import io.github.srcdbgr.cfc.CfcBundle
import io.github.srcdbgr.cfc.client.model.CfcFormat
import org.jetbrains.annotations.Nls

/** The names of the formats as the UI shows them. */
object FormatNames {
    @Nls
    fun of(format: CfcFormat): String = when (format) {
        CfcFormat.PLAIN -> CfcBundle.message("format.plain")
        CfcFormat.MARKDOWN -> CfcBundle.message("format.markdown")
        CfcFormat.XML -> CfcBundle.message("format.xml")
    }
}
