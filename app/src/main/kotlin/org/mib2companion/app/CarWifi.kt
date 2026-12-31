package org.mib2companion.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build

/**
 * The car's Wi-Fi, joined for this app only: Android asks the owner in a window
 * of its own the first time, and gives the network back at [release] or when the
 * app ends. From Android 10 on; older ones have no such window, and [join] fails.
 *
 * One request at a time, and it is left alone while Android works on it: a new
 * one starts its scans and tries from the beginning. Android ends a request
 * with the same "unavailable" for everything: the owner's no, a Wi-Fi not seen
 * for about 40 seconds, a failed connection. Only with its window open can it
 * be the owner's no; after the others the app may ask again.
 */
class CarWifi(context: Context, private val log: (String) -> Unit = {}) {
    enum class Answer { ON, WAITING, FAILED, REFUSED }

    private val cm = context.getSystemService(ConnectivityManager::class.java)
    private val lock = Object()

    /** Name and password of the Wi-Fi to be on; kept when it is lost. */
    private var wanted: Pair<String, String>? = null
    private var request: Request? = null
    private var refused = false
    private var endedAt = now() - SETTLE_MS
    private var ended = 0
    /** Ended within seconds, one after the other, as with the phone's Wi-Fi off. */
    private var atOnce = 0

    /** Null when it was not joined this way, or is lost. */
    @Volatile var network: Network? = null
        private set

    /** To be joined this way, and it is not there now. */
    val gone get() = synchronized(lock) { wanted != null && network == null }

    private inner class Request : ConnectivityManager.NetworkCallback() {
        val since = now()
        /** Something was over the app meanwhile: Android's window, perhaps. */
        var covered = false

        override fun onAvailable(n: Network) = mine {
            network = n
            atOnce = 0
            log("On the car's Wi-Fi after ${took()} s.")
        }

        // Let go at once: Android then starts from nothing when the car is back.
        override fun onLost(n: Network) = mine {
            if (network != n) return@mine
            log("The car's Wi-Fi is lost.")
            end()
        }

        override fun onBlockedStatusChanged(n: Network, blocked: Boolean) = mine { if (blocked) log("Android keeps this app off the car's Wi-Fi: a VPN or a battery saver?") }

        override fun onUnavailable() = mine {
            refused = covered && took() < WAIT_MS / 1000 - 2
            atOnce = if (took() < 3) atOnce + 1 else 0
            log("Android ended the request after ${took()} s" + if (refused) ", with its window open." else ".")
            end()
        }

        private fun took() = (now() - since) / 1000

        /** Android may still have something to say about a request that is over. */
        private fun mine(what: () -> Unit) = synchronized(lock) { if (request === this) { what(); lock.notifyAll() } }
    }

    /** One look, without waiting: asks Android when nothing is asked yet. */
    fun ask(): Answer = synchronized(lock) {
        val (name, password) = wanted ?: return Answer.FAILED
        when {
            network != null -> Answer.ON
            request != null -> Answer.WAITING
            refused -> Answer.REFUSED
            Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || atOnce >= 3 -> Answer.FAILED
            now() - endedAt < SETTLE_MS -> Answer.WAITING
            else -> {
                val wifi = WifiNetworkSpecifier.Builder().setSsid(name).apply { if (password.isNotEmpty()) setWpa2Passphrase(password) }.build()
                val r = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).setNetworkSpecifier(wifi).build()
                log("Asked Android for the car's Wi-Fi.")
                request = Request().also { cm.requestNetwork(r, it, WAIT_MS) }
                Answer.WAITING
            }
        }
    }

    /**
     * Joins it, and waits for that. A request that is under way for the same
     * Wi-Fi goes on; [known]: a car was on it before, so a Wi-Fi that is not
     * seen yet is waited for.
     */
    fun join(name: String, password: String, known: Boolean): Answer {
        synchronized(lock) {
            if (wanted != name to password || network != null) release()
            wanted = name to password
            refused = false
            atOnce = 0
            val before = ended // for a new one, one answer is enough: the name or the password may be wrong
            return waitFor(WAIT_MS.toLong()) { !known && ended > before }
        }
    }

    /** Waits until it is there, or [over] says there is no point. */
    fun waitFor(ms: Long, over: () -> Boolean = { false }): Answer {
        val end = now() + ms
        while (true) synchronized(lock) {
            if (network == null && over()) return if (refused) Answer.REFUSED else Answer.FAILED
            val a = ask()
            val left = end - now()
            if (a != Answer.WAITING || left <= 0) return a
            lock.wait(left.coerceAtMost(500))
        }
    }

    /** Something is over the app, but the app is not left: Android's window, perhaps. */
    fun covered(on: Boolean) = synchronized(lock) { request?.covered = on }

    /** Another try after three that ended at once. */
    fun fresh() = synchronized(lock) { atOnce = 0 }

    /** Starts anew: for a network that is there in name only. */
    fun drop() = synchronized(lock) { if (request != null) log("Let go of the car's Wi-Fi."); end() }

    /** Lets go of it, and does not want it back. */
    fun release() = synchronized(lock) { wanted = null; refused = false; drop(); lock.notifyAll() }

    private fun now() = System.nanoTime() / 1_000_000

    private fun end() {
        network = null
        val r = request ?: return
        request = null
        ended++
        endedAt = now()
        try { cm.unregisterNetworkCallback(r) } catch (_: IllegalArgumentException) {} // Android did it already
    }

    companion object {
        /** How long one request may take: a little more than Android's own scans and tries. */
        private const val WAIT_MS = 60_000
        /** Between two requests, for Android to take the first one down. */
        const val SETTLE_MS = 1_500L
    }
}
