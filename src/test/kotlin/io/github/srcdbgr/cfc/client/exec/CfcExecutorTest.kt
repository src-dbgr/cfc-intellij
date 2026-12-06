package io.github.srcdbgr.cfc.client.exec

import io.github.srcdbgr.cfc.client.model.CfcCommand
import io.github.srcdbgr.cfc.client.model.CfcErrorKind
import io.github.srcdbgr.cfc.client.model.CfcFailedException
import io.github.srcdbgr.cfc.client.model.CfcOptions
import io.github.srcdbgr.cfc.client.model.CfcProtocolException
import io.github.srcdbgr.cfc.client.model.CfcSchemaException
import io.github.srcdbgr.cfc.client.model.CfcOutputLimitException
import io.github.srcdbgr.cfc.client.model.ConcatDestination
import io.github.srcdbgr.cfc.client.model.FileFilter
import io.github.srcdbgr.cfc.client.model.ProgressEvent
import io.github.srcdbgr.cfc.testing.FakeProcessRunner
import io.github.srcdbgr.cfc.testing.Fixtures
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Path

/** The executor against a process that answers with the outputs of a real cfc. */
class CfcExecutorTest {
    private val executable = Path.of("/opt/cfc")
    private val options = CfcOptions(Path.of("/work/project"))
    private val concat = CfcCommand.Concat(options, ConcatDestination.Measure)

    private fun <R : Any> execute(runner: FakeProcessRunner, command: CfcCommand<R>, onProgress: ((ProgressEvent) -> Unit)? = null): R =
        runBlocking { CfcExecutor(runner).execute(executable, command, onProgress = onProgress) }

    @Test
    fun `a result is returned typed`() {
        val runner = FakeProcessRunner.answering(0, Fixtures.text("plan.json"))

        val plan = execute(runner, CfcCommand.Plan(options))

        assertEquals(5, plan.selectedCount)
        assertEquals(executable, runner.calls.single().executable)
        assertEquals("plan", runner.calls.single().invocation.arguments.first())
    }

    @Test
    fun `the selection reaches the process on standard input`() {
        val runner = FakeProcessRunner.answering(0, Fixtures.text("plan.json"))

        execute(runner, CfcCommand.Plan(options.copy(files = listOf("a", "b"))))

        assertArrayEquals("a\u0000b\u0000".toByteArray(), runner.calls.single().invocation.stdin)
    }

    @Test
    fun `a failure of cfc is thrown with its kind and its exit code`() {
        val cases = mapOf(
            "error-usage.json" to (2 to CfcErrorKind.USAGE),
            "error-invalid-pattern.json" to (2 to CfcErrorKind.INVALID_PATTERN),
            "error-output-too-large.json" to (3 to CfcErrorKind.OUTPUT_TOO_LARGE),
            "error-io.json" to (1 to CfcErrorKind.IO),
            "error-write.json" to (1 to CfcErrorKind.WRITE),
            "error-cancelled.json" to (130 to CfcErrorKind.CANCELLED),
        )

        cases.forEach { (fixture, expected) ->
            val (exitCode, kind) = expected
            val failure = assertThrows(fixture, CfcFailedException::class.java) {
                execute(FakeProcessRunner.answering(exitCode, Fixtures.text(fixture)), concat)
            }
            assertEquals(fixture, kind, failure.error.kind)
            assertEquals(fixture, exitCode, failure.exitCode)
            assertEquals(fixture, failure.error.message, failure.message)
        }
    }

    @Test
    fun `progress is asked for and forwarded only if somebody listens`() {
        val silent = FakeProcessRunner.answering(0, Fixtures.text("concat-file.json"))
        execute(silent, concat)
        assertFalse("--progress" in silent.calls.single().invocation.arguments)

        val events = mutableListOf<ProgressEvent>()
        val followed = FakeProcessRunner.answering(0, Fixtures.text("concat-file.json"), Fixtures.lines("progress-concat.ndjson"))
        execute(followed, concat, events::add)

        assertTrue("--progress" in followed.calls.single().invocation.arguments)
        assertEquals(5, events.size)
        assertTrue(events.all { it is ProgressEvent.File })
    }

