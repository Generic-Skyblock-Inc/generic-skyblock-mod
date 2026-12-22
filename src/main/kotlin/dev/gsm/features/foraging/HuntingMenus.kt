package dev.gsm.features.foraging

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.foraging.HuntingLogic.BoxShard
import dev.gsm.features.foraging.HuntingLogic.BoxValue
import dev.gsm.features.foraging.HuntingLogic.FusionAction
import dev.gsm.features.foraging.HuntingLogic.ShardStatus
import dev.gsm.features.inventory.ContainerSearch
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.hud.component
import dev.gsm.util.ContainerOverlays
import dev.gsm.util.InputUtil
import dev.gsm.util.OverlayButton
import dev.gsm.util.chestSlots
import dev.gsm.util.drawFittedSlotBadge
import dev.gsm.util.drawSidePanel
import dev.gsm.util.formatCoins
import dev.gsm.util.highlightSlot
import dev.gsm.util.slotScreenX
import dev.gsm.util.slotScreenY
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.network.chat.Component
import net.minecraft.world.inventory.Slot
import net.minecraft.world.item.Items

@GsmFeature
internal object HuntingMenus : Feature(
    "hunting_menus", "Hunting Menus", "shard upgrades, attribute levels and fusion keys", Category.FORAGING,
    defaultEnabled = true,
) {
    private val huntingBox = toggle("hunting_box_helper", "Highlight Upgradable Shards", true)
    private val boxValue = toggle("hunting_box_value", "Hunting Box Value", true)
    private val boxValueRows = slider("hunting_box_value_rows", "Value Rows", 10.0, 0.0..28.0, visibleWhen = { boxValue.value })
    private val attributeLevels = toggle("attribute_levels", "Attribute Menu Levels", true)
    private val repeatFusionKey = group("Fusion") { keybind("repeat_fusion_key", "Repeat Fusion Key") }
    private val confirmFusionKey = group("Fusion") { keybind("confirm_fusion_key", "Confirm Fusion Key") }

    private var valueScreen: AbstractContainerScreen<*>? = null
    private var valuePanel = emptyList<Component>()

    init {
        listen<ClientTickEvent>(GsmMod.events) { updateBoxValue(it.client.gui.screen() as? AbstractContainerScreen<*>) }
        listen<ContainerRenderEvent>(GsmMod.events, handler = ::renderMenus)
        listen<KeyPressEvent>(GsmMod.events, priority = 25, handler = ::onKey)
    }

    override fun onDisable() = clearBoxValue()

    private fun onKey(event: KeyPressEvent) {
        if (event.consumed || ContainerSearch.screenTakesText()) return
        val client = Minecraft.getInstance()
        val screen = client.gui.screen() as? AbstractContainerScreen<*> ?: return
        val input = InputUtil.input(event.key)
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
        if (HuntingLogic.huntingBoxTitle.matches(title)) {
            if (huntingBox.value) renderHuntingBox(event)
            if (event.screen === valueScreen) event.drawSidePanel(valuePanel)
        } else if (attributeLevels.value && HuntingLogic.attributeMenuTitle.matches(title)) {
            renderAttributeLevels(event)
        }
    }

    private fun updateBoxValue(screen: AbstractContainerScreen<*>?) {
        if (!boxValue.value || screen == null || !HuntingLogic.huntingBoxTitle.matches(screen.title.string)) {
            clearBoxValue()
            return
        }
        val slots = screen.chestSlots()
        val rows = slots.size / ROW
        val shards = slots.withIndex().mapNotNull { (index, slot) ->
            if (isEdge(index, rows) || !slot.isActive || slot.item.isEmpty) return@mapNotNull null
            val item = SkyBlockItemUtil.metadata(slot.item)
            val info = ShardParser.huntingBox(item.displayName, item.lore) ?: return@mapNotNull null
            BoxShard(info.name, info.progress.rarity, info.progress.owned ?: return@mapNotNull null)
        }
        valueScreen = screen
        valuePanel = valueLines(HuntingLogic.boxValue(shards, ::instantSellPrice, ::instantBuyPrice)).map(HudLine::component)
    }

    private fun valueLines(value: BoxValue): List<HudLine> = buildList {
        add(HudText.title("Hunting Box Value"))
        for ((shard, worth) in value.shards.take(boxValueRows.value.toInt())) {
            add(HudLine(listOf(
                HudSpan(shard.name, shard.rarity?.color ?: HudText.VALUE),
                HudSpan(": ", HudText.LABEL),
                HudSpan(formatCoins(shard.owned.toDouble()), HudText.VALUE),
                HudSpan(" (${formatCoins(worth)})", HudText.COINS),
            )))
        }
        add(HudText.line("Shards", formatCoins(value.totalShards.toDouble()), HudText.AQUA))
        add(HudText.line("Instant Sell", formatCoins(value.instantSell), HudText.COINS))
        add(HudText.line("Instant Buy", formatCoins(value.instantBuy), HudText.COINS))
    }

    private fun instantSellPrice(shard: String): Double? =
        GsmMod.prices.bazaarPrice(ShardMarket.bazaarId(shard))?.sellPrice?.takeIf { it > 0.0 && it.isFinite() }

    private fun instantBuyPrice(shard: String): Double? =
        GsmMod.prices.bazaarPrice(ShardMarket.bazaarId(shard))?.buyPrice?.takeIf { it > 0.0 && it.isFinite() }

    private fun clearBoxValue() {
        valueScreen = null
        valuePanel = emptyList()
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
