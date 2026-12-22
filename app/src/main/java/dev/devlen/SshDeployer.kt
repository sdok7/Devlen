package dev.devlen

import android.util.Base64
import com.jcraft.jsch.Channel
import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.HostKey
import com.jcraft.jsch.HostKeyRepository
import com.jcraft.jsch.JSch
import com.jcraft.jsch.JSchException
import com.jcraft.jsch.Session
import com.jcraft.jsch.UserInfo
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal class SshHostKeyChallenge(
    val endpoint: String,
    val algorithm: String,
    val fingerprint: String,
) {
    private val responseLatch = CountDownLatch(1)

    @Volatile
    private var accepted = false

    fun respond(accept: Boolean) {
        accepted = accept
        responseLatch.countDown()
    }

    internal fun awaitResponse(): Boolean {
        try {
            responseLatch.await()
        } catch (failure: InterruptedException) {
            Thread.currentThread().interrupt()
            return false
        }
        return accepted
    }
}

internal class SshDeployOperation {
    @Volatile
    private var cancelled = false

    @Volatile
    private var session: Session? = null

    @Volatile
    private var channel: Channel? = null

    @Volatile
    private var pendingChallenge: SshHostKeyChallenge? = null

    fun cancel() {
        cancelled = true
        pendingChallenge?.respond(false)
        channel?.disconnect()
        session?.disconnect()
    }

    internal fun attach(session: Session) {
        this.session = session
        if (cancelled) session.disconnect()
    }

    internal fun attach(channel: Channel) {
        this.channel = channel
        if (cancelled) channel.disconnect()
    }

    internal fun isCancelled(): Boolean = cancelled

    internal fun requestTrust(
        challenge: SshHostKeyChallenge,
        onChallenge: (SshHostKeyChallenge) -> Unit,
    ): Boolean {
        pendingChallenge = challenge
        if (cancelled) {
            challenge.respond(false)
            return false
        }
        try {
            onChallenge(challenge)
            return challenge.awaitResponse() && !cancelled
        } finally {
            pendingChallenge = null
        }
    }

    internal fun disconnect() {
        channel?.disconnect()
        session?.disconnect()
    }
}

internal object SshDeployer {
    suspend fun run(
        context: android.content.Context,
        server: SshServer,
        command: String,
        operation: SshDeployOperation,
        onLog: (String) -> Unit,
        onHostKeyChallenge: (SshHostKeyChallenge) -> Unit,
    ): Int = withContext(Dispatchers.IO) {
        val privateKey = server.privateKey.toByteArray(StandardCharsets.UTF_8)
        val passphrase = server.keyPassphrase.takeIf { it.isNotEmpty() }
            ?.toByteArray(StandardCharsets.UTF_8)
        val jsch = JSch()
        var activeSession: Session? = null
        var activeChannel: ChannelExec? = null
        val stdout = StreamingLogOutputStream("[stdout] ", onLog)
        val stderr = StreamingLogOutputStream("[stderr] ", onLog)
        try {
            jsch.addIdentity("devlen-${server.id}", privateKey, null, passphrase)
            val hostKeys = RememberedHostKeyRepository(context, server, operation, onHostKeyChallenge)
            val session = jsch.getSession(server.username, server.host, server.port).apply {
                setHostKeyRepository(hostKeys)
                setConfig("StrictHostKeyChecking", "yes")
                setConfig("PreferredAuthentications", "publickey")
            }
            activeSession = session
            operation.attach(session)
            if (operation.isCancelled()) throw kotlinx.coroutines.CancellationException()

            onLog("Connecting to ${server.endpoint} as ${server.username}.")
            session.connect(CONNECT_TIMEOUT_MS)
            if (operation.isCancelled()) throw kotlinx.coroutines.CancellationException()

            val channel = session.openChannel("exec") as ChannelExec
            activeChannel = channel
            operation.attach(channel)
            channel.setCommand(command)
            channel.setOutputStream(stdout)
            channel.setErrStream(stderr)
            channel.connect(CONNECT_TIMEOUT_MS)
            onLog("Deploy command started.")

            while (!channel.isClosed) {
                currentCoroutineContext().ensureActive()
                if (operation.isCancelled()) throw kotlinx.coroutines.CancellationException()
                delay(POLL_INTERVAL_MS)
            }
            stdout.finish()
            stderr.finish()
            channel.exitStatus
        } catch (failure: JSchException) {
            val detail = failure.message.orEmpty()
            when {
                detail.contains("HostKey has been changed", ignoreCase = true) ->
                    throw IOException(
                        "The SSH host key changed. Verify the new key, then forget the saved key in Manage servers and retry.",
                        failure,
                    )
                detail.contains("UnknownHostKey", ignoreCase = true) ->
                    throw IOException("The SSH host key was not approved.", failure)
                else -> throw IOException(detail.ifBlank { "SSH deployment failed." }, failure)
            }
        } finally {
            stdout.finish()
            stderr.finish()
            activeChannel?.disconnect()
            activeSession?.disconnect()
            privateKey.fill(0)
            passphrase?.fill(0)
            operation.disconnect()
        }
    }

