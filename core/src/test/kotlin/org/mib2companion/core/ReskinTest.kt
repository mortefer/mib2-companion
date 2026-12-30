package org.mib2companion.core

import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import java.io.File
import java.net.Socket
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** MMI-Reskin against the stand-in car of testcar/run.sh, with the package beside this repo; skipped without them. */
class ReskinTest {
    private val port = System.getenv("CAR_PORT")?.toIntOrNull() ?: 0
    private val zip = System.getenv("CAR_RESKIN").orEmpty()
    private val key by lazy { File(System.getenv("CAR_KEY")).readBytes() }
    private val files by lazy { File(zip).inputStream().use(Build::unzip) }
    private val build by lazy { ReskinBuild.from(files) }
    private val said = java.util.concurrent.CopyOnWriteArrayList<String>()
    private val sockets = java.util.concurrent.CopyOnWriteArrayList<Socket>()
    private fun connect() = Car.connect("127.0.0.1", key, port) { Socket().also { sockets += it } }
    private val reskin = Reskin(::connect, { println(it); said += it })
    private val map = ClusterMap(::connect, {})
    private fun sh(c: String) = connect().use { it.run(c).text.trim() }
    private fun tree() = sh("for f in `find /mnt/app -type f`; do echo \"\$f `/simtools/md5sum < \$f`\"; done | /simtools/sort")
    private val readOnly get() = "ro" in sh("/simtools/mount.real | grep ' /mnt/app '").substringAfter('(').split(',', ')')
    private var before = ""

    @Before fun car() {
        assumeTrue(port != 0 && zip.isNotEmpty())
        sh("mount -uw /mnt/app; mkdir -p /mnt/app/eso/hmi/engdefs; echo x > /mnt/app/eso/content.kzb; rm -rf ${Reskin.ALL}; mount -ur /mnt/app; rm -f /tmp/dm_* /tmp/mmi-reskin.*")
        before = tree()
    }

    @After fun gone() { if (port != 0 && zip.isNotEmpty()) sh("rm -f /tmp/dm_* /tmp/mmi-reskin.*") }

    /** The unit's program in short: [seconds] on the screen, unless it is told to end. */
    private fun fake(seconds: Int, end: String = "DONE") = connect().use {
        it.run("mount -uw /mnt/app; cat > ${Reskin.DIR}/mmi3d; mount -ur /mnt/app", """
            #!/bin/sh
            trap 'echo STOPPED; exit 0' 15
            : > /tmp/mmi-reskin.ready
            while [ ! -f /tmp/mmi-reskin.go ]; do sleep 0.2; done
            cat /tmp/dm_centre > /tmp/dm_test
            N=0; while [ ${'$'}N -lt $seconds ]; do sleep 1; N=`expr ${'$'}N + 1`; done
            echo "1 Car only: fastest 95.4 fps, in step with the screen 59.7 fps, worst wait 17 ms"
            echo "least free memory 212.5 MB"
            echo $end
            echo "closed: free memory 1125.2 MB"
        """.trimIndent().toByteArray())
    }

    @Test fun installRunAndRemove() {
        assertNull(map.info().reskin)
        reskin.install(build)
        assertEquals(build.version, map.info().reskin)
        assertEquals((build.files.keys).sorted(), sh("ls ${Reskin.DIR}").lines().sorted())
        assertTrue(readOnly)
        assertEquals(before, tree().lines().filter { "mmi-reskin" !in it }.joinToString("\n"), "nothing else changed")
        fake(2)
        val r = reskin.test(false)
        assertTrue(Reskin.ok(r))
        assertEquals("99", sh("cat /tmp/dm_test"))
        assertEquals("24", sh("cat /tmp/dm_centre"), "the old picture is back")
        assertEquals(listOf("Car only: 60 fps (fastest 95)", "Least free memory: 212.5 MB"), Reskin.summary(r))
        assertEquals(r, reskin.result())
        reskin.install(build) // over itself
        reskin.uninstall()
        assertNull(map.info().reskin)
        assertEquals(before, tree()); assertTrue(readOnly)
    }

