package org.mib2companion.core

import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * An MMI-Reskin zip, read and checked on the phone: the same one that goes on a card.
 * [keep]: what a light zip leaves out because it rarely changes, by its path in
 * [Reskin.DIR]; that stays as it is in the car.
 */
class ReskinBuild private constructor(val version: String, val trains: List<String>, val files: Map<String, ByteArray>, val menu: ByteArray, val keep: List<String>) {
    companion object {
        private const val UNIT = "MmiReskin/unit/"
        private const val LIST = "${UNIT}files.lst"
        /** At the top of the zip, one path per line. */
        private const val KEEP = "keep.lst"

        fun fits(all: Map<String, ByteArray>) = all.keys.any { it.startsWith("MmiReskin/") }

        fun from(all: Map<String, ByteArray>): ReskinBuild {
            fun need(n: String) = all[n] ?: throw Problem("This MMI-Reskin zip is incomplete ($n is missing). Choose a newer one.")
            // The package's own list: name and size of each file for the unit.
            val files = need(LIST).decodeToString().lines().filter { it.isNotBlank() }.associate { l ->
                val (name, size) = l.split(' ').takeIf { it.size == 2 } ?: throw Problem("This MMI-Reskin zip is damaged.")
                if (name.any { !it.isLetterOrDigit() && it !in "._-" } || name.startsWith(".")) throw Problem("This MMI-Reskin zip is damaged.")
                name to need(UNIT + name).also { if (it.size.toString() != size) throw Problem("This MMI-Reskin zip is damaged ($name).") }
            }
            fun text(n: String) = files[n]?.decodeToString()?.trim().orEmpty().ifEmpty { throw Problem("This MMI-Reskin zip is incomplete ($n is missing). Choose a newer one.") }
            for (n in listOf("run.sh", "stop.sh", "result.sh", "uninstall.sh")) text(n)
            // What the zip does have is new, and comes in the place of the car's.
            val keep = all[KEEP]?.decodeToString().orEmpty().lines().map { it.trim() }.filter { it.isNotEmpty() && it !in files }.distinct()
            for (k in keep) if (k.any { !it.isLetterOrDigit() && it !in "._-/" } || k.split('/').any { it.isEmpty() || it.startsWith(".") || it.startsWith("-") }) throw Problem("This MMI-Reskin zip is damaged ($KEEP).")
            return ReskinBuild(text("version.txt").lines().first(), text("trains.txt").lines().map { it.trim() }.filter { it.isNotEmpty() }, files, need("MmiReskin/GEM/mmi-reskin.esd"), keep)
        }
    }
}

/**
 * MMI-Reskin on the car. Its own scripts run, stop and remove it; this puts
 * the files where its card installer (final/setup.sh) puts them. It shares
 * nothing with ClusterMap in the car, and needs no restart: only its page in
 * the green menu is read at the next one.
 */
class Reskin(private val connect: () -> Car, private val say: (String) -> Unit, private val step: (ClusterMap.Step) -> Unit = {}, private val progress: (Int, Int) -> Unit = { _, _ -> }) {
    /** Returns what [build] counts on the car to have, and is not there. */
    fun install(build: ReskinBuild): List<String> = connect().use { car ->
        step(ClusterMap.Step.CHECK)
        val train = ClusterMap({ car }, say).info(car).train
        if (build.trains.none { it in train }) throw Problem("This MMI-Reskin is for ${build.trains.joinToString(" and ")} only. This car has $train.")
        ClusterMap.idle(car)
        if (car.run("[ -f $DIR/stop.sh ]").code == 0) car.run("sh $DIR/stop.sh")
        step(ClusterMap.Step.COPY)
        say("Copying MMI-Reskin ${build.version} to the car...")
        val missing: List<String>
        try {
            if (car.run("mount -uw /mnt/app; rm -rf $NEW; mkdir $NEW").code != 0) throw Problem("Could not write in the car. $UNCHANGED")
            var done = 0
            for ((name, data) in build.files + (MENU to build.menu)) {
                progress(done++, build.files.size + 1)
                if (!car.write("$NEW/$name", data, say)) throw Problem("Could not write $name in the car. $UNCHANGED")
            }
            // A unit without the green menu's folder does without the page.
            val placed = car.run(swap(build.keep))
            if (placed.code != 0) {
                say("The car said (${placed.code}): ${placed.text.trim().ifEmpty { "nothing" }}")
                throw Problem("Could not put it in place in the car. Try again.")
            }
            progress(done, done)
            val there = placed.text.lines().map { it.trim() }.filter { it.startsWith(STAYED) }.map { it.removePrefix(STAYED) }
            there.forEach { say("Kept in the car: $it") }
            missing = build.keep - there.toSet()
            missing.forEach { say("Not in this zip, and not in the car: $it") }
        } catch (e: Problem) {
            // On a connection of its own: the first may be the thing that failed.
            try { connect().use { it.run("trap '' 1 13; mount -uw /mnt/app; rm -rf $NEW; sync; mount -ur /mnt/app") } } catch (_: Exception) { say("The car's storage may still be writable until its next restart.") }
            throw e
        }
        car.run("sync; mount -ur /mnt/app")
        say("In the car: $DIR")
        missing
    }

