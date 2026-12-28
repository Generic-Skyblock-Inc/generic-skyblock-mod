package dev.gsm.features.farming

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ChatReceiveCheck
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.ui.hud.HudItems
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.formatCoins
import dev.gsm.util.formatInteger

@GsmFeature
internal object RareCrops : Feature(
    "rare_crops", "Rare Crops", "counts rare crop drops and their value",
    Category.FARMING, setOf(SkyBlockIsland.GARDEN),
) {
    private val showHud = toggle("show_hud", "Rare Crops HUD", true)
    private val rareCropsHud = hud("rare_crops", "Rare Crops", HudBounds(x = -8f, y = 142f, anchor = HudAnchor.TOP_RIGHT), listOf(
        "Cropie: 12, 380k", "Squash: 3, 420k", "Total: 800k",
    ), toggle = showHud)
    private val hideRareCropChat = toggle("hide_rare_crop_chat", "Hide Rare Crop Chat")

    private val rareCrops = linkedMapOf<String, Int>()
    private var profileName: String? = null

    init {
        listen<TabListUpdateEvent>(GsmMod.events) {
            GardenProfileStore.observeTab(it.lines)
            observeProfile()
        }
        listen<ChatReceiveCheck>(GsmMod.events) { check ->
            if (hideRareCropChat.value && !check.message.actionbar && FarmingStatsLogic.rareCrop(check.message.plain) != null) check.hide()
        }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar) return@listen
            GardenProfileStore.observeChat(event.plain)
            observeProfile()
            FarmingStatsLogic.rareCrop(event.plain)?.let { rareCrops[it] = (rareCrops[it] ?: 0) + 1 }
        }
        action("reset_rare_crops", "Reset Rare Crops", rareCrops::clear)
        HudManager.registerLineHud(this, rareCropsHud, "Rare Crops", preview = ::previewLines, lines = ::rareCropLines)
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
    }

    override fun onEnable() {
        if (GsmMod.skyBlock.island != SkyBlockIsland.GARDEN) return
        GardenProfileStore.observeTab(GsmMod.skyBlock.tabLines)
        observeProfile()
    }

    override fun onDisable() = clear()

    private fun observeProfile() {
        val profile = GardenProfileStore.profileName ?: return
        if (profileName != null && profileName != profile) clear()
        profileName = profile
    }

    private fun rareCropLines(): List<HudLine> {
        if (!showHud.value || rareCrops.isEmpty()) return emptyList()
        val prices = GsmMod.prices.snapshot
        var total = 0.0
        return buildList {
            for ((name, count) in rareCrops.entries.sortedByDescending { it.value }) {
                val value = prices.unitPrice(GardenSuiteLogic.bazaarId(name))?.times(count)
                if (value != null) total += value
                add(cropLine(name, formatInteger(count), value?.let(::formatCoins)))
            }
            if (total > 0) add(totalLine(formatCoins(total)))
        }
    }

    private fun previewLines(): List<HudLine> = listOf(
        cropLine("Cropie", "12", "380k"),
        cropLine("Squash", "3", "420k"),
        totalLine("800k"),
    )

    private fun cropLine(name: String, count: String, coins: String?): HudLine = HudLine(buildList {
        add(HudSpan(name, RARITY_COLORS[name] ?: HudText.VALUE))
        add(HudSpan(": ", HudText.LABEL))
        add(HudSpan(count, HudText.VALUE))
        coins?.let {
            add(HudSpan(", ", HudText.LABEL))
            add(HudSpan(it, HudText.COINS))
        }
    }, HudItems.icon(GardenSuiteLogic.bazaarId(name)))

    private fun totalLine(coins: String): HudLine = HudText.line("Total", coins, HudText.COINS)

    private fun clear() {
        rareCrops.clear()
        profileName = null
    }

    private val RARITY_COLORS = mapOf(
        "Cropie" to 0xFF5555FF.toInt(),
        "Squash" to 0xFFAA00AA.toInt(),
        "Fermento" to 0xFFFFAA00.toInt(),
    )
}
