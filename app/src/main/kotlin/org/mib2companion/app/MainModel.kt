package org.mib2companion.app

import android.app.Application
import android.content.Context
import android.content.ContentValues
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.annotation.StringRes
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import org.mib2companion.core.Box
import org.mib2companion.core.Build
import org.mib2companion.core.Car
import org.mib2companion.core.ClusterMap
import org.mib2companion.core.Cockpit
import org.mib2companion.core.Entry
import org.mib2companion.core.Found
import org.mib2companion.core.Gaps
import org.mib2companion.core.Item
import org.mib2companion.core.KeyRefused
import org.mib2companion.core.NotTheCar
import org.mib2companion.core.PhoneKey
import org.mib2companion.core.Problem
import org.mib2companion.core.Reskin
import org.mib2companion.core.ReskinBuild
import org.mib2companion.core.Screens
import org.mib2companion.core.SdPackage
import org.mib2companion.core.Tile
import org.mib2companion.core.Tsr
import org.mib2companion.core.TsrBuild
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

enum class Screen { SETUP, CARD_GUIDE, DEVICE_GUIDE, SSH_GUIDE, HOME, SHOT, TUNE, PLACE, RUN }

/** The software Home is about: that of the zip chosen last. */
enum class Kind { MAP, RESKIN, TSR }

/** Why there is no car. */
enum class Trouble(@StringRes val title: Int, @StringRes val text: Int) {
    NO_WIFI(R.string.home_no_wifi, R.string.home_no_wifi_text),
    /** Another SSH server is there, such as a home router's. */
    OTHER_WIFI(R.string.home_other_wifi, R.string.home_other_wifi_text),
    /** Port 22 opens and says nothing: the Toolbox's SSH is in the car, and does not start. */
    SSH_DEAD(R.string.home_ssh_dead, R.string.home_ssh_dead_text),
    /** Something is there, without SSH: the car before the Toolbox's SSH, or another Wi-Fi. */
    NO_SSH(R.string.home_no_ssh, R.string.home_no_ssh_text),
    NO_ANSWER(R.string.home_no_answer, R.string.home_no_answer_text),
    REFUSED(R.string.home_refused, R.string.home_refused_text);

    /** On a Wi-Fi, but the car was not found there. */
    val notThere get() = this == OTHER_WIFI || this == NO_SSH || this == NO_ANSWER || this == SSH_DEAD
    /** It is the car's Wi-Fi, as far as one can tell: what is missing is SSH. */
    val lacksSsh get() = this == NO_SSH || this == SSH_DEAD
}

private val NotHere.trouble get() = when {
    !onWifi -> Trouble.NO_WIFI
    seen == Found.OTHER -> Trouble.OTHER_WIFI
    seen == Found.SILENT && carNet -> Trouble.SSH_DEAD
    seen == Found.NOTHING && !carNet -> Trouble.NO_ANSWER
    else -> Trouble.NO_SSH
}

enum class Task(@StringRes val first: Int, @StringRes val done: Int, @StringRes val doneText: Int) {
    INSTALL(R.string.step_start, R.string.done_install, R.string.done_restart),
    UNINSTALL(R.string.step_start, R.string.done_uninstall, R.string.done_restart),
    LOGS(R.string.step_start, R.string.done_logs, R.string.done_logs_text),
    STATUS(R.string.step_status, R.string.done_status, 0),
    CENTRE(R.string.step_shot, R.string.shot_centre, R.string.done_shot_text),
    CLUSTER(R.string.step_shot, R.string.shot_cluster, R.string.done_shot_text),
    RESKIN_IN(R.string.step_start, R.string.done_install, R.string.reskin_in_text),
    RESKIN_OUT(R.string.step_start, R.string.done_uninstall, R.string.reskin_out_text),
    TEST(R.string.step_start, R.string.done_test, 0),
    TEST_SMOOTH(R.string.step_start, R.string.done_test, 0),
    STOP(R.string.step_start, R.string.done_stop, R.string.done_stop_text),
    RESKIN_LOGS(R.string.step_start, R.string.done_logs, R.string.done_logs_text),
    TSR_IN(R.string.step_start, R.string.done_install, R.string.tsr_in_text),
    TSR_OUT(R.string.step_start, R.string.done_uninstall, R.string.done_restart),
    TSR_STATUS(R.string.step_status, R.string.done_status, 0);

    val picture get() = this == CENTRE || this == CLUSTER
    /** What it changed counts after a restart of the unit. */
    val restarts get() = this == INSTALL || this == UNINSTALL || this == TSR_IN || this == TSR_OUT
    val test get() = this == TEST || this == TEST_SMOOTH
    /** Its text from the car is the answer. */
    val reads get() = this == STATUS || this == TSR_STATUS
}

data class State(
    val screen: Screen = Screen.HOME,
    /** Where Back leads from a guide. */
    val from: Screen = Screen.HOME,
    val busy: Boolean = false,
    /** Waiting for Android's own window about the car's Wi-Fi. */
    val joining: Boolean = false,
    /** The car's Wi-Fi is lost, and the app is joining it again by itself. */
    val returning: Boolean = false,
    /** Something comes from GitHub: what, in words. */
    val fetching: String? = null,
    /** GitHub's releases, for the owner to choose one. */
    val releases: List<Release>? = null,
    /** The unit was told to restart, and has not been seen since. */
    val restarting: Boolean = false,
    /** The Wi-Fi the owner chose had no car on it: the list opens again. */
    val wrongWifi: String? = null,
    val host: String = "",
    val car: ClusterMap.Info? = null,
    val trouble: Trouble? = null,
    /** The version of the build kept on this phone. */
    val build: String? = null,
    val kind: Kind = Kind.MAP,
    /** The version of the MMI-Reskin kept on this phone. */
    val reskin: String? = null,
    /** What the TSR package kept on this phone does. */
    val tsr: String? = null,
    /** Stop was tapped while the 3D test runs. */
    val stopping: Boolean = false,
    /** What went wrong, or was done, on the current screen. */
    val note: String? = null,
    val task: Task = Task.INSTALL,
    val step: ClusterMap.Step? = null,
    val progress: Pair<Int, Int>? = null,
    val failed: Boolean = false,
    val output: String = "",
    val details: Boolean = false,
    /** What the task brought from the car, until it is saved. */
    val file: File? = null,
    /** Where [file] was saved, in words. */
    val saved: String? = null,
    /** The car's own menu and settings, and the page of it that is open. */
    val look: Cockpit.Look? = null,
    val page: String? = null,
    /** The tile being placed: where it is shown, and what is saved for it. */
    val tile: Tile? = null,
    val box: Box? = null,
    val gaps: Gaps = Gaps.OWN,
)

