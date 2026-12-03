// Local-only runner: finds @kotlin.test.Test methods in the compiled test classes and runs them.
import java.io.File

fun main(args: Array<String>) {
    val root = File(args[0])
    val loader = Thread.currentThread().contextClassLoader
    var passed = 0
    val failures = mutableListOf<String>()
    root.walkTopDown().filter { it.isFile && it.name.endsWith("Test.class") && '$' !in it.name }.sortedBy { it.path }.forEach { f ->
        val name = f.relativeTo(root).path.removeSuffix(".class").replace(File.separatorChar, '.')
        val cls = loader.loadClass(name)
        cls.declaredMethods.filter { m -> m.annotations.any { it.annotationClass.qualifiedName == "kotlin.test.Test" } }
            .sortedBy { it.name }.forEach { m ->
                try {
                    m.invoke(cls.getDeclaredConstructor().newInstance()); passed++
                } catch (e: java.lang.reflect.InvocationTargetException) {
                    failures += "${cls.simpleName}.${m.name}: ${e.targetException}"
                }
            }
    }
    println("Tests passed: $passed, failed: ${failures.size}")
    failures.forEach { println("  FAIL $it") }
    if (failures.isNotEmpty()) kotlin.system.exitProcess(1)
}
