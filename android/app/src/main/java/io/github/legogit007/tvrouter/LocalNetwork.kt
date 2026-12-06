package io.github.legogit007.tvrouter

import android.content.Context
import android.net.IpPrefix
import android.net.LinkProperties
import android.net.VpnService
import android.os.Build
import androidx.annotation.RequiresApi
import java.io.File
import java.net.Inet4Address
import java.net.InetAddress

/**
 * "Local network access": lets routed apps reach the home network (casting,
 * DIAL/SSDP and mDNS discovery, LAN speakers) instead of sending that
 * traffic into the VPN, where the router drops it.
 *
 * VpnService.Builder.excludeRoute(IpPrefix) is API 33 ("Added in API level
 * 33"), and when routes overlap "route with the longest prefix takes
 * precedence" (VpnService.Builder reference). So the home subnet, link-local
 * and multicast are excluded, and these are put back inside the VPN as
 * single-address routes, which win over the excluded subnet:
 *  - the home network's DNS servers and gateways, so a routed app that
 *    asks the router's DNS directly is still filtered and sent through its
 *    country (no DNS leak to the home ISP);
 *  - TV Router's own VPN addresses, in case the home subnet overlaps them.
 *
 * Fail-safe: if any of those put-back routes can't be added, nothing is
 * excluded (all traffic stays in the VPN, as with the switch off).
 *
 * Off by default: excluded traffic leaves through the home network, so a
 * routed app could reach a LAN host that is not listed as a DNS server or
 * gateway (for example a hard-coded LAN resolver). That is the trade-off
 * the user opts into.
 */
object LocalNetwork {

    private fun flag(ctx: Context) = File(ctx.filesDir, "local_devices")

    /** True when the Android version supports it (excludeRoute, API 33). */
    val supported: Boolean get() = Build.VERSION.SDK_INT >= 33

    fun enabled(ctx: Context): Boolean = supported && flag(ctx).isFile

    fun setEnabled(ctx: Context, on: Boolean) {
        if (on) flag(ctx).writeText("1") else flag(ctx).delete()
    }

    /** Ranges that are local by definition, not tied to the current network. */
    private val ALWAYS_LOCAL = listOf(
        "169.254.0.0" to 16, // IPv4 link-local (RFC 3927)
        "224.0.0.0" to 4, // IPv4 multicast: SSDP 239.255.255.250, mDNS 224.0.0.251
        "255.255.255.255" to 32, // limited broadcast
        "fe80::" to 10, // IPv6 link-local
        "ff00::" to 8 // IPv6 multicast: mDNS ff02::fb, SSDP ff02::c
    )

    /** What [apply] did, for the log; never contains anything secret. */
    data class Result(val excluded: List<String>, val pinned: List<String>)

    /**
     * Adds the exclusions and put-back routes to [builder] for the home
     * network described by [lp]. Returns null (and adds nothing) when
     * [lp] is missing or a put-back route fails.
     */
    @RequiresApi(33)
    fun apply(builder: VpnService.Builder, lp: LinkProperties?, ownAddresses: List<String>): Result? {
        if (lp == null) return null
        val exclude = LinkedHashSet<IpPrefix>()
        for ((addr, len) in ALWAYS_LOCAL) exclude += IpPrefix(InetAddress.getByName(addr), len)
        for (la in lp.linkAddresses) {
            val a = la.address
            // Only private/ULA home subnets; a public IPv6 /64 on the LAN
            // also carries internet traffic and must stay in the VPN.
            if (a.isSiteLocalAddress || isUla(a)) exclude += IpPrefix(a, la.prefixLength)
        }

        val pin = LinkedHashSet<IpPrefix>()
        for (dns in lp.dnsServers) pin += single(dns)
        for (route in lp.routes) {
            val gw = route.gateway ?: continue
            if (!gw.isAnyLocalAddress) pin += single(gw)
        }
        for (own in ownAddresses) pin += single(InetAddress.getByName(own))

        // Put-back routes first: if one fails, nothing has been excluded yet.
        try {
            for (p in pin) builder.addRoute(p)
        } catch (_: Exception) {
            return null
        }
        val excluded = mutableListOf<String>()
        for (p in exclude) {
            try {
                builder.excludeRoute(p)
                excluded += p.toString()
            } catch (_: Exception) {
                // An exclusion that fails only keeps that range in the VPN.
            }
        }
        return Result(excluded, pin.map { it.toString() })
    }

    @RequiresApi(33)
    private fun single(a: InetAddress) = IpPrefix(a, if (a is Inet4Address) 32 else 128)

    /** fc00::/7, IPv6 unique local addresses (RFC 4193). */
    private fun isUla(a: InetAddress): Boolean {
        val b = a.address
        return b.size == 16 && (b[0].toInt() and 0xfe) == 0xfc
    }
}
