package dev.gsm.features.fishing

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.ClientFeedback
import dev.gsm.util.formatInteger
import dev.gsm.util.nowMs
import dev.gsm.util.stripFormatting
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.player.LocalPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.item.Items

@GsmFeature
internal object FishingBait : Feature(
    "fishing_bait", "Fishing Bait", "current bait and bait warnings", Category.FISHING,
) {
    private val currentBait = toggle("bait_display", "Current Bait", true)
    private val noBaitWarning = toggle("no_bait_warning", "No Bait Warning", true)
    private val changeWarning = toggle("bait_change_warning", "Bait Change Warning", true)
    private val display = hud(
        "bait_hud", "Bait", HudBounds(x = -8f, y = 142f, anchor = HudAnchor.TOP_RIGHT),
        listOf("bait: Carrot Bait x412"), toggle = currentBait,
    )

    private val bait = BaitWatch()
    private val casts = BobberWatch()
    private var lastRemaining: Int? = null
    private var lastBaitName: String? = null
    private var ticks = 0

    internal var onBaitConsumed: ((String, Int) -> Unit)? = null

    init {
        GsmMod.events.subscribe<ClientTickEvent>(enabledCheck = { enabled || FishingProfit.tracksBaitCost() }) { tick(it.client) }
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        HudManager.registerLineHud(this, display, preview = { listOf(baitLine("Carrot Bait", 412)) }, lines = ::lines)
    }

    override fun onDisable() {
        bait.clear()
        casts.clear()
    }

    private fun tick(client: Minecraft) {
        if (client.level == null || !GsmMod.skyBlock.inSkyBlock) return
        val player = client.player ?: return
        val now = nowMs()
        if (++ticks % SCAN_TICKS == 0) read(client, player, now)
        if (!enabled) return
        val hook = player.fishing?.takeIf { it.isAlive }
        val cast = casts.update(hook?.id, null, now).cast
        if (cast && noBaitWarning.value && bait.cast(now) != null) {
            ClientFeedback.sendTitle("no bait", "", ChatFormatting.RED)
            ClientFeedback.playSound(SoundEvents.NOTE_BLOCK_BASS.value())
            ClientFeedback.sendClientMessage("youre not using any bait")
        }
    }

    private fun read(client: Minecraft, player: LocalPlayer, now: Long) {
        if (!GsmMod.skyBlock.inSkyBlock) return
        val holdingRod = player.mainHandItem.`is`(Items.FISHING_ROD)
        val stack = player.inventory.getItem(SLOT)
        val current = if (stack.isEmpty) null else SkyBlockItemUtil.metadata(stack).let { Bait.read(it.displayName, it.lore) }
        val inFishingBag = (client.gui.screen() as? AbstractContainerScreen<*>)?.title?.string
            ?.let(::stripFormatting)?.contains("Fishing Bag", ignoreCase = true) == true
        if (!inFishingBag && current != null && lastBaitName == current.name) {
            val prev = lastRemaining
            if (prev != null && current.remaining in 0 until prev) {
                onBaitConsumed?.invoke(current.name, prev - current.remaining)
            }
        }
        lastBaitName = current?.name
        lastRemaining = current?.remaining
        if (!enabled) return
        val warning = bait.observe(holdingRod, current, now) as? BaitWatch.Warning.Changed ?: return
        if (!changeWarning.value) return
        ClientFeedback.sendTitle("bait changed", warning.to, ChatFormatting.YELLOW)
        ClientFeedback.playSound(SoundEvents.NOTE_BLOCK_BASS.value())
        ClientFeedback.sendClientMessage("bait changed: ${warning.from} -> ${warning.to}")
    }

    private fun lines(): List<HudLine> {
        if (!currentBait.value || !GsmMod.skyBlock.inSkyBlock || !bait.knowsBait(nowMs())) return emptyList()
        val current = bait.current ?: return listOf(HudText.line("bait", "none", HudText.BAD))
        return listOf(baitLine(current.name, current.remaining))
    }

    private fun baitLine(name: String, remaining: Int): HudLine =
        HudLine(HudText.line("bait", name, HudText.GOOD).spans + HudSpan(" x${formatInteger(remaining)}", HudText.MUTED))

    private fun clear() {
        bait.clear()
        casts.clear()
        lastRemaining = null
        lastBaitName = null
        ticks = 0
    }

    private const val SCAN_TICKS = 10
    private const val SLOT = 8
}
