package io.github.srcdbgr.cfc.client.process

import java.io.Reader
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Hands the text a process writes, which arrives in chunks on one thread, to a reader on another
 * as a stream. It holds a bounded number of chunks: a writer that is ahead of the reader waits,
 * so the process is read only as fast as its output is used, and nothing piles up.
 *
 * When the reader is done with the stream ([discard], or closing [reader]) the rest is thrown away
 * as it comes, so that the writer never waits for a reader that is gone.
 */
internal class ChunkPipe(capacity: Int = DEFAULT_CAPACITY) {
    private val chunks = ArrayBlockingQueue<String>(capacity)

    @Volatile
    private var discarding = false

    /** Called by the writing thread, in order. Waits while the pipe is full. */
    fun write(chunk: String) {
        if (chunk.isEmpty()) return
        put(chunk)
    }

    /** No more is coming: the reader reads what is left and then meets the end of the stream. */
    fun end() {
        put(END)
    }

    /** The reader wants no more: what is in the pipe and what still comes is dropped. */
    fun discard() {
        discarding = true
        chunks.clear()
    }

    private fun put(chunk: String) {
        while (!discarding) {
            if (chunks.offer(chunk, POLL_MILLIS, TimeUnit.MILLISECONDS)) return
        }
    }

    /** The reading end; for one thread. */
    val reader: Reader = object : Reader() {
        private var current = ""
        private var position = 0
        private var ended = false

        override fun read(buffer: CharArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            if (discarding || !fill()) return -1
            val count = minOf(length, current.length - position)
            current.toCharArray(buffer, offset, position, position + count)
            position += count
            return count
        }

        /** Makes sure there is something to read; `false` at the end of the stream. */
        private fun fill(): Boolean {
            while (position >= current.length) {
                if (ended || discarding) return false
                val next = chunks.poll(POLL_MILLIS, TimeUnit.MILLISECONDS) ?: continue
                // The end is told apart by identity: a process may well write the same characters.
                if (next === END) {
                    ended = true
                    return false
                }
                current = next
                position = 0
            }
            return true
        }

        override fun close() {
            discard()
        }
    }

    private companion object {
        /** In chunks, which the platform delivers at up to a few thousand characters each. */
        const val DEFAULT_CAPACITY = 64
        const val POLL_MILLIS = 100L

        @Suppress("StringOperationCanBeSimplified") // a string of its own, so that no chunk is this one
        val END = String(charArrayOf('\u0000'))
    }
}