    /**
     * The new folder in the place of the old one, with [keep] taken over from it. In one
     * go, which a lost connection does not stop. Meanwhile those wait in [KEPT], as with
     * its card installer: after a power cut the next installation finds them, either way.
     */
    private fun swap(keep: List<String>): String {
        val page = "if [ -d $PAGES ]; then cp $NEW/$MENU $PAGES/$MENU || exit 1; fi; rm -f $NEW/$MENU"
        val turn = "rm -rf $DIR && mv $NEW $DIR || exit 1"
        val job = if (keep.isEmpty()) "$page; $turn; rm -rf $KEPT" else {
            val names = keep.joinToString(" ") { quoted(it) }
            val dirs = keep.map { it.substringBeforeLast('/', "") }.distinct().flatMap { d -> listOf(KEPT, NEW).map { quoted(if (d.isEmpty()) it else "$it/$d") } }.joinToString(" ")
            "$page; mkdir -p $dirs || exit 1; " +
                // Without version.txt, which its card installer copies last, that one was cut off: the file may be half a one.
                "if [ -s $DIR/version.txt ]; then for N in $names; do if [ -f \"$DIR/\$N\" ] && [ -s \"$DIR/\$N\" ]; then mv -f \"$DIR/\$N\" \"$KEPT/\$N\" || exit 1; fi; done; fi; " +
                "$turn; " +
                "for N in $names; do if [ -f \"$KEPT/\$N\" ]; then mv -f \"$KEPT/\$N\" \"$DIR/\$N\" || exit 1; chmod 755 \"$DIR/\$N\"; echo \"$STAYED\$N\"; fi; done; rm -rf $KEPT"
        }
        return "trap '' 1 13 15; mount -uw /mnt/app; ( $job ) 2>&1; R=\$?; sync; mount -ur /mnt/app; exit \$R"
    }

    /** Its own script first, which also ends the test; then whatever is left, so that a broken copy goes too. */
    fun uninstall() = connect().use { car ->
        ClusterMap.idle(car)
        step(ClusterMap.Step.RUN)
        val own = car.run("trap '' 1 13; [ -f $DIR/uninstall.sh ] && sh $DIR/uninstall.sh").text.lines().filter { it.isNotBlank() }
        own.forEach(say)
        if (REMOVED !in own) {
            say("Its own script did not take it off; the app does it.")
            car.run("trap '' 1 13; slay -f mmi3d; mount -uw /mnt/app; rm -rf $DIR $NEW $KEPT; rm -f $PAGES/$MENU $CONF $CONF.new /tmp/mmi-reskin.*; sync; mount -ur /mnt/app")
        }
        // An older version's script does not know it.
        car.run("trap '' 1 13; if [ -e $KEPT ]; then mount -uw /mnt/app; rm -rf $KEPT; sync; mount -ur /mnt/app; fi")
        val left = car.run("for f in $ALL; do if [ -e \"\$f\" ]; then echo \"\$f\"; fi; done").text.trim()
        if (left.isNotEmpty()) throw Problem("Still in the car: ${left.replace('\n', ' ')}. Restart the unit and remove it again.")
        say("Nothing of it is left in the car.")
    }

    /**
     * Starts the 3D test and waits for its result. It runs by itself in the car:
     * a lost connection or a closed app changes nothing, and it ends itself.
     */
    fun test(smooth: Boolean): List<String> {
        connect().use { car ->
            ClusterMap.idle(car)
            val r = car.run("trap '' 1 13; sh $DIR/run.sh${if (smooth) " smooth" else ""}")
            if (r.code != 0) throw Problem(r.text.trim().ifEmpty { "The test did not start." })
        }
        step(ClusterMap.Step.RUN)
        say("The test is running on the centre screen.")
        val end = System.nanoTime() + LIMIT_NS
        var lost = false
        while (System.nanoTime() < end) {
            try {
                connect().use { car ->
                    if (lost) say("Connected again.")
                    lost = false
                    while (System.nanoTime() < end) {
                        if (car.run(RUNNING).code != 0) return result(car)
                        Thread.sleep(700)
                    }
                }
            } catch (e: Problem) {
                if (!lost) say("${e.message} The test ends by itself; connecting again...")
                lost = true
                Thread.sleep(2_000)
            }
        }
        throw Problem("No result from the car. If the screen still shows the test, tap Stop, or restart the unit.")
    }

