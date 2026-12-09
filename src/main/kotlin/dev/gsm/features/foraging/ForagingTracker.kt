package dev.gsm.features.foraging

import dev.gsm.GsmMod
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
import dev.gsm.features.hud.SackParser
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.util.SwapGrace
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.world.item.ItemStack

@GsmFeature
internal object ForagingTracker : Feature(
    "foraging_tracker", "Foraging Tracker", "foraging xp, logs and trees per hour", Category.FORAGING,
    ForagingLogic.skyBlockIslands + setOf(SkyBlockIsland.HUB, SkyBlockIsland.THE_PARK), defaultEnabled = true,
) {
    private val display = hud("tracker_hud", "Foraging Tracker", HudBounds(x = 8f, y = 76f), listOf(
        "foraging xp: 412K (1.2M/hr)", "logs: 18.4K (52K/hr)", "log value: 210K (610K/hr)", "trees: 31 (4.2 whole)",
    ))
    private val onlyHoldingAxe = toggle("only_holding_axe", "Only Show While Holding an Axe")

    private val session = ForagingSession()
    private val recentAxe = SwapGrace<String>()
    private val inventoryLogs = LogInventoryDelta()
    private var ticks = 0

    init {
        action("reset_session", "Reset Foraging Tracker") {
            session.reset()
            inventoryLogs.reset()
        }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar) session.actionbar(event.plain, nowMs()) else onChat(event)
        }
        listen<ClientTickEvent>(GsmMod.events) {
            val now = nowMs()
            session.tick(now)
            recentAxe.update(it.client.player?.mainHandItem?.let(::heldAxe), now)
            if (it.client.gui.screen() != null) inventoryLogs.invalidate()
            if (++ticks % INVENTORY_SCAN_TICKS == 0) scanInventory(it.client, now)
            for (gain in inventoryLogs.settled(now)) session.gainedItem(gain.name, gain.amount, now)
        }
        GsmMod.events.subscribe<WorldChangeEvent> { pauseSession() }
        GsmMod.events.subscribe<ServerDisconnectEvent> {
            pauseSession()
            session.reset()
        }
        HudManager.registerLineHud(this, display, "foraging tracker", preview = { ForagingSession.previewLines() }, lines = ::hudLines)
    }

    override fun onDisable() = pauseSession()

    private fun pauseSession() {
        inventoryLogs.reset()
        recentAxe.clear()
        session.pause(nowMs())
    }

    private fun onChat(event: ChatMessageEvent) {
        val now = nowMs()
        session.chat(event.plain, now)
        if (SackParser.isInventoryTransfer(event.plain)) inventoryLogs.externalTransfer()
        if (!SackParser.isSackMessage(event.plain)) return
        for (change in SackParser.chatChanges(event.formatted)) session.gainedItem(change.name, change.delta, now)
    }

    private fun scanInventory(client: Minecraft, now: Long) {
        val player = client.player
        if (player == null || client.gui.screen() != null || recentAxe.value(now) == null) {
            inventoryLogs.invalidate()
            return
        }
        val counts = buildMap<String, Long> {
            for (stack in player.inventory.nonEquipmentItems) {
                if (stack.isEmpty) continue
                val name = SkyBlockItemUtil.metadata(stack).displayName.trim()
                if (ForagingSession.isLog(name)) put(name, (get(name) ?: 0) + stack.count)
            }
        }
        inventoryLogs.observe(counts, now)
    }

    private fun heldAxe(stack: ItemStack): String? = ForagingLogic.axeId(SkyBlockItemUtil.metadata(stack).id)

    private fun hudLines(): List<HudLine> {
        if (!GsmMod.skyBlock.inSkyBlock || !session.hasActivity) return emptyList()
        if (onlyHoldingAxe.value && recentAxe.value(nowMs()) == null) return emptyList()
        return session.hudLines(::logPrice)
    }

    private fun logPrice(name: String): Double? =
        ForagingSession.marketIds(name).firstNotNullOfOrNull { GsmMod.prices.currentSnapshot().unitPrice(it) }

    private const val INVENTORY_SCAN_TICKS = 10
}
