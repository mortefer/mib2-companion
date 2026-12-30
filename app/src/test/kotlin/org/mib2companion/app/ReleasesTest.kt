package org.mib2companion.app

import com.sun.net.httpserver.HttpServer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mib2companion.core.Problem
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.InetSocketAddress
import java.security.MessageDigest

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ReleasesTest {
    private fun release(tag: String, name: String = "map_$tag.zip", from: String = "https://github.com/mib2h/mib2h-cluster-map/releases/download/", more: String = "") =
        """{"tag_name":"$tag"$more,"assets":[{"name":"$name.sha256","size":9,"browser_download_url":"${from}x"},{"name":"$name","size":5,"digest":"sha256:ab","browser_download_url":"$from$tag/$name"}]}"""

    @Test fun onlyBuildZipsOfClusterMapAreOffered() {
        val all = Releases.parse("[" + listOf(release("v3", more = ",\"prerelease\":true"), release("v2"), release("draft", more = ",\"draft\":true"),
            release("text", name = "x.txt"), release("other", from = "https://example.org/"), """{"tag_name":"none","assets":[]}""").joinToString() + "]")
        assertEquals(listOf("v3" to true, "v2" to false), all.map { it.tag to it.beta })
        assertEquals(Release("v2", false, "https://github.com/mib2h/mib2h-cluster-map/releases/download/v2/map_v2.zip", 5, "ab"), all[1])
        assertEquals(5, Releases.parse((1..9).joinToString(prefix = "[", postfix = "]") { release("v$it") }).size)
        for (bad in listOf("{}", "<html>", "[{}]")) assertThrows(Problem::class.java) { Releases.parse(bad) }
    }

    @Test fun aDownloadIsChecked() {
        val data = ByteArray(300_000) { (it * 7).toByte() }
        val sum = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        s.createContext("/zip") { it.sendResponseHeaders(200, data.size.toLong()); it.responseBody.use { o -> o.write(data) } }
        for (code in listOf(403, 404)) s.createContext("/$code") { it.sendResponseHeaders(code, -1); it.close() }
        s.start()
        try {
            val to = File.createTempFile("release", ".zip").apply { deleteOnExit() }
            fun get(path: String, size: Int = data.size, sha: String? = sum) = mutableListOf<Int>().also { Releases.fetch(Release("v", false, "http://127.0.0.1:${s.address.port}/$path", size.toLong(), sha), to, it::add) }
            assertEquals(100, get("zip").last()); assertArrayEquals(data, to.readBytes())
            get("zip", sha = null)
            for (wrong in listOf({ get("zip", sha = "00") }, { get("zip", size = 9) }, { get("zip", size = 400_000) })) assertTrue("not complete" in assertThrows(Problem::class.java) { wrong() }.message!!)
            assertTrue("so many requests" in assertThrows(Problem::class.java) { get("403") }.message!!)
            assertTrue("404" in assertThrows(Problem::class.java) { get("404") }.message!!)
        } finally { s.stop(0) }
        assertTrue("internet" in assertThrows(Problem::class.java) { Releases.fetch(Release("v", false, "http://127.0.0.1:1/x", 1, null), File("x")) {} }.message!!)
    }
}
