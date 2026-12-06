package cfcbuild

import org.gradle.api.GradleException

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
}
