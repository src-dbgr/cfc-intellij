package io.github.srcdbgr.cfc.client.json

import io.github.srcdbgr.cfc.client.model.CfcOutputLimitException
import java.io.FilterReader
import java.io.Reader

/**
 * A reader that gives up beyond a number of characters: what stands between a program that writes
 * without end (a path in the settings that names something that is no cfc) and the heap. The limit
 * is one for the whole stream, or one for a stretch of it ([within]).
 */
internal class LimitedReader(reader: Reader, private var limit: Long?) : FilterReader(reader) {
    private var count = 0L

    override fun read(): Int = super.read().also { if (it >= 0) counted(1) }

    override fun read(buffer: CharArray, offset: Int, length: Int): Int =
        super.read(buffer, offset, length).also { if (it > 0) counted(it) }

    /** Reads with [stretchLimit] for what [block] reads, on top of the limit of the stream. */
    fun <T> within(stretchLimit: Long, block: () -> T): T {
        val outerLimit = limit
        val outerCount = count
        limit = if (outerLimit == null) stretchLimit else minOf(stretchLimit, outerLimit - outerCount)
        count = 0
        try {
            return block()
        } finally {
            count += outerCount
            limit = outerLimit
        }
    }

    private fun counted(characters: Int) {
        count += characters
        limit?.let { if (count > it) throw CfcOutputLimitException(it) }
    }
}
