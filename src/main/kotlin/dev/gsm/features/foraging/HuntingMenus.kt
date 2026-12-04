package dev.gsm.features.foraging

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.GsmMod
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.foraging.HuntingLogic.FusionAction
import dev.gsm.features.foraging.HuntingLogic.ShardStatus
import dev.gsm.features.overlay.ContainerOverlays
import dev.gsm.features.overlay.OverlayButton
import dev.gsm.features.render.ContainerSearch
import dev.gsm.util.chestSlots
import dev.gsm.util.drawFittedSlotBadge
import dev.gsm.util.highlightSlot
import dev.gsm.util.slotScreenX
import dev.gsm.util.slotScreenY
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.world.inventory.Slot
import net.minecraft.world.item.Items

@GsmFeature
internal object HuntingMenus : Feature(
    "hunting_menus", "Hunting Menus", "shard upgrades, attribute levels and fusion keys", Category.HUNTING,
    defaultEnabled = true,
) {
    private val huntingBox = toggle("hunting_box_helper", "Highlight Upgradable Shards", true)
    private val attributeLevels = toggle("attribute_levels", "Attribute Menu Levels", true)
    private val repeatFusionKey = group("Fusion") { keybind("repeat_fusion_key", "Repeat Fusion Key") }
    private val confirmFusionKey = group("Fusion") { keybind("confirm_fusion_key", "Confirm Fusion Key") }

    init {
        listen<ContainerRenderEvent>(GsmMod.events, handler = ::renderMenus)
        listen<KeyPressEvent>(GsmMod.events, priority = 25, handler = ::onKey)
    }

    private fun onKey(event: KeyPressEvent) {
        if (event.consumed || ContainerSearch.screenTakesText()) return
        val client = Minecraft.getInstance()
        val screen = client.gui.screen() as? AbstractContainerScreen<*> ?: return
        val input = InputConstants.getKey(event.key)
        if (input == InputConstants.UNKNOWN) return
        val action = HuntingLogic.fusionAction(screen.title.string, input.name, repeatFusionKey.value, confirmFusionKey.value) ?: return
        val player = client.player ?: return
        if (screen.menu !== player.containerMenu || !screen.menu.carried.isEmpty) return
        val slot = screen.chestSlots().firstOrNull { it.hasItem() && isFusionButton(it, action) } ?: return
        event.consume()
        ContainerOverlays.clickSlot(screen, slot.index, OverlayButton.LEFT)
    }

    private fun isFusionButton(slot: Slot, action: FusionAction): Boolean = when (action) {
        FusionAction.REPEAT -> HuntingLogic.isRepeatFusionButton(SkyBlockItemUtil.metadata(slot.item).displayName)
        FusionAction.CONFIRM -> slot.item.`is`(Items.DYED_TERRACOTTA.lime())
    }

    private fun renderMenus(event: ContainerRenderEvent) {
        val title = event.screen.title.string
        when {
            huntingBox.value && HuntingLogic.huntingBoxTitle.matches(title) -> renderHuntingBox(event)
            attributeLevels.value && HuntingLogic.attributeMenuTitle.matches(title) -> renderAttributeLevels(event)
        }
    }

    private fun renderHuntingBox(event: ContainerRenderEvent) {
        val slots = event.screen.chestSlots()
        val rows = slots.size / ROW
        for ((index, slot) in slots.withIndex()) {
            if (isEdge(index, rows) || !slot.isActive || slot.item.isEmpty) continue
            val status = HuntingLogic.shardStatus(SkyBlockItemUtil.metadata(slot.item).lore) ?: continue
            event.highlightSlot(slot, if (status == ShardStatus.READY) READY else NEEDS_UNLOCK)
        }
    }

    private fun renderAttributeLevels(event: ContainerRenderEvent) {
        val slots = event.screen.chestSlots()
        for ((index, slot) in slots.withIndex()) {
            if (index <= ROW || index >= slots.size - ROW || !slot.isActive) continue
            val stack = slot.item
            if (stack.isEmpty || stack.`is`(Items.STAINED_GLASS_PANE.black())) continue
            val level = HuntingLogic.attributeLevel(stack.customName?.string ?: continue) ?: continue
            val color = if (level == HuntingLogic.MAX_ATTRIBUTE_LEVEL) GOLD else CREAM
            drawFittedSlotBadge(event.graphics, slotScreenX(event.screen, slot), slotScreenY(event.screen, slot), level.toString(), color, topLeft = false)
        }
    }

    private fun isEdge(index: Int, rows: Int): Boolean {
        val row = index / ROW
        val column = index % ROW
        return row == 0 || row == rows - 1 || column == 0 || column == ROW - 1
    }

    private const val ROW = 9
    private const val READY = 0x55FF55
    private const val NEEDS_UNLOCK = 0xFFFF55
    private const val GOLD = 0xFFFFAA00.toInt()
    private const val CREAM = 0xFFFFF5D6.toInt()
}
