// Local-only stand-in for kotlin.test, used by scripts/local-core/run-core-tests.sh when the
// real kotlin-test artifact cannot be downloaded. The Gradle build uses the real library.
package kotlin.test

@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
annotation class Test

class AssertionFailed(message: String) : AssertionError(message)

fun fail(message: String? = null): Nothing = throw AssertionFailed(message ?: "failed")

fun <T> assertEquals(expected: T, actual: T, message: String? = null) {
    if (expected != actual) fail((message?.let { "$it: " } ?: "") + "expected <$expected> but was <$actual>")
}

fun <T> assertNotEquals(illegal: T, actual: T, message: String? = null) {
    if (illegal == actual) fail((message?.let { "$it: " } ?: "") + "did not expect <$actual>")
}

fun assertContentEquals(expected: ByteArray?, actual: ByteArray?, message: String? = null) {
    if (!expected.contentEquals(actual)) fail(message ?: "byte arrays differ")
}
fun assertTrue(actual: Boolean, message: String? = null) { if (!actual) fail(message ?: "expected true") }
fun assertFalse(actual: Boolean, message: String? = null) { if (actual) fail(message ?: "expected false") }
fun assertNull(actual: Any?, message: String? = null) { if (actual != null) fail(message ?: "expected null but was <$actual>") }
fun <T : Any> assertNotNull(actual: T?, message: String? = null): T = actual ?: fail(message ?: "expected a value")

inline fun <reified T> assertIs(value: Any?, message: String? = null): T =
    if (value is T) value else fail(message ?: "expected ${T::class.simpleName} but was <$value>")

inline fun <reified T : Throwable> assertFailsWith(message: String? = null, block: () -> Unit): T {
    try { block() } catch (e: Throwable) {
        if (e is T) return e
        fail((message ?: "") + " threw ${e::class.simpleName}, expected ${T::class.simpleName}")
    }
    fail((message ?: "") + " expected ${T::class.simpleName} to be thrown")
}
