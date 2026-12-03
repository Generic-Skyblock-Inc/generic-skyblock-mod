package dev.gsm.features.rift

import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ParticlePacketTap
import dev.gsm.core.event.ScoreboardUpdateEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.mining.MiningWaypointRender
import dev.gsm.features.mining.MiningWaypointRender.Mark
import dev.gsm.features.render.WaypointParser.Position
import dev.gsm.features.rift.EnderNodeTracker.Particle
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.formatCoins
import dev.gsm.util.interpolatedBox
import dev.gsm.util.nowMs
import net.fabricmc.fabric.api.event.player.AttackBlockCallback
import net.fabricmc.fabric.api.event.player.AttackEntityCallback
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.sounds.SoundEvents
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
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import org.slf4j.LoggerFactory
import java.io.IOException
import java.util.Locale

@GsmFeature
internal object EndHelpers : Feature(
    "end_helpers", "End Helpers", "ender nodes, zealots, protector and dragon tracker", Category.GENERAL,
    setOf(SkyBlockIsland.THE_END),
) {
    private val enderNodes = group(NODES) {
        toggle("ender_nodes", "Ender Node Helper", true).describedAs("marks mineable ender nodes")
    }
    private val nodeColor = group(NODES) { color("node_color", "Node Color", 0xFF55FFFF.toInt()) }
    private val zealotCounter = group(ZEALOTS) { toggle("zealot_counter", "Zealot Counter", true) }
    private val specialZealots = group(ZEALOTS) { toggle("special_zealots", "Highlight Special Zealots", true) }
    private val specialColor = group(ZEALOTS) { color("special_color", "Special Zealot Color", 0xFFFF55FF.toInt()) }
    private val protector = group(PROTECTOR) { toggle("protector_tracker", "Protector Tracker", true) }
    private val protectorWaypoint = group(PROTECTOR) {
        toggle("protector_waypoint", "Waypoint When Imminent", true)
    }
    private val dragonInfo = group(DRAGONS) {
        toggle("dragon_info", "Dragon Fight Info", true).describedAs("health, your damage, place and weight")
    }
    private val dragonProfit = group(DRAGONS) { toggle("dragon_profit", "Dragon Profit Tracker", true) }
    private val dragonWeightChat = group(DRAGONS) { toggle("dragon_weight_chat", "Weight in Chat", true) }
    private val superiorAlert = group(DRAGONS) { toggle("superior_alert", "Superior Dragon Alert", true) }
    private val display = hud("end_hud", "The End", HudBounds(x = 8f, y = 8f), listOf(
        "Zealots since eye: 112", "Zealot kills: 4,210", "Kills per eye: 381.8", "Protector: stage 3", "Location: Center",
        "Old Dragon: 4,824,217 hp", "Damage: 1.2M, #2", "Weight: ~412", "Dragons: 14, +38.2M", "Since rare drop: 6",
    ))

    private val logger = LoggerFactory.getLogger("GSM End")
    private val particleTap = ParticlePacketTap(logger, "ender node")
    private val nodes = EnderNodeTracker()
    private val protectorTracker = ProtectorTracker()
    private val dragonFight = DragonFight()
    private val dragonStore by lazy { DragonStatsStore(GsmPaths.default.run { resolveFile(dragonsFile) }) }
    private var dragonStats = DragonStats()
    private var dragonStatsState = StatsState.UNLOADED
    private var pendingDragon: DragonFight.PendingResult? = null
    private var pendingDragonUntil = 0L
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
        group(DRAGONS) { action("reset_dragons", "Reset Dragon Tracker") { resetDragonStats() } }
        listen<ClientTickEvent>(GsmMod.events) { tick(it.client) }
        listen<ChatMessageEvent>(GsmMod.events) { event -> if (!event.actionbar) onChat(event.plain) }
        listen<ScoreboardUpdateEvent>(GsmMod.events) { dragonFight.onScoreboard(it.lines) }
        listen<TabListUpdateEvent>(GsmMod.events) { event ->
            dragonFight.onTab(event.lines, Minecraft.getInstance().player?.gameProfile?.name)
        }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> { clearWorld() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clearWorld() }
        AttackEntityCallback.EVENT.register { _, level, _, entity, _ -> onAttackEntity(level, entity) }
        AttackBlockCallback.EVENT.register { _, level, _, pos, _ -> onAttackBlock(level, pos) }
        HudManager.registerTextHud(this, display, ::hudLines)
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
        pendingDragon?.let { finishDragon(it, null) }
        dragonFight.reset()
        ticks = 0
    }

    private fun tick(client: Minecraft) {
        val level = client.level ?: return
        val player = client.player ?: return
        ensureStatsLoaded()
        if (enderNodes.value) startParticleTap(client, level) else particleTap.detach()
        trackZealotDeaths(level, player)
        pendingDragon?.let { pending ->
            val unique = findDragonLoot(level, player)
            if (unique != null || nowMs() > pendingDragonUntil) finishDragon(pending, unique)
        }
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
        if (superiorAlert.value && (DragonChat.parse(message) as? DragonChat.Event.Spawned)?.type == DragonType.SUPERIOR) {
            PopupManager.banner("Superior Dragon", "spawned", accentColor = SUPERIOR_COLOR, sound = SoundEvents.NOTE_BLOCK_PLING.value(),
                tag = "end_superior")
        }
        dragonFight.onChat(message)?.let(::onDragonDown)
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
            if (!canSee(level, player, head)) continue
            protectorTracker.headFound(spot, headY)
            return
        }
    }

    private fun canSee(level: ClientLevel, player: LocalPlayer, pos: BlockPos): Boolean {
        val hit = level.clip(ClipContext(player.eyePosition, Vec3.atCenterOf(pos), ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, player))
        return hit.type == HitResult.Type.MISS || hit.blockPos == pos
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

    private fun onDragonDown(pending: DragonFight.PendingResult) {
        if (dragonWeightChat.value) ClientFeedback.sendClientMessage("your weight: ${pending.weight.toInt()}")
        if (!pending.damaged || !dragonProfit.value) return
        pendingDragon = pending
        pendingDragonUntil = nowMs() + DRAGON_LOOT_WAIT_MS
    }

    private fun findDragonLoot(level: ClientLevel, player: LocalPlayer): DragonLoot.Unique? =
        level.getEntitiesOfClass(ArmorStand::class.java, player.boundingBox.inflate(DRAGON_LOOT_RANGE)) { it.isAlive && it.hasCustomName() }
            .firstNotNullOfOrNull { stand ->
                DragonLoot.unique(stand.customName?.string.orEmpty())?.takeIf { canSee(level, player, stand.blockPosition()) }
            }

    private fun finishDragon(pending: DragonFight.PendingResult, unique: DragonLoot.Unique?) {
        pendingDragon = null
        val result = pending.finish(unique)
        ensureDragonStatsLoaded()
        if (dragonStatsState != StatsState.LOADED) return
        dragonStats = dragonStats.record(result)
        saveDragonStats()
    }

    private fun ensureDragonStatsLoaded() {
        if (dragonStatsState != StatsState.UNLOADED) return
        dragonStatsState = try {
            dragonStats = dragonStore.load()
            StatsState.LOADED
        } catch (error: Exception) {
            if (error !is IOException && error !is IllegalArgumentException) throw error
            logger.warn("Could not read dragon stats", error)
            StatsState.UNAVAILABLE
        }
    }

    private fun resetDragonStats() {
        ensureDragonStatsLoaded()
        if (dragonStatsState != StatsState.LOADED) return
        dragonStats = DragonStats()
        saveDragonStats()
    }

    private fun saveDragonStats() {
        try {
            dragonStore.save(dragonStats)
        } catch (error: IOException) {
            logger.warn("Could not save dragon stats", error)
        }
    }

    private fun dragonLines(): List<String> = buildList {
        if (dragonInfo.value && dragonFight.active) {
            val type = dragonFight.type?.label ?: "Dragon"
            add(dragonFight.health?.let { "$type Dragon: ${String.format(Locale.ROOT, "%,d", it)} hp" } ?: "$type Dragon")
            val place = dragonFight.place?.let { ", #$it" }.orEmpty()
            add("Damage: ${formatCoins(dragonFight.ownDamage)}$place")
            add("Weight: ~${dragonFight.liveWeight().toInt()}")
        }
        if (dragonProfit.value) {
            ensureDragonStatsLoaded()
            if (dragonStatsState == StatsState.LOADED && dragonStats.totalKills > 0) {
                val prices = GsmMod.prices.currentSnapshot()
                val profit = dragonStats.profit(prices::unitPrice)
                add("Dragons: ${dragonStats.totalKills}, ${if (profit > 0) "+" else ""}${formatCoins(profit)}")
                add("Since rare drop: ${dragonStats.sinceUnique}")
            }
        }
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

    private fun hudLines(): List<String> {
        if (!GsmMod.skyBlock.inSkyBlock || GsmMod.skyBlock.island != SkyBlockIsland.THE_END) return emptyList()
        return buildList {
            if (zealotCounter.value && statsState == StatsState.LOADED) {
                add("Zealots since eye: ${stats.sinceLastEye}")
                add("Zealot kills: ${String.format(Locale.ROOT, "%,d", stats.totalKills)}")
                add("Kills per eye: ${stats.killsPerEye?.let { String.format(Locale.ROOT, "%.1f", it) } ?: "?"}")
            }
            if (protector.value) {
                add(if (protectorTracker.imminent) "Protector: IMMINENT" else "Protector: stage ${protectorTracker.stage}")
                add("Location: ${protectorTracker.sighting?.spot?.label ?: "?"}")
            }
            addAll(dragonLines())
        }
    }

    private fun render(event: WorldRenderEvent) {
        val sighting = protectorTracker.sighting
        if (protector.value && protectorWaypoint.value && protectorTracker.imminent && sighting != null) {
            val mark = Mark(Position(sighting.spot.x, sighting.headY, sighting.spot.z), "End Stone Protector", PROTECTOR_COLOR)
            MiningWaypointRender.render(event, listOf(mark), MiningWaypointRender.Style.BOX, beacon = true)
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

    private const val NODES = "Ender Nodes"
    private const val ZEALOTS = "Zealots"
    private const val PROTECTOR = "End Stone Protector"
    private const val DRAGONS = "Dragons"
    private const val SUPERIOR_COLOR = 0xFFFFD700.toInt()
    private const val DRAGON_LOOT_WAIT_MS = 8_000L
    private const val DRAGON_LOOT_RANGE = 32.0
    private const val SCAN_INTERVAL = 4
    private const val PROTECTOR_SCAN_TICKS = 100
    private const val SPECIAL_RANGE = 48.0
    private const val FORGET_ZEALOT_RANGE = 32.0
    private const val SAVE_INTERVAL_MS = 30_000L
    private const val PROTECTOR_COLOR = 0xFFFF55FF.toInt()
}
