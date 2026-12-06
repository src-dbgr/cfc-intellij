package io.github.srcdbgr.cfc.client.binary

import io.github.srcdbgr.cfc.client.args.CfcInvocation
import io.github.srcdbgr.cfc.client.exec.CfcExecutor
import io.github.srcdbgr.cfc.client.model.BinaryProblem
import io.github.srcdbgr.cfc.client.model.CfcBinaryException
import io.github.srcdbgr.cfc.client.process.CfcProcessRunner
import io.github.srcdbgr.cfc.client.process.ProcessObserver
import io.github.srcdbgr.cfc.client.process.ProcessResult
import io.github.srcdbgr.cfc.testing.FakeProcessRunner
import io.github.srcdbgr.cfc.testing.Fixtures
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.Reader
import java.nio.file.Path
import kotlin.time.Duration.Companion.milliseconds

class CfcBinaryVerifierTest {
    private val executable = Path.of("/opt/cfc")
    private val path = executable.toString()

    private fun verify(runner: FakeProcessRunner) = runBlocking { CfcBinaryVerifier(CfcExecutor(runner)).verify(executable) }

    private fun problem(exitCode: Int, stdout: String): BinaryProblem =
        assertThrows(CfcBinaryException::class.java) { verify(FakeProcessRunner.answering(exitCode, stdout)) }.problem

    @Test
    fun `cfc 0_6_0 is accepted, and asked for nothing but its version`() {
        val runner = FakeProcessRunner.answering(0, Fixtures.text("version.json"))

        val version = verify(runner)

        assertEquals("0.6.0", version.version)
        assertEquals(listOf("version", "--json"), runner.calls.single().invocation.arguments)
    }

    @Test
    fun `a later cfc with more commands, formats and features is accepted`() {
        val later = Fixtures.text("version.json")
            .replace("\"0.6.0\"", "\"0.9.0\"")
            .replace("\"include_document\"", "\"include_document\",\"something_new\"")
            .replace("\"xml\"", "\"xml\",\"yaml\"")

        assertEquals("0.9.0", verify(FakeProcessRunner.answering(0, later)).version)
    }

    @Test
    fun `another schema version is incompatible, and says which`() {
        val next = Fixtures.text("version.json").replace("\"schema_version\":1", "\"schema_version\":2")

        assertEquals(BinaryProblem.IncompatibleSchema(path, found = 2, supported = 1), problem(0, next))
    }

    @Test
    fun `a cfc without an ability the plugin relies on is refused, and says what is missing`() {
        val older = Fixtures.text("version.json").replace("\"files_from\",\"progress\",", "")

        assertEquals(BinaryProblem.MissingFeatures(path, "0.6.0", setOf("files_from", "progress")), problem(0, older))
    }

    @Test
    fun `a cfc from before the command existed takes the word for a project and fails`() {
        val answer = """{"schema_version":1,"error":{"kind":"io","message":"I/O error for path version: No such file or directory (os error 2)","path":"version"}}"""

        val problem = problem(1, answer) as BinaryProblem.NotRunnable

        assertEquals(path, problem.path)
        assertTrue(problem.detail.contains("No such file or directory"))
    }

    @Test
    fun `a program that is no cfc is not runnable`() {
        assertTrue(problem(0, "Hello, world") is BinaryProblem.NotRunnable)
        assertTrue(problem(1, "") is BinaryProblem.NotRunnable)
    }

    @Test
    fun `a program that writes without end is not runnable, and is not read to its end`() {
        val endless = "{\"schema_version\":1,\"noise\":\"" + "y".repeat(2_000_000)

        assertTrue(problem(0, endless) is BinaryProblem.NotRunnable)
        assertTrue(problem(0, "y\n".repeat(1_000_000)) is BinaryProblem.NotRunnable)
    }

    @Test
    fun `a program that does not answer is given up on`() {
        val hanging = CfcExecutor(
            object : CfcProcessRunner {
                override suspend fun <T> run(
                    executable: Path,
                    invocation: CfcInvocation,
                    observer: ProcessObserver,
                    readStdout: (Reader) -> T,
                ): ProcessResult<T> {
                    delay(60_000)
                    error("not reached")
                }
            },
        )
        val verifier = CfcBinaryVerifier(hanging, timeout = 50.milliseconds)

        val problem = assertThrows(CfcBinaryException::class.java) { runBlocking { verifier.verify(executable) } }.problem

        assertTrue(problem is BinaryProblem.NotRunnable)
    }
}
