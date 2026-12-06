package io.github.legogit007.tvrouter

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.IBinder

/**
 * Restarts routing within about a second when TV Router's main process dies
 * while routing runs, so routed apps don't fall back to the normal
 * connection (ads, trackers and the real location) until the watchdog.
 *
 * Why it's needed (tested on the TV, Android 14): after a crash
 * Android restarted the app's other services but never RouterVpnService,
 * although it returns START_STICKY. AOSP android17-release explains it:
 * Vpn.interfaceRemoved unbinds the dead VPN service; the unbind fails
 * ("Exception when unbinding service"), ActiveServices.serviceProcessGoneLocked
 * then runs serviceDoneExecutingLocked(finishing = true), which detaches the
 * service from its process, so killServicesLocked never sees it and never
 * schedules its restart. Always-on VPN doesn't cover it either:
 * VpnManagerService starts the always-on app only on user unlock, package
 * replaced and when Always-on is set.
 *
 * How: this service runs in its own process (":guard") and is bound by
 * RouterVpnService while routing runs. When the main process dies, Android
 * removes that process's connections (killServicesLocked: "Clean up any
 * connections this application has to other services") and calls onUnbind
 * here. A clean stop deletes the live marker before unbinding, so only a
 * death restarts routing. The background start is allowed because the app
 * holds the VPN app-op (ActiveServices: REASON_OP_ACTIVATE_VPN).
 */
class GuardService : Service() {
    override fun onBind(intent: Intent?): IBinder = Binder()

    override fun onUnbind(intent: Intent?): Boolean {
        if (AutoStart.isLive(this)) AutoStart.restartAfterDeath(this)
        return false
    }
}
