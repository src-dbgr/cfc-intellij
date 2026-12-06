package cfcbuild

import org.gradle.api.GradleException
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
}
