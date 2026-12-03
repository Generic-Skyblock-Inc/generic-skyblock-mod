package dev.gsm.features.mining

import dev.gsm.GsmMod
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.mining.MiningSuiteLogic.Powder
import dev.gsm.ui.hud.HudManager
import dev.gsm.util.formatCoins
import dev.gsm.util.nowMs

@GsmFeature
internal object PowderSession : Feature(
    "powder_session", "Powder Session", "powder rates and chest loot tracker", Category.MINING,
    glaciteIslands, defaultEnabled = true,
) {
    private val powderHud = hud(
        "powder_hud", "Powder Session", HudBounds(x = 8f, y = 96f),
        listOf(
            "Mithril: +2,500 (5,000/hr)",
            "Gemstone: +15,000 (30,000/hr)",
            "Glacite: +0 (0/hr)",
            "Chests opened: 12",
            "per chest: 1,250 gemstone",
            "chest loot: 1.2M (2.4M/hr)",
            "fine ruby gemstone: 4",
        ),
    )
    private val chestLootRows = slider("chest_loot_rows", "Chest Loot Rows", 3.0, 0.0..10.0)

    private val powder = MiningSuiteLogic.PowderSession()
    private val chestRewards = MiningSuiteLogic.ChestRewards()

    init {
        action("reset_session", "Reset Powder Session") {
            powder.reset(nowMs())
            chestRewards.reset()
        }
        listen<TabListUpdateEvent>(GsmMod.events) { powder.updateTab(it.lines, nowMs()) }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar) return@listen
            if (GsmMod.skyBlock.island == SkyBlockIsland.CRYSTAL_HOLLOWS) chestRewards.chat(event.plain)
            powder.updateChat(event.plain, nowMs())
        }
        GsmMod.events.subscribe<WorldChangeEvent> {
            chestRewards.leaveWorld()
            powder.leaveWorld(nowMs())
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        HudManager.registerTextHud(this, powderHud, "Powder session", ::powderDisplay)
    }

    override fun onEnable() {
        if (GsmMod.skyBlock.island in islands) powder.updateTab(GsmMod.skyBlock.tabLines, nowMs())
    }

    override fun onDisable() = clear()

    private fun powderDisplay(): List<String> {
        if (!powder.hasActivity && chestRewards.chests == 0L) return emptyList()
        val now = nowMs()
        return buildList {
            for (type in Powder.entries) {
                val gain = formatCoins(powder.gained(type).toDouble())
                val rate = powder.hourlyRate(type, now)?.let { "${formatCoins(it)}/hr" } ?: "-"
                add("${type.label}: +$gain ($rate)")
            }
            add("Chests opened: ${powder.chestsOpened}")
            if (chestRewards.chests == 0L) return@buildList
            for (type in Powder.entries) {
                val each = chestRewards.perChest(type)?.takeIf { it > 0 } ?: continue
                add("per chest: ${formatCoins(each.toDouble())} ${type.label.lowercase()}")
            }
            val value = chestRewards.loot.value(MiningLoot::unitPrice).total
            val rate = powder.hourly(value, now)?.let { " (${formatCoins(it)}/hr)" }.orEmpty()
            add("chest loot: ${formatCoins(value)}$rate")
            for ((name, count) in chestRewards.loot.mostValuable(chestLootRows.value.toInt(), MiningLoot::unitPrice)) {
                add("${name.lowercase()}: ${formatCoins(count.toDouble())}")
            }
        }
    }

    private fun clear() {
        powder.reset(nowMs())
        chestRewards.reset()
    }
}
