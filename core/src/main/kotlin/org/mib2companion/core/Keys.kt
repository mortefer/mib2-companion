package org.mib2companion.core

import com.jcraft.jsch.JSch
import com.jcraft.jsch.KeyPair
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** The phone's SSH key. The car's sshd is OpenSSH 5.2, which knows RSA but not ed25519. */
class PhoneKey(val privatePem: ByteArray, val publicLine: String) {
    /**
     * For owners who already get in from another device: a line to paste there
     * that allows this phone too. The first echo ends a last line that has no
     * newline; an empty line does no harm in the list.
     */
    val allowCommand: String
        get() = "mount -uw /mnt/app; mkdir -p /root/.ssh; echo >> /root/.ssh/authorized_keys; " +
            "echo '$publicLine' >> /root/.ssh/authorized_keys && echo KEY_ADDED; mount -ur /mnt/app"

    companion object {
        const val LABEL = "mib2-companion"

        fun create(): PhoneKey {
            val pair = KeyPair.genKeyPair(JSch(), KeyPair.RSA, 2048)
            val priv = ByteArrayOutputStream().also { pair.writePrivateKey(it) }.toByteArray()
            val pub = ByteArrayOutputStream().also { pair.writePublicKey(it, LABEL) }.toString("US-ASCII").trim()
            pair.dispose()
            return PhoneKey(priv, pub)
        }
    }
}

/** The "Add SSH key" card package (sd-addkey/), completed with this phone's key. */
object SdPackage {
    private const val KEY_PATH = "AddSSHKey/keys/mib2-companion.pub"

    /** Path on the card to content, in the order to write them: autorun last. [more]: the SSH to install, when there is one. */
    fun files(template: InputStream, key: PhoneKey, more: Map<String, ByteArray> = emptyMap()): Map<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>()
        ZipInputStream(template).use { zip ->
            generateSequence { zip.nextEntry }.filter { !it.isDirectory }.forEach { out[it.name] = zip.readBytes() }
        }
        out[KEY_PATH] = (key.publicLine + "\n").toByteArray()
        out += more
        out.remove("Swdlautorun.txt")?.let { out["Swdlautorun.txt"] = it }
        return out
    }

    fun writeZip(files: Map<String, ByteArray>, to: OutputStream) = ZipOutputStream(to).use { zip ->
        files.forEach { (name, data) ->
            zip.putNextEntry(ZipEntry(name))
            ByteArrayInputStream(data).copyTo(zip)
            zip.closeEntry()
        }
    }
}
