package dev.gsm.features.general

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.io.Closeable
import java.io.EOFException
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InterruptedIOException
import java.io.RandomAccessFile
import java.net.SocketTimeoutException
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.SelectionKey
import java.nio.channels.Selector
import java.nio.channels.SocketChannel
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID

internal enum class IpcOpcode(val code: Int) {
    HANDSHAKE(0), FRAME(1), CLOSE(2), PING(3), PONG(4);

    companion object {
        fun of(code: Int): IpcOpcode = entries.firstOrNull { it.code == code } ?: throw IOException("Unknown Discord IPC opcode $code")
    }
}

internal data class IpcFrame(val opcode: IpcOpcode, val payload: String)

internal object IpcFrames {
    const val HEADER_SIZE = 8
    const val MAX_PAYLOAD = 64 * 1024

    fun encode(frame: IpcFrame): ByteArray {
        val payload = frame.payload.toByteArray(Charsets.UTF_8)
        require(payload.size <= MAX_PAYLOAD) { "Discord IPC payload too large" }
        return ByteBuffer.allocate(HEADER_SIZE + payload.size).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(frame.opcode.code).putInt(payload.size).put(payload).array()
    }

    fun header(bytes: ByteArray): Pair<IpcOpcode, Int> {
        require(bytes.size == HEADER_SIZE)
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val opcode = IpcOpcode.of(buffer.getInt())
        val length = buffer.getInt()
        if (length !in 0..MAX_PAYLOAD) throw IOException("Bad Discord IPC payload length $length")
        return opcode to length
    }
}

internal interface IpcTransport : Closeable {
    fun write(bytes: ByteArray, deadlineNanos: Long)
    fun read(count: Int, deadlineNanos: Long): ByteArray
}

internal class UnixSocketTransport private constructor(private val channel: SocketChannel) : IpcTransport {
    private val selector = Selector.open()
    private val key: SelectionKey

    init {
        try {
            channel.configureBlocking(false)
            key = channel.register(selector, 0)
        } catch (error: IOException) {
            selector.close()
            throw error
        }
    }

    override fun write(bytes: ByteArray, deadlineNanos: Long) {
        val buffer = ByteBuffer.wrap(bytes)
        while (buffer.hasRemaining()) {
            if (channel.write(buffer) == 0) await(SelectionKey.OP_WRITE, deadlineNanos)
        }
    }

    override fun read(count: Int, deadlineNanos: Long): ByteArray {
        val buffer = ByteBuffer.allocate(count)
        while (buffer.hasRemaining()) {
            val read = channel.read(buffer)
            if (read < 0) throw EOFException("Discord closed the IPC socket")
            if (read == 0) await(SelectionKey.OP_READ, deadlineNanos)
        }
        return buffer.array()
    }

    private fun await(operation: Int, deadlineNanos: Long) {
        val remaining = deadlineNanos - System.nanoTime()
        if (remaining <= 0) throw SocketTimeoutException("Discord IPC timed out")
        key.interestOps(operation)
        selector.select((remaining / 1_000_000).coerceAtLeast(1))
        selector.selectedKeys().clear()
        if (Thread.currentThread().isInterrupted) throw InterruptedIOException("Discord IPC interrupted")
    }

    override fun close() {
        try {
            selector.close()
        } finally {
            channel.close()
        }
    }

    companion object {
        fun connect(path: Path): UnixSocketTransport {
            val channel = SocketChannel.open(StandardProtocolFamily.UNIX)
            try {
                channel.connect(UnixDomainSocketAddress.of(path))
                return UnixSocketTransport(channel)
            } catch (error: IOException) {
                channel.close()
                throw error
            }
        }
    }
}

internal interface PolledPipe {
    fun available(): Long
    fun read(into: ByteArray, offset: Int, length: Int): Int
}

internal class PolledPipeReader(
    private val pipe: PolledPipe,
    private val clock: () -> Long,
    private val pause: () -> Unit,
) {
    fun read(count: Int, deadlineNanos: Long): ByteArray {
        val bytes = ByteArray(count)
        var filled = 0
        while (filled < count) {
            val available = pipe.available()
            if (available <= 0L) {
                if (clock() >= deadlineNanos) throw SocketTimeoutException("Discord IPC timed out")
                pause()
                continue
            }
            val read = pipe.read(bytes, filled, minOf(available, (count - filled).toLong()).toInt())
            if (read < 0) throw EOFException("Discord closed the IPC pipe")
            filled += read
        }
        return bytes
    }
}

