package dev.gsm.ui.hud

import dev.gsm.core.feature.Category
import dev.gsm.core.skyblock.SkyBlockIsland

internal sealed interface HudWorld {
    val label: String

    fun shows(widget: HudWidget): Boolean

    data object Everywhere : HudWorld {
        override val label = "Everywhere"

        override fun shows(widget: HudWidget) = widget.islands.isEmpty()
    }

    data class Islands(
        override val label: String,
        val islands: Set<SkyBlockIsland>,
        val unboundCategory: Category? = null,
    ) : HudWorld {
        override fun shows(widget: HudWidget) =
            if (widget.islands.isEmpty()) unboundCategory != null && widget.feature.category == unboundCategory
            else widget.islands.any(islands::contains)
    }

    companion object {
        val DUNGEONS = Islands("Dungeons", setOf(SkyBlockIsland.CATACOMBS, SkyBlockIsland.DUNGEON_HUB), Category.DUNGEONS)
        val CRIMSON_ISLE = Islands(
            SkyBlockIsland.CRIMSON_ISLE.displayName, setOf(SkyBlockIsland.CRIMSON_ISLE, SkyBlockIsland.KUUDRA), Category.CRIMSON,
        )
        private val groups = listOf(DUNGEONS, CRIMSON_ISLE)

        fun of(island: SkyBlockIsland): Islands =
            groups.firstOrNull { island in it.islands } ?: Islands(island.displayName, setOf(island))

        fun available(widgets: Collection<HudWidget>): List<HudWorld> {
            val islandWorlds = (groups + widgets.flatMap { it.islands }.map(::of)).distinct().sortedBy { it.label }
            return (listOf(Everywhere) + islandWorlds).filter { world -> widgets.any(world::shows) }
        }

        fun here(island: SkyBlockIsland?, widgets: Collection<HudWidget>): HudWorld =
            island?.let(::of)?.takeIf { it in available(widgets) } ?: Everywhere

        fun containing(widget: HudWidget, widgets: Collection<HudWidget>): HudWorld? =
            available(widgets).firstOrNull { it.shows(widget) }
    }
}
