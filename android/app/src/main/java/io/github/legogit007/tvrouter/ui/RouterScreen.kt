package io.github.legogit007.tvrouter.ui

import android.graphics.Bitmap
import android.text.format.DateUtils
import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.ListItem
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.RadioButton
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Switch
import androidx.tv.material3.Text
import io.github.legogit007.tvrouter.AdJump
import io.github.legogit007.tvrouter.Blocking
import io.github.legogit007.tvrouter.ConfigStore
import io.github.legogit007.tvrouter.Privacy
import io.github.legogit007.tvrouter.R
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Everything the screen shows. Built by RouterViewModel; no logic in here. */
data class UiApp(
    val pkg: String,
    val label: String,
    val icon: Bitmap,
    val country: String?,
    val blocked: Boolean,
    /** Blocked by strict mode because it can see location. */
    val blockedPrivacy: Boolean = false,
    /** Blocking level code (Blocking.Level): 0 off, 1 trackers, 2 ads too. */
    val blockLevel: Int = 1,
    /** Wall-clock ms until which blocking is paused for this app; 0 = not paused. */
    val pausedUntil: Long = 0,
    /** No country, and filtered on the normal connection right now (router's direct exit). */
    val filteredHome: Boolean = false
)

/** Live speed in bits per second, and totals in bytes since routing started. */
data class Speed(val downBps: Long, val upBps: Long, val totalDown: Long, val totalUp: Long)

/** A name the filter blocked for an app recently, and how often (golib/tvroute/blockedrecent.go). */
data class BlockedSite(val name: String, val count: Long)

/** One routed app's location-related access and suggested language. */
data class AppPrivacy(
    val pkg: String,
    val label: String,
    val country: String,
    val location: Boolean,
    val nearby: Boolean,
    val suggestedLanguage: String
)

/** Privacy check. Its network counters are in LiveStats. */
data class PrivacyUi(
    val locationOn: Boolean = false,
    val timeZone: String = "",
    val tzRegion: String? = null,
    val deviceLanguage: String = "",
    val apps: List<AppPrivacy> = emptyList(),
    val strict: Boolean = false
)

/** One permission TV Router declares, as Android reports it (Permissions.kt). */
data class UiPermission(val name: String, val granted: Boolean, val asksUser: Boolean, val onThisAndroid: Boolean)

/** What the in-app updater is doing (Updater.Phase). */
enum class UpdatePhase { IDLE, CHECKING, DOWNLOADING, VERIFYING, INSTALLING }

/** The Updates pane (Updater.kt). */
data class UpdateUi(
    /** An official release build, which can update itself. */
    val supported: Boolean = false,
    /** This version (versionName). */
    val current: String = "",
    /** "Check daily" is on. */
    val daily: Boolean = false,
    /** TV Router may install apps ("Install unknown apps"). */
    val canInstall: Boolean = false,
    val phase: UpdatePhase = UpdatePhase.IDLE,
    /** A newer release's version, its APK size in bytes and its notes; null when none is known. */
    val available: String? = null,
    val sizeBytes: Long = 0,
    val notes: String = "",
    /** The last check found nothing newer. */
    val upToDate: Boolean = false,
    /** Download progress 0–100, -1 when not downloading. */
    val progress: Int = -1,
    /** When a check last reached GitHub (0 = never). */
    val checkedAt: Long = 0,
    /** Why the last check or install failed. */
    val error: String? = null,
    /** [error] is from an install (shown on the Install row), not a check. */
    val installFailed: Boolean = false
)

/** What routing is doing right now, as reported by the VPN service. */
enum class RoutingPhase { OFF, STARTING, ON, UPDATING }

data class UiState(
    val routingOn: Boolean = false,
    val phase: RoutingPhase = RoutingPhase.OFF,
    val countries: List<String> = emptyList(),
    val apps: List<UiApp> = emptyList(),
    val candidates: List<UiApp> = emptyList(),
    /** "Show all apps" on the Add an app pane: system and phone-only apps too. */
    val showAllApps: Boolean = false,
    /** Ad and tracker blocking wanted. */
    val blockingOn: Boolean = true,
    /** List versions in use and whether each came from a signed update ("" = unknown). */
    val lists: Blocking.ListsInfo = Blocking.ListsInfo("", false, "", false),
    /** Ad jump (AdJump.kt): wanted, and notification access granted. */
    val adJumpOn: Boolean = true,
    val adJumpAccess: Boolean = false,
    /** "Find new trackers" (Blocking.finderEnabled): wanted. */
    val finderOn: Boolean = false,
    /** "Update lists automatically" (Blocking.autoUpdateEnabled), and when it last checked (0 = never). */
    val autoListsOn: Boolean = false,
    val listsChecked: Long = 0L,
    /** "Local network access" (LocalNetwork.kt): wanted, and whether this Android supports it. */
    val localDevices: Boolean = false,
    val localDevicesSupported: Boolean = true,
    val loaded: Boolean = false,
    /** "Send from phone" session; null when none is running. */
    val phone: PhoneUi? = null,
    /** Message about the last action or problem, shown on screen. */
    val notice: String? = null,
    val privacy: PrivacyUi = PrivacyUi(),
    val speedTesting: Boolean = false,
    /** Country → last speed-test result text. */
    val speedResults: Map<String, String> = emptyMap(),
    /** TV Router's own permissions, read from Android (Permissions pane). */
    val permissions: List<UiPermission> = emptyList(),
    /** The user accepted Android's VPN request (VpnService.prepare returned null). */
    val vpnAllowed: Boolean = false,
    /** Sites you allowed for every app (Blocking.allowed), in the order allowed. */
    val allowed: List<String> = emptyList(),
    /** Country → spare configs it has (ConfigStore.spareCount); countries with none are left out. */
    val spares: Map<String, Int> = emptyMap(),
    val update: UpdateUi = UpdateUi(),
    /** Location check (LocationCheck.kt): wanted, running, last results by country. */
    val locationOn: Boolean = false,
    val locationChecking: Boolean = false,
    val locations: Map<String, io.github.legogit007.tvrouter.LocationCheck.Row> = emptyMap(),
    val proxycheckKeySet: Boolean = false,
    /** The proxycheck.io key screen is open. */
    val editingKey: Boolean = false
)

/**
 * The router's counters, replaced every status tick (2 s) while routing runs.
 * Kept out of UiState and read only in the rows that show them (through
 * rememberLive), so the tick recomposes those rows and nothing else
 * (developer.android.com/develop/ui/compose/performance/bestpractices:
 * "Defer reads as long as possible", "Use derivedStateOf to limit recompositions").
 */
data class LiveStats(
    /** Country code → seconds since last handshake (-1 = none yet), only while routing. */
    val tunnels: Map<String, Long> = emptyMap(),
    /** Countries sending with no WireGuard handshake reply (golib/tvroute/tunnelwatch.go), sorted. */
    val notResponding: List<String> = emptyList(),
    /** Country → config in use (2 = its first spare), only for countries running on a spare (golib/tvroute/spares.go). */
    val onSpare: Map<String, Int> = emptyMap(),
    val appSpeeds: Map<String, Speed> = emptyMap(),
    val countrySpeeds: Map<String, Speed> = emptyMap(),
    /** Package → items blocked since routing started. */
    val blockedByPkg: Map<String, Long> = emptyMap(),
    /** Package → names blocked for it recently, in order of first sighting. */
    val recentBlocked: Map<String, List<BlockedSite>> = emptyMap(),
    /** Ads jumped (AdJump.kt). */
    val adJumped: Long = 0,
    /** "Find new trackers": names found so far. */
    val finderCount: Long = 0,
    /** Privacy check network counters. */
    val dnsLookups: Long = 0,
    val dotRefused: Long = 0,
    val dropped: Long = 0,
    /** Countries whose config has no IPv6 (apps there are told there's none). */
    val noIpv6: List<String> = emptyList()
)

/**
 * One value picked from a fast-changing source (LiveStats, the log). The
 * reader recomposes only when the picked value changes, not on every tick
 * (Compose performance: "Use derivedStateOf to limit recompositions").
 * [key]: whatever [pick] captures besides the source, such as a package name.
 */
@Composable
private fun <S, T> rememberLive(source: () -> S, key: Any? = null, pick: (S) -> T): State<T> =
    remember(source, key) { derivedStateOf(structuralEqualityPolicy()) { pick(source()) } }

/** Shown on the TV while a phone can send a config (docs/send-from-phone.md). */
data class PhoneUi(
    /** The address to type; the QR code also carries the session key. */
    val url: String,
    val qr: Bitmap,
    val expiresAtMillis: Long,
    /** Address of a phone that opened the page, once one has. */
    val connectedFrom: String? = null,
    val pending: PendingUi? = null,
    val message: String? = null,
    /** "Back up with phone" rather than "Send from phone". */
    val backup: Boolean = false,
    /** A phone asked for a backup: Allow / Don't allow. */
    val ask: BackupAskUi? = null,
    /** A backup to restore: Restore / Don't restore. */
    val restore: RestoreUi? = null,
    /** Encrypting a backup or restoring one. */
    val working: Boolean = false
)

/** A phone's backup request, with the code its page shows. */
data class BackupAskUi(val code: String, val fromIp: String)

/** What a restore would bring. No key material. */
data class RestoreUi(val summary: io.github.legogit007.tvrouter.Backup.Summary, val fromIp: String)

/** A received config awaiting Import / Don't import. No key material. */
data class PendingUi(
    val country: String,
    val endpoints: List<String>,
    val addresses: List<String>,
    val fromIp: String,
    val replaces: Boolean,
    /** Spares the country already has; a new one can be added below ConfigStore.MAX_SPARES. */
    val spares: Int = 0
)

interface UiActions {
    fun toggleRouting()
    fun setCountry(pkg: String, country: String?)
    fun addApp(pkg: String)
    fun removeApp(pkg: String)
    fun toggleShowAllApps()
    fun toggleBlocking()

    /** Per-app blocking level (Blocking.Level code). */
    fun setBlockLevel(pkg: String, level: Int)

    /** "Something broke": pause blocking for this app for 15 minutes, or end the pause. */
    fun togglePause(pkg: String)

    /** Allow [name] for every app, or block it again. */
    fun setAllowed(name: String, allow: Boolean)
    fun toggleAdJump()

    /** Opens Settings › Apps, the way to Notification access that works with a remote. */
    fun openNotificationAccess()
    fun toggleFinder()
    fun toggleAutoLists()
    fun toggleLocalDevices()
    fun routingStatus()
    fun checkExitIps()

    /** Location check: turn it on or off (off by default). */
    fun toggleLocationCheck()

    /** Ask the location services about every country's exit IP, through its tunnel. */
    fun checkLocations()

    /** Open or close the proxycheck.io key screen. */
    fun editProxycheckKey(open: Boolean)

    /** Save your proxycheck.io key ("" removes it). */
    fun saveProxycheckKey(key: String)
    fun clearLog()
    fun startPhoneImport()

    /** "Back up with phone": make an encrypted backup on the phone, or restore one. */
    fun startPhoneBackup()
    fun stopPhoneImport()

    /** Allow the phone's backup request (encrypt and hand it over), or don't. */
    fun answerBackup(allow: Boolean)

    /** Replace this TV's setup with the phone's backup, or don't. */
    fun answerRestore(restore: Boolean)

    /** Import the phone's config ([asSpare]: as a spare for a country you have), or don't. */
    fun answerPhoneImport(import: Boolean, asSpare: Boolean)
    fun dismissNotice()
    fun openLocationSettings()
    fun openDateSettings()
    fun openAppSettings(pkg: String)
    fun openAppLanguage(pkg: String)
    fun setStrict(on: Boolean)
    fun testSpeed()
    fun checkForUpdates()
    fun installUpdate()
    fun toggleDailyUpdates()

    /** Opens Settings › Install unknown apps for TV Router. */
    fun allowInstalls()
}

/** Left-pane destinations. The right pane always shows the focused one. */
private sealed interface Dest {
    data object GetStarted : Dest
    data object Routing : Dest
    data class App(val pkg: String) : Dest
    data object Add : Dest
    data object Countries : Dest
    data object Privacy : Dest
    data object Permissions : Dest
    data object Updates : Dest
    data object Diagnostics : Dest
}

/** "6.2 Mbit/s", "480 kbit/s" (network speeds are quoted in bits). */
fun formatBps(bps: Long): String = when {
    bps >= 1_000_000 -> "%.1f Mbit/s".format(bps / 1e6)
    bps >= 1_000 -> "${bps / 1000} kbit/s"
    else -> "$bps bit/s"
}

/** "1.2 GB", "35 MB", "800 kB" (decimal units, as Android's Settings shows data). */
fun formatBytes(b: Long): String = when {
    b >= 1_000_000_000 -> "%.1f GB".format(b / 1e9)
    b >= 1_000_000 -> "${b / 1_000_000} MB"
    else -> "${b / 1000} kB"
}

/** Live download speed as a row shows it: only from 1 kbit/s; null otherwise. */
fun Speed?.shownDown(): String? = this?.downBps?.takeIf { it >= 1000 }?.let(::formatBps)

/** Log line [i] counting from the newest; "" if the log has since got shorter (Clear log). */
fun List<String>.newestFirst(i: Int): String = getOrNull(size - 1 - i).orEmpty()

/** How many privacy checks need you. */
fun PrivacyUi.toReview(routedCountries: Set<String>): Int = (if (locationOn) 1 else 0) +
    (if (tzMismatch(routedCountries)) 1 else 0) +
    apps.count { it.location || it.nearby }

/** The TV's time zone isn't in any routed country. */
fun PrivacyUi.tzMismatch(routedCountries: Set<String>): Boolean = routedCountries.isNotEmpty() && tzRegion != null &&
    routedCountries.none { Privacy.isoRegion(it) == tzRegion }

/**
 * "United Kingdom" for "GB", in the TV's language. Rows call this on every
 * recomposition (the app and country rows recompose with their live speed),
 * so names are kept per language instead of building a Locale each time.
 */
fun countryName(cc: String): String {
    val lang = Locale.getDefault()
    return countryNames.getOrPut(lang to cc) { Locale.Builder().setRegion(cc).build().getDisplayCountry(lang) }
}

private val countryNames = java.util.concurrent.ConcurrentHashMap<Pair<Locale, String>, String>()

