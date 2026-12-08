package io.github.srcdbgr.cfc.testing

import io.github.srcdbgr.cfc.client.binary.BundleManifest
import io.github.srcdbgr.cfc.client.binary.BundledBinaryInstaller
import io.github.srcdbgr.cfc.client.binary.CfcBinaryResolver
import io.github.srcdbgr.cfc.client.binary.HostPlatform
import io.github.srcdbgr.cfc.client.model.BinaryProblem
import io.github.srcdbgr.cfc.client.model.CfcBinaryException
import org.junit.Assume.assumeNoException
import java.nio.file.Files
import java.nio.file.Path

/**
 * The real cfc the tests run: the one the build bundles for this machine, resolved the way the
 * plugin resolves it (the build passes the bundle directory as `cfc.test.bundle`), or the one the
 * environment variable `CFC_TEST_BINARY` names. On a machine no cfc is bundled for and without
 * that variable, the tests that need one are skipped, not failed. That is the one case: a cfc that
 * is to be there and is not (the bundled one is missing or cannot be made ready, the one that was
 * named is no file to run) fails them, or a build that lost its cfc would pass with nothing tested.
 */
object TestCfc {
    /** The `bin` directory as the plugin would hold it. */
    val bundleDirectory: Path by lazy {
        Path.of(checkNotNull(System.getProperty("cfc.test.bundle")) { "cfc.test.bundle is not set: run the tests with Gradle" })
    }

    private val resolved: Result<Path> by lazy {
        runCatching {
            val manifest = BundleManifest.load()
            val installer = BundledBinaryInstaller(bundleDirectory, Files.createTempDirectory("cfc-test-run"), manifest)
            CfcBinaryResolver(HostPlatform.current(), manifest, installer).resolve(System.getenv("CFC_TEST_BINARY")).path
        }
    }

    fun executable(): Path = resolved.getOrElse { failure ->
        if (failure is CfcBinaryException && failure.problem is BinaryProblem.UnsupportedPlatform) {
            assumeNoException("No cfc is bundled for this machine; set CFC_TEST_BINARY", failure)
        }
        throw failure
    }
}
