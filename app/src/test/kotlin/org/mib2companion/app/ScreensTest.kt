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
        assertTrue(a.shown(R.id.skip))
        a.findViewById<View>(R.id.skip).performClick()
        assertTrue(a.shown(R.id.homeTitle) && !a.shown(R.id.skip))
        // and it stays skipped at the next start
        assertTrue(Robolectric.buildActivity(MainActivity::class.java).setup().get().shown(R.id.homeTitle))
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
        assertEquals("Share the logs", draw("f-logs", s.copy(busy = false, task = Task.LOGS, logs = File("x"), output = "x")).text(R.id.runMain))
    }
}
