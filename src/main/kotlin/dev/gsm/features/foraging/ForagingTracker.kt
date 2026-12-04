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
import dev.gsm.features.general.SackParser
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.HoverEvent
import net.minecraft.world.item.ItemStack

@GsmFeature
internal object ForagingTracker : Feature(
    "foraging_tracker", "Foraging Tracker", "foraging xp, logs and trees per hour", Category.FORAGING,
    defaultEnabled = true,
) {
    private val display = hud("tracker_hud", "Foraging Tracker", HudBounds(x = 8f, y = 76f), listOf(
        "foraging xp: 412K (1.2M/hr)", "logs: 18.4K (52K/hr)", "log value: 210K (610K/hr)", "trees: 31 (4.2 whole)",
    ))
    private val onlyHoldingAxe = toggle("only_holding_axe", "Only Show While Holding an Axe")

    private val session = ForagingSession()
    private val trackedIslands = ForagingLogic.skyBlockIslands + setOf(SkyBlockIsland.HUB, SkyBlockIsland.THE_PARK)
    private var inventoryLogs: Map<String, Long>? = null
    private var ticks = 0

    init {
        action("reset_session", "Reset Foraging Tracker") {
            session.reset()
            inventoryLogs = null
        }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (!onTrackedIsland()) return@listen
            if (event.actionbar) session.actionbar(event.plain, nowMs()) else onChat(event)
        }
        listen<ClientTickEvent>(GsmMod.events) {
            if (!onTrackedIsland()) pauseSession()
            else session.tick(nowMs())
            if (++ticks % INVENTORY_SCAN_TICKS == 0) scanInventory(it.client)
        }
        GsmMod.events.subscribe<WorldChangeEvent> { pauseSession() }
        GsmMod.events.subscribe<ServerDisconnectEvent> {
            pauseSession()
            session.reset()
        }
        HudManager.registerLineHud(this, display, "foraging tracker", preview = { ForagingSession.previewLines() }, lines = ::hudLines)
    }

    override fun onDisable() = pauseSession()

    private fun onTrackedIsland(): Boolean = GsmMod.skyBlock.inSkyBlock && GsmMod.skyBlock.island in trackedIslands

    private fun pauseSession() {
        inventoryLogs = null
        session.pause(nowMs())
    }

    private fun onChat(event: ChatMessageEvent) {
        val now = nowMs()
        session.chat(event.plain, now)
        if (!SackParser.isSackMessage(event.plain)) return
        for (part in event.formatted.toFlatList()) {
            val hover = part.style.hoverEvent as? HoverEvent.ShowText ?: continue
            for (change in SackParser.changes(hover.value().string)) session.gainedItem(change.name, change.delta, now)
        }
    }

    private fun scanInventory(client: Minecraft) {
        val player = client.player
        if (player == null || client.gui.screen() != null || !onTrackedIsland() || !holdingAxe(player.mainHandItem)) {
            inventoryLogs = null
            return
        }
        val counts = buildMap<String, Long> {
            for (stack in player.inventory.nonEquipmentItems) {
                if (stack.isEmpty) continue
                val name = SkyBlockItemUtil.metadata(stack).displayName.trim()
                if (ForagingSession.isLog(name)) put(name, (get(name) ?: 0) + stack.count)
            }
        }
        val previous = inventoryLogs
        inventoryLogs = counts
        if (previous == null) return
        val now = nowMs()
        for ((name, count) in counts) session.gainedItem(name, count - (previous[name] ?: 0), now)
    }

    private fun holdingAxe(stack: ItemStack): Boolean = ForagingLogic.isAxe(SkyBlockItemUtil.metadata(stack).id)

    private fun hudLines(): List<HudLine> {
        if (!GsmMod.skyBlock.inSkyBlock || !session.hasActivity) return emptyList()
        if (onlyHoldingAxe.value && Minecraft.getInstance().player?.mainHandItem?.let(::holdingAxe) != true) return emptyList()
        if (!onTrackedIsland() && session.lastActivityAt()?.let { nowMs() - it <= HIDE_AFTER_IDLE_MS } != true) return emptyList()
        return session.hudLines(::logPrice)
    }

    private fun logPrice(name: String): Double? =
        SkyBlockNumbers.candidateMarketIds(name).firstNotNullOfOrNull { GsmMod.prices.currentSnapshot().unitPrice(it) }

    private const val INVENTORY_SCAN_TICKS = 10
    private const val HIDE_AFTER_IDLE_MS = 5 * 60_000L
}
