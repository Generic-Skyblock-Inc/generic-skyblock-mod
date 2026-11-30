package dev.gsm.core.audio

import net.minecraft.client.Minecraft
import net.minecraft.client.resources.sounds.SimpleSoundInstance
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundSource
import org.lwjgl.openal.AL
import org.lwjgl.openal.AL10
import org.lwjgl.openal.ALC
import org.lwjgl.openal.ALC10
import org.lwjgl.openal.EXTThreadLocalContext
import org.lwjgl.stb.STBVorbis
import org.lwjgl.system.MemoryStack
import org.lwjgl.system.MemoryUtil
import org.lwjgl.system.libc.LibCStdlib
import org.slf4j.LoggerFactory
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.IntBuffer
import java.nio.ShortBuffer
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors

object GsmAudio {
    private const val MAX_BUFFERS = 64
    private const val MAX_SOURCES = 16
    private val logger = LoggerFactory.getLogger(GsmAudio::class.java)
    private val worker = Executors.newSingleThreadExecutor { task ->
        Thread(task, "GSM Audio").apply { isDaemon = true }
    }
    private val buffers = LinkedHashMap<String, Int>(MAX_BUFFERS, 0.75f, true)
    private val sources = ArrayDeque<Int>()

    @Volatile
    private var closed = false
    private var device = 0L
    private var context = 0L
    private var initFailed = false

    fun playUi(sound: SoundEvent, volume: Float = 0.8f, pitch: Float = 1.2f) {
        val client = Minecraft.getInstance()
        client.execute {
            if (!closed) client.soundManager.play(SimpleSoundInstance.forUI(sound, pitch, volume))
        }
    }

    fun playFile(file: Path, volume: Float = 1f, category: SoundSource = SoundSource.UI) {
        enqueue(volume, category) { gain ->
            val path = file.toAbsolutePath()
            val attributes = Files.readAttributes(path, BasicFileAttributes::class.java)
            if (attributes.isRegularFile) {
                playCached("file:$path:${attributes.lastModifiedTime()}:${attributes.size()}", gain) {
                    Files.readAllBytes(path)
                }
            }
        }
    }

    fun playResource(path: String, volume: Float = 1f, category: SoundSource = SoundSource.UI) {
        enqueue(volume, category) { gain ->
            playCached("resource:$path", gain) {
                GsmAudio::class.java.getResourceAsStream(path)?.use { it.readAllBytes() }
            }
        }
    }

    private fun enqueue(volume: Float, category: SoundSource, play: (Float) -> Unit) {
        if (closed || !volume.isFinite() || volume <= 0f) return
        val client = Minecraft.getInstance()
        client.execute {
            val gain = volume * client.options.getFinalSoundSourceVolume(category)
            if (gain <= 0f) return@execute
            synchronized(worker) {
                if (!closed) worker.execute {
                    if (!closed && !initFailed) {
                        runCatching { play(gain) }.onFailure { logger.warn("Could not play GSM audio", it) }
                    }
                }
            }
        }
    }

    private fun playCached(key: String, gain: Float, read: () -> ByteArray?) {
        if (!ensureContext()) return
        val buffer = buffers[key] ?: run {
            val bytes = read() ?: return
            val uploaded = when {
                bytes.size < 4 -> null
                String(bytes, 0, 4, Charsets.US_ASCII) == "OggS" -> uploadOgg(bytes)
                else -> parsePcmWav(bytes)?.let { wav ->
                    val samples = MemoryUtil.memAllocShort(wav.samples.remaining())
                    try {
                        samples.put(wav.samples).flip()
                        upload(samples, wav.channels, wav.sampleRate)
                    } finally {
                        MemoryUtil.memFree(samples)
                    }
                }
            } ?: run {
                logger.debug("Unsupported or invalid GSM audio: {}", key)
                return
            }
            buffers[key] = uploaded
            uploaded
        }

        val source = acquireSource()
        AL10.alSourcei(source, AL10.AL_BUFFER, buffer)
        AL10.alSourcef(source, AL10.AL_GAIN, gain)
        AL10.alSourcePlay(source)
        checkAl("play a sound")
    }

    private fun uploadOgg(bytes: ByteArray): Int? {
        val input = MemoryUtil.memAlloc(bytes.size)
        try {
            input.put(bytes).flip()
            MemoryStack.stackPush().use { stack ->
                val channels = stack.mallocInt(1)
                val sampleRate = stack.mallocInt(1)
                val samples = STBVorbis.stb_vorbis_decode_memory(input, channels, sampleRate) ?: return null
                try {
                    return upload(samples, channels[0], sampleRate[0])
                } finally {
                    LibCStdlib.nfree(MemoryUtil.memAddress0(samples))
                }
            }
        } finally {
            MemoryUtil.memFree(input)
        }
    }

