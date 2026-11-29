package dev.gsm.features.mining

import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.mining.MiningWaypointRender.Mark

internal object CommissionWaypoints : Feature(
    "commission_waypoints", "Commission Waypoints", "marks your active commissions", Category.MINING,
    setOf(SkyBlockIsland.DWARVEN_MINES, SkyBlockIsland.GLACITE_TUNNELS),
) {
    private val dwarven = group(SHOW) { toggle("dwarven", "Dwarven Mines", true) }
    private val glacite = group(SHOW) { toggle("glacite", "Glacite Tunnels", true) }
    private val emissaries = group(SHOW) {
        toggle("emissaries", "Emissaries", true).describedAs("shows emissaries once a commission is done")
    }
    private val baseCamp = group(SHOW) { toggle("base_camp", "Base camp", true) }
    private val beacon = group(LOOK) { toggle("beacon", "Beacon line", true) }

    @Volatile
    private var marks = emptyList<Mark>()

    init {
        listen<ClientTickEvent>(GsmMod.events) { refresh() }
        listen<WorldRenderEvent>(GsmMod.events) { event ->
            MiningWaypointRender.render(event, marks, MiningWaypointRender.Style.LABEL, beacon.value)
        }
        GsmMod.events.subscribe<WorldChangeEvent> { marks = emptyList() }
    }

    override fun onDisable() {
        marks = emptyList()
    }

    private fun refresh() {
        val state = GsmMod.skyBlock
        val region = CommissionWaypointsLogic.region(state.island, state.area)
        val shown = when (region) {
            CommissionWaypointsLogic.Region.DWARVEN -> dwarven.value
            CommissionWaypointsLogic.Region.GLACITE -> glacite.value
            null -> false
        }
        marks = if (region == null || !shown) emptyList()
        else CommissionWaypointsLogic.spots(state.commissions, region, baseCamp.value, emissaries.value)
            .map { Mark(it.position, it.label, it.color) }
    }

    private const val SHOW = "Show"
    private const val LOOK = "Rendering"
}
