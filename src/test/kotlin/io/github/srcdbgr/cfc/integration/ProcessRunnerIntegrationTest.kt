package io.github.srcdbgr.cfc.integration

import com.intellij.testFramework.ApplicationRule
import io.github.srcdbgr.cfc.client.args.CfcInvocation
import io.github.srcdbgr.cfc.client.process.PlatformProcessRunner
import io.github.srcdbgr.cfc.client.process.ProcessObserver
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.ClassRule
import org.junit.Test
import java.io.Reader
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * How the runner ends a process that does not behave as cfc does: one that never reads its
 * standard input, one that never ends. The processes are those of a Unix shell; what the runner
 * does on Windows where it differs (Ctrl-C) cannot be played with them.
 */
class ProcessRunnerIntegrationTest {
    companion object {
        @ClassRule
        @JvmField
        val application = ApplicationRule()

        /** How a process is seen to have ended that SIGTERM ended: 128 and the number of the signal. */
        const val SIGTERM_EXIT = 143
    }

    private val shell = Path.of("/bin/sh")
    private val killed = CopyOnWriteArrayList<Long>()
    private val observer = object : ProcessObserver {
        override fun onKilled(pid: Long) {
            killed += pid
        }
    }

    @Before
    fun needsShell() {
        assumeTrue("needs a Unix shell", Files.isExecutable(shell))
    }

    private fun script(text: String, stdin: ByteArray? = null) = CfcInvocation(listOf("-c", text), stdin)

    /**
     * Reads the line a script writes when it is where the test wants it, says so, and reads on. A test
     * waits for that, not for an amount of time in which the script has probably got there.
     */
    private fun readingAfter(ready: CompletableDeferred<Unit>): (Reader) -> String = { reader ->
        val lines = reader.buffered()
        lines.readLine()
        ready.complete(Unit)
        lines.readText()
    }

    @Test
    fun `cancelling ends a process that does not read the selection it is being handed`() = runBlocking<Unit> {
        // Far more than a pipe holds, to a process that reads none of it: the write blocks, and stays blocked
        // until the process is gone. The grace period is longer than the test waits: the test passes only if
        // the process ended because it was asked to, and not because it was killed after the period.
        val selection = ByteArray(4 * 1024 * 1024) { 'x'.code.toByte() }
        val runner = PlatformProcessRunner(gracePeriod = 120.seconds, killPeriod = 5.seconds)
        val ready = CompletableDeferred<Unit>()
        val run = CoroutineScope(Dispatchers.Default).async {
            runner.run(shell, script("echo ready; exec sleep 300", selection), observer, readingAfter(ready))
        }
        withTimeout(60.seconds) { ready.await() }

        withTimeout(60.seconds) { run.cancelAndJoin() }

        assertTrue(run.isCancelled)
        // sleep does not exit with 130 on SIGTERM as cfc does: it could not have tidied up, and the observer hears of it.
        assertEquals(1, killed.size)
        assertFalse("the process is gone", ProcessHandle.of(killed.single()).map { it.isAlive }.orElse(false))
    }

    @Test
    fun `a process that ignores the request to end is killed after the grace period`() = runBlocking<Unit> {
        val runner = PlatformProcessRunner(gracePeriod = 1.seconds, killPeriod = 30.seconds)
        val ready = CompletableDeferred<Unit>()
        // "ready" is written when the signals are ignored already; what is ignored stays ignored in sleep.
        val run = CoroutineScope(Dispatchers.Default).async {
            runner.run(shell, script("trap '' TERM INT; echo ready; exec sleep 300"), observer, readingAfter(ready))
        }
        withTimeout(60.seconds) { ready.await() }

        val started = TimeSource.Monotonic.markNow()
        withTimeout(60.seconds) { run.cancelAndJoin() }

        // Not before the period was over: only a kill ends this process, and that comes after the period.
        assertTrue(started.elapsedNow() >= 1.seconds)
        assertEquals(1, killed.size)
        assertFalse(ProcessHandle.of(killed.single()).map { it.isAlive }.orElse(false))
    }

