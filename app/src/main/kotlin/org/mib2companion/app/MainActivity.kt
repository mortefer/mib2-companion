package org.mib2companion.app

import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.addCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.FileProvider
import androidx.core.content.IntentCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.mib2companion.app.databinding.ActivityMainBinding
import org.mib2companion.app.databinding.RowPageBinding
import org.mib2companion.app.databinding.WheelRowBinding
import org.mib2companion.core.Box
import org.mib2companion.core.ClusterMap.Step
import org.mib2companion.core.Cockpit
import org.mib2companion.core.Entry
import org.mib2companion.core.Gaps
import org.mib2companion.core.Item
import org.mib2companion.core.Reskin
import org.mib2companion.core.Tile
import org.mib2companion.core.Tsr

class MainActivity : ComponentActivity() {
    private val model: MainModel by viewModels()
    private lateinit var ui: ActivityMainBinding

    private val pickBuild = registerForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(model::openBuild) }
    private val pickCard = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { it?.let(model::writeCard) }
    private val pickZip = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { it?.let(model::saveZip) }
    private val pickWifi = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        if (it.resultCode == RESULT_OK) askWifi(WifiPick.name(it.data))
    }
    private val pickPlace = registerForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { to ->
        val s = model.state.value!!
        ui.runMain.isEnabled = true
        if (to != null && s.file != null) model.save(s.file, s.task.picture, to)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        ui = ActivityMainBinding.inflate(layoutInflater)
        setContentView(ui.root)
        ViewCompat.setOnApplyWindowInsetsListener(ui.root) { v, w ->
            val b = w.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            w
        }

        ui.setupCard.setOnClickListener { model.show(Screen.CARD_GUIDE) }
        ui.setupDevice.setOnClickListener { model.show(Screen.DEVICE_GUIDE) }
        ui.noSsh.setOnClickListener { model.show(Screen.SSH_GUIDE) }
        ui.homeSsh.setOnClickListener { model.show(Screen.CARD_GUIDE) }
        ui.lookAgain.setOnClickListener { model.findCar() }
        ui.homeLog.setOnClickListener { shareLog() }
        ui.runLog.setOnClickListener { shareLog() }
        ui.toolboxGet.setOnClickListener { open("https://github.com/jilleb/mib2-toolbox/releases/tag/v4.1") }
        ui.toolboxSsh.setOnClickListener { open("https://github.com/jilleb/mib2-toolbox/wiki/SSH-Login") }
        ui.skip.setOnClickListener { model.skipSetup() }
        ui.writeCard.setOnClickListener { pickCard.launch(null) }
        ui.saveZip.setOnClickListener { pickZip.launch("add-ssh-key.zip") }
        ui.copyCommand.setOnClickListener {
            model.withCommand { getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("SSH", it)) }
        }
        ui.cardFind.setOnClickListener { model.findCar() }
        ui.deviceFind.setOnClickListener { model.findCar() }
        ui.factPhoneRow.setOnClickListener { chooseBuild() }
        ui.shot.setOnClickListener { model.show(Screen.SHOT) }
        ui.tuneOpen.setOnClickListener { model.tune() }
        ui.tuneBack.setOnClickListener { leaveTune() }
        ui.tuneRestart.setOnClickListener { askRestart() }
        ui.placeCancel.setOnClickListener { model.cancelPlace() }
        ui.placeSave.setOnClickListener { model.savePlace() }
        ui.ownPlace.setOnClickListener { model.ownPlace() }
        ui.preview.onMove = { x, y -> model.state.value!!.box?.let { model.move(it.at(x, y)) } }
        wheel(ui.wheelX, R.string.across) { b, by -> b.at(b.x + by, b.y) }
        wheel(ui.wheelY, R.string.down) { b, by -> b.at(b.x, b.y + by) }
        wheel(ui.wheelSize, R.string.size) { b, by -> model.state.value!!.tile?.sized(b, b.h + by) ?: b }
        ui.shotCentre.setOnClickListener { model.shot(Task.CENTRE) }
        ui.shotCluster.setOnClickListener { model.shot(Task.CLUSTER) }
        ui.more.setOnClickListener { menu() }
        ui.runDetails.setOnClickListener { model.toggleDetails() }
        ui.runBack.setOnClickListener { leaveRun() }

        onBackPressedDispatcher.addCallback(this) {
            val s = model.state.value!!
            when {
                // Work goes on in the background; leaving it half done is not offered.
                s.busy || s.screen == Screen.HOME || s.screen == Screen.SETUP -> moveTaskToBack(true)
                s.screen == Screen.RUN -> leaveRun()
                s.screen == Screen.PLACE -> model.cancelPlace()
                s.screen == Screen.TUNE -> leaveTune()
                s.screen == Screen.SHOT || (s.screen == Screen.SSH_GUIDE || s.screen == Screen.CARD_GUIDE) && s.from == Screen.HOME -> model.show(Screen.HOME)
                else -> model.show(Screen.SETUP)
            }
        }
        model.state.observe(this, ::render)
        if (savedInstanceState == null) take(intent)
    }

    override fun onResume() {
        super.onResume()
        if (model.lookOnReturn) { model.lookOnReturn = false; model.findCar(waitMs = 10_000) }
        model.watch(true)
    }

    override fun onPause() {
        super.onPause()
        model.watch(false)
    }

    override fun onStop() {
        super.onStop()
        model.left()
    }

    /** From a screenshot back to the choice: the other screen is often next. */
    private fun leaveRun() = model.show(if (model.state.value!!.task.picture) Screen.SHOT else Screen.HOME)

    private fun wifiSettings() {
        model.leaveCar()
        model.lookOnReturn = true
        startActivity(Intent(Settings.ACTION_WIFI_SETTINGS))
    }

    private fun open(page: String) = try {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(page)))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(this, page, Toast.LENGTH_LONG).show()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        take(intent)
    }

    /** A build shared to the app from a chat, or opened from Files. */
    private fun take(intent: Intent) {
        val uri = when (intent.action) {
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            Intent.ACTION_VIEW -> intent.data
            else -> null
        }
        if (uri?.scheme == "content") model.openBuild(uri)
    }

    /** With more than one kind kept here, a tap also switches between them. */
    private fun chooseBuild() {
        val s = model.state.value!!
        val kept = listOf(Triple(Kind.MAP, R.string.kept_map, s.build), Triple(Kind.RESKIN, R.string.kept_reskin, s.reskin), Triple(Kind.TSR, R.string.kept_tsr, s.tsr))
            .filter { it.third != null }.map { (k, name, version) -> getString(name, version) to { model.switchTo(k) } }.takeIf { it.size > 1 }.orEmpty()
        val items = kept + listOf(getString(R.string.from_github) to model::askReleases, getString(R.string.from_file) to ::pickFile)
        MaterialAlertDialogBuilder(this).setTitle(R.string.fact_phone)
            .setItems(items.map { it.first }.toTypedArray()) { _, i -> items[i].second() }.setNegativeButton(R.string.cancel, null).show()
    }

    private fun chooseRelease(all: List<Release>) {
        val names = all.map { if (it.beta) getString(R.string.beta, it.tag) else it.tag }.toTypedArray()
        MaterialAlertDialogBuilder(this).setTitle(R.string.releases_title)
            .setItems(names) { _, i -> model.download(all[i]) }.setNegativeButton(R.string.cancel, null).show()
    }

    private fun pickFile() = pickBuild.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))

    private fun menu() = PopupMenu(this, ui.more).apply {
        val items = listOfNotNull<Pair<Int, () -> Unit>>(
            R.string.menu_build to ::chooseBuild,
            (R.string.menu_wifi to ::chooseWifi).takeIf { canJoin },
            R.string.menu_address to ::askAddress,
            (R.string.restart to ::askRestart).takeIf { model.state.value!!.car != null },
            R.string.menu_setup to { model.show(Screen.SETUP) },
            R.string.menu_history to ::logs,
            // Whatever Home shows: what is in the car can always be taken off.
            (R.string.menu_reskin_out to { ask(getString(R.string.reskin_out_question), R.string.reskin_out_warning, R.string.uninstall, model::reskinOut) })
                .takeIf { model.state.value!!.let { it.car?.reskin != null || it.car != null && it.kind == Kind.RESKIN } },
            (R.string.menu_tsr_out to { ask(getString(R.string.tsr_out_question), R.string.tsr_out_warning, R.string.uninstall, model::tsrOut) }).takeIf { model.state.value!!.car?.tsr != null },
            R.string.menu_uninstall to { ask(getString(R.string.uninstall_question), R.string.uninstall_warning, R.string.uninstall, model::uninstall) },
            R.string.menu_licences to ::licences,
        )
        items.forEachIndexed { i, (t, _) -> menu.add(0, i, i, t) }
        menu.add(0, items.size, items.size, getString(R.string.menu_version, model.version)).isEnabled = false // only to read
        setOnMenuItemClickListener { items[it.itemId].second(); true }
    }.show()

    private fun askInstall() = ask(getString(R.string.install_question, model.state.value!!.build), R.string.install_warning, R.string.install_now, model::install)

    private fun askReskin() = ask(getString(R.string.install_question, getString(R.string.kept_reskin, model.state.value!!.reskin)), R.string.install_warning, R.string.install_now, model::reskinIn)

    private fun askTsr() = ask(getString(R.string.install_question, getString(R.string.kept_tsr, model.state.value!!.tsr)), R.string.tsr_warning, R.string.install_now, model::tsrIn)

    private fun askRestart() = ask(getString(R.string.restart_question), R.string.restart_warning, R.string.restart_now, model::restart)

    /** For when something does not work: what happened, to send, to keep or to read. */
    private fun logs() {
        val items = listOfNotNull<Pair<Int, () -> Unit>>(
            R.string.log_share to ::shareLog,
            R.string.log_copy to { copyLog(); Toast.makeText(this, R.string.command_copied, Toast.LENGTH_SHORT).show() },
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) R.string.log_save to { model.saveReport { Toast.makeText(applicationContext, it, Toast.LENGTH_LONG).show() } } else null,
            R.string.log_read to ::readLog,
        )
        MaterialAlertDialogBuilder(this).setTitle(R.string.menu_history)
            .setItems(items.map { getString(it.first) }.toTypedArray()) { _, i -> items[i].second() }.setNegativeButton(R.string.cancel, null).show()
    }

    /** As a file, through Android's own list of apps. */
    private fun shareLog() = try {
        val uri = FileProvider.getUriForFile(this, "$packageName.files", model.reportFile())
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri).putExtra(Intent.EXTRA_SUBJECT, getString(R.string.log_subject, model.version))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(null, uri) // the permission goes with it through the list
        startActivity(Intent.createChooser(send, getString(R.string.menu_history)))
    } catch (_: Exception) { // no app for it, or a full phone
        copyLog()
        Toast.makeText(this, R.string.log_none, Toast.LENGTH_LONG).show()
    }

    /** The newest part: a GitHub comment takes 65,536 characters, and Android's clipboard not much more. */
    private fun copyLog() = getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(getString(R.string.menu_history), short(model.report())))

    private fun short(all: String) = if (all.length <= COPIED) all else all.take(COPIED / 6) + "\n[...]\n" + all.takeLast(COPIED * 5 / 6)

    private fun readLog() {
        MaterialAlertDialogBuilder(this).setTitle(R.string.menu_history).setMessage(short(model.report()))
            .setPositiveButton(R.string.log_share) { _, _ -> shareLog() }.setNegativeButton(R.string.done, null).show()
    }

    private fun licences() {
        val text = assets.open("licences.txt").bufferedReader().use { it.readText() }
        MaterialAlertDialogBuilder(this).setTitle(R.string.menu_licences).setMessage(text).setPositiveButton(R.string.done, null).show()
    }

    private fun askAddress() {
        val edit = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_PHONE
            keyListener = android.text.method.DigitsKeyListener.getInstance("0123456789.")
            hint = "10.173.189.1"
            contentDescription = getString(R.string.menu_address)
            setText(model.address)
        }
        val side = (24 * resources.displayMetrics.density).toInt()
        val box = FrameLayout(this).apply { setPadding(side, 0, side, 0); addView(edit) }
        MaterialAlertDialogBuilder(this).setTitle(R.string.menu_address).setMessage(R.string.address_text).setView(box)
            .setPositiveButton(R.string.save) { _, _ -> model.address = edit.text.toString().trim() }
            .setNegativeButton(R.string.cancel, null).show()
    }

    private val canJoin = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

    /** From Android's list; typing the name is what remains when there is no list. */
    private fun chooseWifi() {
        if (!WifiPick.offered(this)) return askWifi()
        if (!LocationManagerCompat.isLocationEnabled(getSystemService(LocationManager::class.java))) {
            MaterialAlertDialogBuilder(this).setTitle(R.string.menu_wifi).setMessage(R.string.location_text)
                .setPositiveButton(R.string.location_settings) { _, _ -> startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }
                .setNegativeButton(R.string.type_name) { _, _ -> askWifi() }.show()
            return
        }
        WifiPick.start(this, { pickWifi.launch(IntentSenderRequest.Builder(it).build()) }) {
            Toast.makeText(this, R.string.no_list, Toast.LENGTH_LONG).show()
            askWifi()
        }
    }

    /** As the car shows them: readable, because they are copied from its screen. [chosen]: the name from the list. */
    private fun askWifi(chosen: String = "") {
        val known = model.wifiName
        fun field(hintText: Int, value: String) = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            hint = getString(hintText)
            contentDescription = getString(hintText)
            setText(value)
        }
        val name = field(R.string.wifi_name, chosen.ifEmpty { known })
        val password = field(R.string.wifi_password, if (chosen.isEmpty() || chosen == known) model.wifiPassword else "")
        val side = (24 * resources.displayMetrics.density).toInt()
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(side, 0, side, 0); addView(name); addView(password) }
        val d = MaterialAlertDialogBuilder(this).setTitle(R.string.menu_wifi).setMessage(R.string.wifi_text).setView(box)
            .setPositiveButton(R.string.connect, null).setNegativeButton(R.string.cancel, null).show()
        if (chosen.isNotEmpty()) password.requestFocus()
        // Its own listener, so that a wrong entry leaves the window open.
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val n = name.text.toString().trim(); val p = password.text.toString().trim()
            name.error = if (n.isEmpty()) getString(R.string.wifi_name_empty) else null
            password.error = if (p.isNotEmpty() && p.length !in 8..63) getString(R.string.wifi_password_short) else null
            if (name.error == null && password.error == null) { model.keepWifi(n, p); d.dismiss(); model.joinCar() }
        }
    }

    private fun ask(title: String, text: Int, yes: Int, then: () -> Unit) {
        MaterialAlertDialogBuilder(this).setTitle(title).setMessage(text)
            .setPositiveButton(yes) { _, _ -> then() }.setNegativeButton(R.string.cancel, null).show()
    }

    private fun render(s: State) {
        if (s.wrongWifi != null && !s.busy) {
            model.wrongWifiSeen()
            Toast.makeText(this, getString(R.string.no_car_on, s.wrongWifi), Toast.LENGTH_LONG).show()
            chooseWifi()
            return
        }
        if (s.releases != null && !s.busy) {
            model.releasesSeen()
            chooseRelease(s.releases)
            return
        }
        val screens = mapOf(Screen.HOME to ui.home, Screen.SETUP to ui.setup, Screen.CARD_GUIDE to ui.cardGuide, Screen.DEVICE_GUIDE to ui.deviceGuide, Screen.SSH_GUIDE to ui.sshGuide, Screen.SHOT to ui.shotPage, Screen.TUNE to ui.tune, Screen.PLACE to ui.placing, Screen.RUN to ui.run)
        screens.forEach { (k, v) ->
            if (k == s.screen && !v.isVisible) v.scrollTo(0, 0)
            v.isVisible = k == s.screen
        }
        when (s.screen) {
            Screen.HOME -> home(s)
            Screen.RUN -> run(s)
            Screen.TUNE -> tune(s)
            Screen.PLACE -> place(s)
            else -> {
                ui.cardNote.text = s.note
                ui.deviceNote.text = s.note
                for (b in listOf(ui.writeCard, ui.saveZip, ui.copyCommand, ui.cardFind, ui.deviceFind)) b.isEnabled = !s.busy
            }
        }
        val keepOn = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        if (s.busy) window.addFlags(keepOn) else window.clearFlags(keepOn)
    }

    private fun home(s: State) {
        val car = s.car
        val reskin = s.kind == Kind.RESKIN
        val tsr = s.kind == Kind.TSR
        val same = if (reskin) car?.reskin != null && car.reskin == s.reskin else if (tsr) car?.tsr != null && car.tsr == s.tsr else car != null && s.build != null && s.build == car.version
        val install = when {
            same -> R.string.install_again
            tsr -> if (car?.tsr != null) R.string.tsr_update else R.string.tsr_install
            else -> if (car?.installed == true) R.string.update else R.string.install
        }
        val title: Int; val text: Int; val button: Int; val act: () -> Unit
        when {
            s.joining -> { title = R.string.home_joining; text = R.string.home_joining_text; button = R.string.find_car; act = {} }
            s.fetching != null -> { title = R.string.home_fetching; text = R.string.home_fetching_text; button = R.string.find_car; act = {} }
            s.busy -> { title = R.string.home_looking; text = R.string.home_looking_text; button = R.string.find_car; act = {} }
            s.restarting && s.trouble != Trouble.REFUSED -> { title = R.string.home_restarting; text = R.string.home_restarting_text; button = R.string.wifi_settings; act = ::wifiSettings }
            s.returning -> { title = R.string.home_returning; text = R.string.home_returning_text; button = R.string.wifi_settings; act = ::wifiSettings }
            s.trouble != null -> {
                title = s.trouble.title; text = s.trouble.text
                if (s.trouble == Trouble.REFUSED) { button = R.string.let_in; act = { model.show(Screen.SETUP) } }
                else { button = R.string.wifi_settings; act = ::wifiSettings }
            }
            car == null -> { title = R.string.home_away; text = R.string.home_away_text; button = R.string.find_car; act = model::findCar }
            reskin -> {
                title = R.string.home_connected
                text = if (same) R.string.reskin_same else R.string.home_ready
                button = if (same) R.string.test_run else if (car.reskin != null) R.string.reskin_update else R.string.reskin_install
                act = if (same) ({ model.test(false) }) else ::askReskin
            }
            car.due -> { title = R.string.home_connected; text = R.string.due; button = R.string.restart; act = ::askRestart }
            tsr -> { title = R.string.home_connected; text = if (same) R.string.home_same else R.string.home_ready; button = install; act = ::askTsr }
            s.build == null -> { title = R.string.home_connected; text = R.string.home_no_build; button = R.string.choose_build; act = ::chooseBuild }
            else -> {
                title = R.string.home_connected
                text = if (same) R.string.home_same else R.string.home_ready
                button = install
                act = ::askInstall
            }
        }
        ui.homeTitle.setText(title)
        ui.homeText.text = s.note.takeIf { s.trouble == null && !s.busy && !s.restarting } ?: if (s.joining) getString(text, model.wifiName) else if (s.fetching != null) s.progress?.let { getString(text, s.fetching, it.first) } ?: s.fetching else getString(text)
        // Without the car the app's own way in comes first; the phone's settings are the second one.
        val join = canJoin && car == null && s.trouble != Trouble.REFUSED
        ui.main.setText(if (join) R.string.join else button)
        ui.main.setOnClickListener { if (!join) act() else if (model.wifiIsCars) model.joinCar() else chooseWifi() }
        // While a restart is due it comes first, and another build can still be installed.
        val other = !join && !reskin && car?.due == true && (tsr || s.build != null)
        val smooth = reskin && same
        ui.second.isVisible = (join || other || smooth) && !s.busy
        ui.second.setText(if (smooth) R.string.test_smooth else if (other) install else button)
        ui.second.setOnClickListener { if (smooth) model.test(true) else if (other) (if (tsr) askTsr() else askInstall()) else act() }
        ui.factCar.text = when {
            car == null -> getString(R.string.not_checked)
            reskin -> car.reskin?.let { if (it == Reskin.DAMAGED) getString(R.string.reskin_damaged) else getString(R.string.kept_reskin, it) } ?: getString(R.string.no_reskin)
            tsr -> car.tsr?.let { if (it == Tsr.UNKNOWN) getString(R.string.tsr_unknown) else getString(R.string.kept_tsr, it) } ?: getString(R.string.no_tsr)
            !car.installed -> getString(R.string.not_installed)
            else -> car.version ?: getString(R.string.installed_unknown)
        }
        ui.factPhone.text = if (reskin) getString(R.string.kept_reskin, s.reskin) else if (tsr) getString(R.string.kept_tsr, s.tsr) else s.build ?: getString(R.string.choose_build)
        ui.change.isVisible = reskin || tsr || s.build != null
        for (b in listOf(ui.main, ui.more, ui.factPhoneRow)) b.isEnabled = !s.busy
        val lost = !s.busy && (s.trouble == Trouble.NO_WIFI || s.trouble?.notThere == true)
        // What needs the car shows only with the car.
        ui.carRow.isVisible = car != null && (!reskin || same)
        ui.logs.isVisible = !tsr // it writes none: Status says it all
        ui.logs.setText(R.string.logs)
        ui.logs.setOnClickListener { if (reskin) model.reskinLogs() else model.logs() }
        ui.status.setText(if (reskin) R.string.test_stop else R.string.status)
        ui.status.setOnClickListener { if (reskin) model.stopTest() else if (tsr) model.tsrStatus() else model.status() }
        ui.shot.isVisible = car != null
        ui.tuneOpen.isVisible = !lost && s.canTune && s.kind == Kind.MAP
        ui.tuneOpen.isEnabled = !s.busy
        ui.tuneWhy.isVisible = !s.busy && car != null && !s.canTune && s.kind == Kind.MAP
        ui.tuneWhy.text = when {
            car?.installed != true -> getString(R.string.tune_needs_map)
            car.version == null -> getString(R.string.tune_needs_app)
            else -> getString(R.string.tune_needs_build, car.version)
        }
        ui.lostRow.isVisible = lost
        ui.homeSsh.isVisible = s.trouble?.notThere == true
        ui.homeLog.isVisible = !s.busy && car == null && (s.trouble != null || s.note != null)
        for (b in listOf(ui.logs, ui.status, ui.shot)) b.isEnabled = !s.busy
    }

    private fun leaveTune() = if (model.state.value!!.page != null) model.page(null) else model.show(Screen.HOME)

    private var tuned: List<Any?>? = null

    /** The car's own menu: its pages, then the rows of one. */
    private fun tune(s: State) {
        val page = s.look?.pages?.firstOrNull { it.name == s.page }
        ui.tuneTitle.text = page?.title ?: getString(R.string.tune)
        ui.tuneText.text = page?.about?.replaceFirstChar { it.uppercase() } ?: getString(R.string.tune_text)
        val copied = s.progress?.takeIf { s.busy }
        ui.tuneNote.text = if (copied != null) getString(R.string.tune_copying, copied.first, copied.second) else s.note
        ui.tuneNote.isVisible = copied != null || s.note != null
        ui.tuneBusy.isVisible = s.busy
        ui.tuneBack.isEnabled = !s.busy
        ui.tuneRestart.isEnabled = !s.busy
        ui.tuneRestart.isVisible = s.look?.due == true
        ui.tuneDue.isVisible = s.look?.due == true
        val shown = listOf(s.look, page, s.busy)
        if (shown == tuned) return
        if (tuned?.get(1) !== page) ui.tune.scrollTo(0, 0)
        tuned = shown
        ui.tuneList.removeAllViews()
        val look = s.look ?: return
        if (page == null) look.pages.forEach { p ->
            val r = RowPageBinding.inflate(layoutInflater, ui.tuneList, true)
            r.title.text = p.title
            r.about.text = p.about?.replaceFirstChar { it.uppercase() }
            r.about.isVisible = p.about != null
            r.root.setOnClickListener { model.page(p.name) }
            r.root.isEnabled = !s.busy
        }
        else page.items.forEach { item(it, look, !s.busy) }
    }

    private fun <V : View> row(layout: Int, able: Boolean): V {
        @Suppress("UNCHECKED_CAST") val v = layoutInflater.inflate(layout, ui.tuneList, false) as V
        v.isEnabled = able
        ui.tuneList.addView(v)
        return v
    }

    private fun item(i: Item, look: Cockpit.Look, able: Boolean) {
        when (i) {
            is Item.Pick -> {
                val isOn = i.isOn(look.conf)
                val chosen = i.chosen(look.conf)
                val off = i.off
                if (off != null) row<CompoundButton>(R.layout.row_switch, able).apply {
                    text = i.title
                    isChecked = isOn
                    // The car decides how it stands: until it has answered, the switch stays as it is.
                    setOnClickListener { isChecked = isOn; change(if (isOn) off else i.on.first()) }
                } else if (i.title != null) row<TextView>(R.layout.row_heading, true).text = i.title
                if (off == null || isOn && i.on.size > 1) i.on.forEachIndexed { n, e ->
                    row<CompoundButton>(R.layout.row_choice, able).apply {
                        text = i.names[n]
                        isChecked = e === chosen
                        setOnClickListener { isChecked = e === chosen; if (e !== chosen) change(e) }
                    }
                }
                if (chosen == null && (off == null || isOn && i.on.size > 1)) row<TextView>(R.layout.row_note, true).setText(R.string.not_set)
            }
            is Item.Dial -> {
                val r = WheelRowBinding.inflate(layoutInflater, ui.tuneList, true)
                val now = look.conf[i.key]?.toIntOrNull()
                var at = i.values.indexOf(now).takeIf { it >= 0 } ?: (i.values.size / 2)
                r.name.text = i.title
                val set = row<Button>(R.layout.row_button, false).apply { setText(R.string.set_to) }
                fun show() { r.value.text = if (now == null && !set.isEnabled) "" else i.values[at].toString() }
                fun by(n: Int) { at = (at + n).coerceIn(i.values.indices); set.isEnabled = i.values[at] != now; show() }
                r.wheel.onTurn = ::by
                r.less.setOnClickListener { by(-1) }
                r.more.setOnClickListener { by(1) }
                r.less.contentDescription = getString(R.string.less, i.title)
                r.more.contentDescription = getString(R.string.more_of, i.title)
                for (v in listOf(r.wheel, r.less, r.more)) v.isEnabled = able
                set.setOnClickListener { model.turn(i, i.values[at]) }
                show()
            }
            is Item.Place -> {
                val on = look.shows(i.tile)
                row<Button>(R.layout.row_button, able && on).apply {
                    setText(if (on) R.string.place else R.string.place_off)
                    setOnClickListener { model.startPlacing(i.tile) }
                }
                val whose = getString(if (look.placed(i.tile)) R.string.place_yours else R.string.place_own)
                if (on) row<TextView>(R.layout.row_note, true).text = look.boxes[i.tile.key]?.let { getString(R.string.place_at, whose, it.x, it.y, it.h) } ?: whose
            }
            is Item.Act -> row<Button>(R.layout.row_button, able).apply { text = i.entry.label; setOnClickListener { change(i.entry) } }
        }
    }

    /** Asks first where the entry itself says that it installs again: that takes minutes. */
    private fun change(e: Entry) {
        if ("install" !in e.label.lowercase()) return model.change(e)
        MaterialAlertDialogBuilder(this).setTitle(R.string.tune_question).setMessage(e.label + "\n\n" + getString(R.string.install_warning))
            .setPositiveButton(R.string.tune_change) { _, _ -> model.change(e) }.setNegativeButton(R.string.cancel, null).show()
    }

    private fun wheel(r: WheelRowBinding, name: Int, by: (Box, Int) -> Box) {
        val turn = { n: Int -> model.state.value!!.box?.let { model.move(by(it, n)) }; Unit }
        r.name.setText(name)
        r.wheel.onTurn = turn
        r.less.setOnClickListener { turn(-1) }
        r.more.setOnClickListener { turn(1) }
        r.less.contentDescription = getString(R.string.less, getString(name))
        r.more.contentDescription = getString(R.string.more_of, getString(name))
    }

    private fun place(s: State) {
        val b = s.box ?: return
        val t = s.tile ?: return
        ui.placeTitle.text = t.name
        ui.placeNote.text = s.note ?: getString(R.string.place_hint)
        ui.preview.show(t, b, s.look?.let { l -> l.tiles.filter(l::shows).mapNotNull { o -> l.boxes[o.key]?.let { o to it } }.toMap() }.orEmpty())
        ui.wheelX.value.text = getString(R.string.pixels, b.x)
        ui.wheelY.value.text = getString(R.string.pixels, b.y)
        ui.wheelSize.value.text = getString(R.string.pixels, b.h)
        val dials = Cockpit.hasDials(b) && t.key == Tile.CAR_DATA && b.style == 1
        ui.leftGauge.isVisible = dials
        ui.rightGauge.isVisible = dials
        ui.leftGauge.setOnClickListener { model.move(Cockpit.LEFT_DIAL, Gaps.of(Cockpit.LEFT_DIAL)) }
        ui.rightGauge.setOnClickListener { model.move(Cockpit.RIGHT_DIAL, Gaps.of(Cockpit.RIGHT_DIAL)) }
        for (v in listOf(ui.preview, ui.leftGauge, ui.rightGauge, ui.ownPlace, ui.placeSave, ui.placeCancel) + listOf(ui.wheelX, ui.wheelY, ui.wheelSize).flatMap { listOf(it.wheel, it.less, it.more) }) v.isEnabled = !s.busy
    }

    private fun run(s: State) {
        val done = !s.busy && !s.failed
        val p = s.progress?.takeIf { s.busy && it.first < it.second }
        ui.runTitle.setText(
            when {
                s.failed -> R.string.failed
                done -> s.task.done
                s.step == null -> s.task.first
                else -> when (s.step) {
                    Step.CHECK -> R.string.step_check
                    Step.COPY -> R.string.step_copy
                    Step.RUN -> when (s.task) {
                        Task.UNINSTALL, Task.RESKIN_OUT, Task.TSR_OUT -> R.string.step_uninstall
                        Task.TEST, Task.TEST_SMOOTH -> R.string.step_test
                        else -> R.string.step_install
                    }
                    Step.COLLECT -> R.string.step_collect
                    Step.FETCH -> R.string.step_fetch
                }
            }
        )
        val text = when {
            s.failed -> s.note
            done -> s.saved ?: s.note ?: s.task.doneText.takeIf { it != 0 }?.let(::getString)
            p != null -> getString(R.string.file_of, p.first + 1, p.second)
            s.task.test -> getString(if (s.stopping) R.string.test_stopping else R.string.test_text)
            else -> getString(R.string.keep_on)
        }
        ui.runText.text = text
        ui.runText.isVisible = text != null

        // Details take the ring's place: on a phone there is no room for both.
        val picture = s.file?.path?.takeIf { done && s.task.picture }
        if (ui.picture.tag != picture) { ui.picture.tag = picture; ui.picture.setImageBitmap(picture?.let(BitmapFactory::decodeFile)) }
        ui.picture.isVisible = picture != null && !s.details
        ui.ringBox.isVisible = picture == null && !s.details
        val percent = when { p != null -> p.first * 100 / p.second; s.busy -> null; s.failed -> 0; else -> 100 }
        if (ui.ring.isIndeterminate != (percent == null)) {
            ui.ring.visibility = View.INVISIBLE // it cannot change kind while it shows
            ui.ring.isIndeterminate = percent == null
            ui.ring.visibility = View.VISIBLE
        }
        if (percent != null) ui.ring.setProgressCompat(percent, false)
        ui.ringText.text = when { p != null -> getString(R.string.percent, percent); s.failed -> "!"; done -> "\u2713"; else -> "" }

        ui.output.isVisible = s.details
        ui.output.text = s.output.trimEnd()
        ui.runDetails.isVisible = s.output.isNotEmpty() && !(done && s.task.reads)
        ui.runDetails.setText(if (s.details) R.string.hide_details else R.string.details)
        ui.runLog.isVisible = !s.busy && s.failed
        val stop = s.busy && s.task.test && s.step == Step.RUN
        ui.runMain.isVisible = !s.busy || stop
        val unsaved = s.file != null && s.saved == null
        val restart = done && s.task.restarts
        ui.runMain.isEnabled = !(stop && s.stopping)
        ui.runMain.setText(if (stop) R.string.test_stop else if (s.failed) R.string.try_again else if (unsaved) R.string.save_file else if (restart) R.string.restart else R.string.done)
        ui.runMain.setOnClickListener { if (stop) model.stopNow() else if (s.failed) model.again() else if (unsaved) save(s) else if (restart) askRestart() else leaveRun() }
        ui.runBack.isVisible = !s.busy && (s.failed || unsaved || restart)
        if (s.busy && s.details) ui.run.post { ui.run.fullScroll(View.FOCUS_DOWN) }
    }

    /** Without asking where; Android 9 and older would need a permission for that, so there the owner picks the place. */
    private fun save(s: State) {
        val f = s.file ?: return
        ui.runMain.isEnabled = false // until the state says how it went
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) model.save(f, s.task.picture) else pickPlace.launch(f.name)
    }

    private companion object { const val COPIED = 60_000 }
}
