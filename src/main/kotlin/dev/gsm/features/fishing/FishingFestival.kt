package dev.gsm.features.fishing

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.ClientFeedback
import dev.gsm.util.formatInteger
import dev.gsm.util.nowMs
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.sounds.SoundEvents

@GsmFeature
internal object FishingFestival : Feature(
    "fishing_festival", "Fishing Festival", "shark counts during a fishing festival", Category.FISHING,
) {
    private val summary = toggle("festival_summary", "Summary When It Ends", true)
    private val showHud = toggle("show_hud", "Festival HUD", true)
    private val hud = hud("festival_hud", "Festival Sharks", HudBounds(x = 0f, y = 28f, anchor = HudAnchor.TOP_CENTER),
        listOf("sharks: 500 (50 100 150 200)"), toggle = showHud)

    private val sharks = FestivalSharks()
    private var fishedAt: Long? = null

    init {
        listen<ClientTickEvent>(GsmMod.events) { tick(it.client) }
        listen<FishingCatch>(GsmMod.events) { catch -> sharks.caught(catch.creature, catch.quantity, catch.time) }
        listen<ChatMessageEvent>(GsmMod.events) { event -> if (!event.actionbar) chat(event.plain) }
        GsmMod.events.subscribe<WorldChangeEvent> { fishedAt = null }
        GsmMod.events.subscribe<ServerDisconnectEvent> { resetSession() }
        HudManager.registerLineHud(this, hud, preview = ::previewLines, lines = ::lines)
    }

    override fun onDisable() = resetSession()

    private fun tick(client: Minecraft) {
        val player = client.player ?: return
        if (OwnBobber.inLiquid(player.fishing?.takeIf { it.isAlive })) fishedAt = nowMs()
    }

    private fun chat(plain: String) {
        if (!FestivalSharks.ended(plain)) return
        sharks.expire(nowMs())
        val total = sharks.total
        if (total > 0 && summary.value) {
            ClientFeedback.sendTitle("Festival ended", "$total sharks", ChatFormatting.AQUA)
            ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP)
            ClientFeedback.sendClientMessage("you caught $total sharks this festival (${breakdown()})")
        }
        FishingPersonalBests.festivalEnded(total, sharks.count(FestivalSharks.GREAT_WHITE))
        sharks.reset()
    }

    private fun lines(): List<HudLine> {
        if (!showHud.value || !GsmMod.skyBlock.inSkyBlock || !fishedRecently(nowMs())) return emptyList()
        sharks.expire(nowMs())
        val total = sharks.total
        if (total == 0) return emptyList()
        return listOf(sharksLine(total, FestivalSharks.SHARKS.map(sharks::count)))
    }

    private fun previewLines(): List<HudLine> = listOf(sharksLine(500, listOf(50, 100, 150, 200)))

    private fun sharksLine(total: Int, counts: List<Int>): HudLine {
        val breakdown = FestivalSharks.SHARKS.zip(counts).flatMapIndexed { index, (shark, count) ->
            listOfNotNull(HudSpan(" ", HudText.LABEL).takeIf { index > 0 }, HudSpan(formatInteger(count), sharkColor(shark)))
        }
        return HudLine(
            HudText.line("sharks", formatInteger(total), HudText.AQUA).spans +
                HudSpan(" (", HudText.MUTED) + breakdown + HudSpan(")", HudText.MUTED),
        )
    }

    private fun sharkColor(shark: String): Int = when (shark) {
        FestivalSharks.GREAT_WHITE -> LEGENDARY_COLOR
        TIGER_SHARK -> EPIC_COLOR
        BLUE_SHARK -> RARE_COLOR
        else -> UNCOMMON_COLOR
    }

    private fun breakdown(): String = FestivalSharks.SHARKS.joinToString(" ") { formatInteger(sharks.count(it)) }

    private fun fishedRecently(now: Long): Boolean = fishedAt?.let { now - it <= VISIBLE_AFTER_FISHING_MS } == true

    private fun resetSession() {
        fishedAt = null
        sharks.reset()
    }

    private const val VISIBLE_AFTER_FISHING_MS = 300_000L
    private const val TIGER_SHARK = "Tiger Shark"
    private const val BLUE_SHARK = "Blue Shark"
    private const val LEGENDARY_COLOR = 0xFFFFAA00.toInt()
    private const val EPIC_COLOR = 0xFFAA00AA.toInt()
    private const val RARE_COLOR = 0xFF5555FF.toInt()
    private const val UNCOMMON_COLOR = 0xFF55FF55.toInt()
}
