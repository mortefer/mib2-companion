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
        assertTrue(!before.installed && !before.kept && !before.menu)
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
        assertTrue(after.installed && after.kept && after.menu && after.due)
        sh("rm ${ClusterMap.DUE}") // as a restart does
        assertEquals(build.version, after.version)
        assertEquals("ro", state())
        assertEquals("", sh("ls /fs; ls /mnt/app/mib2companion | grep -v ClusterMap | grep -v new; ls /mnt/app/mib2companion/new"))
        assertTrue("Hook: installed" in map.status(null))
        // The installer leaves the player out, and only says nothing, when its file cannot be run.
        assertEquals("same", sh("p=ClusterMap/stream-player; cd /mnt/app/navigation; [ -x stream-player ] && " +
            "[ \"`cksum < stream-player`\" = \"`cksum < /card/\$p`\" ] && echo same || echo missing or old"))

        val out = ByteArrayOutputStream()
        assertTrue(map.logs(null, out) > 3)
        val names = ZipInputStream(out.toByteArray().inputStream()).use { z -> generateSequence { z.nextEntry }.map { it.name }.toList() }
        assertTrue(names.all { it.startsWith("run_logs/1/") }, names.toString())
        assertEquals("ro", state())

        // The same build again keeps the settings of the last install; a zip with settings of its own brings those instead.
        sh("mount -uw /mnt/app; cd /mnt/app/eso/lib/gal_dualscreen; echo CLUSTERMAP_SPEED_BADGE=1 >> gal_dualscreen.card.conf; mount -ur /mnt/app")
        assertTrue(map.install(build))
        if (!build.ownSettings) assertEquals("CLUSTERMAP_SPEED_BADGE=1", sh("grep '^CLUSTERMAP_SPEED_BADGE=1' /mnt/app/eso/lib/gal_dualscreen/gal_dualscreen.conf | sed -n 1p"))

        sh("rm ${ClusterMap.DUE}")
        cockpit()

        // Installed from a card: nothing of the app's is in the car. The same build on the phone brings the menu, and changes nothing else.
        sh("mount -uw /mnt/app; rm -rf /mnt/app/mib2companion; mount -ur /mnt/app")
        val settings = "cat /mnt/app/eso/lib/gal_dualscreen/*.conf | cksum"
        val was = sh(settings)
        assertTrue(map.info().let { it.installed && !it.menu })
        assertFailsWith<Problem> { map.bring(null) }
        sh("mount -uw /mnt/app; cd /mnt/app/eso/lib/gal_dualscreen; cp package_version.txt /tmp/pv; echo v0 > package_version.txt; mount -ur /mnt/app")
        assertEquals(Cockpit.NOT_OURS, assertFailsWith<Problem> { map.bring(build) }.message)
        sh("mount -uw /mnt/app; cp /tmp/pv /mnt/app/eso/lib/gal_dualscreen/package_version.txt; mount -ur /mnt/app")
        map.bring(build)
        assertTrue(map.info().menu && Cockpit(::connect).look().pages.size > 5)
        assertEquals(was, sh(settings))
        assertEquals("same", sh("[ \"`cksum < /mnt/app/mib2companion/ClusterMap/gal_dualscreen.conf`\" = \"`cksum < /mnt/app/eso/lib/gal_dualscreen/gal_dualscreen.card.conf`\" ] && echo same || echo differs"))
        assertEquals("ro", state())

        assertTrue(map.uninstall(null), "uninstall did not report OK")
        map.info().let { assertTrue(!it.installed && it.version == null && !it.kept) }
        assertEquals("ro", state())
        assertEquals("same", sh("cmp_=same; [ \"`cat /unit/smartphone_integrator.json`\" = \"`cat /mnt/system/etc/eso/production/smartphone_integrator.json`\" ] || cmp_=differs; echo \$cmp_"))
    }

    /** The switches and the placing, with the scripts the install above left in the car. */
    private fun cockpit() {
        val c = Cockpit(::connect)
        fun conf(k: String) = sh("sed -n 's/^$k=//p' /mnt/app/eso/lib/gal_dualscreen/gal_dualscreen.conf")
        val first = c.look()
        println(first.pages.map { it.title })
        // By what it writes, not by its name: the last thing with a place, which has styles too when it is the car data.
        // None in ClusterMap up to v1.2.24.
        val t = first.tiles.lastOrNull()
        assertTrue(!first.due)
        // Not in the car's file: its own script says that it is on then.
        assertTrue(conf("CLUSTERMAP_CAR_KEY_POPUP") == "" && first.conf["CLUSTERMAP_CAR_KEY_POPUP"] == "1")
        // One that counts at once, and one that waits for a restart.
        first.pages.flatMap { it.items }.filterIsInstance<Item.Pick>().first { it.key == "CLUSTERMAP_CARPLAY" }.let { p ->
            val (said, now) = c.run(if (p.isOn(first.conf)) p.off!! else p.on.first(), first)
            assertTrue(now.due && map.info().due, said.toString())
            sh("rm ${ClusterMap.DUE}")
            c.run(if (p.isOn(first.conf)) p.on.first() else p.off!!, now)
            sh("rm ${ClusterMap.DUE}")
        }
        val sw = first.pages.flatMap { it.items }.filterIsInstance<Item.Pick>()
            .first { it.off != null && it.on.isNotEmpty() && if (t != null) it.key == t.key else it.key != "CLUSTERMAP_CARPLAY" }
        println("switching ${sw.key}, placing ${t?.key}")
        var l = c.run(sw.off!!, first).second
        assertTrue(!sw.isOn(l.conf))
        if (t != null) { assertTrue(!l.shows(t)); assertFailsWith<Problem> { c.place(t, l) } }
        for (e in sw.on.reversed()) {
            val (said, now) = c.run(e, l)
            l = now
            assertTrue(said.isNotEmpty() && sw.isOn(l.conf) && sw.chosen(l.conf) === e, "${e.label}: $said")
        }
        assertEquals("ro", state())
        first.pages.flatMap { it.items }.filterIsInstance<Item.Dial>().firstOrNull()?.let { d ->
            l = c.turn(d, d.values.last(), l)
            assertEquals("${d.values.last()}", l.conf[d.key])
            assertFailsWith<Problem> { c.turn(d, 999, l) }
        }
        assertEquals("ro", state())

        if (t != null) placing(c, t, l)
        first.pages.flatMap { it.items }.filterIsInstance<Item.Pick>().firstOrNull { p -> first.tiles.any { it.key == p.key } && p.on.size > 1 }?.let { typeNotSet(c, it, c.again(l)) }
        // Another ClusterMap, from a card: its scripts are not these.
        sh("mount -uw /mnt/app; echo other > /mnt/app/eso/lib/gal_dualscreen/package_version.txt; mount -ur /mnt/app")
        assertEquals(Cockpit.NOT_OURS, assertFailsWith<Problem> { c.look() }.message)
        assertTrue(!map.info().menu)
        sh("mount -uw /mnt/app; cp /mnt/app/mib2companion/ClusterMap/scripts/package_version.txt /mnt/app/eso/lib/gal_dualscreen/package_version.txt; mount -ur /mnt/app")
    }

    /** Switched on in the card's settings file only: the type is what the player says it drew, and before that nothing is claimed. */
    private fun typeNotSet(c: Cockpit, p: Item.Pick, l: Cockpit.Look) {
        println("type of ${p.key}")
        val t = l.tiles.first { it.key == p.key }
        val f = "/mnt/app/eso/lib/gal_dualscreen/gal_dualscreen.conf"
        c.run(p.on.first(), l)
        sh("mount -uw /mnt/app; sed '/^${p.key}_STYLE=/d' $f > /tmp/conf; cat /tmp/conf > $f; mount -ur /mnt/app; rm -f ${t.path("where")}")
        assertEquals(null, c.again(l).let { assertTrue(p.isOn(it.conf)); p.chosen(it.conf) })
        for ((n, e) in p.on.withIndex()) {
            sh("echo 800 298 135 113 113 142 ${n + 1} > ${t.path("where")}")
            assertEquals(e.script, p.chosen(c.again(l).conf)?.script)
        }
    }

    private fun placing(c: Cockpit, t: Tile, l: Cockpit.Look) {
        fun conf(k: String) = sh("sed -n 's/^$k=//p' /mnt/app/eso/lib/gal_dualscreen/gal_dualscreen.conf")
        assertEquals(Cockpit.NO_MAP, assertFailsWith<Problem> { c.place(t, l) }.message)
        sh("echo 800 298 135 113 113 142 1 > ${t.path("where")}; echo 5 -1 6 -1 60 > ${t.path("place")}; : > ${t.path("hide")}")
        c.place(t, l).use { p ->
            assertEquals(Box(800, 298, 135, 113, 113, 142, 1), p.start)
            assertEquals("app", sh("cat ${t.path("move")}; cat ${t.path("hide")} 2>/dev/null"))
            p.show(Gaps(40, -1, 50, -1, 60))
            assertEquals("40 -1 50 -1 60", sh("cat ${t.path("place")}"))
            p.cancel()
            assertEquals(null, p.show(Gaps(1, -1, 1, -1, 60)), "moved after the end")
            assertEquals("5 -1 6 -1 60", sh("cat ${t.path("place")}; cat ${t.path("move")} 2>/dev/null"))
        }
        c.place(t, l).use { it.save(Gaps(-1, 128, 113, -1, 60)) }
        assertEquals("-1 128 113 -1 60", listOf("LEFT", "RIGHT", "TOP", "BOTTOM", "SIZE").joinToString(" ") { conf("${t.key}_$it") })
        assertEquals("-1 128 113 -1 60", sh("cat ${t.path("place")}; cat ${t.path("move")} 2>/dev/null"))
        assertTrue(!l.placed(t) && c.again(l).placed(t))
        assertEquals("ro", state())
        // A phone that is gone: the car stops showing samples by itself.
        c.place(t, l).use { }
        assertEquals("app", sh("cat ${t.path("move")}"))
        for (i in 1..60) if (sh("ls ${t.path("move")} 2>/dev/null") != "") Thread.sleep(1_000)
        assertEquals("", sh("ls ${t.path("move")} 2>/dev/null"))
    }

    private val screens = Screens(::connect) { println(it); said += it }
    private fun Screens.Picture.shows(window: Int) = png.contentEquals(drawn("window$window"))
    private fun drawn(name: String) = File(System.getenv("CAR_DIR"), "$name.png").readBytes()
    private fun fresh(cluster: String) = sh("rm -f /tmp/dm_*; echo $cluster > /tmp/dm_cluster")
    private fun centreShows() = sh("cat /tmp/dm_centre 2>/dev/null || echo 24")

    @Test fun screenshots() {
        fresh("33")
        assertTrue(screens.centre().shows(16))
        assertEquals("ts 0 /tmp/mib2companion.png", sh("grep -v '^g' /tmp/dm_calls")) // nothing on the screen was touched
        screens.cluster().let { assertTrue(it.ownMap && it.shows(33)) }
        assertEquals("24", centreShows())
        fresh("3")
        screens.cluster().let { assertTrue(!it.ownMap && it.shows(3)) }
        assertEquals("24", centreShows())
        assertEquals("", sh("ls /tmp/mib2companion.png 2>/dev/null; ls /fs"), "left something behind, or there is a card")
    }

    /** Android Auto on the centre screen (K3663), and the cluster of an RS3: said, and nothing on the screens is touched. */
    @Test fun videoFromTheDecoderIsSaid() {
        fresh("3"); sh("echo 16 59 > /tmp/dm_front; echo 59 > /tmp/dm_video")
        assertTrue("on the phone" in assertFailsWith<Problem> { screens.centre() }.message!!)
        assertTrue(screens.cluster().shows(3))
        fresh("3"); sh("echo 3 > /tmp/dm_video")
        assertTrue("newer build" in assertFailsWith<Problem> { screens.cluster() }.message!!)
        assertEquals("", sh("grep -v '^g' /tmp/dm_calls; ls /tmp/clustermap-shot.* 2>/dev/null"))
    }

    /** There ClusterMap's player hands over the phone's own picture, some time after it was asked. */
    @Test fun videoFromTheDecoderComesFromThePlayer() {
        val video = ByteArray(200_000) { (it * 7 + it / 251).toByte() }
        fun player(says: String) = sh("sh -c 'while [ ! -f /tmp/clustermap-shot.ask ]; do sleep 0.1; done; rm /tmp/clustermap-shot.ask; sleep 3; cp /tmp/shot_video /tmp/clustermap-shot.h264; echo $says > /tmp/clustermap-shot.ready' < /dev/null > /dev/null 2>&1 &")
        connect().use { it.run("cat > /tmp/shot_video", video) }
        fresh("3"); sh("echo 3 > /tmp/dm_video; rm -f /tmp/clustermap-shot.*")
        player("200000 1920 1080 240 312 1440 455")
        screens.cluster().sent!!.let {
            assertTrue(it.h264.contentEquals(video))
            assertEquals(listOf(1920, 1080), listOf(it.width, it.height))
            assertEquals(Screens.Part(240, 312, 1440, 455), it.part)
        }
        assertEquals("", sh("grep -v '^g' /tmp/dm_calls; ls /tmp/clustermap-shot.* 2>/dev/null"))
        player("200001 1920 1080 240 312 1440 455")
        assertTrue("whole" in assertFailsWith<Problem> { screens.cluster() }.message!!)
    }

    /** Through the unit's own service, never while something runs, nothing left behind, and a unit that stays up is not called restarted. */
    @Test fun theUnitRestarts() {
        sh("rm -f /tmp/on_* /tmp/ooc_* /tmp/clustermap_app_*; echo half > /tmp/clustermap_app_install.txt")
        assertTrue("busy" in assertFailsWith<Problem> { map.restart() }.message!!)
        sh("rm -f /tmp/clustermap_app_*; mv /dev/ooc /dev/ooc.gone")
        assertTrue("no way to restart" in assertFailsWith<Problem> { map.restart() }.message!!)
        sh("mv /dev/ooc.gone /dev/ooc; mkdir -p /net/rcc/dev/shmem; : > /net/rcc/dev/shmem/flash.mib")
        assertTrue("M.I.B." in assertFailsWith<Problem> { map.restart() }.message!!)
        sh("rm /net/rcc/dev/shmem/flash.mib")
        assertEquals("", sh("cat /tmp/ooc_calls 2>/dev/null"))
        val clean = "ls /etc/ooc.allow.reset 2>/dev/null; touch /mnt/system/x 2>/dev/null && echo writable"
        assertTrue("did not restart" in assertFailsWith<Problem> { map.restart() }.message!!)
        assertEquals("", sh(clean))
        sh(": > /tmp/ooc_restarts")
        map.restart()
        Thread.sleep(6_000)
        assertEquals("hmi-sys-reset\nhmi-sys-reset", sh("cat /tmp/ooc_calls; rm -f /tmp/ooc_*"))
        assertEquals("", sh(clean))
        assertEquals("", sh("cat /tmp/on_calls 2>/dev/null")) // never the flashing tool
    }

    /** The RS3's cluster is wider than the centre screen: the map alone, and it is said that a part is missing. */
    @Test fun mapWiderThanTheCentreScreen() {
        fresh("20 102 101 33"); sh(": > /tmp/dm_wide")
        screens.cluster().let { assertTrue(it.part && it.ownMap && it.shows(33)) }
        assertEquals("33", sh("cat /tmp/dm_ctx99"))
        assertEquals("24", centreShows())
        assertEquals("", sh("ls /tmp/mib2companion.png 2>/dev/null"))
    }

    /** An RS3 takes its cluster directly, moved to the left: both pictures come, for the app to join. */
    @Test fun clusterTakenDirectly() {
        for (display in listOf(4, 1)) {
            fresh("20 102 101 33"); sh(": > /tmp/dm_wide; echo $display > /tmp/dm_direct")
            screens.cluster().let { assertTrue(it.part && it.ownMap && it.shows(33) && it.cluster.contentEquals(drawn("cluster"))) }
            assertEquals("24", centreShows())
        }
    }

    @Test fun centreScreenComesBackWhenSwitchingBackDoesNothing() {
        fresh("3"); sh(": > /tmp/dm_stuck")
        screens.cluster()
        assertEquals("24", centreShows())
    }

    @Test fun centreScreenComesBackWhenTheConnectionIsLost() {
        fresh("3")
        val before = sockets.size
        val cut = java.util.concurrent.atomic.AtomicBoolean()
        Thread {
            for (i in 1..400) {
                if (sockets.size > before && sh("cat /tmp/dm_centre 2>/dev/null") == "99") { cut.set(true); sockets.toList().forEach { it.close() }; break }
                Thread.sleep(20)
            }
        }.start()
        assertEquals(Car.LOST, assertFailsWith<Problem> { screens.cluster() }.message)
        assertTrue(cut.get(), "not cut while the centre screen was switched")
        for (i in 1..40) if (centreShows() != "24") Thread.sleep(500)
        assertEquals("24", centreShows())
    }

    @Test fun clusterWithoutAMapIsSaid() {
        fresh("''")
        assertTrue("shows no map" in assertFailsWith<Problem> { screens.cluster() }.message!!)
    }

    /** Whether the car's storage takes a write. */
    private fun state() = sh("if ( : > /mnt/app/.probe ) 2>/dev/null; then rm -f /mnt/app/.probe; echo rw; else echo ro; fi")
}
