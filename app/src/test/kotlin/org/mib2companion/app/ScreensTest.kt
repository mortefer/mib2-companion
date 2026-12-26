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
        assertEquals("Find car", draw("4-away", State(build = new)).text(R.id.main))
        assertEquals("Let this phone in", draw("5-refused", State(trouble = Trouble.REFUSED, note = "x", build = new)).text(R.id.main))
        assertEquals("Open Wi-Fi settings", draw("4b-nowifi", State(trouble = Trouble.NO_WIFI, build = new)).also { assertTrue(it.shown(R.id.lookAgain) && !it.shown(R.id.homeSsh)) }.text(R.id.main))
        assertEquals("Open Wi-Fi settings", draw("4c-otherwifi", State(trouble = Trouble.OTHER_WIFI, build = new)).also { assertTrue(it.shown(R.id.homeSsh) && !it.shown(R.id.logs)) }.text(R.id.main))
        assertTrue(draw("3b-ssh", State(Screen.SSH_GUIDE)).shown(R.id.toolboxGet))
        assertEquals("Update ClusterMap", draw("6-home", State(car = old, build = new)).text(R.id.main))
        assertTrue(!draw("6b-nobuild", State(car = old)).shown(R.id.change))
        assertTrue(draw("6-home", State(car = old, build = new)).shown(R.id.change))
        assertEquals("Install again", draw("7-same", State(car = old, build = old.version)).text(R.id.main))
        assertEquals("Install ClusterMap", draw("8-first", State(car = ClusterMap.Info(old.train, false, null, false), build = new)).text(R.id.main))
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
