package dev.gsm.features.dungeons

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
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.ui.hud.HudContent
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.formatDuration
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.entity.EquipmentSlot

@GsmFeature
internal object InvincibilityHud : Feature(
    "invincibility_hud", "Invincibility Timers", "shows invincibility and cooldowns", Category.DUNGEONS,
    islands = emptySet(), defaultEnabled = true,
) {
    private val display = hud("hud", "Invincibility Timers", HudBounds(x = -8f, y = 56f, anchor = HudAnchor.TOP_RIGHT))
    private val hideWhenIdle = toggle("hide_when_idle", "Hide When Idle", true)
    private val announceProcInParty = toggle("announce_proc_in_party", "Announce Procs in Party Chat")
    private val procAlert = toggle("proc_alert", "Proc Alert", true)
    private val readyAlert = toggle("ready_alert", "Ready Again Alert")
    private val shownItems = multiSelect(
        "shown_items", "Shown Items", InvincibilityItem.entries.map(InvincibilityItem::label),
        InvincibilityItem.entries.mapTo(mutableSetOf(), InvincibilityItem::label),
    )
    private val dungeonsOnly = toggle("dungeons_only", "Only in Dungeons")
    private val bossOnly = toggle("boss_only", "Only in Boss")
    private val tracker = InvincibilityTracker()

    init {
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar || !GsmMod.skyBlock.inSkyBlock) return@listen
            val source = tracker.observe(event.plain, nowMs(), ::bonzoLore) ?: return@listen
            val duration = source.invincibilityMs / 1_000
            if (procAlert.value) PopupManager.banner(
                source.label, "${duration}s invincibility", HudText.GREEN, sound = SoundEvents.EXPERIENCE_ORB_PICKUP,
                tag = "invincibility_${source.name.lowercase()}",
            )
            if (announceProcInParty.value) ClientFeedback.sendPartyChat("${source.label} saved me!")
        }
        listen<ClientTickEvent>(GsmMod.events) {
            if (!GsmMod.skyBlock.inSkyBlock || !readyAlert.value) return@listen
            val ready = tracker.pollReady(nowMs())
            val shown = shownItems.value
            for (source in ready) {
                if (InvincibilityItem.of(source).label !in shown) continue
                PopupManager.banner(
                    source.label, "ready", HudText.GREEN, sound = SoundEvents.EXPERIENCE_ORB_PICKUP,
                    tag = "invincibility_ready_${source.name.lowercase()}",
                )
            }
        }
        GsmMod.events.subscribe<WorldChangeEvent> { tracker.clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { tracker.clear() }
        HudManager.registerCustomHud(this, display) { preview ->
            if (preview) return@registerCustomHud HudContent(listOf(
                timerLine(InvincibilitySource.BONZO, InvincibilityTracker.Remaining(2_000, 179_000)),
                timerLine(InvincibilitySource.SPIRIT, InvincibilityTracker.Remaining(0, 21_000)),
                timerLine(InvincibilitySource.PHOENIX, InvincibilityTracker.Remaining(0, 0)),
            ))
            if (!GsmMod.skyBlock.inSkyBlock || !showsHere()) return@registerCustomHud null
            val now = nowMs()
            val shown = shownItems.value
            val rows = InvincibilitySource.entries.mapNotNull { source ->
                if (InvincibilityItem.of(source).label !in shown) return@mapNotNull null
                tracker.visibleRemaining(source, now, hideWhenIdle.value)?.let { timerLine(source, it) }
            }
            if (rows.isEmpty()) null else HudContent(rows)
        }
    }

    override fun onDisable() = tracker.clear()

    private fun showsHere(): Boolean {
        val inDungeon = GsmMod.skyBlock.island == SkyBlockIsland.CATACOMBS
        if (dungeonsOnly.value && !inDungeon) return false
        return !bossOnly.value || (inDungeon && DungeonState.progress?.bossEntered == true)
    }

    private fun bonzoLore(source: InvincibilitySource): List<String> {
        val helmet = Minecraft.getInstance().player?.getItemBySlot(EquipmentSlot.HEAD) ?: return emptyList()
        val metadata = SkyBlockItemUtil.metadata(helmet)
        val expectedId = if (source == InvincibilitySource.BONZO) "BONZO_MASK" else "STARRED_BONZO_MASK"
        return if (metadata.id == expectedId) metadata.lore else emptyList()
    }

    private fun timerLine(source: InvincibilitySource, remaining: InvincibilityTracker.Remaining): HudLine =
        HudLine(buildList {
            add(HudSpan("${source.label}: ", HudText.LABEL))
            if (remaining.invincibilityMs > 0) {
                add(HudSpan("INVULN ${(remaining.invincibilityMs + 999) / 1_000}s", HudText.GOOD))
                if (remaining.cooldownMs > 0) add(HudSpan(", ", HudText.LABEL))
            }
            if (remaining.cooldownMs > 0) {
                val color = if (remaining.invincibilityMs > 0) HudText.WARN else HudText.BAD
                add(HudSpan("CD ${formatDuration(remaining.cooldownMs + 999)}", color))
            } else if (remaining.invincibilityMs == 0L) {
                add(HudSpan("READY", HudText.GOOD))
            }
        })
}

internal enum class InvincibilityItem(val label: String) {
    BONZO_MASK("bonzo mask"),
    SPIRIT_MASK("spirit mask"),
    PHOENIX_PET("phoenix pet");

    companion object {
        fun of(source: InvincibilitySource): InvincibilityItem = when (source) {
            InvincibilitySource.BONZO, InvincibilitySource.FRAGGED_BONZO -> BONZO_MASK
            InvincibilitySource.SPIRIT -> SPIRIT_MASK
            InvincibilitySource.PHOENIX -> PHOENIX_PET
        }
    }
}
