package io.github.srcdbgr.cfc.testing

import junit.framework.TestCase
import junit.framework.TestResult
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.Description
import org.junit.runner.notification.Failure
import org.junit.runner.notification.RunListener
import org.junit.runner.notification.RunNotifier

/** What the runner of the tests inside the IDE makes of a test: one that assumes too much is skipped, and no other is. */
class SkippingByAssumptionTest {
    private val events = mutableListOf<String>()
    private val tornDown = mutableListOf<String>()

    /**
     * A test as JUnit 3 knows it, which does [body] in `setUp` if its name says so, else as the test.
     * (Made here and not found by the build: a class of such tests would be run as one of its own.)
     */
    private fun test(name: String, body: () -> Unit): TestCase = object : TestCase(name) {
        override fun setUp() {
            if (name.endsWith("in setUp")) body()
        }

        override fun runTest() {
            if (!name.endsWith("in setUp")) body()
        }

        override fun tearDown() {
            tornDown += name
        }
    }

    /** Runs the tests as the runner does: with its listener, which tells JUnit 4 what JUnit 3 saw. */
    private fun run(vararg tests: TestCase) {
        val notifier = RunNotifier().apply {
            addListener(object : RunListener() {
                override fun testStarted(description: Description) {
                    events += "started ${description.methodName}"
                }

                override fun testAssumptionFailure(failure: Failure) {
                    events += "skipped ${failure.description.methodName}: ${failure.message}"
                }

                override fun testFailure(failure: Failure) {
                    events += "failed ${failure.description.methodName}"
                }

                override fun testFinished(description: Description) {
                    events += "finished ${description.methodName}"
                }
            })
        }
        // Of which class the runner is does not matter to its listener.
        val result = TestResult().apply { addListener(SkippingByAssumption(TestCase::class.java).createAdaptingListener(notifier)) }
        tests.forEach { it.run(result) }
    }

    @Test
    fun `an assumption that does not hold skips its test, with its reason, and the test is tidied up after`() {
        run(test("assumes too much") { assumeTrue("not on this machine", false) })

        assertEquals(listOf("started assumes too much", "skipped assumes too much: not on this machine", "finished assumes too much"), events)
        assertEquals(listOf("assumes too much"), tornDown)
    }

    @Test
    fun `an assumption that does not hold in setUp skips its test as well`() {
        run(test("assumes too much in setUp") { assumeTrue("not on this machine", false) })

        assertEquals(
            listOf("started assumes too much in setUp", "skipped assumes too much in setUp: not on this machine", "finished assumes too much in setUp"),
            events,
        )
    }

    @Test
    fun `every other test is run and judged as ever`() {
        run(
            test("passes") {},
            test("assumes what holds") { assumeTrue(true) },
            test("fails") { assertEquals(1, 2) },
            test("throws") { error("broken") },
        )

        assertEquals(
            listOf(
                "started passes", "finished passes",
                "started assumes what holds", "finished assumes what holds",
                "started fails", "failed fails", "finished fails",
                "started throws", "failed throws", "finished throws",
            ),
            events,
        )
    }
}
