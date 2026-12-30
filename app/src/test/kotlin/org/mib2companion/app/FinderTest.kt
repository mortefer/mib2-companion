package org.mib2companion.app

import android.net.ConnectivityManager
import android.net.LinkAddress
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mib2companion.core.Found
import org.mib2companion.core.Look
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowNetworkCapabilities
import java.net.InetAddress

/** Where the car is looked for; what is at each address is made up. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FinderTest {
    private val app = RuntimeEnvironment.getApplication()
    private val cm = app.getSystemService(ConnectivityManager::class.java)
    private val log = java.util.concurrent.CopyOnWriteArrayList<String>()
    private val asked = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    private fun wifi(id: Int, ip: String): Network = ShadowNetwork.newInstance(id).also { n ->
        shadowOf(cm).addNetwork(n, null)
        shadowOf(cm).setNetworkCapabilities(n, ShadowNetworkCapabilities.newInstance().also { shadowOf(it).addTransportType(NetworkCapabilities.TRANSPORT_WIFI) })
        shadowOf(cm).setLinkProperties(n, LinkProperties().apply {
            interfaceName = "test$id"
            setLinkAddresses(listOf(LinkAddress::class.java.getConstructor(InetAddress::class.java, Int::class.java).newInstance(InetAddress.getByName(ip), 24)))
        })
    }

    private fun finder(vararg there: Pair<String, Found>) = Finder(app, log = { a, b -> log += "$a: $b" }) { p, _ -> asked += p.host; Look(there.toMap()[p.host] ?: Found.NOTHING, "x") }

    @Test fun theGatewayOfEveryWifi() {
        shadowOf(cm).clearAllNetworks()
        wifi(11, "192.168.1.20"); wifi(12, "10.173.189.30")
        assertEquals("10.173.189.1", finder("192.168.1.1" to Found.OTHER, "10.173.189.1" to Found.CAR).near("", "")?.host)
        assertTrue("$log", log.first() == "Wi-Fi: 2 (192.168.1.x, 10.173.189.x)" && "192.168.1.1: something else (x)" in log && "10.173.189.1: the car" in log)
    }

    @Test fun aGuestOnTheSameWifi() {
        shadowOf(cm).clearAllNetworks()
        wifi(13, "192.168.1.20")
        val f = finder("192.168.1.1" to Found.REFUSED, "192.168.1.37" to Found.CAR)
        assertEquals(Found.REFUSED, assertThrows(NotHere::class.java) { f.find("", "", wide = false) }.seen)
        assertTrue("searched without being asked", "192.168.1.37" !in asked)
        assertEquals("192.168.1.37", f.find("", "", wide = true).host)
        assertTrue("$log", "Devices on 192.168.1.x: 2 there, the car is 192.168.1.37" in log)
        // Known from then on, but only on that Wi-Fi.
        assertEquals("192.168.1.37", f.near("", "192.168.1.37")?.host)
        asked.clear(); f.near("", "10.0.0.9")
        assertTrue("10.0.0.9" !in asked)
    }

    @Test fun nothingAnywhere() {
        shadowOf(cm).clearAllNetworks()
        assertTrue(!assertThrows(NotHere::class.java) { finder().find("", "", wide = true) }.onWifi)
        wifi(14, "192.168.1.20")
        assertThrows(NotHere::class.java) { finder().find("", "", wide = true) }.let { assertTrue(it.onWifi && it.seen == Found.NOTHING) }
    }
}
