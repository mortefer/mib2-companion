package org.mib2companion.core

import org.junit.Assume.assumeTrue
import org.junit.Before
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.Socket
import java.util.zip.ZipInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Against the stand-in car of testcar/run.sh; skipped without it. */
class CarTest {
    private val port = System.getenv("CAR_PORT")?.toIntOrNull() ?: 0
    private val key by lazy { File(System.getenv("CAR_KEY")).readBytes() }
    private val said = java.util.concurrent.CopyOnWriteArrayList<String>()
    private val sockets = java.util.concurrent.CopyOnWriteArrayList<Socket>()
    private fun connect() = Car.connect("127.0.0.1", key, port) { Socket().also { sockets += it } }
    private val map = ClusterMap(::connect, { println("${System.currentTimeMillis() % 100000} $it"); said += it })
    private fun sh(c: String) = connect().use { it.run(c).text.trim() }

    @Before fun needsCar() = assumeTrue(port != 0)

    @Test fun unknownKeyIsToldApart() {
        assertFailsWith<KeyRefused> { Car.connect("127.0.0.1", PhoneKey.create().privatePem, port) }
    }

    @Test fun nobodyThere() {
        assertFailsWith<Problem> { Car.connect("127.0.0.1", key, 1) }
        assertTrue(!Car.answers("127.0.0.1", 1) && Car.answers("127.0.0.1", port))
    }

    /** A home router with SSH: not a car, and it is sent nothing, least of all the key. */
    @Test fun routerIsNotTheCar() = java.net.ServerSocket(0).use { router ->
        val got = java.util.concurrent.atomic.AtomicInteger()
        val served = java.util.concurrent.atomic.AtomicInteger()
        Thread {
            try {
                while (true) router.accept().use {
                    it.soTimeout = 5_000 // a connection left open ends this thread
                    it.getOutputStream().write("SSH-2.0-OpenSSH_6.6.1p1 Debian-4~bpo70+1\r\n".toByteArray())
                    got.addAndGet(it.getInputStream().readBytes().size)
                    served.incrementAndGet()
                }
            } catch (_: java.io.IOException) {}
        }.start()
        assertTrue(!Car.answers("127.0.0.1", router.localPort))
        assertFailsWith<NotTheCar> { Car.connect("127.0.0.1", key, router.localPort) }
        for (i in 1..300) if (served.get() < 2) Thread.sleep(10)
        assertEquals(2, served.get(), "a connection was left open")
        assertEquals(0, got.get())
    }

    @Test fun allowCommandLetsAnotherPhoneIn() {
        val other = PhoneKey.create()
        assertTrue("KEY_ADDED" in sh(other.allowCommand))
        Car.connect("127.0.0.1", other.privatePem, port).use { assertEquals("hi", it.run("echo hi").text.trim()) }
        connect().close() // the first key still works
    }

    @Test fun cutOutputIsNotTakenForWhole() {
        connect().use { car ->
            Thread { Thread.sleep(500); sockets.forEach { it.close() } }.start()
            assertFailsWith<Problem> { car.run("echo first; sleep 3; echo last") }
        }
    }

    @Test fun binaryGoesThroughWhole() {
        val data = ByteArray(700_000) { (it * 31 + it / 7).toByte() }
        connect().use {
            it.run("cat > /tmp/bin_test", data)
            assertTrue(it.run("cat /tmp/bin_test").bytes.contentEquals(data))
        }
    }

    @Test fun wholeRound() {
        val before = map.info()
        assertEquals("MHI2_ER_AU57x_K3663_1", before.train)
        assertTrue(!before.installed && !before.kept)
        assertEquals("ro", state())
        assertFailsWith<Problem> { map.status(null) }

        val zip = File(System.getenv("CAR_ZIP"))
        val build = Build.read(zip.inputStream())
        // Cut every connection once while the installer runs: it must finish anyway.
        val cutter = Thread {
            while (said.none { "Running the install" in it }) Thread.sleep(20)
            Thread.sleep(1_200)
            sockets.toList().forEach { it.close() }
        }.apply { start() }
        assertTrue(map.install(build), "install did not report OK")
        cutter.join()
        assertTrue(said.any { it == "Connected again." }, "the connection was not cut")
        assertTrue(said.indexOf("Connected again.") < said.indexOf("CLUSTERMAP_INSTALL_OK"), "cut too late to prove anything")
        val bad = said.filter { l -> listOf("Read-only file system", "annot create", "annot write", "annot open").any { it in l } && "ldqnx" !in l }
        assertTrue(bad.isEmpty(), bad.toString())

        val after = map.info()
        assertTrue(after.installed && after.kept)
        assertEquals(build.version, after.version)
        assertEquals("ro", state())
        assertEquals("", sh("ls /fs; ls /mnt/app/mib2companion | grep -v ClusterMap | grep -v new; ls /mnt/app/mib2companion/new"))
        assertTrue("Hook: installed" in map.status(null))

        val out = ByteArrayOutputStream()
        assertTrue(map.logs(null, out) > 3)
        val names = ZipInputStream(out.toByteArray().inputStream()).use { z -> generateSequence { z.nextEntry }.map { it.name }.toList() }
        assertTrue(names.all { it.startsWith("run_logs/1/") }, names.toString())
        assertEquals("ro", state())

        // The same build again keeps the settings of the last install.
        sh("mount -uw /mnt/app; cd /mnt/app/eso/lib/gal_dualscreen; echo CLUSTERMAP_SPEED_BADGE=1 >> gal_dualscreen.card.conf; mount -ur /mnt/app")
        assertTrue(map.install(build))
        assertEquals("CLUSTERMAP_SPEED_BADGE=1", sh("grep '^CLUSTERMAP_SPEED_BADGE=1' /mnt/app/eso/lib/gal_dualscreen/gal_dualscreen.conf | sed -n 1p"))

        assertTrue(map.uninstall(null), "uninstall did not report OK")
        map.info().let { assertTrue(!it.installed && it.version == null && !it.kept) }
        assertEquals("ro", state())
        assertEquals("same", sh("cmp_=same; [ \"`cat /unit/smartphone_integrator.json`\" = \"`cat /mnt/system/etc/eso/production/smartphone_integrator.json`\" ] || cmp_=differs; echo \$cmp_"))
    }

    /** Whether the car's storage takes a write. */
    private fun state() = sh("if ( : > /mnt/app/.probe ) 2>/dev/null; then rm -f /mnt/app/.probe; echo rw; else echo ro; fi")
}
