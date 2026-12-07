package io.github.srcdbgr.cfc.testing

import org.junit.Assume.assumeTrue
import java.io.IOException
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/**
 * The git of the machine, for the tests of the changed files: cfc asks it what has changed. A
 * test that needs it is skipped, not failed, on a machine without one.
 */
object Git {
    private val installed: Boolean by lazy {
        try {
            ProcessBuilder("git", "--version").redirectErrorStream(true).start().let { it.inputStream.readAllBytes(); it.waitFor() == 0 }
        } catch (_: IOException) {
            false
        }
    }

    fun assumeInstalled() = assumeTrue("git is not installed", installed)

    /** Runs git in [directory], as somebody whose own configuration and hooks have no say. */
    fun run(directory: Path, vararg arguments: String) {
        val command = listOf("git", "-c", "user.name=test", "-c", "user.email=test@example.com", "-c", "commit.gpgsign=false", "-c", "core.hooksPath=/dev/null") + arguments
        val process = ProcessBuilder(command).directory(directory.toFile()).redirectErrorStream(true).apply {
            environment()["GIT_CONFIG_NOSYSTEM"] = "1"
            environment()["GIT_CONFIG_GLOBAL"] = if (System.getProperty("os.name").startsWith("Windows")) "NUL" else "/dev/null"
        }.start()
        val said = process.inputStream.readAllBytes().toString(Charsets.UTF_8)
        check(process.waitFor(60, TimeUnit.SECONDS) && process.exitValue() == 0) { "git ${arguments.joinToString(" ")} failed: $said" }
    }

    /** Makes [directory] a repository on the branch `main` whose one commit holds everything in it. */
    fun commitAll(directory: Path) {
        run(directory, "init", "-q", "-b", "main")
        run(directory, "add", "-A")
        run(directory, "commit", "-q", "-m", "the first commit")
    }
}
