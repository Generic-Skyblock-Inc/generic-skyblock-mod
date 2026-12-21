package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ParticlePacketTap
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.ServerTickEvent
import dev.gsm.core.event.SoundEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.GizmoDepth
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.formatCoins
import dev.gsm.util.stripFormatting
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.chunk.status.ChunkStatus
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.gizmos.TextGizmo
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.boss.enderdragon.EnderDragon
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.item.Items
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import org.slf4j.LoggerFactory
import java.lang.reflect.Method
import java.util.UUID
import java.util.function.Predicate
import kotlin.math.abs

@GsmFeature
internal object WitherDragons : Feature(
    "m7_dragons", "Wither Dragons", "m7 dragon spawns, priority and kill times", Category.DUNGEONS,
    islands = setOf(SkyBlockIsland.CATACOMBS), defaultEnabled = true,
) {
    private const val SIMULTANEOUS_SPAWN_TICKS = 4L
    private const val ICE_SPRAY_RANGE = 8.0
    private const val DRAGON_HEALTH_SYNC_THRESHOLD = 1024f
    private const val SLASH_SCAN_TICKS = 5L
    private const val SLASH_TITLE_TICKS = 15L
    private val dragonArena = AABB(7.0, 5.0, 48.0, 105.0, 45.0, 137.0)
    private val logger = LoggerFactory.getLogger(WitherDragons::class.java)

    private val showHud = group("HUD") { toggle("show_hud", "Dragon HUD", true) }
    private val dragonHud = group("HUD") {
        hud(
            "dragon_hud", "Dragons", HudBounds(x = 0f, y = 28f, anchor = HudAnchor.TOP_CENTER),
            listOf("red dragon 2.40s, priority"), toggle = showHud,
        )
    }
    private val dragonOrder = group("Priority & Split") {
        text("priority_order", "Priority Order", defaultDragonOrder.joinToString(", ") { it.label.lowercase() })
    }
    private val splitDragons = group("Priority & Split") { toggle("split_dragons", "Split Dragon Priority") }
    private val soloDebuff = group("Priority & Split") {
        dropdown("solo_debuff", "Solo Debuff Role", listOf("Off", "Tank", "Healer"), "Off", visibleWhen = { splitDragons.value })
    }
    private val statueWaypoints = group("Waypoints & Timers") { toggle("statue_waypoints", "Statue Waypoints", true) }
    private val spawnTimer3d = group("Waypoints & Timers") { toggle("spawn_timer_3d", "3D Spawn Countdown", true) }
    private val priorityTracer = group("Waypoints & Timers") {
        toggle("priority_tracer", "Priority Dragon Tracer", true)
            .describedAs("draws a line to your priority dragon while it is spawning")
    }
    private val tracerWidth = group("Waypoints & Timers") {
        slider("tracer_width", "Tracer Width", 2.5, 1.0..6.0, visibleWhen = { priorityTracer.value })
    }
    private val iceSprayAlerts = group("Alerts") { toggle("ice_spray_alerts", "Ice Spray Alerts", true) }
    private val spawnAlert = group("Alerts") { toggle("spawn_alert", "Priority Dragon Popup", true) }
    private val slashAlert = group("Alerts") {
        toggle("dimensional_slash_alert", "Dimensional Slash Alert", true)
            .describedAs("title when youre inside a slash zone")
    }
    private val killTimes = group("Damage & Kills") { toggle("kill_times", "Dragon Kill Times in Chat", true) }
    private val dragonHealth = group("Damage & Kills") { toggle("dragon_health", "Dragon Health", true) }
    private val arrowHits = group("Damage & Kills") {
        toggle("arrow_hits", "Arrow Hits", true).describedAs("counts hits while one dragon is alive")
    }

    private data class LivingDragon(val entity: EnderDragon, val since: Long, var sprayed: Boolean = false, var arrowHits: Int = 0)

    private val spawning = linkedMapOf<WitherDragon, Long>()
    private val livingDragons = mutableMapOf<WitherDragon, LivingDragon>()
    private val lastDragon = mutableMapOf<WitherDragon, UUID>()
    private val intactStatues = mutableSetOf<WitherDragon>()
    private val slashZones = DimensionalSlashZones()
    private val slashBlocks = Predicate<BlockState> { it.`is`(Blocks.GLOWSTONE) || it.`is`(Blocks.PACKED_ICE) }
    private var lastSlashTitle: Long? = null
    private val particleTap = ParticlePacketTap(logger, "M7 dragon spawn")
    private val spawnParticles: DragonSpawnParticles? by lazy {
        try {
            DragonSpawnParticles()
        } catch (failure: ReflectiveOperationException) {
            logger.warn("Could not read M7 dragon spawn particle packets", failure)
            null
        }
    }
    private var run = DungeonState.run
    private var now = 0L
    private var clientTick = 0L
    private var inDragonPhase = false
    private var finished = false
    private var priority: WitherDragon? = null
    private val alertedSpawns = mutableMapOf<WitherDragon, Long>()
    private var hudLines = emptyList<HudLine>()

    init {
        listen<ChatMessageEvent>(GsmMod.events) { if (!it.actionbar) onChat(stripFormatting(it.plain).trim()) }
        listen<ServerTickEvent>(GsmMod.events) {
            if (run != DungeonState.run) clear()
            val progress = DungeonState.progress ?: return@listen
            if (progress.floor != DungeonFloor.M7 || finished || !progress.bossEntered || DungeonState.runFinished || progress.abandoned) return@listen
            now++
            if (inDragonPhase) spawning.entries.removeIf { it.value + 4 < now }
            Minecraft.getInstance().player?.let { updateHud(it.gameProfile.name()) }
        }
        listen<ClientTickEvent>(GsmMod.events, handler = ::onTick)
        listen<SoundEvent>(GsmMod.events, handler = ::onSound)
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        HudManager.registerLineHud(this, dragonHud, preview = { listOf(spawningLine(WitherDragon.RED, 48, priority = true)) }) {
            if (run == DungeonState.run) hudLines else emptyList()
        }
    }

    override fun onDisable() = clear()

    private fun clear() {
        stopPacketTap()
        run = DungeonState.run
        now = 0
        clientTick = 0
        inDragonPhase = false
        finished = false
        priority = null
        alertedSpawns.clear()
        hudLines = emptyList()
        spawning.clear()
        livingDragons.clear()
        lastDragon.clear()
        intactStatues.clear()
        slashZones.clear()
        lastSlashTitle = null
    }

    private fun onChat(line: String) {
        if (run != DungeonState.run) clear()
        if (finished || DungeonState.progress?.floor != DungeonFloor.M7) return
        val message = DungeonBossParser.parse(line)
        if (endsM7Boss(line, message)) {
            clear()
            finished = true
            return
        }
        if (message is DungeonBossMessage.PhaseStarted && message.phase == DungeonBossPhase.WITHER_KING) {
            inDragonPhase = true
            val client = Minecraft.getInstance()
            client.level?.let { startPacketTap(client, it) }
        }
    }

    private fun onSound(event: SoundEvent) {
        if (run != DungeonState.run || finished || DungeonState.runFinished) return
        if (event.sound.identifier != SoundEvents.ARROW_HIT_PLAYER.location()) return
        livingDragons.values.singleOrNull()?.let { it.arrowHits++ }
    }

    private fun onTick(event: ClientTickEvent) {
        if (run != DungeonState.run) clear()
        val progress = DungeonState.progress ?: return
        if (progress.floor != DungeonFloor.M7 || finished) return
        if (DungeonState.runFinished || progress.abandoned) {
            clear()
            finished = true
            return
        }
        if (!progress.bossEntered) return
        val level = event.client.level ?: return
        val player = event.client.player ?: return
        clientTick++
        if (!inDragonPhase && dragonArena.contains(player.position())) inDragonPhase = true
        if (inDragonPhase) {
            startPacketTap(event.client, level)
            val gone = livingDragons.filterValues { !it.entity.isAlive }
            for ((dragon, active) in gone) {
                livingDragons.remove(dragon)
                if (active.entity.isDeadOrDying) reportKill(dragon, active)
            }
            if (clientTick % 2 == 0L) scanDragons(level)
            if (iceSprayAlerts.value && clientTick % 4 == 0L) scanIceSprays(level)
            if (slashAlert.value && clientTick % SLASH_SCAN_TICKS == 0L) checkSlash(level, player)
        }
        updateHud(player.gameProfile.name())
    }

    private fun scanDragons(level: ClientLevel) {
        for (dragon in WitherDragon.entries) {
            val statue = dragon.statue
            if (level.hasChunk(statue.x shr 4, statue.z shr 4)) {
                if (!level.getBlockState(statue).isAir) {
                    intactStatues.add(dragon)
                } else if (intactStatues.remove(dragon)) {
                    spawning.remove(dragon)
                    livingDragons.remove(dragon)?.let { reportKill(dragon, it) }
                }
            }
            if (dragon in livingDragons) continue
            val entity = level.getEntitiesOfClass(EnderDragon::class.java, dragon.spawnColumn) {
                it.isAlive && it.uuid !in lastDragon.values && dragon.matchesSpawn(it.x, it.y, it.z)
            }.firstOrNull() ?: continue
            livingDragons[dragon] = LivingDragon(entity, now)
            lastDragon[dragon] = entity.uuid
            spawning.remove(dragon)
        }
    }

    private fun checkSlash(level: ClientLevel, player: LocalPlayer) {
        slashZones.observe(scanSlashBlocks(level, player))
        if (!slashZones.inside(player.x, player.y, player.z) || lastSlashTitle?.let { now - it < SLASH_TITLE_TICKS } == true) return
        lastSlashTitle = now
        ClientFeedback.sendTitle("dimensional slash", "", ChatFormatting.RED, fadeIn = 0, stay = 20, fadeOut = 5)
    }

    private fun scanSlashBlocks(level: ClientLevel, player: LocalPlayer): Map<Long, DimensionalSlashZones.ChunkBlocks> = buildMap {
        val minY = maxOf(level.minY, dragonArena.minY.toInt())
        val maxY = minOf(level.maxY, dragonArena.maxY.toInt())
        val playerChunkX = player.blockX shr 4
        val playerChunkZ = player.blockZ shr 4
        for (chunkX in playerChunkX - 1..playerChunkX + 1) {
            for (chunkZ in playerChunkZ - 1..playerChunkZ + 1) {
                val chunk = level.chunkSource.getChunk(chunkX, chunkZ, ChunkStatus.FULL, false) ?: continue
                val glowstone = mutableSetOf<BlockPos>()
                val packedIce = mutableSetOf<BlockPos>()
                for (sectionY in (minY shr 4)..(maxY shr 4)) {
                    val section = chunk.getSection(chunk.getSectionIndexFromSectionY(sectionY))
                    if (!section.maybeHas(slashBlocks)) continue
                    for (x in 0..15) for (y in 0..15) for (z in 0..15) {
                        val state = section.getBlockState(x, y, z)
                        val target = when {
                            state.`is`(Blocks.GLOWSTONE) -> glowstone
                            state.`is`(Blocks.PACKED_ICE) -> packedIce
                            else -> continue
                        }
                        target += BlockPos((chunkX shl 4) + x, (sectionY shl 4) + y, (chunkZ shl 4) + z)
                    }
                }
                put(ChunkPos.pack(chunkX, chunkZ), DimensionalSlashZones.ChunkBlocks(glowstone, packedIce))
            }
        }
    }

    private fun reportKill(dragon: WitherDragon, active: LivingDragon) {
        if (killTimes.value) {
            val arrows = active.arrowHits.takeIf { arrowHits.value }
            ClientFeedback.sendClientMessage(dragonKillMessage(dragon, (now - active.since).toInt(), arrows))
        }
    }

    private fun scanIceSprays(level: ClientLevel) {
        for ((dragon, active) in livingDragons) {
            if (active.sprayed) continue
            val entity = active.entity
            val region = AABB.ofSize(entity.position(), ICE_SPRAY_RANGE * 2, ICE_SPRAY_RANGE * 2, ICE_SPRAY_RANGE * 2)
            val spray = level.getEntitiesOfClass(ArmorStand::class.java, region) {
                it.distanceToSqr(entity) <= ICE_SPRAY_RANGE * ICE_SPRAY_RANGE &&
                    (it.getItemBySlot(EquipmentSlot.HEAD).`is`(Items.PACKED_ICE) ||
                        it.getItemBySlot(EquipmentSlot.MAINHAND).`is`(Items.PACKED_ICE))
            }
            if (spray.isEmpty()) continue
            active.sprayed = true
            val timing = tickSeconds((now - active.since).toInt())
            PopupManager.toast("${dragon.label} dragon Ice Sprayed", timing, accentColor = dragon.color,
                tag = "dragon_spray_${dragon.name}")
            ClientFeedback.sendClientMessage("${dragon.label} dragon ice sprayed in $timing")
        }
    }

    private fun updateHud(playerName: String) {
        val pending = spawning.filterValues { it > now }
        val deadlines = pending.values
        val canSplit = splitDragons.value && deadlines.size == 2 &&
            abs(deadlines.first() - deadlines.last()) <= SIMULTANEOUS_SPAWN_TICKS
        val power = if (canSplit) {
            val blessings = DungeonBossParser.parseBlessings(GsmMod.skyBlock.tabLines)
            effectiveDragonPower(
                blessings[DungeonBlessing.POWER]?.value ?: 0,
                blessings[DungeonBlessing.TIME]?.value ?: 0,
            )
        } else 0.0
        val order = if (pending.size > 1) {
            dragonOrder.value.split(',').mapNotNull { token -> WitherDragon.entries.firstOrNull { it.label.equals(token.trim(), true) } } +
                defaultDragonOrder
        } else defaultDragonOrder
        priority = selectPriorityDragon(
            pending.keys.toList(), power, DungeonState.teammates[playerName.lowercase()]?.name.orEmpty(), order, soloDebuff.value,
        )
        val selected = priority
        val priorityDeadline = selected?.let(pending::get)
        if (spawnAlert.value && selected != null && priorityDeadline != null && alertedSpawns[selected] != priorityDeadline) {
            alertedSpawns[selected] = priorityDeadline
            PopupManager.banner(
                "${selected.label.lowercase()} dragon", "spawning", accentColor = selected.color,
                sound = SoundEvents.EXPERIENCE_ORB_PICKUP, tag = "dragon_spawn",
            )
        }
        hudLines = buildList {
            for ((dragon, deadline) in pending) add(spawningLine(dragon, (deadline - now).toInt(), dragon == priority))
            for ((dragon, active) in livingDragons) {
                val hp = active.entity.health
                val status = if (dragonHealth.value && hp > DRAGON_HEALTH_SYNC_THRESHOLD) "${formatCoins(hp.toDouble())} hp" else "alive"
                add(HudLine(buildList {
                    add(dragonName(dragon))
                    add(HudSpan(status, HudText.WARN))
                    if (active.sprayed) add(HudSpan(", ice sprayed", HudText.AQUA))
                    if (arrowHits.value) add(HudSpan(", ${arrowCount(active.arrowHits)}", HudText.MUTED))
                }))
            }
        }
    }

    private fun spawningLine(dragon: WitherDragon, ticks: Int, priority: Boolean): HudLine = HudLine(buildList {
        add(dragonName(dragon))
        add(HudSpan(tickSeconds(ticks), HudText.AQUA))
        if (priority) add(HudSpan(", priority", HudText.WARN))
    })

    private fun dragonName(dragon: WitherDragon): HudSpan = HudSpan("${dragon.label.lowercase()} dragon ", dragon.color)

    private fun render(event: WorldRenderEvent) {
        if (run != DungeonState.run || finished || spawning.isEmpty()) return
        val showWaypoints = statueWaypoints.value
        val showTimer = spawnTimer3d.value
        val showTracer = priorityTracer.value
        if (!showWaypoints && !showTimer && !showTracer) return
        val player = Minecraft.getInstance().player
        val camera = WorldRenderUtil.cameraPos(event.context)
        val eye = player?.let { camera.add(it.getViewVector(event.tickDelta)) }
        WorldRenderUtil.drawGizmos(event.context, GizmoDepth.THROUGH_WALLS) {
            for ((dragon, deadline) in spawning) {
                val ticks = (deadline - now).toInt()
                if (ticks <= 0) continue
                val statue = dragon.statue
                if (showWaypoints) {
                    val lineWidth = if (dragon == priority) 3f else 1.5f
                    WorldRenderUtil.emitBox(this, dragon.spawnBox, dragon.color, lineWidth = lineWidth)
                    WorldRenderUtil.emitBlockBox(this, statue.x, statue.y, statue.z, dragon.color)
                }
                if (showTimer) {
                    WorldRenderUtil.emitDistanceText(
                        this, camera, dragon.spawn.x + 0.5, dragon.spawn.y + 4.0, dragon.spawn.z + 0.5,
                        "${dragon.label.lowercase()} ${tickSeconds(ticks)}", dragon.color,
                    )
                }
                if (showTracer && dragon == priority && eye != null) {
                    WorldRenderUtil.emitPolyline(
                        this,
                        listOf(eye, Vec3.atCenterOf(dragon.spawn)),
                        dragon.color,
                        lineWidth = tracerWidth.value.toFloat(),
                    )
                }
            }
        }
    }

    private fun startPacketTap(client: Minecraft, level: ClientLevel) {
        val particles = spawnParticles ?: return
        particleTap.attach(client) { packet, isCurrent ->
            val dragon = particles.dragon(packet)
            if (dragon != null) {
                client.execute {
                    if (enabled && !finished && inDragonPhase && run == DungeonState.run &&
                        client.level === level && isCurrent() &&
                        !DungeonState.runFinished && dragon !in spawning && dragon !in livingDragons
                    ) {
                        spawning[dragon] = now + DRAGON_SPAWN_TICKS
                    }
                }
            }
        }
    }

    private fun stopPacketTap() = particleTap.detach()
}

