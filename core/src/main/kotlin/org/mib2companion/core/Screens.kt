package org.mib2companion.core

/**
 * Pictures of the car's screens, taken with the factory's own dmdt tool and
 * kept in the unit's /tmp only until they are fetched: no SD card is used.
 *
 * dmdt takes a picture of the centre screen, and of no other: asked for the
 * cluster it does nothing, without a word (K3663). So the cluster's window is
 * put on the centre screen for a moment, which is also how the factory's own
 * scripts show something there (sc, then sb). A map bigger than the centre
 * screen loses its right part that way (RS3, P5089). There dmdt does take the
 * cluster itself, at its full size, but with the map moved left: 476 of its
 * 1440 columns are missing and as many are black on the right (2026-12-27).
 * The two together hold the whole map.
 *
 * Video that the unit's decoder puts on the screen by itself is in no
 * picture: dmdt has no pixels of it, only a hole. Everywhere that is Android
 * Auto on the centre screen, and on some cars the phone's map in the cluster
 * (RS3). There ClusterMap's player hands over the next whole picture that the
 * phone sends (its player/shot.h), and nothing on any screen changes.
 */
class Screens(private val connect: () -> Car, private val say: (String) -> Unit) {
    /**
     * [ownMap]: the cluster showed the car's own map, not the phone's. [part]: only its top left, as much as the
     * centre screen holds; [cluster] is then the cluster as dmdt took it, if it did, with what is missing. [sent]: the
     * phone's picture instead of [png]. [phoneRuns]: the car's own map shows although ClusterMap draws the phone's.
     */
    class Picture(val png: ByteArray, val ownMap: Boolean = false, val part: Boolean = false, val cluster: ByteArray? = null, val sent: Sent? = null, val phoneRuns: Boolean = false)

    /** One picture as the phone sent it, H.264, [width] x [height]; the cluster shows [part] of it. */
    class Sent(val h264: ByteArray, val width: Int, val height: Int, val part: Part)
    data class Part(val left: Int, val top: Int, val width: Int, val height: Int)

    /** The car's own menus and map. */
    fun centre(): Picture = connect().use { car ->
        val windows = displays(car).firstOrNull()?.windows ?: throw Problem(SILENT)
        say("The centre screen shows windows ${windows.joinToString(" ")}.")
        if (video(clients(car), windows)) throw Problem(
            "The centre screen shows a video, such as Android Auto. This app can only take pictures of the car's own screens.\n\n" +
                "The phone can take one of Android Auto: turn on Android Auto's developer settings, and its notification on the phone has a screenshot link while it is connected."
        )
        if (!shoot(car, emptyList())) throw Problem(NOT_TAKEN)
        Picture(fetch(car))
    }

