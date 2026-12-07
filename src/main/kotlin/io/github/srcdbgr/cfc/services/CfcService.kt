package io.github.srcdbgr.cfc.services

import com.intellij.openapi.application.PathManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import io.github.srcdbgr.cfc.client.CfcClient
import io.github.srcdbgr.cfc.client.binary.BundleManifest
import io.github.srcdbgr.cfc.client.binary.BundledBinaryInstaller
import io.github.srcdbgr.cfc.client.binary.CachingBinaryProvider
import io.github.srcdbgr.cfc.client.binary.CfcBinaryResolver
import io.github.srcdbgr.cfc.client.binary.CfcBinaryVerifier
import io.github.srcdbgr.cfc.client.binary.HostPlatform
import io.github.srcdbgr.cfc.client.binary.VerifiedBinary
import io.github.srcdbgr.cfc.client.exec.CfcExecutor
import io.github.srcdbgr.cfc.client.model.CfcCapabilities
import io.github.srcdbgr.cfc.client.model.CfcException
import io.github.srcdbgr.cfc.client.process.PlatformProcessRunner
import io.github.srcdbgr.cfc.context.ContextGenerator
import io.github.srcdbgr.cfc.settings.CfcSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicReference

/**
 * The composition root of the cfc client: the one place where its parts are put together with what
 * the IDE knows (where the plugin is installed, where the IDE keeps its files, what the settings
 * say). One per application, as there is one cfc executable for all projects.
 */
@Service(Service.Level.APP)
class CfcService(private val coroutineScope: CoroutineScope) {
    /** The cfc the plugin was built with. */
    val bundle: BundleManifest = BundleManifest.load()

    private val executor = CfcExecutor(PlatformProcessRunner())

    private val binaries = CachingBinaryProvider(
        resolver = CfcBinaryResolver(
            platform = HostPlatform.current(),
            manifest = bundle,
            installer = BundledBinaryInstaller(bundleDirectory(), runDirectory(), bundle),
        ),
        verifier = CfcBinaryVerifier(executor),
        customPath = { CfcSettings.getInstance().customBinaryPath },
    )

    val client: CfcClient = CfcClient(binaries, executor)

    val generator: ContextGenerator = ContextGenerator(client)

    /** The path of the settings [knownCapabilities] last had the executable asked for. */
    private val asked = AtomicReference<String?>()

    /**
     * What the cfc in use can do, as far as that is known without asking it: for whoever cannot
     * wait for a process (an action that says whether it is enabled). `null` until the executable
     * has answered once; the first call has it asked in the background, so that a later one knows.
     * An executable that cannot be used stays unknown: a run says what is wrong with it.
     */
    fun knownCapabilities(): CfcCapabilities? {
        binaries.known()?.let { return it.capabilities }
        val path = CfcSettings.getInstance().customBinaryPath
        if (asked.getAndSet(path) != path) learnCapabilities()
        return null
    }

    /**
     * Asks the cfc in use what it can do, off the caller's thread, and tells [then] on a background
     * thread. An executable that cannot be used tells nothing.
     */
    fun learnCapabilities(then: (CfcCapabilities) -> Unit = {}) {
        coroutineScope.launch {
            try {
                then(client.capabilities())
            } catch (_: CfcException) {
                // Nothing is known, and nothing is said here: whoever runs cfc is told why it cannot be run.
            }
        }
    }

    /**
     * Resolves and verifies the executable for a path as the settings would hold it, without
     * saving it: what the "Test" of the settings page asks.
     *
     * @throws io.github.srcdbgr.cfc.client.model.CfcBinaryException if it is no usable cfc
     */
    suspend fun probe(customPath: String): VerifiedBinary = binaries.probe(customPath)

    /**
     * `<plugin>/bin`, where the build puts the binaries. An installed plugin is a directory with its
     * jars in `lib/`; the directory is found from the jar this class was loaded from, which needs no
     * API of the plugin manager (it is internal in recent IDEs). `null` if the class does not come
     * from such a jar, as in a test that runs from the class directories.
     */
    private fun bundleDirectory(): Path? {
        val libraries = PathManager.getJarForClass(CfcService::class.java)?.parent ?: return null
        return if (libraries.fileName?.toString() == LIBRARY_DIRECTORY) libraries.resolveSibling(BUNDLE_DIRECTORY) else null
    }

    /** Where a copy of the bundled binary goes if it cannot run from the plugin directory. */
    private fun runDirectory(): Path = PathManager.getSystemDir().resolve(RUN_DIRECTORY)

    companion object {
        /** The largest document that is held in memory and so the largest that reaches the clipboard, whatever the settings say. */
        const val MAX_DOCUMENT_BYTES: Long = CfcExecutor.MAX_DOCUMENT_BYTES

        private const val LIBRARY_DIRECTORY = "lib"
        private const val BUNDLE_DIRECTORY = "bin"
        private const val RUN_DIRECTORY = "cfc-intellij"

        fun getInstance(): CfcService = service()
    }
}
