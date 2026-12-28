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
import dev.gsm.ui.hud.HudItems
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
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
            "Per chest: 1,250 Gemstone",
            "Chest loot: 1.2M (2.4M/hr)",
            "Fine Ruby Gemstone: 4",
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
        HudManager.registerLineHud(this, powderHud, "Powder Session", preview = ::previewLines, lines = ::powderDisplay)
    }

    override fun onEnable() {
        if (GsmMod.skyBlock.island in islands) powder.updateTab(GsmMod.skyBlock.tabLines, nowMs())
    }

    override fun onDisable() = clear()

    private fun powderDisplay(): List<HudLine> {
        if (!powder.hasActivity && chestRewards.chests == 0L) return emptyList()
        val now = nowMs()
        return buildList {
            for (type in Powder.entries) {
                val gained = powder.gained(type)
                if (gained <= 0L) continue
                val gain = formatCoins(gained.toDouble())
                val rate = powder.hourlyRate(type, now)?.let { "${formatCoins(it)}/hr" } ?: "-"
                add(powderLine(type, gain, rate))
            }
            if (powder.chestsOpened > 0L || isEmpty()) add(HudText.line("Chests opened", powder.chestsOpened.toString()))
            if (chestRewards.chests == 0L) return@buildList
            for (type in Powder.entries) {
                val each = chestRewards.perChest(type)?.takeIf { it > 0 } ?: continue
                add(perChestLine(formatCoins(each.toDouble()), type))
            }
            val value = chestRewards.loot.value(MiningLoot::unitPrice).total
            add(chestLootLine(formatCoins(value), powder.hourly(value, now)?.let(::formatCoins)))
            for ((name, count) in chestRewards.loot.mostValuable(chestLootRows.value.toInt(), MiningLoot::unitPrice)) {
                add(HudItems.line(name, formatCoins(count.toDouble())))
            }
        }
    }

    private fun previewLines(): List<HudLine> = listOf(
        powderLine(Powder.MITHRIL, "2,500", "5,000/hr"),
        powderLine(Powder.GEMSTONE, "15,000", "30,000/hr"),
        powderLine(Powder.GLACITE, "0", "0/hr"),
        HudText.line("Chests opened", "12"),
        perChestLine("1,250", Powder.GEMSTONE),
        chestLootLine("1.2M", "2.4M"),
        HudItems.line("Fine Ruby Gemstone", "4"),
    )

    private fun powderLine(type: Powder, gain: String, rate: String): HudLine = HudLine(listOf(
        HudSpan("${type.label}: ", type.color),
        HudSpan("+$gain", HudText.VALUE),
        HudSpan(" ($rate)", HudText.MUTED),
    ))

    private fun perChestLine(amount: String, type: Powder): HudLine = HudLine(
        HudText.line("Per chest", "$amount ").spans + HudSpan(type.label, type.color),
    )

    private fun chestLootLine(value: String, hourly: String?): HudLine = HudLine(buildList {
        addAll(HudText.line("Chest loot", value, HudText.COINS).spans)
        hourly?.let { add(HudSpan(" ($it/hr)", HudText.MUTED)) }
    })

    private fun clear() {
        powder.reset(nowMs())
        chestRewards.reset()
    }
}
