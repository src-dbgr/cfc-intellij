package io.github.srcdbgr.cfc.testing

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import junit.framework.Test
import junit.framework.TestCase
import junit.framework.TestListener
import org.junit.AssumptionViolatedException
import org.junit.internal.runners.JUnit38ClassRunner
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runner.notification.Failure
import org.junit.runner.notification.RunNotifier

/**
 * A test inside the IDE. Every such test of the plugin is one of these, and so may assume
 * (`org.junit.Assume`, or what is built on it: `TestCfc`, `Git`) like any other test: an assumption
 * that does not hold on this machine skips the test, see [SkippingByAssumption].
 */
@RunWith(SkippingByAssumption::class)
abstract class IdeTestCase : BasePlatformTestCase()

/**
 * Runs the tests of a `junit.framework.TestCase`, which the tests inside the IDE are, as JUnit
 * runs them, but for one thing: an assumption that does not hold skips its test. Left to itself
 * JUnit knows no assumptions in such a class, and reports the exception they throw as the error
 * of a test that failed.
 *
 * It holds wherever in a test the assumption is made: in `setUp`, in the test, in what the test
 * calls. `tearDown` is run all the same, and what fails there fails the test: the platform hands
 * it on as suppressed by the assumption (something left behind, a project that was not closed),
 * and a test that is skipped with that is none that only assumed too much.
 */
class SkippingByAssumption(testClass: Class<*>) : JUnit38ClassRunner(testClass) {
    override fun createAdaptingListener(notifier: RunNotifier): TestListener {
        val reporting = super.createAdaptingListener(notifier)
        return object : TestListener by reporting {
            override fun addError(test: Test, e: Throwable) {
                if (e is AssumptionViolatedException && e.suppressed.isEmpty()) notifier.fireTestAssumptionFailed(Failure(describe(test), e)) else reporting.addError(test, e)
            }
        }
    }

    /** The test as the listener of JUnit names it, so that what is said of it here is said of the same test. */
    private fun describe(test: Test): Description = Description.createTestDescription(test.javaClass, (test as TestCase).name)
}
