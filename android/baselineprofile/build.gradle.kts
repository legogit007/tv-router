// Generates TV Router's Baseline Profile and measures start-up with and
// without it. Runs on a real TV over adb: a com.android.test module, per
// developer.android.com/topic/performance/baselineprofiles/create-baselineprofile
// and .../benchmarking/macrobenchmark-overview. The TV (Android 14) needs no
// root: Macrobenchmark 1.2.0-alpha06 and later generate profiles without root
// on Android 13 (API 33) and higher.
//
// Always run with -Pe2e, so the benchmark builds install as a separate app
// (io.github.legogit007.tvrouter.e2e) and never replace the installed one:
//   ./gradlew -Pe2e :app:generateReleaseBaselineProfile
//   ./gradlew -Pe2e :baselineprofile:connectedBenchmarkReleaseAndroidTest
// (docs/building.md, "Baseline Profile").
plugins {
    id("com.android.test")
    id("androidx.baselineprofile")
}

val e2e = providers.gradleProperty("e2e").isPresent

android {
    namespace = "io.github.legogit007.tvrouter.baselineprofile"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        minSdk = 29
        targetSdk = 37
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // The app under test: app/build.gradle.kts's applicationId and its
        // -Pe2e suffix. Change both together.
        testInstrumentationRunnerArguments["targetAppId"] =
            "io.github.legogit007.tvrouter" + if (e2e) ".e2e" else ""
    }

    targetProjectPath = ":app"

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

// Generate on the TV connected over adb, not a Gradle Managed Device: an
// emulator can't stand in for the TV's start-up, and measuring on one
// "likely provides incorrect results" (measure-baselineprofile).
baselineProfile {
    useConnectedDevices = true
}

dependencies {
    // Newest stable releases on Google Maven: benchmark 1.5.0 (2026-09-09),
    // androidx.test.ext:junit 1.3.0, UI Automator 2.4.1.
    implementation("androidx.benchmark:benchmark-macro-junit4:1.5.0")
    implementation("androidx.test.ext:junit:1.3.0")
    implementation("androidx.test.uiautomator:uiautomator:2.4.1")
}

// Without -Pe2e these builds would carry the release app's id, and installing
// them on the TV would replace the app you use, and its configs, with a
// debug-signed copy. Refuse to run on a device without it.
tasks.matching { it.name.startsWith("connected") }.configureEach {
    // A Provider, not the script's own value, so the check also works with
    // Gradle's configuration cache.
    val e2eSet = providers.gradleProperty("e2e").map { true }.orElse(false)
    doFirst {
        if (!e2eSet.get()) throw GradleException("Run with -Pe2e so the test copy installs next to the real app (docs/building.md).")
    }
}
