package io.github.legogit007.tvrouter

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import java.net.Inet4Address
import org.json.JSONObject
import phonesend.Events
import phonesend.Phonesend
import phonesend.Receiver

/** A config the phone sent, waiting for Import / Don't import on the TV. Held in memory only. */
class PendingConfig(
    val country: String,
    val endpoints: List<String>,
    val addresses: List<String>,
    val fromIp: String,
    val replaces: Boolean,
    /** Spares the country already has (ConfigStore.spareCount). */
    val spares: Int,
    /** Plaintext config. Never logged or shown; cleared from state after the decision. */
    val text: String
)

/**
 * "Send from phone" session (docs/send-from-phone.md). Wraps the Go http receiver
 * and holds at most one pending config. Callbacks arrive on Go threads; the
 * owner posts them to the main thread.
 */
class PhoneImport(
    private val context: Context,
    private val onPending: (PendingConfig) -> Unit,
    private val onOpened: (String) -> Unit,
    private val onStopped: (String) -> Unit,
    private val log: (String) -> Unit
) {
    companion object {
        /** Long enough to find the file on the phone and send it. */
        const val SESSION_SECONDS = 10 * 60

        /**
         * The TV's private IPv4 address on its current home network. Uses the
         * active network only if it's Wi-Fi or Ethernet and not a VPN (this
         * app is never routed through its own VPN, so activeNetwork is the
         * underlying network). Returns null if there's no private address;
         * the Go side refuses non-private addresses again.
         */
        fun lanIPv4(context: Context): String? {
            val cm = context.getSystemService(ConnectivityManager::class.java)
            val net = cm.activeNetwork ?: return null
            val caps = cm.getNetworkCapabilities(net) ?: return null
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return null
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                !caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
            ) {
                return null
            }
            return cm.getLinkProperties(net)?.linkAddresses
                ?.map { it.address }
                ?.firstOrNull { it is Inet4Address && it.isSiteLocalAddress }
                ?.hostAddress
        }

        /** Black-on-white QR code (quiet zone included), error correction M. */
        fun qrBitmap(text: String, sizePx: Int): Bitmap {
            val m = QRCodeWriter().encode(
                text,
                BarcodeFormat.QR_CODE,
                sizePx,
                sizePx,
                mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.MARGIN to 4)
            )
            val px = IntArray(m.width * m.height) { i -> if (m.get(i % m.width, i / m.width)) Color.BLACK else Color.WHITE }
            return Bitmap.createBitmap(px, m.width, m.height, Bitmap.Config.ARGB_8888)
        }
    }

    /** [url] is what the QR code holds, with the session key after "#k="; [address] is the part to type. */
    class Session(val url: String) {
        val address: String get() = url.substringBefore('#')
    }

    @Volatile private var pending: PendingConfig? = null
    private val receiver: Receiver = Phonesend.newReceiver(object : Events {
        // Go threads. gobind: an exception crossing the boundary ends the process.
        override fun offer(country: String, summaryJSON: String, confText: String, fromIP: String): Boolean = try {
            synchronized(this@PhoneImport) {
                if (pending != null) return@synchronized false
                val s = JSONObject(summaryJSON)
                fun list(k: String) = s.optJSONArray(k)?.let { a -> List(a.length()) { a.getString(it) } }.orEmpty()
                val cc = ConfigStore.checkCountry(country)
                val store = ConfigStore(context)
                val replaces = cc in store.countries()
                val p = PendingConfig(
                    cc,
                    list("endpoints"),
                    list("addresses"),
                    fromIP,
                    replaces = replaces,
                    spares = if (replaces) store.spareCount(cc) else 0,
                    text = confText
                )
                pending = p
                onPending(p)
                true
            }
        } catch (_: Throwable) {
            false
        }

        override fun opened(fromIP: String) {
            try {
                onOpened(fromIP)
            } catch (_: Throwable) {}
        }

        // Codes only, no keys: lets the phone page say which file replaces one.
        override fun countries(): String = try {
            ConfigStore(context).countries().joinToString(",")
        } catch (_: Throwable) {
            ""
        }

        // this@PhoneImport.log: a plain log(line) here would call this
        // method itself (endless recursion, swallowed by the catch), and every
        // phone-send log line would be silently dropped.
        override fun log(line: String) {
            try {
                this@PhoneImport.log(line)
            } catch (_: Throwable) {}
        }
        override fun stopped(reason: String) {
            try {
                onStopped(reason)
            } catch (_: Throwable) {}
        }
    })

    /** Starts listening; throws with a user-readable message on failure. */
    fun start(lanIp: String): Session {
        val info = JSONObject(receiver.start(lanIp, SESSION_SECONDS.toLong()))
        return Session(info.getString("url"))
    }

    fun stop() = receiver.stop()

    /**
     * Clears the pending config so the phone may send the next one, and
     * tells the phone the outcome ([Phonesend.StateImported],
     * [Phonesend.StateDeclined] or [Phonesend.StateFailed]); [message] is
     * shown on the phone, so it never contains config text.
     */
    fun resolve(outcome: String, message: String = "") {
        synchronized(this) { pending = null }
        try {
            receiver.answer(outcome, message)
        } catch (_: Throwable) {}
    }
}
