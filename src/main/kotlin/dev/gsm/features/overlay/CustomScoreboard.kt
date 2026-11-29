package dev.gsm.features.overlay

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ScoreboardUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.ui.hud.HudContent
import dev.gsm.ui.hud.HudManager
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements

internal object CustomScoreboard : Feature(
    "custom_scoreboard", "Custom Scoreboard", "replaces the sidebar with a cleaner one", Category.GENERAL,
) {
    private val display = hud("hud", "Custom Scoreboard", HudBounds(x = -4f, y = 0f, anchor = HudAnchor.CENTER_RIGHT))
    private val entries = multiSelect("entries", "Entries", ScoreboardEntry.entries.map { it.label },
        ScoreboardEntry.entries.filter { it != ScoreboardEntry.FOOTER }.mapTo(linkedSetOf()) { it.label })
    private val compactPurse = toggle("compact_purse", "Compact purse")
    private val gaps = toggle("gaps", "Blank line between groups", true)
    private val hideVanilla = toggle("hide_vanilla", "Hide vanilla sidebar", true)

    private val previewBoard = ScoreboardParser.parse("SKYBLOCK", listOf(
        "11/29/26 m12AB", "", "Late Winter 12th", "9:40pm ☀", "⏣ Village", "",
        "Purse: 12,345,678", "Bits: 2,450", "", "Objective", "Talk to the Elizabeth", "",
        "Slayer Quest", "Revenant Horror IV", "(1,234/2,400) Combat XP", "", "www.hypixel.net",
    ))
    private var board: ScoreboardParser.Board? = null
    private var cachedBoard: ScoreboardParser.Board? = null
    private var cachedOptions: ScoreboardParser.Options? = null
    private var cachedSelection: Set<String>? = null
    private var cachedContent: HudContent? = null

    init {
        listen<ScoreboardUpdateEvent>(GsmMod.events) { board = ScoreboardParser.parse(it.title, it.lines) }
        GsmMod.events.subscribe<WorldChangeEvent> { board = null }
        HudManager.registerCustomHud(this, display) { preview ->
            when {
                preview -> content(previewBoard)
                !GsmMod.skyBlock.inSkyBlock -> null
                else -> board?.let(::content)
            }
        }
        HudElementRegistry.replaceElement(VanillaHudElements.SCOREBOARD) { vanilla ->
            HudElement { graphics, delta -> if (!hidesVanilla()) vanilla.extractRenderState(graphics, delta) }
        }
    }

    override fun onDisable() {
        board = null
        cachedBoard = null
        cachedContent = null
    }

    override fun onEnable() {
        val state = GsmMod.skyBlock
        if (state.inSkyBlock) board = ScoreboardParser.parse("SKYBLOCK", state.scoreboardLines)
    }

    private fun hidesVanilla(): Boolean = enabled && hideVanilla.value && GsmMod.skyBlock.inSkyBlock && board != null

    private fun content(board: ScoreboardParser.Board): HudContent? {
        val selected = entries.value
        val previous = cachedOptions
        val options = if (previous != null && selected === cachedSelection &&
            previous.compactPurse == compactPurse.value && previous.gaps == gaps.value
        ) previous else ScoreboardParser.Options(
            ScoreboardEntry.entries.filterTo(mutableSetOf()) { it.label in selected }, compactPurse.value, gaps.value,
        )
        if (board !== cachedBoard || options !== previous) {
            cachedBoard = board
            cachedOptions = options
            cachedSelection = selected
            cachedContent = ScoreboardParser.content(board, options)
        }
        return cachedContent
    }
}
