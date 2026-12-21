import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Fork-owned module (MY_CHANGES.md, docs/fork/fork-core.md): pure engine code
// of the fork (myqt dictionary engine, myimport parsing/cleaning/EPUB builder).
// An Android library so contextual pieces like the asset-backed dictionary
// store can live beside the pure Kotlin engines.
plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.chmouel.liseur.forkcore"

    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        minSdk = 26
    }

    // Match the app's fork-only build types so `assemblePlayDev` resolves.
    buildTypes {
        create("dev") {
            initWith(getByName("debug"))
        }
        create("devOptimized") {
            initWith(getByName("debug"))
            matchingFallbacks += listOf("release", "debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(libs.jsoup)
    // Fork-only: linear-time regex for the import chapter pattern (no backtracking).
    implementation(libs.re2j)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.coroutines.core)
    // Annotations on the TextFixRule entity; Room itself runs in :app.
    implementation(libs.room.runtime)
    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.mockwebserver)
    // The platform org.json is a stub in unit tests.
    testImplementation(libs.json)
}
