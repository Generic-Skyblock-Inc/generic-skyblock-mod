package dev.gsm.features.mining

import dev.gsm.GsmMod
import dev.gsm.core.event.BlockUpdateEvent
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ParticlePacketTap
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.SoundEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.render.WaypointParser.Position
import dev.gsm.ui.hud.HudText
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ColorUtil
import dev.gsm.util.GizmoDepth
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import org.slf4j.LoggerFactory

@GsmFeature
internal object PowderChests : Feature(
    "powder_chests", "Powder Chests", "highlights treasure chests while powder mining",
    Category.MINING, setOf(SkyBlockIsland.CRYSTAL_HOLLOWS),
) {
    private val color = color("color", "Color", 0xFFFFAA00.toInt())
    private val lockPickHelper = toggle("lock_pick_helper", "Highlight Lock Pick Spot", true)
    private val chestTimer = toggle("chest_timer", "Chest Despawn Timer", true)

    private val logger = LoggerFactory.getLogger("GSM Treasure Chests")
    private val particleTap = ParticlePacketTap(logger, "treasure chest")
    private val tracker = PowderChestsLogic.Tracker()
    private val lockPicks = PowderChestsLogic.LockPicks()
    private var ticks = 0

    @Volatile
    private var shown = emptyList<Position>()

    init {
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar) return@listen
            if (PowderChestsLogic.isChestUncovered(event.plain)) {
                val now = nowMs()
                tracker.uncovered(now)
                if (!lockPicks.isActive(now)) lockPicks.restart()
                ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP, pitch = 1.5f)
            } else if (PowderChestsLogic.isChestPicked(event.plain)) {
                val removed = targetedChest(shown)?.let(tracker::remove)
                    ?: Minecraft.getInstance().player?.blockPosition()?.let { tracker.removeNearest(position(it)) }
                    ?: false
                if (removed) shown = tracker.active.toList()
            }
        }
        listen<BlockUpdateEvent>(GsmMod.events) { event ->
            if (event.newState.`is`(Blocks.CHEST) && !event.oldState.`is`(Blocks.CHEST)) tracker.appeared(position(event.pos), nowMs())
        }
        listen<SoundEvent>(GsmMod.events, handler = ::onSound)
        listen<ClientTickEvent>(GsmMod.events) { event ->
            val level = event.client.level ?: return@listen
            val player = event.client.player ?: return@listen
            if (lockPickHelper.value) startParticleTap(event.client, level) else stopParticleTap()
            tracker.tick()
            var changed = false
            if (tracker.searching) changed = tracker.claim(position(player.blockPosition()))
            if (++ticks % PRUNE_INTERVAL == 0) {
                val now = nowMs()
                changed = tracker.prune { tracker.timeLeft(it, now) != null && isChest(level, it) } || changed
            }
            if (changed) shown = tracker.active.toList()
        }
        listen<WorldRenderEvent>(GsmMod.events) { event ->
            val chests = shown
            if (chests.isEmpty()) return@listen
            val argb = color.value
            val target = if (lockPickHelper.value) targetedChest(chests) else null
            val spot = target?.let { lockPicks.nextSpot(center(it), nowMs()) }
            val progress = target?.let { lockPicks.progress() }
            val now = nowMs()
            val camera = WorldRenderUtil.cameraPos(event.context)
            WorldRenderUtil.drawGizmos(event.context, GizmoDepth.THROUGH_WALLS) {
                for (chest in chests) {
                    WorldRenderUtil.emitBlockBox(this, chest.x, chest.y, chest.z, argb, ColorUtil.withAlpha(argb, 0x30))
                    val left = if (chestTimer.value) tracker.timeLeft(chest, now) else null
                    if (left != null && (chest != target || progress == null)) {
                        WorldRenderUtil.emitDistanceText(this, camera, chest.x + 0.5, chest.y + 1.5, chest.z + 0.5,
                            "${(left + 999) / 1000}s", timerColor(left))
                    }
                }
                if (target != null && progress != null) {
                    WorldRenderUtil.emitDistanceText(this, camera, target.x + 0.5, target.y + 1.5, target.z + 0.5, progress, argb)
                }
            }
            if (spot != null) {
                val box = AABB.ofSize(spot, LOCK_SPOT_SIZE, LOCK_SPOT_SIZE, LOCK_SPOT_SIZE)
                val player = Minecraft.getInstance().player
                val aimed = player != null && run {
                    val eye = player.getEyePosition(event.tickDelta)
                    box.clip(eye, eye.add(player.getViewVector(event.tickDelta).scale(LOCK_AIM_RANGE))).isPresent
                }
                val spotColor = if (aimed) HudText.GREEN else argb
                WorldRenderUtil.drawGizmos(event.context) {
                    WorldRenderUtil.emitBox(this, box, spotColor, ColorUtil.withAlpha(spotColor, 0x80))
                }
            }
        }
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
    }

    override fun onDisable() = clear()

    private fun onSound(event: SoundEvent) {
        if (!lockPickHelper.value || shown.isEmpty()) return
        val sound = PowderChestsLogic.lockSound(event.sound.identifier.toString(), event.sound.pitch) ?: return
        if (targetedChest(shown) != null) lockPicks.heard(sound, lookingAtChest = true)
    }

    private fun timerColor(left: Long): Int = when {
        left > 30_000 -> HudText.GREEN
        left > 10_000 -> HudText.YELLOW
        else -> HudText.RED
    }

    private fun targetedChest(chests: List<Position>): Position? {
        val hit = Minecraft.getInstance().hitResult as? BlockHitResult ?: return null
        if (hit.type != HitResult.Type.BLOCK) return null
        return position(hit.blockPos).takeIf { it in chests }
    }

    private fun center(chest: Position) = Vec3(chest.x + 0.5, chest.y + 0.5, chest.z + 0.5)

    private fun startParticleTap(client: Minecraft, level: ClientLevel) {
        particleTap.attach(client) { packet, isCurrent ->
            if (packet.particle.type == ParticleTypes.CRIT) {
                val position = Vec3(packet.x, packet.y, packet.z)
                client.execute {
                    if (client.level === level && isCurrent()) lockPicks.spark(position, nowMs())
                }
            }
        }
    }

    private fun stopParticleTap() = particleTap.detach()

    private fun isChest(level: ClientLevel, chest: Position): Boolean {
        val pos = BlockPos(chest.x, chest.y, chest.z)
        return !level.hasChunk(pos.x shr 4, pos.z shr 4) || level.getBlockState(pos).`is`(Blocks.CHEST)
    }

    private fun position(pos: BlockPos) = Position(pos.x, pos.y, pos.z)

    private fun clear() {
        stopParticleTap()
        tracker.clear()
        lockPicks.clear()
        ticks = 0
        shown = emptyList()
    }

    private const val PRUNE_INTERVAL = 10
    private const val LOCK_SPOT_SIZE = 0.2
    private const val LOCK_AIM_RANGE = 8.0
}
