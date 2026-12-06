package io.github.srcdbgr.cfc.client.process

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class ChunkPipeTest {
    @Test
    fun `what is written in chunks is read as one stream, to its end`() {
        val pipe = ChunkPipe()
        val writer = thread {
            listOf("{\"a\":", "", "[1,2", ",3]}", "\n").forEach(pipe::write)
            pipe.end()
        }

        assertEquals("{\"a\":[1,2,3]}\n", pipe.reader.readText())
        writer.join(5_000)
        assertEquals("the end stays the end", -1, pipe.reader.read())
    }

    @Test
    fun `a writer that is ahead waits for the reader, so that nothing piles up`() {
        val pipe = ChunkPipe(capacity = 2)
        val written = CountDownLatch(10)
        val writer = thread {
            repeat(10) {
                pipe.write("chunk $it;")
                written.countDown()
            }
            pipe.end()
        }

        assertFalse("the writer got ahead of a reader that reads nothing", written.await(400, TimeUnit.MILLISECONDS))
        assertTrue(written.count >= 7)

        assertEquals((0 until 10).joinToString("") { "chunk $it;" }, pipe.reader.readText())
        writer.join(5_000)
    }

    @Test
    fun `a reader that is done lets the writer go on, and reads no more`() {
        val pipe = ChunkPipe(capacity = 2)
        val writer = thread {
            repeat(1_000) { pipe.write("y\n") }
            pipe.end()
        }
        assertEquals('y'.code, pipe.reader.read())

        pipe.reader.close()

        writer.join(5_000)
        assertFalse("the writer still waits", writer.isAlive)
        assertEquals(-1, pipe.reader.read())
    }

    @Test
    fun `a chunk that looks like the end is a chunk`() {
        val pipe = ChunkPipe()
        pipe.write("\u0000")
        pipe.write("after")
        pipe.end()

        assertEquals("\u0000after", pipe.reader.readText())
    }
}
