package org.mib2companion.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import org.mib2companion.core.Car
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.Socket
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/** Where the car is, and how to open a connection to it. */
class Place(val host: String, private val network: () -> Network?) {
    /**
     * Tied to the Wi-Fi when the car is there: it has no internet, so Android
     * would otherwise send this over mobile data. The Wi-Fi is looked up each
     * time, as it is a new network after every reconnect.
     */
    fun socket(): Socket = Socket().also { network()?.bindSocket(it) }
}

/** No car found; [onWifi]: the phone is on some Wi-Fi, just not one with the car. */
class NotHere(val onWifi: Boolean) : Exception()

/** [joined]: the car's Wi-Fi when this app joined it itself; it goes before any other Wi-Fi. */
class Finder(context: Context, private val joined: () -> Network? = { null }) {
    private val cm = context.getSystemService(ConnectivityManager::class.java)

    val onWifi get() = wifi() != null

    /** [near], then devices on this phone's hotspot. */
    fun find(typed: String): Place = near(typed) ?: hotspot() ?: throw NotHere(onWifi)

    /** [typed] first, then the Wi-Fi's own gateway (the car). Quick enough to look again and again. */
    fun near(typed: String): Place? {
        val wifi = wifi()
        val near = listOfNotNull(typed.ifEmpty { null }) + (wifi?.let { gateways(it) } ?: emptyList())
        for (h in near.distinct()) for (net in listOfNotNull(wifi?.let { ::wifi }, { null })) {
            val p = Place(h, net)
            if (Car.answers(h, open = p::socket)) return p
        }
        return null
    }

    @Suppress("DEPRECATION") // allNetworks: the Wi-Fi without internet is not the active network.
    private fun wifi(): Network? = joined() ?: cm.allNetworks.firstOrNull {
        val c = cm.getNetworkCapabilities(it)
        c != null && c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !c.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
    }

    private fun gateways(net: Network): List<String> {
        val lp = cm.getLinkProperties(net) ?: return emptyList()
        val dhcp = if (Build.VERSION.SDK_INT >= 30) lp.dhcpServerAddress?.hostAddress else null
        val routes = lp.routes.filter { it.isDefaultRoute }.mapNotNull { (it.gateway as? Inet4Address)?.hostAddress }
        val first = lp.linkAddresses.mapNotNull { (it.address as? Inet4Address)?.hostAddress?.substringBeforeLast('.')?.plus(".1") }
        return (routes + listOfNotNull(dhcp) + first).distinct()
    }

    /** The car on this phone's hotspot: Android does not list its devices, so each address is tried. */
    private fun hotspot(): Place? {
        val taken = wifi()?.let { cm.getLinkProperties(it)?.interfaceName }
        val nets = NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && it.name != taken && Regex("(ap|swlan|wlan|softap).*").matches(it.name) }
            .flatMap { it.inetAddresses.toList() }.filterIsInstance<Inet4Address>().filter { it.isSiteLocalAddress }
        val hosts = nets.mapNotNull { it.hostAddress }.flatMap { me -> (1..254).map { "${me.substringBeforeLast('.')}.$it" } - me }
        if (hosts.isEmpty()) return null
        val pool = Executors.newFixedThreadPool(48)
        try {
            val hit = pool.invokeAll(hosts.map { h -> Callable { h.takeIf { Car.answers(it, timeoutMs = 1_000) } } })
                .firstNotNullOfOrNull { it.get() }
            return hit?.let { Place(it) { null } }
        } finally {
            pool.shutdownNow()
        }
    }
}
