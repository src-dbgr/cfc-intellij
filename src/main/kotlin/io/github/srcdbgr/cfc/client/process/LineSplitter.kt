package io.github.srcdbgr.cfc.client.process

/**
 * Puts the chunks a process writes back together into lines: a chunk may end in the middle of a
 * line, and may hold several. Line ends are `\n` or `\r\n`. Not thread-safe; one per stream.
 */
internal class LineSplitter(private val onLine: (String) -> Unit) {
    private val pending = StringBuilder()

    fun append(chunk: CharSequence) {
        var start = 0
        while (true) {
            val end = chunk.indexOf('\n', start)
            if (end < 0) break
            pending.append(chunk, start, end)
            emit()
            start = end + 1
        }
        pending.append(chunk, start, chunk.length)
    }

    /** Hands over what is left when the stream has ended without a line end. */
    fun finish() {
        if (pending.isNotEmpty()) emit()
    }

    private fun emit() {
        if (pending.isNotEmpty() && pending[pending.length - 1] == '\r') pending.setLength(pending.length - 1)
        val line = pending.toString()
        pending.setLength(0)
        onLine(line)
    }
}
