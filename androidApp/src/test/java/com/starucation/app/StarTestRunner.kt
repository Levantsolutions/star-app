package com.starucation.app

import org.junit.runners.model.FrameworkMethod
import org.robolectric.RobolectricTestRunner
import org.robolectric.internal.bytecode.Sandbox
import java.lang.reflect.Method

/**
 * The project's Robolectric runner (D-162): after every test, and before Robolectric discards the main looper's queue,
 * it runs what is left there, so Compose state written at a test's end is delivered (settleComposeState, D-158). Every
 * Robolectric test uses it (RunnerSourceTest checks); a test class cannot forget the step. Before and after every
 * test it also sets Compose's foundation flags as the app runs them (resetComposeFlags, D-245), so no test reads a flag
 * an earlier class left. Every test also has ToolAccessibilityManager (robolectric.properties): accessibility requests
 * come from a tool, as TalkBack's do (D-248); it is put back to that before each test.
 */
class StarTestRunner(testClass: Class<*>) : RobolectricTestRunner(testClass) {
    override fun beforeTest(sandbox: Sandbox, method: FrameworkMethod, bootstrappedMethod: Method) {
        super.beforeTest(sandbox, method, bootstrappedMethod) // the application starts here (its onCreate runs)
        inSandbox(bootstrappedMethod, "ComposeFlagsResetKt", "resetComposeFlags")
        bootstrappedMethod.declaringClass.classLoader.loadClass("com.starucation.app.ToolAccessibilityManager")
            .getField("fromTool").setBoolean(null, true)
    }

    override fun afterTest(method: FrameworkMethod, bootstrappedMethod: Method) {
        try {
            inSandbox(bootstrappedMethod, "ComposeStateSettleKt", "settleComposeState")
            inSandbox(bootstrappedMethod, "ComposeFlagsResetKt", "resetComposeFlags")
        } finally {
            super.afterTest(method, bootstrappedMethod)
        }
    }

    // Inside the test's sandbox, whose classes (the looper, Compose) are not this runner's.
    private fun inSandbox(bootstrappedMethod: Method, file: String, function: String) {
        bootstrappedMethod.declaringClass.classLoader.loadClass("com.starucation.app.$file").getMethod(function).invoke(null)
    }
}
