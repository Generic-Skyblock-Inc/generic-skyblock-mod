package dev.gsm.features.hud

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudText
import dev.gsm.util.nowMs
import dev.gsm.util.stripFormatting
import net.minecraft.client.Minecraft

@GsmFeature
internal object ServerCooldowns : Feature(
    "server_cooldowns", "Server Cooldowns", "queue and kick cooldown timers", Category.HUD,
) {
    private val display = hud("hud", "Server Cooldowns", HudBounds(x = 0f, y = 76f, anchor = HudAnchor.TOP_CENTER),
        listOf("queue cooldown: 24s", "kick cooldown: 48s"))
    private val timers = ServerCooldownTimers()

    init {
        GsmMod.events.subscribe<ChatMessageEvent>(enabledCheck = { enabled }) { event ->
            if (event.actionbar) return@subscribe
            val name = Minecraft.getInstance().user.name
            ServerCooldownParser.cooldownFor(event.plain, name)?.let { timers.start(it, nowMs()) }
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> { timers.reset() }
        HudManager.registerLineHud(this, display, preview = ::previewLines) {
            timers.active(nowMs()).map { (cooldown, remaining) -> cooldownLine(cooldown.label, (remaining + 999) / 1000) }
        }
    }

    private fun previewLines(): List<HudLine> =
        listOf(cooldownLine(ServerCooldown.QUEUE.label, 24), cooldownLine(ServerCooldown.KICK.label, 48))

    private fun cooldownLine(label: String, seconds: Long): HudLine = HudText.line(label, "${seconds}s", HudText.WARN)

    override fun onDisable() = timers.reset()
}

internal enum class ServerCooldown(val label: String, val durationMs: Long) {
    QUEUE("queue cooldown", 30_000),
    KICK("kick cooldown", 60_000),
}

internal object ServerCooldownParser {
    private val kickMessage =
        Regex("""You were kicked while joining that server!|An? (?:kick|exception) occurred in your connection, so you were put in the SkyBlock [lL]obby!""")

    fun cooldownFor(message: String, playerName: String): ServerCooldown? {
        val lines = stripFormatting(message).lines().map(String::trim)
        if (lines.any(kickMessage::matches)) return ServerCooldown.KICK
        if (playerName.isEmpty()) return null
        val queued = Regex("""^(?:\[[^\]]+] )?${Regex.escape(playerName)} (?:entered|queued for) .+!$""")
        return if (lines.any(queued::matches)) ServerCooldown.QUEUE else null
    }
}

internal class ServerCooldownTimers {
    private val endsAt = mutableMapOf<ServerCooldown, Long>()

    fun start(cooldown: ServerCooldown, now: Long) {
        endsAt[cooldown] = now + cooldown.durationMs
    }

    fun active(now: Long): List<Pair<ServerCooldown, Long>> {
        endsAt.entries.removeIf { it.value <= now }
        return endsAt.entries.sortedBy { it.value }.map { it.key to it.value - now }
    }

    fun reset() = endsAt.clear()
}
