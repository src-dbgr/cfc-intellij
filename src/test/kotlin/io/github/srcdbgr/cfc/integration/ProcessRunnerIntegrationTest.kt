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
import java.io.Reader
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.io.path.deleteIfExists
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * How the runner ends a process that does not behave as cfc does: one that never reads its
 * standard input, one that never ends. The processes are those of a Unix shell; what the runner
 * does on Windows where it differs (Ctrl-C) cannot be played with them.
 *
 * Where a shell leaves a process behind that outlives it, it is the shell that writes which one
 * (`$!`), before it ends, and never the process that is left: when a process has exited, the JDK
 * reads what is in its pipes and closes them, unless a read is waiting in them at that moment. What
 * the one left behind writes afterwards is read or is not, as the threads happen to run; what the
 * shell wrote before its end is read always.
 */
class ProcessRunnerIntegrationTest {
    companion object {
        @ClassRule
        @JvmField
        val application = ApplicationRule()

        /** How a process is seen to have ended that SIGTERM ended: 128 and the number of the signal. */
        const val SIGTERM_EXIT = 143

        /** And one that was killed. */
        const val SIGKILL_EXIT = 137
    }

    private val shell = Path.of("/bin/sh")
    /** The processes the observer was told could not tidy up: killed, or dead before they could be asked to end. */
    private val untidy = CopyOnWriteArrayList<Long>()
    private val stderrLines = CopyOnWriteArrayList<String>()
    private val observer = object : ProcessObserver {
        override fun onStderrLine(line: String) {
            stderrLines += line
        }

        override fun onLeftUntidy(pid: Long) {
            untidy += pid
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
        assertEquals(1, untidy.size)
        assertFalse("the process is gone", ProcessHandle.of(untidy.single()).map { it.isAlive }.orElse(false))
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
        assertEquals(1, untidy.size)
        assertFalse(ProcessHandle.of(untidy.single()).map { it.isAlive }.orElse(false))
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
        assertEquals(1, untidy.size)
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
            assertEquals(1, untidy.size)
            assertTrue("what the shell started is still there", ProcessHandle.of(survivor!!).map { it.isAlive }.orElse(false))
        } finally {
            survivor?.let { pid -> ProcessHandle.of(pid).ifPresent { it.destroyForcibly() } }
        }
    }

    @Test
    fun `a process that ended by itself is the result at once, though another still holds its output open`() = runBlocking<Unit> {
        // The shell leaves a process behind that holds its pipes, writes which one, and exits with 3. The line
        // is read; the end of the output need not come. The grace period is longer than the test waits: the
        // result is there because the shell has exited. Its run was not to be ended, so nothing is tidied up.
        val runner = PlatformProcessRunner(gracePeriod = 120.seconds, killPeriod = 120.seconds, drainPeriod = 1.seconds)
        var survivor: Long? = null

        try {
            val result = withTimeout(60.seconds) {
                runner.run(shell, script("""sleep 300 & echo ${'$'}!; exit 3"""), observer) { reader ->
                    reader.buffered().readLine().trim().toLong().also { survivor = it }
                }
            }

            assertEquals(survivor, result.output.getOrThrow())
            assertEquals(3, result.exitCode)
            assertEquals(emptyList<Long>(), untidy.toList())
        } finally {
            survivor?.let { pid -> ProcessHandle.of(pid).ifPresent { it.destroyForcibly() } }
        }
    }

