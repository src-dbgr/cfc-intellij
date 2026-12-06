package io.github.srcdbgr.cfc.testing

import io.github.srcdbgr.cfc.client.args.CfcInvocation
import io.github.srcdbgr.cfc.client.process.CfcProcessRunner
import io.github.srcdbgr.cfc.client.process.ProcessObserver
import io.github.srcdbgr.cfc.client.process.ProcessResult
import java.io.Reader
import java.io.StringReader
import java.nio.file.Path

/** A process runner that runs nothing: it records what it was asked to run and answers as it was told. */
class FakeProcessRunner(private val answer: (CfcInvocation) -> Answer) : CfcProcessRunner {
    class Answer(val exitCode: Int, val stdout: String, val stderrLines: List<String> = emptyList())

    class Call(val executable: Path, val invocation: CfcInvocation)

    val calls = mutableListOf<Call>()

    override suspend fun <T> run(
        executable: Path,
        invocation: CfcInvocation,
        observer: ProcessObserver,
        readStdout: (Reader) -> T,
    ): ProcessResult<T> {
        calls += Call(executable, invocation)
        val answer = answer(invocation)
        answer.stderrLines.forEach(observer::onStderrLine)
        return ProcessResult(answer.exitCode, runCatching { readStdout(StringReader(answer.stdout)) }, answer.stderrLines.joinToString("\n"))
    }

    companion object {
        fun answering(exitCode: Int, stdout: String, stderrLines: List<String> = emptyList()): FakeProcessRunner =
            FakeProcessRunner { Answer(exitCode, stdout, stderrLines) }
    }
}
