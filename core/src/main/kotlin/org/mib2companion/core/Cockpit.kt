package org.mib2companion.core

import java.io.Closeable

/** Where a tile is drawn, in the pixels of the map's window. */
data class Box(val winW: Int, val winH: Int, val x: Int, val y: Int, val w: Int, val h: Int, val style: Int) {
    fun at(x: Int, y: Int) = copy(x = x.coerceIn(0, maxOf(0, winW - w)), y = y.coerceIn(0, maxOf(0, winH - h)))
}

/** The gaps to the window's edges, -1 for none, and the height; -1 and 0 everywhere is the tile's own place. */
data class Gaps(val left: Int, val right: Int, val top: Int, val bottom: Int, val size: Int) {
    internal val line get() = "$left $right $top $bottom $size"

    companion object {
        val OWN = Gaps(-1, -1, -1, -1, 0)

        /** From the nearer edges: a tile whose width changes then grows away from the edge. */
        fun of(b: Box): Gaps {
            val left = b.x + b.w / 2 <= b.winW / 2
            val top = b.y + b.h / 2 <= b.winH / 2
            return Gaps(if (left) b.x else -1, if (left) -1 else b.winW - b.x - b.w, if (top) b.y else -1, if (top) -1 else b.winH - b.y - b.h, b.h)
        }

        internal fun parse(line: String?) = line?.trim()?.split(' ')?.mapNotNull { it.toIntOrNull() }?.takeIf { it.size == 5 }?.let { (l, r, t, b, s) -> Gaps(l, r, t, b, s) }
    }
}

/**
 * The green menu of the build in the car, used from the phone. Its entries run
 * their own scripts, which stay in the car after an install from this app: what
 * they change besides the one setting, and put back, is theirs to know.
 */
class Cockpit(private val connect: () -> Car) {
    /** [conf]: the unit's settings, with what counts for those not set; [boxes]: where each tile was last drawn, by its key; [due]: a change waits for a restart of the unit. */
    class Look(val pages: List<Page>, val conf: Map<String, String>, val boxes: Map<String, Box>, val due: Boolean = false, internal val defaults: Map<String, String> = emptyMap()) {
        val tiles get() = pages.flatMap { it.items }.filterIsInstance<Item.Place>().map { it.tile }

        /** Its switch, wherever in the menu, is on. */
        fun shows(t: Tile) = conf[t.key] == "1"

        /** Placed or sized by the owner, not the build's own place. */
        fun placed(t: Tile) = listOf("LEFT", "RIGHT", "TOP", "BOTTOM").any { (conf["${t.key}_$it"]?.toIntOrNull() ?: -1) >= 0 } || (conf["${t.key}_SIZE"]?.toIntOrNull() ?: 0) > 0
    }

    fun look(): Look = connect().use(::look)

    private fun look(car: Car): Look {
        // In one go, and with one awk for all scripts: the unit is slow at starting programs.
        val out = car.run(
            """
            if [ ! -f $PKG/GEM/cluster-map.esd ] || [ ! -f $PKG/scripts/menu_switch.sh ]; then echo none; exit 0; fi
            if [ "`sed -n 1p $PKG/scripts/package_version.txt`" != "`sed -n 1p $LIB/package_version.txt`" ]; then echo other; exit 0; fi
            echo "$CUT"; cat $PKG/GEM/cluster-map.esd
            echo "$CUT"; cat $PKG/scripts/menu_switch.sh
            echo "$CUT"; cat $PKG/GEM/speed_place.sh 2>/dev/null
            echo "$CUT"; cd $PKG/GEM; awk 'FNR == 1 { print FILENAME ":" } /^[ 	]*#/ { next } /_switch|GEM.|[{]1:-|^[ 	]*KEY=|setting [A-Z]|[*][)] *v=/ { print FILENAME ":" ${'$'}0 }' *.sh
            """.trimIndent()
        ).text
        val parts = out.split("$CUT\n")
        if (parts.size != 5) throw Problem(NOT_OURS)
        val scripts = parts[4].lines().filter { ".sh:" in it }.groupBy({ it.substringBefore(".sh:") }, { it.substringAfter(".sh:") }).mapValues { it.value.joinToString("\n") }
        val pages = Menu.parse(parts[1], scripts + ("speed_place" to parts[3]), parts[2])
        if (pages.isEmpty()) throw Problem(UNREADABLE)
        return state(car, pages, Menu.defaults(scripts))
    }

