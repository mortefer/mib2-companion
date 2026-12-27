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
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.addCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.IntentCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.mib2companion.app.databinding.ActivityMainBinding
import org.mib2companion.core.ClusterMap.Step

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
        ui.homeSsh.setOnClickListener { model.show(Screen.SSH_GUIDE) }
        ui.lookAgain.setOnClickListener { model.findCar() }
        ui.toolboxGet.setOnClickListener { open("https://github.com/jilleb/mib2-toolbox") }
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
        ui.logs.setOnClickListener { model.logs() }
        ui.status.setOnClickListener { model.status() }
        ui.shot.setOnClickListener { model.show(Screen.SHOT) }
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
                s.screen == Screen.SHOT || s.screen == Screen.SSH_GUIDE && s.from == Screen.HOME -> model.show(Screen.HOME)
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

    private fun chooseBuild() = pickBuild.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))

    private fun menu() = PopupMenu(this, ui.more).apply {
        val items = listOfNotNull<Pair<Int, () -> Unit>>(
            R.string.menu_build to ::chooseBuild,
            (R.string.menu_wifi to ::chooseWifi).takeIf { canJoin },
            R.string.menu_address to ::askAddress,
            R.string.menu_setup to { model.show(Screen.SETUP) },
            R.string.menu_uninstall to { ask(getString(R.string.uninstall_question), R.string.uninstall_warning, R.string.uninstall, model::uninstall) },
            R.string.menu_licences to ::licences,
        )
        items.forEachIndexed { i, (t, _) -> menu.add(0, i, i, t) }
        setOnMenuItemClickListener { items[it.itemId].second(); true }
    }.show()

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
        val screens = mapOf(Screen.HOME to ui.home, Screen.SETUP to ui.setup, Screen.CARD_GUIDE to ui.cardGuide, Screen.DEVICE_GUIDE to ui.deviceGuide, Screen.SSH_GUIDE to ui.sshGuide, Screen.SHOT to ui.shotPage, Screen.RUN to ui.run)
        screens.forEach { (k, v) ->
            if (k == s.screen && !v.isVisible) v.scrollTo(0, 0)
            v.isVisible = k == s.screen
        }
        when (s.screen) {
            Screen.HOME -> home(s)
            Screen.RUN -> run(s)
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
        val same = car != null && s.build != null && s.build == car.version
        val title: Int; val text: Int; val button: Int; val act: () -> Unit
        when {
            s.joining -> { title = R.string.home_joining; text = R.string.home_joining_text; button = R.string.find_car; act = {} }
            s.busy -> { title = R.string.home_looking; text = R.string.home_looking_text; button = R.string.find_car; act = {} }
            s.returning -> { title = R.string.home_returning; text = R.string.home_returning_text; button = R.string.wifi_settings; act = ::wifiSettings }
            s.trouble != null -> {
                title = s.trouble.title; text = s.trouble.text
                if (s.trouble == Trouble.REFUSED) { button = R.string.let_in; act = { model.show(Screen.SETUP) } }
                else { button = R.string.wifi_settings; act = ::wifiSettings }
            }
            car == null -> { title = R.string.home_away; text = R.string.home_away_text; button = R.string.find_car; act = model::findCar }
            s.build == null -> { title = R.string.home_connected; text = R.string.home_no_build; button = R.string.choose_build; act = ::chooseBuild }
            else -> {
                title = R.string.home_connected
                text = if (same) R.string.home_same else R.string.home_ready
                button = if (same) R.string.install_again else if (car.installed) R.string.update else R.string.install
                act = { ask(getString(R.string.install_question, s.build), R.string.install_warning, R.string.install_now, model::install) }
            }
        }
        ui.homeTitle.setText(title)
        ui.homeText.text = s.note.takeIf { s.trouble == null && !s.busy } ?: if (s.joining) getString(text, model.wifiName) else getString(text)
        // Without the car the app's own way in comes first; the phone's settings are the second one.
        val join = canJoin && car == null && s.trouble != Trouble.REFUSED
        ui.main.setText(if (join) R.string.join else button)
        ui.main.setOnClickListener { if (!join) act() else if (model.wifiIsCars) model.joinCar() else chooseWifi() }
        ui.second.isVisible = join && !s.busy
        ui.second.setText(button)
        ui.second.setOnClickListener { act() }
        ui.factCar.text = when {
            car == null -> getString(R.string.not_checked)
            !car.installed -> getString(R.string.not_installed)
            else -> car.version ?: getString(R.string.installed_unknown)
        }
        ui.factPhone.text = s.build ?: getString(R.string.choose_build)
        ui.change.isVisible = s.build != null
        for (b in listOf(ui.main, ui.more, ui.factPhoneRow)) b.isEnabled = !s.busy
        val lost = !s.busy && (s.trouble == Trouble.NO_WIFI || s.trouble == Trouble.OTHER_WIFI)
        ui.carRow.isVisible = !lost
        ui.shot.isVisible = !lost
        ui.lostRow.isVisible = lost
        ui.homeSsh.isVisible = s.trouble == Trouble.OTHER_WIFI
        for (b in listOf(ui.logs, ui.status, ui.shot)) b.isEnabled = !s.busy && car != null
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
                    Step.RUN -> if (s.task == Task.UNINSTALL) R.string.step_uninstall else R.string.step_install
                    Step.COLLECT -> R.string.step_collect
                    Step.FETCH -> R.string.step_fetch
                }
            }
        )
        val text = when {
            s.failed -> s.note
            done -> s.saved ?: s.note ?: s.task.doneText.takeIf { it != 0 }?.let(::getString)
            p != null -> getString(R.string.file_of, p.first + 1, p.second)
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
        ui.runDetails.isVisible = s.output.isNotEmpty() && !(done && s.task == Task.STATUS)
        ui.runDetails.setText(if (s.details) R.string.hide_details else R.string.details)
        ui.runMain.isVisible = !s.busy
        val unsaved = s.file != null && s.saved == null
        ui.runMain.isEnabled = true
        ui.runMain.setText(if (s.failed) R.string.try_again else if (unsaved) R.string.save_file else R.string.done)
        ui.runMain.setOnClickListener { if (s.failed) model.again() else if (unsaved) save(s) else leaveRun() }
        ui.runBack.isVisible = !s.busy && (s.failed || unsaved)
        if (s.busy && s.details) ui.run.post { ui.run.fullScroll(View.FOCUS_DOWN) }
    }

    /** Without asking where; Android 9 and older would need a permission for that, so there the owner picks the place. */
    private fun save(s: State) {
        val f = s.file ?: return
        ui.runMain.isEnabled = false // until the state says how it went
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) model.save(f, s.task.picture) else pickPlace.launch(f.name)
    }
}
