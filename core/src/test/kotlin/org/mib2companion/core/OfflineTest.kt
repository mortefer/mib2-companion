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

    @Test fun quoting() = assertEquals("'it'\\''s'", quoted("it's"))
}
