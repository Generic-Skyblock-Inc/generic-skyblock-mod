package dev.gsm.features.events.diana

import net.minecraft.world.phys.Vec3

internal object DianaWarps {
    data class Warp(val name: String, val pos: Vec3)

    val all = listOf(
        Warp("hub", Vec3(0.5, 77.0, -0.5)),
        Warp("castle", Vec3(-250.0, 130.0, 45.0)),
        Warp("wizard", Vec3(44.5, 119.0, 93.5)),
        Warp("crypt", Vec3(-160.5, 62.0, -106.5)),
        Warp("stonks", Vec3(-36.5, 70.0, -81.5)),
        Warp("da", Vec3(91.5, 75.0, 173.5)),
        Warp("taylor", Vec3(29.5, 73.0, -41.5)),
        Warp("museum", Vec3(29.5, 72.0, 1.5)),
    )
    val names = all.map(Warp::name)

    fun best(target: Vec3, player: Vec3, allowed: Set<String>): Warp? {
        val warp = all.filter { it.name in allowed }.minByOrNull { it.pos.distanceTo(target) } ?: return null
        return warp.takeIf { it.pos.distanceTo(target) + WARP_COST_BLOCKS < player.distanceTo(target) }
    }

    private const val WARP_COST_BLOCKS = 20.0
}