    @Test
    fun `a process that had died before its run was ended is tidied up after`() = runBlocking<Unit> {
        // The shell writes its pid and that of a process it leaves behind, which holds its pipes, and dies (as
        // a cfc that crashes while it writes would). What it wrote is found wanting only when it is dead: the
        // run is to be ended, there is nobody left to ask, and the observer hears that this process tidied up nothing.
        val runner = PlatformProcessRunner(gracePeriod = 120.seconds, killPeriod = 120.seconds)
        var shellPid: Long? = null
        var survivor: Long? = null

        try {
            val result = withTimeout(60.seconds) {
                runner.run(shell, script("""sleep 300 & echo ${'$'}${'$'} ${'$'}!; kill -KILL ${'$'}${'$'}"""), observer) { reader ->
                    val (pid, left) = reader.buffered().readLine().trim().split(' ').map(String::toLong)
                    shellPid = pid
                    survivor = left
                    ProcessHandle.of(pid).ifPresent { it.onExit().get(60, TimeUnit.SECONDS) }
                    error("this is no JSON")
                }
            }

            assertEquals("this is no JSON", result.output.exceptionOrNull()?.message)
            assertEquals(SIGKILL_EXIT, result.exitCode)
            assertEquals(listOf(shellPid), untidy.toList())
        } finally {
            survivor?.let { pid -> ProcessHandle.of(pid).ifPresent { it.destroyForcibly() } }
        }
    }

    @Test
    fun `what a process that outlives the run still writes is not listened to`() = runBlocking<Unit> {
        // The process the shell leaves behind (the shell writes which one) writes to standard error when the
        // test tells it to (a file appears), which is after the run, and says when it has written (another file).
        val directory = Files.createTempDirectory("cfc-runner")
        val go = directory.resolve("go")
        val written = directory.resolve("written")
        val runner = PlatformProcessRunner(gracePeriod = 120.seconds, killPeriod = 120.seconds, drainPeriod = 1.seconds)
        // (A pipe nobody reads any more is not to end it before it has said so.)
        val inner = """trap "" PIPE; echo during >&2; until [ -e "${'$'}0" ]; do sleep 0.05; done; echo after >&2; : > "${'$'}1"; exec sleep 300"""
        var survivor: Long? = null

        try {
            val result = withTimeout(60.seconds) {
                runner.run(shell, script("""/bin/sh -c '$inner' "$go" "$written" & echo ${'$'}!; exit 0"""), observer) { reader ->
                    reader.buffered().readLine().trim().toLong().also { survivor = it }
                }
            }
            assertEquals(0, result.exitCode)

            Files.createFile(go)
            withTimeout(60.seconds) { while (!Files.exists(written)) delay(20) }
            // The line is in the pipe now. Whether it is passed on is up to a thread of the platform; it is
            // given a moment, in which a listener that was not removed would hear it.
            delay(500)

            assertFalse("after" in stderrLines)
        } finally {
            survivor?.let { pid -> ProcessHandle.of(pid).ifPresent { it.destroyForcibly() } }
            go.deleteIfExists()
            written.deleteIfExists()
            directory.deleteIfExists()
        }
    }

    @Test
    fun `a process that has written its output and does not end is given the grace period, then ended`() = runBlocking<Unit> {
        val runner = PlatformProcessRunner(gracePeriod = 1.seconds, killPeriod = 120.seconds)
        val started = TimeSource.Monotonic.markNow()

        val result = withTimeout(60.seconds) { runner.run(shell, script("echo done; exec sleep 300"), observer) { it.buffered().readLine() } }

        assertEquals("done", result.output.getOrThrow())
        assertTrue("not before the period was over", started.elapsedNow() >= 1.seconds)
        // Asked to end, and ended for that: not killed (that would be 137, after a wait this test does not make).
        assertEquals(SIGTERM_EXIT, result.exitCode)
        assertEquals("sleep cannot tidy up as cfc does", 1, untidy.size)
        assertFalse(ProcessHandle.of(untidy.single()).map { it.isAlive }.orElse(false))
    }

    @Test
    fun `a process that ends by itself is not touched, and what it wrote and how it ended is the result`() = runBlocking<Unit> {
        val runner = PlatformProcessRunner()
        val result = runner.run(shell, script("cat; echo to-stderr >&2; exit 3", "from stdin".toByteArray()), observer) { it.readText() }

        assertEquals("from stdin", result.output.getOrThrow())
        assertEquals(3, result.exitCode)
        assertEquals(listOf("to-stderr"), stderrLines.toList())
        assertEquals(emptyList<Long>(), untidy.toList())
    }
}
