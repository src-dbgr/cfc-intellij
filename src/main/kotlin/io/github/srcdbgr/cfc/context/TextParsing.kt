package io.github.srcdbgr.cfc.context

/**
 * A size as a person writes it and as cfc reads a `SIZE`: a number of bytes, optionally followed
 * by `K`, `M` or `G` (powers of 1024). The plugin parses it to validate a field while it is typed
 * and hands cfc the number of bytes.
 */
object SizeText {
    private val PATTERN = Regex("""(\d+)\s*([KMG])?(?:I?B)?""", RegexOption.IGNORE_CASE)

    /** @return the number of bytes; `null` if [text] is no size (or one beyond what a `Long` holds) */
    fun parse(text: String): Long? {
        val match = PATTERN.matchEntire(text.trim()) ?: return null
        val number = match.groupValues[1].toLongOrNull() ?: return null
        val shift = when (match.groupValues[2].uppercase()) {
            "K" -> 10
            "M" -> 20
            "G" -> 30
            else -> 0
        }
        return if (number <= Long.MAX_VALUE shr shift) number shl shift else null
    }

    /** The shortest text [parse] reads back to exactly [bytes]. */
    fun format(bytes: Long): String = when {
        bytes > 0 && bytes % (1L shl 30) == 0L -> "${bytes shr 30}G"
        bytes > 0 && bytes % (1L shl 20) == 0L -> "${bytes shr 20}M"
        bytes > 0 && bytes % (1L shl 10) == 0L -> "${bytes shr 10}K"
        else -> bytes.toString()
    }
}

/**
 * A list in one text field: its items are separated by commas or line ends; blanks around an item
 * do not count.
 *
 * A comma that belongs to an item is written `\,`, and stays written so in the item: the items are
 * patterns in gitignore syntax, where a backslash before a character means that character.
 */
object ListText {
    private val SEPARATOR = Regex("""(?<!\\),|\n""")

    fun parse(text: String): List<String> = text.split(SEPARATOR).map { it.trim() }.filter { it.isNotEmpty() }

    fun format(items: List<String>): String = items.joinToString(", ")
}