    fun result(): List<String> = connect().use(::result)

    private fun result(car: Car) = car.run("sh $DIR/result.sh").text.lines().dropLastWhile { it.isBlank() }.also { it.forEach(say) }

    /**
     * What it wrote since the unit's last start, its choices and how it stands, as a zip in [to]. Only reads.
     * Nothing of the interface's start file goes in but whether our line is there: other lines may name the car.
     */
    fun logs(to: OutputStream): Int = connect().use { car ->
        step(ClusterMap.Step.COLLECT)
        val state = car.run(STATE).bytes
        val names = car.run("for f in /tmp/mmi-reskin.* $CONF; do if [ -f \"\$f\" ]; then echo \"\$f\"; fi; done").text.lines().filter { it.startsWith("/") }
        step(ClusterMap.Step.FETCH)
        ZipOutputStream(to).use { zip ->
            fun put(name: String, data: ByteArray) { zip.putNextEntry(ZipEntry(name)); zip.write(data); zip.closeEntry() }
            put("state.txt", state)
            names.forEachIndexed { i, n ->
                progress(i, names.size)
                put(n.substringAfterLast('/'), car.run("cat ${quoted(n)}").bytes)
            }
        }
        progress(names.size, names.size)
        names.size + 1
    }

    /** Ends the test and brings the old picture back. */
    fun stop() = connect().use { car ->
        val r = car.run("trap '' 1 13; sh $DIR/stop.sh")
        if ("MMIRESKIN_STOPPED" !in r.text) throw Problem(r.text.trim().ifEmpty { "The car did not stop it. Restart the unit." })
    }

    companion object {
        const val DIR = "/mnt/app/mmi-reskin"
        private const val NEW = "$DIR.new"
        /** Only there when an installation was cut off; the card installer uses the same one. */
        private const val KEPT = "$DIR.kept"
        private const val STAYED = "kept "
        private const val PAGES = "/mnt/app/eso/hmi/engdefs"
        private const val MENU = "mmi-reskin.esd"
        private const val CONF = "$DIR.conf"
        /** Everything it puts in the car. */
        const val ALL = "$DIR $NEW $KEPT $PAGES/$MENU $CONF"
        const val DAMAGED = "damaged"
        private const val REMOVED = "MMIRESKIN_REMOVED"
        private const val UNCHANGED = "Nothing was installed; try again."
        private const val RUNNING = "[ -s /tmp/mmi-reskin.busy ] && kill -0 `cat /tmp/mmi-reskin.busy`"
        private const val STATE = "date; echo; cat $DIR/version.txt; echo; echo 'its folder:'; ls -l $DIR; echo; " +
            "echo \"line in the start file: `grep -c mmi-reskin/MmiReskin.jar /mnt/app/eso/hmi/lsd/lsd.sh`\"; echo; " +
            "echo 'in /tmp:'; ls -l /tmp/mmi-reskin.*; echo; echo 'program:'; pidin ar | grep mmi3d | grep -v grep; pidin info; df -k /mnt/app"
        private const val LIMIT_NS = 180L * 1_000_000_000
        private val PART = Regex("""^\d (.+?): fastest ([0-9.]+) fps(?:, in step with the screen ([0-9.]+) fps)?""")

        /** What matters of a result, in a few lines; empty when it did not run through. */
        fun summary(result: List<String>): List<String> {
            fun whole(s: String) = Math.round(s.toDouble()).toString()
            val parts = result.mapNotNull { PART.find(it) }.map { m ->
                val (name, fastest, paced) = m.destructured
                "$name: " + if (paced.isEmpty()) "${whole(fastest)} fps" else "${whole(paced)} fps (fastest ${whole(fastest)})"
            }
            val memory = result.firstOrNull { it.startsWith("least free memory ") }?.let { "Least free memory: " + it.removePrefix("least free memory ") }
            return parts + listOfNotNull(memory.takeIf { parts.isNotEmpty() })
        }

        /** A line about memory may come after it. */
        fun ok(result: List<String>) = result.any { it.trim() == "DONE" }
        fun stopped(result: List<String>) = result.any { it.trim() == "STOPPED" }
    }
}
