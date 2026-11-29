import java.util.Properties
import org.jetbrains.kotlin.compose.compiler.gradle.ComposeFeatureFlag

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

// Accounts (Firebase Auth + Firestore backup) need the project's google-services.json in app/.
// Without it the app still builds and runs fully on the phone; sign-in shows as not set up.
if (file("google-services.json").exists()) {
    apply(plugin = "com.google.gms.google-services")
}

/**
 * Version from git: versionCode = number of commits on HEAD, versionName = "1.0.<count>", so every
 * new commit installs as an update over the last build. Falls back to 2 (above the old fixed
 * versionCode 1) when git or the history is unavailable, e.g. a source zip. CI must check out the
 * full history (fetch-depth: 0) or a shallow clone would always count 1.
 */
val gitCommitCount: Int = runCatching {
    providers.exec {
        commandLine("git", "rev-list", "--count", "HEAD")
        isIgnoreExitValue = true
    }.standardOutput.asText.get().trim().toInt()
}.getOrDefault(0)
val autoVersionCode: Int = maxOf(gitCommitCount, 2)

android {
    namespace = "com.mindpill.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.mindpill.app"
        minSdk = 26
        targetSdk = 35
        versionCode = autoVersionCode
        versionName = "1.0.$autoVersionCode"
    }

    // MindPill's permanent release key (app/keystore.properties + app/mindpill-release.jks), so
    // every build, on any machine or CI runner, is signed the same way: updates install over
    // older versions, and the SHA-1/SHA-256 registered in Firebase always match. Falls back to
    // the debug key only if the keystore isn't there.
    val releaseKey = file("keystore.properties").takeIf { it.exists() }?.let { f ->
        Properties().apply { f.inputStream().use { load(it) } }
    }
    signingConfigs {
        if (releaseKey != null) {
            create("release") {
                storeFile = file(releaseKey.getProperty("storeFile"))
                storePassword = releaseKey.getProperty("storePassword")
                keyAlias = releaseKey.getProperty("keyAlias")
                keyPassword = releaseKey.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            // The APK CI publishes: R8-optimised (shrunk, inlined, devirtualised) with unused
            // resources removed, and signed with MindPill's permanent release key.
            isMinifyEnabled = true
            isShrinkResources = true
            // Phones only: SQLCipher's native library is ~5 MB per ABI, and x86 builds only serve
            // emulators (the debug APK keeps every ABI).
            ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

composeCompiler {
    // Strong skipping is on by default (Kotlin 2.0.20+); add fewer groups in non-skippable code.
    // The stability file marks immutable java.time and domain types stable.
    featureFlags.add(ComposeFeatureFlag.OptimizeNonSkippingGroups)
    stabilityConfigurationFile.set(rootProject.layout.projectDirectory.file("compose_stability.conf"))
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    // Installs the baseline profile (ours + the ones Compose ships) on sideloaded installs, so hot
    // UI code is AOT-compiled from the first launch instead of interpreted.
    implementation(libs.androidx.profileinstaller)
    // Media session + MediaStyle for Calm audio: system media controls and OEM islands.
    implementation(libs.androidx.media)

    // Optional account: Google Sign-In (Credential Manager) + SMS code, Firestore backup.
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.auth)
    implementation(libs.firebase.firestore)
    // App Check: Firebase only serves requests from the genuine app (Play Integrity, free tier).
    // Debug builds use the debug provider instead, which never ships in the release APK.
    implementation(libs.firebase.appcheck.playintegrity)
    debugImplementation(libs.firebase.appcheck.debug)
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play.services)
    implementation(libs.googleid)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.haze)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.androidx.room.runtime)
    // SQLCipher: the Room database is AES-256 encrypted at rest (key wrapped by Android Keystore).
    implementation(libs.sqlcipher)
    implementation(libs.androidx.sqlite)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
