package dev.gsm.features.dungeons.blood

import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.features.dungeons.RoomTile
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.util.ARGB
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.player.Player
import net.minecraft.world.phys.AABB
import java.util.Locale

internal class BloodCampHelper {
    private val tracker = BloodMobTracker()
    private var tick = 0L

    fun update(level: ClientLevel, player: LocalPlayer, bloodTiles: Set<RoomTile>, teammates: Set<String>, tick: Long) {
        this.tick = tick
        val present = HashSet<Int>()
        val pos = BlockPos.MutableBlockPos()
        for (entity in level.entitiesForRendering()) {
            if (entity !is LivingEntity || entity is ArmorStand || entity === player || !entity.isAlive) continue
            if (entity is Player && entity.gameProfile.name().lowercase() in teammates) continue
            if (RoomTile.at(entity.blockX, entity.blockZ) !in bloodTiles) continue
            present += entity.id
            if (!player.hasLineOfSight(entity)) continue
            tracker.observe(entity.id, MotionSample(tick, entity.x, entity.y, entity.z)) { x, y, z ->
                pos.set(x, y, z)
                !level.getBlockState(pos).getCollisionShape(level, pos).isEmpty
            }
        }
        tracker.retain(present)
    }

    fun render(event: WorldRenderEvent, level: ClientLevel, color: Int) {
        val pending = tracker.pending(tick)
        if (pending.isEmpty()) return
        val stroke = ARGB.opaque(color)
        val camera = WorldRenderUtil.cameraPos(event.context)
        WorldRenderUtil.drawGizmos(event.context) {
            for ((id, landing) in pending) {
                val entity = level.getEntity(id) ?: continue
                val half = entity.bbWidth / 2.0
                val box = AABB(landing.x - half, landing.y, landing.z - half, landing.x + half, landing.y + entity.bbHeight, landing.z + half)
                WorldRenderUtil.emitBox(this, box, stroke, ColorUtil.withAlpha(stroke, FILL_ALPHA))
                val seconds = ((landing.tick - tick) - event.tickDelta).coerceAtLeast(0f) * SECONDS_PER_TICK
                WorldRenderUtil.emitDistanceText(
                    this, camera, landing.x, box.maxY + TEXT_LIFT, landing.z, String.format(Locale.US, "%.1fs", seconds), stroke,
                )
            }
        }
    }

    fun clear() {
        tracker.clear()
        tick = 0L
    }

    private companion object {
        const val FILL_ALPHA = 0x30
        const val TEXT_LIFT = 0.4
        const val SECONDS_PER_TICK = 0.05f
    }
}