    @Test
    fun `version reports no progress, so none is asked for`() {
        val runner = FakeProcessRunner.answering(0, Fixtures.text("version.json"))

        execute(runner, CfcCommand.Version) { }

        assertEquals(listOf("version", "--json"), runner.calls.single().invocation.arguments)
    }

    @Test
    fun `output that is no JSON is a protocol failure that quotes what the process said`() {
        val runner = FakeProcessRunner.answering(127, "", listOf("dyld: Library not loaded", "zsh: abort"))

        val failure = assertThrows(CfcProtocolException::class.java) { execute(runner, CfcCommand.Version) }

        assertTrue(failure.message, failure.message!!.contains("exit code 127"))
        assertTrue(failure.message, failure.message!!.contains("zsh: abort"))
    }

    @Test
    fun `a result with a failing exit code is not trusted`() {
        val runner = FakeProcessRunner.answering(1, Fixtures.text("plan.json"))

        assertThrows(CfcProtocolException::class.java) { execute(runner, CfcCommand.Plan(options)) }
    }

    @Test
    fun `another schema version is its own failure`() {
        val runner = FakeProcessRunner.answering(0, """{"schema_version":2,"command":"version"}""")

        assertThrows(CfcSchemaException::class.java) { execute(runner, CfcCommand.Version) }
    }

    @Test
    fun `the result holds the files the caller keeps`() {
        val runner = FakeProcessRunner.answering(0, Fixtures.text("plan.json"))

        val plan = runBlocking { CfcExecutor(runner).execute(executable, CfcCommand.Plan(options), FileFilter { !it.inDocument }) }

        assertEquals(listOf("logo.png"), plan.files.map { it.relativePath })
        assertEquals(5, plan.selectedCount)
    }

    @Test
    fun `a document in memory is never asked for beyond the ceiling, whatever the caller allows`() {
        fun maxOutput(asked: Long?): String? {
            val runner = FakeProcessRunner.answering(0, Fixtures.text("concat-document.json"))
            execute(runner, CfcCommand.Concat(options, ConcatDestination.InResult, maxOutputBytes = asked))
            return runner.calls.single().invocation.arguments.singleOrNull { it.startsWith("--max-output=") }
        }

        assertEquals("--max-output=${CfcExecutor.MAX_DOCUMENT_BYTES}", maxOutput(null))
        assertEquals("--max-output=${CfcExecutor.MAX_DOCUMENT_BYTES}", maxOutput(Long.MAX_VALUE))
        assertEquals("--max-output=4096", maxOutput(4096))
    }

    @Test
    fun `a document that goes to a file or nowhere has no ceiling`() {
        listOf(ConcatDestination.Measure, ConcatDestination.ToFile(Path.of("/work/out.txt"))).forEach { destination ->
            val runner = FakeProcessRunner.answering(0, Fixtures.text("concat-file.json"))
            execute(runner, CfcCommand.Concat(options, destination))
            assertFalse(runner.calls.single().invocation.arguments.any { it.startsWith("--max-output") })
        }
    }

    @Test
    fun `the answer of version is read up to a few kilobytes and no further`() {
        val runner = FakeProcessRunner.answering(0, "{\"schema_version\":1,\"junk\":\"" + "j".repeat(1_000_000) + "\"}")

        val failure = assertThrows(CfcOutputLimitException::class.java) { execute(runner, CfcCommand.Version) }

        assertEquals(CfcExecutor.MAX_VERSION_OUTPUT, failure.limit)
    }

    @Test
    fun `a document that is larger than what the run allowed is not read`() {
        val lying = Fixtures.text("concat-document.json").replace("\"document\":\"", "\"document\":\"" + "x".repeat(1_000_000))
        val runner = FakeProcessRunner.answering(0, lying)

        assertThrows(CfcOutputLimitException::class.java) {
            execute(runner, CfcCommand.Concat(options, ConcatDestination.InResult, maxOutputBytes = 1024))
        }
    }
}