    /** Only what a change can change: the menu itself stays. */
    private fun state(car: Car, pages: List<Page>, defaults: Map<String, String>): Look {
        val tiles = Look(pages, emptyMap(), emptyMap()).tiles
        val out = car.run("sed -n 's/^[ \t]*\\([A-Z][A-Z0-9_]*\\)[ \t]*=[ \t]*\\([^ \t]*\\).*/conf \\1 \\2/p' $CONF; " +
            tiles.joinToString("; ") { "echo \"where ${it.key} `sed -n 1p ${it.path("where")} 2>/dev/null`\"" } + "\nif [ -f ${ClusterMap.DUE} ]; then echo due; fi").text.lines()
        // The first line of a setting is the one that counts in the car.
        val conf = defaults + out.filter { it.startsWith("conf ") }.reversed().associate { it.split(' ').let { w -> w[1] to w.getOrElse(2) { "" }.trim() } }
        val boxes = tiles.mapNotNull { t -> out.firstOrNull { it.startsWith("where ${t.key} ") }?.let { box(it.substringAfter("${t.key} ")) }?.let { t.key to it } }.toMap()
        // A type that is none of the menu's leaves it to the player, which says what it drew.
        val drawn = pages.flatMap { it.items }.filterIsInstance<Item.Pick>().mapNotNull { p ->
            val style = "${p.key}_STYLE"
            val offered = p.on.mapNotNull { it.sets[style]?.value }
            boxes[p.key]?.takeIf { offered.isNotEmpty() && conf[style] !in offered }?.let { style to "${it.style}" }
        }
        return Look(pages, conf + drawn, boxes, "due" in out, defaults)
    }

    /** How the car stands now, such as after a tile was placed. */
    fun again(before: Look): Look = connect().use { state(it, before.pages, before.defaults) }

    /** Runs [entry]; what its script said, and how the car then stands. */
    fun run(entry: Entry, before: Look): Pair<List<String>, Look> {
        val said = ClusterMap(connect, {}).entry(entry.script)
        return said to connect().use { car ->
            if (needsRestart(said)) ClusterMap.due(car)
            state(car, before.pages, before.defaults)
        }
    }

    /** Sets a [dial]'s number, as the knob in the car would. */
    fun turn(dial: Item.Dial, to: Int, before: Look): Look = connect().use { car ->
        val r = car.run("trap '' 1 13; sh $PKG/scripts/menu_switch.sh ${dial.key} $to now value 2>&1", timeoutMs = 60_000)
        if (r.code != 0 && r.code != 3) throw Problem(r.text.lines().firstOrNull { it.isNotBlank() } ?: "The car did not take the change.")
        state(car, before.pages, before.defaults)
    }

    /** Starts moving [tile]; until [Placing.close] the connection stays open. */
    fun place(tile: Tile, before: Look): Placing {
        val car = connect()
        try {
            val look = state(car, before.pages, before.defaults)
            if (!look.shows(tile)) throw Problem("Switch it on first.")
            val box = look.boxes[tile.key] ?: throw Problem(NO_MAP)
            val r = car.run("sed -n 1p ${tile.path("place")} 2>/dev/null").text
            return Placing(car, tile, box, Gaps.parse(r)).also { it.begin() }
        } catch (e: Throwable) {
            car.close()
            throw e
        }
    }

    /**
     * One tile being moved. The player reads its place four times a second, so
     * it follows; nothing is kept until [save]. While MOVE is there the player
     * shows samples where it has no values, so a tile can be placed at a
     * standstill. The car removes MOVE itself when it no longer hears from the
     * phone.
     */
    class Placing internal constructor(private val car: Car, val tile: Tile, val start: Box, private val before: Gaps?) : Closeable {
        private var over = false
        private val move = tile.path("move")
        private val alive = "/tmp/mib2companion.alive"

