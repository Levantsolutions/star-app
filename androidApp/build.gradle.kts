import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

/**
 * Build configuration comes from environment variables or the untracked local.properties,
 * never from the repository (docs/PROMPT.md 2.4 and 5.1). See docs/RUNBOOK.md, "Build configuration".
 */
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun setting(name: String, default: String = ""): String =
    System.getenv(name) ?: localProps.getProperty(name) ?: default
fun quoted(value: String) = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

android {
    namespace = "com.starucation.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.starucation.app"
        minSdk = 26
        targetSdk = 35
        versionCode = setting("STARUCATION_VERSION_CODE", "1").toInt()
        versionName = setting("STARUCATION_VERSION_NAME", "0.1.0")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // Public address of the platform for the public update bundles (section 9). Configuration, not code.
        buildConfigField("String", "PLATFORM_PUBLIC_ADDRESS", quoted(setting("STARUCATION_PLATFORM_PUBLIC_ADDRESS")))
        // Pinned Ed25519 public keys for update bundles: "keyId:base64,keyId:base64" (current + rotation).
        buildConfigField("String", "BUNDLE_PUBLIC_KEYS", quoted(setting("STARUCATION_BUNDLE_PUBLIC_KEYS")))
        // "Explore a demo school" can be switched off per build (section 0.1.3).
        buildConfigField("boolean", "DEMO_ENABLED", setting("STARUCATION_DEMO_ENABLED", "true"))
        buildConfigField("String", "CONTRACT_VERSION", quoted("1"))
        buildConfigField("boolean", "ALLOW_LOCAL_HOSTS", "false")
        // Prefilled school address for development builds only. Supplied by the owner; never committed.
        buildConfigField("String", "DEV_SCHOOL_ADDRESS", quoted(""))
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

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            buildConfigField("boolean", "ALLOW_LOCAL_HOSTS", "true")
            buildConfigField("String", "DEV_SCHOOL_ADDRESS", quoted(setting("STARUCATION_DEV_SCHOOL_ADDRESS")))
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Play App Signing re-signs for the store; this is the owner's upload key (docs/RUNBOOK.md).
            signingConfigs.findByName("upload")?.let { signingConfig = it }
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
    lint {
        warningsAsErrors = false
        abortOnError = true
        checkReleaseBuilds = true
    }
}

// A release build without pinned bundle keys or the public address would ship with the nightly update off.
// Fail it rather than ship that by accident (docs/RUNBOOK.md, "Build configuration").
val releaseKeys = setting("STARUCATION_BUNDLE_PUBLIC_KEYS")
val releaseAddress = setting("STARUCATION_PLATFORM_PUBLIC_ADDRESS")
tasks.matching { it.name == "preReleaseBuild" }.configureEach {
    doFirst {
        check(releaseKeys.isNotBlank()) { "STARUCATION_BUNDLE_PUBLIC_KEYS is not set for a release build" }
        check(releaseAddress.isNotBlank()) { "STARUCATION_PLATFORM_PUBLIC_ADDRESS is not set for a release build" }
    }
}

// Push is wired only when the owner has placed google-services.json locally or in CI (never committed).
if (file("google-services.json").exists()) {
    apply(plugin = libs.plugins.google.services.get().pluginId)
}

dependencies {
    implementation(project(":shared"))
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.play.services)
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
    implementation(libs.androidx.browser)
    implementation(libs.androidx.biometric)
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.messaging)

    testImplementation(libs.kotlin.test)
    testImplementation(libs.junit4)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.atf)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
