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
        assertEquals(1, Screens.parse(rs3.substringBefore("display 1:")).size)
        assertEquals(0, Screens.parse("ldd:FATAL: Could not load library").size)
    }

    /** Lines of a K3663 with Android Auto: only 59 is video from the decoder. */
    @Test fun videoIsToldFromWindows() = assertEquals(listOf(59), Screens.streams(
        "displaymanager knows 8 displayables:\r\n\tID:\ttype:\t\tsize:\t\t#buffer:\tdsi-name:\r\n\t41  \trightware \t1200 x 720 \t0   \t\tDISPLAYABLE_3D\r\n" +
            "\t16  \twindow    \t800  x 480 \t2   \t\tDISPLAYABLE_HMI\r\n\t59  \tstream    \t0    x 0   \t0   \t\tDISPLAYABLE_EXTERNAL_SMARTPHONE\r\n\t3   \twindow    \t800  x 298 \t2   \t\t--\r\n"))

    @Test fun quoting() = assertEquals("'it'\\''s'", quoted("it's"))
}
