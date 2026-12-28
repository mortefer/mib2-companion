package org.mib2companion.app

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * What happened to the connection, for when it does not work: kept over a
 * restart of the app, on this phone only. No names, passwords or keys.
 */
class History(private val file: File) {
    val text: String @Synchronized get() = if (file.exists()) file.readText() else ""
    private var last = ""

    @Synchronized fun add(line: String) {
        if (line == last) return
        last = line
        try {
            if (file.length() > MOST) file.writeText(file.readText().takeLast(MOST / 2).substringAfter('\n'))
            file.appendText(SimpleDateFormat("dd.MM. HH:mm:ss", Locale.ROOT).format(Date()) + "  " + line + "\n")
        } catch (_: java.io.IOException) {} // a full phone must not stop the app
    }

    private companion object { const val MOST = 20_000 }
}
