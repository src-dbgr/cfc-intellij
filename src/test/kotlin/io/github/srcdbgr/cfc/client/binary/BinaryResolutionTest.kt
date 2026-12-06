package io.github.srcdbgr.cfc.client.binary

import io.github.srcdbgr.cfc.client.model.BinaryProblem
import io.github.srcdbgr.cfc.client.model.CfcBinaryException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.Path

/** Which executable is run, per platform and settings, over a bundle laid out as the plugin's `bin` directory. */
class BinaryResolutionTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val manifest = BundleManifest(
        "9.9.9",
        listOf(
            BundledTarget("aarch64-apple-darwin", OsFamily.MACOS, CpuFamily.ARM64, "cfc"),
            BundledTarget("x86_64-apple-darwin", OsFamily.MACOS, CpuFamily.X64, "cfc"),
            BundledTarget("x86_64-pc-windows-msvc", OsFamily.WINDOWS, CpuFamily.X64, "cfc.exe"),
            BundledTarget("x86_64-unknown-linux-musl", OsFamily.LINUX, CpuFamily.X64, "cfc"),
        ),
    )
    private lateinit var bundle: Path
    private lateinit var runDirectory: Path

    @Before
    fun layOutBundle() {
        bundle = temporary.newFolder("plugin", "bin").toPath()
        runDirectory = temporary.root.toPath().resolve("system/cfc-intellij")
        manifest.targets.forEach { target ->
            val executable = bundle.resolve(target.triple).resolve(target.executableName)
            Files.createDirectories(executable.parent)
            Files.writeString(executable, "binary of ${target.triple}")
            executable.toFile().setExecutable(true)
        }
    }

    private fun resolver(osName: String, osArch: String, installer: BundledBinaryInstaller = BundledBinaryInstaller(bundle, runDirectory, manifest)) =
        CfcBinaryResolver(HostPlatform(osName, osArch), manifest, installer)

    private fun problem(action: () -> Unit): BinaryProblem = assertThrows(CfcBinaryException::class.java) { action() }.problem

    @Test
    fun `without a path in the settings each platform gets its bundled binary`() {
        val expected = mapOf(
            ("Mac OS X" to "aarch64") to "aarch64-apple-darwin/cfc",
            ("Mac OS X" to "x86_64") to "x86_64-apple-darwin/cfc",
            ("Windows 11" to "amd64") to "x86_64-pc-windows-msvc/cfc.exe",
            ("Linux" to "amd64") to "x86_64-unknown-linux-musl/cfc",
        )

        expected.forEach { (platform, relative) ->
            listOf(null, "", "   ").forEach { blank ->
                val resolved = resolver(platform.first, platform.second).resolve(blank)
                assertEquals(BinarySource.BUNDLED, resolved.source)
                assertEquals(bundle.resolve(relative), resolved.path)
            }
        }
    }

    @Test
    fun `a platform without a bundled binary says so, with the platform`() {
        assertEquals(
            BinaryProblem.UnsupportedPlatform("Linux", "aarch64"),
            problem { resolver("Linux", "aarch64").resolve("") },
        )
    }

    @Test
    fun `a path in the settings wins over the bundle, on every platform`() {
        val custom = temporary.newFile("my-cfc").toPath()
        custom.toFile().setExecutable(true)

        listOf("Mac OS X" to "aarch64", "Linux" to "aarch64").forEach { (osName, osArch) ->
            val resolved = resolver(osName, osArch).resolve("  $custom  ")
            assertEquals(ResolvedBinary(custom.toAbsolutePath(), BinarySource.CUSTOM), resolved)
        }
    }

    @Test
    fun `a path in the settings that names no file is reported, not replaced by the bundle`() {
        val missing = temporary.root.toPath().resolve("no-such-cfc").toString()

        assertEquals(BinaryProblem.CustomNotFound(missing), problem { resolver("Mac OS X", "aarch64").resolve(missing) })
        assertEquals(
            BinaryProblem.CustomNotFound(temporary.root.toString()),
            problem { resolver("Mac OS X", "aarch64").resolve(temporary.root.toString()) },
        )
    }

    @Test
    fun `a path in the settings that may not be executed is reported`() {
        assumeTrue("the executable bit is a POSIX matter", posix())
        val custom = temporary.newFile("not-executable").toPath()

        assertEquals(BinaryProblem.CustomNotExecutable(custom.toString()), problem { resolver("Linux", "amd64").resolve(custom.toString()) })
    }

    @Test
    fun `a plugin without its binary is reported as damaged`() {
        Files.delete(bundle.resolve("x86_64-unknown-linux-musl/cfc"))

        assertEquals(
            BinaryProblem.BundleMissing("x86_64-unknown-linux-musl", bundle.resolve("x86_64-unknown-linux-musl/cfc").toString()),
            problem { resolver("Linux", "amd64").resolve("") },
        )
        assertEquals(
            BinaryProblem.BundleMissing("x86_64-unknown-linux-musl", null),
            problem { resolver("Linux", "amd64", BundledBinaryInstaller(null, runDirectory, manifest)).resolve("") },
        )
    }

    @Test
    fun `a bundled binary that lost its executable bit gets it back and runs where it lies`() {
        assumeTrue("the executable bit is a POSIX matter", posix())
        val bundled = bundle.resolve("x86_64-unknown-linux-musl/cfc")
        bundled.toFile().setExecutable(false, false)

        val resolved = resolver("Linux", "amd64").resolve("")

        assertEquals(bundled, resolved.path)
        assertTrue(Files.isExecutable(bundled))
        assertFalse("no copy is made", Files.exists(runDirectory))
    }

    @Test
    fun `a bundled binary that cannot be made executable in place is copied to a location that is stable for the version`() {
        assumeTrue("the executable bit is a POSIX matter", posix())
        val bundled = bundle.resolve("x86_64-unknown-linux-musl/cfc")
        bundled.toFile().setExecutable(false, false)
        // The plugin directory is read-only for this user: the bit cannot be set there.
        val installer = BundledBinaryInstaller(bundle, runDirectory, manifest) { file ->
            !file.startsWith(bundle) && file.toFile().setExecutable(true, false)
        }

        val first = resolver("Linux", "amd64", installer).resolve("").path

        assertEquals(runDirectory.resolve("9.9.9/x86_64-unknown-linux-musl/cfc"), first)
        assertTrue(Files.isExecutable(first))
        assertEquals("binary of x86_64-unknown-linux-musl", Files.readString(first))
        assertFalse(Files.isExecutable(bundled))

        // The copy is found again and not written a second time ...
        val written = Files.getLastModifiedTime(first)
        assertEquals(first, resolver("Linux", "amd64", installer).resolve("").path)
        assertEquals(written, Files.getLastModifiedTime(first))
        assertEquals(listOf("cfc"), Files.list(first.parent).use { files -> files.map { it.fileName.toString() }.toList() })

        // ... unless it is not the bundled binary any more.
        Files.writeString(first, "damaged")
        resolver("Linux", "amd64", installer).resolve("")
        assertEquals("binary of x86_64-unknown-linux-musl", Files.readString(first))
    }

    @Test
    fun `the copies of earlier versions are removed, and every copy once the binary runs where it lies`() {
        assumeTrue("the executable bit is a POSIX matter", posix())
        val bundled = bundle.resolve("x86_64-unknown-linux-musl/cfc")
        val old = Files.createDirectories(runDirectory.resolve("9.9.8/x86_64-unknown-linux-musl")).resolve("cfc")
        Files.writeString(old, "the binary of an earlier version")
        bundled.toFile().setExecutable(false, false)
        val copying = BundledBinaryInstaller(bundle, runDirectory, manifest) { file ->
            !file.startsWith(bundle) && file.toFile().setExecutable(true, false)
        }

        resolver("Linux", "amd64", copying).resolve("")

        assertEquals(listOf("9.9.9"), Files.list(runDirectory).use { copies -> copies.map { it.fileName.toString() }.toList() })

        // The plugin directory became writable (or the plugin was reinstalled): the binary runs in place.
        resolver("Linux", "amd64").resolve("")

        assertEquals(emptyList<String>(), Files.list(runDirectory).use { copies -> copies.map { it.fileName.toString() }.toList() })
    }

    @Test
    fun `a binary that cannot be made executable anywhere is reported with the place that was tried`() {
        assumeTrue("the executable bit is a POSIX matter", posix())
        bundle.resolve("x86_64-unknown-linux-musl/cfc").toFile().setExecutable(false, false)
        val installer = BundledBinaryInstaller(bundle, runDirectory, manifest) { false }

        val problem = problem { resolver("Linux", "amd64", installer).resolve("") } as BinaryProblem.InstallFailed

        assertEquals(runDirectory.resolve("9.9.9/x86_64-unknown-linux-musl/cfc").toString(), problem.path)
    }

    private fun posix(): Boolean = Files.getFileStore(temporary.root.toPath()).supportsFileAttributeView("posix")
}