internal class WindowsPipeTransport(path: String) : IpcTransport {
    private val pipe = RandomAccessFile(path, "rw")
    private val reader = PolledPipeReader(
        object : PolledPipe {
            override fun available(): Long = pipe.length()
            override fun read(into: ByteArray, offset: Int, length: Int): Int = pipe.read(into, offset, length)
        },
        System::nanoTime,
        ::pause,
    )

    override fun write(bytes: ByteArray, deadlineNanos: Long) {
        if (System.nanoTime() >= deadlineNanos) throw SocketTimeoutException("Discord IPC timed out")
        pipe.write(bytes)
    }

    override fun read(count: Int, deadlineNanos: Long): ByteArray = reader.read(count, deadlineNanos)

    private fun pause() {
        try {
            Thread.sleep(POLL_MS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            throw InterruptedIOException("Discord IPC interrupted")
        }
    }

    override fun close() = pipe.close()

    private companion object {
        const val POLL_MS = 20L
    }
}

internal object DiscordIpcEndpoints {
    private const val SLOTS = 10
    private val unixSubdirectories = listOf(
        "", "app/com.discordapp.Discord/", "app/dev.vencord.Vesktop/", "snap.discord/", ".flatpak/com.discordapp.Discord/xdg-run/",
    )

    fun windowsPipes(): List<String> = (0 until SLOTS).map { """\\.\pipe\discord-ipc-$it""" }

    fun unixSockets(environment: Map<String, String>): List<Path> {
        val roots = listOf("XDG_RUNTIME_DIR", "TMPDIR", "TMP", "TEMP").mapNotNull { environment[it]?.takeIf(String::isNotBlank) }
            .plus("/tmp").distinct()
        return roots.flatMap { root ->
            unixSubdirectories.flatMap { sub -> (0 until SLOTS).map { Path.of(root, sub, "discord-ipc-$it") } }
        }
    }

    fun open(windows: Boolean, environment: Map<String, String>): IpcTransport? =
        if (windows) windowsPipes().firstNotNullOfOrNull(::openPipe)
        else unixSockets(environment).asSequence().filter(Files::exists).firstNotNullOfOrNull(::openSocket)

    private fun openPipe(path: String): IpcTransport? = try {
        WindowsPipeTransport(path)
    } catch (_: FileNotFoundException) {
        null
    }

    private fun openSocket(path: Path): IpcTransport? = try {
        UnixSocketTransport.connect(path)
    } catch (_: IOException) {
        null
    }
}

internal class DiscordRpcError(message: String) : Exception(message)

internal class DiscordIpcClient(private val transport: IpcTransport, private val timeoutNanos: Long) : Closeable {
    private val json = Json { ignoreUnknownKeys = true }

    fun handshake(applicationId: String) {
        val deadline = System.nanoTime() + timeoutNanos
        send(IpcFrame(IpcOpcode.HANDSHAKE, DiscordPresenceLogic.handshake(applicationId)), deadline)
        val ready = receive(deadline)
        if (ready.string("evt") != "READY") throw IOException("Discord handshake failed: ${ready.string("evt")}")
    }

    fun setActivity(pid: Long, activity: PresenceActivity?) {
        val deadline = System.nanoTime() + timeoutNanos
        val nonce = UUID.randomUUID().toString()
        send(IpcFrame(IpcOpcode.FRAME, DiscordPresenceLogic.setActivity(pid, activity, nonce)), deadline)
        while (true) {
            val response = receive(deadline)
            if (response.string("nonce") != nonce) continue
            if (response.string("evt") == "ERROR") {
                val data = response["data"] as? JsonObject
                throw DiscordRpcError(data?.string("message") ?: "Discord rejected the activity")
            }
            return
        }
    }

    private fun send(frame: IpcFrame, deadline: Long) = transport.write(IpcFrames.encode(frame), deadline)

    private fun receive(deadline: Long): JsonObject {
        while (true) {
            val (opcode, length) = IpcFrames.header(transport.read(IpcFrames.HEADER_SIZE, deadline))
            val payload = if (length == 0) "" else transport.read(length, deadline).toString(Charsets.UTF_8)
            when (opcode) {
                IpcOpcode.PING -> send(IpcFrame(IpcOpcode.PONG, payload), deadline)
                IpcOpcode.CLOSE -> throw IOException("Discord closed the connection: $payload")
                IpcOpcode.FRAME -> return parse(payload)
                IpcOpcode.HANDSHAKE, IpcOpcode.PONG -> Unit
            }
        }
    }

    private fun parse(payload: String): JsonObject = try {
        json.parseToJsonElement(payload).jsonObject
    } catch (error: IllegalArgumentException) {
        throw IOException("Bad Discord IPC payload", error)
    }

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    override fun close() = transport.close()
}
