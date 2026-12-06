package cfcbuild

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.MapProperty
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.OutputFile
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import java.io.File

/**
 * Checks that the license texts the repository shows (`licenses/`) are those of the bundled
 * release: every copy must equal the file of that name in every extracted archive, line ends
 * aside (the Windows archive has CRLF). A release that changes a license text fails the build
 * until the copy is updated, so the repository never shows a license the binaries do not carry.
 */
@CacheableTask
abstract class VerifyCfcLicenses : DefaultTask() {
    /** The name of a license in an archive to the name of its copy in [licensesDirectory]. */
    @get:Input
    abstract val copies: MapProperty<String, String>

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val licensesDirectory: DirectoryProperty

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val bundleDirectory: DirectoryProperty

    /** Written when the check has passed, so that it does not run again over the same inputs. */
    @get:OutputFile
    abstract val marker: RegularFileProperty

    @TaskAction
    fun verify() {
        val differences = mutableListOf<String>()
        val targets = bundleDirectory.get().asFile.listFiles(File::isDirectory).orEmpty().sortedBy { it.name }
        if (targets.isEmpty()) throw GradleException("No extracted cfc archive in ${bundleDirectory.get().asFile}")
        copies.get().forEach { (bundledName, copyName) ->
            val copy = licensesDirectory.file(copyName).get().asFile
            if (!copy.isFile) {
                differences += "licenses/$copyName is missing"
                return@forEach
            }
            targets.filter { text(File(it, bundledName)) != text(copy) }.forEach { target ->
                differences += "licenses/$copyName differs from $bundledName of the archive for ${target.name}"
            }
        }
        if (differences.isNotEmpty()) {
            throw GradleException(
                "The license texts in licenses/ are not those of the bundled cfc release:\n  " + differences.joinToString("\n  ") +
                    "\nCopy the files from build/cfc/bundle/<target>/ (see licenses/README.md).",
            )
        }
        marker.get().asFile.apply { parentFile.mkdirs() }.writeText("verified\n")
    }

    private fun text(file: File): String? = if (file.isFile) file.readText().replace("\r\n", "\n") else null
}
