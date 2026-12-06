package dev.gsm.features.fishing

import dev.gsm.features.general.StyledLine
import net.minecraft.network.chat.Component

internal class LootShare(val heading: Component, val loot: Component?, val player: Component?)

internal object LootShareChat {
    private val pattern = Regex(
        """^\s*(?<heading>LOOT SHARE)!?(?: You received (?:an? )?(?<loot>.+?) (?:for assisting|from) (?:\[[^\]]+] )?(?<player>\w{1,16})(?: catching .+)?!)?""",
    )

    fun parse(message: Component): LootShare? {
        val line = StyledLine.of(message)
        val groups = pattern.find(line.text)?.groups ?: return null
        val heading = groups["heading"] ?: return null
        return LootShare(
            heading = line.slice(heading.range),
            loot = groups["loot"]?.takeUnless { it.value == UNNAMED_LOOT }?.let { line.slice(it.range) },
            player = groups["player"]?.let { line.slice(it.range) },
        )
    }

    private const val UNNAMED_LOOT = "loot"
}