        internal fun begin() {
            // Not h, v or s: those would give the MMI knob to the jar in the car.
            val watch = "trap '' 1 13; while [ -f $move ]; do rm -f $alive; sleep $QUIET_S; [ -f $alive ] || rm -f $move; done; rm -f $alive"
            car.run("rm -f ${tile.path("hide")}; echo app > $move; : > $alive; sh -c ${quoted(watch)} < /dev/null > /dev/null 2>&1 &")
        }

        /** Shows it at [g] and returns where the player last drew it, which may still be the place before. */
        @Synchronized fun show(g: Gaps): Box? {
            if (over) return null
            return box(car.run("echo ${quoted(g.line)} > ${tile.path("place")}; : > $alive; sed -n 1p ${tile.path("where")}").text)
        }

        /** Every few seconds, so that the car knows the phone is still there. */
        @Synchronized fun still(): Box? = if (over) null else box(car.run(": > $alive; sed -n 1p ${tile.path("where")}").text)

        /** Keeps [g] as the settings, for the next start and the next install too. */
        @Synchronized fun save(g: Gaps) {
            show(g)
            val lines = listOf("LEFT" to g.left, "RIGHT" to g.right, "TOP" to g.top, "BOTTOM" to g.bottom, "SIZE" to g.size)
            val said = car.run("trap '' 1 13; " + lines.joinToString("; ") { (k, v) -> "sh $PKG/scripts/menu_switch.sh ${tile.key}_$k $v now place 2>&1 || [ \$? = 3 ] || echo BAD" }, timeoutMs = 120_000).text
            if ("BAD" in said) throw Problem("The place could not be saved: " + (said.lines().firstOrNull { it.isNotBlank() && it != "BAD" } ?: "the car did not say why"))
            end()
        }

        /** Back to where it was. */
        @Synchronized fun cancel() {
            if (over) return
            car.run(if (before != null) "echo ${quoted(before.line)} > ${tile.path("place")}" else "rm -f ${tile.path("place")}")
            end()
        }

        private fun end() { over = true; car.run("rm -f $move") }

        override fun close() = car.close()
    }

    companion object {
        private const val LIB = "/mnt/app/eso/lib/gal_dualscreen"
        private const val CONF = "$LIB/gal_dualscreen.conf"
        private const val PKG = ClusterMap.PKG
        private const val QUIET_S = 20
        private const val CUT = "#mib2companion#"
        const val NOT_OURS = "This needs the same ClusterMap build on this phone as in the car."
        private const val UNREADABLE = "The menu of the ClusterMap in the car could not be read."
        const val NO_MAP = "The map was not on the cockpit since the car started. Connect the phone with a cable, show the map there, and try again."

        /** What menu_switch.sh and the installer say when a change waits for a restart of the unit. */
        private val restart = Regex("Hold the power button .*reboot|Restart the unit to use")

        /** Whether a restart makes what an entry just changed count. Not while its part is missing in the car: that takes an install first. */
        fun needsRestart(said: List<String>) = said.any(restart::containsMatchIn) && !needsInstall(said) && said.none { "CLUSTERMAP_INSTALL_FAILED" in it }

        /** The part an entry is for is not in the car. An install says "not loaded" too, of what should not be. */
        fun needsInstall(said: List<String>) = said.any(missing::containsMatchIn)
        private val missing = Regex("not loaded.*[Ii]nstall")

        /** What is left to read: the app has its own restart button, and an install that went well is only its first words. */
        fun note(said: List<String>) = (if (said.any { "CLUSTERMAP_INSTALL_OK" in it }) said.takeWhile { !it.startsWith("Installing") } else said)
            .filterNot(restart::containsMatchIn).map { it.trim() }.filter { it.isNotEmpty() }

        internal fun box(line: String) = line.trim().split(' ').mapNotNull { it.toIntOrNull() }.takeIf { it.size >= 7 && it[0] > 0 && it[1] > 0 && it[4] > 0 && it[5] > 0 }
            ?.let { Box(it[0], it[1], it[2], it[3], it[4], it[5], it[6]) }

        /** The A6/A7 C7.5's map window: round car data along its left and right gauge, as GEM/speed_place.sh has it. */
        fun hasDials(b: Box) = b.winW == 800 && b.winH == 298
        val LEFT_DIAL = Box(800, 298, 135, 113, 113, 142, 1)
        val RIGHT_DIAL = LEFT_DIAL.copy(x = 800 - 128 - 113)
    }
}
