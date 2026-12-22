package dev.gsm.util

import dev.gsm.core.audio.GsmAudio
import dev.gsm.features.general.LeaveConfirm
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import dev.gsm.ui.skija.UiTheme
import net.minecraft.network.chat.ClickEvent
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.HoverEvent
import net.minecraft.network.chat.MutableComponent
import net.minecraft.sounds.SoundEvent

object ClientFeedback {
    fun sendTitle(title: String, subtitle: String = "", fadeIn: Int = 5, stay: Int = 40, fadeOut: Int = 10) =
        sendTitle(Component.literal(title), Component.literal(subtitle), fadeIn, stay, fadeOut)

    fun sendTitle(
        title: String,
        subtitle: String = "",
        color: ChatFormatting,
        subtitleColor: ChatFormatting = ChatFormatting.GRAY,
        fadeIn: Int = 5,
        stay: Int = 40,
        fadeOut: Int = 10,
    ) = sendTitle(
        Component.literal(title).withStyle(color),
        if (subtitle.isEmpty()) Component.empty() else Component.literal(subtitle).withStyle(subtitleColor),
        fadeIn, stay, fadeOut,
    )

    fun sendTitle(
        title: Component,
        subtitle: Component = Component.empty(),
        fadeIn: Int = 5,
        stay: Int = 40,
        fadeOut: Int = 10,
        detail: Component? = null,
    ) = onClient {
        gui.hud.setTimes(fadeIn, stay, fadeOut)
        gui.hud.setSubtitle(subtitle)
        gui.hud.setTitle(title)
        TitleDetail.line = detail
    }

    fun sendActionbar(text: String) = onClient {
        gui.hud.setOverlayMessage(Component.literal(text), false)
    }

    const val CHAT_PREFIX = "[gsm] "

    private val hold = ChatHold<Component> { message -> Minecraft.getInstance().player?.sendSystemMessage(message) }

    internal fun chatLineArriving() = hold.lineArriving()

    internal fun chatLineReceived(plain: String) = hold.lineReceived(plain)

    internal fun tickHeldChat() = hold.tick()

    internal fun resetHeldChat() = hold.reset()

    fun sendClientMessage(text: String, names: Collection<String> = emptyList()) = onClient {
        hold.send(chatMessage(text, names))
    }

    fun sendClientError(text: String) = onClient {
        hold.send(chatError(text))
    }

    fun sendComponent(component: Component) = onClient {
        hold.send(component)
    }

    fun sendClickable(text: String, command: String) = onClient {
        hold.send(format(text, ChatMessageFormat.Tone.INFO, emptyList(), ClickEvent.RunCommand(command), command))
    }

    fun prefillChat(text: String, command: String) = onClient {
        hold.send(format(text, ChatMessageFormat.Tone.INFO, emptyList(), ClickEvent.SuggestCommand(command), command))
    }

    fun chatMessage(text: String, names: Collection<String> = emptyList()): MutableComponent =
        format(text, ChatMessageFormat.Tone.INFO, names, null, null)

    fun chatError(text: String): MutableComponent = format(text, ChatMessageFormat.Tone.ERROR, emptyList(), null, null)

    fun commandHelp(usage: String, description: String, prefill: String): MutableComponent {
        val body = Component.literal(usage).withStyle(ChatMessageFormat.Kind.COMMAND.color)
        if (description.isNotEmpty()) {
            body.append(Component.literal(" $description").withStyle(ChatMessageFormat.Kind.TEXT.color))
        }
        body.withStyle { style ->
            style.withClickEvent(ClickEvent.SuggestCommand(prefill))
                .withHoverEvent(HoverEvent.ShowText(Component.literal("click to type $prefill")))
        }
        return chatPrefix().append(body)
    }

    private fun format(
        text: String,
        tone: ChatMessageFormat.Tone,
        names: Collection<String>,
        click: ClickEvent?,
        hover: String?,
    ): MutableComponent {
        val body = Component.empty()
        for (span in ChatMessageFormat.spans(text, tone, names)) {
            body.append(Component.literal(span.text).withStyle(span.kind.color))
        }
        if (click != null) {
            body.withStyle { style ->
                val clickable = style.withClickEvent(click)
                if (hover == null) clickable else clickable.withHoverEvent(HoverEvent.ShowText(Component.literal(hover)))
            }
        }
        return chatPrefix().append(body)
    }

    private fun chatPrefix(): MutableComponent =
        Component.literal("[").withStyle(ChatFormatting.GRAY)
            .append(Component.literal("gsm").withColor(UiTheme.accent and 0xFFFFFF))
            .append(Component.literal("] ").withStyle(ChatFormatting.GRAY))

    fun sendPartyChat(message: String) {
        val plain = stripFormatting(message).trim()
        if (plain.any(Char::isISOControl) || message.any(::isLineBreak)) return
        val clean = sanitizeOutgoing(message)
        if (clean.isNotEmpty()) sendServerCommand("pc $clean")
    }

    fun sanitizeOutgoing(message: String, maxLen: Int = 252): String {
        val clean = stripFormatting(message).filterNot { it == '§' || it.isISOControl() || isLineBreak(it) }.trim()
        val end = maxLen.coerceIn(0, clean.length)
        if (end == clean.length) return clean
        val safeEnd = if (end > 0 && clean[end - 1].isHighSurrogate() && clean[end].isLowSurrogate()) end - 1 else end
        return clean.substring(0, safeEnd)
    }

    fun sendServerCommand(command: String) {
        if (command.any(::isLineBreak)) return
        val clean = sanitizeOutgoing(command, Int.MAX_VALUE).trimStart { it == '/' || it.isWhitespace() }
        if (clean.isEmpty() || clean.length > MAX_COMMAND_LENGTH) return
        onClient { if (!LeaveConfirm.blocks(clean, nowMs())) connection?.sendCommand(clean) }
    }

    fun formatCoords(x: Int, y: Int, z: Int, label: String? = null): String {
        val coords = "x: $x, y: $y, z: $z"
        val suffix = label?.trim().orEmpty()
        return if (suffix.isEmpty()) coords else "$coords $suffix"
    }

    fun playSound(sound: SoundEvent, volume: Float = 0.8f, pitch: Float = 1.2f) =
        GsmAudio.playUi(sound, volume, pitch)

    private fun onClient(action: Minecraft.() -> Unit) {
        val client = Minecraft.getInstance()
        client.execute { client.action() }
    }

    private fun isLineBreak(char: Char): Boolean = char in "\r\n\u000B\u000C\u0085\u2028\u2029"

    private const val MAX_COMMAND_LENGTH = 255
}
