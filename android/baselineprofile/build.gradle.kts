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
    alias(libs.plugins.android.test)
    alias(libs.plugins.androidx.baselineprofile)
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
    implementation(libs.androidx.benchmark.macro.junit4)
    implementation(libs.androidx.test.ext.junit)
    implementation(libs.androidx.test.uiautomator)

    // Macrobenchmark brings these into this module's test APK, which runs only
    // on the TV while a profile is generated, never in the app. wire-runtime
    // 6.4.0 is affected and would otherwise be packaged in that APK; Wire 7
    // removed nothing that Macrobenchmark's generated Perfetto classes call,
    // and added no abstract method they would have to implement. moshi 1.13.0
    // asks for okio 2.10.0; declaring the okio that wire-runtime asks for up
    // front means Gradle never fetches the 2.10.0 metadata, so the checksum
    // file doesn't list an affected version that is never used.
    constraints {
        implementation(libs.wire.runtime) {
            because("GHSA-9rm7-3qhh-h2mc fixed in 6.4.5")
        }
        implementation(libs.okio) {
            because("moshi 1.13.0 asks for okio 2.10.0 (GHSA-w33c-445m-f8w7, fixed in 3.4.0)")
        }
    }

    // Lint runs for this module too, from its own androidLintTool classpath:
    // same constraints and reasons as in ../app/build.gradle.kts.
    constraints {
        listOf(libs.guava, libs.commons.lang3, libs.httpmime)
            .plus(listOf(libs.bouncycastle.bcprov, libs.bouncycastle.bcpkix, libs.bouncycastle.bcutil))
            .forEach { add("androidLintTool", it) }
    }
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
