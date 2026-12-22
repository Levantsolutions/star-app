package com.starucation.app

import org.junit.runners.model.FrameworkMethod
import org.robolectric.RobolectricTestRunner
import java.lang.reflect.Method

/**
 * The project's Robolectric runner (D-162): after every test, and before Robolectric discards the main looper's queue,
 * it runs what is left there, so Compose state written at a test's end is delivered (settleComposeState, D-158). Every
 * Robolectric test uses it (RunnerSourceTest checks); a test class cannot forget the step.
 */
class StarTestRunner(testClass: Class<*>) : RobolectricTestRunner(testClass) {
    override fun afterTest(method: FrameworkMethod, bootstrappedMethod: Method) {
        try {
            // Inside the test's sandbox, whose classes (the looper, Compose) are not this runner's.
            bootstrappedMethod.declaringClass.classLoader
                .loadClass("com.starucation.app.ComposeStateSettleKt")
                .getMethod("settleComposeState")
                .invoke(null)
        } finally {
            super.afterTest(method, bootstrappedMethod)
        }
    }
}
