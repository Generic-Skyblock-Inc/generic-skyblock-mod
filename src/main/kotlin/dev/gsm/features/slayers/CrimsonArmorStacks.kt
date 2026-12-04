package dev.gsm.features.slayers

import dev.gsm.GsmMod
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.ActionbarParser
import dev.gsm.features.slayers.CrimsonArmorStacksLogic.Stack
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.util.nowMs

@GsmFeature
internal object CrimsonArmorStacks : Feature(
    "crimson_armor_stacks", "Crimson Armor Stacks", "dominus, hydra strike, arcane vision and fervor stacks", Category.SLAYERS,
) {
    private val hud = hud("crimson_stacks_hud", "Armor Stacks", HudBounds(x = 8f, y = 162f), listOf("dominus: 10 ᝐ"))

    private var stacks = emptyMap<Stack, Int>()
    private var seenAtMs = 0L

    init {
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (!event.actionbar || !GsmMod.skyBlock.inSkyBlock) return@listen
            if (ActionbarParser.parse(event.plain).health == null) return@listen
            stacks = CrimsonArmorStacksLogic.parse(event.plain)
            seenAtMs = nowMs()
        }
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        HudManager.registerLineHud(this, hud, preview = ::previewLines, lines = ::hudLines)
    }

    override fun onDisable() = clear()

    private fun clear() {
        stacks = emptyMap()
        seenAtMs = 0L
    }

    private fun previewLines(): List<HudLine> = listOf(CrimsonArmorStacksLogic.line(Stack.DOMINUS, 10))

    private fun hudLines(): List<HudLine> {
        if (nowMs() - seenAtMs > CrimsonArmorStacksLogic.STALE_MS) return emptyList()
        return stacks.entries.sortedBy { it.key.ordinal }.map { (stack, count) -> CrimsonArmorStacksLogic.line(stack, count) }
    }
}
