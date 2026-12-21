package dev.gsm.features.combat

import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ParticlePacketTap
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.combat.EnderNodeTracker.Particle
import dev.gsm.features.render.WaypointParser.Position
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudText
import dev.gsm.util.ColorUtil
import dev.gsm.util.WaypointMarks
import dev.gsm.util.WaypointMarks.Mark
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.formatInteger
import dev.gsm.util.interpolatedBox
import dev.gsm.util.nowMs
import net.fabricmc.fabric.api.event.player.AttackBlockCallback
import net.fabricmc.fabric.api.event.player.AttackEntityCallback
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.util.ARGB
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.player.Player
//? if >=26.3 {
/*import net.minecraft.world.entity.monster.Enderman
*///?} else {
import net.minecraft.world.entity.monster.EnderMan as Enderman
//?}
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Blocks
import org.slf4j.LoggerFactory
import java.io.IOException
import java.util.Locale

@GsmFeature
internal object ZealotsAndNodes : Feature(
    "zealots_and_nodes", "Zealots and Nodes", "ender nodes, zealot counter and end stone protector", Category.COMBAT,
    setOf(SkyBlockIsland.THE_END),
) {
    private val enderNodes = group(NODES) {
        toggle("ender_nodes", "Ender Node Helper", true).describedAs("marks mineable ender nodes")
    }
    private val zealotCounter = group(ZEALOTS) { toggle("zealot_counter", "Zealot Counter", true) }
    private val specialZealots = group(ZEALOTS) { toggle("special_zealots", "Highlight Special Zealots", true) }
    private val protector = group(PROTECTOR) { toggle("protector_tracker", "Protector Tracker", true) }
    private val protectorWaypoint = group(PROTECTOR) {
        toggle("protector_waypoint", "Waypoint When Imminent", true, protector::value)
    }
    private val showHud = toggle("show_hud", "End Counter HUD", true) { zealotCounter.value || protector.value }
    private val display = hud("end_hud", "The End", HudBounds(x = 8f, y = 8f), listOf(
        "Zealots since eye: 112", "Zealot kills: 4,210", "Kills per eye: 381.8", "Protector: stage 3", "Location: Center",
    ), toggle = showHud) { zealotCounter.value || protector.value }
    private val nodeColor = group(COLORS) { color("node_color", "Node Color", 0xFF55FFFF.toInt(), enderNodes::value) }
    private val specialColor = group(COLORS) {
        color("special_color", "Special Zealot Color", 0xFFFF55FF.toInt(), specialZealots::value)
    }

    private val logger = LoggerFactory.getLogger("GSM End")
    private val particleTap = ParticlePacketTap(logger, "ender node")
    private val nodes = EnderNodeTracker()
    private val protectorTracker = ProtectorTracker()
    private val statsStore by lazy { ZealotStatsStore(GsmPaths.default.run { resolveFile(zealotsFile) }) }
    private class TrackedZealot(val entity: Enderman, var meleeHit: Boolean)

    private val trackedZealots = HashMap<Int, TrackedZealot>()
    private enum class StatsState { UNLOADED, LOADED, UNAVAILABLE }

    private var stats = ZealotStats()
    private var statsState = StatsState.UNLOADED
    private var statsDirty = false
    private var lastSaveMs = 0L
    private var ticks = 0

    @Volatile
    private var visibleNodes = emptyList<BlockPos>()

    @Volatile
    private var specials = emptyList<Enderman>()

    init {
        group(ZEALOTS) { action("reset_zealots", "Reset Zealot Counter") { resetStats() } }
        listen<ClientTickEvent>(GsmMod.events) { tick(it.client) }
        listen<ChatMessageEvent>(GsmMod.events) { event -> if (!event.actionbar) onChat(event.plain) }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> { clearWorld() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clearWorld() }
        AttackEntityCallback.EVENT.register { _, level, _, entity, _ -> onAttackEntity(level, entity) }
        AttackBlockCallback.EVENT.register { _, level, _, pos, _ -> onAttackBlock(level, pos) }
        HudManager.registerLineHud(this, display, preview = ::previewLines, lines = ::hudLines)
    }

    override fun onDisable() {
        clearWorld()
    }

    private fun inEnd() = enabled && GsmMod.skyBlock.island == SkyBlockIsland.THE_END

    private fun clearWorld() {
        particleTap.detach()
        nodes.clear()
        visibleNodes = emptyList()
        specials = emptyList()
        trackedZealots.clear()
        protectorTracker.reset()
        saveStats(force = true)
        ticks = 0
    }

    private fun tick(client: Minecraft) {
        val level = client.level ?: return
        val player = client.player ?: return
        ensureStatsLoaded()
        if (enderNodes.value) startParticleTap(client, level) else particleTap.detach()
        trackZealotDeaths(level, player)
        val tick = ticks++
        if (tick % SCAN_INTERVAL != 0) return
        val now = nowMs()
        if (zealotCounter.value) trackNearbyZealots(level, player)
        if (enderNodes.value) {
            nodes.update(now) { level.getBlockState(it).isAir }
            visibleNodes = nodes.visible(now)
        } else {
            visibleNodes = emptyList()
        }
        specials = if (specialZealots.value) {
            level.getEntitiesOfClass(Enderman::class.java, player.boundingBox.inflate(SPECIAL_RANGE)) { enderman ->
                enderman.isAlive && enderman.carriedBlock?.`is`(Blocks.END_PORTAL_FRAME) == true && isZealot(level, enderman)
            }
        } else emptyList()
        if (protector.value && tick % PROTECTOR_SCAN_TICKS == 0 &&
            protectorTracker.scanAllowed && protectorTracker.sighting == null
        ) scanProtector(level, player)
        if (now - lastSaveMs > SAVE_INTERVAL_MS) saveStats(force = false)
    }

    private fun startParticleTap(client: Minecraft, level: ClientLevel) {
        particleTap.attach(client) { packet, isCurrent ->
            val type = packet.particle.type
            val kind = when (type) {
                ParticleTypes.PORTAL -> Particle.PORTAL
                ParticleTypes.WITCH -> Particle.WITCH
                else -> return@attach
            }
            val hit = EndLogic.nodeParticle(packet.x, packet.y, packet.z) ?: return@attach
            client.execute {
                if (client.level === level && isCurrent() && inEnd() && enderNodes.value) nodes.particle(hit, kind, nowMs())
            }
        }
    }

    private fun onChat(message: String) {
        val event = EndLogic.chatEvent(message) ?: return
        if (event == EndLogic.ChatEvent.SPECIAL_ZEALOT) {
            if (zealotCounter.value) updateStats(stats.specialZealot())
            return
        }
        if (!protector.value) return
        if (!protectorTracker.chat(event)) return
        val client = Minecraft.getInstance()
        val level = client.level ?: return
        val player = client.player ?: return
        scanProtector(level, player)
    }

    private fun scanProtector(level: ClientLevel, player: LocalPlayer) {
        for (spot in EndLogic.ProtectorSpot.entries) {
            if (!level.hasChunk(spot.x shr 4, spot.z shr 4)) continue
            val headY = (EndLogic.PROTECTOR_HEAD_MIN_Y until EndLogic.PROTECTOR_HEAD_MIN_Y + EndLogic.PROTECTOR_STAGES).firstOrNull { y ->
                val state = level.getBlockState(BlockPos(spot.x, y, spot.z))
                state.`is`(Blocks.PLAYER_HEAD) || state.`is`(Blocks.PLAYER_WALL_HEAD)
            } ?: continue
            val head = BlockPos(spot.x, headY, spot.z)
            if (!canSeeBlock(level, player, head)) continue
            protectorTracker.headFound(spot, headY)
            return
        }
    }

    private fun onAttackEntity(level: Level, entity: Entity): InteractionResult {
        if (level is ClientLevel && inEnd() && zealotCounter.value && entity is Enderman && isZealot(level, entity)) {
            trackedZealots.getOrPut(entity.id) { TrackedZealot(entity, meleeHit = false) }.meleeHit = true
        }
        return InteractionResult.PASS
    }

    private fun onAttackBlock(level: Level, pos: BlockPos): InteractionResult {
        if (level is ClientLevel && inEnd()) {
            nodes.remove(pos)
            visibleNodes = visibleNodes - pos
        }
        return InteractionResult.PASS
    }

    private fun trackNearbyZealots(level: ClientLevel, player: Player) {
        level.getEntitiesOfClass(Enderman::class.java, player.boundingBox.inflate(EndLogic.KILL_CREDIT_RANGE)) { enderman ->
            enderman.isAlive && enderman.id !in trackedZealots && isZealot(level, enderman)
        }.forEach { trackedZealots[it.id] = TrackedZealot(it, meleeHit = false) }
    }

    private fun trackZealotDeaths(level: ClientLevel, player: Player) {
        if (trackedZealots.isEmpty()) return
        val iterator = trackedZealots.values.iterator()
        while (iterator.hasNext()) {
            val tracked = iterator.next()
            val zealot = tracked.entity
            val distanceSq = player.distanceToSqr(zealot)
            when {
                zealot.isDeadOrDying -> {
                    iterator.remove()
                    val nearestOther = level.players().asSequence()
                        .filter { it !== player && !it.isSpectator }
                        .minOfOrNull { it.distanceToSqr(zealot) }
                    if (zealotCounter.value && EndLogic.creditsZealotKill(tracked.meleeHit, distanceSq, nearestOther)) {
                        updateStats(stats.kill())
                    }
                }
                zealot.isRemoved -> iterator.remove()
                !tracked.meleeHit && distanceSq > FORGET_ZEALOT_RANGE * FORGET_ZEALOT_RANGE -> iterator.remove()
            }
        }
    }

    private fun isZealot(level: ClientLevel, enderman: Enderman): Boolean {
        if (EndLogic.isZealotName(enderman.name.string)) return true
        return level.getEntitiesOfClass(ArmorStand::class.java, enderman.boundingBox.inflate(1.0)) { stand ->
            EndLogic.isZealotName(stand.name.string)
        }.isNotEmpty()
    }

    private fun ensureStatsLoaded() {
        if (statsState != StatsState.UNLOADED) return
        statsState = try {
            stats = statsStore.load()
            StatsState.LOADED
        } catch (error: Exception) {
            if (error !is IOException && error !is IllegalArgumentException) throw error
            logger.warn("Could not read zealot stats", error)
            StatsState.UNAVAILABLE
        }
    }

    private fun updateStats(next: ZealotStats) {
        if (statsState != StatsState.LOADED) return
        stats = next
        statsDirty = true
    }

    private fun resetStats() {
        ensureStatsLoaded()
        if (statsState != StatsState.LOADED) return
        stats = ZealotStats()
        statsDirty = true
        saveStats(force = true)
    }

    private fun saveStats(force: Boolean) {
        if (statsState != StatsState.LOADED || !statsDirty) return
        if (!force && nowMs() - lastSaveMs < SAVE_INTERVAL_MS) return
        lastSaveMs = nowMs()
        try {
            statsStore.save(stats)
            statsDirty = false
        } catch (error: IOException) {
            logger.warn("Could not save zealot stats", error)
        }
    }

    private fun hudLines(): List<HudLine> {
        if (!GsmMod.skyBlock.inSkyBlock || GsmMod.skyBlock.island != SkyBlockIsland.THE_END) return emptyList()
        return buildList {
            if (zealotCounter.value && statsState == StatsState.LOADED) addAll(zealotLines(stats))
            if (protector.value) {
                add(protectorLine(protectorTracker.imminent, protectorTracker.stage))
                add(locationLine(protectorTracker.sighting?.spot))
            }
        }
    }

    private fun previewLines(): List<HudLine> =
        zealotLines(ZealotStats(totalKills = 4_200, sinceLastEye = 112, eyes = 11)) +
            listOf(protectorLine(imminent = false, stage = 3), locationLine(EndLogic.ProtectorSpot.CENTER))

    private fun zealotLines(stats: ZealotStats): List<HudLine> = listOf(
        HudText.line("Zealots since eye", stats.sinceLastEye.toString(), SUMMONING_EYE_COLOR),
        HudText.line("Zealot kills", formatInteger(stats.totalKills)),
        stats.killsPerEye?.let { HudText.line("Kills per eye", String.format(Locale.ROOT, "%.1f", it), HudText.AQUA) }
            ?: HudText.line("Kills per eye", "?", HudText.MUTED),
    )

    private fun protectorLine(imminent: Boolean, stage: Int): HudLine = when {
        imminent -> HudText.line("Protector", "IMMINENT", HudText.BAD)
        stage == 0 -> HudText.line("Protector", "stage 0", HudText.MUTED)
        else -> HudText.line("Protector", "stage $stage", HudText.WARN)
    }

    private fun locationLine(spot: EndLogic.ProtectorSpot?): HudLine =
        if (spot == null) HudText.line("Location", "?", HudText.MUTED) else HudText.line("Location", spot.label, HudText.AQUA)

    private fun render(event: WorldRenderEvent) {
        val sighting = protectorTracker.sighting
        if (protector.value && protectorWaypoint.value && protectorTracker.imminent && sighting != null) {
            val mark = Mark(Position(sighting.spot.x, sighting.headY, sighting.spot.z), "End Stone Protector", PROTECTOR_COLOR)
            WaypointMarks.render(event, listOf(mark), WaypointMarks.Style.BOX, beacon = true)
        }
        val nodeList = visibleNodes
        val specialList = specials
        if (nodeList.isEmpty() && specialList.isEmpty()) return
        val node = ARGB.opaque(nodeColor.value)
        val special = ARGB.opaque(specialColor.value)
        WorldRenderUtil.drawGizmos(event.context) {
            for (pos in nodeList) WorldRenderUtil.emitBlockBox(this, pos.x, pos.y, pos.z, node, ColorUtil.withAlpha(node, 0x40))
            for (zealot in specialList) {
                if (!zealot.isAlive) continue
                WorldRenderUtil.emitBox(this, zealot.interpolatedBox(event.tickDelta, inflate = 0.05), special,
                    ColorUtil.withAlpha(special, 0x30))
            }
        }
    }

    private const val SUMMONING_EYE_COLOR = 0xFFAA00AA.toInt()
    private const val NODES = "Ender Nodes"
    private const val ZEALOTS = "Zealots"
    private const val PROTECTOR = "End Stone Protector"
    private const val COLORS = "Colors"
    private const val SCAN_INTERVAL = 4
    private const val PROTECTOR_SCAN_TICKS = 100
    private const val SPECIAL_RANGE = 48.0
    private const val FORGET_ZEALOT_RANGE = 32.0
    private const val SAVE_INTERVAL_MS = 30_000L
    private const val PROTECTOR_COLOR = 0xFFFF55FF.toInt()
}
