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
 * A number of tokens as a person writes it and as cfc reads `TOKENS`: a number, optionally
 * followed by `k` or `M` (powers of ten, as the windows of the models are named: `100k` is
 * 100,000 tokens).
 */
object TokenText {
    private val PATTERN = Regex("""(\d+)\s*([KM])?""", RegexOption.IGNORE_CASE)

    /** @return the number of tokens; `null` if [text] is none (or one beyond what a `Long` holds) */
    fun parse(text: String): Long? {
        val match = PATTERN.matchEntire(text.trim()) ?: return null
        val number = match.groupValues[1].toLongOrNull() ?: return null
        val factor = when (match.groupValues[2].uppercase()) {
            "K" -> THOUSAND
            "M" -> MILLION
            else -> 1
        }
        return if (number <= Long.MAX_VALUE / factor) number * factor else null
    }

    /** The shortest text [parse] reads back to exactly [tokens]. */
    fun format(tokens: Long): String = when {
        tokens > 0 && tokens % MILLION == 0L -> "${tokens / MILLION}M"
        tokens > 0 && tokens % THOUSAND == 0L -> "${tokens / THOUSAND}k"
        else -> tokens.toString()
    }

    private const val THOUSAND = 1_000L
    private const val MILLION = 1_000_000L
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
