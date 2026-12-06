package io.github.legogit007.tvrouter

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which apps the Add an app pane offers (AppCatalog.kt, Eligibility). */
class EligibilityTest {
    private fun ok(
        pkg: String = "com.example.tvapp",
        tv: Boolean = true,
        system: Boolean = false,
        updatedSystem: Boolean = false,
        vpn: Boolean = false,
        showAll: Boolean = false
    ) = Eligibility.allowed(pkg, tv, system, updatedSystem, vpn, showAll)

    // Default list: ordinary TV apps are listed.
    @Test fun userTvAppListed() = assertTrue(ok())

    @Test fun phoneOnlyAppHiddenByDefault() = assertFalse(ok(tv = false))

    @Test fun firmwareSystemAppHidden() = assertFalse(ok(system = true))

    @Test fun vpnAppHidden() = assertFalse(ok(vpn = true))

    @Test fun vpnAppHiddenEvenWithShowAll() = assertFalse(ok(vpn = true, showAll = true))

    // System tools stay hidden by default, even when updated from the store.
    @Test fun playStoreHidden() = assertFalse(ok("com.android.vending", system = true, updatedSystem = true))

    @Test fun tvSettingsHidden() = assertFalse(ok("com.android.tv.settings", system = true))

    // Preinstalled streaming apps (Toshiba and other TV makers).
    @Test fun updatedSystemAppListed() = assertTrue(ok("com.oem.someapp", system = true, updatedSystem = true))

    @Test fun builtInYouTubeListed() = assertTrue(ok(AdJump.YOUTUBE, system = true))

    @Test fun fireTvYouTubeListedWithoutTvEntry() = assertTrue(ok("com.amazon.firetv.youtube", tv = false, system = true))

    // Show all apps: everything with a launcher entry except VPN apps.
    @Test fun showAllListsSystemApps() = assertTrue(ok(system = true, showAll = true))

    @Test fun showAllListsPhoneOnlyApps() = assertTrue(ok(tv = false, showAll = true))

    @Test fun showAllListsSystemTools() = assertTrue(ok("com.android.tv.settings", system = true, showAll = true))
}
