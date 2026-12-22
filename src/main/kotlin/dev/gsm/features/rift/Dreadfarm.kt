package dev.gsm.features.rift

import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ParticlePacketTap
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.repo.SkullTextures
import dev.gsm.core.repo.SkyHanniRepo
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.render.WaypointParser.Position
import dev.gsm.features.rift.RiftLogic.Area
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.formatSecondsTenths
import dev.gsm.util.interpolatedBox
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import org.slf4j.LoggerFactory

@GsmFeature
internal object Dreadfarm : Feature(
    "dreadfarm", "Dreadfarm", "wilted berberis, volt moods and agaricus cap timer", Category.RIFT,
    setOf(SkyBlockIsland.RIFT), defaultEnabled = true,
) {
    private val berberis = toggle("wilted_berberis", "Wilted Berberis Helper", true).describedAs("hold the farming wand")
    private val voltMood = toggle("volt_mood", "Volt Mood Highlight", true)
    private val voltLightning = toggle("volt_lightning", "Volt Lightning Range", true)
    private val agaricusCap = toggle("agaricus_cap", "Agaricus Cap Timer", true).describedAs("look at a brown agaricus cap with the farming wand")

    private data class VoltView(val entity: LivingEntity, val state: VoltMood.State)

    private val logger = LoggerFactory.getLogger("GSM Dreadfarm")
    private val particleTap = ParticlePacketTap(logger, "Wilted Berberis")
    private val berberisTracker = BerberisTracker()
    private val voltCharges = VoltCharges()
    private val agaricus = AgaricusCap()
    private var ticks = 0

    @Volatile
    private var holdingWand = false

    @Volatile
    private var berberisSpots = emptyList<BerberisTracker.Spot>()

    @Volatile
    private var volts = emptyList<VoltView>()

    init {
        listen<ClientTickEvent>(GsmMod.events) { tick(it.client) }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> { clearWorld() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clearWorld() }
    }

    override fun onDisable() = clearWorld()

    private fun clearWorld() {
        particleTap.detach()
        berberisTracker.reset()
        voltCharges.reset()
        agaricus.reset()
        berberisSpots = emptyList()
        volts = emptyList()
        holdingWand = false
        ticks = 0
    }

    private fun tick(client: Minecraft) {
        val level = client.level ?: return
        val player = client.player ?: return
        if (ticks++ % SCAN_INTERVAL != 0) return
        val area = Area.of(GsmMod.skyBlock.area)
        val now = nowMs()
        holdingWand = SkyBlockItemUtil.metadata(player.mainHandItem).id == FARMING_WAND
        if (berberis.value) startParticleTap(client, level) else particleTap.detach()
        berberisSpots = if (berberis.value && area == Area.DREADFARM && holdingWand) {
            berberisTracker.spots(now).filter { it.point.distanceSq(ParticlePoint(player.x, player.y, player.z)) <= BERBERIS_RANGE_SQ }
        } else emptyList()
        volts = if ((voltMood.value || voltLightning.value) && area == Area.DREADFARM) scanVolts(level, player, now) else emptyList()
        updateAgaricus(client, area)
    }

    private fun startParticleTap(client: Minecraft, level: ClientLevel) {
        particleTap.attach(client) { packet, isCurrent ->
            if (packet.particle.type != ParticleTypes.FIREWORK) return@attach
            val point = ParticlePoint(packet.x, packet.y, packet.z)
            client.execute {
                if (client.level !== level || !isCurrent() || !enabled || GsmMod.skyBlock.island != SkyBlockIsland.RIFT) return@execute
                if (berberis.value && Area.of(GsmMod.skyBlock.area) == Area.DREADFARM && holdingWand) berberisTracker.onFirework(point, nowMs())
            }
        }
    }

    private fun scanVolts(level: ClientLevel, player: LocalPlayer, now: Long): List<VoltView> {
        val skulls = SkyHanniRepo.skulls.value ?: return emptyList()
        val found = level.getEntitiesOfClass(ArmorStand::class.java, player.boundingBox.inflate(ENTITY_RANGE)) { it.isAlive }
            .mapNotNull { stand ->
                val hash = SkullTextures.headTextureHash(stand) ?: return@mapNotNull null
                val state = VoltMood.State.entries.firstOrNull { skulls.matches(it.skullKey, hash) } ?: return@mapNotNull null
                voltCharges.update(stand.id, state, stand.distanceToSqr(player), now)
                if (player.hasLineOfSight(stand)) VoltView(stand, state) else null
            }
        voltCharges.retain(found.mapTo(HashSet()) { it.entity.id })
        return found
    }

    private fun updateAgaricus(client: Minecraft, area: Area?) {
        if (!agaricusCap.value || (area != Area.DREADFARM && area != Area.WEST_VILLAGE) || !holdingWand) {
            agaricus.reset()
            return
        }
        val level = client.level ?: return
        val player = client.player ?: return
        agaricus.position?.let { cap ->
            val state = level.getBlockState(BlockPos(cap.x, cap.y, cap.z))
            val distSq = player.distanceToSqr(cap.x + 0.5, cap.y + 0.5, cap.z + 0.5)
            if (distSq > AGARICUS_CLEAR_RANGE_SQ || (!state.`is`(Blocks.BROWN_MUSHROOM) && !state.`is`(Blocks.RED_MUSHROOM))) {
                agaricus.reset()
            }
        }
        val hit = client.hitResult as? BlockHitResult ?: return
        val state = level.getBlockState(hit.blockPos)
        val target = Position(hit.blockPos.x, hit.blockPos.y, hit.blockPos.z)
        when {
            state.`is`(Blocks.BROWN_MUSHROOM) -> agaricus.observe(target, brown = true, nowMs())
            state.`is`(Blocks.RED_MUSHROOM) -> agaricus.observe(target, brown = false, nowMs())
        }
    }

    private fun render(event: WorldRenderEvent) {
        val spots = berberisSpots
        val voltViews = volts
        val cap = agaricus.position
        if (spots.isEmpty() && voltViews.isEmpty() && cap == null) return
        val camera = WorldRenderUtil.cameraPos(event.context)
        val now = nowMs()
        WorldRenderUtil.drawGizmos(event.context) {
            for (spot in spots) {
                val (x, _, z) = spot.point
                val box = AABB(x - 0.4, spot.groundY - 0.1, z - 0.4, x + 0.4, spot.groundY + 0.9, z + 0.4)
                val color = if (spot.settled) BERBERIS_COLOR else MOVING_COLOR
                WorldRenderUtil.emitBox(this, box, color, ColorUtil.withAlpha(color, 0x50))
                if (spot.settled) WorldRenderUtil.emitDistanceText(this, camera, x, spot.groundY + 1.4, z, "Wilted Berberis", color)
            }
            for ((entity, state) in voltViews) {
                if (!entity.isAlive) continue
                if (voltMood.value) {
                    WorldRenderUtil.emitBox(this, entity.interpolatedBox(event.tickDelta, inflate = 0.1), state.color,
                        ColorUtil.withAlpha(state.color, 0x30))
                }
                if (!voltLightning.value || state != VoltMood.State.LIGHTNING) continue
                val position = entity.getPosition(event.tickDelta)
                WorldRenderUtil.emitCircle(this, position.x, position.y, position.z, VoltMood.LIGHTNING_RANGE, CIRCLE_SEGMENTS, state.color)
                voltCharges.remainingMs(entity.id, now)?.let { left ->
                    WorldRenderUtil.emitDistanceText(this, camera, position.x, position.y + entity.bbHeight + 0.8, position.z,
                        "lightning ${formatSecondsTenths(left)}", state.color)
                }
            }
            if (cap != null) {
                val label = agaricus.elapsedMs(now)?.let(::formatSecondsTenths) ?: "click!"
                val color = if (agaricus.ripe) RIPE_COLOR else GROWING_COLOR
                WorldRenderUtil.emitDistanceText(this, camera, cap.x + 0.5, cap.y + 1.1, cap.z + 0.5, label, color)
            }
        }
    }

    private const val FARMING_WAND = "FARMING_WAND"
    private const val SCAN_INTERVAL = 4
    private const val ENTITY_RANGE = 32.0
    private const val BERBERIS_RANGE_SQ = 400.0
    private const val AGARICUS_CLEAR_RANGE_SQ = 144.0
    private const val CIRCLE_SEGMENTS = 48
    private const val BERBERIS_COLOR = 0xFFFFFF55.toInt()
    private const val MOVING_COLOR = 0xFFFFFFFF.toInt()
    private const val RIPE_COLOR = 0xFFAA0000.toInt()
    private const val GROWING_COLOR = 0xFF55FFFF.toInt()
}
