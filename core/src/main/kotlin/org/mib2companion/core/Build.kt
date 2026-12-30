package org.mib2companion.core

import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/** Something the owner can act on; the message is shown as it is. */
open class Problem(message: String, cause: Throwable? = null) : Exception(message, cause)

/** A ClusterMap build zip, read and checked on the phone before anything is sent. */
class Build private constructor(val version: String, val files: Map<String, ByteArray>) {
    /** Its settings file was edited: somebody's own settings, not the shipped ones. */
    val ownSettings get() = files["ClusterMap/scripts/gal_dualscreen.default.conf"].let { it != null && !it.contentEquals(files[CONF]) }

    companion object {
        const val CONF = "ClusterMap/gal_dualscreen.conf"
        private const val MAX_BYTES = 200L * 1024 * 1024

        fun read(zipStream: InputStream) = from(unzip(zipStream))

        /** Every file of a build zip, by its name. */
        fun unzip(zipStream: InputStream): Map<String, ByteArray> {
            val all = LinkedHashMap<String, ByteArray>()
            var total = 0L
            try {
                ZipInputStream(zipStream).use { zip ->
                    generateSequence { zip.nextEntry }.filter { !it.isDirectory }.forEach { e ->
                        if (e.name.startsWith("/") || e.name.split('/').any { it == ".." } || e.name.any { it < ' ' })
                            throw Problem("This zip has a file with an unsafe name. Download the build again.")
                        val data = zip.readBytes()
                        total += data.size
                        if (total > MAX_BYTES) throw Problem("This zip is too big to be a ClusterMap build.")
                        all[e.name] = data
                    }
                }
            } catch (e: java.io.IOException) {
                throw Problem("The zip is damaged. Download the build again.", e)
            }
            return all
        }

        fun from(all: Map<String, ByteArray>): Build {
            for (need in listOf("ClusterMap/enable_hook.sh", "ClusterMap/GEM/install.sh", CONF, "ClusterMap/SHA256SUMS.txt"))
                if (need !in all) throw Problem("This is not a ClusterMap build zip ($need is missing).")

            for (line in all.getValue("ClusterMap/SHA256SUMS.txt").decodeToString().lines().filter { it.isNotBlank() }) {
                val want = line.substringBefore(' ')
                val name = line.substringAfter(' ').trim().removePrefix("*")
                val data = all["ClusterMap/$name"] ?: throw Problem("The build is incomplete ($name is missing). Download it again.")
                val got = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
                if (got != want) throw Problem("The build is damaged ($name). Download it again.")
            }
            // An SD card's own results never travel with a build.
            val send = all.filterKeys { n ->
                n.startsWith("ClusterMap/") && listOf("run_logs", "backups", "logs").none { n.startsWith("ClusterMap/$it/") } &&
                    !n.substringAfterLast('/').startsWith("._") && !n.endsWith(".DS_Store")
            }
            val version = all["ClusterMap/scripts/package_version.txt"]?.decodeToString()?.trim().orEmpty()
            return Build(version.ifEmpty { "unknown version" }, send)
        }
    }
}
