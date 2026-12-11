plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("androidx.baselineprofile")
}

android {
    namespace = "io.github.legogit007.tvrouter"
    // API 37: newest level in the SDK manager's stable channel
    // (platforms;android-37.0) and the max AGP 9.5 supports. Syntax per the
    // AGP 9.5 CompileSdkSpec reference: release(N) { minorApiLevel = M }.
    // 37.1 (minor API level): Compose 1.13 (BOM 2026.11.01) requires compiling
    // against 37.1 or later. targetSdk stays 37, so runtime
    // behaviour doesn't change.
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        // Also named in ../baselineprofile/build.gradle.kts (targetAppId),
        // with the -Pe2e suffix below. Change both together.
        applicationId = "io.github.legogit007.tvrouter"
        minSdk = 29 // getConnectionOwnerUid, which per-app routing needs, is API 29
        targetSdk = 37
        versionCode = 55
        versionName = "0.20.0"

        // Ship ARM code only: Android TV devices (Google TV Streamer, Chromecast,
        // Shield, TV sets) are ARM. The x86/x86_64 copies of the Go library are
        // for emulators and added ~31 MB to the APK.
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    // kotlinx.coroutines' README (Android section): DebugProbesKt.bin is only
    // used by the coroutine debugger and should be excluded from the app.
    packaging {
        resources {
            excludes += "DebugProbesKt.bin"
        }
    }

    buildTypes {
        // Release: not debuggable (android-debuggable risk page), shrunk and
        // obfuscated with R8. Left unsigned here on purpose: you sign it
        // yourself with apksigner so your key passwords never touch this
        // project (app-signing: "Remove signing information from your build files").
        // `./gradlew assembleDebug -Pe2e` builds a debug app with its own id
        // (io.github.legogit007.tvrouter.e2e), so end-to-end tests can run on the TV
        // next to the installed release app without touching it or its configs.
        debug {
            if (providers.gradleProperty("e2e").isPresent) applicationIdSuffix = ".e2e"
        }
        release {
            // -Pe2e also gives a release build its own id, so a release-speed copy
            // can be measured on the TV next to the installed app.
            if (providers.gradleProperty("e2e").isPresent) applicationIdSuffix = ".e2e"
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    // Compose for TV UI (developer.android.com/training/tv/playback/compose).
    // buildConfig: BuildConfig.DEBUG keeps debug logging out of release builds.
    // AGP 8+ no longer generates BuildConfig unless asked.
    buildFeatures {
        compose = true
        buildConfig = true
    }

    // Screenshot tests of the screen's previews (src/screenshotTest), rendered
    // on the JVM with Android's layout renderer, no TV or emulator needed.
    // Setup per developer.android.com/studio/preview/compose-screenshot-testing-with-testsuites
    // (AGP 9.5.0-alpha03 or later; experimental). Engine 0.0.1-alpha17: newest on
    // Google Maven (2026-10-30). Record: ./gradlew updateDebugScreenshotTestDefaultTestSuite;
    // check: ./gradlew testDebugScreenshotTestDefaultTestSuite (docs/building.md).
    testOptions {
        screenshotTests.create("screenshotTest") {
            engineVersion = "0.0.1-alpha17"
            targetVariants.add("debug")
            dependencies {
                implementation(project.dependencies.platform("androidx.compose:compose-bom:2026.11.01"))
                implementation("androidx.compose.ui:ui-tooling")
                implementation("com.android.tools.screenshot:screenshot-validation-api:0.0.1-alpha17")
            }
        }
    }

    compileOptions {
        // Built-in Kotlin takes its jvmTarget from targetCompatibility.
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    // Built from ../../golib with `gomobile bind` (see docs/building.md).
    implementation(files("libs/golib.aar"))

    // Compose for TV. Versions checked 2026-11-20: Compose BOM 2026.11.01 (bom-mapping page) and
    // activity-compose 1.13.0 (developer.android.com/develop/ui/compose/compiler),
    // tv-material 1.1.0 stable (androidx releases page, 2026-05-06).
    // Mobile androidx.compose.material3 is deliberately NOT added: the
    // Compose for TV guide warns against mixing it with tv-material.
    val composeBom = platform("androidx.compose:compose-bom:2026.11.01")
    implementation(composeBom)
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.activity:activity-compose:1.13.0")
    // The screen's state holder (RouterViewModel) and lifecycle-aware state
    // collection (collectAsStateWithLifecycle), as the architecture
    // recommendations ask (developer.android.com/topic/architecture/recommendations).
    // 2.11.1: newest stable on Google Maven (2026-12-11).
    implementation("androidx.lifecycle:lifecycle-viewmodel:2.11.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.tv:tv-material:1.1.0")
    implementation("androidx.compose.ui:ui-tooling-preview")

    // androidx.core is used directly (SharedPreferences.edit, Drawable.toBitmap,
    // String.toUri), so it is declared rather than taken from whatever the
    // libraries above pull in. 1.19.1 (Google Maven).
    implementation("androidx.core:core-ktx:1.19.1")

    // QR code for "Send from phone" (docs/send-from-phone.md). zxing core 3.5.4:
    // latest on Maven Central (2026-11-16), Apache-2.0, no runtime
    // dependencies, no OSV advisories.
    implementation("com.google.zxing:core:3.5.4")
    debugImplementation("androidx.compose.ui:ui-tooling")

    // Installs the app's Baseline Profile on devices whose app store doesn't
    // (sideloaded installs, like this app's). Already pulled in by Compose;
    // declared because Macrobenchmark needs 1.3 or later (Macrobenchmark
    // overview). 1.4.1: newest stable on Google Maven.
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")

    // The Baseline Profile is generated by ../baselineprofile on the TV
    // (developer.android.com/topic/performance/baselineprofiles/create-baselineprofile)
    // and kept in src/release/generated/baselineProfiles.
    baselineProfile(project(":baselineprofile"))

    // Local JVM unit tests (src/test; developer.android.com/training/testing/local-tests).
    // JUnit 4.13.2: latest JUnit 4 on Maven Central (2026-11-29), the runner
    // AGP's local tests use by default. No Android framework is needed: the
    // tested code is plain Kotlin and java.io.
    testImplementation("junit:junit:4.13.2")

    // Android Lint runs from its own classpath (androidLintTool), which brings in
    // some of the same advisory-affected libraries as AGP. Same fixed versions
    // and reasons as the buildscript constraints in ../build.gradle.kts. Lint runs
    // only at build time; none of this is packaged in the app.
    constraints {
        add("androidLintTool", "com.google.guava:guava:33.8.0-jre")
        add("androidLintTool", "org.apache.commons:commons-lang3:3.22.0")
        add("androidLintTool", "org.apache.httpcomponents:httpmime:4.5.14")
        listOf("bcprov", "bcpkix", "bcutil").forEach { module ->
            add("androidLintTool", "org.bouncycastle:$module-jdk18on:1.87")
        }
    }
}
