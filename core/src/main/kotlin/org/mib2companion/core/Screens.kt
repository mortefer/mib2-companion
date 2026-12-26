package org.mib2companion.core

/**
 * Pictures of the car's screens, taken with the factory's own dmdt tool and
 * kept in the unit's /tmp only until they are fetched: no SD card is used.
 *
 * dmdt takes a picture of the centre screen, and of no other: asked for the
 * cluster it does nothing, without a word (K3663). So the cluster's window is
 * put on the centre screen for a moment, which is also how the factory's own
 * scripts show something there (sc, then sb).
 *
 * Video that the unit's decoder puts on the screen by itself is in no
 * picture: dmdt has no pixels of it, only a hole. On some cars that is the
 * phone's map in the cluster, and everywhere Android Auto on the centre screen.
 */
class Screens(private val connect: () -> Car, private val say: (String) -> Unit) {
    /** [ownMap]: the cluster showed the car's own map, not the phone's. */
    class Picture(val png: ByteArray, val ownMap: Boolean = false)

    /** The car's own menus and map. */
    fun centre(): Picture = connect().use { car ->
        val windows = displays(car).firstOrNull()?.windows ?: throw Problem(SILENT)
        say("The centre screen shows windows ${windows.joinToString(" ")}.")
        if (video(car, windows)) throw Problem(
            "The centre screen shows a video, such as Android Auto. This app can only take pictures of the car's own screens.\n\n" +
                "The phone can take one of Android Auto: turn on Android Auto's developer settings, and its notification on the phone has a screenshot link while it is connected."
        )
        shoot(car, emptyList())
        Picture(fetch(car))
    }

    fun cluster(): Picture = connect().use { car ->
        val all = displays(car)
        val centre = all.firstOrNull() ?: throw Problem(SILENT)
        val windows = all.getOrNull(1)?.windows ?: throw Problem("This car has no map screen in the cluster.")
        if (windows.isEmpty()) throw Problem("The cluster shows no map at the moment. Switch it to the map view and try again.")
        say("The cluster shows window ${windows.joinToString(" ")}.")
        if (video(car, windows)) throw Problem("This car's video decoder puts the phone's map on the cluster by itself. The car cannot take a picture of that.")
        Picture(byWindow(car, windows, centre), ownMap = CAR_MAP in windows)
    }

    /** Whether one of [windows] is video that dmdt has no pixels of. */
    private fun video(car: Car, windows: List<Int>): Boolean {
        val direct = streams(car.run("$DMDT; run gd", terminal = true).text).filter { it in windows }
        if (direct.isNotEmpty()) say("Window ${direct.joinToString(" ")} is video straight from the decoder.")
        return direct.isNotEmpty()
    }

    /** Shows [windows] on the centre screen for a moment, takes that, and goes back to [before]. */
    private fun byWindow(car: Car, windows: List<Int>, before: Display): ByteArray {
        say("Putting ${windows.joinToString(" ")} on the centre screen for a moment...")
        try {
            shoot(car, windows)
        } finally {
            // It went back already. Where that did nothing, go to what was there before.
            if (displays(car).firstOrNull()?.context == CONTEXT) {
                say("The centre screen did not go back by itself; switching it.")
                car.run("$TOOL; run sc 0 ${before.context} > /dev/null 2>&1")
            }
        }
        return fetch(car)
    }

    /** What the unit shows on one display; the uppermost window first. */
    class Display(val context: Int, val windows: List<Int>)

    private fun displays(car: Car): List<Display> {
        val r = car.run("$DMDT; run gs", terminal = true)
        if (r.code == NO_TOOL) throw Problem(NOT_HERE)
        return parse(r.text).also { if (it.isEmpty()) say("The car said: ${r.text.trim().ifEmpty { "nothing" }}") }
    }

    /**
     * Takes the centre screen, as it is or with [windows] on it for a moment. In
     * one go, which a lost connection does not stop: the screen always goes back.
     */
    private fun shoot(car: Car, windows: List<Int>) {
        val show = if (windows.isEmpty()) ":" else "run dc $CONTEXT ${windows.joinToString(" ")}; run sc 0 $CONTEXT; sleep 1"
        val back = if (windows.isEmpty()) ":" else "run sb 0"
        val r = car.run(
            """
            trap '' 1 13 15
            $TOOL
            rm -f $FILE
            { $show
            run ts 0 $FILE
            O=; N=0
            while [ ${'$'}N -lt 20 ]; do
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
        if (r.code != 0) throw Problem("The car did not take the picture. Try again.")
    }

    private fun fetch(car: Car): ByteArray {
        val png = car.run("cat $FILE").bytes
        car.run("rm -f $FILE")
        say("${png.size} bytes from the car.")
        if (!whole(png)) throw Problem("The picture did not arrive whole. Try again.")
        return png
    }

    companion object {
        private const val FILE = "/tmp/mib2companion.png"
        private const val FLUSH = "/mnt/app/eso/lib/gal_dualscreen/libdmdt_flush.so"
        /** Free on every unit seen; the example in dmdt's own help. */
        private const val CONTEXT = 99
        /** The factory's own cluster map. */
        private const val CAR_MAP = 33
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
            Display(context.groupValues[1].toInt(), Regex("(?m)^\\s+(\\d+) \\(").findAll(d, context.range.last).map { it.groupValues[1].toInt() }.toList())
        }

        /** The windows in dmdt's "gd" text that are streams without a buffer. */
        fun streams(gd: String): List<Int> = Regex("(?m)^\\s+(\\d+)\\s+stream\\s+\\d+\\s*x\\s*\\d+\\s+0\\s").findAll(gd).map { it.groupValues[1].toInt() }.toList()

        private fun whole(png: ByteArray) = png.size > 20 && png.copyOfRange(1, 4).decodeToString() == "PNG" &&
            png.copyOfRange(png.size - 8, png.size - 4).decodeToString() == "IEND"
    }
}
