package io.github.srcdbgr.cfc.context

/**
 * The rule for text that somebody else wrote and a person is to read: the name of a file or of a
 * branch in a repository, what a program said. One rule, for whoever suggests such a text
 * ([BaseBranch]) and whoever shows one (`Presentation`).
 *
 * It is a rule about characters, which are code points: a character beyond the first 65,536 takes
 * two places of a `String`, and neither of the two says what it is.
 */
object ForeignText {
    /**
     * Whether a character does not show, or makes the text around it show as another text than it
     * is:
     *
     * - the control characters (a line end, a tab, an escape);
     * - the format characters of Unicode: those that turn the direction of writing, those of no
     *   width, the byte order mark, the soft hyphen, and the tag characters (U+E0001, U+E0020 to
     *   U+E007F), in which a text can be written that nobody sees;
     * - the separators of lines and paragraphs;
     * - the fillers: characters that are letters or symbols by their category and show as nothing
     *   ([FILLERS]).
     *
     * The two joiners (U+200C, U+200D) are among the format characters, and so unseen by this rule;
     * where they are in their place, between two characters that show, a text may keep them
     * ([isJoiner]).
     */
    fun isUnseen(codePoint: Int): Boolean = Character.isISOControl(codePoint) || codePoint in FILLERS || when (Character.getType(codePoint).toByte()) {
        Character.FORMAT, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR -> true
        else -> false
    }

    /**
     * The zero width joiner and non-joiner. Scripts need them between two letters (Persian, the
     * scripts of India), and a family or a flag is several pictures joined by them. Anywhere else
     * (at the beginning or the end of a text, beside a blank, one after another) they join nothing
     * and are characters nobody sees.
     */
    fun isJoiner(codePoint: Int): Boolean = codePoint == 0x200C || codePoint == 0x200D

    /** Hangul fillers (U+115F, U+1160, U+3164, U+FFA0) and the empty pattern of Braille (U+2800). */
    private val FILLERS = setOf(0x115F, 0x1160, 0x3164, 0xFFA0, 0x2800)
}
