package io.github.legogit007.tvrouter

import android.content.Context
import androidx.core.content.edit
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/**
 * Location check (docs/location-check.md): off by default. When you turn it
 * on and select Check locations, TV Router asks four public IP-location
 * services, through each country's tunnel, where they place that tunnel's
 * exit IP (golib/internal/geocheck): Cloudflare, country.is (MaxMind
 * GeoLite2), ipapi.is and proxycheck.io (which also says whether the IP is
 * known as a VPN or hosting address). Results are shown, never stored.
 */
object LocationCheck {
    private const val PREFS = "location_check"
    private const val KEY_ON = "on"
    private const val KEY_PROXYCHECK = "proxycheck_key"

    fun enabled(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_ON, false)

    fun setEnabled(ctx: Context, on: Boolean) = prefs(ctx).edit { putBoolean(KEY_ON, on) }

    /** Your own proxycheck.io API key (optional; raises its daily limit). */
    fun proxycheckKey(ctx: Context): String = prefs(ctx).getString(KEY_PROXYCHECK, "").orEmpty()

    /** Saves [key] ("" removes it). Throws if it isn't a proxycheck.io key. */
    fun setProxycheckKey(ctx: Context, key: String) {
        val k = key.trim()
        require(KEY.matches(k)) { "A proxycheck.io key has letters, digits and hyphens only." }
        prefs(ctx).edit { if (k.isEmpty()) remove(KEY_PROXYCHECK) else putString(KEY_PROXYCHECK, k) }
    }

    private val KEY = Regex("[A-Za-z0-9-]{0,64}")

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** One service's answer, ready to show. */
    data class Seen(
        val source: String,
        /** ISO country code, or null when the service gave none. */
        val country: String?,
        /** The country as the service named it, when it isn't a code we know. */
        val name: String? = null,
        val vpn: Boolean = false,
        val hosting: Boolean = false,
        val proxy: Boolean = false,
        val operator: String? = null,
        val network: String? = null,
        val error: String? = null
    )

    /** One country's check. */
    data class Row(val country: String, val ip: String?, val seen: List<Seen>, val error: String? = null) {
        /** Services that place the exit IP in another country than the one it's for. */
        val elsewhere: List<Seen>
            get() = seen.filter { it.country != null && it.country != Privacy.isoRegion(country) }

        /** Whether any service lists the IP as a VPN, proxy or hosting address. */
        val flagged: Boolean get() = seen.any { it.vpn || it.proxy || it.hosting }
    }

    /** Reads the JSON of Router.checkLocations / Prober.checkLocations. */
    fun parse(json: String): List<Row> {
        val a = JSONArray(json)
        return List(a.length()) { i ->
            val o = a.getJSONObject(i)
            val s = o.optJSONArray("sources") ?: JSONArray()
            Row(
                country = o.getString("country"),
                ip = o.optString("ip").ifEmpty { null },
                seen = List(s.length()) { seen(s.getJSONObject(it)) },
                error = o.optString("error").ifEmpty { null }
            )
        }
    }

    private fun seen(o: JSONObject): Seen {
        val name = o.optString("countryName").ifEmpty { null }
        val code = o.optString("country").ifEmpty { null } ?: name?.let(::codeFor)
        return Seen(
            source = o.getString("name"),
            country = code,
            name = name.takeIf { code == null },
            vpn = o.optBoolean("vpn"),
            hosting = o.optBoolean("hosting"),
            proxy = o.optBoolean("proxy"),
            operator = o.optString("operator").ifEmpty { null },
            network = o.optString("network").ifEmpty { null },
            error = o.optString("error").ifEmpty { null }
        )
    }

    /** ISO code for an English country name (ipapi.is gives names), or null. */
    fun codeFor(name: String): String? {
        val n = name.trim().lowercase(Locale.ROOT)
        ALIASES[n]?.let { return it }
        return Locale.getISOCountries().firstOrNull {
            Locale.Builder().setRegion(it).build().getDisplayCountry(Locale.ENGLISH).lowercase(Locale.ROOT) == n
        }
    }

    /** Common English names that differ from Java's (CLDR) names. */
    private val ALIASES = mapOf(
        "hong kong" to "HK", "macau" to "MO", "macao" to "MO", "turkey" to "TR", "czech republic" to "CZ",
        "russia" to "RU", "south korea" to "KR", "korea, republic of" to "KR", "vietnam" to "VN", "taiwan" to "TW",
        "united states of america" to "US", "usa" to "US", "uk" to "GB", "great britain" to "GB",
        "the netherlands" to "NL", "ivory coast" to "CI", "burma" to "MM", "palestine" to "PS", "iran" to "IR",
        "syria" to "SY", "laos" to "LA", "moldova" to "MD", "bolivia" to "BO", "venezuela" to "VE", "tanzania" to "TZ"
    )
}
