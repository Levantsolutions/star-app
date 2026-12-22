import java.util.Base64
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.roborazzi)
    alias(libs.plugins.androidx.baselineprofile)
}

/**
 * Build configuration comes from environment variables or the untracked local.properties,
 * never from the repository (docs/PROMPT.md 2.4 and 5.1). See docs/RUNBOOK.md, "Build configuration".
 */
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
// A blank value (for example an unset GitHub variable) counts as unset.
fun setting(name: String, default: String = ""): String =
    System.getenv(name)?.takeIf { it.isNotBlank() } ?: localProps.getProperty(name)?.takeIf { it.isNotBlank() } ?: default
fun quoted(value: String) = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

// The four Firebase values a build needs for the config push (docs/RUNBOOK.md, "Build configuration").
// A null prefix, or any value missing, leaves all four empty, which turns the push off.
val fcmKeys = listOf("PROJECT_ID", "APP_ID", "API_KEY", "SENDER_ID")
// Each value is checked for its Firebase form, so a mistyped or pasted-with-a-newline secret fails the build
// instead of shipping an app whose push setup fails.
val fcmForms = mapOf(
    "PROJECT_ID" to Regex("[a-z][a-z0-9-]{4,28}[a-z0-9]"),
    "APP_ID" to Regex("1:[0-9]+:android:[0-9a-f]+"),
    "API_KEY" to Regex("AIza[0-9A-Za-z_-]{35}"),
    "SENDER_ID" to Regex("[0-9]+"),
)
fun com.android.build.api.dsl.VariantDimension.fcmFields(prefix: String?) {
    val values = fcmKeys.map { key -> prefix?.let { setting(it + key) }.orEmpty().trim() }
    fcmKeys.zip(values).forEach { (key, value) ->
        check(value.isEmpty() || fcmForms.getValue(key).matches(value)) { "$prefix$key is not a Firebase $key value" }
    }
    val complete = values.all { it.isNotEmpty() }
    fcmKeys.zip(values).forEach { (key, value) -> buildConfigField("String", "FCM_$key", quoted(if (complete) value else "")) }
}

