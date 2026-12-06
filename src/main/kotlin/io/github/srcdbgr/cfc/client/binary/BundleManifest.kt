package io.github.srcdbgr.cfc.client.binary

import java.util.Properties

/**
 * Which cfc the plugin was built with, and for which platforms: read from `cfc-bundle.properties`,
 * which the build generates from the file that pins the download
 * (`gradle/cfc-binaries.properties`). That file is the one place where the bundled version and the
 * targets are written down.
 */
data class BundleManifest(val cfcVersion: String, val targets: List<BundledTarget>) {
    /**
     * The target for a platform; `null` if none is bundled for it (Linux on arm64, …).
     *
     * Windows on arm64 runs x64 programs through its emulation, so it takes the x64 binary if there
     * is none of its own.
     */
    fun targetFor(platform: HostPlatform): BundledTarget? {
        val os = platform.os ?: return null
        val cpu = platform.cpu ?: return null
        return target(os, cpu) ?: if (os == OsFamily.WINDOWS && cpu == CpuFamily.ARM64) target(os, CpuFamily.X64) else null
    }

    private fun target(os: OsFamily, cpu: CpuFamily): BundledTarget? = targets.firstOrNull { it.os == os && it.cpu == cpu }

    companion object {
        const val RESOURCE: String = "/cfc-bundle.properties"
        private const val TARGET_PREFIX = "target."

        fun load(): BundleManifest {
            val stream = BundleManifest::class.java.getResourceAsStream(RESOURCE)
                ?: error("The plugin lacks $RESOURCE: it was not built by its Gradle build")
            return parse(Properties().apply { stream.use(::load) })
        }

        /** `version=<cfc version>` and, for every target, `target.<triple>=<os>,<cpu>,<executable>`. */
        fun parse(properties: Properties): BundleManifest {
            val targets = properties.stringPropertyNames().filter { it.startsWith(TARGET_PREFIX) }.sorted().map { key ->
                val (os, cpu, executable) = properties.getProperty(key).split(',').map(String::trim)
                    .also { require(it.size == 3) { "$RESOURCE: '$key' is not <os>,<cpu>,<executable>" } }
                BundledTarget(
                    triple = key.removePrefix(TARGET_PREFIX),
                    os = OsFamily.entries.firstOrNull { it.manifestName == os } ?: error("$RESOURCE: '$key' names the unknown system '$os'"),
                    cpu = CpuFamily.entries.firstOrNull { it.manifestName == cpu } ?: error("$RESOURCE: '$key' names the unknown processor '$cpu'"),
                    executableName = executable,
                )
            }
            return BundleManifest(properties.getProperty("version") ?: error("$RESOURCE lacks 'version'"), targets)
        }
    }
}
