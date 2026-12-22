plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.roborazzi) apply false
    alias(libs.plugins.android.test) apply false
    alias(libs.plugins.androidx.baselineprofile) apply false
    alias(libs.plugins.detekt)
}

// Every resolved dependency is locked to the versions in each project's gradle.lockfile (MASVS-GAP-11, D-149), so a
// build cannot pick up a different version silently, and OSV-Scanner can check exactly what is shipped. To update them
// after a version change: ./gradlew resolveAndLockAll --write-locks --no-configuration-cache (docs/RUNBOOK.md).
allprojects {
    dependencyLocking { lockAllConfigurations() }
    tasks.register("resolveAndLockAll") {
        notCompatibleWithConfigurationCache("resolves every configuration to write the locks")
        doFirst { require(gradle.startParameter.isWriteDependencyLocks) { "run with --write-locks" } }
        doLast { configurations.filter { it.isCanBeResolved }.forEach { runCatching { it.resolve() } } }
    }
}

detekt {
    buildUponDefaultConfig = true
    config.setFrom(files("config/detekt.yml"))
    source.setFrom(files("shared/src", "androidApp/src"))
}
