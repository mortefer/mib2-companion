package org.mib2companion.app

import org.json.JSONArray
import org.json.JSONException
import org.mib2companion.core.Problem
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** A ClusterMap release on GitHub: its build zip, and what GitHub says it must be. */
data class Release(val tag: String, val beta: Boolean, val url: String, val size: Long, val sha256: String?)

/** ClusterMap's public releases. Asked only when the owner taps for it; nothing about the phone or the car is sent. */
object Releases {
    private const val REPO = "mib2h/mib2h-cluster-map"
    private const val SHOWN = 5

    fun list(): List<Release> = parse(open("https://api.github.com/repos/$REPO/releases?per_page=10") { it.inputStream.use { i -> i.readBytes() } }.decodeToString())

    /** The newest ones with a zip, as GitHub orders them. */
    internal fun parse(json: String): List<Release> = try {
        val all = JSONArray(json)
        (0 until all.length()).map(all::getJSONObject).filter { !it.optBoolean("draft") }.mapNotNull { r ->
            val files = r.getJSONArray("assets")
            (0 until files.length()).map(files::getJSONObject)
                .firstOrNull { it.getString("name").endsWith(".zip") && it.getString("browser_download_url").startsWith("https://github.com/$REPO/releases/download/") }
                ?.let { Release(r.getString("tag_name"), r.optBoolean("prerelease"), it.getString("browser_download_url"), it.getLong("size"), it.optString("digest").takeIf { d -> d.startsWith("sha256:") }?.drop(7)) }
        }.take(SHOWN)
    } catch (e: JSONException) {
        throw Problem("GitHub's answer was not understood. Try again later, or choose a file.", e)
    }

    /** Downloads [r] to [to], checked against what GitHub says about it. */
    fun fetch(r: Release, to: File, progress: (Int) -> Unit) {
        val sum = MessageDigest.getInstance("SHA-256")
        var got = 0L
        open(r.url) { c ->
            c.inputStream.use { i -> to.outputStream().use { o ->
                val part = ByteArray(64 * 1024)
                while (got <= r.size) {
                    val n = i.read(part)
                    if (n < 0) break
                    o.write(part, 0, n); sum.update(part, 0, n)
                    got += n
                    progress((got * 100 / r.size.coerceAtLeast(1)).toInt().coerceAtMost(100))
                }
            } }
        }
        if (got != r.size || r.sha256 != null && sum.digest().joinToString("") { "%02x".format(it) } != r.sha256) throw Problem("The download is not complete. Try again.")
    }

    internal fun <T> open(url: String, read: (HttpURLConnection) -> T): T {
        try {
            val c = URL(url).openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 15_000
                c.readTimeout = 30_000
                c.setRequestProperty("User-Agent", "MIB2-Companion") // GitHub wants one
                val code = c.responseCode
                if (code == 403 || code == 429) throw Problem("GitHub allows only so many requests an hour from one connection. Try again later, or choose a file.")
                if (code != 200) throw Problem("GitHub did not give it (error $code). Try again later, or choose a file.")
                return read(c)
            } finally {
                c.disconnect()
            }
        } catch (e: IOException) {
            throw Problem("Could not get it from GitHub. This needs internet, which the car's Wi-Fi does not have.", e)
        }
    }
}
