package io.github.srcdbgr.cfc.client.process

/**
 * Puts the chunks a process writes back together into lines: a chunk may end in the middle of a
 * line, and may hold several. Line ends are `\n` or `\r\n`. A line is cut off at [maxLineLength]
 * characters, so that a program that never writes a line end cannot fill the memory. Not
 * thread-safe; one per stream.
 */
internal class LineSplitter(private val maxLineLength: Int = DEFAULT_MAX_LINE_LENGTH, private val onLine: (String) -> Unit) {
    private val pending = StringBuilder()

    fun append(chunk: CharSequence) {
        var start = 0
        while (true) {
            val end = chunk.indexOf('\n', start)
            if (end < 0) break
            keep(chunk, start, end)
            emit()
            start = end + 1
        }
        keep(chunk, start, chunk.length)
    }

    /** Hands over what is left when the stream has ended without a line end. */
    fun finish() {
        if (pending.isNotEmpty()) emit()
    }

    private fun keep(chunk: CharSequence, start: Int, end: Int) {
        val room = maxLineLength - pending.length
        if (room > 0) pending.append(chunk, start, minOf(end, start + room))
    }

    private fun emit() {
        if (pending.isNotEmpty() && pending[pending.length - 1] == '\r') pending.setLength(pending.length - 1)
        val line = pending.toString()
        pending.setLength(0)
        onLine(line)
    }

    private companion object {
        const val DEFAULT_MAX_LINE_LENGTH = 64 * 1024
    }
}
