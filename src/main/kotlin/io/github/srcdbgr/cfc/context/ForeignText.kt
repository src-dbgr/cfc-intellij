package io.github.srcdbgr.cfc.context

/**
 * The rule for text that somebody else wrote and a person is to read: the name of a file or of a
 * branch in a repository, what a program said. One rule, for whoever suggests such a text
 * ([BaseBranch]) and whoever shows one (`Presentation`).
 */
object ForeignText {
    /**
     * Whether a character does not show, or makes the text around it show as another text than it
     * is: the control characters (a line end, a tab, an escape), the format characters of Unicode
     * (those that turn the direction of writing, those of no width, the byte order mark, the soft
     * hyphen), and the separators of lines and paragraphs.
     */
    fun isUnseen(character: Char): Boolean = character.isISOControl() || when (Character.getType(character).toByte()) {
        Character.FORMAT, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR -> true
        else -> false
    }
}
