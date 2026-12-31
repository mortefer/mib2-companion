package org.mib2companion.core

import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * ClusterMap on the car, with no SD card: the build is kept on the unit's own
 * storage, in [HOME], and its own green-menu scripts are run from there.
 *
 * Those scripts expect to sit on a card that stays writable. The installer
 * makes /mnt/app read-only part way and then still writes to logs/ and
 * backups/ beside itself, so both are links to /tmp here, where the
 * installer's own card-free mode (CLUSTERMAP_ON_UNIT) puts them too. The
 * unit's original file is kept by the installer on /mnt/system as well, which
 * is what the uninstall goes by.
 */
class ClusterMap(
    private val connect: () -> Car,
    private val say: (String) -> Unit,
    private val step: (Step) -> Unit = {},
    private val progress: (Int, Int) -> Unit = { _, _ -> },
) {
    /** [version] is the installed one, null when unknown; [kept]: the scripts are in the car, from this app; [menu]: and they are the installed version's, with its green menu; [due]: something was changed that counts only after a restart; [reskin]: the version of MMI-Reskin in the car, or [Reskin.DAMAGED]; [tsr]: what the TSR change in the car does, or [Tsr.UNKNOWN]. */
    data class Info(val train: String, val installed: Boolean, val version: String?, val kept: Boolean, val menu: Boolean = installed && kept, val due: Boolean = false, val reskin: String? = null, val tsr: String? = null)

    enum class Step { CHECK, COPY, RUN, COLLECT, FETCH }

    private val markers = listOf("CLUSTERMAP_INSTALL_OK", "CLUSTERMAP_TURN_BY_TURN_OK", "CLUSTERMAP_UNINSTALL_OK")

    fun info(): Info = connect().use { info(it) }

    internal fun info(car: Car): Info {
        val r = car.run(
            """
            for f in /net/rcc/dev/shmem/version.txt /dev/shmem/version.txt; do
              if [ -r "${'$'}f" ]; then echo "train `grep 'Current train' "${'$'}f" | sed -n 1p`"; break; fi
            done
            if [ -f $PKG/enable_hook.sh ]; then echo "kept yes"; fi
            if [ -f /mnt/app/eso/lib/gal_dualscreen/libgal_hook.so ]; then echo "installed yes"; fi
            if [ -r $PKG/GEM/cluster-map.esd ] && [ -r $PKG/scripts/menu_switch.sh ]; then echo "menu `sed -n 1p $PKG/scripts/package_version.txt`"; fi
            if [ -f $DUE ]; then echo "due yes"; fi
            for f in ${Reskin.ALL}; do if [ -e "${'$'}f" ]; then V=`sed -n 1p ${Reskin.DIR}/version.txt 2>/dev/null`; echo "reskin ${'$'}{V:-${Reskin.DAMAGED}}"; break; fi; done
            ${Tsr.ASK}
            if [ -r $SAVED_VERSION ]; then echo "running `sed -n 1p $SAVED_VERSION`"; fi
            """.trimIndent()
        )
        val v = r.text.lines().filter { ' ' in it }.associate { it.substringBefore(' ') to it.substringAfter(' ').trim() }
        val train = v["train"]?.substringAfter('=', "")?.trim(' ', '"', '\'', '\r').orEmpty()
        if (train.isEmpty()) throw Problem("Something answered, but it is not a MIB2 unit.")
        val installed = v["installed"] == "yes"
        return Info(train, installed, v["running"].takeIf { installed }, v["kept"] == "yes", installed && v["menu"] != null && v["menu"] == v["running"], v["due"] == "yes", v["reskin"], v["tsr"]?.let(Tsr::read))
    }

    /** Sends [build] to the car and runs its installer. Returns whether it reported success. */
    fun install(build: Build): Boolean {
        step(Step.CHECK)
        connect().use { send(it, build) }
        return runDetached("install").also { if (it) connect().use(::due) }
    }

    /** [build] is only sent when the car has no scripts from this app yet. */
    fun uninstall(build: Build?): Boolean {
        connect().use { needScripts(it, build) }
        val ok = runDetached("uninstall")
        if (ok) connect().use { writable(it, "rm -rf $HOME"); due(it) }
        return ok
    }

    fun status(build: Build?): String = connect().use { car ->
        needScripts(car, build)
        car.run("sh $PKG/GEM/status.sh 2>&1", timeoutMs = 120_000).text
    }

    /** Has the car collect its logs, writes them to [to] as a zip, and removes them from the car. */
    fun logs(build: Build?, to: OutputStream): Int = connect().use { car ->
        needScripts(car, build)
        step(Step.COLLECT)
        say("The car is collecting its logs...")
        writable(car, "rm -rf $PKG/run_logs; sh $PKG/collect_logs.sh >/dev/null 2>&1", timeoutMs = 300_000)
        val dir = "$PKG/run_logs"
        val names = car.run("cd $dir && find . -type f").text.lines().filter { it.startsWith("./") }.map { it.drop(2) }
        if (names.isEmpty()) throw Problem("The car did not write any logs.")
        step(Step.FETCH)
        ZipOutputStream(to).use { zip ->
            names.forEachIndexed { i, n ->
                progress(i, names.size)
                zip.putNextEntry(ZipEntry("run_logs/$n"))
                zip.write(car.run("cat ${quoted("$dir/$n")}", timeoutMs = 300_000).bytes)
                zip.closeEntry()
            }
        }
        progress(names.size, names.size)
        writable(car, "rm -rf $dir")
        names.size
    }

    /** Puts the files of [build] in the car when it is the installed one and they are not there, as after an install from a card. Installs nothing. */
    fun bring(build: Build?) = connect().use { car ->
        val i = info(car)
        if (i.menu) return@use
        if (build == null || !i.installed || build.version != i.version) throw Problem(Cockpit.NOT_OURS)
        send(car, build, installs = false)
    }

    /**
     * Restarts the car's unit the way Audi's own engineering script does: asks
     * the service that runs the unit's shutdown ("hmi-sys-reset", settings saved
     * first). It listens only while [ALLOW] is there. Never `mib2_ioc_flash
     * reboot`: it reports a shutdown to the power chip behind that service's
     * back, and the user's A6 went off and stayed off (2026-12-28).
     */
    fun restart() {
        connect().use { car ->
            if ("busy" in car.run("$BUSY; if pidin ar 2>/dev/null | grep -e enable_hook.sh -e disable_hook.sh | grep -v grep > /dev/null; then echo busy; fi").text) throw Problem(STILL_BUSY)
            // M.I.B. leaves these while it writes to the unit's chips.
            if (car.run("for f in flash backup rccd svm vim ambient; do if [ -f /net/rcc/dev/shmem/${'$'}f.mib ]; then exit 1; fi; done").code != 0) throw Problem("M.I.B. is busy in the car. Wait until it has finished.")
            if (car.run("[ -e $RESET ]").code != 0) throw Problem("This unit has no way to restart from here. $BY_HAND")
            if (car.run("mount -uw /mnt/system && touch $ALLOW && [ -f $ALLOW ] && sync").code != 0) {
                car.run(FORBID)
                throw Problem("The car did not allow the restart. $BY_HAND")
            }
            say("Restarting the car's unit...")
            // On its own in the car, so that a lost connection does not leave the file behind.
            car.run("sh -c ${quoted("trap '' 1 13 15; sleep 1; echo hmi-sys-reset > $RESET; sleep 3; $FORBID")} < /dev/null > /dev/null 2>&1 &")
            // Gone is what a restart looks like from here.
            for (i in 1..RESTART_TRIES) try { car.run("sleep 1", timeoutMs = 5_000) } catch (_: Problem) { return }
        }
        throw Problem("The car's unit did not restart. $BY_HAND")
    }

    private fun needScripts(car: Car, build: Build?) {
        if (info(car).kept) return
        send(car, build ?: throw Problem("Choose a ClusterMap build first: its scripts do this in the car."))
    }

    /**
     * Runs [command] with /mnt/app writable, and makes it read-only again in the
     * same go, also when the connection is lost meanwhile.
     */
    internal fun writable(car: Car, command: String, timeoutMs: Int = 60_000): Car.Result =
        car.run("trap '' 1 13; mount -uw /mnt/app; ( $command ); R=\$?; sync; mount -ur /mnt/app; exit \$R", timeoutMs = timeoutMs)

    /**
     * Puts [build] in [PKG]. File by file into a folder beside it, each checked
     * by size; only a complete one takes the old one's place.
     */
    private fun send(car: Car, build: Build, installs: Boolean = true) {
        info(car) // a MIB2 unit, before anything is written
        val needKb = build.files.values.sumOf { it.size.toLong() } / 1024 + SPARE_KB
        val freeKb = car.run("df -k /mnt/app | tail -1 | awk '{ for (i = 1; i <= NF; i++) if (\$i ~ /%\$/) print \$(i - 1) }'").text.trim().toLongOrNull()
        if (freeKb != null && freeKb < needKb) throw Problem("Not enough room in the car: $freeKb KB free, $needKb KB needed.")

        val files = build.files.toMutableMap()
        // The same build again, with the settings it came with: those of the last install, not the shipped ones.
        val last = "/mnt/app/eso/lib/gal_dualscreen/gal_dualscreen.card.conf"
        // Also where only the menu is wanted: an entry of it may install again, and must not bring other settings.
        if ((!build.ownSettings || !installs) && car.run("sed -n 1p $SAVED_VERSION").text.trim() == build.version) {
            val conf = car.run("cat $last")
            if (conf.code == 0 && conf.bytes.isNotEmpty()) files[Build.CONF] = conf.bytes
        }

        step(Step.COPY)
        say("Copying ${build.version} to the car...")
        val new = "$HOME/new"
        try {
            val dirs = files.keys.map { "$new/${it.substringBeforeLast('/')}" }.distinct().joinToString(" ") { quoted(it) }
            // In one session, so that a lost connection ends it and the next line makes it read-only again.
            if (car.run("mount -uw /mnt/app; rm -rf $new; mkdir -p $dirs").code != 0) throw Problem("Could not write in the car. $UNCHANGED")
            var done = 0
            for ((name, data) in files) {
                progress(done++, files.size)
                val path = quoted("$new/$name")
                // Runnable, as every file on an SD card is in the car: the installer silently
                // leaves out a map player that is not, and the car's old one stays.
                if (car.run("cat > $path && chmod 755 $path && wc -c < $path", data).text.trim() != data.size.toString()) throw Problem("Could not write $name in the car. $UNCHANGED")
            }
            val swap = "cd $new/ClusterMap && rm -rf logs backups && ln -s /tmp logs && ln -s /tmp backups && [ -d logs ] && " +
                "rm -rf $PKG && mv $new/ClusterMap $PKG 2>&1" // the empty folder stays: units have no rmdir
            val moved = car.run(swap)
            if (moved.code != 0) {
                say("The car said (${moved.code}): ${moved.text.trim().ifEmpty { "nothing" }}")
                throw Problem("Could not put the build in place in the car. $UNCHANGED")
            }
            progress(files.size, files.size)
        } catch (e: Problem) {
            // On a connection of its own: the first may be the thing that failed.
            try { connect().use { writable(it, "rm -rf $new") } } catch (_: Exception) { say("The car's storage may still be writable until its next restart.") }
            throw e
        }
        car.run("sync; mount -ur /mnt/app")
    }

    /**
     * Runs GEM/[script].sh on its own in the car, so that a lost connection or a
     * closed app cannot stop it half way, and follows its output from here.
     */
    private fun runDetached(script: String) = detached(script).any { it.trim() in markers }

    /** An entry of the green menu: some install again, which must not stop half way either. Returns what it said. */
    internal fun entry(script: String): List<String> = detached(script)

    /** [sh]: the script's place; [script] names its output. */
    internal fun detached(script: String, sh: String = "$PKG/GEM/$script.sh"): List<String> {
        val out = "/tmp/clustermap_app_$script.txt"
        connect().use { car ->
            idle(car)
            step(Step.RUN)
            say("Running the $script in the car...")
            // The output file exists before this returns, so the first look finds it.
            // A new sh, not ( ... ) &: there the unit's shell keeps the connection's own files open, and
            // this command would only return when the whole run is over.
            val job = "trap '' 1 13 15; sh $sh >> $out 2>&1; echo \"$DONE \$?\" >> $out; sync"
            car.run(": > $out; sh -c ${quoted(job)} < /dev/null > /dev/null 2>&1 &")
        }
        return follow(out)
    }

    private fun follow(out: String): List<String> {
        var shown = 0
        val end = System.nanoTime() + RUN_LIMIT_NS
        var lost = false
        while (System.nanoTime() < end) {
            try {
                connect().use { car ->
                    if (lost) say("Connected again.")
                    lost = false
                    while (System.nanoTime() < end) {
                        val text = car.run("cat $out").text
                        val lines = text.split('\n').dropLast(1) // the last one may be half written
                        lines.drop(shown).filter { !it.startsWith(DONE) }.forEach(say)
                        shown = maxOf(shown, lines.size)
                        if (lines.any { it.startsWith(DONE) }) return lines.filter { !it.startsWith(DONE) }
                        Thread.sleep(700)
                    }
                }
            } catch (e: Problem) {
                if (!lost) say("${e.message} The car carries on by itself; connecting again...")
                lost = true
                Thread.sleep(2_000)
            }
        }
        throw Problem("No result from the car after ten minutes. Use Status to see what is installed.")
    }

    internal companion object {
        /** There while a change waits for a restart, however long the app is closed meanwhile: /tmp is RAM, so the restart itself takes it away. */
        const val DUE = "/tmp/mib2companion.restart"
        /** Not while a script of this app still runs in the car. */
        fun idle(car: Car) { if ("busy" in car.run(BUSY).text) throw Problem(STILL_BUSY) }
        fun due(car: Car) { car.run(": > $DUE") }

        private const val HOME = "/mnt/app/mib2companion"
        const val PKG = "$HOME/ClusterMap"
        private const val SPARE_KB = 20_000
        private const val UNCHANGED = "Nothing was installed; try again."
        private const val SAVED_VERSION = "/mnt/app/eso/lib/gal_dualscreen/package_version.txt"
        private const val DONE = "APP_RUN_DONE"
        /** Says busy while a script of this app still runs in the car. */
        private const val BUSY = "for f in /tmp/clustermap_app_*.txt; do if [ -f \"\$f\" ]; then grep -q '^$DONE' \"\$f\" || echo busy; fi; done"
        private const val STILL_BUSY = "The car is still busy with an earlier install or uninstall. Wait a minute, or hold the power button in the car for 10 seconds."
        private const val RESET = "/dev/ooc/reset"
        private const val ALLOW = "/etc/ooc.allow.reset"
        private const val FORBID = "rm -f $ALLOW; sync; mount -ur /mnt/system"
        private const val BY_HAND = "Hold the power button in the car for 10 seconds instead."
        private const val RESTART_TRIES = 20
        private const val RUN_LIMIT_NS = 600L * 1_000_000_000
    }
}