android {
    namespace = "com.starucation.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.starucation.app"
        minSdk = 26
        targetSdk = 36
        versionCode = setting("STARUCATION_VERSION_CODE", "1").toInt()
        versionName = setting("STARUCATION_VERSION_NAME", "0.1.0")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // Release builds talk only to app.starucation.com (core ApiHost.PRODUCTION); no host is configurable here.
        buildConfigField("String", "DEV_HOST", quoted(""))
        // App config (platform design): the environment name signed into every bundle, and the pinned
        // Ed25519 public verification keys "kid:epoch:base64" (current and next) published by the platform.
        buildConfigField("String", "CONFIG_ENV", quoted(setting("STARUCATION_CONFIG_ENV", "production")))
        buildConfigField("String", "CONFIG_PUBLIC_KEYS", quoted(setting("STARUCATION_CONFIG_KEYS")))
        // "Explore a demo school" can be switched off per build (section 0.1.3).
        buildConfigField("boolean", "DEMO_ENABLED", setting("STARUCATION_DEMO_ENABLED", "true"))
        buildConfigField("String", "CONTRACT_VERSION", quoted("1"))
        // Silent config push (D-103): the Firebase app values for com.starucation.app, from CI secrets at build time
        // and never committed. All four or none: a build without them has no push and works as before.
        fcmFields("STARUCATION_FCM_")
    }

    // Upload key from the build service's secret store or the owner's machine; never committed.
    val uploadStore = setting("UPLOAD_STORE_FILE")
    if (uploadStore.isNotEmpty()) {
        signingConfigs.create("upload") {
            storeFile = file(uploadStore)
            storePassword = setting("UPLOAD_STORE_PASSWORD")
            keyAlias = setting("UPLOAD_KEY_ALIAS")
            keyPassword = setting("UPLOAD_KEY_PASSWORD")
        }
    }

    // Test builds only (Dev APK workflow, decision D-067): the fixed test-signing key, derived inside the run from
    // the TEST_SIGNING_SEED secret and deleted at its end, so each test build installs over the last. Never the
    // release key, and absent everywhere else (PR checks and local builds keep the ordinary debug key).
    val testStore = setting("STARUCATION_TEST_STORE_FILE")
    if (testStore.isNotEmpty()) {
        signingConfigs.create("test") {
            storeFile = file(testStore)
            storeType = "pkcs12"
            storePassword = setting("STARUCATION_TEST_STORE_PASSWORD")
            keyAlias = "starucation-test"
            keyPassword = setting("STARUCATION_TEST_STORE_PASSWORD")
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            signingConfigs.findByName("test")?.let { signingConfig = it }
            // Dev builds only: the Dev host, e.g. "https://<dev host>". Supplied by the owner as configuration and
            // never written in this repository (docs/PROMPT.md 2.1 and 5.1). Empty means production.
            buildConfigField("String", "DEV_HOST", quoted(setting("STARUCATION_DEV_HOST")))
            buildConfigField("String", "CONFIG_ENV", quoted(setting("STARUCATION_DEV_CONFIG_ENV", "dev")))
            buildConfigField("String", "CONFIG_PUBLIC_KEYS", quoted(setting("STARUCATION_DEV_CONFIG_KEYS")))
            // The Firebase app registered for com.starucation.app.debug (its app ID differs from release).
            fcmFields("STARUCATION_DEV_FCM_")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Play App Signing re-signs for the store; this is the owner's upload key (docs/RUNBOOK.md).
            signingConfigs.findByName("upload")?.let { signingConfig = it }
        }
        // Timing builds only (.github/workflows/timing.yml): release code and shrinking, signed with the debug key,
        // installed side by side under its own id on the CI emulator. Never published.
        create("benchmark") {
            initWith(getByName("release"))
            applicationIdSuffix = ".benchmark"
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
            isDebuggable = false
            fcmFields(null)
        }
        // The startup-profile plugin adds build types copied from release; on the CI emulator they install with
        // the debug key, since release builds carry no signing key in this repository.
        configureEach {
            if (name.startsWith("nonMinified") || name.startsWith("benchmarkRelease") || name.startsWith("benchmarkBenchmark")) {
                signingConfig = signingConfigs.getByName("debug")
            }
        }
    }

    sourceSets["main"].assets.srcDir(rootProject.file("shared/demo"))

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
    // Screenshot tests (Roborazzi on Robolectric, no emulator) read the app's resources and fonts.
    testOptions { unitTests.isIncludeAndroidResources = true }
    lint {
        warningsAsErrors = false
        abortOnError = true
        checkReleaseBuilds = true
    }
}

// A release build with missing or malformed config keys would ship with the nightly update off, or crash.
// Fail it at build time instead (docs/RUNBOOK.md, "Build configuration").
val releaseKeys = setting("STARUCATION_CONFIG_KEYS")
val releaseEnv = setting("STARUCATION_CONFIG_ENV", "production")
tasks.matching { it.name == "preReleaseBuild" }.configureEach {
    doFirst {
        check(releaseEnv.isNotBlank()) { "STARUCATION_CONFIG_ENV is blank" }
        val entries = releaseKeys.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        check(entries.size in 1..2) { "STARUCATION_CONFIG_KEYS needs the current key and at most the next key" }
        entries.forEach { entry ->
            val parts = entry.split(':')
            check(parts.size == 3 && parts[1].toLongOrNull() != null) { "STARUCATION_CONFIG_KEYS entries are kid:epoch:base64" }
            check(Base64.getDecoder().decode(parts[2]).size == 32) { "each config key is a 32-byte Ed25519 public key" }
        }
    }
}

// Startup profile (D-060): generated on the CI emulator by the baselineprofile module (profile.yml) and kept in
// src/main/generated/baselineProfiles, so every build ships it. Never generated during an ordinary build.
baselineProfile {
    mergeIntoMain = true
    saveInSrc = true
    automaticGenerationDuringBuild = false
}

dependencies {
    implementation(project(":shared"))
    implementation(libs.androidx.profileinstaller)
    baselineProfile(project(":baselineprofile"))
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.ktor.client.okhttp)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.navigation.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons)
    implementation(libs.androidx.compose.ui.tooling.preview)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.androidx.datastore.preferences)
    implementation(libs.tink.android)
    implementation(libs.androidx.work.runtime)
    implementation(libs.firebase.messaging)
    implementation(libs.androidx.browser)
    implementation(libs.androidx.biometric)

    testImplementation(libs.kotlin.test)
    testImplementation(libs.junit4)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.atf)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}

// A failing unit test shows its own message in the CI log, not only the line number.
tasks.withType<Test>().configureEach {
    testLogging { exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}
