package org.mib2companion.app

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.PopupMenu
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.addCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.FileProvider
import androidx.core.content.IntentCompat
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
        ui.more.setOnClickListener { menu() }
        ui.runDetails.setOnClickListener { model.toggleDetails() }
        ui.runBack.setOnClickListener { model.show(Screen.HOME) }

        onBackPressedDispatcher.addCallback(this) {
            val s = model.state.value!!
            when {
                // Work goes on in the background; leaving it half done is not offered.
                s.busy || s.screen == Screen.HOME || s.screen == Screen.SETUP -> moveTaskToBack(true)
                s.screen == Screen.RUN || s.screen == Screen.SSH_GUIDE && s.from == Screen.HOME -> model.show(Screen.HOME)
                else -> model.show(Screen.SETUP)
            }
        }
        model.state.observe(this, ::render)
        if (savedInstanceState == null) take(intent)
    }

    override fun onResume() {
        super.onResume()
        if (model.lookOnReturn) { model.lookOnReturn = false; model.findCar(waitMs = 10_000) }
    }

    private fun wifiSettings() {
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
        val items = listOf<Pair<Int, () -> Unit>>(
            R.string.menu_build to ::chooseBuild,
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

    private fun ask(title: String, text: Int, yes: Int, then: () -> Unit) {
        MaterialAlertDialogBuilder(this).setTitle(title).setMessage(text)
            .setPositiveButton(yes) { _, _ -> then() }.setNegativeButton(R.string.cancel, null).show()
    }

    private fun render(s: State) {
        val screens = mapOf(Screen.HOME to ui.home, Screen.SETUP to ui.setup, Screen.CARD_GUIDE to ui.cardGuide, Screen.DEVICE_GUIDE to ui.deviceGuide, Screen.SSH_GUIDE to ui.sshGuide, Screen.RUN to ui.run)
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
            s.busy -> { title = R.string.home_looking; text = R.string.home_looking_text; button = R.string.find_car; act = {} }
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
        ui.homeText.text = s.note.takeIf { s.trouble == null && !s.busy } ?: getString(text)
        ui.main.setText(button)
        ui.main.setOnClickListener { act() }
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
        ui.lostRow.isVisible = lost
        ui.homeSsh.isVisible = s.trouble == Trouble.OTHER_WIFI
        for (b in listOf(ui.logs, ui.status)) b.isEnabled = !s.busy && car != null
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
            done -> s.task.doneText.takeIf { it != 0 }?.let(::getString)
            p != null -> getString(R.string.file_of, p.first + 1, p.second)
            else -> getString(R.string.keep_on)
        }
        ui.runText.text = text
        ui.runText.isVisible = text != null

        // Details take the ring's place: on a phone there is no room for both.
        ui.ringBox.isVisible = !s.details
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
        ui.runMain.setText(if (s.failed) R.string.try_again else if (s.logs != null) R.string.share_logs else R.string.done)
        ui.runMain.setOnClickListener { if (s.failed) model.again() else if (s.logs != null) shareLogs(s) else model.show(Screen.HOME) }
        ui.runBack.isVisible = !s.busy && (s.failed || s.logs != null)
        if (s.busy && s.details) ui.run.post { ui.run.fullScroll(View.FOCUS_DOWN) }
    }

    private fun shareLogs(s: State) {
        val f = s.logs ?: return
        val uri = FileProvider.getUriForFile(this, "org.mib2companion.app.files", f)
        val send = Intent(Intent.ACTION_SEND).setType("application/zip").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(f.name, uri)
        startActivity(Intent.createChooser(send, getString(R.string.share_logs)))
    }
}
