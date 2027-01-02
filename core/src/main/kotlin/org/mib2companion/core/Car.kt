package org.mib2companion.core

import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.JSch
import com.jcraft.jsch.JSchException
import com.jcraft.jsch.Session
import com.jcraft.jsch.SocketFactory
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.net.InetSocketAddress
import java.net.Socket

/** One SSH connection to the car's unit. */
class Car private constructor(private val session: Session) : Closeable {
    class Result(val code: Int, val bytes: ByteArray) {
        val text get() = bytes.decodeToString()
    }

    /** Runs [command] in the unit's shell, with [input] as its standard input; on a [terminal] for tools that say nothing otherwise. */
    fun run(command: String, input: ByteArray = ByteArray(0), timeoutMs: Int = 60_000, terminal: Boolean = false): Result {
        val ch = try {
            session.openChannel("exec") as ChannelExec
        } catch (e: JSchException) {
            throw Problem(LOST, e)
        }
        try {
            ch.setCommand("$PATH; $command")
            ch.setPty(terminal)
            ch.setInputStream(input.inputStream())
            ch.setErrStream(null)
            // Not ch.inputStream: its pipe stalls for a second each time it is full.
            val out = ByteArrayOutputStream()
            ch.setOutputStream(out)
            ch.connect(CONNECT_MS)
            val end = System.nanoTime() + timeoutMs * 1_000_000L
            while (!ch.isClosed) {
                if (!session.isConnected) throw Problem(LOST)
                if (System.nanoTime() > end) throw Problem("The car did not answer in time.")
                Thread.sleep(5)
            }
            // A lost connection closes the channel too, without an exit code: what came is not all of it.
            if (ch.exitStatus < 0) throw Problem(LOST)
            return Result(ch.exitStatus, out.toByteArray())
        } catch (e: JSchException) {
            throw Problem(LOST, e)
        } catch (e: java.io.IOException) {
            throw Problem(LOST, e)
        } finally {
            ch.disconnect()
        }
    }

    /**
     * Writes [data] to [path] on /mnt/app, runnable, and checks its size. That must be
     * writable already, but other software in the car makes it read-only again when it
     * has saved something of its own, such as MMI-Reskin a minute after its first start
     * (2027-01-02): so up to three tries. Returns whether it is there; [say] gets what the car said.
     */
    fun write(path: String, data: ByteArray, say: (String) -> Unit): Boolean {
        val p = quoted(path)
        for (n in 1..TRIES) {
            val r = run("{ cat > $p && chmod 755 $p && wc -c < $p; } 2>&1", data)
            if (r.text.trim() == data.size.toString()) return true
            say("Could not write ${path.substringAfterLast('/')}, try $n of $TRIES. The car said (${r.code}): ${r.text.trim().take(300).ifEmpty { "nothing" }}")
            if (n < TRIES) run("sleep 1; mount -uw /mnt/app")
        }
        return false
    }

    override fun close() = session.disconnect()

