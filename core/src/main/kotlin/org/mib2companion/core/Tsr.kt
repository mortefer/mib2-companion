package org.mib2companion.core

/**
 * A TSRCountry folder that tsr.py (the TSR Eastern Europe project) prepared for
 * one car, as a zip. It holds that car's own library, so it fits no other.
 */
class TsrBuild private constructor(val label: String, val files: Map<String, ByteArray>) {
    companion object {
        private const val FOLDER = "TSRCountry/"

        /** The names from inside the folder, wherever it is in the zip; without what a Mac adds. */
        private fun inside(all: Map<String, ByteArray>) = all.filterKeys { "/$FOLDER" in "/$it" && !it.startsWith("__MACOSX/") && !it.substringAfterLast('/').startsWith(".") }
            .mapKeys { ("/" + it.key).substringAfter("/$FOLDER") }

        fun fits(all: Map<String, ByteArray>) = "install.sh" in inside(all)

        fun from(all: Map<String, ByteArray>): TsrBuild {
            val files = inside(all)
            // The project's own download has no library in it yet.
            val conf = files["package.conf"]?.decodeToString() ?: throw Problem("This TSR package is not prepared for a car yet. Run tsr.py on a computer first, then zip the card's TSRCountry folder.")
            fun of(key: String) = conf.lines().firstOrNull { it.startsWith("$key=") }?.substringAfter('=')?.trim(' ', '\'', '"', '\r').orEmpty()
            // What only a card needs stays here: the copies from the car, the update's own part, old results.
            val send = files.filterKeys { !it.startsWith("car/") && !it.startsWith("final/") && !it.endsWith(".txt") }
            return TsrBuild(label(files["VERSION"]?.decodeToString().orEmpty(), of("FROM"), of("COUNTRY")), send)
        }

        internal fun label(version: String, from: String, country: String) = listOf(version.trim(), if (from.isEmpty()) "" else "$from as $country").filter { it.isNotEmpty() }.joinToString(": ").ifEmpty { "unknown" }
    }
}

/**
 * TSR Eastern Europe on the car, with no SD card. Its own scripts check the
 * firmware and the library, keep the original and put it back; they are kept in
 * [DIR], apart from ClusterMap's folder, which goes with ClusterMap. [map] runs them.
 */
class Tsr(private val connect: () -> Car, private val map: ClusterMap, private val say: (String) -> Unit, private val step: (ClusterMap.Step) -> Unit = {}, private val progress: (Int, Int) -> Unit = { _, _ -> }) {
    /** Returns whether its installer reported success. */
    fun install(build: TsrBuild): Boolean {
        step(ClusterMap.Step.CHECK)
        connect().use { send(it, build) }
        return ran("install", "TSRCOUNTRY_INSTALL_OK").also { if (it) connect().use(ClusterMap::due) }
    }

    /** [build] is only sent when the car has no scripts from this app, as after an install from a card. */
    fun uninstall(build: TsrBuild?): Boolean {
        connect().use { need(it, build) }
        val ok = ran("uninstall", "TSRCOUNTRY_UNINSTALL_OK")
        if (ok) connect().use { map.writable(it, "rm -rf $HOME"); ClusterMap.due(it) }
        return ok
    }

    fun status(build: TsrBuild?): String = connect().use { car ->
        need(car, build)
        // Its scripts ask for a writable card, which here is the unit's own storage.
        car.run("sh $DIR/status.sh 2>&1; sync; mount -ur /mnt/app", timeoutMs = 120_000).text
    }

    private fun ran(script: String, marker: String): Boolean {
        val said = map.detached("tsr_$script", "$DIR/$script.sh")
        connect().use { it.run("sync; mount -ur /mnt/app") }
        return said.any { it.trim() == marker }
    }

    private fun need(car: Car, build: TsrBuild?) {
        ClusterMap.idle(car)
        if (car.run("[ -f $DIR/uninstall.sh ] && [ -f $DIR/package.conf ]").code != 0) send(car, build ?: throw Problem("Choose the prepared TSR zip first: its scripts do this in the car."))
    }

    private fun send(car: Car, build: TsrBuild) {
        map.info(car) // a MIB2 unit, before anything is written
        ClusterMap.idle(car)
        step(ClusterMap.Step.COPY)
        say("Copying TSR ${build.label} to the car...")
        try {
            val dirs = build.files.keys.map { "$NEW/$it".substringBeforeLast('/') }.distinct().joinToString(" ") { quoted(it) }
            if (car.run("mount -uw /mnt/app; rm -rf $NEW; mkdir -p $dirs").code != 0) throw Problem("Could not write in the car. $UNCHANGED")
            var done = 0
            for ((name, data) in build.files) {
                progress(done++, build.files.size)
                // Its green menu page names the card's folder.
                val bytes = if (name.endsWith(".esd")) data.decodeToString().replace("/fs/sda0/TSRCountry", DIR).toByteArray() else data
                val path = quoted("$NEW/$name")
                if (car.run("cat > $path && chmod 755 $path && wc -c < $path", bytes).text.trim() != bytes.size.toString()) throw Problem("Could not write $name in the car. $UNCHANGED")
            }
            if (car.run("rm -rf $DIR && mv $NEW $DIR").code != 0) throw Problem("Could not put it in place in the car. $UNCHANGED")
            progress(done, done)
        } catch (e: Problem) {
            // On a connection of its own: the first may be the thing that failed.
            try { connect().use { map.writable(it, "rm -rf $NEW") } } catch (_: Exception) { say("The car's storage may still be writable until its next restart.") }
            throw e
        }
        car.run("sync; mount -ur /mnt/app")
    }

    companion object {
        private const val HOME = "/mnt/app/mib2companion-tsr"
        /** Not right under /mnt/app: the scripts make the folder above theirs writable, on a card the card. */
        const val DIR = "$HOME/TSRCountry"
        private const val NEW = "$HOME/new"
        private const val UNCHANGED = "Nothing was installed; try again."
        /** Installed from a card: the scripts, and with them the countries, are not in the car. */
        const val UNKNOWN = "installed"
        /** One line for [ClusterMap.info] when it is installed: its installer keeps the original beside the library for as long. */
        internal const val ASK = "for f in /mnt/app/navigation/libATFPSDAdapter1[45].so.tsr-original; do if [ -f \"\$f\" ]; then " +
            "( FROM=; COUNTRY=; if [ -r $DIR/package.conf ]; then . $DIR/package.conf; fi; echo \"tsr `sed -n 1p $DIR/VERSION 2>/dev/null`|\$FROM|\$COUNTRY\" ); break; fi; done"
        internal fun read(line: String): String = line.split('|').let { p -> if (p.size != 3 || p[1].isEmpty()) UNKNOWN else TsrBuild.label(p[0], p[1], p[2]) }
    }
}
