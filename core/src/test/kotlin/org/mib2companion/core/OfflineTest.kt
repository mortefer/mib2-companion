package org.mib2companion.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class OfflineTest {
    private fun zip(vararg f: Pair<String, String>) = ByteArrayOutputStream().also { o ->
        ZipOutputStream(o).use { z -> f.forEach { (n, d) -> z.putNextEntry(ZipEntry(n)); z.write(d.toByteArray()); z.closeEntry() } }
    }.toByteArray()

    private val good = arrayOf(
        "ClusterMap/enable_hook.sh" to "x", "ClusterMap/GEM/install.sh" to "x", Build.CONF to "GAL_X=1",
        "ClusterMap/lib.so" to "abc",
        "ClusterMap/SHA256SUMS.txt" to "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad  lib.so\n",
    )

    @Test fun keyIsRsaAndLabelled() {
        val k = PhoneKey.create()
        assertTrue(Regex("ssh-rsa AAAAB3NzaC1yc2E[A-Za-z0-9+/]+=* mib2-companion").matches(k.publicLine), k.publicLine)
        assertTrue(k.privatePem.decodeToString().startsWith("-----BEGIN RSA PRIVATE KEY-----"))
    }

    @Test fun cardPackageHoldsTheKeyAndArmsAutorunLast() {
        val k = PhoneKey.create()
        val f = SdPackage.files(ByteArrayInputStream(zip("Swdlautorun.txt" to "", "metainfo2.txt" to "m")), k)
        assertEquals(k.publicLine + "\n", f["AddSSHKey/keys/mib2-companion.pub"]!!.decodeToString())
        assertEquals("Swdlautorun.txt", f.keys.last())
    }

    @Test fun goodBuildIsRead() {
        val b = Build.read(ByteArrayInputStream(zip(*good, "ClusterMap/run_logs/1/a" to "x", "metainfo2.txt" to "m")))
        assertTrue("ClusterMap/run_logs/1/a" !in b.files && "ClusterMap/lib.so" in b.files)
    }

    @Test fun wrongZipsAreRefused() {
        val refused = { b: ByteArray -> assertFailsWith<Problem> { Build.read(ByteArrayInputStream(b)) } }
        refused(zip("a.txt" to "x"))
        refused(zip(*good, "../evil" to "x"))
        refused(zip(*good.map { if (it.first.endsWith("lib.so")) it.first to "changed" else it }.toTypedArray()))
        refused("not a zip".toByteArray())
        refused(zip(*good).copyOf(200))
    }

    /** As three cars said it: K3663 without a phone, an RS3 with the phone's map, and one display only. */
    @Test fun displaysAreRead() {
        val k3663 = "displaymanager reports the following system information:\r\n\tnumber of displayables: 6\r\n\tnumber of displays: 2\r\ndisplay 0:\r\n\tname: display0\r\n\tterminal: main\r\n\tsize: 800 x 480\r\n\tcontext id: 24\r\n\t\t16 (DISPLAYABLE_HMI)\r\n\t\t41 (DISPLAYABLE_3D)\r\ndisplay 1:\r\n\tname: <error>\r\n\tterminal: <error>\r\n\tsize: 0 x 0\r\n\tcontext id: 73\r\n\t\t33 (DISPLAYABLE_KOMBI_MAP_VIEW)\r\n"
        Screens.parse(k3663).let { assertEquals(listOf(24, 73), it.map { d -> d.context }); assertEquals(listOf(listOf(16, 41), listOf(33)), it.map { d -> d.windows }) }
        val rs3 = "display 0:\n\tname: display0\n\tsize: 800 x 480\n\tcontext id: 0\n\t\t16 (DISPLAYABLE_HMI)\ndisplay 1:\n\tname: display1\n\tterminal: 2nd_lvds\n\tsize: 1440 x 542\n\tcontext id: 70\n\t\t3 (--)\n"
        assertEquals(listOf(listOf(16), listOf(3)), Screens.parse(rs3).map { it.windows })
        assertEquals(listOf(Screens.Size(800, 480), Screens.Size(1440, 542)), Screens.parse(rs3).map { it.size })
        assertEquals(1, Screens.parse(rs3.substringBefore("display 1:")).size)
        assertEquals(0, Screens.parse("ldd:FATAL: Could not load library").size)
    }

    /** Lines of a K3663 with Android Auto: only 59 is video from the decoder. */
    @Test fun videoIsToldFromWindows() = assertEquals(listOf(59), Screens.streams(
        "displaymanager knows 8 displayables:\r\n\tID:\ttype:\t\tsize:\t\t#buffer:\tdsi-name:\r\n\t41  \trightware \t1200 x 720 \t0   \t\tDISPLAYABLE_3D\r\n" +
            "\t16  \twindow    \t800  x 480 \t2   \t\tDISPLAYABLE_HMI\r\n\t59  \tstream    \t0    x 0   \t0   \t\tDISPLAYABLE_EXTERNAL_SMARTPHONE\r\n\t3   \twindow    \t800  x 298 \t2   \t\t--\r\n"))

    /** Lines of an RS3 (P5089, 2026-12-27) without a phone. */
    @Test fun windowSizesAreRead() = assertEquals(mapOf(20 to Screens.Size(328, 180), 33 to Screens.Size(1440, 455)), Screens.sizes(
        "\t102 \tbackground\t210  x 153 \t0   \t\t--\r\n\t20  \twindow    \t328  x 180 \t2   \t\tDISPLAYABLE_MAP_ROUTE_GUIDANCE\r\n\t33  \twindow    \t1440 x 455 \t2   \t\tDISPLAYABLE_KOMBI_MAP_VIEW\r\n"))

    /** The words of menu_switch.sh and of the entries. */
    @Test fun whatNeedsARestartIsTold() {
        val reboot = listOf("Soft keys around the knob: arrows.", "Hold the power button for 10 seconds to reboot the unit.")
        assertTrue(Cockpit.needsRestart(reboot))
        assertEquals(reboot.take(1), Cockpit.note(reboot))
        for (no in listOf("Counts within a few seconds, no reboot needed.", "Reconnect the phone: unplug it and plug it in again (or the wireless", "Soft keys: already set. Nothing changed.",
            "Its jar is not loaded, so nothing is shown. Install again (ClusterMap > 2) and reboot.", "Car data ON, install again and restart the unit first.")) assertTrue(!Cockpit.needsRestart(listOf(no)), no)
        val part = reboot + "Note: the cursor's jar is not loaded yet. Install and reboot."
        assertTrue(!Cockpit.needsRestart(part) && Cockpit.needsInstall(part))
        // An entry that installs again, with the installer's own words.
        val again = reboot + listOf("Installing again with the new setting...", "Java check: VCAndroidAuto.jar is not loaded (good).")
        val ok = again + listOf("CLUSTERMAP_INSTALL_OK", reboot[1])
        assertTrue(Cockpit.needsRestart(ok) && !Cockpit.needsInstall(ok))
        assertEquals(reboot.take(1), Cockpit.note(ok))
        assertTrue(!Cockpit.needsRestart(again + "CLUSTERMAP_INSTALL_FAILED (code 1). Read the messages above."))
    }

    @Test fun quoting() = assertEquals("'it'\\''s'", quoted("it's"))

    /** The gaps come from the nearer edges, and stay within what the car's scripts take (999). */
    @Test fun placesStayInside() {
        val b = Box(800, 298, 135, 113, 113, 142, 1)
        assertEquals(Gaps(135, -1, -1, 43, 142), Gaps.of(b))
        assertEquals(Gaps(-1, 0, 0, -1, 142), Gaps.of(b.at(5000, -7)))
        assertEquals(Gaps(-1, 340, -1, 0, 100), Gaps.of(Box(1440, 455, 1000, 355, 100, 100, 0)))
        val car = Tile("Car data", Tile.CAR_DATA, "/tmp/x.", 30..240); val speed = Tile("Speed badge", "S", "/tmp/y.", 30..120)
        val big = car.sized(b, 900)
        assertTrue(big.h == 198 && big.w in 157..158 && big.x >= 0 && big.y + big.h <= 298, "$big")
        assertEquals(99, speed.sized(Box(800, 298, 100, 5, 66, 44, 1), 500).h)
        assertEquals(30, car.sized(b, 1).h)
        assertTrue(car.sized(Box(800, 298, 186, 210, 216, 36, 2), 240).let { it.w <= 800 && it.x >= 0 })
        assertEquals(null, Cockpit.box("800 298 1"))
        assertEquals(Gaps.OWN, Gaps.parse("-1 -1 -1 -1 0\n"))
    }

    /** Why an address is not the car: that goes into the connection history. */
    @Test fun whatAnAddressSays() {
        fun serve(hello: String?) = java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")).also { s ->
            kotlin.concurrent.thread(isDaemon = true) { s.accept().use { c -> hello?.let { c.getOutputStream().write(it.toByteArray()) } } }
        }
        fun look(hello: String?) = serve(hello).use { Car.look("127.0.0.1", it.localPort) }
        look("SSH-2.0-OpenSSH_5.2 QNX_Secure_Shell-20090621\r\n").let { assertEquals(Found.CAR, it.what) }
        look("SSH-2.0-dropbear\r\n").let { assertEquals(Found.OTHER to "SSH-2.0-dropbear", it.what to it.detail) }
        assertEquals(Found.SILENT, look(null).what)
        val free = java.net.ServerSocket(0).use { it.localPort }
        assertEquals(Found.REFUSED, Car.look("127.0.0.1", free).what)
        Car.look("127.0.0.1", 1) { throw java.io.IOException("bind failed from /192.168.1.5: EPERM (not permitted)") }.let { assertEquals(Found.NOTHING to "EPERM", it.what to it.detail) }
    }
}
