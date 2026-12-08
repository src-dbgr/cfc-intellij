package io.github.srcdbgr.cfc.ui

import javax.swing.JComponent

/**
 * Tells a label, a button or a cell that its text is text. Swing takes a text that begins with
 * `<html>` for HTML and renders it (pictures it names are loaded); a component that shows what
 * somebody else wrote (the name of a file, what a program said) must not. Tooltips are another
 * matter: the IDE reads them as HTML always, so their text is escaped (`Presentation.tooltip`).
 */
fun <T : JComponent> T.plainText(): T = apply { putClientProperty("html.disable", true) }
