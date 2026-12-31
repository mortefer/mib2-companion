package org.mib2companion.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import org.mib2companion.core.Car
import org.mib2companion.core.Found
import org.mib2companion.core.Look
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

/**
 * No car found; [onWifi]: the phone is on some Wi-Fi, just not one with the car; [seen]: the most that anything
 * there said; [carNet]: by its address it is a unit's own Wi-Fi all the same.
 */
class NotHere(val onWifi: Boolean, val seen: Found = Found.NOTHING, val carNet: Boolean = false) : Exception()

/**
 * [joined]: the car's Wi-Fi when this app joined it itself; it goes before any
 * other Wi-Fi. [log] gets what each address said, as (address, words); [ask] looks at one, and a test answers itself.
 */
class Finder(context: Context, private val joined: () -> Network? = { null }, private val log: (String, String) -> Unit = { _, _ -> },
             private val ask: (Place, Int) -> Look = { p, ms -> Car.look(p.host, timeoutMs = ms, open = p::socket) }) {
    private val cm = context.getSystemService(ConnectivityManager::class.java)
    private var seen = Found.NOTHING

    val onWifi get() = wifis().isNotEmpty()

    /** [near], then devices on this phone's hotspot; [wide]: then every device on the Wi-Fi, which takes some seconds. */
    fun find(typed: String, last: String, wide: Boolean): Place =
        near(typed, last) ?: hotspot() ?: (if (wide) around() else null) ?: throw NotHere(onWifi, seen, wifis().any { w -> own(w).any { net(it) == CAR_NET } })

    /**
     * [typed] first, then the gateway of each Wi-Fi (the car), and [last], where
     * a search found it before. Quick enough to look again and again.
     */
    fun near(typed: String, last: String): Place? {
        val wifis = wifis()
        log("Wi-Fi", if (wifis.isEmpty()) "none" else "${wifis.size} (${wifis.joinToString { w -> own(w).joinToString { net(it) + ".x" }.ifEmpty { "no address" } }})")
        val first = listOf(typed).filter { it.isNotEmpty() }
        val near = wifis.map { w -> w to (first + listOf(last).filter { it.isNotEmpty() && it.isOn(w) } + gateways(w)).distinct() }
        for ((w, hosts) in near) for (h in hosts) look(h, "") { again(w, h) }?.let { return it }
        for (h in (first + near.flatMap { it.second }).distinct()) look(h, " without the Wi-Fi") { null }?.let { return it }
        return null
    }

    private fun look(host: String, how: String, net: () -> Network?): Place? {
        val p = Place(host, net)
        val l = ask(p, 1_500)
        log(host + how, words(l))
        if (l.what == Found.CAR) return p
        if (how.isEmpty()) seen = maxOf(seen, l.what)
        return null
    }

    /**
     * For the log, after a search that found nothing: each Wi-Fi in full, three
     * more tries at SSH, and which other doors are open. A unit has some that a
     * home router lacks (EXLAP 25010; 7500 and 49152), so the log tells which it was.
     */
    fun inspect(tell: (String) -> Unit) {
        val vpn = cm.activeNetwork?.let(cm::getNetworkCapabilities)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        tell("A closer look. VPN: ${if (vpn) "on" else "off"}, Wi-Fi joined by the app: ${if (joined() != null) "yes" else "no"}")
        val pool = Executors.newFixedThreadPool(PORTS.size)
        try {
            for (w in wifis()) {
                val lp = cm.getLinkProperties(w); val c = cm.getNetworkCapabilities(w)
                val signal = if (Build.VERSION.SDK_INT >= 29) c?.signalStrength?.takeIf { it != NetworkCapabilities.SIGNAL_STRENGTH_UNSPECIFIED }?.let { ", signal $it dBm" }.orEmpty() else ""
                tell("Wi-Fi ${own(w).joinToString { net(it) + ".x" }}: gateways ${gateways(w).joinToString()}, name servers ${lp?.dnsServers.orEmpty().mapNotNull { (it as? Inet4Address)?.hostAddress }.joinToString().ifEmpty { "none" }}, " +
                    "internet ${if (c?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true) "yes" else "no"}$signal")
                for (h in gateways(w).take(2)) {
                    val p = Place(h) { again(w, h) }
                    for (n in 1..3) {
                        val l = Car.look(h, timeoutMs = 3_000, open = p::socket)
                        tell("$h port 22, try $n: ${words(l)}, ${l.ms} ms, ${l.bytes} bytes")
                        if (l.what == Found.NOTHING) break // waited long enough
                    }
                    val doors = pool.invokeAll(PORTS.map { port -> Callable { "$port ${Car.knock(h, port, open = p::socket)}" } }).map { it.get() }
                    tell("$h other ports: ${doors.joinToString()}")
                }
            }
        } finally {
            pool.shutdownNow()
        }
    }

    private fun words(l: Look) = when (l.what) {
        Found.CAR -> "the car"
        Found.OTHER -> "something else (${l.detail})"
        Found.SILENT -> "connected, but it said nothing (${l.detail})"
        Found.REFUSED -> "there, but no SSH"
        Found.NOTHING -> "no answer (${l.detail})"
    }

    @Suppress("DEPRECATION") // allNetworks: the Wi-Fi without internet is not the active network.
    private fun wifis(): List<Network> = joined()?.let(::listOf) ?: cm.allNetworks.filter {
        val c = cm.getNetworkCapabilities(it)
        c != null && c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !c.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
    }

    /** [w], or what took its place after a reconnect. */
    private fun again(w: Network, host: String): Network? = wifis().let { all -> all.firstOrNull { it == w } ?: all.firstOrNull { host.isOn(it) } ?: all.firstOrNull() }

    private fun own(w: Network) = cm.getLinkProperties(w)?.linkAddresses.orEmpty().mapNotNull { (it.address as? Inet4Address)?.hostAddress }
    private fun net(host: String) = host.substringBeforeLast('.')
    private fun String.isOn(w: Network) = own(w).any { net(it) == net(this) }

    private fun gateways(w: Network): List<String> {
        val lp = cm.getLinkProperties(w) ?: return emptyList()
        val dhcp = if (Build.VERSION.SDK_INT >= 30) lp.dhcpServerAddress?.hostAddress else null
        val routes = lp.routes.filter { it.isDefaultRoute }.mapNotNull { (it.gateway as? Inet4Address)?.hostAddress }
        return (routes + listOfNotNull(dhcp) + own(w).map { net(it) + ".1" }).distinct()
    }

    /** The car on this phone's hotspot: Android does not list its devices, so each address is tried. */
    private fun hotspot(): Place? {
        val taken = wifis().mapNotNull { cm.getLinkProperties(it)?.interfaceName }
        return NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && it.name !in taken && Regex("(ap|swlan|wlan|softap).*").matches(it.name) }
            .flatMap { it.inetAddresses.toList() }.filterIsInstance<Inet4Address>().filter { it.isSiteLocalAddress }
            .mapNotNull { it.hostAddress }.firstNotNullOfOrNull { me -> search(me, "This phone's hotspot") { null } }
    }

    /** The car as a guest on a Wi-Fi, such as the one at home or another phone's hotspot. */
    private fun around(): Place? = wifis().firstNotNullOfOrNull { w -> own(w).firstNotNullOfOrNull { me -> search(me, "Devices") { again(w, me) } } }

    /** Every address beside [me]. */
    private fun search(me: String, name: String, on: () -> Network?): Place? {
        val pool = Executors.newFixedThreadPool(48)
        try {
            val all = pool.invokeAll(((1..254).map { "${net(me)}.$it" } - me).map { h -> Callable { Place(h, on).let { it to ask(it, 1_000).what } } }).map { it.get() }
            val hit = all.firstOrNull { it.second == Found.CAR }?.first
            log("$name on ${net(me)}.x: port 22", all.filter { it.second != Found.NOTHING }.take(20).joinToString { ".${it.first.host.substringAfterLast('.')} ${it.second.name.lowercase()}" }.ifEmpty { "nobody" })
            log("$name on ${net(me)}.x", "${all.count { it.second != Found.NOTHING }} there, " + (hit?.let { "the car is ${it.host}" } ?: "no car"))
            return hit
        } finally {
            pool.shutdownNow()
        }
    }

    private companion object {
        /** The units' own Wi-Fi. */
        const val CAR_NET = "10.173.189"
        /** Telnet, name server, web, and what a unit has: its media (7500, 49152) and EXLAP (25010). */
        val PORTS = listOf(23, 53, 80, 443, 7500, 25010, 49152)
    }
}
