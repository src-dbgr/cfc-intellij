package cfcbuild

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.MapProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.time.Duration

/**
 * Downloads the release archives of cfc and verifies each against its pinned SHA-256.
 *
 * An archive that is already in the output directory with the right checksum is not downloaded
 * again, so the build works offline once it has run. An archive with a wrong checksum never
 * reaches the output directory: it is downloaded beside it, verified, and only then moved in place.
 */
@DisableCachingByDefault(because = "Downloads; the output directory is the cache")
abstract class DownloadCfcArchives : DefaultTask() {
    @get:Input
    abstract val cfcVersion: Property<String>

    @get:Input
    abstract val baseUrl: Property<String>

    /** Rust target triple to the SHA-256 of its archive. */
    @get:Input
    abstract val checksums: MapProperty<String, String>

    @get:OutputDirectory
    abstract val archivesDirectory: DirectoryProperty

    @TaskAction
    fun download() {
        val version = cfcVersion.get()
        val directory = archivesDirectory.get().asFile.apply { mkdirs() }
        val expectedNames = mutableSetOf<String>()
        val client by lazy {
            HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(30))
                .build()
        }

        checksums.get().forEach { (target, expected) ->
            val name = CfcRelease.archiveName(version, target)
            expectedNames += name
            val archive = File(directory, name)
            if (archive.isFile && sha256(archive) == expected) return@forEach

            val url = "${baseUrl.get()}/v$version/$name"
            val partial = File(directory, "$name.part")
            try {
                logger.lifecycle("Downloading $url")
                val response = client.send(
                    HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofMinutes(5)).GET().build(),
                    HttpResponse.BodyHandlers.ofFile(partial.toPath()),
                )
                if (response.statusCode() != 200) {
                    throw GradleException("Downloading $url failed: HTTP ${response.statusCode()}")
                }
                val actual = sha256(partial)
                if (actual != expected) {
                    throw GradleException(
                        "Checksum mismatch for $name: expected $expected, got $actual. " +
                            "The archive is not the one gradle/cfc-binaries.properties pins; it was discarded.",
                    )
                }
                Files.move(partial.toPath(), archive.toPath(), StandardCopyOption.REPLACE_EXISTING)
            } finally {
                partial.delete()
            }
        }

        // An archive of another version or target is not an output of this task.
        directory.listFiles().orEmpty().filter { it.name !in expectedNames }.forEach { it.deleteRecursively() }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
