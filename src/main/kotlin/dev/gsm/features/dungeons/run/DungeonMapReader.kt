package dev.gsm.features.dungeons.run

import dev.gsm.features.dungeons.DungeonMapParser
import dev.gsm.features.dungeons.DungeonMapRoom
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.component.DataComponents
import net.minecraft.world.item.Items
import net.minecraft.world.level.saveddata.maps.MapId

internal class DungeonMapReader {
    private class Cached(val id: MapId, val colors: ByteArray, val rooms: List<DungeonMapRoom>)

    private var cached: Cached? = null

    fun rooms(level: ClientLevel, player: LocalPlayer): List<DungeonMapRoom> {
        val stack = player.inventory.getItem(MAP_SLOT)
        val id = if (stack.`is`(Items.FILLED_MAP)) stack.get(DataComponents.MAP_ID) else null
        if (id == null) return cached?.rooms.orEmpty()
        if (cached?.id != id) cached = null
        val map = level.getMapData(id) ?: return cached?.rooms.orEmpty()
        val previous = cached
        if (previous == null || !previous.colors.contentEquals(map.colors)) {
            val colors = map.colors.copyOf()
            cached = Cached(id, colors, DungeonMapParser.parse(colors)?.rooms.orEmpty())
        }
        return cached?.rooms.orEmpty()
    }

    fun clear() {
        cached = null
    }

    private companion object {
        const val MAP_SLOT = 8
    }
}
