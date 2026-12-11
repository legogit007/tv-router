package io.github.legogit007.tvrouter

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.net.toUri
import io.github.legogit007.tvrouter.ui.AppPrivacy
import io.github.legogit007.tvrouter.ui.BackupAskUi
import io.github.legogit007.tvrouter.ui.BlockedSite
import io.github.legogit007.tvrouter.ui.LiveStats
import io.github.legogit007.tvrouter.ui.PendingUi
import io.github.legogit007.tvrouter.ui.PhoneUi
import io.github.legogit007.tvrouter.ui.PrivacyUi
import io.github.legogit007.tvrouter.ui.RestoreUi
import io.github.legogit007.tvrouter.ui.RouterScreen
import io.github.legogit007.tvrouter.ui.RoutingPhase
import io.github.legogit007.tvrouter.ui.Speed
import io.github.legogit007.tvrouter.ui.TvRouterTheme
import io.github.legogit007.tvrouter.ui.UiActions
import io.github.legogit007.tvrouter.ui.UiApp
import io.github.legogit007.tvrouter.ui.UiPermission
import io.github.legogit007.tvrouter.ui.UiState
import io.github.legogit007.tvrouter.ui.UpdatePhase
import io.github.legogit007.tvrouter.ui.UpdateUi
import org.json.JSONArray
import org.json.JSONObject
import phonesend.Phonesend
import tvroute.Tvroute
import wgprobe.Logger
import wgprobe.Prober
import wgprobe.Wgprobe

/**
 * Main TV screen (Compose for TV, two panes). This class
 * owns the state and side effects; ui/RouterScreen.kt only draws it.
 */
