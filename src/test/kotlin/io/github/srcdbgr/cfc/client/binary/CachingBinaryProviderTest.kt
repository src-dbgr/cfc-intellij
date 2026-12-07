package io.github.srcdbgr.cfc.client.binary

import io.github.srcdbgr.cfc.client.exec.CfcExecutor
import io.github.srcdbgr.cfc.client.model.BinaryProblem
import io.github.srcdbgr.cfc.client.model.CfcBinaryException
import io.github.srcdbgr.cfc.testing.FakeProcessRunner
import io.github.srcdbgr.cfc.testing.Fixtures
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime

class CachingBinaryProviderTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private var versionOutput = Fixtures.text("version.json")
    private val runner = FakeProcessRunner { FakeProcessRunner.Answer(0, versionOutput) }
    private var customPath = ""
    private lateinit var bundled: Path
    private lateinit var provider: CachingBinaryProvider

    @Before
    fun setUp() {
        val bundle = temporary.newFolder("bin").toPath()
        val linux = BundledTarget("x86_64-unknown-linux-musl", OsFamily.LINUX, CpuFamily.X64, "cfc")
        bundled = executable(bundle.resolve(linux.triple).resolve("cfc"))
        val manifest = BundleManifest("0.6.0", listOf(linux))
        val installer = BundledBinaryInstaller(bundle, temporary.root.toPath().resolve("run"), manifest)
        val resolver = CfcBinaryResolver(HostPlatform("Linux", "amd64"), manifest, installer)
        provider = CachingBinaryProvider(resolver, CfcBinaryVerifier(CfcExecutor(runner))) { customPath }
    }

    private fun executable(file: Path): Path {
        Files.createDirectories(file.parent)
        Files.writeString(file, "cfc")
        file.toFile().setExecutable(true)
        return file
    }

    private fun binary() = runBlocking { provider.binary() }

    @Test
    fun `the executable is asked for its version once`() {
        val first = binary()
        val second = binary()

        assertEquals(bundled, first.path)
        assertTrue(first.bundled)
        assertEquals("0.6.0", first.version.version)
        assertEquals(first, second)
        assertEquals(1, runner.calls.size)
    }

    @Test
    fun `another path in the settings is another executable`() {
        binary()
        val custom = executable(temporary.root.toPath().resolve("my-cfc"))
        customPath = custom.toString()

        val resolved = binary()

        assertEquals(custom, resolved.path)
        assertFalse(resolved.bundled)
        assertEquals(listOf(bundled, custom), runner.calls.map { it.executable })
    }

    @Test
    fun `an executable that was replaced is asked again`() {
        binary()
        Files.writeString(bundled, "a newer cfc")
        Files.setLastModifiedTime(bundled, FileTime.fromMillis(Files.getLastModifiedTime(bundled).toMillis() + 5_000))
        versionOutput = versionOutput.replace("0.6.0", "0.7.0")

        assertEquals("0.7.0", binary().version.version)
        assertEquals(2, runner.calls.size)
    }

    @Test
    fun `a failure is not remembered`() {
        customPath = temporary.root.toPath().resolve("not-there-yet").toString()
        val problem = assertThrows(CfcBinaryException::class.java) { binary() }.problem
        assertEquals(BinaryProblem.CustomNotFound(customPath), problem)

        executable(Path.of(customPath))

        assertEquals(Path.of(customPath), binary().path)
    }

    @Test
    fun `probing a path neither uses nor changes what is remembered`() {
        binary()
        val custom = executable(temporary.root.toPath().resolve("candidate"))

        val probed = runBlocking { provider.probe(custom.toString()) }

        assertEquals(custom, probed.path)
        assertEquals(bundled, binary().path)
        assertEquals(2, runner.calls.size)
    }
    @Test
    fun `what is known without asking is what was verified for the path the settings hold now`() {
        assertNull("nothing is asked to find out", provider.known())
        assertEquals(0, runner.calls.size)

        val verified = binary()
        assertEquals(verified, provider.known())
        assertEquals(1, runner.calls.size)

        customPath = executable(temporary.root.toPath().resolve("custom/cfc")).toString()
        assertNull("another path is another executable, which was not asked yet", provider.known())
        assertEquals(1, runner.calls.size)
    }
}
