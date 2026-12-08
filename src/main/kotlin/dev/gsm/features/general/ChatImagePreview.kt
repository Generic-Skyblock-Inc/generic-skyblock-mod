package dev.gsm.features.general

import com.mojang.blaze3d.platform.NativeImage
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.features.general.ChatImagePreviewLogic.PreviewSize
import dev.gsm.ui.skija.SkijaNatives
import io.github.humbleui.skija.Bitmap
import io.github.humbleui.skija.ColorAlphaType
import io.github.humbleui.skija.ColorType
import io.github.humbleui.skija.Image
import io.github.humbleui.skija.ImageInfo
import io.github.humbleui.skija.SamplingMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeout
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.ActiveTextCollector
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.ChatComponent
import net.minecraft.client.gui.screens.ChatScreen
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.client.renderer.texture.DynamicTexture
import net.minecraft.network.chat.ClickEvent
import net.minecraft.resources.Identifier
import org.slf4j.LoggerFactory
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Duration

@GsmFeature
internal object ChatImagePreview : Feature(
    "chat_image_preview", "Chat Image Preview", "hover an image link in chat to see it", Category.CHAT,
) {
    private val hostsSetting = text("hosts", "Allowed Hosts", ChatImagePreviewLogic.DEFAULT_HOSTS)
        .describedAs("comma separated, only these get fetched")
    private const val HOVER_DELAY_NANOS = 400_000_000L
    private const val MAX_IN_FLIGHT = 2
    private const val MAX_CACHED = 16
    private const val MAX_TEXTURE_SIDE = 512
    private const val MAX_SOURCE_SIDE = 8192
    private const val MAX_SOURCE_PIXELS = 4096L * 4096L
    private const val READ_CHUNK = 16 * 1024
    private const val CURSOR_GAP = 8
    private const val EDGE = 2
    private const val FRAME = 2
    private const val FRAME_COLOR = 0xC0101010.toInt()
    private const val SCREEN_SHARE = 0.4
    private val connectTimeout = Duration.ofSeconds(5)
    private val requestTimeout = Duration.ofSeconds(10)
    private const val FETCH_DEADLINE_MILLIS = 15_000L

    private class DecodedImage(val width: Int, val height: Int, val premultipliedRgba: ByteArray)

    private sealed interface Preview {
        class Loading(val job: Job) : Preview
        data object Failed : Preview
        class Ready(val texture: Identifier, val width: Int, val height: Int) : Preview
    }

    private class UnusableImage(message: String) : IOException(message)

    private val logger = LoggerFactory.getLogger(ChatImagePreview::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client = lazy {
        HttpClient.newBuilder().connectTimeout(connectTimeout).followRedirects(HttpClient.Redirect.NEVER).build()
    }
    private val cache = object : LinkedHashMap<String, Preview>(MAX_CACHED, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Preview>): Boolean {
            if (size <= MAX_CACHED) return false
            discard(eldest.value)
            return true
        }
    }
    private var hostsText: String? = null
    private var hosts = emptySet<String>()
    private var hovered: URI? = null
    private var hoverStart = 0L
    private var textureCount = 0
    private var generation = 0

    init {
        ScreenEvents.AFTER_INIT.register { minecraft, screen, _, _ ->
            if (screen !is ChatScreen) return@register
            ScreenEvents.afterExtract(screen).register { _, graphics, mouseX, mouseY, _ ->
                if (enabled) render(minecraft, graphics, mouseX, mouseY)
            }
        }
    }

    override fun onDisable() {
        generation++
        cache.values.forEach(::discard)
        cache.clear()
        hovered = null
    }

    private fun allowedHosts(): Set<String> {
        val text = hostsSetting.value
        if (text != hostsText) {
            hostsText = text
            hosts = ChatImagePreviewLogic.parseHosts(text)
        }
        return hosts
    }

    private fun render(minecraft: Minecraft, graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        val uri = hoveredLink(minecraft, mouseX, mouseY)?.let { ChatImagePreviewLogic.imageUri(it, allowedHosts()) }
        val now = System.nanoTime()
        if (uri != hovered) {
            hovered = uri
            hoverStart = now
        }
        if (uri == null) return
        when (val preview = cache[uri.toString()]) {
            is Preview.Ready -> draw(graphics, preview, mouseX, mouseY)
            null -> if (now - hoverStart >= HOVER_DELAY_NANOS) startFetch(minecraft, uri)
            else -> Unit
        }
    }

    private fun hoveredLink(minecraft: Minecraft, mouseX: Int, mouseY: Int): String? {
        val finder = ActiveTextCollector.ClickableStyleFinder(minecraft.font, mouseX, mouseY)
        val hud = minecraft.gui.hud
        hud.chat.captureClickableText(finder, minecraft.window.guiScaledHeight, hud.guiTicks, ChatComponent.DisplayMode.FOREGROUND)
        val click = finder.result()?.clickEvent as? ClickEvent.OpenUrl ?: return null
        return click.uri().toString()
    }

    private fun draw(graphics: GuiGraphicsExtractor, preview: Preview.Ready, mouseX: Int, mouseY: Int) {
        val maxWidth = (graphics.guiWidth() * SCREEN_SHARE).toInt().coerceAtLeast(1)
        val maxHeight = (graphics.guiHeight() * SCREEN_SHARE).toInt().coerceAtLeast(1)
        val size = ChatImagePreviewLogic.fit(preview.width, preview.height, maxWidth, maxHeight)
        val x = (mouseX + CURSOR_GAP).coerceIn(EDGE, (graphics.guiWidth() - size.width - EDGE).coerceAtLeast(EDGE))
        val above = mouseY - CURSOR_GAP - size.height
        val y = if (above >= EDGE) above else mouseY + CURSOR_GAP * 2
        graphics.nextStratum()
        graphics.fill(x - FRAME, y - FRAME, x + size.width + FRAME, y + size.height + FRAME, FRAME_COLOR)
        graphics.blit(
            RenderPipelines.GUI_TEXTURED_PREMULTIPLIED_ALPHA, preview.texture, x, y, 0f, 0f,
            size.width, size.height, preview.width, preview.height, preview.width, preview.height,
        )
    }

    private fun startFetch(minecraft: Minecraft, uri: URI) {
        if (!SkijaNatives.isReady) return
        if (cache.values.count { it is Preview.Loading } >= MAX_IN_FLIGHT) return
        val key = uri.toString()
        val hostsAtRequest = allowedHosts()
        val fetchGeneration = generation
        val job = scope.launch {
            val decoded = try {
                withTimeout(FETCH_DEADLINE_MILLIS) { runInterruptible { decode(download(uri, hostsAtRequest)) } }
            } catch (failure: IOException) {
                logger.debug("no image preview for {}: {}", key, failure.message)
                null
            } catch (failure: RuntimeException) {
                logger.debug("no image preview for {}: {}", key, failure.toString())
                null
            }
            minecraft.execute { finishFetch(key, fetchGeneration, decoded) }
        }
        cache[key] = Preview.Loading(job)
    }

    private fun finishFetch(key: String, fetchGeneration: Int, decoded: DecodedImage?) {
        if (fetchGeneration != generation || cache[key] !is Preview.Loading) return
        cache[key] = decoded?.let(::upload) ?: Preview.Failed
    }

    private fun download(start: URI, hosts: Set<String>): ByteArray {
        var uri = start
        repeat(ChatImagePreviewLogic.MAX_REDIRECTS + 1) {
            if (!ChatImagePreviewLogic.isFetchAllowed(uri, hosts)) throw UnusableImage("host not allowed")
            val request = HttpRequest.newBuilder(uri).timeout(requestTimeout).header("Accept", "image/*").GET().build()
            val response = client.value.send(request, HttpResponse.BodyHandlers.ofInputStream())
            response.body().use { body ->
                when (response.statusCode()) {
                    in 300..399 -> {
                        uri = ChatImagePreviewLogic.redirectTarget(uri, response.headers().firstValue("Location").orElse(null), hosts)
                            ?: throw UnusableImage("redirect not allowed")
                    }
                    in 200..299 -> return readImageBody(response, body)
                    else -> throw UnusableImage("status ${response.statusCode()}")
                }
            }
        }
        throw UnusableImage("too many redirects")
    }

    private fun readImageBody(response: HttpResponse<InputStream>, body: InputStream): ByteArray {
        if (!ChatImagePreviewLogic.isImageContentType(response.headers().firstValue("Content-Type").orElse(null))) {
            throw UnusableImage("not an image")
        }
        val declared = response.headers().firstValueAsLong("Content-Length")
        if (declared.isPresent && !ChatImagePreviewLogic.fits(declared.asLong)) throw UnusableImage("too big")
        val out = ByteArrayOutputStream()
        val chunk = ByteArray(READ_CHUNK)
        while (true) {
            val read = body.read(chunk)
            if (read < 0) return out.toByteArray()
            out.write(chunk, 0, read)
            if (!ChatImagePreviewLogic.fits(out.size().toLong())) throw UnusableImage("too big")
        }
    }

    private fun decode(bytes: ByteArray): DecodedImage = Image.makeDeferredFromEncodedBytes(bytes).use { image ->
        val width = image.imageInfo.width
        val height = image.imageInfo.height
        if (width !in 1..MAX_SOURCE_SIDE || height !in 1..MAX_SOURCE_SIDE || width.toLong() * height > MAX_SOURCE_PIXELS) {
            throw UnusableImage("bad dimensions ${width}x$height")
        }
        val size: PreviewSize = ChatImagePreviewLogic.fit(width, height, MAX_TEXTURE_SIDE, MAX_TEXTURE_SIDE)
        val info = ImageInfo(size.width, size.height, ColorType.RGBA_8888, ColorAlphaType.PREMUL)
        val scaled = image.makeScaled(info, SamplingMode.LINEAR) ?: throw UnusableImage("decode failed")
        scaled.use {
            Bitmap().use { bitmap ->
                if (!bitmap.allocPixels(info) || !scaled.readPixels(bitmap, 0, 0)) throw UnusableImage("decode failed")
                val pixels = bitmap.readPixels() ?: throw UnusableImage("decode failed")
                DecodedImage(size.width, size.height, pixels)
            }
        }
    }

    private fun upload(decoded: DecodedImage): Preview.Ready {
        val image = NativeImage(decoded.width, decoded.height, false)
        val pixels = ByteBuffer.wrap(decoded.premultipliedRgba).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer()
        for (y in 0 until decoded.height) for (x in 0 until decoded.width) {
            image.setPixelABGR(x, y, pixels.get(y * decoded.width + x))
        }
        val id = Identifier.fromNamespaceAndPath("gsm", "chat_image_preview/${textureCount++}")
        Minecraft.getInstance().textureManager.register(id, DynamicTexture({ id.toString() }, image))
        return Preview.Ready(id, decoded.width, decoded.height)
    }

    internal fun close() {
        scope.cancel()
        if (client.isInitialized()) client.value.shutdownNow()
        cache.values.toList().forEach(::discard)
        cache.clear()
    }

    private fun discard(preview: Preview) {
        when (preview) {
            is Preview.Loading -> preview.job.cancel()
            is Preview.Ready -> Minecraft.getInstance().textureManager.release(preview.texture)
            Preview.Failed -> Unit
        }
    }
}
