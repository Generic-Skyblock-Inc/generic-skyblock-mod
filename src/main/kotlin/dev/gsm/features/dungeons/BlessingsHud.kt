package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.ui.hud.HudContent
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import net.minecraft.util.ARGB

@GsmFeature
internal object BlessingsHud : Feature(
    "blessings_hud", "Dungeon Blessings", "shows active blessings", Category.DUNGEONS,
    islands = setOf(SkyBlockIsland.CATACOMBS), defaultEnabled = false,
) {
    private val display = hud("hud", "Blessings", HudBounds(x = -8f, y = 56f, anchor = HudAnchor.TOP_RIGHT))
    private val hideWhenEmpty = toggle("hide_when_empty", "Hide When Empty", true)
    private val showRomanNumerals = toggle("show_roman_numerals", "Roman Numerals", true)
    private val shown = multiSelect(
        "shown", "Blessings Shown", DungeonBlessing.entries.map(DungeonBlessing::label),
        DungeonBlessing.entries.mapTo(mutableSetOf(), DungeonBlessing::label),
    )
    private val colored = group("Colors") { toggle("colored", "Colored", true) }
    private val colors = group("Colors") {
        mapOf(
            DungeonBlessing.POWER to color("power_color", "Power", 0xFF8040, visibleWhen = { colored.value }),
            DungeonBlessing.WISDOM to color("wisdom_color", "Wisdom", 0x55FFFF, visibleWhen = { colored.value }),
            DungeonBlessing.LIFE to color("life_color", "Life", 0xFF5555, visibleWhen = { colored.value }),
            DungeonBlessing.STONE to color("stone_color", "Stone", 0xAAAAAA, visibleWhen = { colored.value }),
            DungeonBlessing.TIME to color("time_color", "Time", 0xD080FF, visibleWhen = { colored.value }),
        )
    }
    private val preview = mapOf(
        DungeonBlessing.POWER to BlessingLevel("XI", 11),
        DungeonBlessing.WISDOM to BlessingLevel("V", 5),
        DungeonBlessing.LIFE to BlessingLevel("IX", 9),
        DungeonBlessing.STONE to BlessingLevel("VIII", 8),
        DungeonBlessing.TIME to BlessingLevel("V", 5),
    )
    private var blessings = emptyMap<DungeonBlessing, BlessingLevel>()

    init {
        listen<TabListUpdateEvent>(GsmMod.events) { update(it.lines) }
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        HudManager.registerCustomHud(this, display) { inEditor -> content(if (inEditor) preview else blessings, inEditor) }
    }

    override fun onEnable() {
        val skyBlock = GsmMod.skyBlock
        if (skyBlock.inSkyBlock && skyBlock.island == SkyBlockIsland.CATACOMBS) update(skyBlock.tabLines)
    }

    override fun onDisable() = clear()

    private fun update(lines: List<String>) {
        blessings = DungeonBossParser.parseBlessings(lines)
    }

    private fun clear() {
        blessings = emptyMap()
    }

    private fun content(active: Map<DungeonBlessing, BlessingLevel>, inEditor: Boolean): HudContent? {
        val title = HudText.title("blessings")
        val selected = shown.value
        val lines = DungeonBlessing.entries.mapNotNull { kind ->
            val level = active[kind]?.takeIf { kind.label in selected } ?: return@mapNotNull null
            val displayLevel = if (showRomanNumerals.value) level.roman else level.value.toString()
            val color = if (colored.value) ARGB.opaque(colors.getValue(kind).value) else HudText.VALUE
            HudLine(listOf(HudSpan("${kind.label} $displayLevel", color)))
        }
        return when {
            lines.isNotEmpty() -> HudContent(listOf(title) + lines)
            hideWhenEmpty.value && !inEditor -> null
            else -> HudContent(listOf(title, HudLine(listOf(HudSpan("no blessings", HudText.MUTED)))))
        }
    }
}
