package cfcbuild

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ArchiveOperations
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.FileSystemOperations
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import java.io.File
import javax.inject.Inject

/**
 * Takes out of every verified archive what the plugin ships: the `cfc` executable and the two
 * licenses that go with it, into `<output>/<target>/`. Nothing else of an archive (`cfc-mcp`, the
 * READMEs) is bundled.
 */
@CacheableTask
abstract class ExtractCfcBinaries : DefaultTask() {
    @get:Input
    abstract val cfcVersion: Property<String>

    @get:Input
    abstract val targets: ListProperty<CfcTarget>

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val archivesDirectory: DirectoryProperty

    @get:OutputDirectory
    abstract val bundleDirectory: DirectoryProperty

    @get:Inject
    protected abstract val archives: ArchiveOperations

    @get:Inject
    protected abstract val files: FileSystemOperations

    @TaskAction
    fun extract() {
        val version = cfcVersion.get()
        val output = bundleDirectory.get().asFile
        files.delete { delete(output) }

        targets.get().forEach { target ->
            val archive = archivesDirectory.file(target.archiveName(version)).get().asFile
            val tree = if (archive.name.endsWith(".zip")) archives.zipTree(archive) else archives.tarTree(archive)
            val wanted = BUNDLED_LICENSES + target.executableName
            val targetDirectory = File(output, target.triple)
            files.copy {
                from(tree)
                // The archive holds one folder, cfc-<version>-<target>/; its files go flat into the target's.
                include(wanted.map { "*/$it" })
                eachFile { path = name }
                includeEmptyDirs = false
                into(targetDirectory)
            }
            val missing = wanted.filterNot { File(targetDirectory, it).isFile }
            if (missing.isNotEmpty()) {
                throw GradleException("${archive.name} does not contain ${missing.joinToString()}")
            }
            if (!File(targetDirectory, target.executableName).setExecutable(true, false)) {
                logger.info("Could not mark the cfc of ${target.triple} executable; the plugin does so when it runs it")
            }
        }
    }

    companion object {
        /** The license of cfc and the one of the vocabulary that is compiled into it, as the archives name them. */
        val BUNDLED_LICENSES = listOf("LICENSE", "cl100k_base.vocab.LICENSE")
    }
}
