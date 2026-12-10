package io.github.srcdbgr.cfc.ui

import com.intellij.ui.components.JBLabel
import org.jetbrains.annotations.Nls
import javax.swing.JComponent
import javax.swing.SwingConstants
import javax.swing.table.DefaultTableCellRenderer

/*
 * Components whose text is text. Swing takes a text that begins with `<html>` for HTML and renders
 * it (pictures it names are loaded); a component that shows what somebody else wrote (the name of
 * a file, what a program said) must not. So the plugin makes its labels, buttons and cell renderers
 * here and nowhere else (`ForeignTextRuleTest` keeps that): a kind of component that is needed and
 * not here yet gets its factory here. Tooltips are another matter: the IDE reads them as HTML
 * always, so their text is escaped (`Presentation.tooltip`).
 */

/**
 * Tells a component that somebody else made (a cell of the UI DSL) that its text is text. To be
 * called before the component is given a text that is not the plugin's own.
 */
fun <T : JComponent> T.plainText(): T = apply { putClientProperty("html.disable", true) }

/** A label whose text is text, whatever it is set to later. */
fun plainLabel(@Nls text: String = ""): JBLabel = JBLabel().plainText().also { it.text = text }

/** The renderer of a cell of a table whose text is text. */
open class PlainTableCellRenderer(alignment: Int = SwingConstants.LEADING) : DefaultTableCellRenderer() {
    init {
        horizontalAlignment = alignment
        plainText()
    }
}