    @Test fun logsAreFetched() {
        reskin.install(build)
        connect().use { it.run("mount -uw /mnt/app; echo MMIRESKIN_COLOUR=blue > ${Reskin.DIR}.conf; mount -ur /mnt/app; cat > /tmp/mmi-reskin.java.log", "5 listening\n".toByteArray()); it.run("head -c 200000 /dev/urandom > /tmp/mmi-reskin.menu.log") }
        val was = tree(); val out = java.io.ByteArrayOutputStream()
        val n = reskin.logs(out)
        val got = Build.unzip(out.toByteArray().inputStream())
        assertEquals(n, got.size); assertEquals("5 listening\n", got.getValue("mmi-reskin.java.log").decodeToString()); assertEquals(200000, got.getValue("mmi-reskin.menu.log").size)
        assertEquals("MMIRESKIN_COLOUR=blue\n", got.getValue("mmi-reskin.conf").decodeToString())
        got.getValue("state.txt").decodeToString().let { assertTrue(build.version in it && "MmiReskin.jar" in it && "in /tmp:" in it, it) }
        assertEquals(was, tree(), "only read"); assertTrue(readOnly)
        reskin.uninstall(); assertEquals(before, tree(), "the choices go too")
    }

    @Test fun stopsWhileItRuns() {
        reskin.install(build); fake(60)
        var r = listOf<String>()
        val t = thread { r = reskin.test(true) }
        while (sh("cat /tmp/dm_test 2>/dev/null").isEmpty()) Thread.sleep(200)
        reskin.stop()
        t.join(20_000)
        assertTrue(!t.isAlive && Reskin.stopped(r), "$r")
        assertEquals("24", sh("cat /tmp/dm_centre"))
    }

    @Test fun aLostConnectionChangesNothing() {
        reskin.install(build); fake(6)
        var r = listOf<String>()
        val t = thread { r = reskin.test(false) }
        while (sh("cat /tmp/dm_test 2>/dev/null").isEmpty()) Thread.sleep(200)
        sockets.toList().forEach { it.close() }
        t.join(40_000)
        assertTrue(Reskin.ok(r), "$r"); assertTrue(said.any { "connecting again" in it })
        assertEquals("24", sh("cat /tmp/dm_centre"))
    }

    /** Whatever is wrong with the copy in the car, it all goes. */
    @Test fun aBrokenCopyIsRemoved() {
        for (how in listOf("rm ${Reskin.DIR}/uninstall.sh ${Reskin.DIR}/version.txt", "rm ${Reskin.DIR}/*", "echo 'if ((( \"' > ${Reskin.DIR}/uninstall.sh", "mv ${Reskin.DIR} ${Reskin.DIR}.new", "rm -rf ${Reskin.DIR}")) {
            reskin.install(build)
            sh("mount -uw /mnt/app; $how; mount -ur /mnt/app")
            assertTrue(map.info().reskin != null, how)
            reskin.uninstall()
            assertNull(map.info().reskin, how)
            assertEquals(before, tree(), how); assertTrue(readOnly, how)
        }
    }

    @Test fun halfACopyIsNotLeftBehind() {
        val bad = Reskin({ connect() }, { }, progress = { done, _ -> if (done == 4) sockets.toList().forEach { it.close() } })
        assertFailsWith<Problem> { bad.install(build) }
        assertEquals(before, tree()); assertTrue(readOnly)
    }

    @Test fun anotherCarIsRefused() {
        val other = ReskinBuild.from(files.toMutableMap().apply {
            put("MmiReskin/unit/trains.txt", "MHI2_ER_XXX\n".toByteArray())
            put("MmiReskin/unit/files.lst", getValue("MmiReskin/unit/files.lst").decodeToString().replace(Regex("trains.txt \\d+"), "trains.txt 12").toByteArray())
        })
        assertTrue("only" in assertFailsWith<Problem> { reskin.install(other) }.message!!)
        assertEquals(before, tree())
    }

    @Test fun theZipIsChecked() {
        assertTrue(ReskinBuild.fits(files)); assertTrue(!ReskinBuild.fits(File(System.getenv("CAR_ZIP")).inputStream().use(Build::unzip)))
        assertFailsWith<Problem> { ReskinBuild.from(files - "MmiReskin/unit/mmi3d") }
        assertFailsWith<Problem> { ReskinBuild.from(files + ("MmiReskin/unit/mmi3d" to ByteArray(9))) }
        assertFailsWith<Problem> { ReskinBuild.from(files + ("MmiReskin/unit/files.lst" to "../x 1\n".toByteArray())) }
    }
}
