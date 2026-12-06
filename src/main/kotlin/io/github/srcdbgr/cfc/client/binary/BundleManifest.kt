package io.github.srcdbgr.cfc.client.binary

import java.util.Properties

/**
 * Which cfc the plugin was built with: read from `cfc-bundle.properties`, which the build
 * generates from the file that pins the download (`gradle/cfc-binaries.properties`).
 */
data class BundleManifest(val cfcVersion: String, val targets: Set<String>) {
    companion object {
        const val RESOURCE: String = "/cfc-bundle.properties"

        fun load(): BundleManifest {
            val stream = BundleManifest::class.java.getResourceAsStream(RESOURCE)
                ?: error("The plugin lacks $RESOURCE: it was not built by its Gradle build")
            val properties = Properties().apply { stream.use(::load) }
            return BundleManifest(
                cfcVersion = properties.getProperty("version") ?: error("$RESOURCE lacks 'version'"),
                targets = properties.getProperty("targets").orEmpty().split(',').filter { it.isNotBlank() }.toSet(),
            )
        }
    }
}
