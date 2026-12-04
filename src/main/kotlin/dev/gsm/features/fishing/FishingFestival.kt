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
import dev.gsm.ui.hud.HudManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.sounds.SoundEvents
import java.text.NumberFormat
import java.util.Locale

@GsmFeature
internal object FishingFestival : Feature(
    "fishing_festival", "Fishing Festival", "shark counts during a fishing festival", Category.FISHING,
) {
    private val summary = toggle("festival_summary", "Summary When It Ends", true)
    private val hud = hud("festival_hud", "Festival Sharks", HudBounds(x = 0f, y = 28f, anchor = HudAnchor.TOP_CENTER),
        listOf("sharks: 500 (50 100 150 200)"))

    private val numbers = NumberFormat.getIntegerInstance(Locale.US)
    private val sharks = FestivalSharks()
    private var fishedAt: Long? = null

    init {
        listen<ClientTickEvent>(GsmMod.events) { tick(it.client) }
        listen<FishingCatch>(GsmMod.events) { catch -> sharks.caught(catch.creature, catch.quantity, catch.time) }
        listen<ChatMessageEvent>(GsmMod.events) { event -> if (!event.actionbar) chat(event.plain) }
        GsmMod.events.subscribe<WorldChangeEvent> { fishedAt = null }
        GsmMod.events.subscribe<ServerDisconnectEvent> { resetSession() }
        HudManager.registerTextHud(this, hud, ::lines)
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
            ClientFeedback.sendTitle("festival ended", "$total sharks")
            ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP)
            ClientFeedback.sendClientMessage("you caught $total sharks this festival (${breakdown()})")
        }
        FishingPersonalBests.festivalEnded(total, sharks.count(FestivalSharks.GREAT_WHITE))
        sharks.reset()
    }

    private fun lines(): List<String> {
        if (!GsmMod.skyBlock.inSkyBlock || !fishedRecently(nowMs())) return emptyList()
        sharks.expire(nowMs())
        val total = sharks.total
        if (total == 0) return emptyList()
        return listOf("sharks: ${numbers.format(total)} (${breakdown()})")
    }

    private fun breakdown(): String = FestivalSharks.SHARKS.joinToString(" ") { numbers.format(sharks.count(it)) }

    private fun fishedRecently(now: Long): Boolean = fishedAt?.let { now - it <= VISIBLE_AFTER_FISHING_MS } == true

    private fun resetSession() {
        fishedAt = null
        sharks.reset()
    }

    private const val VISIBLE_AFTER_FISHING_MS = 300_000L
}
