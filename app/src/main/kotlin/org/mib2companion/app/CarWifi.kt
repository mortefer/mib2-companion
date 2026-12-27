package org.mib2companion.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The car's Wi-Fi, joined for this app only: Android asks the owner in a window
 * of its own, and gives the network back at [release] or when the app ends.
 * From Android 10 on; older ones have no such window, and [join] says false.
 */
class CarWifi(context: Context) {
    private val cm = context.getSystemService(ConnectivityManager::class.java)
    private var callback: ConnectivityManager.NetworkCallback? = null
    @Volatile private var asked: Pair<String, String>? = null

    /** Null when it was not joined this way, or is lost. */
    @Volatile var network: Network? = null
        private set

    /** Joined this way, also when it is lost since: [again] can bring it back. */
    val joined get() = asked != null

    enum class Answer { ON, NOT_THERE, REFUSED }

    @Volatile private var waiting: CountDownLatch? = null

    /** Ends a wait at once: the owner wants something else. */
    fun stopWaiting() { waiting?.countDown() }

    /** Waits for the owner's answer and for the network. */
    fun join(name: String, password: String) = ask(name, password, LONG_MS) { true } == Answer.ON

    /**
     * Joins again after a loss, as when the unit restarts: Android does not do
     * that by itself for a Wi-Fi without internet. Mostly without its window, as
     * the owner agreed before; [windowOpen] gives them the time if it does come.
     */
    @Synchronized fun again(windowOpen: () -> Boolean): Answer {
        val (name, password) = asked ?: return Answer.ON
        if (network != null) return Answer.ON
        val a = ask(name, password, SHORT_MS, windowOpen)
        if (a == Answer.NOT_THERE) asked = name to password
        return a
    }

    @Synchronized private fun ask(name: String, password: String, waitMs: Long, longer: () -> Boolean): Answer {
        release()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return Answer.REFUSED
        val wifi = WifiNetworkSpecifier.Builder().setSsid(name).apply { if (password.isNotEmpty()) setWpa2Passphrase(password) }.build()
        val request = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).setNetworkSpecifier(wifi).build()
        val answer = CountDownLatch(1)
        var refused = false
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(n: Network) { if (callback === this) network = n; answer.countDown() }
            override fun onLost(n: Network) { if (network == n) network = null }
            override fun onUnavailable() { refused = true; answer.countDown() }
        }
        waiting = answer
        callback = cb
        cm.requestNetwork(request, cb, LONG_MS.toInt())
        if (!answer.await(waitMs, TimeUnit.MILLISECONDS) && longer()) answer.await(LONG_MS, TimeUnit.MILLISECONDS)
        waiting = null
        if (network == null) release() else asked = name to password
        return if (network != null) Answer.ON else if (refused) Answer.REFUSED else Answer.NOT_THERE
    }

    @Synchronized fun release() {
        asked = null
        network = null
        callback?.let { cb -> callback = null; try { cm.unregisterNetworkCallback(cb) } catch (_: IllegalArgumentException) {} }
    }

    private companion object { const val LONG_MS = 60_000L; const val SHORT_MS = 20_000L }
}
