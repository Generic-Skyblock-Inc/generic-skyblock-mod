package dev.gsm.features.dungeons.blood

import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.repo.SkullTextures
import dev.gsm.features.dungeons.RoomTile
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.util.ARGB
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.monster.zombie.Zombie
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import java.util.Locale

internal class BloodCampHelper {
    private val tracker = BloodSpawnTracker()
    private var watcherId: Int? = null

    fun update(level: ClientLevel, player: LocalPlayer, bloodTiles: Set<RoomTile>, tick: Long) {
        val watcher = if (RoomTile.at(player.blockX, player.blockZ) in bloodTiles) watcher(level, bloodTiles) else null
        if (watcher == null) {
            tracker.clearHeads()
            return
        }
        val present = HashSet<Int>()
        val spawnArea = watcher.boundingBox.inflate(SPAWN_REACH)
        val stands = level.getEntitiesOfClass(ArmorStand::class.java, watcher.boundingBox.inflate(TRACK_RADIUS)) {
            it.isAlive && it.distanceToSqr(watcher) <= TRACK_RADIUS * TRACK_RADIUS
        }
        for (stand in stands) {
            if (!BloodSkulls.isMob(SkullTextures.headTextureHash(stand))) continue
            present += stand.id
            val atWatcher = spawnArea.intersects(stand.boundingBox)
            tracker.observe(stand.id, tick, stand.x, stand.y, stand.z, atWatcher) { player.hasLineOfSight(stand) }
        }
        tracker.retain(present)
    }

    fun onChat(line: String) = tracker.onChat(line)

    fun render(event: WorldRenderEvent, level: ClientLevel, color: Int, tick: Long) {
        val pending = tracker.pending(tick)
        if (pending.isEmpty()) return
        val stroke = ARGB.opaque(color)
        val camera = WorldRenderUtil.cameraPos(event.context)
        WorldRenderUtil.drawGizmos(event.context) {
            for ((id, spot) in pending) {
                if (level.getEntity(id)?.isAlive != true) continue
                val box = AABB.ofSize(Vec3(spot.x, spot.y + HEAD_HEIGHT, spot.z), BOX_SIZE, BOX_SIZE, BOX_SIZE)
                WorldRenderUtil.emitBox(this, box, stroke, ColorUtil.withAlpha(stroke, FILL_ALPHA))
                val seconds = ((spot.tick - tick) - event.tickDelta).coerceAtLeast(0f) * SECONDS_PER_TICK
                WorldRenderUtil.emitDistanceText(
                    this, camera, spot.x, box.maxY + TEXT_LIFT, spot.z, String.format(Locale.US, "%.1fs", seconds), stroke,
                )
            }
        }
    }

    fun clearHeads() = tracker.clearHeads()

    fun clear() {
        tracker.clear()
        watcherId = null
    }

    private fun watcher(level: ClientLevel, bloodTiles: Set<RoomTile>): Zombie? {
        (watcherId?.let { level.getEntity(it) } as? Zombie)?.takeIf { it.isAlive }?.let { return it }
        val found = level.entitiesForRendering().firstOrNull {
            it is Zombie && it.isAlive && RoomTile.at(it.blockX, it.blockZ) in bloodTiles && BloodSkulls.isWatcher(SkullTextures.headTextureHash(it))
        } as? Zombie
        watcherId = found?.id
        return found
    }

    private companion object {
        const val TRACK_RADIUS = 20.0
        const val SPAWN_REACH = 2.0
        const val BOX_SIZE = 1.0
        const val HEAD_HEIGHT = 2.0
        const val FILL_ALPHA = 0x30
        const val TEXT_LIFT = 0.4
        const val SECONDS_PER_TICK = 0.05f
    }
}