/** The menu is in the car, or this phone has the same build and can bring it there. */
val State.canTune get() = car != null && (car.menu || car.installed && car.version != null && car.version == build)

/** A task is at work in the car. */
val State.runs get() = busy && screen == Screen.RUN

/** The file under way, and how many there are. */
val State.files get() = progress?.takeIf { busy && it.first < it.second }

/** What the task does now, or how it ended. */
val State.runTitle: Int @StringRes get() = when {
    failed -> R.string.failed
    !busy -> task.done
    else -> when (step) {
        null -> task.first
        ClusterMap.Step.CHECK -> R.string.step_check
        ClusterMap.Step.COPY -> R.string.step_copy
        ClusterMap.Step.RUN -> when (task) {
            Task.UNINSTALL, Task.RESKIN_OUT, Task.TSR_OUT -> R.string.step_uninstall
            Task.TEST, Task.TEST_SMOOTH -> R.string.step_test
            else -> R.string.step_install
        }
        ClusterMap.Step.COLLECT -> R.string.step_collect
        ClusterMap.Step.FETCH -> R.string.step_fetch
    }
}

/** The line below [runTitle]. */
fun State.runText(c: Context): String? {
    val p = files
    return when {
        failed -> note
        !busy -> saved ?: note ?: task.doneText.takeIf { it != 0 }?.let(c::getString)
        p != null -> c.getString(R.string.file_of, p.first + 1, p.second)
        task.test -> c.getString(if (stopping) R.string.test_stopping else R.string.test_text)
        else -> c.getString(R.string.keep_on)
    }
}

