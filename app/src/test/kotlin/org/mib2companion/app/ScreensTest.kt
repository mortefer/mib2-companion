package org.mib2companion.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mib2companion.core.ClusterMap
import org.mib2companion.core.Cockpit
import org.mib2companion.core.Menu
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Draws each screen to build/screens/ and checks what it offers. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
class ScreensTest {
    private val old = ClusterMap.Info("MHI2_ER_AU57x_K3663_1", true, "v1.2.24-73-g406df97", true)
    private val new = "v1.2.24-84-g7d13bd9"
    private val long = (1..30).joinToString("\n") { "Line $it of what the car said while installing" }

    /** The view models' factory keeps the first test's application for good, and with it the settings: forget those. */
    @org.junit.Before fun freshApp() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val first = androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.getInstance(app).create(MainModel::class.java).getApplication<android.app.Application>()
        first.getSharedPreferences("app", 0).edit().clear().commit()
    }

    private fun draw(name: String, s: State): MainActivity {
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        androidx.lifecycle.ViewModelProvider(a)[MainModel::class.java].state.value = s
        val v = a.findViewById<View>(R.id.root)
        v.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(2340, View.MeasureSpec.EXACTLY))
        v.layout(0, 0, 1080, 2340)
        val b = Bitmap.createBitmap(1080, 2340, Bitmap.Config.ARGB_8888).also { v.draw(Canvas(it)) }
        File("build/screens").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return a
    }

    private fun MainActivity.text(id: Int) = findViewById<TextView>(id).text.toString()
    private fun MainActivity.shown(id: Int) = findViewById<View>(id).isShown

    @Test fun firstStartOffersSetupAndSkipLeadsHome() {
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        assertEquals("I've done this, connect to the car", a.text(R.id.skip))
        assertTrue(a.shown(R.id.skip))
        a.findViewById<View>(R.id.skip).performClick()
        assertTrue(a.shown(R.id.homeTitle) && !a.shown(R.id.skip))
        // and it stays skipped at the next start
        assertTrue(Robolectric.buildActivity(MainActivity::class.java).setup().get().shown(R.id.homeTitle))
    }

    /** The key is on its way to the car: closing the app must not lead back to the first step. */
    @Test fun aSavedZipIsRemembered() = rememberedAfter { _, m ->
        val zip = android.net.Uri.parse("content://test/add-ssh-key.zip")
        val out = java.io.ByteArrayOutputStream()
        org.robolectric.Shadows.shadowOf(m.getApplication<android.app.Application>().contentResolver).registerOutputStream(zip, out)
        m.saveZip(zip);
        { assertTrue("the zip was not written", out.size() > 0) }
    }

    @Test fun aCopiedCommandIsRemembered() = rememberedAfter { _, m ->
        var command = ""
        m.withCommand { command = it };
        { assertTrue("no command", "KEY_ADDED" in command) }
    }

    @Test fun aFailedZipIsNotRemembered() {
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val m = androidx.lifecycle.ViewModelProvider(a)[MainModel::class.java]
        m.saveZip(android.net.Uri.parse("file:///no/such/folder/x.zip"))
        settle(m)
        assertTrue(Robolectric.buildActivity(MainActivity::class.java).setup().get().shown(R.id.skip))
    }

    private fun rememberedAfter(step: (MainActivity, MainModel) -> () -> Unit) {
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        assertTrue(a.shown(R.id.skip))
        val check = step(a, androidx.lifecycle.ViewModelProvider(a)[MainModel::class.java])
        settle(androidx.lifecycle.ViewModelProvider(a)[MainModel::class.java])
        check()
        assertTrue(a.shown(R.id.skip)) // it stays on its screen until the next start
        assertTrue(Robolectric.buildActivity(MainActivity::class.java).setup().get().let { it.shown(R.id.homeTitle) && !it.shown(R.id.skip) })
    }

    /** Lets the model's own thread finish. */
    private fun settle(m: MainModel) {
        for (i in 1..1_000) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            if (!m.state.value!!.busy) return
            Thread.sleep(10)
        }
        throw AssertionError("still busy")
    }

    /** Status, logs and screenshot need the car: not there before it is found, grey while busy with it. */
    @Test fun whatNeedsTheCarShowsWithTheCar() {
        val three = listOf(R.id.logs, R.id.status, R.id.shot)
        for (s in listOf(State(build = new), State(busy = true, build = new), State(build = new, restarting = true)) + Trouble.values().map { State(trouble = it, build = new) })
            draw("4h-without", s).let { a -> assertTrue("$s", three.none { a.shown(it) }) }
        draw("6h-with", State(car = old, build = new)).let { a -> assertTrue(three.all { a.shown(it) && a.findViewById<View>(it).isEnabled }) }
        draw("6i-busy", State(car = old, build = new, busy = true)).let { a -> assertTrue(three.all { a.shown(it) && !a.findViewById<View>(it).isEnabled }) }
    }

    @Test fun licencesAreInTheApp() {
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val text = a.assets.open("licences.txt").bufferedReader().use { it.readText() }
        for (n in listOf("JSch", "JCraft", "Chillout", "Damien Miller", "Apache License", "GNU GENERAL PUBLIC LICENSE")) assertTrue(n, n in text)
    }

    @Test fun home() {
        draw("1-setup", State(Screen.SETUP))
        draw("2-card", State(Screen.CARD_GUIDE, note = "Saved."))
        draw("3-device", State(Screen.DEVICE_GUIDE))
        assertEquals("Find car", draw("4-away", State(build = new)).text(R.id.second))
        assertEquals("Let this phone in", draw("5-refused", State(trouble = Trouble.REFUSED, note = "x", build = new)).text(R.id.main))
        assertEquals("Open Wi-Fi settings", draw("4b-nowifi", State(trouble = Trouble.NO_WIFI, build = new)).also { assertTrue(it.shown(R.id.lookAgain) && !it.shown(R.id.homeSsh)) }.text(R.id.second))
        assertEquals("Open Wi-Fi settings", draw("4c-otherwifi", State(trouble = Trouble.OTHER_WIFI, build = new)).also { assertTrue(it.shown(R.id.homeSsh) && !it.shown(R.id.logs)) }.text(R.id.second))
        assertTrue(draw("3b-ssh", State(Screen.SSH_GUIDE)).shown(R.id.toolboxGet))
        assertEquals("Update ClusterMap", draw("6-home", State(car = old, build = new)).text(R.id.main))
        assertTrue(!draw("6b-nobuild", State(car = old)).shown(R.id.change))
        assertTrue(draw("6-home", State(car = old, build = new)).shown(R.id.change))
        assertEquals("Install again", draw("7-same", State(car = old, build = old.version)).text(R.id.main))
        assertEquals("Install ClusterMap", draw("8-first", State(car = ClusterMap.Info(old.train, false, null, false), build = new)).text(R.id.main))
    }

    /** The zip chosen decides which software Home is about; without an MMI-Reskin zip nothing of it shows. */
    @Test fun homeFollowsTheChosenSoftware() {
        val r = State(build = new, reskin = "0.2 (3D test)", kind = Kind.RESKIN)
        fun MainActivity.buttons() = listOf(R.id.main, R.id.second, R.id.logs, R.id.status, R.id.tuneOpen).filter { shown(it) }.map { text(it) }
        draw("r1-away", r).let { assertEquals("Connect to the car's Wi-Fi", it.text(R.id.main)); assertTrue(!it.shown(R.id.logs)) }
        draw("r2-first", r.copy(car = old)).let { assertEquals(listOf("Install MMI-Reskin"), it.buttons()); assertEquals("No MMI-Reskin", it.text(R.id.factCar)) }
        draw("r3-update", r.copy(car = old.copy(reskin = "0.1 (3D test)"))).let { assertEquals(listOf("Update MMI-Reskin"), it.buttons()) }
        draw("r4-damaged", r.copy(car = old.copy(reskin = org.mib2companion.core.Reskin.DAMAGED))).let { assertEquals("MMI-Reskin, damaged", it.text(R.id.factCar)) }
        draw("r5-ready", r.copy(car = old.copy(reskin = r.reskin))).let { assertEquals(listOf("Run the 3D test", "Run it with smooth edges", "Get logs", "Stop the test"), it.buttons()) }
        draw("r5b-logs", State(Screen.RUN, task = Task.RESKIN_LOGS, car = old, file = File("x.zip"), output = "x\n")).let { assertEquals("Save to this phone", it.text(R.id.runMain)); assertTrue(it.shown(R.id.runMain)) }
        draw("r6-map", r.copy(kind = Kind.MAP, car = old.copy(reskin = r.reskin))).let { assertTrue(it.buttons().none { b -> "test" in b || "Reskin" in b }); assertEquals("Status", it.text(R.id.status)) }
        val run = State(Screen.RUN, task = Task.TEST, car = old, busy = true, step = ClusterMap.Step.RUN, output = "x\n")
        draw("r7-running", run).let { assertEquals("Stop the test", it.text(R.id.runMain)); assertTrue(it.shown(R.id.runMain) && it.findViewById<View>(R.id.runMain).isEnabled) }
        draw("r8-stopping", run.copy(stopping = true)).let { assertTrue(!it.findViewById<View>(R.id.runMain).isEnabled) }
        draw("r9-result", run.copy(busy = false, file = File("x.txt"), note = "Car only: 60 fps (fastest 95)\nFloor and lights: 41 fps (fastest 44)\nBonnet and engine: 30 fps (fastest 36)\nLeast free memory: 212.5 MB")).let { assertEquals("Save to this phone", it.text(R.id.runMain)) }
    }

    /** Each reason says something else, and offers the same ways on. */
    @Test fun whyThereIsNoCar() {
        for ((t, title) in listOf(Trouble.OTHER_WIFI to "This is not the car's Wi-Fi", Trouble.NO_SSH to "No SSH here", Trouble.NO_ANSWER to "The car does not answer"))
            draw("4i-$t", State(trouble = t, build = new)).let { assertEquals(title, it.text(R.id.homeTitle)); assertTrue(it.shown(R.id.homeSsh) && it.shown(R.id.lookAgain) && it.text(R.id.second) == "Open Wi-Fi settings") }
    }

    @Test fun fetchingShowsHowFar() {
        assertEquals("v1.2.26: 40%", draw("4j-fetching", State(busy = true, fetching = "v1.2.26", progress = 40 to 100)).text(R.id.homeText))
        assertEquals("The list of releases", draw("4k-list", State(busy = true, fetching = "The list of releases")).text(R.id.homeText))
    }

    @Test fun theHistoryStartsWithTheVersion() {
        val m = androidx.lifecycle.ViewModelProvider(draw("4-away", State(build = new)))[MainModel::class.java]
        assertTrue(m.version, m.version.first().isDigit())
        assertTrue(m.connections, "App ${m.version} started" in m.connections)
    }

    /** The second way to the car's Wi-Fi is offered only while there is no car, and the first stays. */
    @Test fun joinComesFirstAndTheOldWaySecond() {
        for ((name, s) in listOf("4-away" to State(build = new), "4b-nowifi" to State(trouble = Trouble.NO_WIFI, build = new), "4c-otherwifi" to State(trouble = Trouble.OTHER_WIFI, build = new)))
            draw(name, s).let { assertTrue(name, it.text(R.id.main) == "Connect to the car's Wi-Fi" && it.shown(R.id.second)) }
        for (s in listOf(State(trouble = Trouble.REFUSED), State(car = old, build = new), State(busy = true))) assertTrue(!draw("4d-none", s).shown(R.id.second))
        assertEquals("Connecting to the car's Wi-Fi", draw("4e-joining", State(busy = true, joining = true, build = new)).text(R.id.homeTitle))
    }

    @Test @Config(sdk = [28]) fun joinNeedsAndroid10() = draw("4f-android9", State(build = new)).let { assertTrue(!it.shown(R.id.second) && it.text(R.id.main) == "Find car") }

    @Test fun joinAsksForTheNameOnceAndSaysWhenItFails() {
        org.robolectric.Shadows.shadowOf(org.robolectric.RuntimeEnvironment.getApplication().packageManager).setSystemFeature(android.content.pm.PackageManager.FEATURE_COMPANION_DEVICE_SETUP, false)
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val m = androidx.lifecycle.ViewModelProvider(a)[MainModel::class.java]
        m.skipSetup()
        a.findViewById<View>(R.id.main).performClick()
        val d = org.robolectric.shadows.ShadowDialog.getLatestDialog() as android.app.Dialog
        val ok = d.findViewById<View>(android.R.id.button1)
        fun field(id: Int): android.widget.EditText = arrayListOf<View>().also { d.window!!.decorView.findViewsWithText(it, a.getString(id), View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION) }.first() as android.widget.EditText
        ok.performClick()
        assertTrue(d.isShowing && m.wifiName.isEmpty())
        field(R.string.wifi_name).setText(" Audi_Test "); field(R.string.wifi_password).setText("short")
        ok.performClick()
        assertTrue(d.isShowing)
        field(R.string.wifi_password).setText("longenough")
        val cm = a.getSystemService(android.net.ConnectivityManager::class.java)
        ok.performClick()
        assertTrue(!d.isShowing)
        assertEquals("Audi_Test" to "longenough", m.wifiName to m.wifiPassword)
        fun asked(): android.net.ConnectivityManager.NetworkCallback {
            for (i in 1..500) { org.robolectric.Shadows.shadowOf(cm).networkCallbacks.firstOrNull()?.let { return it }; Thread.sleep(10) }
            throw AssertionError("Android was not asked")
        }
        asked().onUnavailable()
        settle(m)
        assertTrue(a.text(R.id.homeText), a.text(R.id.homeText).startsWith("Could not join"))
        assertTrue(org.robolectric.Shadows.shadowOf(cm).networkCallbacks.isEmpty())
        // Never found a car on it: asked again. After the car was there: not any more.
        a.findViewById<View>(R.id.main).performClick()
        val second = org.robolectric.shadows.ShadowDialog.getLatestDialog()
        assertTrue(second !== d && second.isShowing)
        second.dismiss()
        m.carsWifi()
        a.findViewById<View>(R.id.main).performClick()
        asked().let { m.watch(false); it.onUnavailable() } // Android's window over the app, and the owner says no
        settle(m)
        assertTrue(org.robolectric.shadows.ShadowDialog.getLatestDialog() === second)
        assertTrue(org.robolectric.Shadows.shadowOf(cm).networkCallbacks.isEmpty())
        // Another Wi-Fi, joined but without a car, such as the one at home: let go of and forgotten.
        m.keepWifi("Home", "longenough")
        assertTrue(!m.wifiIsCars)
        m.joinCar()
        asked().onAvailable(org.robolectric.shadows.ShadowNetwork.newInstance(9))
        settle(m)
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue(m.wifiName.isEmpty() && org.robolectric.Shadows.shadowOf(cm).networkCallbacks.isEmpty())
        val third = org.robolectric.shadows.ShadowDialog.getLatestDialog()
        assertTrue("not asked again by itself", third !== second && third.isShowing && m.state.value!!.wrongWifi == null)
    }

    /** The car goes away and comes back while the app is open: Home follows, without a tap. */
    @Test fun homeFollowsTheCarByItself() {
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val m = androidx.lifecycle.ViewModelProvider(a)[MainModel::class.java]
        m.watch(false)
        m.skipSetup()
        var wifi = true; var there = true; var known = true; var logins = 0
        val car = Place("10.0.0.1") { null }
        m.eyes = MainModel.Eyes({ car.takeIf { wifi && there } }, { wifi && there }, { wifi }, { logins++; if (known) old else throw org.mib2companion.core.KeyRefused(Exception()) })
        fun look(): String { m.glance(); org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); return a.text(R.id.homeTitle) }
        assertEquals("Connected to your car", look())
        assertEquals(old.version, a.text(R.id.factCar))
        assertEquals("Connected to your car", look())
        assertEquals("logged in for every look", 1, logins)
        wifi = false
        assertEquals("You are not on Wi-Fi", look())
        assertTrue(a.text(R.id.main) == "Connect to the car's Wi-Fi" && a.text(R.id.second) == "Open Wi-Fi settings")
        wifi = true; there = false // the unit is still starting
        assertEquals("Not connected", look())
        there = true
        assertEquals("Connected to your car", look())
        there = false
        assertEquals("Not connected", look())
        there = true; known = false
        assertEquals("The car does not know this phone", look())
        look()
        assertEquals("a refused key is not tried again and again", 3, logins)
        // Nothing is taken from under the owner's hands.
        m.state.value!!.let { m.show(Screen.SETUP); known = true }
        look()
        assertTrue(a.shown(R.id.setupCard) && logins == 3)
    }

    /** After the restart button: the car may answer once more on its way down, and that is not the car being back. */
    @Test fun aRestartIsWaitedFor() {
        assertEquals("Connect to the car's Wi-Fi", draw("4g-restarting", State(build = new, restarting = true)).text(R.id.main))
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val m = androidx.lifecycle.ViewModelProvider(a)[MainModel::class.java]
        m.watch(false)
        m.skipSetup()
        var time = 0L; var there = true
        m.eyes = MainModel.Eyes({ Place("10.0.0.1") { null }.takeIf { there } }, { there }, { there }, { old }, { time })
        fun look(after: Long): String { time += after; m.glance(); org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); return a.text(R.id.homeTitle) }
        m.restarted()
        assertEquals("The car's unit is restarting", look(5_000))
        there = false
        assertEquals("The car's unit is restarting", look(30_000))
        assertEquals("The car's unit is restarting", look(30_000))
        there = true
        assertEquals("Connected to your car", look(20_000))
        m.restarted(); there = false
        look(300_000)
        assertEquals("waited for ever", "You are not on Wi-Fi", look(5_000))
    }

    /** Joined by the app, lost, and back: Android does not rejoin a Wi-Fi without internet, so the app does. */
    @Test fun theAppJoinsTheCarsWifiAgain() {
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val m = androidx.lifecycle.ViewModelProvider(a)[MainModel::class.java]
        m.watch(false)
        m.skipSetup()
        m.keepWifi("Audi_Test", "longenough")
        m.carsWifi()
        val cm = a.getSystemService(android.net.ConnectivityManager::class.java)
        var there = true
        m.eyes = MainModel.Eyes({ Place("10.0.0.1") { null }.takeIf { there } }, { there }, { there }, { old })
        val net = org.robolectric.shadows.ShadowNetwork.newInstance(7)
        fun idle() = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        fun asked(): android.net.ConnectivityManager.NetworkCallback {
            for (i in 1..500) { org.robolectric.Shadows.shadowOf(cm).networkCallbacks.firstOrNull()?.let { return it }; Thread.sleep(10) }
            throw AssertionError("Android was not asked")
        }
        fun look(): String { m.glance(); idle(); return a.text(R.id.homeTitle) }
        fun lose(cb: android.net.ConnectivityManager.NetworkCallback) { there = false; cb.onLost(net); assertEquals("The car's Wi-Fi is gone", look()) }

        m.joinCar()
        val first = asked().also { it.onAvailable(net) }
        settle(m) // the stand-in place has no car to log in to; the look after it does
        assertEquals("Connected to your car", look())
        lose(first)
        fun next(old: android.net.ConnectivityManager.NetworkCallback): android.net.ConnectivityManager.NetworkCallback {
            for (i in 1..500) { m.glance(); idle(); org.robolectric.Shadows.shadowOf(cm).networkCallbacks.firstOrNull { it !== old }?.let { return it }; Thread.sleep(10) }
            throw AssertionError("not asked again")
        }
        val second = next(first)
        there = true
        second.onAvailable(net)
        assertEquals("Connected to your car", look())
        lose(second)

        // Not seen for a while, or left with the app open: Android says "unavailable", and that is not the owner's no.
        val third = next(second)
        third.onUnavailable()
        assertEquals("The car's Wi-Fi is gone", look())
        val fourth = next(third)
        m.watch(false); m.left() // back to the phone's home screen
        fourth.onUnavailable()
        val fifth = next(fourth)

        // A tap joins the request that is under way, and does not start Android from the beginning.
        m.joinCar()
        Thread.sleep(300)
        assertTrue("asked anew", asked() === fifth)
        there = true
        fifth.onAvailable(net)
        settle(m)
        assertEquals("Connected to your car", look())

        // On its Wi-Fi in name only: started anew after some looks.
        there = false
        for (i in 1..8) look()
        assertTrue("held on to a dead network", org.robolectric.Shadows.shadowOf(cm).networkCallbacks.none { it === fifth })

        // Refused in Android's window: not asked again.
        val sixth = next(fifth)
        m.watch(false)
        sixth.onUnavailable()
        look(); look()
        assertTrue(org.robolectric.Shadows.shadowOf(cm).networkCallbacks.isEmpty())
        assertTrue(a.text(R.id.homeTitle) != "The car's Wi-Fi is gone")
        assertTrue(m.connections, "Connect was tapped." in m.connections && "lost" in m.connections && "Audi_Test" !in m.connections && "longenough" !in m.connections)
    }

    /** Joined in the phone's settings while the app still waits for it: found all the same. */
    @Test fun theCarIsFoundTheOtherWayToo() {
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val m = androidx.lifecycle.ViewModelProvider(a)[MainModel::class.java]
        m.watch(false)
        m.skipSetup()
        m.keepWifi("Audi_Test", "longenough")
        m.carsWifi()
        val cm = a.getSystemService(android.net.ConnectivityManager::class.java)
        var there = false
        m.eyes = MainModel.Eyes({ Place("10.0.0.1") { null }.takeIf { there } }, { there }, { there }, { old })
        m.joinCar()
        val net = org.robolectric.shadows.ShadowNetwork.newInstance(7)
        for (i in 1..500) { if (org.robolectric.Shadows.shadowOf(cm).networkCallbacks.isNotEmpty()) break; Thread.sleep(10) }
        org.robolectric.Shadows.shadowOf(cm).networkCallbacks.first().let { it.onAvailable(net); settle(m); it.onLost(net) }
        there = true
        m.glance()
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals("Connected to your car", a.text(R.id.homeTitle))
        assertTrue(org.robolectric.Shadows.shadowOf(cm).networkCallbacks.isEmpty())
    }

    private fun dialog() = org.robolectric.shadows.ShadowDialog.getLatestDialog() as android.app.Dialog
    private fun android.app.Dialog.has(text: String) = arrayListOf<View>().also { window!!.decorView.findViewsWithText(it, text, View.FIND_VIEWS_WITH_TEXT) }.isNotEmpty()

    /** Android's list gives the name; without Location or without a list it is typed. */
    @Test fun theNameComesFromAndroidsList() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        org.robolectric.Shadows.shadowOf(app.packageManager).setSystemFeature(android.content.pm.PackageManager.FEATURE_COMPANION_DEVICE_SETUP, true)
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        androidx.lifecycle.ViewModelProvider(a)[MainModel::class.java].skipSetup()
        val place = org.robolectric.Shadows.shadowOf(a.getSystemService(android.location.LocationManager::class.java))
        place.setLocationEnabled(false)
        a.findViewById<View>(R.id.main).performClick()
        assertTrue(dialog().has("Location switched on"))
        dialog().dismiss()

        place.setLocationEnabled(true)
        a.findViewById<View>(R.id.main).performClick()
        val list = org.robolectric.shadow.api.Shadow.extract<org.robolectric.shadows.ShadowCompanionDeviceManager>(a.getSystemService(android.companion.CompanionDeviceManager::class.java))
        assertTrue(list.lastAssociationRequest != null)
        list.lastAssociationCallback.onFailure("none")
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue(dialog().isShowing && dialog().has("hotspot"))

        @Suppress("DEPRECATION") val seen = org.robolectric.shadow.api.Shadow.newInstanceOf(android.net.wifi.ScanResult::class.java).apply { SSID = "Audi_Test" }
        assertEquals("Audi_Test", WifiPick.name(android.content.Intent().putExtra("android.companion.extra.DEVICE", seen)))
        assertEquals("", WifiPick.name(null))
    }

    @Test fun run() {
        val s = State(Screen.RUN, busy = true, task = Task.INSTALL)
        assertEquals("67%", draw("a-copy", s.copy(step = ClusterMap.Step.COPY, progress = 146 to 217, output = "x")).text(R.id.ringText))
        assertEquals("Installing in the car", draw("b-run", s.copy(step = ClusterMap.Step.RUN, output = "x")).text(R.id.runTitle))
        draw("c-done", s.copy(busy = false, output = "x")).let {
            assertEquals("Installed", it.text(R.id.runTitle))
            assertEquals("Restart the car's unit", it.text(R.id.runMain))
            assertTrue(it.shown(R.id.runBack))
            it.findViewById<View>(R.id.runMain).performClick()
            assertTrue("not asked first", dialog().has("Only do this while parked"))
        }
        assertEquals("Done", draw("c2-status", s.copy(busy = false, task = Task.STATUS, output = "x")).text(R.id.runMain))
        assertEquals("Try again", draw("d-failed", s.copy(busy = false, failed = true, note = "The connection to the car was lost.", output = "x")).text(R.id.runMain))
        assertTrue(draw("e-details", s.copy(busy = false, output = long, details = true)).shown(R.id.output))
        assertEquals("Save to this phone", draw("f-logs", s.copy(busy = false, task = Task.LOGS, file = File("x"), output = "x")).text(R.id.runMain))
    }

    @Test fun screenshots() {
        val a = draw("6-home", State(car = old, build = new))
        a.findViewById<View>(R.id.shot).performClick()
        assertTrue(a.shown(R.id.shotCentre) && a.shown(R.id.shotCluster))
        draw("9-shot", State(Screen.SHOT))
        val png = File.createTempFile("shot", ".png")
        Bitmap.createBitmap(800, 480, Bitmap.Config.ARGB_8888).also { it.eraseColor(0xff336699.toInt()) }.let { b -> png.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        val s = State(Screen.RUN, task = Task.CLUSTER, file = png, output = "x")
        draw("g-shot", s).let { assertTrue(it.shown(R.id.picture) && it.shown(R.id.runBack) && !it.shown(R.id.ringBox)); assertEquals("Save to this phone", it.text(R.id.runMain)) }
        draw("g2-own", s.copy(note = a.getString(R.string.shot_own_map)))
        draw("g5-back", s.copy(note = a.getString(R.string.shot_put_back)))
        draw("g4-part", s.copy(note = a.getString(R.string.shot_part) + "\n\n" + a.getString(R.string.shot_own_map)))
        draw("h-saved", s.copy(saved = "Saved: x")).let { assertEquals("Done", it.text(R.id.runMain)); assertEquals("Saved: x", it.text(R.id.runText)) }
        assertTrue(!draw("g3-failed", s.copy(file = null, failed = true, note = "The centre screen shows a video, such as Android Auto. This app can only take pictures of the car's own screens.\n\n" +
"The phone can take one of Android Auto: turn on Android Auto's developer settings, and its notification on the phone has a screenshot link while it is connected.")).shown(R.id.picture))
    }

    /** The phone's own picture: its colours, and only the part that the cluster shows. */
    @Test fun aVideoPictureBecomesPixels() {
        val limited = Colours(bt709 = true, full = false)
        assertEquals(listOf(0xff000000.toInt(), 0xffffffff.toInt()), listOf(limited.argb(16, 128, 128), limited.argb(235, 128, 128)))
        limited.argb(63, 102, 240).let { assertTrue("not red: %08x".format(it), (it shr 16 and 255) > 250 && (it shr 8 and 255) < 5 && (it and 255) < 5) } // red in BT.709
        // The Pixel says 71 for a video that names its matrix only.
        assertEquals(listOf(true, false, false, true, true, false), listOf(1 to 1080, 2 to 1080, 4 to 480, 71 to 1080, 0 to 1080, 0 to 480).map { (s, h) -> bt709(s, h) })
        assertEquals(0xff808080.toInt(), Colours(bt709 = false, full = true).argb(128, 128, 128))
        // 8 x 6, lines of 10 bytes, Cb and Cr in one another as phones have them.
        val y = java.nio.ByteBuffer.allocate(60).also { b -> for (r in 0 until 6) for (c in 0 until 8) b.put(r * 10 + c, (r * 20 + c).toByte()) }
        val uv = java.nio.ByteBuffer.allocate(30).also { b -> for (i in 0 until 30) b.put(i, 128.toByte()) }
        val cr = uv.duplicate().also { it.position(1) }
        val p = pixels(Plane(y, 10, 1), Plane(uv, 10, 2), Plane(cr, 10, 2), 2, 1, 4, 3, Colours(bt709 = false, full = true))
        assertEquals((1..3).flatMap { r -> (2..5).map { c -> r * 20 + c } }, p.map { it and 255 })
    }

    /** The map of a C7.5 is 298 high, in a picture of 480. */
    @Test fun blackBelowTheMapIsCut() {
        fun map(height: Float) = Bitmap.createBitmap(800, 480, Bitmap.Config.ARGB_8888).let { b ->
            b.eraseColor(0xff000000.toInt())
            Canvas(b).drawRect(4f, 0f, 800f, height, android.graphics.Paint().apply { color = 0xff004a67.toInt() })
            java.io.ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        }
        fun height(b: ByteArray) = android.graphics.BitmapFactory.decodeByteArray(b, 0, b.size).height
        assertEquals(listOf(298, 480, 480), listOf(298f, 480f, 0f).map { height(cut(map(it))) })
    }

    /** An RS3: the left part from the centre screen, and the cluster itself moved 476 columns to the left. */
    @Test fun aWideMapIsJoined() {
        fun png(b: Bitmap) = java.io.ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        fun map(seed: Int) = Bitmap.createBitmap(1440, 455, Bitmap.Config.ARGB_8888).also { b ->
            val r = java.util.Random(seed.toLong()); val p = android.graphics.Paint()
            b.eraseColor(0xff202020.toInt())
            Canvas(b).apply { repeat(400) { p.color = 0xff000000.toInt() or r.nextInt(0xffffff); val x = r.nextInt(1440).toFloat(); val y = r.nextInt(455).toFloat(); drawRect(x, y, x + 60, y + 25, p) } }
        }
        fun moved(b: Bitmap) = Bitmap.createBitmap(1440, 540, Bitmap.Config.ARGB_8888).also { it.eraseColor(0xff000000.toInt()); Canvas(it).drawBitmap(b, -476f, 0f, null) }
        val whole = map(1)
        val left = png(Bitmap.createBitmap(whole, 0, 0, 800, 455))
        val got = join(left, png(moved(whole)))!!.let { android.graphics.BitmapFactory.decodeByteArray(it, 0, it.size) }
        assertTrue(got.sameAs(whole))
        assertEquals("the map had moved", null, join(left, png(moved(map(2)))))
        val dark = Bitmap.createBitmap(1440, 455, Bitmap.Config.ARGB_8888).also { it.eraseColor(0xff101010.toInt()) }
        assertEquals("fits everywhere", null, join(png(Bitmap.createBitmap(dark, 0, 0, 800, 455)), png(moved(dark))))
    }

    /** A green menu, with a feature this app has never heard of. */
    private val look: Cockpit.Look by lazy {
        fun entry(script: String, label: String) = "script\n    value   sys 1 0x0100 \"/fs/sda0/ClusterMap/GEM/$script.sh\"\n    label   \"$label\"\n\n"
        fun switch(what: String) = "sh \"\$PKG/scripts/menu_switch.sh\" $what now \"x\""
        val esd = "#   ClusterMapCarData    consumption (now and average) and altitude over the map\nscreen ClusterMapCarData ClusterMap\n\n" +
            entry("car_data_on", "1. Car data ON: round, along a dial") + entry("car_data_horizontal", "2. Car data ON: horizontal") + entry("car_data_off", "3. Car data OFF") +
            entry("car_place_size", "4. Size: turn the knob, press it to save") + entry("new_thing_knob", "5. New thing: turn the knob, press it to save") + entry("car_data_status", "6. Car data: status and last lines")
        val scripts = mapOf(
            "car_data_on" to "STYLE=\${1:-1}\n" + switch("CLUSTERMAP_CAR_DATA_STYLE \"\$STYLE\"") + "\n" + switch("CLUSTERMAP_CAR_DATA 1"),
            "car_data_horizontal" to "sh \"\$PKG/GEM/car_data_on.sh\" 2",
            "car_data_off" to switch("CLUSTERMAP_CAR_DATA 0"),
            "car_place_size" to "sh \"\$PKG/GEM/speed_place.sh\" car s",
            "speed_place" to "if [ \"\${1:-}\" = car ]; then\n NAME_IS=\"Car data\"\n KEY=CLUSTERMAP_CAR_DATA\n WHERE=/tmp/clustermap-cardata.where\nelse\n KEY=X\nfi",
            "new_thing_knob" to "sh \"\$PKG/GEM/new_thing.sh\" knob",
            "new_thing" to "KEY=CLUSTERMAP_NEW_THING",
            "car_data_status" to "",
        )
        val values = "    CLUSTERMAP_CAR_DATA_SIZE=0|CLUSTERMAP_CAR_DATA_SIZE=[3-9][0-9]|CLUSTERMAP_CAR_DATA_SIZE=1[0-9][0-9]) ;;\n    CLUSTERMAP_NEW_THING=[1-9][05]) ;;\n"
        Cockpit.Look(Menu.parse(esd, scripts, values), mapOf("CLUSTERMAP_CAR_DATA" to "1", "CLUSTERMAP_CAR_DATA_STYLE" to "2", "CLUSTERMAP_NEW_THING" to "40"), emptyMap())
    }

    private fun View.all(): List<View> = listOf(this) + ((this as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).flatMap { g.getChildAt(it).all() } }.orEmpty())

    /** Only with a car, and only when its menu can be read; else it says why. */
    @Test fun cockpitSettingsNeedTheCarsMenu() {
        fun check(name: String, s: State, able: Boolean, why: String?) = draw(name, s).let { a ->
            assertEquals(name, able, a.findViewById<View>(R.id.tuneOpen).let { assertTrue(name, it.isShown == (s.canTune)); it.isShown && it.isEnabled })
            assertEquals(name, why, if (a.shown(R.id.tuneWhy)) a.text(R.id.tuneWhy) else null)
        }
        check("6-home", State(car = old, build = new), true, null)
        check("6-busy", State(car = old, build = new, busy = true), false, null)
        check("4-away", State(build = new), false, null)
        val byCard = ClusterMap.Info(old.train, true, old.version, kept = false)
        check("6c-bycard", State(car = byCard, build = new), false, "For Cockpit settings, choose the same build here as in the car: ${old.version}")
        check("6c-nobuild", State(car = byCard), false, "For Cockpit settings, choose the same build here as in the car: ${old.version}")
        check("6e-match", State(car = byCard, build = old.version), true, null)
        check("6f-unknown", State(car = ClusterMap.Info(old.train, true, null, false), build = new), false, "For Cockpit settings, install ClusterMap from this app once.")
        assertTrue("file 12 of 217" in draw("j-copying", State(Screen.TUNE, busy = true, progress = 12 to 217)).text(R.id.tuneNote))
        check("6d-nomap", State(car = ClusterMap.Info(old.train, false, null, false), build = new), false, "Cockpit settings come from ClusterMap: install it first.")
    }

    @Test fun theCarsMenuIsShown() {
        draw("j-reading", State(Screen.TUNE, busy = true))
        draw("j-pages", State(Screen.TUNE, look = look)).let { a ->
            a.findViewById<View>(R.id.tuneList).all().first { it.isClickable }.performClick()
            assertEquals("ClusterMapCarData", androidx.lifecycle.ViewModelProvider(a)[MainModel::class.java].state.value!!.page)
        }
        val a = draw("k-page", State(Screen.TUNE, look = look, page = "ClusterMapCarData", note = "Car data: ON, horizontal.\nCounts within a few seconds, no reboot needed."))
        val rows = a.findViewById<View>(R.id.tuneList).all()
        fun texts() = rows.filterIsInstance<TextView>().map { it.text.toString() }
        for (t in listOf("Car data", "Round, along a dial", "Horizontal", "Place and size", "New thing", "40", "Car data: status and last lines")) assertTrue("$t in ${texts()}", t in texts())
        assertEquals(listOf(false, true), rows.filterIsInstance<android.widget.RadioButton>().map { it.isChecked })
        assertTrue("Built-in place and size" in texts() && texts().none { "Not set yet" in it })
        // Only switched on in the car's file, and the map not on the cockpit yet; then drawn and placed.
        fun shown(name: String, l: Cockpit.Look) = draw(name, State(Screen.TUNE, look = l, page = "ClusterMapCarData")).findViewById<View>(R.id.tuneList).all().filterIsInstance<TextView>().map { it.text.toString() }
        assertTrue("Not set yet: the car uses its own choice." in shown("k2-notset", Cockpit.Look(look.pages, look.conf - "CLUSTERMAP_CAR_DATA_STYLE", emptyMap())))
        val at = "Your place and size: 135 px from the left, 113 px from the top, 142 px high."
        shown("k3-placed", Cockpit.Look(look.pages, look.conf + ("CLUSTERMAP_CAR_DATA_LEFT" to "135"), mapOf("CLUSTERMAP_CAR_DATA" to Cockpit.LEFT_DIAL))).let { assertTrue("$it", at in it) }
        // The wheel goes through the values the build takes, 5 apart here.
        rows.first { it.contentDescription == "New thing, one more" }.performClick()
        assertTrue("45" in texts())
    }

    /** Only when something waits for it, on the menu and on Home. */
    @Test fun aDueRestartHasAButton() {
        val waits = Cockpit.Look(look.pages, look.conf, look.boxes, due = true)
        draw("j-pages", State(Screen.TUNE, look = look)).let { assertTrue(!it.shown(R.id.tuneRestart) && !it.shown(R.id.tuneDue)) }
        draw("j2-due", State(Screen.TUNE, look = waits, page = "ClusterMapCarData", note = "Soft keys around the knob: arrows in Android Auto and CarPlay.")).let {
            assertTrue(it.shown(R.id.tuneRestart) && it.shown(R.id.tuneDue))
            it.findViewById<View>(R.id.tuneRestart).performClick()
            assertTrue("not asked first", dialog().has("Only do this while parked"))
        }
        draw("6g-due", State(car = old.copy(due = true), build = new)).let {
            assertEquals(listOf("Restart the car's unit", "Update ClusterMap"), listOf(it.text(R.id.main), it.text(R.id.second)))
            assertTrue(it.shown(R.id.second) && "waits for a restart" in it.text(R.id.homeText))
        }
        draw("6-home", State(car = old, build = new)).let { assertTrue(!it.shown(R.id.second)) }
    }

    @Test fun aTileIsPlacedWithWheels() {
        val s = State(Screen.PLACE, look = look, tile = look.tiles.single(), box = Cockpit.LEFT_DIAL)
        val a = draw("l-place", s)
        assertTrue(a.shown(R.id.leftGauge) && a.text(R.id.placeTitle) == "Car data")
        draw("l2-right", s.copy(box = Cockpit.RIGHT_DIAL))
        assertTrue(!draw("l3-flat", s.copy(box = org.mib2companion.core.Box(1440, 455, 186, 210, 216, 36, 2))).shown(R.id.leftGauge))
        // One rib of the wheel is one click, and in a quick swipe three.
        val w = Wheel(a, null).apply { layout(0, 0, 600, 100) }
        val rib = Wheel.CLICK_DP * a.resources.displayMetrics.density
        fun swipe(ms: Long): Int {
            var n = 0
            w.onTurn = { n += it }
            fun e(what: Int, x: Float, at: Long) = w.onTouchEvent(android.view.MotionEvent.obtain(0, at, what, x, 50f, 0))
            e(0, 100f, 0)
            for (i in 1..4) e(2, 100f + i * (rib + 0.5f), i * ms)
            e(1, 100f, 5 * ms)
            return n
        }
        assertEquals(4, swipe(100))
        assertEquals(4 * Wheel.FAST, swipe(8))
    }

    @Test fun savedToGalleryAndDownloads() {
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val m = androidx.lifecycle.ViewModelProvider(a)[MainModel::class.java]
        val f = File.createTempFile("shot", ".png").apply { writeText("abc") }
        for ((picture, where) in listOf(true to "Pictures/MIB2 Companion", false to "Download")) {
            m.save(f, picture)
            for (i in 1..500) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); if (m.state.value!!.saved?.contains(if (picture) "gallery" else "Downloads") == true) break; Thread.sleep(10) }
            assertTrue("${m.state.value}", f.name in m.state.value!!.saved.orEmpty())
            val v = org.robolectric.Shadows.shadowOf(m.getApplication<android.app.Application>().contentResolver).insertStatements.last().contentValues
            assertEquals(where, v.getAsString("relative_path"))
        }
    }
}