    private class RememberedHostKeyRepository(
        private val context: android.content.Context,
        private val server: SshServer,
        private val operation: SshDeployOperation,
        private val onChallenge: (SshHostKeyChallenge) -> Unit,
    ) : HostKeyRepository {
        @Volatile
        private var savedKey: ByteArray? = DeployStorage.knownHostKey(context, server)

        override fun check(host: String, key: ByteArray): Int {
            savedKey?.let {
                return if (MessageDigest.isEqual(it, key)) {
                    HostKeyRepository.OK
                } else {
                    HostKeyRepository.CHANGED
                }
            }

            val hostKey = try {
                HostKey(host, key)
            } catch (failure: JSchException) {
                throw IOException("The SSH server presented an invalid host key.", failure)
            }
            val challenge = SshHostKeyChallenge(
                endpoint = server.endpoint,
                algorithm = hostKey.type,
                fingerprint = sha256Fingerprint(key),
            )
            if (!operation.requestTrust(challenge, onChallenge)) {
                return HostKeyRepository.NOT_INCLUDED
            }

            DeployStorage.rememberHostKey(context, server, key)
            savedKey = key.copyOf()
            return HostKeyRepository.OK
        }

        override fun add(hostkey: HostKey, ui: UserInfo?) = Unit

        override fun remove(host: String, type: String) = Unit

        override fun remove(host: String, type: String, key: ByteArray) = Unit

        override fun getKnownHostsRepositoryID(): String = "Devlen remembered SSH host keys"

        override fun getHostKey(): Array<HostKey> = savedKey?.let {
            arrayOf(HostKey("", server.host, HostKey.GUESS, it, null))
        } ?: emptyArray()

        override fun getHostKey(host: String, type: String?): Array<HostKey> {
            val key = savedKey ?: return emptyArray()
            val known = HostKey("", host, HostKey.GUESS, key, null)
            return if (type == null || known.type == type) arrayOf(known) else emptyArray()
        }

        private fun sha256Fingerprint(key: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(key)
            return "SHA256:" + Base64.encodeToString(digest, Base64.NO_WRAP or Base64.NO_PADDING)
        }
    }

    private class StreamingLogOutputStream(
        private val prefix: String,
        private val onLog: (String) -> Unit,
    ) : OutputStream() {
        private val lock = Any()
        private val line = ByteArrayOutputStream()

        override fun write(value: Int) {
            synchronized(lock) {
                append(value)
            }
        }

        override fun write(bytes: ByteArray, offset: Int, length: Int) {
            synchronized(lock) {
                for (index in offset until offset + length) append(bytes[index].toInt())
            }
        }

        override fun flush() = Unit

        override fun close() {
            finish()
        }

        fun finish() {
            synchronized(lock) {
                if (line.size() > 0) emitLine()
            }
        }

        private fun append(value: Int) {
            when (value and 0xff) {
                '\n'.code -> emitLine()
                '\r'.code -> Unit
                else -> line.write(value)
            }
        }

        private fun emitLine() {
            val text = String(line.toByteArray(), StandardCharsets.UTF_8)
            line.reset()
            onLog(prefix + text)
        }
    }

    private const val CONNECT_TIMEOUT_MS = 20_000
    private const val POLL_INTERVAL_MS = 100L
}
