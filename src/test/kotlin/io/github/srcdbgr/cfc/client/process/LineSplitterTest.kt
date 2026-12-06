package io.github.srcdbgr.cfc.client.process

import org.junit.Assert.assertEquals
import org.junit.Test

class LineSplitterTest {
    private val lines = mutableListOf<String>()
    private val splitter = LineSplitter(onLine = lines::add)

    @Test
    fun `chunks that end anywhere are put back together into lines`() {
        listOf("{\"event\":", "\"scan\"}\n{\"eve", "nt\":\"file\"}\n", "{}", "\n").forEach(splitter::append)

        assertEquals(listOf("{\"event\":\"scan\"}", "{\"event\":\"file\"}", "{}"), lines)
    }

    @Test
    fun `a chunk may hold several lines, and empty ones`() {
        splitter.append("a\n\nb\n")

        assertEquals(listOf("a", "", "b"), lines)
    }

    @Test
    fun `a carriage return before the line end is not part of the line, also when the chunk ends between the two`() {
        splitter.append("a\r\nb\r")
        splitter.append("\nc\r\n")

        assertEquals(listOf("a", "b", "c"), lines)
    }

    @Test
    fun `what is left without a line end is handed over at the end, once`() {
        splitter.append("a\nrest")
        assertEquals(listOf("a"), lines)

        splitter.finish()
        splitter.finish()

        assertEquals(listOf("a", "rest"), lines)
    }

    @Test
    fun `a line without end is cut off, not collected, and the next line is a line again`() {
        val short = LineSplitter(maxLineLength = 8, onLine = lines::add)

        repeat(1000) { short.append("0123456789") }
        short.append("\nnext\n")

        assertEquals(listOf("01234567", "next"), lines)
    }
}