    fun cluster(): Picture = connect().use { car ->
        val all = displays(car)
        val centre = all.firstOrNull() ?: throw Problem(SILENT)
        val windows = all.getOrNull(1)?.windows ?: throw Problem("This car has no map screen in the cluster.")
        if (windows.isEmpty()) throw Problem("The cluster shows no map at the moment. Switch it to the map view and try again.")
        say("The cluster shows window ${windows.joinToString(" ")}.")
        val gd = clients(car)
        if (video(gd, windows)) return@use Picture(ByteArray(0), sent = sent(car))
        val ownMap = CAR_MAP in windows
        val runs = ownMap && car.run("pidin ar 2>/dev/null | grep stream-player | grep -v grep > /dev/null").code == 0
        if (ownMap) say("That is the car's own map; ClusterMap ${if (runs) "draws the phone's map, but it is not shown" else "has no map from a phone"}.")
        val (map, size) = sizes(gd).filterKeys { it in windows }.maxByOrNull { it.value.width * it.value.height } ?: return@use Picture(byWindow(car, windows, centre), ownMap, phoneRuns = runs)
        if (size.width <= centre.size.width && size.height <= centre.size.height) return@use Picture(byWindow(car, windows, centre), ownMap, phoneRuns = runs)
        say("The map is ${size.width} x ${size.height}, the centre screen ${centre.size.width} x ${centre.size.height}.")
        val whole = direct(car, size)
        // Without the smaller windows beside the map: they would lie on top of it here.
        Picture(byWindow(car, listOf(map), centre), ownMap, part = true, cluster = whole, phoneRuns = runs)
    }

    /** Asks ClusterMap's player for the phone's next whole picture. */
    private fun sent(car: Car): Sent {
        say("The map comes straight from the phone's video: asking ClusterMap for a picture of it...")
        car.run("rm -f $SHOT.ready $SHOT.h264; : > $SHOT.ask")
        var seen = false
        for (i in 1..SEEN_TRIES) if (!seen) { seen = car.run("sleep 1; [ ! -f $SHOT.ask ]").code == 0 }
        if (!seen) {
            car.run("rm -f $SHOT.ask")
            throw Problem(OLD_PLAYER)
        }
        say("Waiting for the phone to send a whole picture; it does that at least every minute or so.")
        val end = System.nanoTime() + WHOLE_NS
        while (System.nanoTime() < end) {
            val w = car.run("sleep 1; cat $SHOT.ready 2>/dev/null").text.trim().split(' ').mapNotNull { it.toIntOrNull() }
            if (w.size != 7) continue
            val video = car.run("cat $SHOT.h264").bytes
            car.run("rm -f $SHOT.ready $SHOT.h264")
            say("${video.size} bytes from the car: ${w[1]} x ${w[2]}, shown ${w[5]} x ${w[6]} at ${w[3]}, ${w[4]}.")
            if (video.size != w[0]) throw Problem(NOT_WHOLE)
            return Sent(video, w[1], w[2], Part(w[3], w[4], w[5], w[6]))
        }
        throw Problem("The phone did not send a whole picture in time. Try again.")
    }

    /** The cluster as it is, where dmdt does take it; it is known to be that by its size. */
    private fun direct(car: Car, map: Size): ByteArray? {
        for (display in CLUSTER) {
            say("Asking for the cluster itself, as display $display...")
            if (!shoot(car, emptyList(), display, tries = 8)) { say("Nothing came."); continue }
            val png = fetch(car)
            val size = size(png)
            say("It is ${size.width} x ${size.height}.")
            if (size.width >= map.width) return png
        }
        return null
    }

    private fun clients(car: Car) = car.run("$DMDT; run gd", terminal = true).text

    /** Whether one of [windows] is video that dmdt has no pixels of. */
    private fun video(gd: String, windows: List<Int>): Boolean {
        val direct = streams(gd).filter { it in windows }
        if (direct.isNotEmpty()) say("Window ${direct.joinToString(" ")} is video straight from the decoder.")
        return direct.isNotEmpty()
    }

    /** Shows [windows] on the centre screen for a moment, takes that, and goes back to [before]. */
    private fun byWindow(car: Car, windows: List<Int>, before: Display): ByteArray {
        say("Putting ${windows.joinToString(" ")} on the centre screen for a moment...")
        try {
            if (!shoot(car, windows)) throw Problem(NOT_TAKEN)
        } finally {
            // It went back already. Where that did nothing, go to what was there before.
            if (displays(car).firstOrNull()?.context == CONTEXT) {
                say("The centre screen did not go back by itself; switching it.")
                car.run("$TOOL; run sc 0 ${before.context} > /dev/null 2>&1")
            }
        }
        return fetch(car)
    }

    data class Size(val width: Int, val height: Int)

    /** What the unit shows on one display; the uppermost window first. */
    class Display(val context: Int, val windows: List<Int>, val size: Size)

    private fun displays(car: Car): List<Display> {
        val r = car.run("$DMDT; run gs", terminal = true)
        if (r.code == NO_TOOL) throw Problem(NOT_HERE)
        return parse(r.text).also { if (it.isEmpty()) say("The car said: ${r.text.trim().ifEmpty { "nothing" }}") }
    }

    /**
     * Takes the centre screen, as it is or with [windows] on it for a moment. In
     * one go, which a lost connection does not stop: the screen always goes back.
     * Or another [display], as it is. False when no picture came.
     */
    private fun shoot(car: Car, windows: List<Int>, display: Int = 0, tries: Int = 20): Boolean {
        val show = if (windows.isEmpty()) ":" else "run dc $CONTEXT ${windows.joinToString(" ")}; run sc 0 $CONTEXT; sleep 1"
        val back = if (windows.isEmpty()) ":" else "run sb 0"
        val r = car.run(
            """
            trap '' 1 13 15
            $TOOL
            rm -f $FILE
            { $show
            run ts $display $FILE
            O=; N=0
            while [ ${'$'}N -lt $tries ]; do
              sleep 0.5 || sleep 1
              S=`wc -c < $FILE`
              if [ -s $FILE ] && [ "${'$'}S" = "${'$'}O" ]; then break; fi
              O=${'$'}S; N=`expr ${'$'}N + 1`
            done
            $back
            } > /dev/null 2>&1
            [ -s $FILE ]
            """.trimIndent()
        )
        if (r.code == NO_TOOL) throw Problem(NOT_HERE)
        return r.code == 0
    }

    private fun fetch(car: Car): ByteArray {
        val png = car.run("cat $FILE").bytes
        car.run("rm -f $FILE")
        say("${png.size} bytes from the car.")
        if (!whole(png)) throw Problem(NOT_WHOLE)
        return png
    }

    companion object {
        private const val FILE = "/tmp/mib2companion.png"
        private const val FLUSH = "/mnt/app/eso/lib/gal_dualscreen/libdmdt_flush.so"
        /** Free on every unit seen; the example in dmdt's own help. */
        private const val CONTEXT = 99
        /** The factory's own cluster map. */
        private const val CAR_MAP = 33
        /** The cluster for dmdt: its id for "sc", then its place in "gs". */
        private val CLUSTER = listOf(4, 1)
        private const val NOT_TAKEN = "The car did not take the picture. Try again."
        private const val NOT_WHOLE = "The picture did not arrive whole. Try again."
        private const val OLD_PLAYER = "On this car the phone's map is video that only ClusterMap itself can hand over, and the ClusterMap in the car does not do that yet. It needs a newer build."
        /** Of ClusterMap's player: .ask from here, then .h264 and .ready from there. */
        private const val SHOT = "/tmp/clustermap-shot"
        private const val SEEN_TRIES = 5
        private const val WHOLE_NS = 110L * 1_000_000_000
        private const val NO_TOOL = 44
        private const val SILENT = "The car did not say what its screens show. Try again."
        private const val NOT_HERE = "This unit has no tool for screenshots."

        /** run: dmdt with a time limit, since on a Golf (P4521) it once waited for good. */
        private const val TOOL = "cd /eso && [ -f bin/apps/dmdt ] || exit $NO_TOOL; " +
            "run() { LD_LIBRARY_PATH=/eso/lib:/lib:/usr/lib IPL_CONFIG_DIR=/etc/eso/production ./bin/apps/dmdt \"\$@\" < /dev/null & " +
            "P=\$!; T=0; while kill -0 \$P 2>/dev/null; do if [ \$T -ge 40 ]; then kill -9 \$P; break; fi; " +
            "sleep 0.2 2>/dev/null || sleep 1; T=`expr \$T + 1`; done; wait \$P 2>/dev/null; }"

        /** For what dmdt says: without ClusterMap's helper that only arrives on a terminal. */
        private const val DMDT = "$TOOL; if [ -r $FLUSH ]; then LD_PRELOAD=$FLUSH; export LD_PRELOAD; fi"

        /** The displays in dmdt's "gs" text, in its order: the centre screen, then the cluster. */
        fun parse(gs: String): List<Display> = gs.split(Regex("(?m)^display \\d+:")).drop(1).mapNotNull { d ->
            val context = Regex("context id: (-?\\d+)").find(d) ?: return@mapNotNull null
            val size = Regex("size: (\\d+) x (\\d+)").find(d)?.let { Size(it.groupValues[1].toInt(), it.groupValues[2].toInt()) } ?: Size(0, 0)
            Display(context.groupValues[1].toInt(), Regex("(?m)^\\s+(\\d+) \\(").findAll(d, context.range.last).map { it.groupValues[1].toInt() }.toList(), size)
        }

        /** The windows in dmdt's "gd" text that are streams without a buffer. */
        fun streams(gd: String): List<Int> = Regex("(?m)^\\s+(\\d+)\\s+stream\\s+\\d+\\s*x\\s*\\d+\\s+0\\s").findAll(gd).map { it.groupValues[1].toInt() }.toList()

        /** The size of each window in dmdt's "gd" text. */
        fun sizes(gd: String): Map<Int, Size> = Regex("(?m)^\\s+(\\d+)\\s+window\\s+(\\d+)\\s*x\\s*(\\d+)\\s").findAll(gd)
            .associate { it.groupValues[1].toInt() to Size(it.groupValues[2].toInt(), it.groupValues[3].toInt()) }

        /** The size of a whole [png], from its header. */
        private fun size(png: ByteArray) = java.nio.ByteBuffer.wrap(png).let { Size(it.getInt(16), it.getInt(20)) }

        private fun whole(png: ByteArray) = png.size > 20 && png.copyOfRange(1, 4).decodeToString() == "PNG" &&
            png.copyOfRange(png.size - 8, png.size - 4).decodeToString() == "IEND"
    }
}
