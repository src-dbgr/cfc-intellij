package io.github.srcdbgr.cfc.integration

import com.intellij.testFramework.ApplicationRule
import io.github.srcdbgr.cfc.client.args.CfcInvocation
import io.github.srcdbgr.cfc.client.process.PlatformProcessRunner
import io.github.srcdbgr.cfc.client.process.ProcessObserver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.ClassRule
import org.junit.Test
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

    @Test
    fun `cancelling ends a process that does not read the selection it is being handed`() = runBlocking<Unit> {
        // Far more than a pipe holds, to a process that reads none of it: the write is blocked when the
        // cancellation comes, and stays blocked until the process is gone.
        val selection = ByteArray(4 * 1024 * 1024) { 'x'.code.toByte() }
        val runner = PlatformProcessRunner(gracePeriod = 5.seconds, killPeriod = 5.seconds)
        val run = CoroutineScope(Dispatchers.Default).async { runner.run(shell, script("sleep 60", selection), observer) { it.readText() } }
        delay(500)

        val started = TimeSource.Monotonic.markNow()
        withTimeout(15.seconds) { run.cancelAndJoin() }

        assertTrue(run.isCancelled)
        assertTrue("it took ${started.elapsedNow()}: the process was not asked to end at once", started.elapsedNow() < 4.seconds)
        // A shell does not exit with 130 on SIGTERM as cfc does: it could not have tidied up, and the observer hears of it.
        assertEquals(1, killed.size)
        assertFalse("the process is gone", ProcessHandle.of(killed.single()).map { it.isAlive }.orElse(false))
    }

    @Test
    fun `a process that ignores the request to end is killed after the grace period`() = runBlocking<Unit> {
        val runner = PlatformProcessRunner(gracePeriod = 1.seconds, killPeriod = 5.seconds)
        val run = CoroutineScope(Dispatchers.Default).async { runner.run(shell, script("trap '' TERM INT; sleep 60"), observer) { it.readText() } }
        delay(500)

        val started = TimeSource.Monotonic.markNow()
        withTimeout(15.seconds) { run.cancelAndJoin() }

        assertTrue(started.elapsedNow() >= 1.seconds)
        assertEquals(1, killed.size)
        assertFalse(ProcessHandle.of(killed.single()).map { it.isAlive }.orElse(false))
    }

    @Test
    fun `a process whose output could not be read is ended, not waited for`() = runBlocking<Unit> {
        val runner = PlatformProcessRunner(gracePeriod = 5.seconds, killPeriod = 5.seconds)

        val result = withTimeout(15.seconds) {
            runner.run(shell, script("echo junk; sleep 60"), observer) { reader ->
                reader.read()
                error("this is no JSON")
            }
        }

        assertTrue(result.output.isFailure)
        assertEquals("this is no JSON", result.output.exceptionOrNull()?.message)
        assertTrue("exit code ${result.exitCode}", result.exitCode != 0)
        assertEquals(1, killed.size)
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