/** Does the work on one thread, and keeps it going when the screen turns. */
class MainModel(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("app", 0)
    private val keptBuild = File(app.filesDir, "build.zip")
    private val keptReskin = File(app.filesDir, "reskin.zip")
    private val keptTsr = File(app.filesDir, "tsr.zip")
    private fun file(kind: Kind) = when (kind) { Kind.MAP -> keptBuild; Kind.RESKIN -> keptReskin; Kind.TSR -> keptTsr }
    /** Its name in the settings. */
    private val Kind.key get() = when (this) { Kind.MAP -> "build"; Kind.RESKIN -> "reskin"; Kind.TSR -> "tsr" }
    private var now = State(
        screen = if (prefs.getBoolean("setupDone", false)) Screen.HOME else Screen.SETUP,
        build = prefs.getString("build", null).takeIf { keptBuild.exists() },
        reskin = prefs.getString("reskin", null).takeIf { keptReskin.exists() },
        tsr = prefs.getString("tsr", null).takeIf { keptTsr.exists() },
        // "showsReskin" is from before there were three.
        kind = Kind.entries.firstOrNull { it.name == prefs.getString("shows", if (prefs.getBoolean("showsReskin", false)) "RESKIN" else null) && file(it).exists() } ?: Kind.MAP,
    )
    val state = MutableLiveData(now)
    private var place: Place? = null
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    /** An address typed by the owner; empty finds the car by itself. */
    var address: String
        get() = prefs.getString("address", "")!!
        set(v) { prefs.edit().putString("address", v).apply(); place = null; set { copy(car = null, trouble = null, note = null) } }

    private val history = History(File(app.filesDir, "connection.txt"))
    /** What the tasks did, and what the car said to them. */
    private val tasks = History(File(app.filesDir, "tasks.txt"), 300_000)
    /** What happened to the connection, newest last. */
    val connections: String get() = history.text
    /** This app's version, as Android knows it. */
    val version: String = app.packageManager.getPackageInfo(app.packageName, 0).versionName.orEmpty()
    init {
        history.add("App $version started, Android ${android.os.Build.VERSION.RELEASE}.")
        Car.trace = history::add
        // A crash too, before Android ends the app.
        val before = Thread.getDefaultUncaughtExceptionHandler()
        if (before !is Crash) Thread.setDefaultUncaughtExceptionHandler(Crash(history, before))
    }
    private class Crash(val to: History, val next: Thread.UncaughtExceptionHandler?) : Thread.UncaughtExceptionHandler {
        override fun uncaughtException(t: Thread, e: Throwable) { to.add("The app crashed: ${e.stackTraceToString().take(6_000)}"); next?.uncaughtException(t, e) }
    }

    /** All of it, to send: the phone and what is on it, the connection, the tasks. The Wi-Fi's name and password are taken out wherever the car or Android named them. */
    fun report(): String {
        val s = now
        val head = listOf(
            "MIB2 Companion $version, Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT}), ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}",
            "Made ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.ROOT).format(Date())}",
            "Home: ${s.trouble ?: if (s.car != null) "connected" else "not connected"}" + s.note?.let { ". $it" }.orEmpty(),
            "Car: " + (s.car?.let { c -> "${c.train}, ClusterMap ${if (c.installed) c.version ?: "of an unknown version" else "not installed"}${if (c.due) ", waits for a restart" else ""}" } ?: "not seen now"),
            "On this phone: " + (listOfNotNull(s.build?.let { "ClusterMap $it" }, s.reskin?.let { "MMI-Reskin $it" }, s.tsr?.let { "TSR $it" }).joinToString().ifEmpty { "no build" }),
            "Set-up done: ${prefs.getBoolean("setupDone", false)}, address typed: ${address.ifEmpty { "no" }}, car last at: ${lastHost.ifEmpty { "nowhere" }}, Wi-Fi kept: ${wifiName.isNotEmpty()}, a car was on it: $wifiIsCars",
        ).joinToString("\n")
        var all = "$head\n\n== Connection ==\n${history.text.ifEmpty { "Nothing yet.\n" }}\n== Tasks ==\n${tasks.text.ifEmpty { "Nothing yet.\n" }}"
        if (wifiPassword.isNotEmpty()) all = all.replace(wifiPassword, "<password>")
        if (wifiName.length > 3) all = all.replace(wifiName, "<Wi-Fi>")
        return all
    }

    /** [report] as a file, for another app to take. */
    fun reportFile(): File {
        val dir = File(getApplication<Application>().cacheDir, "logs").apply { deleteRecursively(); mkdirs() }
        return File(dir, "mib2-companion-log-${SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date())}.txt").apply { writeText(report()) }
    }

    /** Puts the report in Downloads; [then] gets the words for the screen. For Android 10 and newer. */
    @RequiresApi(android.os.Build.VERSION_CODES.Q)
    fun saveReport(then: (String) -> Unit) = worker.execute {
        val said = try { val f = reportFile(); store(f, false); getApplication<Application>().getString(R.string.saved_download, f.name) } catch (_: Exception) { str(R.string.not_saved) }
        main.post { then(said) }
    }

    /** What the addresses said last: only news goes into the history, not every look. */
    private val said = java.util.concurrent.ConcurrentHashMap<String, String>()
    private fun looked(where: String, what: String) { if (said.put(where, what) != what) history.add("$where: $what") }

    private val carWifi = CarWifi(app, history::add)

    /** Name and password of the car's Wi-Fi, as typed by the owner; they stay on this phone. */
    val wifiName: String get() = prefs.getString("wifiName", "")!!
    val wifiPassword: String get() = prefs.getString("wifiPassword", "")!!
    /** The car was found on it: only then it is joined again without asking which one. */
    val wifiIsCars: Boolean get() = prefs.getBoolean("wifiIsCars", false)
    internal fun carsWifi() = prefs.edit().putBoolean("wifiIsCars", true).apply()
    fun keepWifi(name: String, password: String) {
        val same = wifiIsCars && name == wifiName && password == wifiPassword
        prefs.edit().putString("wifiName", name).putString("wifiPassword", password).putBoolean("wifiIsCars", same).apply()
    }

    private fun str(@StringRes id: Int) = getApplication<Application>().getString(id)

    private fun set(change: State.() -> State) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            val before = now
            now = now.change()
            state.value = now
            follow(before, now)
        } else main.post { set(change) }
    }

    private var toldAt = 0L

    /** Keeps a task alive while the app is left, and its notification true. */
    private fun follow(before: State, s: State) {
        val app = getApplication<Application>()
        when {
            s.runs && !before.runs -> TaskService.start(app, s, tasks::add)
            before.runs && !s.runs -> TaskService.end(app, s, tell = !watching)
            s.runs -> {
                val news = s.runTitle != before.runTitle || s.stopping != before.stopping || (s.files == null) != (before.files == null)
                // Android drops notifications that come too fast.
                if (news || s.files != before.files && System.nanoTime() - toldAt > NOTE_NS) tellAgain()
            }
        }
    }

    /** Also when the owner has just allowed notifications. */
    fun tellAgain() { if (now.runs) { toldAt = System.nanoTime(); TaskService.update(getApplication(), now) } }

    /** True once: whether notifications are allowed is asked a single time. */
    fun askNotes(): Boolean = !prefs.getBoolean("askedNotes", false).also { if (!it) prefs.edit().putBoolean("askedNotes", true).apply() }

    private fun say(line: String) { tasks.add(line); set { copy(output = (output + line + "\n").takeLast(60_000)) } }

    /** Made at the first use; stays in the app's own storage. */
    private val key: PhoneKey by lazy {
        val dir = getApplication<Application>().filesDir
        val priv = File(dir, "key"); val pub = File(dir, "key.pub")
        if (priv.exists() && pub.exists()) PhoneKey(priv.readBytes(), pub.readText().trim())
        else PhoneKey.create().also { priv.writeBytes(it.privatePem); pub.writeText(it.publicLine) }
    }

    fun show(screen: Screen) = set { if (busy) this else copy(screen = screen, from = this.screen, note = null, details = false) }

    fun skipSetup() { setupDone(); show(Screen.HOME) }

    fun toggleDetails() = set { copy(details = !details) }

    /** The next start opens Home: connected once, or the key is on its way to the car. If it did not arrive, the car says so there. */
    private fun setupDone() = prefs.edit().putBoolean("setupDone", true).apply()

    /** Runs [job]; a problem becomes the screen's note, and [failed] what the state then says. */
    private fun work(start: State.() -> State, failed: State.() -> State = { this }, job: () -> Unit) {
        if (now.busy) return
        set { start().copy(busy = true, returning = false, restarting = false, note = null) }
        worker.execute {
            val problem = try {
                job()
                null
            } catch (e: KeyRefused) {
                noCar(Trouble.REFUSED)
            } catch (e: NotTheCar) {
                noCar(Trouble.OTHER_WIFI)
            } catch (e: NotHere) {
                noCar(e.trouble)
            } catch (e: Problem) {
                history.add("Said: ${e.message}" + e.cause?.let { " (${Car.reason(it)})" }.orEmpty())
                e.message
            } catch (e: Exception) {
                history.add("Something went wrong: ${e.stackTraceToString().take(4_000)}")
                "Something went wrong: $e"
            }
            // Not there yet, and not refused: the looks go on trying.
            val on = carWifi.gone
            set { (if (problem == null) this else copy(note = problem).failed()).copy(busy = false, joining = false, fetching = null, progress = null, returning = on && car == null) }
        }
    }

    /** Leaves the reason on Home, and returns it for the screen that asked. */
    private fun noCar(why: Trouble): String {
        place = null
        history.add("No car: $why.")
        set { copy(trouble = why, car = null) }
        return str(why.title) + ". " + str(why.text)
    }

    private fun connect(): Car {
        val p = place ?: throw NotHere(false)
        if (carWifi.gone) carWifi.fresh()
        if (carWifi.gone && carWifi.waitFor(BACK_MS) != CarWifi.Answer.ON) throw Problem(str(R.string.join_lost))
        return Car.connect(p.host, key.privatePem, open = p::socket)
    }

    private fun step(s: ClusterMap.Step) { tasks.add("step: $s"); set { copy(step = s, progress = null) } }

    private fun map() = ClusterMap(::connect, ::say, ::step) { done, all -> set { copy(progress = done to all) } }

    /** Keeps looking for [waitMs]: after the Wi-Fi settings, the phone may still be joining. */
    private fun find(waitMs: Long = 0) {
        val end = System.nanoTime() + waitMs * 1_000_000
        var p: Place? = null
        said.clear() // asked for: the history gets it all once more
        while (p == null) {
            // The long search only when the wait is over: the car is mostly the gateway.
            val over = System.nanoTime() >= end
            p = try { finder().find(address, lastHost, wide = over) } catch (e: NotHere) {
                if (over) {
                    try { finder().inspect(history::add) } catch (x: Exception) { history.add("The closer look failed: ${Car.reason(x)}") }
                    throw e
                } else null
            }
            if (p == null) Thread.sleep(1_000)
        }
        lastHost = p.host
        place = p
        set { copy(host = p.host) }
        refresh()
    }

    private fun refresh() {
        val i = map().info()
        history.add("Connected to the car.")
        about(i)
        setupDone()
        set { copy(car = i, trouble = null, restarting = false) }
    }

    private fun about(i: ClusterMap.Info) = history.add("Car: ${i.train}, ClusterMap ${if (i.installed) i.version ?: "unknown" else "no"}, menu ${i.menu}, restart due ${i.due}, TSR ${i.tsr ?: "no"}")

    /** The three questions of [glance]; a test answers them itself. */
    internal class Eyes(val near: () -> Place?, val answers: (Place) -> Boolean, val onWifi: () -> Boolean, val info: () -> ClusterMap.Info, val now: () -> Long = android.os.SystemClock::elapsedRealtime)

    /** Where the car was last: a guest on some Wi-Fi is not at the gateway. */
    private var lastHost: String
        get() = prefs.getString("lastHost", "")!!
        set(v) = prefs.edit().putString("lastHost", v).apply()

    private fun finder() = Finder(getApplication(), { carWifi.network }, ::looked)
    internal var eyes = Eyes({ finder().near(address, lastHost) }, { p -> Car.answers(p.host, open = p::socket) }, { finder().onWifi }, { map().info() })

    private val looking = AtomicBoolean()
    /** The app is on screen, with no window of Android over it. */
    @Volatile private var watching = false
    /** Looks without an answer although the app is on the car's Wi-Fi. */
    private var silent = 0

    private val again = object : Runnable {
        override fun run() {
            if (!now.busy && looking.compareAndSet(false, true)) worker.execute { try { glance() } finally { looking.set(false) } }
            main.postDelayed(this, GLANCE_MS)
        }
    }

    /** While the app is on screen: notices by itself that the car is gone, or back. */
    fun watch(on: Boolean) {
        if (watching != on) history.add(if (on) "The app is on screen." else "The app is covered or left.")
        watching = on
        if (on) TaskService.seen(getApplication())
        carWifi.covered(!on)
        main.removeCallbacks(again)
        if (on) main.postDelayed(again, 1_000)
    }

    /** The app is left, not only covered by a window: what Android says now is not the owner's no. */
    fun left() {
        carWifi.covered(false)
        if (now.runs) tasks.add("The app is left; the task goes on.")
    }

    /**
     * One quiet look; the screen changes only with the answer. A car that does
     * not know this phone is left alone, and so are the set-up screens.
     */
    internal fun glance() {
        val s = now
        if (s.busy || s.trouble == Trouble.REFUSED || s.screen !in listOf(Screen.HOME, Screen.SHOT, Screen.RUN)) return
        fun tell(change: State.() -> State) = set { if (busy) this else change() } // the owner was quicker
        if (s.restarting) {
            val since = eyes.now() - restartedAt
            if (since < DOWN_MS) return // it may still answer on its way down
            if (since > RESTART_MS) tell { copy(restarting = false) }
        }
        val p = place
        if (s.car != null) {
            if (p != null && !carWifi.gone && (eyes.answers(p) || eyes.answers(p))) return
            place = null
            val back = carWifi.gone
            history.add("The car is gone.")
            val why = if (back || eyes.onWifi()) null else Trouble.NO_WIFI
            tell { copy(car = null, trouble = why, returning = back, note = if (screen == Screen.HOME) null else note) }
            return
        }
        if (carWifi.gone) {
            // Only asks, and never waits: the owner may tap meanwhile. Until they say no in Android's window.
            when (carWifi.ask()) {
                CarWifi.Answer.REFUSED -> leaveCar()
                CarWifi.Answer.FAILED -> carWifi.fresh()
                else -> if (!s.returning) tell { copy(returning = true, trouble = null) }
            }
            if (!eyes.onWifi()) return // else the owner may have joined it in the phone's settings
        }
        if (s.trouble == Trouble.NO_WIFI && eyes.onWifi()) tell { copy(trouble = null) }
        else if ((s.trouble == null && s.note == null && !s.returning || s.trouble?.notThere == true) && !eyes.onWifi()) tell { copy(trouble = Trouble.NO_WIFI) }
        place = eyes.near()
        if (place == null) {
            // On its Wi-Fi in name only, or the unit restarted: start anew.
            // Without SSH a new start changes nothing.
            if (s.trouble?.lacksSsh != true && carWifi.network != null && ++silent >= SILENT) { silent = 0; carWifi.drop() }
            return
        }
        silent = 0
        if (carWifi.gone) carWifi.release() // found another way
        try {
            val i = eyes.info()
            history.add("Connected to the car.")
            about(i)
            setupDone()
            if (carWifi.network != null) carsWifi()
            tell { copy(car = i, trouble = null, returning = false, restarting = false, host = place?.host.orEmpty(), note = if (screen == Screen.HOME) null else note) }
        } catch (_: KeyRefused) {
            place = null
            history.add("The car does not know this phone.")
            tell { copy(trouble = Trouble.REFUSED, returning = false) }
        } catch (e: Exception) {
            history.add("The car answers, but: ${Car.reason(e)}")
            place = null // still starting; the next look tells
        }
    }

    fun findCar(waitMs: Long = 0) = work({ copy(screen = Screen.HOME, car = null, trouble = null) }) { find(waitMs) }

    /** The other way in: no trip to the Wi-Fi settings, Android asks right here. */
    fun joinCar() = work({ copy(screen = Screen.HOME, car = null, trouble = null, joining = true) }) {
        place = null
        history.add("Connect was tapped.")
        val a = try { carWifi.join(wifiName, wifiPassword, wifiIsCars) } catch (e: IllegalArgumentException) { CarWifi.Answer.REFUSED } // characters Android does not take
        if (a != CarWifi.Answer.ON) {
            if (a == CarWifi.Answer.REFUSED || !wifiIsCars) carWifi.release()
            throw Problem(str(R.string.join_failed))
        }
        set { copy(joining = false) }
        try {
            find(waitMs = if (wifiIsCars) 10_000 else 4_000)
        } catch (e: KeyRefused) {
            carsWifi() // the car all the same
            throw e
        } catch (e: NotHere) {
            // The car's own Wi-Fi, only without SSH: letting go of it and asking for another one would mislead.
            if (e.trouble.lacksSsh && e.carNet) history.add("This looks like the car's Wi-Fi: staying on it.") else wrongWifi()
            throw e
        } catch (e: NotTheCar) {
            wrongWifi()
            throw e
        }
        carsWifi()
    }

    /** Joined, but no car there, such as the Wi-Fi at home: let go of it, or the app would look only there, and ask again. */
    private fun wrongWifi() {
        if (wifiIsCars) return // the unit is still starting
        val name = wifiName
        leaveCar()
        keepWifi("", "")
        set { copy(wrongWifi = name) }
    }

    fun wrongWifiSeen() = set { copy(wrongWifi = null) }

    /** Before the Wi-Fi settings: there the owner chooses, as always. */
    fun leaveCar() { carWifi.release(); set { copy(returning = false) } }

    /**
     * On the worker, which still needs the Wi-Fi to put a tile back; a join ends here.
     * With a task under way all of it stays, for the next [MainActivity] to take over.
     */
    override fun onCleared() { watch(false); if (now.runs) { left = this; return }; if (now.joining) carWifi.release(); worker.execute { follow { it.cancel() }; endPlacing(null); leaveCar() } }

    /** Set when the owner goes to the Wi-Fi settings from here: look for the car on the way back. */
    var lookOnReturn = false

    /** A task in the car, on the progress screen; finds the car first when that was not done yet. */
    private fun run(task: Task, job: (ClusterMap) -> Unit) =
        work({ copy(screen = Screen.RUN, task = task, step = null, progress = null, failed = false, output = "", details = false, file = null, saved = null, stopping = false) }, { copy(failed = true) }) {
            val since = System.nanoTime()
            fun took() = "${(System.nanoTime() - since) / 1_000_000_000} s"
            tasks.add("---- $task, app $version")
            try {
                if (place == null) find()
                job(map())
                tasks.add("---- $task: done after ${took()}")
            } catch (e: Exception) {
                tasks.add("---- $task: failed after ${took()}: ${Car.reason(e)}")
                throw e
            }
        }

    private fun kept(): Build? = if (keptBuild.exists()) keptBuild.inputStream().use(Build::read) else null

    fun install() = run(Task.INSTALL) {
        if (!it.install(kept() ?: throw Problem(str(R.string.home_no_build)))) throw Problem(str(R.string.run_failed))
        refreshQuietly()
    }

    fun uninstall() = run(Task.UNINSTALL) { if (!it.uninstall(kept())) throw Problem(str(R.string.run_failed)); refreshQuietly() }

    private fun reskin() = Reskin(::connect, ::say, ::step) { done, all -> set { copy(progress = done to all) } }

    fun reskinIn() = run(Task.RESKIN_IN) {
        if (!keptReskin.exists()) throw Problem(str(R.string.home_no_build))
        val missing = reskin().install(ReskinBuild.from(keptReskin.inputStream().use(Build::unzip)))
        if (missing.isNotEmpty()) set { copy(note = getApplication<Application>().getString(R.string.reskin_not_kept, missing.joinToString()) + "\n\n" + str(Task.RESKIN_IN.doneText)) }
        refreshQuietly()
    }

    fun reskinOut() = run(Task.RESKIN_OUT) { reskin().uninstall(); refreshQuietly() }

    fun test(smooth: Boolean) = run(if (smooth) Task.TEST_SMOOTH else Task.TEST) { tested(reskin().test(smooth)) }

    fun reskinLogs() = run(Task.RESKIN_LOGS) {
        val f = fresh("mmi-reskin-logs", "yyyyMMdd-HHmm", "zip")
        val n = f.outputStream().use { reskin().logs(it) }
        say("$n files from the car.")
        set { copy(file = f) }
    }

    private fun tested(result: List<String>) {
        val ran = Reskin.ok(result) || Reskin.stopped(result)
        if (!ran && now.task.test) throw Problem(str(R.string.test_failed))
        val f = fresh("mmi-reskin-test", "yyyyMMdd-HHmm", "txt").apply { writeText(result.joinToString("\n", postfix = "\n")) }
        set { copy(file = f.takeIf { result.size > 1 }, note = (listOfNotNull(str(R.string.test_stopped).takeIf { Reskin.stopped(result) }) + Reskin.summary(result)).joinToString("\n").ifEmpty { null }) }
    }

    /** From Home, also when the app was closed meanwhile. */
    fun stopTest() = run(Task.STOP) { reskin().stop() }

    /** While [test] waits for the result: on a thread of its own, and [test] then sees the end. */
    fun stopNow() {
        if (now.stopping || !now.busy || !now.task.test) return
        set { copy(stopping = true) }
        Thread {
            try { reskin().stop() } catch (e: Exception) { say(e.message.orEmpty()); set { copy(stopping = false) } }
        }.start()
    }

    /** Home shows the other software that is kept here. */
    private fun tsr() = Tsr(::connect, map(), ::say, ::step) { done, all -> set { copy(progress = done to all) } }
    private fun keptTsr(): TsrBuild? = if (keptTsr.exists()) TsrBuild.from(keptTsr.inputStream().use(Build::unzip)) else null

    fun tsrIn() = run(Task.TSR_IN) {
        if (!tsr().install(keptTsr() ?: throw Problem(str(R.string.home_no_build)))) throw Problem(str(R.string.run_failed))
        refreshQuietly()
    }

    fun tsrOut() = run(Task.TSR_OUT) { if (!tsr().uninstall(keptTsr())) throw Problem(str(R.string.run_failed)); refreshQuietly() }

    fun tsrStatus() = run(Task.TSR_STATUS) { say(tsr().status(keptTsr())); set { copy(details = true) } }

    fun switchTo(kind: Kind) { prefs.edit().putString("shows", kind.name).apply(); set { if (busy) this else copy(kind = kind, note = null) } }

    private var restartedAt = 0L

    /** As ten seconds on the power button. Home then waits for the car by itself. */
    fun restart() = work({ copy(screen = if (screen == Screen.TUNE) Screen.TUNE else Screen.HOME) }) {
        if (place == null) find()
        map().restart()
        restarted()
    }

    internal fun restarted() {
        restartedAt = eyes.now()
        place = null
        history.add("The unit was told to restart.")
        set { copy(screen = Screen.HOME, car = null, trouble = null, look = null, page = null, restarting = true) }
    }

    fun status() = run(Task.STATUS) { say(it.status(kept())); set { copy(details = true) } }

    fun logs() = run(Task.LOGS) { m ->
        val f = fresh("clustermap-logs", "yyyyMMdd-HHmm", "zip")
        val n = f.outputStream().use { m.logs(kept(), it) }
        say("$n files from the car.")
        set { copy(file = f) }
    }

    private val cockpit = Cockpit(::connect)

    fun tune() = work({ copy(screen = Screen.TUNE, look = null, page = null) }) {
        if (place == null) find()
        if (map().info().menu.not()) { map().bring(kept()); refresh() }
        val l = cockpit.look()
        set { copy(look = l) }
    }

    fun page(name: String?) = set { if (busy) this else copy(page = name, note = null) }

    fun change(entry: Entry) {
        val before = now.look ?: return
        work({ this }) {
            val (said, l) = cockpit.run(entry, before)
            val text = Cockpit.note(said).takeLast(NOTE_LINES).toMutableList()
            if (Cockpit.needsInstall(said)) text += str(R.string.tune_install)
            set { copy(look = l, car = car?.copy(due = l.due), note = text.joinToString("\n").ifEmpty { null }) }
        }
    }

    fun turn(dial: Item.Dial, to: Int) {
        val before = now.look ?: return
        work({ this }) { val l = cockpit.turn(dial, to, before); set { copy(look = l, note = str(R.string.placed)) } }
    }

    /** Open while a tile is placed; only the worker uses it. */
    private var placing: Cockpit.Placing? = null
    @Volatile private var wanted: Gaps? = null
    private val sending = AtomicBoolean()

    fun startPlacing(tile: Tile) {
        val before = now.look ?: return
        work({ this }) {
            val p = cockpit.place(tile, before)
            placing = p
            wanted = null
            set { copy(screen = Screen.PLACE, tile = tile, box = p.start, gaps = Gaps.of(p.start)) }
            main.postDelayed(stillThere, STILL_MS)
        }
    }

    /** The tile at [box]; [gaps] when they are not simply those of the box. */
    fun move(box: Box, gaps: Gaps = Gaps.of(box)) {
        if (now.busy || now.screen != Screen.PLACE) return
        set { copy(box = box, gaps = gaps) }
        wanted = gaps
        // Only the newest place goes out: a fast wheel must not queue up.
        if (sending.compareAndSet(false, true)) worker.execute { sending.set(false); wanted?.let { g -> wanted = null; follow { it.show(g) } } }
    }

    private fun State.ownAt(b: Box) = if (gaps == Gaps.OWN) copy(box = b) else this

    /** The player's own place: it says itself where that is. */
    fun ownPlace() {
        if (now.busy || now.screen != Screen.PLACE) return
        set { copy(gaps = Gaps.OWN) }
        wanted = null
        worker.execute { follow { p -> p.show(Gaps.OWN); Thread.sleep(OWN_MS); p.still()?.let { b -> set { ownAt(b) } } } }
    }

    private val stillThere = object : Runnable {
        override fun run() {
            if (now.screen != Screen.PLACE) return
            val sent = now
            worker.execute {
                follow { p ->
                    val b = p.still() ?: return@follow
                    val at = sent.box ?: return@follow
                    val off = sent.gaps != Gaps.OWN && (kotlin.math.abs(b.x - at.x) > NEAR || kotlin.math.abs(b.y - at.y) > NEAR)
                    set { if (box !== at || screen != Screen.PLACE) this else copy(note = if (off) str(R.string.place_not_shown) else null) }
                }
            }
            main.postDelayed(this, STILL_MS)
        }
    }

    /** On the worker; a lost connection ends the placing. */
    private fun follow(job: (Cockpit.Placing) -> Unit) {
        val p = placing ?: return
        try { job(p) } catch (e: Problem) { endPlacing(e.message) }
    }

    private fun endPlacing(note: String?) {
        placing?.close()
        placing = null
        set { if (screen == Screen.PLACE) copy(screen = Screen.TUNE, note = note) else this }
    }

    fun savePlace() {
        val g = now.gaps
        val before = now.look
        work({ this }) {
            val said = try {
                placing?.save(g) ?: throw Problem(Car.LOST)
                before?.let { b -> val l = cockpit.again(b); set { copy(look = l) } }
                str(R.string.placed)
            } catch (e: Problem) { e.message }
            endPlacing(said)
        }
    }

    fun cancelPlace() {
        set { copy(screen = Screen.TUNE, note = null) }
        worker.execute { follow { it.cancel() }; endPlacing(null) }
    }

    fun shot(task: Task) = run(task) {
        val s = Screens(::connect, ::say)
        val cluster = task == Task.CLUSTER
        val p = if (cluster) s.cluster() else s.centre()
        val sent = p.sent
        val whole = if (sent != null) sent.part.let { still(sent.h264, sent.width, sent.height, it.left, it.top, it.width, it.height) } ?: throw Problem(str(R.string.shot_not_decoded))
            else p.cluster?.let { join(cut(p.png), it) }
        if (p.cluster != null) say(if (whole != null) "Joined the two pictures." else "The two pictures do not fit together: did the map move?")
        val f = fresh(if (cluster) "cluster" else "centre", "yyyyMMdd-HHmmss", "png").apply { writeBytes(whole ?: if (cluster) cut(p.png) else p.png) }
        set { copy(file = f, note = listOfNotNull(R.string.shot_part.takeIf { p.part && whole == null }, (if (now.car?.installed == false) R.string.shot_not_installed else if (p.phoneRuns) R.string.shot_put_back else R.string.shot_own_map).takeIf { p.ownMap }).joinToString("\n\n") { str(it) }.ifEmpty { null }) }
    }

    /** The only file the app keeps for saving. */
    private fun fresh(name: String, time: String, type: String): File {
        val dir = File(getApplication<Application>().cacheDir, "files").apply { deleteRecursively(); mkdirs() }
        return File(dir, "$name-${SimpleDateFormat(time, Locale.ROOT).format(Date())}.$type")
    }

    /** Puts [f] in the gallery or in Downloads; [to] is a place the owner chose, for Android 9 and older. */
    fun save(f: File, picture: Boolean, to: Uri? = null) = worker.execute {
        val said = try {
            val app = getApplication<Application>()
            if (to != null) write(f, to) else if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) store(f, picture)
            app.getString(if (to != null) R.string.saved else if (picture) R.string.saved_picture else R.string.saved_download, f.name)
        } catch (e: Exception) {
            null
        }
        set { if (said != null) copy(saved = said) else copy(note = str(R.string.not_saved)) }
    }

    private fun write(f: File, to: Uri) =
        (getApplication<Application>().contentResolver.openOutputStream(to) ?: throw java.io.IOException()).use { o -> f.inputStream().use { it.copyTo(o) } }

    @RequiresApi(android.os.Build.VERSION_CODES.Q)
    private fun store(f: File, picture: Boolean) {
        val r = getApplication<Application>().contentResolver
        val v = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, f.name)
            put(MediaStore.MediaColumns.MIME_TYPE, if (picture) "image/png" else if (f.extension == "txt") "text/plain" else "application/zip")
            put(MediaStore.MediaColumns.RELATIVE_PATH, if (picture) "Pictures/MIB2 Companion" else "Download")
        }
        val uri = r.insert(if (picture) MediaStore.Images.Media.EXTERNAL_CONTENT_URI else MediaStore.Downloads.EXTERNAL_CONTENT_URI, v) ?: throw java.io.IOException()
        try { write(f, uri) } catch (e: Exception) { r.delete(uri, null, null); throw e }
    }

    fun again() = when (now.task) { Task.INSTALL -> install(); Task.UNINSTALL -> uninstall(); Task.LOGS -> logs(); Task.STATUS -> status(); Task.CENTRE, Task.CLUSTER -> shot(now.task)
        Task.RESKIN_IN -> reskinIn(); Task.RESKIN_OUT -> reskinOut(); Task.TEST -> test(false); Task.TEST_SMOOTH -> test(true); Task.STOP -> stopTest(); Task.RESKIN_LOGS -> reskinLogs()
        Task.TSR_IN -> tsrIn(); Task.TSR_OUT -> tsrOut(); Task.TSR_STATUS -> tsrStatus() }

    /** The task itself worked: losing the Wi-Fi right after it must not call it failed. */
    private fun refreshQuietly() = try { refresh() } catch (_: Exception) { set { copy(car = null) } }

    /** Checks a build and keeps a copy: it is chosen at home, and the file may be gone at the car. What is in the zip decides which software it is. */
    fun openBuild(uri: Uri) = work({ copy(screen = Screen.HOME) }) {
        val fresh = File(keptBuild.path + ".new")
        getApplication<Application>().contentResolver.openInputStream(uri)?.use { i -> fresh.outputStream().use { i.copyTo(it) } }
            ?: throw Problem("Could not open this file.")
        keep(fresh)
    }

    /** ClusterMap's releases; the owner then chooses one. */
    fun askReleases() = work({ copy(screen = Screen.HOME, trouble = null, fetching = str(R.string.fetch_list)) }) {
        val all = Releases.list()
        if (all.isEmpty()) throw Problem(str(R.string.no_releases))
        set { copy(releases = all) }
    }

    fun releasesSeen() = set { copy(releases = null) }

    fun download(r: Release) = work({ copy(screen = Screen.HOME, trouble = null, fetching = r.tag) }) {
        val fresh = File(keptBuild.path + ".new")
        try { Releases.fetch(r, fresh) { p -> if (now.progress?.first != p) set { copy(progress = p to 100) } } } catch (e: Exception) { fresh.delete(); throw e }
        keep(fresh)
        set { copy(note = str(R.string.fetched)) }
    }

    /** [fresh] becomes the build on this phone, if it is one. */
    private fun keep(fresh: File) {
        val (kind, version) = try {
            val all = fresh.inputStream().use(Build::unzip)
            if (ReskinBuild.fits(all)) Kind.RESKIN to ReskinBuild.from(all).version else if (TsrBuild.fits(all)) Kind.TSR to TsrBuild.from(all).label else Kind.MAP to Build.from(all).version
        } catch (e: Problem) { fresh.delete(); throw e }
        if (!fresh.renameTo(file(kind))) throw Problem("Could not keep a copy of the build. Is the phone full?")
        prefs.edit().putString(kind.key, version).putString("shows", kind.name).apply()
        set { when (kind) { Kind.MAP -> copy(build = version, kind = kind); Kind.RESKIN -> copy(reskin = version, kind = kind); Kind.TSR -> copy(tsr = version, kind = kind) } }
    }

    /** The card's files, and whether SSH is among them: without internet it only lets the phone in. */
    private fun cardFiles(): Pair<Map<String, ByteArray>, Boolean> {
        val app = getApplication<Application>()
        set { copy(note = str(R.string.card_fetching)) }
        val ssh = try { SshFiles.get(File(app.filesDir, "ssh")) } catch (e: Exception) { history.add("No SSH for the card: ${Car.reason(e)}"); emptyMap() }
        set { copy(note = str(R.string.card_writing)) }
        return SdPackage.files(app.assets.open("add-ssh-key.zip"), key, ssh) to ssh.isNotEmpty()
    }

    fun saveZip(uri: Uri) = work({ this }) {
        val out = getApplication<Application>().contentResolver.openOutputStream(uri) ?: throw Problem("Could not write this file.")
        val (files, ssh) = out.use { o -> cardFiles().also { SdPackage.writeZip(it.first, o) } }
        history.add("Card zip saved, ${files.size} files, SSH ${if (ssh) "on it" else "not on it"}.")
        setupDone()
        throw Said(if (ssh) R.string.zip_saved else R.string.zip_saved_no_ssh)
    }

    fun writeCard(tree: Uri) = work({ this }) {
        val app = getApplication<Application>()
        val root = DocumentFile.fromTreeUri(app, tree) ?: throw Said(R.string.card_failed)
        // Only the top of a drive: the unit does not look in folders. Never over another package.
        if (!DocumentsContract.getTreeDocumentId(tree).endsWith(":")) throw Said(R.string.card_failed)
        if (listOf("metainfo2.txt", "Swdlautorun.txt", "AddSSHKey", "ClusterMap", "Toolbox").any { root.findFile(it) != null }) throw Said(R.string.card_not_empty)
        val (files, ssh) = cardFiles()
        for ((name, data) in files) {
            val parts = name.split('/')
            var dir = root
            for (d in parts.dropLast(1)) dir = dir.findFile(d) ?: dir.createDirectory(d) ?: throw Said(R.string.card_failed)
            // octet-stream, or Android adds an extension of its own to the name.
            val f = dir.createFile("application/octet-stream", parts.last()) ?: throw Said(R.string.card_failed)
            app.contentResolver.openOutputStream(f.uri)?.use { it.write(data) } ?: throw Said(R.string.card_failed)
            val back = app.contentResolver.openInputStream(f.uri)?.use { it.readBytes() }
            if (f.name != parts.last() || back == null || !back.contentEquals(data)) throw Said(R.string.card_failed)
        }
        history.add("Card written, ${files.size} files, SSH ${if (ssh) "on it" else "not on it"}.")
        setupDone()
        throw Said(if (ssh) R.string.card_written else R.string.card_written_no_ssh)
    }

    /** The command holds this phone's key, made here if it is the first use. */
    fun withCommand(use: (String) -> Unit) = work({ this }) {
        val c = key.allowCommand
        main.post { use(c) }
        setupDone()
        throw Said(R.string.command_copied)
    }

    companion object {
        /** Its screen was closed during a task. */
        @android.annotation.SuppressLint("StaticFieldLeak") // it holds the application only
        private var left: MainModel? = null

        /** A new one, or the one that still works or has just ended, so that there are never two at the car. */
        val factory = viewModelFactory { initializer { left?.also { left = null } ?: MainModel(this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY]!!) } }

        private const val NOTE_NS = 500_000_000L
        private const val GLANCE_MS = 5_000L
        private const val SILENT = 6
        private const val BACK_MS = 20_000L
        private const val DOWN_MS = 20_000L
        private const val RESTART_MS = 240_000L
        private const val NOTE_LINES = 8
        private const val STILL_MS = 5_000L
        private const val OWN_MS = 700L
        private const val NEAR = 4
    }

    /** Ends a job with a note for the screen, good or bad. */
    private fun Said(@StringRes id: Int) = Problem(str(id))
}
