package io.github.legogit007.tvrouter.baselineprofile

import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Records which code TV Router runs on its critical path, so Android compiles
 * it ahead of time at install (Baseline Profiles overview). Run with
 * `./gradlew -Pe2e :app:generateReleaseBaselineProfile`; the result lands in
 * app/src/release/generated/baselineProfiles.
 *
 * The journeys are what everyone does: open the app, then move down the left
 * list so each pane is built once. It never presses Select, so it never turns
 * routing on or opens a system dialog.
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {
    @get:Rule
    val rule = BaselineProfileRule()

    // Start-up alone is also kept as the Startup Profile, which R8 uses to put
    // start-up code first in the APK (create-baselineprofile: tests related to
    // start-up go in a block with includeInStartupProfile set to true).
    @Test
    fun startup() = rule.collect(packageName = targetAppId(), includeInStartupProfile = true) {
        pressHome()
        startActivityAndWait()
    }

    // Moving through the panes goes in the Baseline Profile only: it runs after
    // start-up, so it doesn't belong at the front of the APK.
    @Test
    fun panes() = rule.collect(packageName = targetAppId()) {
        pressHome()
        startActivityAndWait()
        browsePanes()
    }
}

/** The app under test, from the module's build (`targetAppId`). */
internal fun targetAppId(): String = InstrumentationRegistry.getArguments().getString("targetAppId")
    ?: error("targetAppId instrumentation argument missing; run through Gradle")

/** Down the left list one row at a time, waiting for each pane to be drawn. */
internal fun MacrobenchmarkScope.browsePanes() {
    repeat(LEFT_ROWS) {
        device.pressDPadDown()
        device.waitForIdle()
    }
}

/**
 * Enough to reach every pane on a fresh test copy, which has no apps yet: the
 * left list is then its 8 fixed rows. Each app you add adds a row.
 */
private const val LEFT_ROWS = 12
