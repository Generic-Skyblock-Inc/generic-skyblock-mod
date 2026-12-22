package dev.gsm.features.foraging

import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.TooltipEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ColorUtil
import dev.gsm.util.chestSlots
import dev.gsm.util.drawFittedSlotBadge
import dev.gsm.util.formatCoins
import dev.gsm.util.formatInteger
import dev.gsm.util.highlightSlot
import dev.gsm.util.slotScreenX
import dev.gsm.util.slotScreenY
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.network.chat.Component
import net.minecraft.sounds.SoundEvents
import java.util.Locale

@GsmFeature
internal object Hotf : Feature(
    "hotf", "HOTF", "perk levels, highlights and upgrade reminder", Category.FORAGING, defaultEnabled = true,
) {
    private val perkLevels = toggle("hotf_levels", "Perk Levels", true)
    private val highlightAffordable = toggle("hotf_highlight", "Highlight Affordable Perks", true)
    private val tooltipDetails = toggle("tooltip_details", "Progress and 10x Estimate in Tooltip", true)
    private val upgradeReminder = toggle("hotf_reminder", "Perk Upgrade Reminder", true).describedAs("open heart of the forest to load costs")

    private val reminder = HotfReminder()
    private var ticks = 0

    init {
        listen<ClientTickEvent>(GsmMod.events) { scanMenu(it.client) }
        listen<TabListUpdateEvent>(GsmMod.events) { event ->
            if (GsmMod.skyBlock.inSkyBlock) event.lines.firstNotNullOfOrNull(HotfLogic::whispers)?.let(::observeWhispers)
        }
        listen<ContainerRenderEvent>(GsmMod.events, handler = ::renderMenu)
        listen<TooltipEvent>(GsmMod.events, handler = ::tooltip)
        GsmMod.events.subscribe<WorldChangeEvent> { ticks = 0 }
        GsmMod.events.subscribe<ServerDisconnectEvent> {
            reminder.reset()
            ticks = 0
        }
    }

    override fun onEnable() {
        if (!GsmMod.skyBlock.inSkyBlock) return
        GsmMod.skyBlock.tabLines.firstNotNullOfOrNull(HotfLogic::whispers)?.let(::observeWhispers)
    }

    override fun onDisable() {
        reminder.reset()
        ticks = 0
    }

    private fun scanMenu(client: Minecraft) {
        if (!GsmMod.skyBlock.inSkyBlock) return
        if (++ticks % SCAN_TICKS != 0) return
        val screen = client.gui.screen() as? AbstractContainerScreen<*> ?: return
        if (screen.title.string != HotfLogic.MENU_TITLE) return
        val items = screen.chestSlots().filter { it.hasItem() }.map { SkyBlockItemUtil.metadata(it.item) }
        reminder.observeMenu(items.mapNotNull { HotfLogic.perk(it.displayName, it.lore) })
        items.firstNotNullOfOrNull { item -> item.lore.firstNotNullOfOrNull(HotfLogic::whispers) }?.let(::observeWhispers)
    }

    private fun observeWhispers(whispers: Long) {
        val perk = reminder.observeWhispers(whispers) ?: return
        if (!upgradeReminder.value) return
        PopupManager.banner("HOTF perk ready", "${perk.name} costs ${formatCoins((perk.cost ?: 0).toDouble())} whispers", sound = SoundEvents.PLAYER_LEVELUP, tag = "foraging_hotf")
    }

    private fun renderMenu(event: ContainerRenderEvent) {
        if (!GsmMod.skyBlock.inSkyBlock || (!perkLevels.value && !highlightAffordable.value) || event.screen.title.string != HotfLogic.MENU_TITLE) return
        for (slot in event.screen.chestSlots()) {
            if (!slot.isActive || !slot.hasItem()) continue
            val item = SkyBlockItemUtil.metadata(slot.item)
            val perk = HotfLogic.perk(item.displayName, item.lore) ?: continue
            if (highlightAffordable.value && perk.affordable) event.highlightSlot(slot, ColorUtil.rgb(HudText.GREEN))
            if (perkLevels.value) {
                drawFittedSlotBadge(event.graphics, slotScreenX(event.screen, slot), slotScreenY(event.screen, slot), perk.level.toString(),
                    if (perk.cost == null) MAXED else HudText.WHITE, topLeft = false)
            }
        }
    }

    private fun tooltip(event: TooltipEvent) {
        if (!tooltipDetails.value || !GsmMod.skyBlock.inSkyBlock) return
        val screen = Minecraft.getInstance().gui.screen() as? AbstractContainerScreen<*> ?: return
        if (screen.title.string != HotfLogic.MENU_TITLE) return
        val item = SkyBlockItemUtil.metadata(event.stack)
        val perk = HotfLogic.perk(item.displayName, item.lore) ?: return
        val maxLevel = HotfLogic.maxLevel(item.lore)
        maxLevel?.let { HotfLogic.progressPercent(perk.level, it) }?.let { pct ->
            event.lines.add(Component.literal("progress: ${"%.1f".format(Locale.US, pct)}%").withStyle(ChatFormatting.GRAY))
        }
        HotfLogic.estimateMultiCost(perk, maxLevel, 10)?.let { est ->
            val steps = maxLevel?.let { minOf(10, (it - perk.level).coerceAtLeast(1)) } ?: 10
            if (steps > 1) {
                event.lines.add(Component.literal("est ${steps}x: ~${formatInteger(est)} whispers").withStyle(ChatFormatting.GRAY))
            }
        }
    }

    private const val SCAN_TICKS = 10
    private const val MAXED = 0xFFFFAA00.toInt()
}
