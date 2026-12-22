package dev.gsm.features.chat

import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.ChatComponent
import net.minecraft.client.gui.screens.ChatScreen
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor

internal object ChatScroll {
    private const val PEEK_SCROLL_LINES = 7
    private const val NANOS_PER_SECOND = 1_000_000_000.0
    private const val MAX_FRAME_SECONDS = 0.1

    private val smooth = SmoothScroll()
    private var lastFrameNanos = 0L
    private var peekScrolled = false

    @JvmStatic
    fun consumePeekScroll(vertical: Double): Boolean {
        if (vertical == 0.0 || !ChatTools.peekScroll.value || !ChatTools.peeking()) return false
        val client = Minecraft.getInstance()
        val lines = if (client.hasShiftDown()) 1 else PEEK_SCROLL_LINES
        client.gui.hud.chat.scrollChat(if (vertical > 0) lines else -lines)
        peekScrolled = true
        return true
    }

    fun tick(client: Minecraft) {
        if (peekScrolled && !ChatTools.peeking()) endPeekScroll(client)
    }

    fun endPeekScroll(client: Minecraft) {
        if (!peekScrolled) return
        peekScrolled = false
        if (client.gui.screen() !is ChatScreen) client.gui.hud.chat.resetChatScroll()
    }

    @JvmStatic
    fun beginFrame(graphics: GuiGraphicsExtractor, chat: ChatComponent, scrollPos: Int, foreground: Boolean): Boolean {
        val now = System.nanoTime()
        val elapsedSeconds = if (lastFrameNanos == 0L) 0.0 else (now - lastFrameNanos) / NANOS_PER_SECOND
        lastFrameNanos = now
        if (ChatTools.enabled && ChatTools.smoothScroll.value && foreground) {
            smooth.update(scrollPos, elapsedSeconds.coerceIn(0.0, MAX_FRAME_SECONDS))
        } else {
            smooth.snap(scrollPos)
        }
        if (smooth.fraction == 0.0) return false
        val options = Minecraft.getInstance().options
        val scale = options.chatScale().get()
        val chatBottom = floor((graphics.guiHeight() - ChatLineLocator.BOTTOM_MARGIN) / scale)
        val chatTop = chatBottom - chat.linesPerPage * ChatLineLocator.entryHeight(options.chatLineSpacing().get())
        graphics.enableScissor(0, floor(chatTop * scale).toInt(), graphics.guiWidth(), ceil(chatBottom * scale).toInt())
        return true
    }

    @JvmStatic
    fun renderedLine(scrollPos: Int): Int = if (smooth.fraction == 0.0) scrollPos else smooth.line

    @JvmStatic
    fun extraLines(): Int = if (smooth.fraction == 0.0) 0 else 1

    @JvmStatic
    fun offset(): Float =
        (smooth.fraction * ChatLineLocator.entryHeight(Minecraft.getInstance().options.chatLineSpacing().get())).toFloat()

    @JvmStatic
    fun onChatShifted(lines: Int) = smooth.shift(lines)

    fun fraction(): Double = smooth.fraction
}

internal class SmoothScroll(private val speed: Double = DEFAULT_SPEED) {
    var position = 0.0
        private set

    val line: Int get() = floor(position).toInt()
    val fraction: Double get() = position - line

    fun update(target: Int, elapsedSeconds: Double) {
        val distance = target - position
        position = if (abs(distance) < SNAP_DISTANCE) target.toDouble() else position + distance * (1.0 - exp(-speed * elapsedSeconds))
    }

    fun snap(target: Int) {
        position = target.toDouble()
    }

    fun shift(lines: Int) {
        position += lines
    }

    private companion object {
        const val DEFAULT_SPEED = 16.0
        const val SNAP_DISTANCE = 0.02
    }
}