    companion object {
        const val LOST = "The connection to the car was lost."
        /** Gets what the SSH library did when a connection failed; no keys are in it. */
        @Volatile var trace: (String) -> Unit = {}
        private const val CONNECT_MS = 10_000
        private const val TRACED = 80
        private const val TRIES = 3
        private const val PATH = "PATH=/proc/boot:/bin:/usr/bin:/usr/sbin:/sbin:/mnt/app/armle/bin:/mnt/app/armle/sbin:" +
            "/mnt/app/armle/usr/bin:/mnt/app/armle/usr/sbin:\$PATH; export PATH"

        /** [open] makes the socket; on Android it is tied to the Wi-Fi, or Android may use mobile data. */
        fun connect(host: String, privatePem: ByteArray, port: Int = 22, open: () -> Socket = { Socket() }): Car {
            val jsch = JSch()
            val steps = java.util.Collections.synchronizedList(mutableListOf<String>())
            jsch.setInstanceLogger(object : com.jcraft.jsch.Logger {
                override fun isEnabled(level: Int) = level >= com.jcraft.jsch.Logger.INFO
                override fun log(level: Int, message: String) { if (steps.size < TRACED) steps += message }
            })
            jsch.addIdentity("phone", privatePem, null, null)
            val s = jsch.getSession("root", host, port)
            // Each car makes its own host key, and there is nothing to compare it with; the greeting is checked instead.
            s.setConfig("StrictHostKeyChecking", "no")
            // What OpenSSH 5.2 offers; JSch no longer has the SHA-1 ones on by itself.
            s.setConfig("server_host_key", "ssh-rsa")
            s.setConfig("PubkeyAcceptedAlgorithms", "ssh-rsa")
            s.setConfig("kex", "diffie-hellman-group14-sha1,diffie-hellman-group-exchange-sha256,diffie-hellman-group1-sha1")
            for (d in listOf("s2c", "c2s")) {
                s.setConfig("cipher.$d", "aes128-ctr,aes256-ctr,aes128-cbc")
                s.setConfig("mac.$d", "hmac-sha1")
            }
            s.setConfig("PreferredAuthentications", "publickey")
            s.setSocketFactory(object : SocketFactory {
                override fun createSocket(h: String, p: Int) = open().apply { connect(InetSocketAddress(h, p), CONNECT_MS) }
                // Before anything is sent: a home router with SSH must not be offered the key, nor taken for a car.
                override fun getInputStream(x: Socket): java.io.InputStream {
                    x.soTimeout = CONNECT_MS
                    val hello = greeting(x.getInputStream())
                    if (!isCar(hello)) { x.close(); throw OtherDevice() } // JSch would leave it open
                    return java.io.SequenceInputStream(hello.inputStream(), x.getInputStream())
                }
                override fun getOutputStream(x: Socket) = x.getOutputStream()
            })
            s.serverAliveInterval = 5_000
            s.serverAliveCountMax = 3
            try {
                s.connect(CONNECT_MS)
            } catch (e: JSchException) {
                s.disconnect()
                synchronized(steps) { steps.toList() }.forEach { trace("ssh: $it") }
                trace("ssh failed: ${reason(e)}")
                val m = e.message.orEmpty()
                throw when {
                    generateSequence<Throwable>(e) { it.cause }.any { it is OtherDevice } -> NotTheCar(host, e)
                    m.contains("Auth", true) -> KeyRefused(e)
                    e.cause is java.io.IOException -> Problem("No SSH at $host. Is the phone on the car's Wi-Fi, and SSH installed in the car?", e)
                    else -> Problem("Could not connect to $host: $m", e)
                }
            }
            return Car(s)
        }

        /** Whether the car is at [host]; quick, and without a login. */
        fun answers(host: String, port: Int = 22, timeoutMs: Int = 1_500, open: () -> Socket = { Socket() }): Boolean = look(host, port, timeoutMs, open).what == Found.CAR

        /** What is at [host]; as [answers], for when it matters why it is not the car. */
        fun look(host: String, port: Int = 22, timeoutMs: Int = 1_500, open: () -> Socket = { Socket() }): Look {
            var on = false
            val since = System.nanoTime()
            fun took() = (System.nanoTime() - since) / 1_000_000
            return try {
                open().use {
                    it.connect(InetSocketAddress(host, port), timeoutMs)
                    on = true
                    it.soTimeout = 5_000
                    val hello = greeting(it.getInputStream())
                    val said = hello.decodeToString().filter { c -> c in ' '..'~' }.take(60)
                    if (isCar(hello)) Look(Found.CAR, said, took()) else if (said.isEmpty()) Look(Found.SILENT, "closed", took(), hello.size) else Look(Found.OTHER, said, took(), hello.size)
                }
            } catch (e: java.io.IOException) {
                Look(if (on) Found.SILENT else if (refused(e)) Found.REFUSED else Found.NOTHING, kind(e), took())
            }
        }

        /** Whether anything listens at [port]; sends nothing. */
        fun knock(host: String, port: Int, timeoutMs: Int = 1_500, open: () -> Socket = { Socket() }): String = try {
            open().use { it.connect(InetSocketAddress(host, port), timeoutMs) }
            "open"
        } catch (e: java.io.IOException) {
            if (refused(e)) "refused" else "no answer (${kind(e)})"
        }

        private fun causes(e: Throwable) = generateSequence(e) { it.cause }
        private fun refused(e: Throwable) = causes(e).any { "refused" in it.message.orEmpty().lowercase() }
        /** Android's text also holds the phone's own address: only the kind of error is kept. */
        private fun kind(e: Throwable) = Regex("\\bE[A-Z]{4,}\\b").find(causes(e).mapNotNull { it.message }.joinToString(" "))?.value ?: e.javaClass.simpleName
        /** The errors one inside the other, without the phone's address. */
        fun reason(e: Throwable) = causes(e).take(5).joinToString(" < ") { it.javaClass.simpleName + it.message?.let { m -> ": " + m.replace(Regex(" from /\\S+( \\(port \\d+\\))?"), "") }.orEmpty() }

        private class OtherDevice : java.io.IOException()

        /** The line every SSH server opens with. */
        private fun greeting(from: java.io.InputStream): ByteArray {
            val line = ByteArrayOutputStream()
            while (line.size() < 255) {
                val c = from.read()
                if (c < 0) break
                line.write(c)
                if (c == '\n'.code) break
            }
            return line.toByteArray()
        }

        /** The Toolbox's sshd says "SSH-2.0-OpenSSH_5.2 QNX_Secure_Shell-..."; QNX is the unit's system. */
        private fun isCar(greeting: ByteArray) = greeting.decodeToString().let { it.startsWith("SSH-") && "QNX" in it }
    }
}

/** What an address said to a look for SSH, the least telling first; [SILENT]: connected, but no greeting came. */
enum class Found { NOTHING, REFUSED, SILENT, OTHER, CAR }

/** [detail]: the greeting, or the kind of error; [ms]: how long it took; [bytes]: how much it said. */
class Look(val what: Found, val detail: String, val ms: Long = 0, val bytes: Int = 0)

/** Something else than a car answers at that address, such as a home router. */
class NotTheCar(host: String, cause: Throwable? = null) : Problem("The device at $host is not a car.", cause)

/** The car answers but does not know this phone's key yet. */
class KeyRefused(cause: Throwable) : Exception("The car does not know this phone yet. Do the SSH set-up first.", cause)

/** [s] as one word for the unit's shell. */
fun quoted(s: String) = "'" + s.replace("'", "'\\''") + "'"