/**
 * Two-pane screen: left list of destinations, right pane
 * with the focused destination's content. Up/down moves within a pane, right
 * enters the right pane, Back returns to the left item, Back again exits.
 */
@Composable
fun RouterScreen(state: UiState, stats: () -> LiveStats, log: () -> List<String>, actions: UiActions) {
    CompositionLocalProvider(LocalScreenReader provides rememberScreenReaderOn()) {
        RouterScreenContent(state, stats, log, actions)
    }
}

/**
 * TalkBack (or another screen reader) is on. On Google TV, TalkBack moves
 * with D-pad focus, so text that never takes focus is never read (checked on
 * the Google TV Streamer: with TalkBack on, Up from Get started's first step
 * didn't reach the intro). Android's TalkBack checklist for TV asks "is all
 * the text that appears on screen announced?", so while a screen reader is
 * on, explanations take focus again ([PaneText]). TalkBack turns on touch
 * exploration; an accessibility service that doesn't read the screen (such
 * as a launcher's Home button helper) doesn't.
 */
@Composable
private fun rememberScreenReaderOn(): Boolean {
    val context = LocalContext.current
    val am = remember(context) { context.getSystemService(AccessibilityManager::class.java) }
    var on by remember { mutableStateOf(am?.isTouchExplorationEnabled == true) }
    DisposableEffect(am) {
        if (am == null) return@DisposableEffect onDispose {}
        val listener = AccessibilityManager.TouchExplorationStateChangeListener { on = it }
        am.addTouchExplorationStateChangeListener(listener)
        on = am.isTouchExplorationEnabled
        onDispose { am.removeTouchExplorationStateChangeListener(listener) }
    }
    return on
}

private val LocalScreenReader = compositionLocalOf { false }

