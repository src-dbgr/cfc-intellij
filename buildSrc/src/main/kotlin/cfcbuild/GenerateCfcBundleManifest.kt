package cfcbuild

import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction

/**
 * Writes `cfc-bundle.properties`, the resource that tells the plugin at run time which cfc it was
 * built with: the version, and for every target a binary is bundled for its operating system, its
 * processor and the name of its executable. It is generated from the same file the download is
 * pinned by, so the two cannot disagree, and the plugin's code names no target and no version.
 */
@CacheableTask
abstract class GenerateCfcBundleManifest : DefaultTask() {
    @get:Input
    abstract val cfcVersion: Property<String>

    @get:Input
    abstract val targets: ListProperty<CfcTarget>

    @get:OutputDirectory
    abstract val resourcesDirectory: DirectoryProperty

    @TaskAction
    fun generate() {
        val file = resourcesDirectory.file(MANIFEST_NAME).get().asFile
        file.parentFile.mkdirs()
        // Written by hand, not with java.util.Properties: that adds a timestamp, and the build is reproducible.
        file.writeText(
            buildString {
                append("version=").append(cfcVersion.get()).append('\n')
                targets.get().forEach { append("target.").append(it.triple).append('=').append(it.manifestValue).append('\n') }
            },
        )
    }

    companion object {
        const val MANIFEST_NAME = "cfc-bundle.properties"
    }
}