class MainActivity :
    ComponentActivity(),
    UiActions {

    private val main = Handler(Looper.getMainLooper())

    /**
     * Tasks can't crash the process, which also runs the VPN: see SafeExecutor.
     * Normal priority on purpose: this thread calls into the Go library, and
     * Go runtime threads it starts would inherit a lowered (background) nice
     * value, then carry routed packets at that priority too.
     */
    private val worker = SafeExecutor { e -> append("Unexpected error: ${e.javaClass.simpleName}: ${e.message}") }
    private lateinit var store: ConfigStore
    private lateinit var routes: RouteStore
    private lateinit var catalog: AppCatalog

    private var state by mutableStateOf(UiState())

    /**
     * The status tick's counters and the log, apart from UiState: both change
     * every few seconds while routing runs, and only the rows that show them
     * read them (RouterScreen's LiveStats). Main thread.
     */
    private var stats by mutableStateOf(LiveStats())
    private var log by mutableStateOf(emptyList<String>())
    private val readStats: () -> LiveStats = { stats }
    private val readLog: () -> List<String> = { log }
    private val logLines = ArrayDeque<String>()

    private val prober: Prober by lazy {
        Wgprobe.newProber(object : Logger {
            // Called from Go; gobind: an exception crossing the boundary exits the program.
            override fun log(line: String) {
                try {
                    append(line)
                } catch (_: Throwable) {}
            }
        })
    }

    // Service log lines only go to the log; they no longer rebuild the whole
    // screen. Real state changes arrive through stateListener.
    private val routeLog: (String) -> Unit = { append(it) }
    private val stateListener: () -> Unit = { main.post { refresh() } }
    private val noticeListener: (String) -> Unit = { line -> main.post { state = state.copy(notice = line) } }

    /** Updater progress, and Android asking to confirm an update. */
    private val updateListener: () -> Unit = {
        main.post {
            state = state.copy(update = updateUi(state.update))
            if (resumed) showUpdateConfirm()
        }
    }

    /** Between onResume and onPause: an activity in front may start Android's install confirmation. */
    private var resumed = false

    /** "Check daily" was toggled on this screen, so state holds the newest value. Main thread. */
    private var dailyTouched = false

    /**
     * While the screen is visible and routing runs, speeds and handshake ages
     * stay current. Only the router's counters are read here; the
     * app list is rebuilt by refresh() on real changes.
     */
    private val statusTick = object : Runnable {
        override fun run() {
            if (demoStats) {
                demoStatus()
            } else if (RouterVpnService.router != null) {
                refreshStatus()
            }
            main.postDelayed(this, STATUS_EVERY_MS)
        }
    }

    /**
     * Debug builds only: the screen shows routing as on and gets made-up
     * counters every 2 s, so recomposition can be measured on the `-Pe2e`
     * copy, which can't take over the VPN while Always-on is set to TV Router.
     * Start it with `adb shell am start -n io.github.legogit007.tvrouter.e2e/io.github.legogit007.tvrouter.MainActivity
     * --ez demo_stats true`. BuildConfig.DEBUG is a constant, so R8 removes it from release.
     */
    private var demoStats = false
    private var demoTick = 0L

    /** Previous counter sample, to turn byte totals into speeds. Worker thread only. */
    private class Sample(
        val router: Any,
        val atMs: Long,
        val apps: Map<Int, Pair<Long, Long>>,
        val countries: Map<String, Pair<Long, Long>>
    )
    private var lastSample: Sample? = null

    /** uid → package of routed apps, for the speed display. Worker thread only. */
    @Volatile private var uidToPkg: Map<Int, String> = emptyMap()

    /** Strict-mode inputs last applied, to restart routing only when they change. */
    private var lastStrictKey: String? = null

    // VpnService reference: call prepare() and launch the returned intent, if non-null.
    private val vpnConsent = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK) {
            sendToService(RouterVpnService.ACTION_START)
        } else {
            notice(getString(R.string.notice_vpn_declined))
        }
    }

    // ---- Send from phone (docs/send-from-phone.md). Main thread only. ----
    private var phoneImport: PhoneImport? = null

    /** Holds the plaintext config until the user answers; never put in UiState. */
    private var pendingConfig: PendingConfig? = null

    /** Holds the decrypted backup until the user answers; never put in UiState. */
    private var pendingRestore: PendingRestore? = null

    /** The next phone session is "Back up with phone" (kept across the permission question). */
    private var phoneBackup = false

    // Local network protection: runtime permission, API 37+ only.
    private val localNetworkPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startPhoneSession() else notice(getString(R.string.phone_no_permission))
    }

    // Notification permission, API 33+ (developer.android.com/develop/ui/
    // views/notifications/notification-permission). Without it the Routing
    // notification isn't shown; routing itself runs the same. Asked once, in
    // context: when you turn routing on, or when you open the screen while
    // routing is on (it usually starts by itself, so the switch is rarely
    // used). Either answer goes on to start routing; it is never asked again,
    // since Android stops showing the dialog after denials anyway. Google TV
    // (Android 14, 2026-11-22) granted it at install with no dialog, both
    // fresh and as an update; the dialog only shows where it isn't granted.
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) RouterVpnService.repostNotification()
        if (startAfterNotificationAsk) {
            startAfterNotificationAsk = false
            requestVpnThenStart()
        }
    }

    /** The Routing switch is waiting for the notification dialog. Kept across recreation. */
    private var startAfterNotificationAsk = false

    /** Shows Android's notification dialog if it was never asked; true when it did. Main thread. */
    private fun askNotificationsOnce(): Boolean {
        if (Build.VERSION.SDK_INT < 33 ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        val asked = java.io.File(filesDir, NOTIFICATIONS_ASKED)
        try {
            if (!asked.createNewFile()) return false // asked before
        } catch (_: java.io.IOException) {
            return false
        }
        notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        return true
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_START_AFTER_ASK, startAfterNotificationAsk)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startAfterNotificationAsk = savedInstanceState?.getBoolean(KEY_START_AFTER_ASK) ?: false
        demoStats = BuildConfig.DEBUG && intent.getBooleanExtra(EXTRA_DEMO_STATS, false)
        store = ConfigStore(this)
        routes = RouteStore(this)
        catalog = AppCatalog(this)
        RouterVpnService.listeners.add(routeLog)
        RouterVpnService.stateListeners.add(stateListener)
        RouterVpnService.noticeListeners.add(noticeListener)
        Updater.listeners.add(updateListener)
        setContent { TvRouterTheme { RouterScreen(state, readStats, readLog, this) } }
        worker.execute {
            val wiped = store.wipeLegacyPlaintext()
            if (wiped > 0) append("Deleted $wiped plaintext config file(s) left by an old version.")
        }
    }

    override fun onResume() {
        super.onResume()
        // A force-stop (Settings › Apps › Force stop, or `am force-stop`)
        // kills routing and cancels the watchdog job, and Android then
        // starts nothing of this app until it is opened again (tested on the
        // TV 2026-11-20: routing stayed off after reopening the app). If you
        // left routing on, opening the app turns it back on. A foreground
        // activity may start a foreground service.
        AutoStart.tryStart(this, "App opened")
        if (AutoStart.isWanted(this) || RouterVpnService.router != null) askNotificationsOnce()
        refresh() // picks up configs imported over adb and the battery choice
        main.removeCallbacks(statusTick)
        main.postDelayed(statusTick, STATUS_EVERY_MS)
        resumed = true
        showUpdateConfirm()
        // Back from Android's confirmation without an answer: end that session.
        Updater.abandonIfUnanswered(this, getString(R.string.notice_update_unanswered))
        // The daily update check, when it's on and due (off by default).
        Updater.checkIfDue(this)
    }

    override fun onPause() {
        resumed = false
        main.removeCallbacks(statusTick)
        super.onPause()
    }

    /** Leaving the app (Home, another app, screen off) closes the phone port at once. */
    override fun onStop() {
        stopPhoneImport()
        super.onStop()
    }

    override fun onDestroy() {
        stopPhoneImport()
        RouterVpnService.listeners.remove(routeLog)
        RouterVpnService.stateListeners.remove(stateListener)
        RouterVpnService.noticeListeners.remove(noticeListener)
        Updater.listeners.remove(updateListener)
        main.removeCallbacks(statusTick)
        worker.execute { prober.stopAll() }
        worker.shutdown()
        super.onDestroy()
    }

    /** Rebuilds the state off the main thread (package queries, cached icons, router status). */
    private fun refresh() {
        if (worker.isShutdown) return
        worker.execute {
            val all = catalog.launchable()
            val byPkg = all.associateBy { it.pkg }
            val routeMap = routes.read()
            val blocked = RouterVpnService.blocked.toSet()
            val added = routes.added().mapNotNull { byPkg[it] } // hides uninstalled apps
            val blockedPrivacy = RouterVpnService.blockedPrivacy.toSet()
            val filteredHome = RouterVpnService.filteredHome.toSet()
            val apps = added.map {
                val routed = routeMap.containsKey(it.pkg)
                UiApp(
                    it.pkg,
                    it.label,
                    it.icon,
                    routeMap[it.pkg],
                    it.pkg in blocked,
                    it.pkg in blockedPrivacy,
                    blockLevel = (if (routed) Blocking.level(this, it.pkg) else Blocking.homeLevel(this, it.pkg)).code,
                    pausedUntil = Blocking.pausedUntil(this, it.pkg),
                    filteredHome = !routed && it.pkg in filteredHome
                )
            }
            // Every app in the VPN has router counters: routed ones and
            // filtered ones on the normal connection.
            uidToPkg = added.filter { routeMap.containsKey(it.pkg) || it.pkg in filteredHome }.associate { it.uid to it.pkg }
            val privacy = buildPrivacy(added.filter { routeMap.containsKey(it.pkg) }, routeMap)
            // Strict mode: if it is on and a routed app's access changed (for
            // example you removed its location permission in Settings), apply
            // it now rather than at the next route change.
            val strictKey = if (privacy.strict) privacy.apps.joinToString { "${it.pkg}:${it.location || it.nearby}" } else ""
            if (lastStrictKey != null && strictKey != lastStrictKey && RouterVpnService.router != null) {
                main.post { sendToService(RouterVpnService.ACTION_RESTART) }
            }
            lastStrictKey = strictKey
            val showAll = catalog.showAll()
            val candidates = catalog.eligible(all, showAll).filter { c -> added.none { it.pkg == c.pkg } }
                .map { UiApp(it.pkg, it.label, it.icon, null, false) }
            val r = RouterVpnService.router
            val tunnels = mutableMapOf<String, Long>()
            if (r != null) {
                try {
                    val rows = JSONObject(r.statusJSON()).optJSONArray("tunnels") ?: JSONArray()
                    for (i in 0 until rows.length()) {
                        val t = rows.getJSONObject(i)
                        tunnels[t.getString("country")] = t.getLong("handshakeAgeSec")
                    }
                } catch (_: Exception) {}
            }
            val countries = store.countries()
            val spares = countries.associateWith { store.spareCount(it) }.filterValues { it > 0 }
            val phase = when (RouterVpnService.phase) {
                RouterVpnService.Phase.OFF -> RoutingPhase.OFF
                RouterVpnService.Phase.STARTING -> RoutingPhase.STARTING
                RouterVpnService.Phase.ON -> RoutingPhase.ON
                RouterVpnService.Phase.UPDATING -> RoutingPhase.UPDATING
            }
            val lists = Blocking.listsInfo(this)
            val permissions = Permissions.declared(this).map {
                UiPermission(it.name, it.granted, it.asksUser, it.onThisAndroid)
            }
            val vpnAllowed = Permissions.vpnAllowed(this)
            val allowed = Blocking.allowed(this)
            val updateBase = UpdateUi(
                supported = Updater.supported(this),
                current = BuildConfig.VERSION_NAME,
                daily = Updater.dailyEnabled(this),
                canInstall = Updater.canInstall(this),
                checkedAt = Updater.lastChecked(this)
            )
            main.post {
                state = state.copy(
                    routingOn = r != null || demoStats, phase = if (demoStats) RoutingPhase.ON else phase,
                    countries = if (demoStats && countries.isEmpty()) DEMO_COUNTRIES else countries,
                    apps = apps, candidates = candidates, showAllApps = showAll,
                    blockingOn = Blocking.enabled(this),
                    lists = lists,
                    adJumpOn = AdJump.enabled(this), adJumpAccess = AdJump.hasAccess(this),
                    finderOn = Blocking.finderEnabled(this),
                    locationOn = LocationCheck.enabled(this),
                    proxycheckKeySet = LocationCheck.proxycheckKey(this).isNotEmpty(),
                    autoListsOn = Blocking.autoUpdateEnabled(this), listsChecked = Blocking.autoUpdateChecked(this),
                    loaded = true,
                    localDevices = LocalNetwork.enabled(this), localDevicesSupported = LocalNetwork.supported,
                    permissions = permissions, vpnAllowed = vpnAllowed,
                    privacy = privacy,
                    allowed = allowed,
                    spares = spares,
                    // "Check daily" as the screen has it: a toggle made while this
                    // refresh ran is newer than what it read.
                    update = updateUi(updateBase.copy(daily = state.update.daily.takeIf { dailyTouched } ?: updateBase.daily))
                )
                stats = stats.copy(tunnels = tunnels, adJumped = AdJump.jumped.get(), finderCount = r?.candidateCount() ?: 0L)
            }
            if (r != null) {
                refreshStatus()
            } else if (!demoStats) {
                main.post {
                    stats = stats.copy(
                        appSpeeds = emptyMap(),
                        countrySpeeds = emptyMap(),
                        blockedByPkg = emptyMap(),
                        recentBlocked = emptyMap(),
                        notResponding = emptyList(),
                        onSpare = emptyMap()
                    )
                }
            }
        }
    }

    /** Privacy check: what this TV and each routed app expose. Worker thread. */
    private fun buildPrivacy(routed: List<TvApp>, routeMap: Map<String, String>): PrivacyUi {
        val (tz, tzRegion) = Privacy.timeZone()
        return PrivacyUi(
            locationOn = Privacy.locationOn(this),
            timeZone = tz,
            tzRegion = tzRegion,
            deviceLanguage = java.util.Locale.getDefault().displayName,
            apps = routed.map { app ->
                val cc = routeMap.getValue(app.pkg)
                val access = Privacy.access(this, app.pkg)
                AppPrivacy(
                    pkg = app.pkg,
                    label = app.label,
                    country = cc,
                    location = Privacy.Access.LOCATION in access,
                    nearby = Privacy.Access.NEARBY in access,
                    suggestedLanguage = Privacy.suggestedLanguage(cc).displayName
                )
            },
            strict = Privacy.strict(this)
        )
    }

    /**
     * Reads the router's counters and turns them into speeds (per app and per
     * country) and the privacy check's network counters. Counters come from TV
     * Router's own engine: Android returns UNSUPPORTED for other apps'
     * TrafficStats since Android 7.
     */
    private fun refreshStatus() {
        if (worker.isShutdown) return
        worker.execute {
            val r = RouterVpnService.router ?: return@execute
            val now = android.os.SystemClock.elapsedRealtime()
            val s = try {
                JSONObject(r.statusJSON())
            } catch (_: Exception) {
                return@execute
            }
            val tunnels = mutableMapOf<String, Long>()
            val notResponding = mutableListOf<String>()
            val onSpare = mutableMapOf<String, Int>()
            val cBytes = mutableMapOf<String, Pair<Long, Long>>()
            var dns = 0L
            val noIpv6 = mutableListOf<String>()
            val rows = s.optJSONArray("tunnels") ?: JSONArray()
            for (i in 0 until rows.length()) {
                val t = rows.getJSONObject(i)
                val cc = t.getString("country")
                if (!t.optBoolean("ipv6", true)) noIpv6 += cc
                tunnels[cc] = t.getLong("handshakeAgeSec")
                if (t.optBoolean("notResponding")) notResponding += cc
                t.optInt("config", 1).let { if (it > 1) onSpare[cc] = it }
                cBytes[cc] = t.optLong("rxBytes") to t.optLong("txBytes")
                dns += t.optLong("dnsFlows")
            }
            val aBytes = mutableMapOf<Int, Pair<Long, Long>>()
            val apps = s.optJSONArray("apps") ?: JSONArray()
            for (i in 0 until apps.length()) {
                val a = apps.getJSONObject(i)
                aBytes[a.getInt("uid")] = a.optLong("rxBytes") to a.optLong("txBytes")
            }
            // A new router (restart) starts its counters at zero: no speed until two samples exist.
            val prev = lastSample?.takeIf { it.router === r }
            val secs = prev?.let { (now - it.atMs) / 1000.0 } ?: 0.0
            fun speed(cur: Pair<Long, Long>, old: Pair<Long, Long>?): Speed {
                if (old == null || secs <= 0) return Speed(0, 0, cur.first, cur.second)
                val down = ((cur.first - old.first).coerceAtLeast(0) * 8 / secs).toLong()
                val up = ((cur.second - old.second).coerceAtLeast(0) * 8 / secs).toLong()
                return Speed(down, up, cur.first, cur.second)
            }
            val byPkg = uidToPkg
            val appSpeeds = aBytes.mapNotNull { (uid, cur) ->
                byPkg[uid]?.let { it to speed(cur, prev?.apps?.get(uid)) }
            }.toMap()
            val countrySpeeds = cBytes.mapValues { (cc, cur) -> speed(cur, prev?.countries?.get(cc)) }
            lastSample = Sample(r, now, aBytes, cBytes)
            val blocked = mutableMapOf<String, Long>()
            try {
                val b = JSONObject(r.blockStatusJSON()).optJSONArray("apps") ?: JSONArray()
                for (i in 0 until b.length()) {
                    val a = b.getJSONObject(i)
                    val pkg = byPkg[a.getInt("uid")] ?: continue
                    // HTTPS/SVCB answers are a privacy measure, not a blocked ad or tracker.
                    blocked[pkg] = a.optLong("dns") + a.optLong("cname") + a.optLong("sni") +
                        a.optLong("quic") + a.optLong("bypass") + a.optLong("stitch")
                }
            } catch (_: Exception) {}
            // Names blocked recently per app, so one can be allowed (blockedrecent.go).
            val recent = mutableMapOf<String, List<BlockedSite>>()
            for ((uid, pkg) in byPkg) {
                try {
                    val a = JSONArray(r.recentBlockedJSON(uid.toLong()))
                    if (a.length() == 0) continue
                    recent[pkg] = (0 until a.length()).map { i ->
                        a.getJSONObject(i).let { BlockedSite(it.getString("name"), it.optLong("count")) }
                    }
                } catch (_: Exception) {}
            }
            val dot = s.optLong("dotRefused")
            val dropped = s.optLong("unroutedPackets")
            // A binder call to the system: made here, not on the main thread.
            val access = AdJump.hasAccess(this)
            main.post {
                stats = stats.copy(
                    tunnels = tunnels,
                    notResponding = notResponding.sorted(),
                    onSpare = onSpare,
                    appSpeeds = appSpeeds,
                    countrySpeeds = countrySpeeds,
                    blockedByPkg = blocked,
                    recentBlocked = recent,
                    adJumped = AdJump.jumped.get(),
                    finderCount = r.candidateCount(),
                    dnsLookups = dns, dotRefused = dot, dropped = dropped, noIpv6 = noIpv6.sorted()
                )
                // Notification access is checked every tick (a grant shows within
                // seconds) but seldom changes, so it stays in UiState, written
                // only when it does.
                if (access != state.adJumpAccess) state = state.copy(adJumpAccess = access)
            }
        }
    }

    /** Debug only (demoStats): counters that change every tick like real ones, and a log line. Main thread. */
    private fun demoStatus() {
        val n = ++demoTick
        val pkgs = state.apps.filter { it.country != null || it.filteredHome }.map { it.pkg }
        fun speed(k: Int) = Speed(1_000_000L * k + (n % 5) * 300_000, 40_000L * k, n * 700_000L * k, n * 20_000L * k)
        stats = LiveStats(
            tunnels = state.countries.associateWith { (n * 2) % 120 },
            notResponding = if (n % 6 < 3) state.countries.take(1) else emptyList(),
            onSpare = if (n % 6 >= 3) state.countries.take(1).associateWith { 2 } else emptyMap(),
            appSpeeds = pkgs.withIndex().associate { (i, p) -> p to speed(i + 1) },
            countrySpeeds = state.countries.withIndex().associate { (i, c) -> c to speed(i + 1) },
            blockedByPkg = pkgs.associateWith { n },
            recentBlocked = pkgs.associateWith { p ->
                (0..(n % 4).toInt()).map { i -> BlockedSite("t$i.tracker-${p.length}.example", n - i) }
            },
            adJumped = n / 5,
            finderCount = n / 3,
            dnsLookups = n * 4, dotRefused = n / 4, dropped = n / 2, noIpv6 = listOf("GB")
        )
        append("Demo tick $n")
    }

    /**
     * [base] (what refresh() read from Android and the preferences) with the
     * updater's live status on top. Main thread.
     */
    private fun updateUi(base: UpdateUi): UpdateUi {
        val s = Updater.status
        val r = s.available
        return base.copy(
            phase = when (s.phase) {
                Updater.Phase.IDLE -> UpdatePhase.IDLE
                Updater.Phase.CHECKING -> UpdatePhase.CHECKING
                Updater.Phase.DOWNLOADING -> UpdatePhase.DOWNLOADING
                Updater.Phase.VERIFYING -> UpdatePhase.VERIFYING
                Updater.Phase.INSTALLING -> UpdatePhase.INSTALLING
            },
            available = r?.version,
            sizeBytes = r?.apkSize ?: 0L,
            notes = r?.notes.orEmpty(),
            upToDate = s.upToDate,
            progress = s.progress,
            error = s.error,
            installFailed = s.installFailed,
            checkedAt = if (s.phase == Updater.Phase.IDLE) Updater.lastChecked(this) else base.checkedAt
        )
    }

    /**
     * Shows Android's install confirmation, if it asked for one. Only while
     * this screen is in front: Android 17 extends its background activity
     * launch limits to IntentSender (behaviour changes, "BAL hardening"), and
     * a screen in front may start another. Main thread.
     */
    private fun showUpdateConfirm() {
        val confirm = Updater.takeConfirm() ?: return
        try {
            startActivity(confirm)
        } catch (e: Exception) {
            append("Install confirmation didn't open: ${e.javaClass.simpleName}")
            Updater.abandon(this, getString(R.string.notice_update_confirm_failed))
        }
    }

    // ---- UiActions ----

    override fun dismissNotice() {
        state = state.copy(notice = null)
    }

    override fun toggleRouting() {
        dismissNotice()
        // Starting or reconnecting is shown on the Routing row; a second
        // press meanwhile would only queue a contradictory command.
        if (state.phase == RoutingPhase.STARTING || state.phase == RoutingPhase.UPDATING) return
        if (RouterVpnService.router != null) {
            // Always stops, also with Always-on VPN set: Google TV has no VPN
            // settings screen (ACTION_VPN_SETTINGS resolves to nothing on the
            // Streamer), so the VPN guide's "send the user to Settings" would
            // leave no way to stop. Android doesn't restart an always-on VPN
            // that stopped itself, and RouterVpnService ignores the next
            // always-on start while routing is off.
            sendToService(RouterVpnService.ACTION_STOP)
            return
        }
        // Only ask for the VPN permission when there is something
        // to route; otherwise say what's missing (NN/g 5, error prevention).
        worker.execute {
            val installed = catalog.launchable().map { it.pkg }.toSet()
            val routed = routes.read().filterKeys { it in installed }
            val countries = store.countries().toSet()
            // Filtered apps on the normal connection need routing on but no country.
            val filtering = Blocking.filteredHomeApps(this).any { it in installed }
            val problem = when {
                filtering -> null
                countries.isEmpty() -> getString(R.string.notice_need_country)
                routed.isEmpty() -> getString(R.string.notice_no_app_country)
                routed.values.none { it in countries } -> getString(R.string.notice_routes_without_config)
                else -> null
            }
            main.post {
                if (problem != null) {
                    notice(problem)
                } else if (askNotificationsOnce()) {
                    startAfterNotificationAsk = true // routing starts after the answer
                } else {
                    requestVpnThenStart()
                }
            }
        }
    }

    /**
     * Opens a system Settings screen. Only a system app may handle it
     * (MATCH_SYSTEM_ONLY), launched by explicit component so no other app can
     * intercept the intent. Returns false if the TV has no such screen.
     */
    private fun openSystemScreen(intent: Intent): Boolean {
        val target = packageManager.queryIntentActivities(intent, PackageManager.MATCH_SYSTEM_ONLY)
            .maxByOrNull { it.priority }?.activityInfo ?: return false
        return try {
            startActivity(intent.setComponent(ComponentName(target.packageName, target.name)))
            true
        } catch (e: Exception) {
            append("Could not open settings (${e.javaClass.simpleName}).")
            false
        }
    }

    override fun setCountry(pkg: String, country: String?) {
        dismissNotice()
        worker.execute {
            routes.set(pkg, country)
            main.post {
                // VPN guide: allowed lists only change with a new connection.
                // The Routing row shows "Reconnecting…" until the service
                // reports it is done.
                if (RouterVpnService.router != null) sendToService(RouterVpnService.ACTION_RESTART)
                refresh()
            }
        }
    }

    override fun addApp(pkg: String) {
        dismissNotice()
        worker.execute {
            routes.add(pkg)
            main.post { refresh() }
        }
    }

    override fun toggleShowAllApps() {
        dismissNotice()
        val on = !state.showAllApps
        state = state.copy(showAllApps = on)
        worker.execute {
            catalog.setShowAll(on)
            main.post { refresh() }
        }
    }

    override fun removeApp(pkg: String) {
        dismissNotice()
        worker.execute {
            val wasInVpn = routes.read().containsKey(pkg) || pkg in Blocking.filteredHomeApps(this)
            routes.remove(pkg)
            main.post {
                if (wasInVpn && RouterVpnService.router != null) sendToService(RouterVpnService.ACTION_RESTART)
                refresh()
            }
        }
    }

    override fun toggleBlocking() {
        dismissNotice()
        val on = !state.blockingOn
        Blocking.setEnabled(this, on)
        state = state.copy(blockingOn = on)
        val r = RouterVpnService.router ?: return
        worker.execute {
            if (!Blocking.apply(this, r)) main.post { notice(getString(R.string.notice_blocking_failed)) }
            append(if (on) "Ad blocking turned on." else "Ad blocking turned off.")
            // Filtered apps on the normal connection join or leave the VPN
            // with the switch (VPN guide: allowed lists change only with a
            // new interface).
            val wanted = Blocking.filteredHomeApps(this).filter(::isInstalled).toSet()
            if (wanted != RouterVpnService.filteredHome.toSet()) main.post { sendToService(RouterVpnService.ACTION_RESTART) }
        }
    }

    override fun toggleLocalDevices() {
        dismissNotice()
        if (!LocalNetwork.supported) {
            notice(getString(R.string.local_devices_unsupported))
            return
        }
        val on = !state.localDevices
        LocalNetwork.setEnabled(this, on)
        state = state.copy(localDevices = on)
        append(if (on) "Local network access turned on." else "Local network access turned off.")
        // Routes are part of the VPN interface: rebuild it (no gap, see RouterVpnService).
        if (RouterVpnService.router != null) sendToService(RouterVpnService.ACTION_RESTART)
    }

    override fun setBlockLevel(pkg: String, level: Int) {
        dismissNotice()
        val lvl = Blocking.Level.entries.firstOrNull { it.code == level } ?: return
        worker.execute {
            val routed = routes.read().containsKey(pkg)
            if (routed) {
                Blocking.setLevel(this, pkg, lvl)
            } else {
                Blocking.setHomeLevel(this, pkg, lvl)
            }
            RouterVpnService.router?.let { Blocking.applyLevels(this, it) }
            append("Blocking for $pkg set to ${lvl.name.lowercase()}${if (routed) "" else " (normal connection)"}.")
            // On the normal connection, Off means outside the VPN: moving
            // between Off and a level rebuilds the VPN interface (no gap).
            val joinsOrLeaves = !routed && (pkg in RouterVpnService.filteredHome) != (pkg in Blocking.filteredHomeApps(this))
            main.post {
                if (joinsOrLeaves && RouterVpnService.router != null) sendToService(RouterVpnService.ACTION_RESTART)
                refresh()
            }
        }
    }

    /**
     * Allows [name] for every app, or blocks it again (Blocking.setAllowed).
     * Takes effect in the router at once, with no reconnect.
     */
    override fun setAllowed(name: String, allow: Boolean) {
        dismissNotice()
        worker.execute {
            try {
                val next = Blocking.setAllowed(this, name, allow)
                append(if (allow) "Allowed $name for every app." else "$name is blocked again.")
                main.post { state = state.copy(allowed = next) }
            } catch (e: Exception) {
                main.post { notice(getString(R.string.allow_failed, e.message ?: e.javaClass.simpleName)) }
            }
        }
    }

    override fun togglePause(pkg: String) {
        dismissNotice()
        worker.execute {
            val paused = Blocking.pausedUntil(this, pkg) > 0
            if (paused) Blocking.resume(this, pkg) else Blocking.pause(this, pkg)
            RouterVpnService.router?.let { Blocking.applyLevels(this, it) }
            append(if (paused) "Blocking resumed for $pkg." else "Blocking paused for 15 minutes for $pkg.")
            main.post { refresh() }
        }
    }

    /**
     * Turns ad jump on or off. Notification access isn't requested here: the
     * Routing pane offers "Allow notification access" ([openNotificationAccess])
     * and the adb step under the switch while access is missing. onResume and
     * the status tick pick up a grant.
     */
    override fun toggleAdJump() {
        dismissNotice()
        val on = !state.adJumpOn
        AdJump.setEnabled(this, on)
        state = state.copy(adJumpOn = on, adJumpAccess = AdJump.hasAccess(this))
        append(if (on) "Ad jump turned on." else "Ad jump turned off.")
    }

    /**
     * Opens Settings › Apps (Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS); the
     * Routing pane lists the rest: Special app access › Notification access ›
     * TV Router. Not ACTION_NOTIFICATION_LISTENER_SETTINGS: on the Google TV
     * Streamer that page opens with focus stuck on the page itself (Google
     * TV's disabled row comes first), so no remote key reaches TV Router's
     * switch; reached from Apps, the same page works (both tested on the TV
     * 2026-11-29). Not ACTION_APPLICATION_SETTINGS either: two Settings screens
     * answer it there, so openSystemScreen could pick "All apps".
     */
    override fun openNotificationAccess() {
        dismissNotice()
        if (!openSystemScreen(Intent(android.provider.Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS))) {
            notice(getString(R.string.notice_no_settings_screen))
        }
    }

    /** "Find new trackers": keeps unknown host names in memory for review over adb. */
    override fun toggleFinder() {
        dismissNotice()
        val on = !state.finderOn
        worker.execute { Blocking.setFinderEnabled(this, on) }
        state = state.copy(finderOn = on)
        if (!on) stats = stats.copy(finderCount = 0)
        append(if (on) "Find new trackers turned on." else "Find new trackers turned off; its list was emptied.")
    }

    override fun toggleAutoLists() {
        dismissNotice()
        val on = !state.autoListsOn
        worker.execute {
            Blocking.setAutoUpdate(this, on)
            // Turning it on checks now; after that, once a day while routing runs.
            if (on) Blocking.updateIfDue(this, RouterVpnService.router, force = true)
        }
        state = state.copy(autoListsOn = on)
        append(if (on) "Automatic list updates turned on: checking HaGeZi's lists now." else "Automatic list updates turned off.")
    }

    override fun routingStatus() {
        val r = RouterVpnService.router
        if (r == null) {
            append("Routing is off.")
            return
        }
        worker.execute {
            val s = JSONObject(r.statusJSON())
            val rows = s.optJSONArray("tunnels") ?: JSONArray()
            for (i in 0 until rows.length()) {
                val t = rows.getJSONObject(i)
                val hs = t.getLong("handshakeAgeSec").let { if (it < 0) "none" else "${it}s ago" }
                val down = if (t.optBoolean("notResponding")) " | NOT RESPONDING" else ""
                val cfg = t.optInt("configs", 1).let { n -> if (n > 1) " | config ${t.optInt("config", 1)} of $n" else "" }
                append(
                    "[${t.getString("country")}] handshake $hs$down$cfg | rx ${t.getLong("rxBytes")} B tx ${t.getLong("txBytes")} B" +
                        " | flows ${t.getLong("flows")} (DNS ${t.optLong("dnsFlows")}) | dropped ${t.getLong("dropped")}" +
                        " | sent to tunnel ${t.optLong("pushed")} pkts | back: delivered ${t.optLong("inDelivered")}," +
                        " no flow ${t.optLong("inNoFlow")}, filtered ${t.optLong("inFiltered")}"
                )
            }
            s.optJSONObject("direct")?.let { t ->
                val n = { key: String -> t.optLong(key) }
                val v6 = if (t.optBoolean("ipv6")) "yes" else "no"
                append(
                    "[normal connection, filtered] flows ${n("flows")} (DNS ${n("dnsFlows")}) | dropped ${n("dropped")}" +
                        " | sent ${n("pushed")} pkts | back: delivered ${n("inDelivered")}, no flow ${n("inNoFlow")}," +
                        " filtered ${n("inFiltered")} | refused (home network or limit) ${s.optLong("directRefused")} | IPv6 $v6"
                )
            }
            append(
                "filter: flows refused ${s.optLong("refusedFlows")} | lookups answered locally ${s.optLong("dnsLocal")}" +
                    " | packets held ${s.optLong("filterHeld")}"
            )
            val recent = s.optJSONArray("recentLocal") ?: JSONArray()
            for (i in 0 until recent.length()) append("answered locally: ${recent.getString(i)}")
            try {
                val b = JSONObject(r.blockStatusJSON()).optJSONArray("apps") ?: JSONArray()
                for (i in 0 until b.length()) {
                    val a = b.getJSONObject(i)
                    append(
                        "blocked uid ${a.getInt("uid")}: DNS ${a.optLong("dns")} CNAME ${a.optLong("cname")} SNI ${a.optLong("sni")}" +
                            " QUIC ${a.optLong("quic")} bypass ${a.optLong("bypass")} SVCB ${a.optLong("svcb")}"
                    )
                }
            } catch (_: Exception) {}
            appendExitLog(r)
            append(
                "active flows ${s.optInt("activeFlows")} | unrouted ${s.optLong("unroutedPackets")}" +
                    " | unsupported ${s.optLong("unsupportedPackets")} | encrypted-DNS refused ${s.optLong("dotRefused")}" +
                    " | IPv6 refused ${s.optLong("ipv6Refused")} (no-IPv6 lookups ${s.optLong("aaaaNoData")})"
            )
        }
    }

    /**
     * Exit-IP log (golib/tvroute/exitlog.go), per country: how many distinct
     * IPs the recorded checks saw, then the last few checks. Worker thread.
     */
    private fun appendExitLog(r: tvroute.Router) {
        val rows = try {
            JSONArray(r.exitLogJSON())
        } catch (_: Exception) {
            JSONArray()
        }
        if (rows.length() == 0) {
            append("exit IP log: no checks yet (first one 15 s after routing starts, then every 5 min)")
            return
        }
        val fmt = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
        val byCountry = linkedMapOf<String, MutableList<JSONObject>>()
        for (i in 0 until rows.length()) {
            val e = rows.getJSONObject(i)
            byCountry.getOrPut(e.optString("country")) { mutableListOf() }.add(e)
        }
        for ((cc, list) in byCountry) {
            val ips = list.mapNotNull { e -> e.optString("ip").ifEmpty { null } }.distinct()
            val fails = list.count { it.optString("err").isNotEmpty() }
            append("[$cc] exit IPs: ${list.size} checks, ${ips.size} distinct (${ips.joinToString()}), $fails failed")
            for (e in list.takeLast(6)) {
                val at = fmt.format(java.util.Date(e.optLong("t") * 1000))
                val what = e.optString("err").ifEmpty {
                    "${e.optString("ip")} · Cloudflare ${e.optString("loc")}/${e.optString("colo")} · ${e.optLong("ms")} ms"
                }
                append("[$cc]   $at $what")
            }
        }
    }

    /** Exit-IP check: brings every stored config up on its own and fetches its exit IP. */
    override fun checkExitIps() {
        if (RouterVpnService.router != null) {
            append("Stop routing first (the same keys can't run twice).")
            return
        }
        worker.execute {
            if (store.countries().isEmpty()) append("No countries imported yet.")
            for (cc in store.countries()) {
                try {
                    prober.addTunnel(cc, store.get(cc))
                } catch (e: Exception) {
                    append("[$cc] ${e.message}")
                }
            }
            val rows = JSONArray(prober.probeAll("", 15))
            for (i in 0 until rows.length()) {
                val r = rows.getJSONObject(i)
                append(
                    "[${r.getString("name")}] " + if (r.has("error")) {
                        "ERROR ${r.getString("error")}"
                    } else {
                        "exit IP ${r.getString("exitIp")} (${r.getLong("latencyMs")} ms)"
                    }
                )
                // Same check with no DNS (straight to 1.1.1.1): separates a
                // dead tunnel from a config whose DNS server doesn't answer.
                val hs = r.optLong("handshakeAgeSec", -1).let { if (it < 0) "none" else "${it}s ago" }
                append(
                    "[${r.getString("name")}] without DNS: " +
                        (r.optString("directIp").ifEmpty { "ERROR ${r.optString("directError")}" }) +
                        " | handshake $hs | rx ${r.optLong("rxBytes")} B tx ${r.optLong("txBytes")} B" +
                        " | DNS ${r.optString("dns")} | AllowedIPs ${r.optString("allowedIps")}"
                )
            }
            prober.stopAll()
        }
    }

    override fun toggleLocationCheck() {
        dismissNotice()
        val on = !state.locationOn
        worker.execute { LocationCheck.setEnabled(this, on) }
        // Off forgets the results too: nothing of the check is kept.
        state = state.copy(locationOn = on, locations = if (on) state.locations else emptyMap())
        append(if (on) "Location check turned on." else "Location check turned off.")
    }

    /**
     * Location check: through each country's tunnel, asks Cloudflare,
     * country.is, ipapi.is and proxycheck.io where they place its exit IP
     * (golib/internal/geocheck). While routing runs it uses the running
     * tunnels; otherwise it starts each country's tunnel for the check, as
     * Check exit IPs does.
     */
    override fun checkLocations() {
        dismissNotice()
        if (!state.locationOn || state.locationChecking) return
        state = state.copy(locationChecking = true)
        // While routing runs, on its own thread: the check can take a while
        // and the worker must stay free (Stop routing, for one). With routing
        // off it uses the prober, which only the worker touches.
        val run: (Runnable) -> Unit = if (RouterVpnService.router != null) {
            { r -> Thread(r, "location-check").start() }
        } else {
            worker::execute
        }
        run {
            val key = LocationCheck.proxycheckKey(this)
            var rows = emptyList<LocationCheck.Row>()
            try {
                val router = RouterVpnService.router
                val json = if (router != null) {
                    router.checkLocations(key)
                } else {
                    for (cc in store.countries()) {
                        try {
                            prober.addTunnel(cc, store.get(cc))
                        } catch (e: Exception) {
                            append("[$cc] location check: tunnel failed: ${e.message}")
                        }
                    }
                    try {
                        prober.checkLocations(key, 45)
                    } finally {
                        prober.stopAll()
                    }
                }
                rows = LocationCheck.parse(json)
                for (r in rows) {
                    val seen = r.error ?: r.seen.joinToString(", ") { s ->
                        "${s.source} ${s.country ?: s.name ?: "error: ${s.error}"}" +
                            listOfNotNull("VPN".takeIf { s.vpn }, "hosting".takeIf { s.hosting }, s.operator)
                                .let { if (it.isEmpty()) "" else " (${it.joinToString(", ")})" }
                    }
                    append("[${r.country}] location of ${r.ip ?: "?"}: $seen")
                }
            } catch (e: Exception) {
                append("Location check failed: ${e.message}")
            }
            main.post {
                state = state.copy(
                    locationChecking = false,
                    // This run's results only: a country it didn't reach shows none.
                    locations = if (state.locationOn) rows.associateBy { it.country } else emptyMap()
                )
            }
        }
    }

    override fun editProxycheckKey(open: Boolean) {
        dismissNotice()
        state = state.copy(editingKey = open)
    }

    override fun saveProxycheckKey(key: String) {
        try {
            LocationCheck.setProxycheckKey(this, key)
        } catch (e: IllegalArgumentException) {
            notice(e.message ?: "")
            return
        }
        state = state.copy(editingKey = false, proxycheckKeySet = key.isNotBlank())
        append(if (key.isBlank()) "proxycheck.io key removed." else "proxycheck.io key saved.")
    }

    override fun startPhoneImport() = startPhone(backup = false)

    override fun startPhoneBackup() = startPhone(backup = true)

    private fun startPhone(backup: Boolean) {
        dismissNotice()
        if (phoneImport != null) return
        phoneBackup = backup
        // developer.android.com/privacy-and-security/local-network-permission:
        // request only when targeting and running on API 37+.
        if (Build.VERSION.SDK_INT >= 37 &&
            checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) != PackageManager.PERMISSION_GRANTED
        ) {
            localNetworkPermission.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
            return
        }
        startPhoneSession()
    }

    private fun startPhoneSession() {
        if (phoneImport != null) return
        val ip = PhoneImport.lanIPv4(this)
        if (ip == null) {
            notice(getString(R.string.phone_no_lan))
            return
        }
        lateinit var session: PhoneImport
        session = PhoneImport(
            this,
            onPending = { p -> main.post { if (phoneImport === session) showPending(p) } },
            onOpened = { ip -> main.post { if (phoneImport === session) showPhoneConnected(ip) } },
            onStopped = { reason -> main.post { if (phoneImport === session) closePhone(reason) } },
            log = ::append,
            backup = phoneBackup,
            onBackupAsk = { a -> main.post { if (phoneImport === session) showBackupAsk(a) } },
            onRestore = { p -> main.post { if (phoneImport === session) showRestore(p) } }
        )
        phoneImport = session
        worker.execute {
            try {
                val s = session.start(ip)
                val qr = PhoneImport.qrBitmap(s.url, 520)
                val expires = System.currentTimeMillis() + PhoneImport.SESSION_SECONDS * 1000L
                main.post {
                    if (phoneImport === session) {
                        state = state.copy(phone = PhoneUi(s.address, qr, expires, backup = session.backup))
                    } else {
                        session.stop() // closed while starting
                    }
                }
                append("Phone sending open on your home network for ${PhoneImport.SESSION_SECONDS / 60} minutes.")
            } catch (e: Exception) {
                append("Could not open phone sending: ${e.message}")
                main.post {
                    if (phoneImport === session) phoneImport = null
                    notice(getString(R.string.notice_phone_failed, e.message ?: ""))
                }
            }
        }
    }

    private fun showPhoneConnected(ip: String) {
        state = state.copy(phone = state.phone?.copy(connectedFrom = ip))
    }

    private fun showPending(p: PendingConfig) {
        pendingConfig = p
        state = state.copy(
            phone = state.phone?.copy(
                pending = PendingUi(p.country, p.endpoints, p.addresses, p.fromIp, p.replaces, p.spares),
                message = null
            )
        )
    }

    private fun showBackupAsk(a: BackupAsk) {
        state = state.copy(phone = state.phone?.copy(ask = BackupAskUi(a.code, a.fromIp), message = null))
    }

    private fun showRestore(p: PendingRestore) {
        pendingRestore = p
        state = state.copy(phone = state.phone?.copy(restore = RestoreUi(p.summary, p.fromIp), message = null))
    }

    override fun answerBackup(allow: Boolean) {
        val session = phoneImport ?: return
        if (state.phone?.ask == null) return
        if (!allow) {
            session.resolve(Phonesend.StateDeclined)
            append("Didn't allow the backup the phone asked for.")
            state = state.copy(phone = state.phone?.copy(ask = null, message = getString(R.string.backup_not_allowed)))
            return
        }
        state = state.copy(phone = state.phone?.copy(ask = null, working = true, message = null))
        worker.execute {
            val msg = try {
                session.sealBackup { Backup.build(this) }
                append("Made an encrypted backup for the phone to save.")
                getString(R.string.backup_made)
            } catch (e: Exception) {
                append("Backup failed: ${e.message}")
                getString(R.string.backup_failed, e.message ?: "")
            }
            main.post { state = state.copy(phone = state.phone?.copy(working = false, message = msg)) }
        }
    }

    override fun answerRestore(restore: Boolean) {
        val p = pendingRestore ?: return
        val session = phoneImport
        pendingRestore = null
        if (!restore) {
            session?.resolve(Phonesend.StateDeclined)
            append("Didn't restore the backup from the phone.")
            state = state.copy(phone = state.phone?.copy(restore = null, message = getString(R.string.restore_not_done)))
            return
        }
        state = state.copy(phone = state.phone?.copy(restore = null, working = true, message = null))
        worker.execute {
            val msg = try {
                Backup.restore(this, p.json)
                append("Restored a backup from the phone: ${p.summary.countries.keys.joinToString(", ")}.")
                session?.resolve(Phonesend.StateImported, getString(R.string.restore_done_phone))
                getString(R.string.restore_done)
            } catch (e: Backup.RestoreFailed) {
                append("Restore failed: ${e.message}")
                val m = getString(if (e.rolledBack) R.string.restore_failed else R.string.restore_failed_partly, e.message ?: "")
                session?.resolve(Phonesend.StateFailed, m)
                m
            }
            main.post {
                state = state.copy(phone = state.phone?.copy(working = false, message = msg))
                dailyTouched = false // show the restored "Check daily"
                refresh()
            }
        }
    }

    private fun closePhone(reason: String) {
        phoneImport = null
        pendingConfig = null
        pendingRestore = null
        if (state.phone != null) append("Phone sending closed. $reason")
        state = state.copy(phone = null)
    }

    override fun stopPhoneImport() {
        val session = phoneImport ?: return
        closePhone("")
        if (worker.isShutdown) session.stop() else worker.execute { session.stop() }
    }

    override fun answerPhoneImport(import: Boolean, asSpare: Boolean) {
        val p = pendingConfig ?: return
        val session = phoneImport
        pendingConfig = null
        state = state.copy(phone = state.phone?.copy(pending = null))
        if (!import) {
            session?.resolve(Phonesend.StateDeclined)
            append("Didn't import the ${p.country} config from the phone.")
            state = state.copy(phone = state.phone?.copy(message = getString(R.string.phone_not_imported)))
            return
        }
        worker.execute {
            val msg = try {
                Tvroute.validateConfig(p.text)
                if (asSpare) {
                    store.addSpare(p.country, p.text)
                    append("Added a spare ${p.country} config from the phone and encrypted it (${store.spareCount(p.country)} spare(s)).")
                } else {
                    store.put(p.country, p.text)
                    append("Imported ${p.country} from the phone and encrypted it.")
                }
                // A new key or spare for a country in use: the service restarts
                // that tunnel (ConfigStore.stamp changed) without dropping the VPN.
                RouterVpnService.applyReimport(this, p.country)
                session?.resolve(Phonesend.StateImported)
                getString(if (asSpare) R.string.phone_spare_added else R.string.phone_imported, countryNameOf(p.country))
            } catch (e: Exception) {
                append("Import of ${p.country} failed: ${e.message}")
                session?.resolve(Phonesend.StateFailed, e.message ?: "")
                getString(R.string.phone_import_failed, e.message ?: "")
            }
            main.post {
                state = state.copy(phone = state.phone?.copy(message = msg))
                refresh()
            }
        }
    }

    private fun isInstalled(pkg: String): Boolean = try {
        packageManager.getApplicationInfo(pkg, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    private fun countryNameOf(cc: String) = io.github.legogit007.tvrouter.ui.countryName(cc)

    override fun clearLog() {
        main.post {
            logLines.clear()
            log = emptyList()
        }
    }

    // ---- helpers ----

    /** Shows a message on screen and keeps it in the log. Main thread. */
    private fun notice(line: String) {
        append(line)
        state = state.copy(notice = line)
    }

    private fun requestVpnThenStart() {
        worker.execute { prober.stopAll() } // never run the same keys twice at once
        val consent = VpnService.prepare(this)
        if (consent != null) vpnConsent.launch(consent) else sendToService(RouterVpnService.ACTION_START)
    }

    private fun sendToService(action: String) {
        val i = Intent(this, RouterVpnService::class.java).setAction(action)
        if (action == RouterVpnService.ACTION_STOP) startService(i) else startForegroundService(i)
    }

    private fun append(line: String) {
        main.post {
            logLines.addLast(line)
            while (logLines.size > 200) logLines.removeFirst()
            log = logLines.toList()
        }
    }

    // ---- Privacy check and speed test ----

    override fun openLocationSettings() {
        dismissNotice()
        if (!openSystemScreen(Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS))) {
            notice(getString(R.string.notice_no_settings_screen))
        }
    }

    override fun openDateSettings() {
        dismissNotice()
        if (!openSystemScreen(Intent(android.provider.Settings.ACTION_DATE_SETTINGS))) {
            notice(getString(R.string.notice_no_settings_screen))
        }
    }

    override fun openAppSettings(pkg: String) {
        dismissNotice()
        val i = Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:$pkg".toUri())
        if (!openSystemScreen(i)) notice(getString(R.string.notice_no_settings_screen))
    }

    /** Settings.ACTION_APP_LOCALE_SETTINGS (API 33): that app's own Language screen. */
    override fun openAppLanguage(pkg: String) {
        dismissNotice()
        if (Build.VERSION.SDK_INT < 33 ||
            !openSystemScreen(Intent(android.provider.Settings.ACTION_APP_LOCALE_SETTINGS, "package:$pkg".toUri()))
        ) {
            notice(getString(R.string.notice_no_app_language))
        }
    }

    override fun setStrict(on: Boolean) {
        dismissNotice()
        worker.execute {
            Privacy.setStrict(this, on)
            append(if (on) "Strict mode on: routed apps that can see location are blocked." else "Strict mode off.")
            // refresh() sees the changed strict-mode inputs and restarts
            // routing once if it's running (see lastStrictKey).
            main.post { refresh() }
        }
    }

    /**
     * Speed test: downloads 10 MB per country through its own tunnel from
     * Cloudflare's speed-test endpoint, one country at a time. Uses the same
     * keys as routing, so routing must be off (a key can't run twice).
     */
    override fun testSpeed() {
        dismissNotice()
        if (state.speedTesting) return
        if (RouterVpnService.router != null) {
            notice(getString(R.string.notice_speed_routing_on))
            return
        }
        if (state.countries.isEmpty()) {
            notice(getString(R.string.notice_need_country))
            return
        }
        state = state.copy(speedTesting = true)
        worker.execute {
            val results = mutableMapOf<String, String>()
            try {
                for (cc in store.countries()) {
                    try {
                        prober.addTunnel(cc, store.get(cc))
                    } catch (e: Exception) {
                        append("[$cc] speed test: tunnel failed: ${e.message}")
                        results[cc] = getString(R.string.speed_failed)
                    }
                }
                val rows = JSONArray(prober.speedTestAll("", SPEED_TEST_BYTES, 30))
                for (i in 0 until rows.length()) {
                    val row = rows.getJSONObject(i)
                    val cc = row.getString("name")
                    results[cc] = if (row.has("error") && !row.has("mbps")) {
                        append("[$cc] speed test failed: ${row.getString("error")}")
                        getString(R.string.speed_failed)
                    } else {
                        // "mbps" is left out of the JSON when it is 0 (Go omitempty).
                        val mbps = row.optDouble("mbps", 0.0)
                        append("[$cc] speed test: %.1f Mbit/s, %d ms to first byte".format(mbps, row.optLong("latencyMs")))
                        getString(R.string.speed_result, mbps, row.optLong("latencyMs"))
                    }
                }
            } catch (e: Exception) {
                append("Speed test failed: ${e.message}")
            } finally {
                prober.stopAll()
            }
            main.post { state = state.copy(speedTesting = false, speedResults = state.speedResults + results) }
        }
    }

    override fun checkForUpdates() {
        dismissNotice()
        Updater.checkNow(this)
    }

    override fun installUpdate() {
        dismissNotice()
        // canInstall can change in Settings while the pane is open.
        val can = Updater.canInstall(this)
        state = state.copy(update = state.update.copy(canInstall = can))
        if (can) Updater.install(this) else allowInstalls()
    }

    override fun toggleDailyUpdates() {
        dismissNotice()
        val on = !state.update.daily
        dailyTouched = true
        Updater.setDaily(this, on)
        state = state.copy(update = state.update.copy(daily = on))
        append(if (on) "Daily update check turned on." else "Daily update check turned off.")
        // Turning it on checks now if one is due; after that, once a day.
        if (on) Updater.checkIfDue(this)
    }

    /**
     * Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES for this package (API 26):
     * on the Google TV Streamer it opens Settings' ExternalSourcesActivity
     * (resolved over adb, 2026-12-11). onResume re-reads the answer.
     */
    override fun allowInstalls() {
        dismissNotice()
        val i = Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:$packageName".toUri())
        if (!openSystemScreen(i)) notice(getString(R.string.notice_no_settings_screen))
    }

    private companion object {
        const val STATUS_EVERY_MS = 2_000L
        const val SPEED_TEST_BYTES = 10L * 1024 * 1024

        /** In filesDir: TV Router has shown the notification dialog once. */
        const val NOTIFICATIONS_ASKED = "notifications_asked"
        const val KEY_START_AFTER_ASK = "start_after_notification_ask"
        const val EXTRA_DEMO_STATS = "demo_stats"
        val DEMO_COUNTRIES = listOf("NZ", "GB")
    }
}
