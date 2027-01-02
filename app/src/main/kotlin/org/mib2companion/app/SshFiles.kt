package org.mib2companion.app

import org.mib2companion.core.Problem
import java.io.File
import java.security.MessageDigest

/**
 * The SSH programs for the card, from the MIB2 Toolbox (MIT): fetched when the
 * owner makes a card, not part of this app, as they look like QNX's own builds.
 * One fixed state of its repository, and each file must be the very one known here.
 */
object SshFiles {
    private const val FROM = "https://raw.githubusercontent.com/jilleb/mib2-toolbox/c625bc782c294d17601db6df953c48f5db7067fc/Toolbox/apps/sshd/"
    private val SUMS = mapOf(
        "usr/sbin/sshd" to "8aedfcaeea152e528babc0a923f7ea70d819ae73d5b9dd701f5d6e724417ab29",
        "usr/sbin/start_sshd" to "5cb691b80cb5226c0c968401a50395e61772d5a8c1ec3a1b03c2334920330510",
        "usr/bin/ssh-keygen" to "27dce09d0abb73d59bcf6a52d12f92ac24a84fa4e8af35a7591b2be4ccc78477",
        "usr/bin/scp" to "43fcdc685f5b932bb05cdf489bd40d5d8d21bc1b944a19545e6c6b5a9370ce11",
        "usr/libexec/sftp-server" to "84dbe9ff6086d7eab01d90a73db7370ce37818a7921c61e3bc0f88441159b820",
        "usr/lib/libcrypto.so.2" to "01bc84dd1264d32950db35ec2e14dbc88f38d751422cfb1d01638993951a08fd",
        "scp_wrapper" to "dc226b7404b027ba43f4966fac44df0b55837bf8928c8f5d9ac4bd3b49b25574",
    )

    /** Path on the card to content; [dir] keeps them, so that the next card needs no internet. */
    fun get(dir: File): Map<String, ByteArray> = SUMS.entries.associate { (name, sum) ->
        val kept = File(dir, name.replace('/', '_'))
        val data = kept.takeIf { it.exists() }?.readBytes()?.takeIf { sum(it) == sum }
            ?: Releases.open(FROM + name) { c -> c.inputStream.use { it.readBytes() } }.also {
                if (sum(it) != sum) throw Problem("The SSH files from GitHub are not complete. Try again.")
                dir.mkdirs()
                kept.writeBytes(it)
            }
        "AddSSHKey/ssh/$name" to data
    }

    private fun sum(data: ByteArray) = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
}
