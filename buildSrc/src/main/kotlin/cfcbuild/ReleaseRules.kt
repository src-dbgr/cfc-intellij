package cfcbuild

import org.gradle.api.GradleException
import java.io.File
import java.util.zip.ZipFile

/**
 * The rules of a release that the build holds, in one place: which Marketplace channel a version goes to,
 * and what has to be in the environment before anything is published. The build script and the release
 * workflow both ask here.
 */
object ReleaseRules {
    /** The channel every user gets. */
    const val STABLE_CHANNEL = "default"

    /** The one channel of pre-releases, which only those get who added it to their IDE. */
    const val PRE_RELEASE_CHANNEL = "beta"

    const val CERTIFICATE_CHAIN = "CERTIFICATE_CHAIN"
    const val PRIVATE_KEY = "PRIVATE_KEY"
    const val PRIVATE_KEY_PASSWORD = "PRIVATE_KEY_PASSWORD"
    const val PUBLISH_TOKEN = "PUBLISH_TOKEN"

    /** What publishing needs: the three variables of signing, and the token. */
    val PUBLISHING_VARIABLES: List<String> = listOf(CERTIFICATE_CHAIN, PRIVATE_KEY, PRIVATE_KEY_PASSWORD, PUBLISH_TOKEN)

    private val STABLE = Regex("""\d+\.\d+\.\d+""")
    private val PRE_RELEASE = Regex("""\d+\.\d+\.\d+-(beta|rc)\.\d+""")

    /**
     * The channel of [version]: `1.2.3` goes to [STABLE_CHANNEL]; `1.2.3-beta.N` and `1.2.3-rc.N` go to
     * [PRE_RELEASE_CHANNEL]. No other spelling is a version that can be released: a channel is made by the
     * first upload to its name, so a spelling of its own (`-rc1`, `-SNAPSHOT`) would make a channel of its own.
     */
    fun channel(version: String): String = when {
        STABLE.matches(version) -> STABLE_CHANNEL
        PRE_RELEASE.matches(version) -> PRE_RELEASE_CHANNEL
        else -> throw GradleException(
            "\"$version\" is not a version that can be released: write 1.2.3, 1.2.3-beta.1 or 1.2.3-rc.1 (docs/publishing.md).",
        )
    }

    /**
     * The versions that were released without a tag, and the commit each was released from. 0.1.0 was
     * uploaded by hand, before the release workflow published anything; and it gets no tag afterwards
     * either, as a tag `v*` starts that workflow, which would publish it a second time.
     */
    val UNTAGGED_RELEASES: Map<String, String> = mapOf("0.1.0" to "59f20436cef1a6012011d2b13194a4ac2da8a0d4")

    /** What names the release of [version] in the repository: its tag `v<version>`, or its commit if it has none. */
    fun releaseRef(version: String): String = UNTAGGED_RELEASES[version] ?: "v$version"

    /**
     * The link of a section of CHANGELOG.md: what has changed in that version, on the pages of the
     * repository. The links are written anew whenever the changelog is patched, so this is where they
     * are decided, not in the file.
     *
     * @param version the version of the section; not looked at for the section "Unreleased"
     * @param previousVersion the version before it, if there is one
     * @param unreleased whether the section is "Unreleased": what has changed since [previousVersion]
     */
    fun changelogLink(repositoryUrl: String, version: String?, previousVersion: String?, unreleased: Boolean): String {
        val to = if (unreleased || version == null) "HEAD" else releaseRef(version)
        return when {
            previousVersion != null -> "$repositoryUrl/compare/${releaseRef(previousVersion)}...$to"
            to == "HEAD" -> "$repositoryUrl/commits"
            else -> "$repositoryUrl/commits/$to"
        }
    }

    /** Whether [version] is released as a pre-release. */
    fun isPreRelease(version: String): Boolean = channel(version) != STABLE_CHANNEL

    /** Whether a variable of the environment holds something: one that is empty (a secret that is not set) holds nothing. */
    fun isSet(value: String?): Boolean = !value.isNullOrBlank()

    /** The [PUBLISHING_VARIABLES] that [environment] does not hold. */
    fun missing(environment: (String) -> String?): List<String> = PUBLISHING_VARIABLES.filterNot { isSet(environment(it)) }

    /**
     * Refuses to publish unless everything is there. Without the key the plugin would not be signed, and a
     * version that was published cannot be uploaded a second time.
     */
    fun requirePublishable(environment: (String) -> String?) {
        val missing = missing(environment)
        if (missing.isNotEmpty()) {
            throw GradleException(
                "Not published: ${missing.joinToString(", ")} ${if (missing.size == 1) "is" else "are"} not set. " +
                    "A plugin is published only signed, and with a token (docs/publishing.md).",
            )
        }
    }

    /**
     * Refuses to publish [signed] unless it was signed from [archive]: signing adds a signature to a zip and
     * leaves its files as they are, so the two hold the same files with the same content. A signed zip that
     * holds anything else is left over from another build of the same version (publishing with signPlugin
     * excluded would otherwise upload it).
     */
    fun requireSignedFrom(archive: File, signed: File) {
        if (!signed.isFile) {
            throw GradleException("Not published: there is no signed plugin at $signed. signPlugin has to run first (docs/publishing.md).")
        }
        if (!archive.isFile) {
            throw GradleException("Not published: the plugin that $signed is said to be signed from is not at $archive.")
        }
        if (contents(archive) != contents(signed)) {
            throw GradleException(
                "Not published: $signed was not signed from $archive (the two do not hold the same files). " +
                    "It is left over from another build: run signPlugin again.",
            )
        }
    }

    /** What a zip holds: each file with its size and the checksum of its content. */
    private fun contents(zip: File): Map<String, Pair<Long, Long>> =
        ZipFile(zip).use { file -> file.entries().asSequence().associate { it.name to (it.size to it.crc) } }
}
