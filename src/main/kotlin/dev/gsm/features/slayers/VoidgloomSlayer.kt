package dev.gsm.features.slayers

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.slayers.SlayerBossLogic.Family
import dev.gsm.features.slayers.SlayerBossLogic.MECHANIC_RANGE
import dev.gsm.features.slayers.SlayerBossLogic.Mechanic
import dev.gsm.features.slayers.SlayerFight.Highlight
import dev.gsm.features.slayers.SlayerFight.Shape
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.sounds.SoundEvents
import net.minecraft.util.ARGB
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.entity.BeaconBlockEntity
import net.minecraft.world.level.chunk.status.ChunkStatus
import net.minecraft.world.phys.Vec3
import java.util.Locale
import kotlin.math.abs

@GsmFeature
internal object VoidgloomSlayer : SlayerFightFeature(
    "voidgloom_slayer", "Voidgloom", "beacon alerts and lazer timer", defaultEnabled = true,
    islands = setOf(SkyBlockIsland.THE_END),
) {
    private const val BEACON_SCAN_INTERVAL_MS = 350L
    private const val BEACON_DURATION_MS = 5_000L
    private const val NUKEKUBI_COLOR = 0xFFFF4CE8.toInt()
    private const val LAZER_SCAN_INTERVAL_TICKS = 3
    private const val LAZER_TEXT_COLOR = 0xFF55FFFF.toInt()

    private val beaconAlerts = toggle("voidgloom_helpers", "Beacon and Nukekubi Alerts", true)
    private val beaconColor = color("beacon_color", "Beacon Color", 0xFF49F5FF.toInt())
    private val lazerTimer = toggle("lazer_timer", "Lazer Phase Timer")

    private val beaconHighlight = Highlight(Shape.SKULL) { beaconColor.value.takeIf { enabled && beaconAlerts.value } }
    private val nukekubiHighlight = Highlight(Shape.SKULL) { NUKEKUBI_COLOR.takeIf { enabled && beaconAlerts.value } }

    private data class BeaconScan(val atMs: Long, val center: Vec3, val blocks: Set<BlockPos>)
    private data class LazerTarget(val boss: LivingEntity, val remainingMs: Long)

    private var carriedBeacon = false
    private var lastBeaconScan: BeaconScan? = null
    private var lastFlyingBeacon: Vec3? = null
    private var lastGlyphSignalMs: Long? = null
    private var glyphAlertMs: Long? = null
    private val placedBeacons = mutableMapOf<BlockPos, Long>()
    private val lazer = SlayerHelpersLogic.LazerTimer()
    private var lazerScanDelay = 0

    @Volatile
    private var beaconTargets = emptyList<BlockPos>()

    @Volatile
    private var lazerTarget: LazerTarget? = null

    init {
        listen<ChatMessageEvent>(GsmMod.events, handler = ::onChat)
        listen<ClientTickEvent>(GsmMod.events) { event -> scanLazer(event.client) }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
    }

    private fun onChat(event: ChatMessageEvent) {
        if (event.actionbar || !GsmMod.skyBlock.inSkyBlock || SlayerFight.spawnedAtMs == null) return
        if (SlayerFight.lastQuestFamily != Family.VOIDGLOOM || !beaconAlerts.value) return
        if (Mechanic.BEACON !in SlayerBossLogic.mechanics(event.plain, Family.VOIDGLOOM)) return
        val now = nowMs()
        lastGlyphSignalMs = now
        announceBeacon(now)
    }

    override fun mechanicsScanned(scan: SlayerFight.BossScan) {
        if (scan.family != Family.VOIDGLOOM) return
        if (!beaconAlerts.value) {
            clearBeacons()
            return
        }
        val enderman = scan.boss.body?.let { EntityTypes.ENDERMAN.tryCast(it) }
        val hasBeacon = enderman?.carriedBlock?.`is`(Blocks.BEACON) == true
        val thrown = enderman != null && carriedBeacon && !hasBeacon
        carriedBeacon = hasBeacon
        var flying: ArmorStand? = null
        var nearestFlight = Double.POSITIVE_INFINITY
        for (stand in scan.stands) {
            val distance = stand.distanceToSqr(scan.origin)
            if (distance > MECHANIC_RANGE * MECHANIC_RANGE) continue
            val mechanics = scan.tagOf(stand)?.classification?.mechanics.orEmpty()
            if (Mechanic.BEACON in mechanics || stand.getItemBySlot(EquipmentSlot.HEAD).`is`(Items.BEACON)) {
                scan.highlights[stand] = beaconHighlight
                if (distance < nearestFlight) {
                    flying = stand
                    nearestFlight = distance
                }
            } else if (Mechanic.NUKEKUBI in mechanics || SlayerFight.skullMechanic(stand) == Mechanic.NUKEKUBI) {
                scan.highlights[stand] = nukekubiHighlight
            }
        }
        val newFlight = flying != null && lastFlyingBeacon == null
        if (thrown || flying != null) lastGlyphSignalMs = scan.now
        if (flying != null) lastFlyingBeacon = flying.position()

        val recentlyThrown = lastGlyphSignalMs?.let { scan.now - it < 2_000L } == true
        val placed = updatePlacedBeacons(scan.level, scan.origin, scan.now, recentlyThrown)
        if (thrown || newFlight || placed) announceBeacon(scan.now)
        if (!recentlyThrown) lastFlyingBeacon = null
        beaconTargets = placedBeacons.keys.toList()
    }

    override fun bossLost() = clearBeacons()

    override fun fightCleared() = clearBeacons()

    override fun worldCleared() {
        lazer.reset()
        lazerScanDelay = 0
        lazerTarget = null
    }

    private fun updatePlacedBeacons(level: ClientLevel, origin: Vec3, now: Long, recentlyThrown: Boolean): Boolean {
        placedBeacons.entries.removeIf { (_, expiry) -> now >= expiry }
        val previous = lastBeaconScan
        if (previous != null && now - previous.atMs < BEACON_SCAN_INTERVAL_MS) return false
        val blocks = beaconBlocks(level, origin)
        var placed = false
        for (pos in blocks) {
            if (pos in placedBeacons || pos in previous?.blocks.orEmpty()) continue
            val center = Vec3.atCenterOf(pos)
            val previouslyInRange = previous != null && center.distanceToSqr(previous.center) <= MECHANIC_RANGE * MECHANIC_RANGE
            val nearFlight = recentlyThrown && lastFlyingBeacon?.let { center.distanceToSqr(it) <= 36.0 } == true
            if (recentlyThrown && (previouslyInRange || nearFlight)) {
                placedBeacons[pos] = now + BEACON_DURATION_MS
                placed = true
            }
        }
        lastBeaconScan = BeaconScan(now, origin, blocks)
        placedBeacons.keys.retainAll(blocks)
        return placed
    }

    private fun beaconBlocks(level: ClientLevel, center: Vec3): Set<BlockPos> {
        val min = BlockPos.containing(center.add(-MECHANIC_RANGE, 0.0, -MECHANIC_RANGE))
        val max = BlockPos.containing(center.add(MECHANIC_RANGE, 0.0, MECHANIC_RANGE))
        return buildSet {
            for (x in (min.x shr 4)..(max.x shr 4)) {
                for (z in (min.z shr 4)..(max.z shr 4)) {
                    val chunk = level.chunkSource.getChunk(x, z, ChunkStatus.FULL, false) ?: continue
                    for ((pos, entity) in chunk.blockEntities) {
                        if (entity is BeaconBlockEntity && Vec3.atCenterOf(pos).distanceToSqr(center) <= MECHANIC_RANGE * MECHANIC_RANGE) {
                            add(pos)
                        }
                    }
                }
            }
        }
    }

    private fun announceBeacon(now: Long) {
        val last = glyphAlertMs
        if (last != null && now - last < BEACON_DURATION_MS + 1_000L) return
        glyphAlertMs = now
        PopupManager.banner("BEACON!", "Yang Glyph", accentColor = ARGB.opaque(beaconColor.value),
            durationMs = 2_000, sound = SoundEvents.NOTE_BLOCK_PLING.value(), tag = "slayer_beacon")
    }

    private fun clearBeacons() {
        carriedBeacon = false
        lastBeaconScan = null
        lastFlyingBeacon = null
        lastGlyphSignalMs = null
        glyphAlertMs = null
        placedBeacons.clear()
        beaconTargets = emptyList()
    }

    private fun scanLazer(client: Minecraft) {
        val now = nowMs()
        val level = client.level
        val player = client.player
        val family = SlayerFight.spawnedFamily
        if (level == null || player == null || !GsmMod.skyBlock.inSkyBlock || family == null) {
            lazer.reset()
            lazerTarget = null
            return
        }
        if (lazerScanDelay > 0) {
            lazerScanDelay--
            lazerTarget = lazerTarget?.let { lazerTargetOf(it.boss, now) }
            return
        }
        lazerScanDelay = LAZER_SCAN_INTERVAL_TICKS - 1
        if (family != Family.VOIDGLOOM || !lazerTimer.value) {
            lazer.reset()
            lazerTarget = null
            return
        }
        val nearby = SlayerFight.nearbyEntities(level, player)
        val stands = nearby.filterIsInstance<ArmorStand>().filter { it.hasCustomName() }
        val boss = ownedVoidgloom(nearby, stands, player.gameProfile.name)
        lazer.update(boss?.vehicle is ArmorStand, now)
        lazerTarget = boss?.let { lazerTargetOf(it, now) }
    }

    private fun lazerTargetOf(boss: LivingEntity, now: Long): LazerTarget? =
        lazer.remainingMs(now)?.takeIf { boss.isAlive }?.let { LazerTarget(boss, it) }

    private fun ownedVoidgloom(entities: List<LivingEntity>, stands: List<ArmorStand>, playerName: String): LivingEntity? {
        val owners = stands.filter { stand ->
            stand.customName?.string?.let(SlayerBossLogic::owner)?.equals(playerName, ignoreCase = true) == true
        }
        if (owners.isEmpty()) return null
        val tag = stands.filter { stand ->
            val mob = stand.customName?.string?.let(SlayerBossLogic::nametag)?.mob
            mob != null && mob.family == Family.VOIDGLOOM && !mob.miniboss && owners.any { owner ->
                owner.position().subtract(stand.position()).horizontalDistanceSqr() <= 0.36 && abs(owner.y - stand.y) <= 2.0
            }
        }.minByOrNull { it.distanceToSqr(owners.first()) } ?: return null
        return endermanUnder(tag, entities)
    }

    private fun endermanUnder(tag: ArmorStand, entities: List<LivingEntity>): LivingEntity? =
        entities.asSequence().filter { it.type === EntityTypes.ENDERMAN }.mapNotNull { mob ->
            val horizontal = tag.position().subtract(mob.position()).horizontalDistanceSqr()
            val vertical = tag.y - mob.boundingBox.maxY
            if (horizontal > 0.81 || vertical !in -3.0..1.5) null else mob to horizontal + vertical * vertical * 0.25
        }.minByOrNull { it.second }?.first

    private fun render(event: WorldRenderEvent) {
        val beacons = beaconTargets
        val lazerShown = lazerTarget
        if (beacons.isEmpty() && lazerShown == null) return
        val camera = WorldRenderUtil.cameraPos(event.context)
        WorldRenderUtil.drawGizmos(event.context) {
            val color = ARGB.opaque(beaconColor.value)
            val fill = ColorUtil.withAlpha(color, 0x30)
            if (beaconAlerts.value) for (pos in beacons) WorldRenderUtil.emitBlockBox(this, pos.x, pos.y, pos.z, color, fill)
            lazerShown?.let { (boss, remaining) ->
                val position: Vec3 = boss.getPosition(event.tickDelta).add(0.0, boss.bbHeight + 1.5, 0.0)
                WorldRenderUtil.emitDistanceText(this, camera, position.x, position.y, position.z,
                    String.format(Locale.ROOT, "Lazer %.1fs", remaining / 1_000.0), LAZER_TEXT_COLOR, baseScale = 0.06f, minScale = 0.6f)
            }
        }
    }
}