@Composable
private fun RouterScreenContent(state: UiState, stats: () -> LiveStats, log: () -> List<String>, actions: UiActions) {
    var selected by remember { mutableStateOf<Dest>(Dest.Routing) }

    /**
     * The destination the right pane shows. Follows [selected], but after an
     * Up/Down key one frame later, and not at all while the key is held
     * (auto-repeat), so the focus highlight moves at once and a pane is only
     * built for the row focus stops on. Building a pane takes one 50–67 ms
     * frame on the Google TV Streamer (measured); before, that
     * frame also carried the highlight, and holding Down built every pane on
     * the way. The same pattern as Google TV's own Settings
     * (TwoPanelSettingsFragment: the preview panel is created only for the
     * row still focused, once its list is idle) and Leanback's
     * BrowseSupportFragment (an empty pane while the headers scroll, the real
     * one once they stop).
     */
    var shown by remember { mutableStateOf<Dest>(Dest.Routing) }

    /** An Up/Down key is down in the left list: its focus move shows the pane a frame later. */
    var keyMove by remember { mutableStateOf(false) }

    /** That key is held (repeating): the right pane stays empty until it's let go. */
    var holding by remember { mutableStateOf(false) }

    /** Enter the right pane once the pane for [selected] is built (Right or OK pressed before it was). */
    var enterWhenShown by remember { mutableStateOf(false) }

    /**
     * The pane that has been laid out. [shown] changes a frame before its pane
     * is placed; entering in that gap sent focus to the outgoing pane, which
     * was then removed, leaving focus on the left row (seen on the TV: Back,
     * then Down and OK at once, 2 of 5 runs).
     */
    var placed by remember { mutableStateOf<Dest?>(null) }
    var rightHasFocus by remember { mutableStateOf(false) }

    /** Where focus last was (left or right), kept while focus is away. */
    var lastRight by remember { mutableStateOf(false) }
    var focusedOnce by remember { mutableStateOf(false) }
    var noticeFocused by remember { mutableStateOf(false) }
    val leftList = remember { FocusRequester() }
    val leftFallback = remember { FocusRequester() }
    val rightPane = remember { FocusRequester() }
    val rows = remember { mutableMapOf<Dest, FocusRequester>() }
    fun row(d: Dest) = rows.getOrPut(d) { FocusRequester() }
    var pendingApp by remember { mutableStateOf<String?>(null) }
    var pendingEnter by remember { mutableStateOf<Dest?>(null) }

    val countriesDone = state.countries.isNotEmpty()
    val appDone = state.apps.any { it.country != null }
    val showGetStarted = state.loaded && !(countriesDone && appDone)

    fun tryFocus(r: FocusRequester) = try {
        r.requestFocus()
    } catch (_: IllegalStateException) {
        false
    }

    // After "Add an app": once the new row exists, focus it, then move into its
    // country choice. Two frames let the right pane recompose
    // for the new app before focus is requested there.
    LaunchedEffect(pendingApp, state.apps) {
        val pkg = pendingApp ?: return@LaunchedEffect
        if (state.apps.none { it.pkg == pkg }) return@LaunchedEffect
        withFrameNanos {}
        tryFocus(row(Dest.App(pkg)))
        withFrameNanos {}
        withFrameNanos {}
        tryFocus(rightPane)
        pendingApp = null
    }

    // The right pane catches up with the focused row: a frame after an Up/Down
    // move (that frame shows the highlight on its own), or when a held key
    // is let go. Also settles any other change of [selected] that didn't
    // come with a focus event.
    LaunchedEffect(selected, holding) {
        if (shown == selected || holding) return@LaunchedEffect
        withFrameNanos {}
        shown = selected
    }

    // Right or OK pressed before the pane for the focused row was built:
    // build it now, then enter it (as pendingEnter does), so focus never
    // lands in the previous row's pane.
    LaunchedEffect(enterWhenShown) {
        if (!enterWhenShown) return@LaunchedEffect
        // Until its pane is laid out (normally the next frame), capped so a pane
        // that never appears can't keep this waiting; then one more frame.
        var frames = 0
        while (placed != shown && frames++ < 10) withFrameNanos {}
        withFrameNanos {}
        tryFocus(rightPane)
        enterWhenShown = false
    }

    fun enterRight() {
        if (shown != selected || placed != selected) {
            shown = selected
            holding = false
            enterWhenShown = true
        } else {
            tryFocus(rightPane)
        }
    }

    // Get started steps jump to the pane where the step is done.
    LaunchedEffect(pendingEnter) {
        val d = pendingEnter ?: return@LaunchedEffect
        tryFocus(row(d))
        withFrameNanos {}
        withFrameNanos {}
        tryFocus(rightPane)
        pendingEnter = null
    }

    // Back from the right pane returns to the item it belongs to
    // (Navigation on TV: "take them to the previous destination"). From the
    // left pane Back isn't handled, so the app exits without confirmation.
    BackHandler(enabled = rightHasFocus && state.phone == null) { leftList.restoreFocusedChild() || leftList.requestFocus() }

    val windowFocused = LocalWindowInfo.current.isWindowFocused

    // Initial focus (focus guide: logical initial focus): Get started while
    // setup is incomplete, else the first app, else "Add an app". Waits for the
    // window to have focus as well as the state: when the app was opened with
    // the screen off, focusing earlier left the list scrolled so the first app
    // sat half above its top edge (reproduced on the TV; 0.14.1).
    LaunchedEffect(state.loaded, windowFocused) {
        if (!state.loaded || !windowFocused || focusedOnce) return@LaunchedEffect
        withFrameNanos {}
        if (showGetStarted) {
            selected = Dest.GetStarted
            tryFocus(row(Dest.GetStarted))
        } else {
            tryFocus(leftFallback)
        }
        focusedOnce = true
    }

    // Returning to the app (Home and back, a system dialog closing, the phone
    // screen closing) puts focus back where it was (Restore focus guide).
    // Verified on the TV for the phone screen closing. Not solved: returning
    // with Home still lands on the top item, because on return Android moves
    // focus to the top item before this runs.
    val phoneOpen = state.phone != null || state.editingKey
    LaunchedEffect(windowFocused, phoneOpen) {
        if (!windowFocused || phoneOpen || !focusedOnce) return@LaunchedEffect
        withFrameNanos {}
        withFrameNanos {}
        if (!(lastRight && tryFocus(rightPane))) tryFocus(row(selected))
    }

    // Dismissing the message bar while it has focus removes the focused
    // item; put focus back on the current row so something is always focused
    // (Navigation on TV: "always have an item in focus").
    LaunchedEffect(state.notice) {
        if (state.notice == null && noticeFocused) {
            noticeFocused = false
            withFrameNanos {}
            tryFocus(row(selected))
        }
    }

    // If the focused app was removed, fall back to the Add item.
    val sel = selected
    if (sel is Dest.App && state.loaded && state.apps.none { it.pkg == sel.pkg }) selected = Dest.Add
    val sh = shown
    if (sh is Dest.App && state.loaded && state.apps.none { it.pkg == sh.pkg }) shown = selected
    // When setup completes, Get started goes away; keep focus on screen.
    LaunchedEffect(showGetStarted) {
        if (!showGetStarted && selected == Dest.GetStarted && state.loaded) {
            selected = Dest.Routing
            withFrameNanos {}
            tryFocus(row(Dest.Routing))
        }
    }

    if (state.editingKey) {
        BackHandler { actions.editProxycheckKey(false) }
        Surface(
            Modifier.fillMaxSize(),
            colors = SurfaceDefaults.colors(
                containerColor = MaterialTheme.colorScheme.background,
                contentColor = MaterialTheme.colorScheme.onBackground
            )
        ) {
            Box(Modifier.fillMaxSize().padding(horizontal = 58.dp, vertical = 28.dp)) {
                KeyScreen(state.proxycheckKeySet, actions)
            }
        }
        return
    }

    state.phone?.let { phone ->
        // Back (or leaving the screen) stops the server at once.
        BackHandler { actions.stopPhoneImport() }
        Surface(
            Modifier.fillMaxSize(),
            colors = SurfaceDefaults.colors(
                containerColor = MaterialTheme.colorScheme.background,
                contentColor = MaterialTheme.colorScheme.onBackground
            )
        ) {
            Box(Modifier.fillMaxSize().padding(horizontal = 58.dp, vertical = 28.dp)) {
                PhoneScreen(phone, actions)
            }
        }
        return
    }

    // Surface sets the content colour for all text on the background
    // (onBackground), so headings outside list items stay readable.
    Surface(
        Modifier.fillMaxSize(),
        colors = SurfaceDefaults.colors(
            containerColor = MaterialTheme.colorScheme.background,
            contentColor = MaterialTheme.colorScheme.onBackground
        )
    ) {
        Box(
            Modifier
                .fillMaxSize()
                // Overscan-safe margins: 58dp sides, 28dp top/bottom (Layouts guide).
                .padding(horizontal = 58.dp, vertical = 28.dp)
        ) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.app_name),
                        style = MaterialTheme.typography.headlineSmall,
                        modifier = Modifier.weight(1f)
                    )
                    StatusPill(state)
                }
                Spacer(Modifier.height(16.dp))
                state.notice?.let { n ->
                    NoticeBar(n, actions::dismissNotice, Modifier.onFocusChanged { noticeFocused = it.isFocused })
                    Spacer(Modifier.height(12.dp))
                }
                Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(40.dp)) {
                    LeftPane(
                        state, stats, selected, rightHasFocus, showGetStarted,
                        onFocus = {
                            selected = it
                            lastRight = false
                            // Focus set by code (initial focus, Back, Add an app…)
                            // shows its pane at once; a key move a frame later.
                            if (!keyMove) shown = it
                        },
                        onEnterRight = ::enterRight,
                        onToggleRouting = actions::toggleRouting,
                        listRequester = leftList, fallback = leftFallback, row = ::row,
                        modifier = Modifier
                            .fillMaxWidth(0.34f)
                            .fillMaxHeight()
                            .onFocusChanged { if (!it.hasFocus) holding = false }
                            .onPreviewKeyEvent { e ->
                                when (e.key) {
                                    Key.DirectionUp, Key.DirectionDown -> {
                                        if (e.type == KeyEventType.KeyDown) {
                                            keyMove = true
                                            holding = e.nativeKeyEvent.repeatCount > 0
                                        } else if (e.type == KeyEventType.KeyUp) {
                                            keyMove = false
                                            holding = false
                                        }
                                        false
                                    }

                                    // Right before the focused row's pane exists: build it, then enter.
                                    Key.DirectionRight -> if (e.type == KeyEventType.KeyDown && (shown != selected || placed != selected)) {
                                        enterRight()
                                        true
                                    } else {
                                        false
                                    }

                                    else -> false
                                }
                            }
                    )
                    Box(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .onFocusChanged {
                                rightHasFocus = it.hasFocus
                                if (it.hasFocus) lastRight = true
                            }
                    ) {
                        // Empty while Up/Down is held, as Leanback's browse screen is
                        // while its list scrolls: no pane is built for rows passed over.
                        if (!(holding && shown != selected)) {
                            key(shown) {
                                // Material motion: the incoming pane fades in and settles 16dp
                                // from the right (the side it belongs to), 200 ms (M3 token
                                // "short4") with emphasized-decelerate easing. Only the new pane
                                // animates; the old one is gone at once, so there's never a
                                // second copy holding focus targets. Compose scales this with the
                                // system animation setting, so "Remove animations" turns it off.
                                // ModulateAlpha: the alpha goes on each draw call instead of
                                // drawing the pane offscreen and blending that buffer, which on
                                // a 4K TV UI (the Streamer renders at 3840×2160) was a
                                // pane-sized offscreen pass on every frame of the fade
                                // (CompositingStrategy reference: "avoids an offscreen buffer").
                                // The pane's rows don't overlap, so it looks the same.
                                val dest = shown
                                val enter = remember { Animatable(0f) }
                                LaunchedEffect(Unit) { enter.animateTo(1f, tween(200, easing = EmphasizedDecelerate)) }
                                Box(
                                    Modifier.fillMaxSize().onPlaced { placed = dest }.graphicsLayer {
                                        alpha = enter.value
                                        translationX = (1f - enter.value) * 16.dp.toPx()
                                        compositingStrategy = CompositingStrategy.ModulateAlpha
                                    }
                                ) {
                                    RightPane(state, stats, log, dest, actions, rightPane, onAdded = { pkg ->
                                        actions.addApp(pkg)
                                        pendingApp = pkg
                                    }, onRemoved = { pkg ->
                                        actions.removeApp(pkg)
                                        leftList.requestFocus()
                                    }, onGoTo = { pendingEnter = it })
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LeftPane(
    state: UiState,
    stats: () -> LiveStats,
    selected: Dest,
    rightHasFocus: Boolean,
    showGetStarted: Boolean,
    onFocus: (Dest) -> Unit,
    onEnterRight: () -> Unit,
    onToggleRouting: () -> Unit,
    listRequester: FocusRequester,
    fallback: FocusRequester,
    row: (Dest) -> FocusRequester,
    modifier: Modifier
) {
    val listState = rememberLazyListState()
    Box(modifier) {
        LeftList(
            state, stats, selected, rightHasFocus, showGetStarted, onFocus, onEnterRight, onToggleRouting,
            listRequester, fallback, row, listState
        )
        EdgeFades(listState)
    }
}

@Composable
private fun LeftList(
    state: UiState,
    stats: () -> LiveStats,
    selected: Dest,
    rightHasFocus: Boolean,
    showGetStarted: Boolean,
    onFocus: (Dest) -> Unit,
    onEnterRight: () -> Unit,
    onToggleRouting: () -> Unit,
    listRequester: FocusRequester,
    fallback: FocusRequester,
    row: (Dest) -> FocusRequester,
    listState: LazyListState
) {
    LazyColumn(
        Modifier
            .fillMaxSize()
            .focusRequester(listRequester)
            // Remember the focused row when focus leaves (Restore focus guide).
            .focusRestorer(fallback),
        state = listState,
        verticalArrangement = Arrangement.spacedBy(4.dp),
        contentPadding = PaddingValues(vertical = 8.dp)
    ) {
        if (showGetStarted) {
            item(key = "get-started") {
                val done = listOf(state.countries.isNotEmpty(), state.apps.any { it.country != null }, state.routingOn).count { it }
                ListItem(
                    selected = rightHasFocus && selected == Dest.GetStarted,
                    onClick = onEnterRight,
                    headlineContent = { Text(stringResource(R.string.get_started)) },
                    supportingContent = { Text(pluralStringResource(R.plurals.get_started_progress, done, done, 3)) },
                    leadingContent = { Icon(painterResource(R.drawable.ic_checklist), contentDescription = null) },
                    // The list's fallback while shown, as it is initial focus: after
                    // Android's first-run notification prompt closed, focus came back
                    // through the fallback and landed on Add an app, with this row
                    // scrolled out of sight (seen on the TV).
                    modifier = Modifier
                        .focusRequester(fallback)
                        .focusRequester(row(Dest.GetStarted))
                        .onFocusChanged { if (it.isFocused) onFocus(Dest.GetStarted) }
                )
            }
        }
        item(key = "routing") {
            // Handshake ages change every tick; this row only shows how many tunnels there are.
            val tunnelCount by rememberLive(stats) { it.tunnels.size }
            val status = when (state.phase) {
                RoutingPhase.STARTING -> stringResource(R.string.routing_starting)
                RoutingPhase.UPDATING -> stringResource(R.string.routing_reconnecting)
                RoutingPhase.ON -> pluralStringResource(R.plurals.routing_on, tunnelCount, tunnelCount)
                RoutingPhase.OFF -> stringResource(R.string.routing_off)
            }
            ListItem(
                selected = rightHasFocus && selected == Dest.Routing,
                onClick = onToggleRouting,
                headlineContent = { Text(stringResource(R.string.routing)) },
                supportingContent = { Text(status) },
                trailingContent = {
                    Switch(checked = state.routingOn || state.phase == RoutingPhase.STARTING, onCheckedChange = null)
                },
                modifier = Modifier
                    .focusRequester(row(Dest.Routing))
                    .onFocusChanged { if (it.isFocused) onFocus(Dest.Routing) }
            )
        }
        item(key = "apps-header") { SectionHeader(stringResource(R.string.your_apps)) }
        items(state.apps, key = { "app:" + it.pkg }) { app ->
            val dest = Dest.App(app.pkg)
            // The row shows the download speed only from 1 kbit/s, as formatted text.
            val liveSpeed = rememberLive(stats, app.pkg) { it.appSpeeds[app.pkg].shownDown() }.value
            val countryText = when {
                app.country == null && app.filteredHome && state.routingOn -> stringResource(R.string.normal_connection_filtered)

                app.country == null -> stringResource(R.string.normal_connection)

                app.blockedPrivacy && state.routingOn -> stringResource(R.string.blocked_privacy)

                app.blocked && state.routingOn -> stringResource(R.string.blocked_country, countryName(app.country))

                // Live download speed next to the country while it's in use.
                state.routingOn && liveSpeed != null ->
                    stringResource(R.string.app_row_speed, countryName(app.country), liveSpeed)

                else -> countryName(app.country)
            }
            val description = stringResource(R.string.app_row_description, app.label, countryText)
            // A blocked app is a problem you need to fix: error colour on top of
            // the words (Color on TV: not colour alone), allowed two lines so the
            // reason isn't cut off. No trailing icon: on the TV it squeezed the
            // reason to "United Kingdom isn'…"; the header pill carries the icon.
            val problem = state.routingOn && app.country != null && (app.blocked || app.blockedPrivacy)
            var focused by remember { mutableStateOf(false) }
            ListItem(
                selected = rightHasFocus && selected == dest,
                onClick = onEnterRight,
                headlineContent = { Text(app.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                supportingContent = {
                    Text(
                        countryText,
                        maxLines = if (problem) 2 else 1,
                        overflow = TextOverflow.Ellipsis,
                        color = if (problem) statusError(focused) else Color.Unspecified
                    )
                },
                leadingContent = { AppIcon(app.icon) },
                modifier = Modifier
                    .then(if (!showGetStarted && app.pkg == state.apps.first().pkg) Modifier.focusRequester(fallback) else Modifier)
                    .focusRequester(row(dest))
                    .semantics(mergeDescendants = true) { contentDescription = description }
                    .onFocusChanged {
                        focused = it.isFocused
                        if (it.isFocused) onFocus(dest)
                    }
            )
        }
        item(key = "add") {
            ListItem(
                selected = rightHasFocus && selected == Dest.Add,
                onClick = onEnterRight,
                headlineContent = { Text(stringResource(R.string.add_app)) },
                leadingContent = { Icon(painterResource(R.drawable.ic_add), contentDescription = null) },
                modifier = Modifier
                    .then(if (!showGetStarted && state.apps.isEmpty()) Modifier.focusRequester(fallback) else Modifier)
                    .focusRequester(row(Dest.Add))
                    .onFocusChanged { if (it.isFocused) onFocus(Dest.Add) }
            )
        }
        item(key = "countries") {
            ListItem(
                selected = rightHasFocus && selected == Dest.Countries,
                onClick = onEnterRight,
                headlineContent = { Text(stringResource(R.string.countries)) },
                leadingContent = { Icon(painterResource(R.drawable.ic_flag), contentDescription = null) },
                modifier = Modifier
                    .focusRequester(row(Dest.Countries))
                    .onFocusChanged { if (it.isFocused) onFocus(Dest.Countries) }
            )
        }
        item(key = "privacy") {
            val review = state.privacy.toReview(state.apps.mapNotNull { it.country }.toSet())
            var focused by remember { mutableStateOf(false) }
            ListItem(
                selected = rightHasFocus && selected == Dest.Privacy,
                onClick = onEnterRight,
                headlineContent = { Text(stringResource(R.string.privacy_check)) },
                supportingContent = {
                    Text(
                        if (review == 0) {
                            stringResource(R.string.privacy_all_clear)
                        } else {
                            pluralStringResource(R.plurals.privacy_to_review, review, review)
                        },
                        // Green for all clear, red for something to review; the words say it too.
                        color = if (review == 0) statusOk(focused) else statusError(focused)
                    )
                },
                leadingContent = { Icon(painterResource(R.drawable.ic_shield), contentDescription = null) },
                modifier = Modifier
                    .focusRequester(row(Dest.Privacy))
                    .onFocusChanged {
                        focused = it.isFocused
                        if (it.isFocused) onFocus(Dest.Privacy)
                    }
            )
        }
        item(key = "permissions") {
            ListItem(
                selected = rightHasFocus && selected == Dest.Permissions,
                onClick = onEnterRight,
                headlineContent = { Text(stringResource(R.string.permissions)) },
                leadingContent = { Icon(painterResource(R.drawable.ic_key), contentDescription = null) },
                modifier = Modifier
                    .focusRequester(row(Dest.Permissions))
                    .onFocusChanged { if (it.isFocused) onFocus(Dest.Permissions) }
            )
        }
        item(key = "updates") {
            val u = state.update
            var focused by remember { mutableStateOf(false) }
            val busy = updateBusyText(u)
            ListItem(
                selected = rightHasFocus && selected == Dest.Updates,
                onClick = onEnterRight,
                headlineContent = { Text(stringResource(R.string.updates)) },
                supportingContent = {
                    Text(
                        when {
                            busy != null -> busy
                            u.available != null -> stringResource(R.string.update_available_short, u.available)
                            else -> stringResource(R.string.update_version, u.current)
                        },
                        // An update waiting is news, in words as well as colour.
                        color = if (u.available != null && busy == null) statusOk(focused) else Color.Unspecified
                    )
                },
                leadingContent = { Icon(painterResource(R.drawable.ic_system_update), contentDescription = null) },
                modifier = Modifier
                    .focusRequester(row(Dest.Updates))
                    .onFocusChanged {
                        focused = it.isFocused
                        if (it.isFocused) onFocus(Dest.Updates)
                    }
            )
        }
        item(key = "diagnostics") {
            ListItem(
                selected = rightHasFocus && selected == Dest.Diagnostics,
                onClick = onEnterRight,
                headlineContent = { Text(stringResource(R.string.diagnostics)) },
                leadingContent = { Icon(painterResource(R.drawable.ic_insights), contentDescription = null) },
                modifier = Modifier
                    .focusRequester(row(Dest.Diagnostics))
                    .onFocusChanged { if (it.isFocused) onFocus(Dest.Diagnostics) }
            )
        }
    }
}

@Composable
private fun RightPane(
    state: UiState,
    stats: () -> LiveStats,
    log: () -> List<String>,
    dest: Dest,
    actions: UiActions,
    requester: FocusRequester,
    onAdded: (String) -> Unit,
    onRemoved: (String) -> Unit,
    onGoTo: (Dest) -> Unit
) {
    // First entry lands on the chosen option (or the first row). Every pane
    // attaches `first` to exactly one item, so entering never fails.
    val first = remember { FocusRequester() }

    // The focused row's explanation, shown in the pane's info strip. RightPane
    // is keyed by destination, so each pane starts with an empty one.
    val info = remember { PaneInfo() }

    // Ad jump access (Routing pane): set when "Allow notification access"
    // opens Settings. That row goes away once access is granted, so on the
    // way back focus goes to the ad-jump switch it belongs to instead of the
    // pane's first control (Navigation on TV: "always have an item in focus").
    // focusRestorer sends any focus entering the pane to its fallback, so a
    // request for the switch itself lands on `first` (tested on the TV);
    // the switch is made the fallback for that one entry instead.
    var accessAsked by remember { mutableStateOf(false) }
    var enterAtAdJump by remember { mutableStateOf(false) }
    val adJumpRow = remember { FocusRequester() }
    val list = Modifier.fillMaxSize().focusRequester(requester).focusRestorer(if (enterAtAdJump) adJumpRow else first)
    // Diagnostics: only the number of log lines shown (up to 60) is read in its
    // list content, where a read of the log itself would rebuild every row of
    // the pane on each new line; each log row reads its own line. Derived
    // state is only computed while something reads it.
    val logCount by rememberLive(log) { it.size.coerceAtMost(60) }
    // Routing pane's allowed sites: the list as it was when the pane opened,
    // plus any allowed since, so a site you turn off keeps its row (and the
    // focus on it) until you leave the pane (Navigation on TV: "always have
    // an item in focus"). RightPane is keyed by destination, so each visit
    // starts afresh; state.loaded re-reads it once the first load arrives.
    val allowedAtEntry = remember(state.loaded) { state.allowed }
    val allowedRows = allowedAtEntry + (state.allowed - allowedAtEntry.toSet())

    when (dest) {
        Dest.GetStarted -> {
            val c = state.countries.isNotEmpty()
            val a = state.apps.any { it.country != null }
            val r = state.routingOn
            // Focus starts on the first step that isn't done.
            val firstTodo = listOf(c, a, r).indexOfFirst { !it }.coerceAtLeast(0)
            PaneList(list, stringResource(R.string.get_started)) {
                item { PaneText(stringResource(R.string.get_started_intro)) }
                item {
                    Step(
                        stringResource(R.string.step_country),
                        if (c) {
                            stringResource(R.string.step_country_done, state.countries.joinToString(", ") { countryName(it) })
                        } else {
                            stringResource(R.string.step_country_todo)
                        },
                        done = c,
                        onClick = actions::startPhoneImport,
                        modifier = if (firstTodo == 0) Modifier.focusRequester(first) else Modifier
                    )
                }
                item {
                    Step(
                        stringResource(R.string.step_app),
                        when {
                            a -> stringResource(R.string.step_app_done)
                            state.apps.isEmpty() -> stringResource(R.string.step_app_todo_add)
                            else -> stringResource(R.string.step_app_todo_pick)
                        },
                        done = a,
                        onClick = { onGoTo(state.apps.firstOrNull()?.let { Dest.App(it.pkg) } ?: Dest.Add) },
                        modifier = if (firstTodo == 1) Modifier.focusRequester(first) else Modifier
                    )
                }
                item {
                    Step(
                        stringResource(R.string.step_routing),
                        stringResource(if (r) R.string.step_routing_done else R.string.step_routing_todo),
                        done = r,
                        onClick = { if (!r) actions.toggleRouting() },
                        modifier = if (firstTodo == 2) Modifier.focusRequester(first) else Modifier
                    )
                }
            }
        }

        // Controls only, each with its live status; what each one does is in
        // the info strip while it has focus (Layouts: "present only
        // essential information"; Android Settings guidelines: secondary text
        // "for status", "If the label is sufficient on its own, don't add
        // secondary text", so a switch's own on/off isn't repeated in words,
        // as in Google TV's Settings). Two groups under headings (Settings:
        // "If the settings in a group are closely related, you can add a group
        // heading"). Find new trackers moved to Diagnostics: it's read over adb
        // ("Settings that are not frequently used should be hidden").
        Dest.Routing -> PaneList(list, stringResource(R.string.routing), info, stringResource(R.string.routing_summary)) {
            item { SectionHeader(stringResource(R.string.routing_group_ads)) }
            item {
                val total by rememberLive(stats) { it.blockedByPkg.values.sum() }
                ListItem(
                    selected = false,
                    onClick = actions::toggleBlocking,
                    headlineContent = { Text(stringResource(R.string.blocking)) },
                    supportingContent = when {
                        !state.blockingOn -> null

                        state.routingOn -> {
                            {
                                Text(
                                    pluralStringResource(
                                        R.plurals.blocking_on,
                                        total.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                                        total
                                    )
                                )
                            }
                        }

                        else -> {
                            { Text(stringResource(R.string.blocking_on_idle)) }
                        }
                    },
                    trailingContent = { Switch(checked = state.blockingOn, onCheckedChange = null) },
                    // Entering the pane lands on the first control rather than skipping past it.
                    modifier = Modifier.focusRequester(first).info(info, stringResource(R.string.blocking_explainer))
                )
            }
            item {
                // Same list-item + trailing switch pattern as blocking. Off until
                // you turn it on (Blocking.kt, automatic list downloads).
                val status = when {
                    !state.blockingOn -> stringResource(R.string.finder_needs_blocking)

                    !state.autoListsOn -> null

                    state.listsChecked > 0 -> stringResource(
                        R.string.auto_lists_checked,
                        DateUtils.formatDateTime(
                            LocalContext.current,
                            state.listsChecked,
                            DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH
                        )
                    )

                    else -> stringResource(R.string.auto_lists_waiting)
                }
                ListItem(
                    selected = false,
                    enabled = state.blockingOn,
                    onClick = actions::toggleAutoLists,
                    headlineContent = { Text(stringResource(R.string.auto_lists)) },
                    supportingContent = status?.let { { Text(it) } },
                    trailingContent = { Switch(checked = state.autoListsOn && state.blockingOn, onCheckedChange = null) },
                    modifier = Modifier.info(info, stringResource(R.string.auto_lists_info))
                )
            }
            item {
                // Same list-item + trailing switch pattern as blocking (Lists guide:
                // "Switches: Toggle a control on or off"; no button inside the item).
                // Any connection, routing on or off: ad jump sends no traffic (AdJump.kt).
                val ytAdded = state.apps.any { it.pkg in AdJump.SUPPORTED }
                val jumped by rememberLive(stats) { it.adJumped }
                val windowFocused = LocalWindowInfo.current.isWindowFocused
                // Runs when TV Router is back in front; MainActivity.onResume has
                // already re-read access by then. Three frames: after RouterScreen's
                // own two-frame focus restore, which can't find the removed row.
                LaunchedEffect(windowFocused, state.adJumpAccess) {
                    if (!accessAsked || !windowFocused) return@LaunchedEffect
                    accessAsked = false
                    if (!state.adJumpAccess) return@LaunchedEffect
                    enterAtAdJump = true
                    try {
                        repeat(3) { withFrameNanos {} }
                        requester.requestFocus()
                        withFrameNanos {}
                    } catch (_: IllegalStateException) {
                        // Pane not laid out: RouterScreen's own restore already placed focus.
                    } finally {
                        enterAtAdJump = false
                    }
                }
                val status = when {
                    !state.adJumpOn -> null

                    !state.adJumpAccess -> stringResource(R.string.adjump_no_access)

                    !ytAdded -> stringResource(R.string.adjump_no_youtube)

                    else -> pluralStringResource(
                        R.plurals.adjump_on,
                        jumped.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                        jumped
                    )
                }
                ListItem(
                    selected = false,
                    onClick = actions::toggleAdJump,
                    modifier = Modifier.focusRequester(adJumpRow).info(info, stringResource(R.string.adjump_explainer)),
                    headlineContent = { Text(stringResource(R.string.adjump)) },
                    supportingContent = status?.let { { Text(it) } },
                    // The switch shows what will actually happen: on only with access.
                    trailingContent = { Switch(checked = state.adJumpOn && state.adJumpAccess, onCheckedChange = null) }
                )
            }
            // Shown until access is granted, right under the switch it's for.
            // Settings' direct Notification access link (ACTION_NOTIFICATION_LISTENER_SETTINGS)
            // can't be used with a remote on the Google TV Streamer: Google TV's
            // own row is first and disabled, and focus stays on the page, so no
            // key reaches TV Router's switch (tested 2026-11-29). The same page
            // reached through Settings › Apps › Special app access works with the
            // remote, so this opens Apps and lists the rest. The adb fallback is
            // this row's explanation in the info strip.
            if (state.adJumpOn && !state.adJumpAccess) {
                item {
                    ListItem(
                        selected = false,
                        onClick = {
                            accessAsked = true
                            actions.openNotificationAccess()
                        },
                        headlineContent = { Text(stringResource(R.string.adjump_allow)) },
                        supportingContent = { Text(stringResource(R.string.adjump_allow_steps)) },
                        modifier = Modifier.info(
                            info,
                            stringResource(R.string.adjump_allow_info, stringResource(R.string.adjump_access_cmd))
                        )
                    )
                }
            }
            // Sites you allowed (Blocking.setAllowed), each with its switch, so
            // one can be blocked again. Shown while blocking is on.
            if (state.blockingOn && allowedRows.isNotEmpty()) {
                item { SectionHeader(stringResource(R.string.allowed_sites_header)) }
                items(allowedRows, key = { "allow:$it" }) { name ->
                    val on = name in state.allowed
                    ListItem(
                        selected = false,
                        onClick = { actions.setAllowed(name, !on) },
                        headlineContent = { Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supportingContent = if (on) null else ({ Text(stringResource(R.string.allowed_site_off)) }),
                        trailingContent = { Switch(checked = on, onCheckedChange = null) },
                        modifier = Modifier.info(info, stringResource(R.string.allowed_site_info))
                    )
                }
            }
            item { SectionHeader(stringResource(R.string.routing_group_home)) }
            item {
                ListItem(
                    selected = false,
                    enabled = state.localDevicesSupported,
                    onClick = actions::toggleLocalDevices,
                    headlineContent = { Text(stringResource(R.string.local_devices)) },
                    supportingContent = if (state.localDevicesSupported) {
                        null
                    } else {
                        { Text(stringResource(R.string.local_devices_unsupported)) }
                    },
                    trailingContent = { Switch(checked = state.localDevices, onCheckedChange = null) },
                    modifier = Modifier.info(info, stringResource(R.string.local_devices_explainer))
                )
            }
        }

        is Dest.App -> {
            val app = state.apps.firstOrNull { it.pkg == dest.pkg } ?: return
            // Read here, outside the list content (LazyListScope isn't
            // composable); changes only when this app's list does, not on
            // every tick. Order is first sighting, so rows don't move.
            val recent by rememberLive(stats, app.pkg) { it.recentBlocked[app.pkg].orEmpty() }
            // The app is the pane's title; its two choices sit under matching
            // headers, so the stats line no longer reads as part of "Connect
            // through" (Settings guidelines: "If the settings in a group
            // are closely related, you can add a group heading").
            PaneList(list, app.label, info) {
                // Live speed, traffic, blocked and jumped counts on one line.
                if (state.routingOn && ((app.country != null && !app.blocked) || app.filteredHome)) {
                    item {
                        val live by rememberLive(stats, app.pkg) {
                            Triple(it.appSpeeds[app.pkg], it.blockedByPkg[app.pkg] ?: 0L, it.adJumped)
                        }
                        val (sp, blocked, jumped) = live
                        val parts = listOfNotNull(
                            if (sp == null) {
                                stringResource(R.string.app_stats_none)
                            } else {
                                stringResource(
                                    R.string.app_stats,
                                    formatBps(sp.downBps),
                                    formatBps(sp.upBps),
                                    formatBytes(sp.totalDown + sp.totalUp)
                                )
                            },
                            if (state.blockingOn) stringResource(R.string.app_stats_blocked, blocked) else null,
                            if (app.pkg in AdJump.SUPPORTED && state.adJumpOn && state.adJumpAccess) {
                                stringResource(R.string.app_stats_jumped, jumped)
                            } else {
                                null
                            }
                        )
                        PaneText(parts.joinToString(" · "))
                    }
                }
                item { SectionHeader(stringResource(R.string.connect_through)) }
                val options = listOf<String?>(null) + state.countries
                // Entering lands on the chosen option; on Normal connection if
                // the chosen country is no longer in the list, so `first` is
                // always attached and entering the pane never fails.
                val landOn = app.country.takeIf { it in options }
                items(options, key = { it ?: "normal" }) { cc ->
                    val chosen = app.country == cc
                    ListItem(
                        selected = false,
                        onClick = { actions.setCountry(app.pkg, cc) },
                        headlineContent = { Text(if (cc == null) stringResource(R.string.normal_connection) else countryName(cc)) },
                        // Selection shown by a radio icon, not colour alone (Lists guide).
                        // onClick = null: the row is the single focus/TalkBack target.
                        trailingContent = { RadioButton(selected = chosen, onClick = null) },
                        modifier = (if (cc == landOn) Modifier.focusRequester(first) else Modifier)
                            .info(info, if (cc == null) stringResource(R.string.normal_connection_info) else null)
                    )
                }
                if (state.countries.isEmpty()) item { PaneText(stringResource(R.string.no_countries_yet)) }
                // Per-app blocking level and "Something broke". An app on the normal
                // connection has its own level (Off by default): any other level
                // puts it in the VPN on the direct exit, still on the normal connection.
                if (state.blockingOn) {
                    val home = app.country == null
                    item { SectionHeader(stringResource(R.string.app_blocking_header)) }
                    // Titles only; what each level blocks is in the info strip.
                    // For an app on the normal connection, the two
                    // blocking levels also say it stays on that connection.
                    val levels = listOf(
                        Triple(0, R.string.app_level_off, if (home) R.string.app_level_off_home_hint else R.string.app_level_off_hint),
                        Triple(1, R.string.app_level_trackers, R.string.app_level_trackers_hint),
                        Triple(2, R.string.app_level_ads, R.string.app_level_ads_hint)
                    )
                    items(levels, key = { "lvl" + it.first }) { (code, title, explain) ->
                        val text = stringResource(explain)
                        ListItem(
                            selected = false,
                            onClick = { actions.setBlockLevel(app.pkg, code) },
                            headlineContent = { Text(stringResource(title)) },
                            trailingContent = { RadioButton(selected = app.blockLevel == code, onClick = null) },
                            modifier = Modifier.info(
                                info,
                                if (home && code != 0) text + " " + stringResource(R.string.app_blocking_home_note) else text
                            )
                        )
                    }
                    if (app.blockLevel != 0) {
                        item {
                            val paused = app.pausedUntil > 0
                            ListItem(
                                selected = false,
                                onClick = { actions.togglePause(app.pkg) },
                                headlineContent = { Text(stringResource(if (paused) R.string.app_paused else R.string.app_pause)) },
                                supportingContent = {
                                    Text(
                                        if (paused) {
                                            stringResource(
                                                R.string.app_paused_hint,
                                                java.text.DateFormat.getTimeInstance(
                                                    java.text.DateFormat.SHORT
                                                ).format(java.util.Date(app.pausedUntil))
                                            )
                                        } else {
                                            stringResource(R.string.app_pause_hint)
                                        }
                                    )
                                },
                                leadingContent = { Icon(painterResource(R.drawable.ic_warning), contentDescription = null) },
                                modifier = Modifier.info(info, stringResource(R.string.app_pause_info))
                            )
                        }
                    }
                    // What the filter blocked for this app recently, each with an
                    // Allowed switch (for every app). A switch you turn on keeps its
                    // row: an allowed name is no longer blocked, but the router keeps
                    // it in the list for this routing session.
                    if (app.blockLevel != 0 && recent.isNotEmpty()) {
                        item { SectionHeader(stringResource(R.string.blocked_recently_header)) }
                        items(recent, key = { "blk:" + it.name }) { site ->
                            val parent = allowedParent(site.name, state.allowed)
                            val exact = site.name in state.allowed
                            ListItem(
                                selected = false,
                                // Allowed through a parent name: that switch is on the Routing pane.
                                enabled = exact || parent == null,
                                onClick = { actions.setAllowed(site.name, !exact) },
                                headlineContent = { Text(site.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                supportingContent = {
                                    Text(
                                        when {
                                            exact -> stringResource(R.string.blocked_site_allowed)

                                            parent != null -> stringResource(R.string.blocked_site_allowed_with, parent)

                                            else -> pluralStringResource(
                                                R.plurals.blocked_site_count,
                                                site.count.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                                                site.count
                                            )
                                        }
                                    )
                                },
                                trailingContent = { Switch(checked = exact || parent != null, onCheckedChange = null) },
                                modifier = Modifier.info(info, stringResource(R.string.blocked_site_info))
                            )
                        }
                    }
                }
                item { FooterDivider() }
                item {
                    ListItem(
                        selected = false,
                        onClick = { onRemoved(app.pkg) },
                        headlineContent = { Text(stringResource(R.string.remove_from_list)) },
                        leadingContent = { Icon(painterResource(R.drawable.ic_delete), contentDescription = null) },
                        modifier = Modifier.info(info, stringResource(R.string.remove_info))
                    )
                }
            }
        }

        Dest.Add -> PaneList(list, stringResource(R.string.add_app), info) {
            item { PaneText(stringResource(R.string.add_app_hint)) }
            if (state.candidates.isEmpty()) item { PaneText(stringResource(R.string.add_app_empty)) }
            items(state.candidates, key = { it.pkg }) { app ->
                ListItem(
                    selected = false,
                    onClick = { onAdded(app.pkg) },
                    headlineContent = { Text(app.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    leadingContent = { AppIcon(app.icon) },
                    modifier = if (app == state.candidates.first()) Modifier.focusRequester(first) else Modifier
                )
            }
            // Last, so focus still lands on the first app as before; with no
            // apps to add, entering lands here.
            item(key = "show_all") {
                // Switching adds or removes apps above this row while the list
                // keeps its scroll position, which pushed the focused row off
                // screen: once the new list is laid out, scroll it back.
                val bring = remember { BringIntoViewRequester() }
                var focused by remember { mutableStateOf(false) }
                LaunchedEffect(state.candidates) {
                    if (focused) {
                        withFrameNanos { }
                        bring.bringIntoView()
                    }
                }
                ListItem(
                    selected = false,
                    onClick = actions::toggleShowAllApps,
                    headlineContent = { Text(stringResource(R.string.show_all_apps)) },
                    supportingContent = {
                        Text(stringResource(if (state.showAllApps) R.string.show_all_apps_on else R.string.show_all_apps_off))
                    },
                    trailingContent = { Switch(checked = state.showAllApps, onCheckedChange = null) },
                    modifier = (if (state.candidates.isEmpty()) Modifier.focusRequester(first) else Modifier)
                        .bringIntoViewRequester(bring)
                        .onFocusChanged { focused = it.isFocused }
                        .info(info, stringResource(R.string.show_all_apps_info))
                )
            }
        }

        Dest.Countries -> PaneList(list, stringResource(R.string.countries), info) {
            if (state.countries.isEmpty()) item { PaneText(stringResource(R.string.countries_empty)) }
            item {
                ListItem(
                    selected = false,
                    onClick = actions::startPhoneImport,
                    headlineContent = { Text(stringResource(R.string.phone_send)) },
                    supportingContent = { Text(stringResource(R.string.phone_send_hint)) },
                    leadingContent = { Icon(painterResource(R.drawable.ic_add), contentDescription = null) },
                    // Entering lands here, the pane's first control, rather
                    // than on a country's status row.
                    modifier = Modifier.focusRequester(first).info(info, stringResource(R.string.phone_send_info))
                )
            }
            item {
                ListItem(
                    selected = false,
                    onClick = actions::startPhoneBackup,
                    headlineContent = { Text(stringResource(R.string.backup_phone)) },
                    supportingContent = { Text(stringResource(R.string.backup_phone_hint)) },
                    leadingContent = { Icon(painterResource(R.drawable.ic_key), contentDescription = null) },
                    modifier = Modifier.info(info, stringResource(R.string.backup_phone_info))
                )
            }
            // Test each country's tunnel speed (routing must be off).
            if (state.countries.isNotEmpty()) {
                item {
                    ListItem(
                        selected = false,
                        onClick = actions::testSpeed,
                        headlineContent = { Text(stringResource(R.string.speed_test)) },
                        supportingContent = {
                            Text(stringResource(if (state.speedTesting) R.string.speed_testing else R.string.speed_test_hint))
                        },
                        leadingContent = { Icon(painterResource(R.drawable.ic_speed), contentDescription = null) },
                        modifier = Modifier.info(info, stringResource(R.string.speed_test_info))
                    )
                }
            }
            item {
                ListItem(
                    selected = false,
                    onClick = actions::toggleLocationCheck,
                    headlineContent = { Text(stringResource(R.string.location_check)) },
                    supportingContent = {
                        Text(stringResource(if (state.locationOn) R.string.location_check_on else R.string.location_check_off))
                    },
                    leadingContent = { Icon(painterResource(R.drawable.ic_flag), contentDescription = null) },
                    trailingContent = { Switch(checked = state.locationOn, onCheckedChange = null) },
                    modifier = Modifier.info(info, stringResource(R.string.location_check_info))
                )
            }
            if (state.locationOn && state.countries.isNotEmpty()) {
                item {
                    ListItem(
                        selected = false,
                        onClick = actions::checkLocations,
                        headlineContent = { Text(stringResource(R.string.location_check_now)) },
                        supportingContent = {
                            Text(
                                stringResource(
                                    if (state.locationChecking) R.string.location_checking else R.string.location_check_now_hint
                                )
                            )
                        },
                        modifier = Modifier.info(info, stringResource(R.string.location_check_now_info))
                    )
                }
                item {
                    ListItem(
                        selected = false,
                        onClick = { actions.editProxycheckKey(true) },
                        headlineContent = { Text(stringResource(R.string.proxycheck_key)) },
                        supportingContent = {
                            Text(stringResource(if (state.proxycheckKeySet) R.string.proxycheck_key_set else R.string.proxycheck_key_none))
                        },
                        modifier = Modifier.info(info, stringResource(R.string.proxycheck_key_info))
                    )
                }
            }
            items(state.countries, key = { it }) { cc ->
                // Shown: whether a handshake is still awaited (not its age),
                // whether the server stopped answering, and the download speed
                // from 1 kbit/s, as formatted text.
                val live by rememberLive(stats, cc) { s ->
                    Triple(s.tunnels[cc]?.let { it < 0 }, cc in s.notResponding, s.countrySpeeds[cc].shownDown())
                }
                val (waiting, down, liveSpeed) = live
                val inUse by rememberLive(stats, cc) { it.onSpare[cc] }
                val spareCount = state.spares[cc] ?: 0
                // One short status; handshake ages are in Diagnostics › Routing
                // status. Live download speed only when there is traffic;
                // last speed test result.
                val base = when {
                    !state.routingOn -> stringResource(R.string.country_routing_off)

                    waiting == null -> stringResource(R.string.country_unused)

                    // Before "waiting": a tunnel that never got a handshake while
                    // sending is not waiting for traffic, it isn't answered.
                    down -> stringResource(R.string.country_not_responding)

                    waiting -> stringResource(R.string.country_waiting)

                    liveSpeed != null -> stringResource(R.string.country_live, liveSpeed)

                    else -> stringResource(R.string.country_connected_short)
                }
                val spareInUse = inUse
                val withSpares = when {
                    // Config 2 is the first spare.
                    state.routingOn && spareInUse != null -> stringResource(R.string.country_on_spare, base, spareInUse - 1, spareCount)

                    spareCount > 0 -> pluralStringResource(R.plurals.country_spares, spareCount, base, spareCount)

                    else -> base
                }
                val status = state.speedResults[cc]?.let { stringResource(R.string.country_last_test, withSpares, it) } ?: withSpares
                // Status only, nothing to press: a status row (see Readable),
                // not a button that does nothing.
                Readable {
                    Column {
                        Text(countryName(cc), style = MaterialTheme.typography.titleMedium)
                        // Red, with words, when the server doesn't answer (Color on
                        // TV: "Avoid relying solely on color"); Readable gives a
                        // focused row inverseOnSurface, where the plain colour stays.
                        val focusedRow = LocalContentColor.current == MaterialTheme.colorScheme.inverseOnSurface
                        Text(
                            status,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (down) statusError(focusedRow) else Color.Unspecified
                        )
                        if (state.locationOn) state.locations[cc]?.let { LocationLines(it, focusedRow) }
                    }
                }
            }
            // The adb route is the empty state's how-to; once a country exists
            // it moves to Diagnostics › How it works.
            if (state.countries.isEmpty()) addCountryHowTo()
        }

        Dest.Privacy -> PrivacyPane(state, stats, actions, first, list, info)

        Dest.Permissions -> PermissionsPane(state, first, list, info)

        Dest.Updates -> UpdatesPane(state.update, actions, first, list, info)

        // Tools first, then How it works as titled topics (each says what it's
        // about; 0.17.8), then the log. What each setting does is no longer
        // repeated here: it's in the info strip on the setting itself.
        Dest.Diagnostics -> PaneList(list, stringResource(R.string.diagnostics), info) {
            item {
                ListItem(
                    selected = false,
                    onClick = actions::routingStatus,
                    headlineContent = { Text(stringResource(R.string.routing_status)) },
                    supportingContent = { Text(stringResource(R.string.routing_status_hint)) },
                    modifier = Modifier.focusRequester(first).info(info, stringResource(R.string.routing_status_info))
                )
            }
            item {
                ListItem(
                    selected = false,
                    onClick = actions::checkExitIps,
                    headlineContent = { Text(stringResource(R.string.check_exit_ips)) },
                    supportingContent = { Text(stringResource(R.string.check_exit_ips_hint)) },
                    modifier = Modifier.info(info, stringResource(R.string.check_exit_ips_info))
                )
            }
            item { FinderRow(state, stats, actions, info) }
            item {
                ListItem(
                    selected = false,
                    onClick = actions::clearLog,
                    headlineContent = { Text(stringResource(R.string.clear_log)) }
                )
            }
            item { SectionHeader(stringResource(R.string.how_it_works)) }
            item {
                Topic(
                    stringResource(R.string.routing),
                    stringResource(R.string.routing_explainer),
                    stringResource(R.string.routing_leak_rule)
                )
            }
            item { Topic(stringResource(R.string.topic_restart), stringResource(R.string.auto_restart_note)) }
            if (state.lists.hagezi.isNotEmpty()) {
                item {
                    val l = state.lists
                    Topic(
                        stringResource(R.string.topic_lists),
                        stringResource(
                            R.string.blocking_lists,
                            l.hagezi,
                            stringResource(if (l.hageziUpdated) R.string.lists_updated else R.string.lists_builtin),
                            l.own,
                            stringResource(if (l.ownUpdated) R.string.lists_updated else R.string.lists_builtin)
                        )
                    )
                }
            }
            item { Topic(stringResource(R.string.topic_vpn_address), stringResource(R.string.privacy_exit)) }
            item { Topic(stringResource(R.string.topic_not_covered), stringResource(R.string.privacy_escapes)) }
            item { Topic(stringResource(R.string.topic_accounts), stringResource(R.string.privacy_accounts)) }
            addCountryHowTo()
            item { SectionHeader(stringResource(R.string.log_header)) }
            if (logCount == 0) item { ReadableText(stringResource(R.string.log_empty), reference = true) }
            // Newest first. Each line can take focus while the pane is longer
            // than the screen, so the D-pad scrolls through the whole log.
            items(logCount) { i ->
                // A row may read once more after Clear log, before the list drops it.
                val line by rememberLive(log, i) { it.newestFirst(i) }
                ReadableText(line, mono = true, reference = true)
            }
        }
    }
}

/** What the updater is busy with, in words; null when it's idle. */
@Composable
private fun updateBusyText(u: UpdateUi): String? = when (u.phase) {
    UpdatePhase.IDLE -> null
    UpdatePhase.CHECKING -> stringResource(R.string.update_checking)
    UpdatePhase.DOWNLOADING -> stringResource(R.string.update_downloading, u.progress.coerceIn(0, 100))
    UpdatePhase.VERIFYING -> stringResource(R.string.update_verifying)
    UpdatePhase.INSTALLING -> stringResource(R.string.update_installing)
}

/**
 * Updates (Updater.kt): this version, Check for updates, the newer release
 * with its notes and Install, the "Install unknown apps" permission it
 * needs, and the opt-in daily check. Entering lands on Install when there's
 * an update, else on Check for updates.
 */
@Composable
private fun UpdatesPane(u: UpdateUi, actions: UiActions, first: FocusRequester, modifier: Modifier, info: PaneInfo) {
    val busy = updateBusyText(u)
    val checkedText = if (u.checkedAt > 0) {
        stringResource(
            R.string.auto_lists_checked,
            DateUtils.formatDateTime(
                LocalContext.current,
                u.checkedAt,
                DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH
            )
        )
    } else {
        null
    }
    // A check that finds an update adds the Install row above Check for
    // updates; if you're on Check, move to Install, so it's in view.
    var checkFocused by remember { mutableStateOf(false) }
    LaunchedEffect(u.available) {
        if (u.available != null && checkFocused) {
            withFrameNanos {} // the new row is composed by the next frame
            try {
                first.requestFocus()
            } catch (_: IllegalStateException) {}
        }
    }
    PaneList(modifier, stringResource(R.string.updates), info, stringResource(R.string.updates_about)) {
        if (!u.supported) {
            item { PaneText(stringResource(R.string.update_unsupported, u.current)) }
            // Entering must land somewhere: the explanation, as a status row.
            item {
                Readable(Modifier.focusRequester(first)) {
                    Text(stringResource(R.string.update_unsupported_hint), style = MaterialTheme.typography.bodyMedium)
                }
            }
            return@PaneList
        }
        val offer = u.available
        if (offer != null) {
            item(key = "install") {
                val needsPermission = !u.canInstall
                ListItem(
                    selected = false,
                    // Stays enabled while busy so D-pad focus stays on it; the actions
                    // do nothing while a check or install runs.
                    onClick = if (needsPermission) actions::allowInstalls else actions::installUpdate,
                    headlineContent = {
                        Text(
                            stringResource(
                                if (needsPermission) R.string.update_allow else R.string.update_install,
                                offer
                            )
                        )
                    },
                    supportingContent = {
                        val failed = u.installFailed && u.error != null && u.phase == UpdatePhase.IDLE
                        Text(
                            busy ?: if (failed) {
                                stringResource(R.string.update_failed, u.error.orEmpty())
                            } else if (needsPermission) {
                                stringResource(R.string.update_allow_steps)
                            } else {
                                stringResource(R.string.update_install_hint, formatBytes(u.sizeBytes))
                            },
                            color = if (failed) MaterialTheme.colorScheme.error else Color.Unspecified
                        )
                    },
                    leadingContent = { Icon(painterResource(R.drawable.ic_system_update), contentDescription = null) },
                    modifier = Modifier.focusRequester(first).info(
                        info,
                        if (needsPermission) {
                            stringResource(R.string.update_allow_info, stringResource(R.string.update_allow_cmd))
                        } else {
                            stringResource(R.string.update_install_info)
                        }
                    )
                )
            }
        }
        item(key = "check") {
            ListItem(
                selected = false,
                onClick = actions::checkForUpdates,
                headlineContent = { Text(stringResource(R.string.update_check)) },
                supportingContent = {
                    val checkError = u.error.takeUnless { u.installFailed }
                    val line = when {
                        u.phase == UpdatePhase.CHECKING -> busy
                        checkError != null -> stringResource(R.string.update_failed, checkError)
                        u.upToDate -> stringResource(R.string.update_up_to_date, u.current)
                        else -> checkedText ?: stringResource(R.string.update_version, u.current)
                    }
                    val failed = checkError != null && u.phase == UpdatePhase.IDLE
                    Text(line.orEmpty(), color = if (failed) MaterialTheme.colorScheme.error else Color.Unspecified)
                },
                modifier = (if (offer == null) Modifier.focusRequester(first) else Modifier)
                    .onFocusChanged { checkFocused = it.isFocused }
                    .info(info, stringResource(R.string.update_check_info))
            )
        }
        item(key = "daily") {
            ListItem(
                selected = false,
                onClick = actions::toggleDailyUpdates,
                headlineContent = { Text(stringResource(R.string.update_daily)) },
                supportingContent = if (u.daily && checkedText != null) ({ Text(checkedText) }) else null,
                trailingContent = { Switch(checked = u.daily, onCheckedChange = null) },
                modifier = Modifier.info(info, stringResource(R.string.update_daily_info))
            )
        }
        if (offer != null && u.notes.isNotBlank()) {
            item(key = "notes-header") { SectionHeader(stringResource(R.string.update_whats_new, offer)) }
            item(key = "notes") { ReadableText(u.notes, reference = true) }
        }
    }
}

/**
 * "Send from phone": QR code + address, or, once a config
 * arrives, the confirmation. Focus starts on "Don't import" so a stray OK
 * press can't import a config you didn't look at. Only the buttons take
 * focus; the instructions are a [ScrollingText], which becomes a focus stop
 * only if it doesn't fit (large text sizes), so it's still all reachable.
 */
@Composable
private fun PhoneScreen(phone: PhoneUi, actions: UiActions) {
    // The screensaver would stop the activity, and leaving the app closes
    // the port (MainActivity.onStop), so keep the screen on while waiting.
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    val focus = remember { FocusRequester() }
    val pending = phone.pending
    LaunchedEffect(pending, phone.ask, phone.restore, phone.working) {
        withFrameNanos {}
        try {
            focus.requestFocus()
        } catch (_: IllegalStateException) {}
    }

    Column(Modifier.fillMaxSize()) {
        Text(
            stringResource(if (phone.backup) R.string.backup_phone else R.string.phone_send),
            style = MaterialTheme.typography.headlineSmall
        )
        Spacer(Modifier.height(16.dp))
        phone.ask?.let { ask ->
            PhoneQuestion(
                lines = listOf(
                    stringResource(R.string.backup_ask_title) to true,
                    stringResource(R.string.backup_ask_code) to false,
                    ask.code to true,
                    stringResource(R.string.phone_confirm_from, ask.fromIp) to false,
                    stringResource(R.string.backup_ask_check) to false
                ),
                no = stringResource(R.string.backup_dont_allow) to { actions.answerBackup(false) },
                yes = stringResource(R.string.backup_allow) to { actions.answerBackup(true) },
                focus = focus
            )
            return@Column
        }
        phone.restore?.let { r ->
            val sum = r.summary
            PhoneQuestion(
                lines = listOf(
                    stringResource(R.string.restore_title) to true,
                    stringResource(R.string.phone_confirm_from, r.fromIp) to false,
                    stringResource(R.string.restore_made, sum.created.take(10), sum.appVersion) to false,
                    stringResource(
                        R.string.restore_countries,
                        sum.countries.entries.joinToString(", ") { (cc, n) -> "${countryName(cc)} ($n)" }
                    ) to false,
                    pluralStringResource(R.plurals.restore_apps, sum.apps, sum.apps, sum.routes) to false,
                    stringResource(R.string.restore_replaces) to false
                ),
                no = stringResource(R.string.restore_dont) to { actions.answerRestore(false) },
                yes = stringResource(R.string.restore_do) to { actions.answerRestore(true) },
                focus = focus
            )
            return@Column
        }
        if (phone.working) {
            PaneText(stringResource(R.string.backup_working))
            return@Column
        }
        if (pending != null) {
            Column(Modifier.fillMaxWidth(0.7f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                // The question's details: read, not pressed.
                ScrollingText(Modifier.weight(1f, fill = false)) {
                    PaneText(
                        stringResource(R.string.phone_confirm_title, countryName(pending.country), pending.country),
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    PaneText(stringResource(R.string.phone_confirm_from, pending.fromIp))
                    PaneText(stringResource(R.string.phone_confirm_server, pending.endpoints.joinToString(", ")))
                    PaneText(stringResource(R.string.phone_confirm_address, pending.addresses.joinToString(", ")))
                    val canSpareText = pending.spares < ConfigStore.MAX_SPARES
                    if (pending.replaces) {
                        PaneText(
                            if (canSpareText) {
                                stringResource(R.string.phone_confirm_replaces, countryName(pending.country))
                            } else {
                                pluralStringResource(
                                    R.plurals.phone_confirm_spares_full,
                                    ConfigStore.MAX_SPARES,
                                    countryName(pending.country),
                                    ConfigStore.MAX_SPARES
                                )
                            }
                        )
                    }
                    PaneText(stringResource(R.string.phone_confirm_check))
                }
                Spacer(Modifier.height(8.dp))
                val canSpare = pending.replaces && pending.spares < ConfigStore.MAX_SPARES
                ListItem(
                    selected = false,
                    onClick = { actions.answerPhoneImport(false, false) },
                    headlineContent = { Text(stringResource(R.string.phone_reject)) },
                    modifier = Modifier.focusRequester(focus)
                )
                ListItem(
                    selected = false,
                    onClick = { actions.answerPhoneImport(true, false) },
                    headlineContent = { Text(stringResource(if (pending.replaces) R.string.phone_replace else R.string.phone_accept)) }
                )
                if (canSpare) {
                    ListItem(
                        selected = false,
                        onClick = { actions.answerPhoneImport(true, true) },
                        headlineContent = { Text(stringResource(R.string.phone_add_spare)) },
                        supportingContent = {
                            Text(pluralStringResource(R.plurals.phone_spare_count, pending.spares, pending.spares))
                        }
                    )
                }
            }
            return@Column
        }
        Row(horizontalArrangement = Arrangement.spacedBy(40.dp)) {
            val qr = remember(phone.qr) { phone.qr.asImageBitmap() }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                // QR codes need a light background with a quiet zone; the bitmap includes both.
                Image(qr, contentDescription = stringResource(R.string.phone_qr_description), modifier = Modifier.size(260.dp))
                Spacer(Modifier.height(12.dp))
                Text(
                    if (phone.connectedFrom != null) {
                        stringResource(R.string.phone_connected, phone.connectedFrom)
                    } else {
                        stringResource(R.string.phone_waiting)
                    },
                    style = MaterialTheme.typography.titleSmall,
                    color = if (phone.connectedFrom != null) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.width(260.dp).semantics { liveRegion = LiveRegionMode.Polite }
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                ScrollingText(Modifier.weight(1f, fill = false)) {
                    PhoneStep(stringResource(R.string.phone_step1_title))
                    PaneText(stringResource(R.string.phone_step1))
                    // The address to type: full contrast, monospace.
                    PaneText(
                        phone.url,
                        style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    PhoneStep(stringResource(if (phone.backup) R.string.backup_step2_title else R.string.phone_step2_title))
                    if (phone.backup) {
                        PaneText(stringResource(R.string.backup_step2))
                        PaneText(stringResource(R.string.backup_encrypted))
                    } else {
                        PaneText(stringResource(R.string.phone_step2))
                        PaneText(stringResource(R.string.phone_encrypted))
                    }
                    if (phone.connectedFrom == null) PaneText(stringResource(R.string.phone_trouble))
                    phone.message?.let { PaneText(it) }
                }
                TimeLeft(phone.expiresAtMillis)
                ListItem(
                    selected = false,
                    onClick = actions::stopPhoneImport,
                    headlineContent = { Text(stringResource(R.string.phone_stop)) },
                    modifier = Modifier.focusRequester(focus)
                )
            }
        }
    }
}

/**
 * The phone session's countdown. Its own composable, so the once-a-second
 * tick redraws this row only, not the whole phone screen (Compose
 * performance: "Defer reads as long as possible").
 */
@Composable
private fun TimeLeft(expiresAtMillis: Long) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(expiresAtMillis) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1000)
        }
    }
    val left = ((expiresAtMillis - now) / 1000).coerceAtLeast(0)
    PaneText(stringResource(R.string.phone_time_left, left / 60, left % 60))
}

/**
 * A yes/no question on the phone screen: details to read (pairs of text and
 * whether it's a heading), then the buttons, with focus on [no] so a stray
 * press changes nothing.
 */
@Composable
private fun PhoneQuestion(
    lines: List<Pair<String, Boolean>>,
    no: Pair<String, () -> Unit>,
    yes: Pair<String, () -> Unit>,
    focus: FocusRequester
) {
    Column(Modifier.fillMaxWidth(0.7f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        ScrollingText(Modifier.weight(1f, fill = false)) {
            for ((text, big) in lines) {
                if (big) {
                    PaneText(text, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
                } else {
                    PaneText(text)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        ListItem(
            selected = false,
            onClick = no.second,
            headlineContent = { Text(no.first) },
            modifier = Modifier.focusRequester(focus)
        )
        ListItem(selected = false, onClick = yes.second, headlineContent = { Text(yes.first) })
    }
}

/**
 * A country's location check: where each service places the exit IP, in
 * words, with the ones that place it elsewhere or flag it as a VPN in the
 * warning colour (and said in words, not by colour alone).
 */
@Composable
private fun LocationLines(row: io.github.legogit007.tvrouter.LocationCheck.Row, focused: Boolean) {
    val style = MaterialTheme.typography.bodyMedium
    // No exit IP: the tunnel didn't answer, so the other services weren't asked.
    val failed = row.error ?: if (row.ip == null) row.seen.firstOrNull()?.error ?: "?" else null
    if (failed != null) {
        Text(stringResource(R.string.location_failed, failed), style = style, color = statusError(focused))
        return
    }
    val parts = row.seen.map { s ->
        val where = when {
            s.error != null -> stringResource(R.string.location_source_error, s.error)
            s.country != null -> countryName(s.country)
            s.name != null -> s.name
            else -> stringResource(R.string.location_unknown)
        }
        val flags = listOfNotNull(
            stringResource(R.string.location_flag_vpn).takeIf { s.vpn },
            stringResource(R.string.location_flag_proxy).takeIf { s.proxy },
            stringResource(R.string.location_flag_hosting).takeIf { s.hosting },
            s.operator
        )
        "${s.source}: $where" + if (flags.isEmpty()) "" else " (${flags.joinToString(", ")})"
    }
    Text(
        stringResource(R.string.location_seen, row.ip ?: "?", parts.joinToString(" · ")),
        style = style
    )
    val elsewhere = row.elsewhere
    if (elsewhere.isNotEmpty()) {
        Text(
            stringResource(
                R.string.location_elsewhere,
                elsewhere.joinToString(", ") { "${it.source} (${countryName(it.country!!)})" }
            ),
            style = style,
            color = statusError(focused)
        )
    } else if (row.flagged) {
        Text(stringResource(R.string.location_flagged), style = style, color = statusError(focused))
    }
}

/**
 * Your proxycheck.io key, typed with the TV's on-screen keyboard. Focus
 * starts in the field; Save checks it (letters, digits and hyphens).
 */
@Composable
private fun KeyScreen(keySet: Boolean, actions: UiActions) {
    var text by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    LaunchedEffect(Unit) {
        withFrameNanos {}
        try {
            focus.requestFocus()
        } catch (_: IllegalStateException) {}
    }
    Column(Modifier.fillMaxWidth(0.7f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.proxycheck_key), style = MaterialTheme.typography.headlineSmall)
        PaneText(stringResource(R.string.proxycheck_key_screen))
        androidx.compose.foundation.text.BasicTextField(
            value = text,
            // Only what a key can hold (ASCII letters, digits, hyphens), so Save can't fail.
            onValueChange = { v -> text = v.filter { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' }.take(64) },
            singleLine = true,
            textStyle = MaterialTheme.typography.titleMedium.copy(
                color = MaterialTheme.colorScheme.onSurface,
                fontFamily = FontFamily.Monospace
            ),
            cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.primary),
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                autoCorrectEnabled = false,
                keyboardType = androidx.compose.ui.text.input.KeyboardType.Password,
                imeAction = androidx.compose.ui.text.input.ImeAction.Done
            ),
            keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { actions.saveProxycheckKey(text) }),
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(focus)
                // A text field keeps the D-pad's Down on TV; move on to Save.
                .onPreviewKeyEvent { e ->
                    if (e.type == KeyEventType.KeyDown && e.key == Key.DirectionDown) {
                        focusManager.moveFocus(FocusDirection.Down)
                    } else {
                        false
                    }
                }
                .border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(12.dp))
                .padding(16.dp)
        )
        ListItem(
            selected = false,
            enabled = text.isNotEmpty(),
            onClick = { actions.saveProxycheckKey(text) },
            headlineContent = { Text(stringResource(R.string.proxycheck_key_save)) }
        )
        if (keySet) {
            ListItem(
                selected = false,
                onClick = { actions.saveProxycheckKey("") },
                headlineContent = { Text(stringResource(R.string.proxycheck_key_remove)) }
            )
        }
        ListItem(
            selected = false,
            onClick = { actions.editProxycheckKey(false) },
            headlineContent = { Text(stringResource(R.string.proxycheck_key_cancel)) }
        )
    }
}

/** A numbered step heading on the phone screen, in the primary colour. */
@Composable
private fun PhoneStep(text: String) {
    Box(Modifier.padding(top = 8.dp)) {
        PaneText(text, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
    }
}

/**
 * Pane title stays fixed above the list, so scrolling never hides it.
 * With [info], an info strip under the list explains the focused row, or
 * shows [about] (what the pane is for) while no row with an explanation has
 * focus (see InfoStrip).
 */
@Composable
private fun PaneList(modifier: Modifier, title: String, info: PaneInfo? = null, about: String? = null, content: LazyListScope.() -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Text(
            title,
            style = MaterialTheme.typography.titleLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(bottom = 8.dp)
        )
        val listState = rememberLazyListState()
        val focusManager = LocalFocusManager.current
        val scope = rememberCoroutineScope()
        Box(Modifier.fillMaxWidth().weight(1f)) {
            // Whether the list is longer than its space, for reference text (see Readable).
            val overflows = remember(listState) { { listState.canScrollForward || listState.canScrollBackward } }
            CompositionLocalProvider(LocalListOverflows provides overflows) {
                LazyColumn(
                    // Up on the pane's first control: nothing above takes focus
                    // (intro text, headers), and a focused row is only scrolled
                    // just into view, so text above it could stay hidden. Reached
                    // here only when no row used the key; Up moves focus as it
                    // would anyway, and where there's nowhere to go, the list
                    // scrolls back to its top instead (Navigation on TV: the D-pad
                    // must "scroll the whole list").
                    modifier.onKeyEvent { e ->
                        if (e.key != Key.DirectionUp || e.type != KeyEventType.KeyDown) return@onKeyEvent false
                        if (!focusManager.moveFocus(FocusDirection.Up) && listState.canScrollBackward) {
                            scope.launch { listState.animateScrollToItem(0) }
                        }
                        true
                    },
                    state = listState,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    contentPadding = PaddingValues(vertical = 8.dp)
                ) {
                    content()
                }
            }
            EdgeFades(listState)
        }
        if (info != null) InfoStrip(info, about)
    }
}

/**
 * The explanation for the row that has focus. Google TV's own
 * Settings explain the focused item in an info panel next to the list (seen
 * on the Google TV Streamer, Settings › Network and internet), and Android's
 * Settings guidelines keep a row to its title and status and put longer
 * explanations elsewhere ("If a setting requires a longer explanation, add a
 * description on a second screen"). One per pane, created with the pane, so
 * it starts empty on every destination change.
 */
@Stable
private class PaneInfo {
    var text by mutableStateOf<String?>(null)
}

/**
 * Shows [text] in the pane's info strip while this row has focus. Clears it
 * when the row loses focus, so a row without an explanation never shows the
 * previous row's.
 */
private fun Modifier.info(holder: PaneInfo, text: String?): Modifier = if (text == null) {
    this
} else {
    onFocusChanged {
        if (it.isFocused) {
            holder.text = text
        } else if (holder.text == text) {
            holder.text = null
        }
    }
}

/**
 * Info strip under a pane's list: ⓘ and up to four lines. Always the same
 * height, so moving focus never resizes the list (a resize would scroll it
 * under the focused row). Only this composable reads [PaneInfo.text], so a
 * focus move redraws the strip and nothing else (Compose performance: "Defer
 * reads as long as possible"). TalkBack announces a new explanation as a
 * polite live region, after the row itself (WCAG 2.2 SC 4.1.3).
 */
@Composable
private fun InfoStrip(info: PaneInfo, about: String?) {
    val cs = MaterialTheme.colorScheme
    val text = info.text ?: about
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Box(
            Modifier
                .padding(horizontal = RowText)
                .fillMaxWidth()
                .height(1.dp)
                .background(cs.borderVariant)
        )
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = RowText, end = RowText, top = 12.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                painterResource(R.drawable.ic_info),
                contentDescription = null,
                tint = if (text == null) Color.Transparent else cs.onSurfaceVariant,
                modifier = Modifier.size(24.dp)
            )
            Text(
                text.orEmpty(),
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurfaceVariant,
                minLines = 4,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** A titled paragraph (or several) for Diagnostics › How it works: the title says what it's about. */
@Composable
private fun Topic(title: String, vararg paragraphs: String) {
    Readable(reference = true) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            paragraphs.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
        }
    }
}

/** One Get started step: number and name, what to do, and a check icon when done. */
@Composable
private fun Step(title: String, detail: String, done: Boolean, onClick: () -> Unit, modifier: Modifier) {
    ListItem(
        selected = false,
        onClick = onClick,
        headlineContent = { Text(title) },
        supportingContent = { Text(detail) },
        // Done is shown by an icon plus the word "Done", not colour alone.
        trailingContent = {
            if (done) Icon(painterResource(R.drawable.ic_check), contentDescription = stringResource(R.string.step_done_description))
        },
        modifier = modifier
    )
}

/**
 * Message bar under the title. TalkBack announces it as a polite
 * live region (WCAG 2.2 SC 4.1.3 Status Messages) without moving focus to it;
 * it can be reached with Up and dismissed with OK, and clears on the next action.
 */
@Composable
private fun NoticeBar(text: String, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    Surface(
        onClick = onDismiss,
        modifier = modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(12.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = cs.secondaryContainer,
            contentColor = cs.onSecondaryContainer,
            focusedContainerColor = cs.inverseSurface,
            focusedContentColor = cs.inverseOnSurface
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.02f)
    ) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(painterResource(R.drawable.ic_info), contentDescription = null)
            Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Text(stringResource(R.string.notice_dismiss), style = MaterialTheme.typography.labelLarge)
        }
    }
}

/**
 * The allowed name that covers [name] other than [name] itself (an allowed
 * name also allows its subdomains, as in filter.List.Match), or null.
 */
internal fun allowedParent(name: String, allowed: List<String>): String? = allowed.firstOrNull { it != name && name.endsWith(".$it") }

@Composable
private fun SectionHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        // Primary, as Android's own Settings colours its category headers, so
        // groups stand apart from the rows under them (16 sp+ label, 10.9:1).
        color = MaterialTheme.colorScheme.primary,
        // 16dp: the same start as list items' text (RowText), so a group's
        // header, rows and text share one left edge (measured on the TV, 0.17.7).
        modifier = Modifier.padding(start = RowText, top = 12.dp, bottom = 4.dp)
    )
}

/**
 * Thin line that closes a group of controls: above a pane's footer text or
 * its last, separate action (Settings guidelines: dividers "cluster settings
 * in a group"; "The footer should always have a divider at the top"). Not
 * focusable. borderVariant is tv-material's outlineVariant, Material's colour
 * for decorative dividers.
 */
@Composable
private fun FooterDivider() {
    Box(
        Modifier
            .padding(horizontal = RowText, vertical = 8.dp)
            .fillMaxWidth()
            .height(1.dp)
            .background(MaterialTheme.colorScheme.borderVariant)
    )
}

/** Whether the pane list around a row is longer than its space (PaneList); read by [Readable]. */
private val LocalListOverflows = compositionLocalOf<() -> Boolean> { { true } }

/** Where tv-material ListItem puts its text: 16dp in from the row's edge (measured with uiautomator on the TV). */
private val RowText = 16.dp

/**
 * A row that can take D-pad focus without being a control. Only for two
 * things: a status row in a list (a country, a permission, a passed check),
 * the way Google TV's Settings › About lists Model and version as rows; and
 * long reference text at the end of a pane with no control after it
 * (Diagnostics › How it works, the log, how to add a country over adb),
 * which the D-pad couldn't scroll to otherwise (Navigation on TV: up and
 * down must "scroll the whole list"). [reference] text is a focus stop only
 * while its list is longer than the screen.
 * Explanations next to controls use [PaneText], which never takes focus.
 * Focus uses the same inverse highlight as tv-material list items. Not clickable.
 */
@Composable
private fun Readable(modifier: Modifier = Modifier, reference: Boolean = false, content: @Composable () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val cs = MaterialTheme.colorScheme
    // Reference text is a focus stop only while its list is longer than the
    // screen (a pane that fits shows it all without one).
    val overflows = LocalListOverflows.current
    Box(
        modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {}
            .onFocusChanged { focused = it.isFocused }
            .focusable(enabled = !reference || overflows() || LocalScreenReader.current)
            .clip(RoundedCornerShape(8.dp))
            .background(if (focused) cs.inverseSurface else Color.Transparent)
            .padding(horizontal = RowText, vertical = 6.dp)
    ) {
        CompositionLocalProvider(LocalContentColor provides if (focused) cs.inverseOnSurface else cs.onSurfaceVariant) {
            content()
        }
    }
}

/**
 * Text that explains a pane or a control: never takes focus, so the focus
 * highlight only ever sits on something you can act on (Navigation on TV:
 * "always have an item in focus that a user can take action on"; Google
 * TV's own Settings keep explanations out of the focus order too). Same
 * padding and colour as [ReadableText], so swapping one for the other
 * doesn't move anything on screen.
 */
@Composable
private fun PaneText(text: String, style: TextStyle = MaterialTheme.typography.bodyMedium, color: Color = Color.Unspecified) {
    // With a screen reader on, the text takes focus as it used to, so it's read.
    if (LocalScreenReader.current) {
        Readable { Text(text, style = style) }
        return
    }
    Text(
        text,
        style = style,
        color = color.takeOrElse { MaterialTheme.colorScheme.onSurfaceVariant },
        modifier = Modifier.fillMaxWidth().padding(horizontal = RowText, vertical = 6.dp)
    )
}

/**
 * Text that may be taller than its space (the phone screen at large text
 * sizes). It takes focus only while it actually overflows, so normally it's
 * plain text and focus stays on the controls; when it does overflow, it's one
 * focus stop whose Up/Down scroll it a third of its height at a time, and
 * Up/Down at either end move focus on as usual (Navigation on TV: the D-pad
 * must "scroll the whole list"). A focus outline marks it while focused.
 * With a screen reader on, each line inside takes focus instead ([PaneText])
 * and the column scrolls to the focused line, so it isn't a stop itself.
 */
@Composable
private fun ScrollingText(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    var focused by remember { mutableStateOf(false) }
    var height by remember { mutableIntStateOf(0) }
    val cs = MaterialTheme.colorScheme
    val screenReader = LocalScreenReader.current
    Column(
        modifier
            .fillMaxWidth()
            .onSizeChanged { height = it.height }
            .onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { e ->
                if (!focused || e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val step = height / 3f
                when {
                    e.key == Key.DirectionDown && scroll.canScrollForward -> {
                        scope.launch { scroll.animateScrollBy(step) }
                        true
                    }

                    e.key == Key.DirectionUp && scroll.canScrollBackward -> {
                        scope.launch { scroll.animateScrollBy(-step) }
                        true
                    }

                    else -> false
                }
            }
            .focusable(enabled = scroll.maxValue > 0 && !screenReader)
            .border(2.dp, if (focused) cs.border else Color.Transparent, RoundedCornerShape(12.dp))
            .verticalScroll(scroll),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        CompositionLocalProvider(LocalContentColor provides cs.onSurfaceVariant) {
            content()
        }
    }
}

@Composable
private fun ReadableText(text: String, modifier: Modifier = Modifier, mono: Boolean = false, reference: Boolean = false) {
    Readable(modifier, reference) {
        Text(
            text,
            // Monospace text uses body size too, not 12 sp small print.
            style = if (mono) {
                MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace)
            } else {
                MaterialTheme.typography.bodyMedium
            }
        )
    }
}

/**
 * Privacy check: every way a routed app could learn the TV's real
 * location outside the VPN, each with its state in words and an icon (never
 * colour alone), and the system screen where you can change it.
 */
@Composable
private fun PrivacyPane(
    state: UiState,
    stats: () -> LiveStats,
    actions: UiActions,
    first: FocusRequester,
    modifier: Modifier,
    info: PaneInfo
) {
    val p = state.privacy
    val routed = state.apps.mapNotNull { it.country }.toSet()
    // Read in the list's content, so only this list (not the pane) follows it;
    // it changes only with a config, not every tick.
    val noIpv6 by rememberLive(stats) { it.noIpv6 }
    // What the pane is for is the info strip's text until a check has focus;
    // entering lands on the first check you can act on.
    PaneList(modifier, stringResource(R.string.privacy_check), info, stringResource(R.string.privacy_intro)) {
        item { SectionHeader(stringResource(R.string.privacy_this_tv)) }
        item {
            CheckRow(
                ok = !p.locationOn,
                title = stringResource(R.string.privacy_location),
                detail = stringResource(if (p.locationOn) R.string.privacy_location_on else R.string.privacy_location_off),
                onClick = actions::openLocationSettings,
                modifier = Modifier.focusRequester(first).info(info, stringResource(R.string.privacy_location_info))
            )
        }
        item {
            val mismatch = p.tzMismatch(routed)
            CheckRow(
                ok = !mismatch,
                title = stringResource(R.string.privacy_time_zone),
                detail = stringResource(if (mismatch) R.string.privacy_tz_mismatch else R.string.privacy_tz_ok, p.timeZone),
                onClick = actions::openDateSettings,
                modifier = Modifier.info(info, stringResource(R.string.privacy_tz_info))
            )
        }
        item { PaneText(stringResource(R.string.privacy_language_tv, p.deviceLanguage)) }

        if (p.apps.isEmpty()) item { PaneText(stringResource(R.string.privacy_no_routed_apps)) }
        p.apps.forEach { a ->
            item(key = "h:" + a.pkg) { SectionHeader(stringResource(R.string.privacy_app_header, a.label, countryName(a.country))) }
            item(key = "acc:" + a.pkg) {
                val has = listOfNotNull(
                    stringResource(R.string.privacy_perm_location).takeIf { a.location },
                    stringResource(R.string.privacy_perm_nearby).takeIf { a.nearby }
                )
                CheckRow(
                    ok = has.isEmpty(),
                    title = stringResource(R.string.privacy_app_access),
                    detail = if (has.isEmpty()) {
                        stringResource(R.string.privacy_app_access_none)
                    } else {
                        stringResource(R.string.privacy_app_access_has, has.joinToString(", "))
                    },
                    onClick = { actions.openAppSettings(a.pkg) },
                    modifier = Modifier.info(info, stringResource(R.string.privacy_app_access_info))
                )
            }
            item(key = "lang:" + a.pkg) {
                // Android doesn't let one app read another app's language
                // choice, so this is a suggestion, not a pass/fail check.
                ListItem(
                    selected = false,
                    onClick = { actions.openAppLanguage(a.pkg) },
                    headlineContent = { Text(stringResource(R.string.privacy_app_language)) },
                    supportingContent = { Text(stringResource(R.string.privacy_app_language_hint, a.suggestedLanguage)) },
                    leadingContent = { Icon(painterResource(R.drawable.ic_info), contentDescription = null) },
                    modifier = Modifier.info(info, stringResource(R.string.privacy_app_language_info))
                )
            }
        }

        item { SectionHeader(stringResource(R.string.privacy_network)) }
        if (!state.routingOn) {
            item { PaneText(stringResource(R.string.privacy_network_off)) }
        } else {
            item {
                val dns by rememberLive(stats) { it.dnsLookups }
                CheckRead(stringResource(R.string.privacy_dns, dns))
            }
            item {
                val dot by rememberLive(stats) { it.dotRefused }
                CheckRead(stringResource(R.string.privacy_dot, dot))
            }
            item { CheckRead(stringResource(R.string.privacy_ipv6_lan)) }
            noIpv6.forEach { cc -> item(key = "v6:$cc") { CheckRead(stringResource(R.string.privacy_no_ipv6, countryName(cc))) } }
            item {
                val dropped by rememberLive(stats) { it.dropped }
                CheckRead(stringResource(R.string.privacy_dropped, dropped))
            }
        }
        item { SectionHeader(stringResource(R.string.privacy_strict_header)) }
        item {
            ListItem(
                selected = false,
                onClick = { actions.setStrict(!p.strict) },
                headlineContent = { Text(stringResource(R.string.privacy_strict)) },
                trailingContent = { Switch(checked = p.strict, onCheckedChange = null) },
                modifier = Modifier.info(info, stringResource(R.string.privacy_strict_info))
            )
        }
    }
}

/**
 * Permissions (transparency): everything TV Router itself may do, read from
 * Android at run time (Permissions.kt), so it always matches the installed
 * app, library-added permissions included. Status only, nothing to press:
 * readable rows like the country rows.
 *
 * Laid out like Google TV's own app permissions screen (Settings › Apps ›
 * an app › Permissions, seen on the Google TV Streamer: one line per
 * permission, its name and status): grouped Allowed / Not allowed, with a
 * second line only where there's something to do. Which feature
 * uses each one, and the exact Android name to check against
 * `adb shell dumpsys package`, are in the info strip while the row has focus.
 */
@Composable
private fun PermissionsPane(state: UiState, first: FocusRequester, modifier: Modifier, info: PaneInfo) {
    val pkg = LocalContext.current.packageName
    val (asks, install) = state.permissions.partition { it.asksUser || !it.onThisAndroid }
    // Granted by you in a system dialog or over adb, then those Android asks
    // about, then those allowed at install: the order of the earlier groups.
    val rows = buildList {
        add(
            PermEntry(
                "vpn",
                stringResource(R.string.perm_vpn),
                state.vpnAllowed,
                if (state.vpnAllowed) null else stringResource(R.string.perm_vpn_not_yet),
                stringResource(R.string.perm_vpn_why)
            )
        )
        add(
            PermEntry(
                "notification-access",
                stringResource(R.string.perm_notification_access),
                state.adJumpAccess,
                if (state.adJumpAccess) null else stringResource(R.string.perm_notification_access_ask),
                stringResource(R.string.perm_notification_access_why)
            )
        )
        (asks + install).forEach { add(permEntry(it, pkg)) }
    }
    val (allowed, notAllowed) = rows.partition { it.allowed }
    // Entering lands on the first row shown, whichever group it's in.
    val firstKey = (allowed + notAllowed).first().key
    PaneList(modifier, stringResource(R.string.permissions), info, stringResource(R.string.permissions_intro)) {
        if (allowed.isNotEmpty()) {
            item { SectionHeader(stringResource(R.string.perm_allowed)) }
            items(allowed, key = { "p:" + it.key }) { PermissionRow(it, info, it.key == firstKey, first) }
        }
        if (notAllowed.isNotEmpty()) {
            item { SectionHeader(stringResource(R.string.perm_not_allowed)) }
            items(notAllowed, key = { "p:" + it.key }) { PermissionRow(it, info, it.key == firstKey, first) }
        }
    }
}

/** One row of the Permissions pane: [status] only when there's something to know or do. */
private class PermEntry(val key: String, val title: String, val allowed: Boolean, val status: String?, val info: String)

@Composable
private fun permEntry(p: UiPermission, pkg: String): PermEntry {
    val (title, why) = when (p.name) {
        "android.permission.INTERNET" -> R.string.perm_internet to R.string.perm_internet_why
        "android.permission.ACCESS_NETWORK_STATE" -> R.string.perm_network_state to R.string.perm_network_state_why
        "android.permission.FOREGROUND_SERVICE" -> R.string.perm_fgs to R.string.perm_fgs_why
        "android.permission.FOREGROUND_SERVICE_SYSTEM_EXEMPTED" -> R.string.perm_fgs_exempt to R.string.perm_fgs_exempt_why
        "android.permission.RECEIVE_BOOT_COMPLETED" -> R.string.perm_boot to R.string.perm_boot_why
        "android.permission.ACCESS_LOCAL_NETWORK" -> R.string.perm_local_network to R.string.perm_local_network_why
        "android.permission.POST_NOTIFICATIONS" -> R.string.perm_notifications to R.string.perm_notifications_why
        "android.permission.REQUEST_INSTALL_PACKAGES" -> R.string.perm_install to R.string.perm_install_why
        "android.permission.UPDATE_PACKAGES_WITHOUT_USER_ACTION" -> R.string.perm_update_quietly to R.string.perm_update_quietly_why
        "$pkg.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION" -> R.string.perm_androidx to R.string.perm_androidx_why
        else -> null to R.string.perm_unknown_why
    }
    val status = when {
        !p.onThisAndroid -> stringResource(R.string.perm_not_on_android)

        p.granted -> null

        // Requested only when you open Send from phone (MainActivity.startPhone).
        p.name == "android.permission.ACCESS_LOCAL_NETWORK" -> stringResource(R.string.perm_local_network_ask)

        // Asked once (MainActivity.askNotificationsOnce).
        p.name == "android.permission.POST_NOTIFICATIONS" -> stringResource(R.string.perm_notifications_off)

        // Allowed in Settings (Updates › Allow installs).
        p.name == "android.permission.REQUEST_INSTALL_PACKAGES" -> stringResource(R.string.perm_install_ask)

        else -> null
    }
    // The exact Android name goes on its own line after the reason, unless
    // the title already is that name (a permission TV Router doesn't know).
    val reason = stringResource(why)
    return PermEntry(
        p.name,
        title?.let { stringResource(it) } ?: p.name,
        p.granted && p.onThisAndroid,
        status,
        if (title != null) reason + "\n" + p.name else reason
    )
}

@Composable
private fun PermissionRow(e: PermEntry, info: PaneInfo, isFirst: Boolean, first: FocusRequester) {
    Readable((if (isFirst) Modifier.focusRequester(first) else Modifier).info(info, e.info)) {
        Column {
            Text(e.title, style = MaterialTheme.typography.titleMedium)
            if (e.status != null) Text(e.status, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** Adding a country over adb: the Countries empty state, and Diagnostics › How it works. */
private fun LazyListScope.addCountryHowTo() {
    item {
        Readable(reference = true) {
            Column {
                Text(stringResource(R.string.countries_howto_title), style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text(stringResource(R.string.countries_howto), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
    item { ReadableText(stringResource(R.string.countries_howto_cmd, importAuthority()), mono = true, reference = true) }
    item { ReadableText(stringResource(R.string.countries_howto_after), reference = true) }
}

/** A check you can act on: icon + "OK"/"Check" in words, opens the system screen. */
@Composable
private fun CheckRow(ok: Boolean, title: String, detail: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    ListItem(
        selected = false,
        onClick = onClick,
        modifier = modifier,
        headlineContent = { Text(title) },
        supportingContent = { Text(detail) },
        leadingContent = {
            Icon(
                painterResource(if (ok) R.drawable.ic_check else R.drawable.ic_warning),
                contentDescription = stringResource(if (ok) R.string.privacy_ok else R.string.privacy_check_needed)
            )
        }
    )
}

/**
 * A passing check with nothing to change: readable text with a check icon.
 * Icon in a 32dp slot and 8dp before the text, so icon and text line up with
 * CheckRow's ListItem above them (measured on the TV, 0.17.7).
 */
@Composable
private fun CheckRead(text: String) {
    Readable {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_check), contentDescription = stringResource(R.string.privacy_ok))
            }
            Text(text, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/**
 * "Find new trackers" (Diagnostics, 0.17.8; it was on the Routing pane). Its
 * list is read over adb, so it sits with the other tools. Unavailable while
 * blocking is off, and then says so (Android Settings guidelines: "a brief
 * explanation of why the dependent setting is unavailable").
 */
@Composable
private fun FinderRow(state: UiState, stats: () -> LiveStats, actions: UiActions, info: PaneInfo) {
    val found by rememberLive(stats) { it.finderCount }
    val status = when {
        !state.blockingOn -> stringResource(R.string.finder_needs_blocking)
        !state.finderOn -> null
        !state.routingOn -> stringResource(R.string.finder_idle)
        else -> pluralStringResource(R.plurals.finder_on, found.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), found)
    }
    ListItem(
        selected = false,
        enabled = state.blockingOn,
        onClick = actions::toggleFinder,
        headlineContent = { Text(stringResource(R.string.finder)) },
        supportingContent = status?.let { { Text(it) } },
        trailingContent = { Switch(checked = state.finderOn && state.blockingOn, onCheckedChange = null) },
        modifier = Modifier.info(
            info,
            stringResource(R.string.finder_explainer, stringResource(R.string.finder_read_cmd, importAuthority()))
        )
    )
}

@Composable
private fun AppIcon(bitmap: Bitmap) {
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    Image(image, contentDescription = null, modifier = Modifier.size(40.dp).clip(RoundedCornerShape(8.dp)))
}

/** M3 motion token "emphasized decelerate": entering elements (m3.material.io, Easing and duration). */
private val EmphasizedDecelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)

/**
 * Status colour for supporting text and icons. Only while the row isn't
 * focused: a focused row is near-white (inverseSurface), where these tones
 * would lose contrast, so it keeps the row's own content colour (10.2:1).
 */
@Composable
private fun statusError(focused: Boolean): Color = if (focused) LocalContentColor.current else MaterialTheme.colorScheme.error

@Composable
private fun statusOk(focused: Boolean): Color = if (focused) LocalContentColor.current else MaterialTheme.colorScheme.tertiary

/**
 * Header status (glanceable from the sofa): routing state in words with a
 * coloured dot or warning icon. Green container when on, red when an app is
 * blocked, neutral when off or changing. Status only, not focusable: the
 * Routing row is the control (Lists guide: no buttons inside rows; Buttons:
 * one primary action). Text contrast: on/blocked/changing ≥ 7.2:1, off
 * (onSurfaceVariant on surfaceVariant) 5.5:1; all above WCAG's 4.5:1.
 */
@Composable
private fun StatusPill(state: UiState) {
    val cs = MaterialTheme.colorScheme
    val blocked = if (state.routingOn) state.apps.count { it.country != null && (it.blocked || it.blockedPrivacy) } else 0
    val (container, content, text) = when {
        state.phase == RoutingPhase.STARTING -> Triple(
            cs.secondaryContainer,
            cs.onSecondaryContainer,
            stringResource(R.string.routing_starting)
        )

        state.phase == RoutingPhase.UPDATING -> Triple(
            cs.secondaryContainer,
            cs.onSecondaryContainer,
            stringResource(R.string.routing_reconnecting)
        )

        state.routingOn && blocked > 0 -> Triple(
            cs.errorContainer,
            cs.onErrorContainer,
            pluralStringResource(R.plurals.status_blocked, blocked, blocked)
        )

        state.routingOn -> Triple(cs.tertiaryContainer, cs.onTertiaryContainer, stringResource(R.string.status_on))

        else -> Triple(cs.surfaceVariant, cs.onSurfaceVariant, stringResource(R.string.status_off))
    }
    // Laid out before the state loads too, only invisible and silent: if the
    // pill appeared at load, the header would grow 4dp and the list shrink,
    // and Compose would scroll to keep the then-focused row in view just as
    // initial focus moves: the list jumped 282px on every launch (logged on
    // the TV; 0.14.1).
    Row(
        Modifier
            .then(if (state.loaded) Modifier else Modifier.alpha(0f).clearAndSetSemantics {})
            .clip(CircleShape)
            .background(container)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (state.routingOn && blocked > 0) {
            Icon(painterResource(R.drawable.ic_warning), contentDescription = null, tint = content, modifier = Modifier.size(20.dp))
        } else {
            Box(
                Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(if (state.routingOn && state.phase == RoutingPhase.ON) cs.tertiary else content)
            )
        }
        Text(text, style = MaterialTheme.typography.labelLarge, color = content)
    }
}

/**
 * Soft edges on a scrolling list: a 24dp fade into the background where more
 * rows are hidden, instead of a hard cut through a row. Shown only on a side
 * that can still scroll, so it also says "there's more". Drawn as a background
 * overlay, not a mask, so focused rows that grow past the list's sides aren't
 * clipped (Layouts: allow for "the size increase of focused states").
 */
@Composable
private fun BoxScope.EdgeFades(listState: LazyListState) {
    val bg = MaterialTheme.colorScheme.background
    val topBrush = remember(bg) { Brush.verticalGradient(listOf(bg, bg.copy(alpha = 0f))) }
    val bottomBrush = remember(bg) { Brush.verticalGradient(listOf(bg.copy(alpha = 0f), bg)) }
    // Strength is read inside graphicsLayer, so scrolling only redraws the two
    // strips; nothing recomposes per frame (A/B-measured on the TV, 0.14.0).
    Box(
        Modifier
            .align(Alignment.TopCenter)
            .fillMaxWidth()
            .height(EdgeFade)
            .graphicsLayer { alpha = listState.hiddenAtTop(EdgeFade.toPx()) }
            .background(topBrush)
    )
    Box(
        Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .height(EdgeFade)
            .graphicsLayer { alpha = listState.hiddenAtBottom(EdgeFade.toPx()) }
            .background(bottomBrush)
    )
}

private val EdgeFade = 24.dp

/**
 * 0–1: how much of a row is hidden past the top edge, relative to the fade
 * height, so a row cut by a few pixels isn't dimmed as if disabled (seen on the TV).
 */
private fun LazyListState.hiddenAtTop(fadePx: Float): Float {
    val info = layoutInfo
    val first = info.visibleItemsInfo.firstOrNull() ?: return 0f
    if (first.index > 0) return 1f
    return ((info.viewportStartOffset + info.beforeContentPadding - first.offset) / fadePx).coerceIn(0f, 1f)
}

private fun LazyListState.hiddenAtBottom(fadePx: Float): Float {
    val info = layoutInfo
    val last = info.visibleItemsInfo.lastOrNull() ?: return 0f
    if (last.index < info.totalItemsCount - 1) return 1f
    return ((last.offset + last.size - (info.viewportEndOffset - info.afterContentPadding)) / fadePx).coerceIn(0f, 1f)
}

/**
 * The import provider's authority as the manifest builds it (`${applicationId}.import`), so the
 * commands shown on screen address this copy of the app, including the separate test copy.
 */
@Composable
private fun importAuthority(): String = LocalContext.current.packageName + ".import"
