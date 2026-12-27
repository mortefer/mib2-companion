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
        asked().onUnavailable()
        settle(m)
        assertTrue(org.robolectric.shadows.ShadowDialog.getLatestDialog() === second)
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
        fun look(during: () -> Unit = {}): String { val t = Thread(m::glance).apply { start() }; during(); t.join(5_000); assertTrue("still waiting", !t.isAlive); idle(); return a.text(R.id.homeTitle) }
        fun lose(cb: android.net.ConnectivityManager.NetworkCallback) { there = false; cb.onLost(net); assertEquals("The car's Wi-Fi is gone", look()) }

        m.joinCar()
        val first = asked().also { it.onAvailable(net) }
        settle(m) // the stand-in place has no car to log in to; the look after it does
        assertEquals("Connected to your car", look())
        lose(first)
        val back = { for (i in 1..500) { if (org.robolectric.Shadows.shadowOf(cm).networkCallbacks.any { it !== first }) break; Thread.sleep(10) }; there = true; asked().onAvailable(net) }
        assertEquals("Connected to your car", look(back))

        // Refused in Android's window: not asked again.
        val second = asked()
        lose(second)
        look { for (i in 1..500) { if (org.robolectric.Shadows.shadowOf(cm).networkCallbacks.any { it !== second }) break; Thread.sleep(10) }; asked().onUnavailable() }
        look()
        assertTrue(org.robolectric.Shadows.shadowOf(cm).networkCallbacks.isEmpty())
        assertTrue(a.text(R.id.homeTitle) != "The car's Wi-Fi is gone")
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
        assertEquals("Installed", draw("c-done", s.copy(busy = false, output = "x")).text(R.id.runTitle))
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
        draw("h-saved", s.copy(saved = "Saved: x")).let { assertEquals("Done", it.text(R.id.runMain)); assertEquals("Saved: x", it.text(R.id.runText)) }
        assertTrue(!draw("g3-failed", s.copy(file = null, failed = true, note = "The centre screen shows a video, such as Android Auto. This app can only take pictures of the car's own screens.\n\n" +
"The phone can take one of Android Auto: turn on Android Auto's developer settings, and its notification on the phone has a screenshot link while it is connected.")).shown(R.id.picture))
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