internal class DragonSpawnParticles {
    private val packetClass = ClientboundLevelParticlesPacket::class.java
    private val record = packetClass.isRecord
    private val particle = accessor("particle", "getParticle")
    private val count = accessor("count", "getCount")
    private val x = accessor("x", "getX")
    private val y = accessor("y", "getY")
    private val z = accessor("z", "getZ")
    private val xDist = accessor("xDist", "getXDist")
    private val yDist = accessor("yDist", "getYDist")
    private val zDist = accessor("zDist", "getZDist")
    private val speed = if (record) listOf("xMaxSpeed", "yMaxSpeed", "zMaxSpeed").map { packetClass.getMethod(it) }
        else listOf(packetClass.getMethod("getMaxSpeed"))

    private fun accessor(recordName: String, getter: String): Method =
        packetClass.getMethod(if (record) recordName else getter)

    fun dragon(packet: ClientboundLevelParticlesPacket): WitherDragon? {
        if (particle.invoke(packet) != ParticleTypes.FLAME || count.invoke(packet) != 20) return null
        if (xDist.invoke(packet) != 2f || yDist.invoke(packet) != 3f || zDist.invoke(packet) != 2f ||
            speed.any { it.invoke(packet) != 0f }
        ) return null
        return WitherDragon.fromSpawnFlames(x.invoke(packet) as Double, y.invoke(packet) as Double, z.invoke(packet) as Double)
    }
}