    @Test
    fun `a process whose output could not be read is ended, not waited for`() = runBlocking<Unit> {
        // As above: a grace period the test does not wait for, so the process ended because it was asked to.
        val runner = PlatformProcessRunner(gracePeriod = 120.seconds, killPeriod = 5.seconds)

        val result = withTimeout(60.seconds) {
            // exec: the shell becomes the process that sleeps, so there is one process, and it is the one asked to end.
            runner.run(shell, script("echo junk; exec sleep 300"), observer) { reader ->
                reader.read()
                error("this is no JSON")
            }
        }

        assertTrue(result.output.isFailure)
        assertEquals("this is no JSON", result.output.exceptionOrNull()?.message)
        assertEquals(SIGTERM_EXIT, result.exitCode)
        assertEquals(1, killed.size)
    }

    @Test
    fun `a process that ended is not waited for because another still holds its output open`() = runBlocking<Unit> {
        // The shell starts a process that ignores the request to end and writes its own pid, then waits for it.
        // Asked to end, the shell ends; what it started lives on and holds the pipes of the shell open, so
        // the output never ends. The periods are longer than the test waits: the result is there because
        // the shell has exited, and for no other reason.
        val runner = PlatformProcessRunner(gracePeriod = 120.seconds, killPeriod = 120.seconds)
        var survivor: Long? = null

        try {
            val result = withTimeout(60.seconds) {
                runner.run(shell, script("""/bin/sh -c 'trap "" TERM; echo ${'$'}${'$'}; exec sleep 300' & wait"""), observer) { reader ->
                    survivor = reader.buffered().readLine().trim().toLong()
                    error("this is no JSON")
                }
            }

            assertEquals("this is no JSON", result.output.exceptionOrNull()?.message)
            assertEquals(SIGTERM_EXIT, result.exitCode)
            assertEquals(1, killed.size)
            assertTrue("what the shell started is still there", ProcessHandle.of(survivor!!).map { it.isAlive }.orElse(false))
        } finally {
            survivor?.let { pid -> ProcessHandle.of(pid).ifPresent { it.destroyForcibly() } }
        }
    }

    @Test
    fun `a process that ended by itself is not ended again because another still holds its output open`() = runBlocking<Unit> {
        // The shell leaves a process behind that holds its pipes, writes a line and exits with 3. The line is
        // read; the end of the output never comes. After the grace period the exit of the shell is the result.
        val runner = PlatformProcessRunner(gracePeriod = 1.seconds, killPeriod = 120.seconds)
        var survivor: Long? = null

        try {
            val result = withTimeout(60.seconds) {
                runner.run(shell, script("""/bin/sh -c 'echo ${'$'}${'$'}; exec sleep 300' & exit 3"""), observer) { reader ->
                    reader.buffered().readLine().trim().toLong().also { survivor = it }
                }
            }

            assertEquals(survivor, result.output.getOrThrow())
            assertEquals(3, result.exitCode)
            assertEquals("nobody was killed", emptyList<Long>(), killed.toList())
        } finally {
            survivor?.let { pid -> ProcessHandle.of(pid).ifPresent { it.destroyForcibly() } }
        }
    }

    @Test
    fun `a process that has written its output and does not end is given the grace period, then ended`() = runBlocking<Unit> {
        val runner = PlatformProcessRunner(gracePeriod = 1.seconds, killPeriod = 5.seconds)

        val result = withTimeout(15.seconds) { runner.run(shell, script("echo done; exec sleep 60"), observer) { it.buffered().readLine() } }

        assertEquals("done", result.output.getOrThrow())
        assertTrue("exit code ${result.exitCode}", result.exitCode != 0)
    }

    @Test
    fun `a process that ends by itself is not touched, and what it wrote and how it ended is the result`() = runBlocking<Unit> {
        val runner = PlatformProcessRunner()
        val lines = CopyOnWriteArrayList<String>()
        val listening = object : ProcessObserver {
            override fun onStderrLine(line: String) {
                lines += line
            }

            override fun onKilled(pid: Long) {
                killed += pid
            }
        }

        val result = runner.run(shell, script("cat; echo to-stderr >&2; exit 3", "from stdin".toByteArray()), listening) { it.readText() }

        assertEquals("from stdin", result.output.getOrThrow())
        assertEquals(3, result.exitCode)
        assertEquals(listOf("to-stderr"), lines.toList())
        assertEquals(emptyList<Long>(), killed.toList())
    }
}
