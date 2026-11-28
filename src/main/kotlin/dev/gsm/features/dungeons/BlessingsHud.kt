package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.ui.hud.HudManager

internal object BlessingsHud : Feature(
    "blessings_hud", "Dungeon Blessings", "shows active blessings", Category.DUNGEONS,
    islands = setOf(SkyBlockIsland.CATACOMBS), defaultEnabled = false,
) {
    private val display = hud(
        "hud", "Blessings", HudBounds(x = -8f, y = 0f, anchor = HudAnchor.CENTER_RIGHT),
        listOf("Power XI", "Wisdom V", "Life IX", "Stone VIII", "Time V"),
    )
    private val hideWhenEmpty = toggle("hide_when_empty", "Hide when empty", true)
    private val showRomanNumerals = toggle("show_roman_numerals", "Show Roman numerals", true)
    private var blessings = emptyMap<DungeonBlessing, BlessingLevel>()

    init {
        listen<TabListUpdateEvent>(GsmMod.events) { update(it.lines) }
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        HudManager.registerTextHud(this, display, title = "Blessings", linesProvider = ::hudLines)
    }

    override fun onEnable() {
        val skyBlock = GsmMod.skyBlock
        if (skyBlock.island == SkyBlockIsland.CATACOMBS) update(skyBlock.tabLines)
    }

    override fun onDisable() = clear()

    private fun update(lines: List<String>) {
        blessings = DungeonBossParser.parseBlessings(lines)
    }

    private fun clear() {
        blessings = emptyMap()
    }

    private fun hudLines(): List<String> {
        if (blessings.isEmpty()) return if (hideWhenEmpty.value) emptyList() else listOf("No blessings")
        return DungeonBlessing.entries.mapNotNull { kind ->
            val level = blessings[kind] ?: return@mapNotNull null
            val displayLevel = if (showRomanNumerals.value) level.roman else level.value.toString()
            "${kind.label} $displayLevel"
        }
    }
}