    private fun upload(samples: ShortBuffer, channels: Int, sampleRate: Int): Int? {
        if (channels !in 1..2 || sampleRate <= 0 || !samples.hasRemaining()) return null
        if (buffers.size == MAX_BUFFERS) {
            val oldestIdle = buffers.entries.first { (_, buffer) ->
                sources.none {
                    AL10.alGetSourcei(it, AL10.AL_BUFFER) == buffer &&
                        AL10.alGetSourcei(it, AL10.AL_SOURCE_STATE) == AL10.AL_PLAYING
                }
            }
            for (source in sources) {
                if (AL10.alGetSourcei(source, AL10.AL_BUFFER) == oldestIdle.value) {
                    AL10.alSourcei(source, AL10.AL_BUFFER, 0)
                }
            }
            AL10.alDeleteBuffers(oldestIdle.value)
            checkAl("evict a sound buffer")
            buffers.remove(oldestIdle.key)
        }

        val buffer = AL10.alGenBuffers()
        checkAl("allocate a sound buffer")
        val format = if (channels == 1) AL10.AL_FORMAT_MONO16 else AL10.AL_FORMAT_STEREO16
        try {
            AL10.alBufferData(buffer, format, samples, sampleRate)
            checkAl("upload a sound buffer")
        } catch (error: Exception) {
            AL10.alDeleteBuffers(buffer)
            throw error
        }
        return buffer
    }

    private fun acquireSource(): Int {
        val idle = sources.firstOrNull { AL10.alGetSourcei(it, AL10.AL_SOURCE_STATE) != AL10.AL_PLAYING }
        if (idle == null && sources.size < MAX_SOURCES) {
            val source = AL10.alGenSources()
            checkAl("allocate a sound source")
            sources.addLast(source)
            AL10.alSourcei(source, AL10.AL_SOURCE_RELATIVE, AL10.AL_TRUE)
            AL10.alSourcef(source, AL10.AL_ROLLOFF_FACTOR, 0f)
            return source
        }

        val source = idle ?: sources.first()
        AL10.alSourceStop(source)
        sources.remove(source)
        sources.addLast(source)
        return source
    }

    private fun checkAl(action: String) {
        val error = AL10.alGetError()
        check(error == AL10.AL_NO_ERROR) { "OpenAL could not $action (error $error)" }
    }

    private fun ensureContext(): Boolean {
        if (context != 0L) return true
        return runCatching {
            device = ALC10.alcOpenDevice(null as ByteBuffer?)
            check(device != 0L) { "Could not open the default OpenAL device" }
            val capabilities = ALC.createCapabilities(device)
            check(capabilities.ALC_EXT_thread_local_context) { "Thread-local OpenAL contexts are unavailable" }
            context = ALC10.alcCreateContext(device, null as IntBuffer?)
            check(context != 0L && EXTThreadLocalContext.alcSetThreadContext(context)) {
                "Could not bind the GSM OpenAL context"
            }
            AL.createCapabilities(capabilities)
        }.onFailure {
            initFailed = true
            logger.warn("Could not initialize GSM audio", it)
            runCatching(::destroyContext).onFailure { error -> logger.warn("Could not release GSM audio", error) }
        }.isSuccess
    }

    internal fun close() {
        val cleanup = synchronized(worker) {
            if (closed) return
            closed = true
            val task = CompletableFuture.runAsync({
                runCatching(::destroyContext).onFailure { logger.warn("Could not release GSM audio", it) }
            }, worker)
            worker.shutdown()
            task
        }
        cleanup.join()
    }

    private fun destroyContext() {
        try {
            if (context != 0L) {
                try {
                    sources.forEach(AL10::alDeleteSources)
                    buffers.values.forEach(AL10::alDeleteBuffers)
                } finally {
                    if (EXTThreadLocalContext.alcGetThreadContext() == context) {
                        EXTThreadLocalContext.alcSetThreadContext(0L)
                    }
                    AL.setCurrentThread(null)
                    ALC10.alcDestroyContext(context)
                    context = 0L
                }
            }
        } finally {
            if (device != 0L) {
                ALC10.alcCloseDevice(device)
                ALC.setCapabilities(null)
                device = 0L
            }
            sources.clear()
            buffers.clear()
        }
    }
}

internal data class PcmWav(val samples: ShortBuffer, val channels: Int, val sampleRate: Int)

internal fun parsePcmWav(bytes: ByteArray): PcmWav? {
    if (bytes.size < 12 ||
        String(bytes, 0, 4, Charsets.US_ASCII) != "RIFF" ||
        String(bytes, 8, 4, Charsets.US_ASCII) != "WAVE"
    ) return null

    val data = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    val riffSize = data.getInt(4)
    if (riffSize !in 4..(bytes.size - 8)) return null
    val end = 8 + riffSize

    var offset = 12
    var channels = 0
    var sampleRate = 0
    while (offset <= end - 8) {
        val tag = String(bytes, offset, 4, Charsets.US_ASCII)
        val size = data.getInt(offset + 4)
        offset += 8
        if (size < 0 || size > end - offset - (size and 1)) return null

        when (tag) {
            "fmt " -> {
                if (size < 16 || data.getShort(offset).toInt() != 1 || data.getShort(offset + 14).toInt() != 16) {
                    return null
                }
                channels = data.getShort(offset + 2).toInt()
                sampleRate = data.getInt(offset + 4)
                if (channels !in 1..2 || sampleRate <= 0 || data.getShort(offset + 12).toInt() != channels * 2) {
                    return null
                }
            }
            "data" -> {
                if (channels == 0 || size == 0 || size % (channels * 2) != 0) return null
                data.limit(offset + size).position(offset)
                return PcmWav(data.asShortBuffer(), channels, sampleRate)
            }
        }
        offset += size + (size and 1)
    }
    return null
}
