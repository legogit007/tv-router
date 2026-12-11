package io.github.legogit007.tvrouter

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import androidx.core.graphics.drawable.toBitmap
import androidx.datastore.preferences.core.booleanPreferencesKey

/**
 * One launchable app as shown on the screen. [tv]: it has a TV launcher entry
 * (LEANBACK_LAUNCHER); false for apps that only have a phone launcher entry,
 * listed only with "Show all apps".
 */
class TvApp(val pkg: String, val label: String, val icon: Bitmap, val uid: Int = -1, val tv: Boolean = true)

/**
 * Which apps exist and which of them may be routed.
 *
 * Visibility comes from the manifest <queries>: LEANBACK_LAUNCHER and LAUNCHER
 * activities, plus the android.net.VpnService intent so other VPN apps can be
 * recognised (developer.android.com/training/package-visibility/declaring).
 */
class AppCatalog(private val context: Context) {
    private val pm = context.packageManager

    /**
     * Icons drawn once per app version and reused. The TV memory
     * guide says to cache "elements … which are unlikely to change" rather
     * than re-allocating bitmaps, and reusing the same Bitmap object lets
     * Compose skip redrawing unchanged rows. Worker thread only.
     */
    private val icons = HashMap<String, Pair<Long, Bitmap>>()

    /**
     * Every app with a launcher entry, except TV Router itself. Apps with a
     * TV entry come first in the query and keep tv = true; apps with only a
     * phone entry (CATEGORY_LAUNCHER: sideloaded phone apps, and on some TVs
     * built-in apps) have tv = false and are offered only with "Show all apps".
     */
    fun launchable(): List<TvApp> {
        val iconPx = (48 * context.resources.displayMetrics.density).toInt()
        val tvPkgs = query(Intent.CATEGORY_LEANBACK_LAUNCHER)
        val tvSet = tvPkgs.map { it.packageName }.toSet()
        val apps = (tvPkgs + query(Intent.CATEGORY_LAUNCHER))
            .filter { it.packageName != context.packageName }
            .distinctBy { it.packageName }
        icons.keys.retainAll(apps.map { it.packageName }.toSet()) // forget uninstalled apps
        return apps.map {
            TvApp(it.packageName, pm.getApplicationLabel(it).toString(), icon(it, iconPx), it.uid, it.packageName in tvSet)
        }.sortedBy { it.label.lowercase() }
    }

    private fun query(category: String): List<ApplicationInfo> = try {
        pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(category), 0)
            .map { it.activityInfo.applicationInfo }
    } catch (_: Exception) {
        emptyList()
    }

    private fun icon(info: ApplicationInfo, px: Int): Bitmap {
        val version = try {
            pm.getPackageInfo(info.packageName, 0).lastUpdateTime
        } catch (_: Exception) {
            0L
        }
        icons[info.packageName]?.let { (v, bmp) -> if (v == version) return bmp }
        return pm.getApplicationIcon(info).toBitmap(px, px).also { icons[info.packageName] = version to it }
    }

    /**
     * Apps that can be added (see [Eligibility.allowed]). [showAll] is the
     * "Show all apps" switch on the Add an app pane.
     */
    fun eligible(apps: List<TvApp>, showAll: Boolean = false): List<TvApp> {
        val vpnApps = pm.queryIntentServices(Intent(VPN_SERVICE_ACTION), 0)
            .map { it.serviceInfo.packageName }.toSet()
        return apps.filter { app ->
            val info = try {
                pm.getApplicationInfo(app.pkg, 0)
            } catch (_: Exception) {
                return@filter false
            }
            Eligibility.allowed(
                app.pkg,
                tv = app.tv,
                system = info.flags and ApplicationInfo.FLAG_SYSTEM != 0,
                updatedSystem = info.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP != 0,
                vpn = app.pkg in vpnApps,
                showAll = showAll
            )
        }
    }

    /** "Show all apps" on the Add an app pane, off by default. */
    fun showAll(): Boolean = settings()[KEY_SHOW_ALL] ?: false

    fun setShowAll(on: Boolean) = settings().edit { it[KEY_SHOW_ALL] = on }

    private fun settings() = Settings.file(context, FILE)

    internal companion object {
        private const val VPN_SERVICE_ACTION = "android.net.VpnService"
        const val FILE = "apps"
        val KEY_SHOW_ALL = booleanPreferencesKey("show_all")
    }
}

/**
 * Which apps the Add an app pane offers. Pure, so it is unit-tested.
 *
 * Never VPN apps (they declare a service for android.net.VpnService, per the
 * VPN guide's manifest example): two VPNs can't run at once.
 *
 * Default (showAll off): apps with a TV launcher entry that aren't the TV's
 * own system tools. TV makers (Toshiba, Sony, TCL…) often ship YouTube,
 * Netflix and Prime Video inside the system image, so FLAG_SYSTEM alone would
 * hide them: a system app is still listed when it has been updated from the
 * store (FLAG_UPDATED_SYSTEM_APP: a real app, not firmware) or is a known
 * streaming app, unless it is a store/settings/launcher package.
 *
 * showAll on: every app with any launcher entry, system and phone-only apps
 * included, for TVs whose apps the default rule misses.
 */
object Eligibility {
    fun allowed(pkg: String, tv: Boolean, system: Boolean, updatedSystem: Boolean, vpn: Boolean, showAll: Boolean): Boolean {
        if (vpn) return false
        if (showAll) return true
        if (pkg in SYSTEM_TOOLS) return false
        if (pkg in STREAMING_APPS) return true // also without a TV entry (Fire TV apps may have only LAUNCHER)
        return tv && (!system || updatedSystem)
    }

    /** Preinstalled streaming apps to list even if never updated. */
    val STREAMING_APPS = setOf(
        AdJump.YOUTUBE,
        "com.google.android.youtube.tvmusic",
        "com.google.android.youtube.tvkids",
        AdJump.YOUTUBE_FIRE_TV, // YouTube on Fire TV (Toshiba Fire TV sets)
        "com.netflix.ninja",
        "com.amazon.amazonvideo.livingroom",
        "com.disney.disneyplus",
        "com.apple.atve.androidtv.appletv",
        "com.spotify.tv.android"
    )

    /** Updated system apps that are TV tools, not apps to route. */
    val SYSTEM_TOOLS = setOf(
        "com.android.vending",
        "com.android.tv.settings",
        "com.google.android.tvlauncher",
        "com.google.android.apps.tv.launcherx",
        "com.google.android.tungsten.setupwraith",
        "com.google.android.katniss",
        "com.google.android.leanbacklauncher"
    )
}
