package cfcbuild

import org.gradle.api.GradleException
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReleaseRulesTest {
    private val complete = ReleaseRules.PUBLISHING_VARIABLES.associateWith { "value" }

    @Test
    fun `a version without a pre-release part goes to the stable channel`() {
        assertEquals("default", ReleaseRules.channel("0.1.0"))
        assertEquals("default", ReleaseRules.channel("12.0.34"))
        assertFalse(ReleaseRules.isPreRelease("0.1.0"))
    }

    // --- the links of the changelog -------------------------------------------------------------

    private val repository = "https://github.com/example/plugin"

    @Test
    fun `a version is named by its tag, and the one that was released without a tag by its commit`() {
        assertEquals("v0.2.0", ReleaseRules.releaseRef("0.2.0"))
        assertEquals("v1.0.0-rc.1", ReleaseRules.releaseRef("1.0.0-rc.1"))
        assertEquals("59f20436cef1a6012011d2b13194a4ac2da8a0d4", ReleaseRules.releaseRef("0.1.0"))
    }

    @Test
    fun `no link of the changelog needs a tag v0_1_0, which must never be made`() {
        val links = listOf(
            ReleaseRules.changelogLink(repository, "Unreleased", "0.1.0", unreleased = true),
            ReleaseRules.changelogLink(repository, "0.1.0", null, unreleased = false),
            ReleaseRules.changelogLink(repository, "0.2.0", "0.1.0", unreleased = false),
        )

        assertEquals(
            listOf(
                "$repository/compare/59f20436cef1a6012011d2b13194a4ac2da8a0d4...HEAD",
                "$repository/commits/59f20436cef1a6012011d2b13194a4ac2da8a0d4",
                "$repository/compare/59f20436cef1a6012011d2b13194a4ac2da8a0d4...v0.2.0",
            ),
            links,
        )
        assertFalse(links.any { "v0.1.0" in it })
    }

    @Test
    fun `from the first tagged version on the links are those of the tags`() {
        assertEquals("$repository/compare/v0.2.0...HEAD", ReleaseRules.changelogLink(repository, "Unreleased", "0.2.0", unreleased = true))
        assertEquals("$repository/compare/v0.2.0...v0.3.0", ReleaseRules.changelogLink(repository, "0.3.0", "0.2.0", unreleased = false))
        assertEquals("$repository/commits", ReleaseRules.changelogLink(repository, "Unreleased", null, unreleased = true))
    }

    @Test
    fun `a beta and a release candidate go to the one pre-release channel`() {
        assertEquals("beta", ReleaseRules.channel("0.2.0-beta.1"))
        assertEquals("beta", ReleaseRules.channel("0.2.0-rc.12"))
        assertTrue(ReleaseRules.isPreRelease("0.2.0-rc.1"))
    }

    @Test
    fun `no other spelling is released`() {
        val refused = listOf(
            "0.2.0-rc1", "0.2.0-beta", "0.2.0-beta1", "0.2.0-alpha.1", "0.2.0-SNAPSHOT", "0.2.0-Beta.1", "0.2.0-beta.1.2",
            "0.2.0-beta.", "0.2", "0.2.0.1", "v0.2.0", "0.2.0+build", "0.2.0 ", "",
        )
        for (version in refused) {
            val failure = assertFailsWith<GradleException>(version) { ReleaseRules.channel(version) }
            assertTrue("\"$version\"" in failure.message.orEmpty(), failure.message)
        }
    }

    @Test
    fun `with all four variables a plugin can be published`() {
        assertEquals(emptyList(), ReleaseRules.missing(complete::get))
        ReleaseRules.requirePublishable(complete::get)
    }

    @Test
    fun `each variable is needed, and the refusal names the ones that are missing`() {
        for (name in ReleaseRules.PUBLISHING_VARIABLES) {
            val failure = assertFailsWith<GradleException> { ReleaseRules.requirePublishable((complete - name)::get) }
            assertTrue(failure.message.orEmpty().startsWith("Not published: $name is not set."), failure.message)
        }
        val failure = assertFailsWith<GradleException> { ReleaseRules.requirePublishable { null } }
        assertTrue(
            failure.message.orEmpty().startsWith(
                "Not published: CERTIFICATE_CHAIN, PRIVATE_KEY, PRIVATE_KEY_PASSWORD, PUBLISH_TOKEN are not set.",
            ),
            failure.message,
        )
        assertEquals(ReleaseRules.PUBLISHING_VARIABLES, ReleaseRules.missing { null })
    }

    @Test
    fun `an empty variable is a missing one`() {
        // A secret that is not set reaches a workflow step as an empty variable.
        assertEquals(listOf("PRIVATE_KEY"), ReleaseRules.missing((complete + ("PRIVATE_KEY" to ""))::get))
        assertEquals(listOf("PUBLISH_TOKEN"), ReleaseRules.missing((complete + ("PUBLISH_TOKEN" to " \n"))::get))
    }

    private val directory: File = Files.createTempDirectory("release-rules").toFile().apply { deleteOnExit() }

    /** A zip of [files]; [comment] stands for what signing adds to a zip without touching its files. */
    private fun zip(name: String, files: Map<String, String>, comment: String? = null): File =
        File(directory, name).apply {
            deleteOnExit()
            ZipOutputStream(outputStream()).use { out ->
                comment?.let(out::setComment)
                for ((path, content) in files) {
                    out.putNextEntry(ZipEntry(path))
                    out.write(content.toByteArray())
                    out.closeEntry()
                }
            }
        }

    private val built = mapOf("plugin/lib/plugin.jar" to "classes", "plugin/bin/cfc" to "binary")

    @Test
    fun `a signed zip that holds what the archive holds is published`() {
        ReleaseRules.requireSignedFrom(zip("a.zip", built), zip("a-signed.zip", built, comment = "signature"))
    }

    @Test
    fun `a signed zip left over from another build is not published`() {
        val archive = zip("b.zip", built)
        val leftOvers = mapOf(
            "other content" to built + ("plugin/lib/plugin.jar" to "older classes"),
            "same size, other content" to built + ("plugin/lib/plugin.jar" to "klasses"),
            "a file less" to built - "plugin/bin/cfc",
            "a file more" to built + ("plugin/bin/other" to "binary"),
        )
        for ((what, files) in leftOvers) {
            val signed = zip("b-signed.zip", files, comment = "signature")
            val failure = assertFailsWith<GradleException>(what) { ReleaseRules.requireSignedFrom(archive, signed) }
            assertTrue("was not signed from" in failure.message.orEmpty(), failure.message)
        }
    }

    @Test
    fun `without a signed zip, or without the archive it was signed from, nothing is published`() {
        val archive = zip("c.zip", built)
        val missing = File(directory, "missing.zip")
        val noSigned = assertFailsWith<GradleException> { ReleaseRules.requireSignedFrom(archive, missing) }
        assertTrue("there is no signed plugin" in noSigned.message.orEmpty(), noSigned.message)
        val noArchive = assertFailsWith<GradleException> { ReleaseRules.requireSignedFrom(missing, zip("c-signed.zip", built)) }
        assertTrue("is not at" in noArchive.message.orEmpty(), noArchive.message)
    }
}
