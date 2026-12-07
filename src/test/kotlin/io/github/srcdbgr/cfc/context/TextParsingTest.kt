package io.github.srcdbgr.cfc.context

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TextParsingTest {
    @Test
    fun `a size is a number of bytes, optionally with K, M or G as powers of 1024`() {
        assertEquals(0L, SizeText.parse("0"))
        assertEquals(1500L, SizeText.parse("1500"))
        assertEquals(512L * 1024, SizeText.parse("512K"))
        assertEquals(4L * 1024 * 1024, SizeText.parse("4M"))
        assertEquals(2L * 1024 * 1024 * 1024, SizeText.parse("2G"))
    }

    @Test
    fun `a size is read as people write it`() {
        assertEquals(4L * 1024 * 1024, SizeText.parse(" 4m "))
        assertEquals(4L * 1024 * 1024, SizeText.parse("4 MB"))
        assertEquals(4L * 1024 * 1024, SizeText.parse("4MiB"))
        assertEquals(10L, SizeText.parse("10B"))
    }

    @Test
    fun `what is no size is none`() {
        listOf("", "M", "-1", "1.5M", "4T", "four", "4 M B", "99999999999999999999", "9999999999999G").forEach {
            assertNull(it, SizeText.parse(it))
        }
    }

    @Test
    fun `a size is written the shortest way that reads back exactly`() {
        listOf(0L, 1L, 1023L, 1024L, 1536L, 8L * 1024 * 1024, 3L * 1024 * 1024 * 1024, Long.MAX_VALUE).forEach { bytes ->
            assertEquals(bytes, SizeText.parse(SizeText.format(bytes)))
        }
        assertEquals("8M", SizeText.format(8L * 1024 * 1024))
        assertEquals("1536", SizeText.format(1536))
    }

    @Test
    fun `a list is separated by commas or line ends, and blanks around an item do not count`() {
        assertEquals(listOf("kt", "md", "my file.txt"), ListText.parse(" kt, md ,\n my file.txt ,, "))
        assertEquals(emptyList<String>(), ListText.parse("  "))
        assertEquals("src/, *.md", ListText.format(listOf("src/", "*.md")))
        assertEquals(listOf("src/", "*.md"), ListText.parse(ListText.format(listOf("src/", "*.md"))))
    }

    @Test
    fun `a comma that belongs to a pattern is written with a backslash, as gitignore syntax has it`() {
        assertEquals(listOf("""notes\, drafts/""", "*.md"), ListText.parse("""notes\, drafts/, *.md"""))
        assertEquals(listOf("""a\,b"""), ListText.parse(ListText.format(listOf("""a\,b"""))))
    }
    @Test
    fun `a number of tokens is a number, optionally with k or M as powers of ten`() {
        assertEquals(8000L, TokenText.parse("8000"))
        assertEquals(100_000L, TokenText.parse("100k"))
        assertEquals(100_000L, TokenText.parse(" 100 K "))
        assertEquals(2_000_000L, TokenText.parse("2M"))
        assertEquals(0L, TokenText.parse("0"))
    }

    @Test
    fun `what is no number of tokens is none`() {
        listOf("", "k", "1.5k", "-1", "100kb", "1G", "many", "9223372036854775807k").forEach { text ->
            assertNull(text, TokenText.parse(text))
        }
    }

    @Test
    fun `a number of tokens is written the shortest way that reads back exactly`() {
        mapOf(100_000L to "100k", 1_000_000L to "1M", 1_500_000L to "1500k", 99_500L to "99500", 150L to "150", 0L to "0").forEach { (tokens, text) ->
            assertEquals(text, TokenText.format(tokens))
            assertEquals(tokens, TokenText.parse(text))
        }
    }
}
