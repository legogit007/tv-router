package io.github.legogit007.tvrouter

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.PermissionInfo
import android.net.VpnService

/**
 * What TV Router itself is allowed to do, for the Permissions pane. Read from
 * Android at run time, not typed in by hand, so the list always matches the
 * installed app, including permissions added by libraries at build time
 * (androidx.core adds DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION; see the
 * manifest merger report).
 *
 * Sources (checked 2026-11-22):
 * - PackageInfo.requestedPermissions / REQUESTED_PERMISSION_GRANTED: what
 *   the app asks for and whether it holds it.
 * - PermissionInfo.getProtection (API 28): PROTECTION_DANGEROUS means
 *   Android asks the user; normal and signature are granted at install.
 * - getPermissionInfo throws NameNotFoundException when this Android
 *   version doesn't define the permission (ACCESS_LOCAL_NETWORK is
 *   "Added in API level 37").
 * - VpnService.prepare: "returns null if the VPN application is already
 *   prepared or if the user has previously consented".
 */
object Permissions {

    /** One permission from the manifest, as Android sees it on this TV. */
    data class Declared(
        val name: String,
        val granted: Boolean,
        /** Android asks the user for it (protection level dangerous). */
        val asksUser: Boolean,
        /** False when this Android version doesn't have the permission. */
        val onThisAndroid: Boolean
    )

    fun declared(ctx: Context): List<Declared> {
        val pm = ctx.packageManager
        val info: PackageInfo = try {
            pm.getPackageInfo(ctx.packageName, PackageManager.GET_PERMISSIONS)
        } catch (_: Exception) {
            return emptyList()
        }
        val names = info.requestedPermissions ?: return emptyList()
        val flags = info.requestedPermissionsFlags ?: IntArray(0)
        return names.mapIndexed { i, name ->
            val pi: PermissionInfo? = try {
                pm.getPermissionInfo(name, 0)
            } catch (_: PackageManager.NameNotFoundException) {
                null
            }
            Declared(
                name = name,
                // Install unknown apps is allowed in Settings, as an app op:
                // canRequestPackageInstalls (API 26) gives the answer.
                granted = if (name == "android.permission.REQUEST_INSTALL_PACKAGES") {
                    Updater.canInstall(ctx)
                } else {
                    flags.getOrElse(i) { 0 } and PackageInfo.REQUESTED_PERMISSION_GRANTED != 0
                },
                asksUser = pi?.protection == PermissionInfo.PROTECTION_DANGEROUS,
                onThisAndroid = pi != null
            )
        }
    }

    /** The user has accepted Android's VPN request for TV Router. */
    fun vpnAllowed(ctx: Context): Boolean = try {
        VpnService.prepare(ctx) == null
    } catch (_: Exception) {
        false
    }
}
