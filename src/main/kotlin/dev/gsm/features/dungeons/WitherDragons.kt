package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ParticlePacketTap
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.SoundEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.formatCoins
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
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
import kotlin.math.abs

internal object WitherDragons : Feature(
    "wither_dragons", "M7 Dragons & Relics", "dragon spawns and relic cauldrons", Category.DUNGEONS,
    islands = setOf(SkyBlockIsland.CATACOMBS), defaultEnabled = true,
) {
    private const val SIMULTANEOUS_SPAWN_TICKS = 4L
    private const val ICE_SPRAY_RANGE = 8.0
    private const val RELIC_DEATH_SOUND_MAX_Y = 100.0
    private const val RELIC_PLACEMENT_RANGE = 1.5
    private const val DRAGON_HEALTH_SYNC_THRESHOLD = 1024f
    private val cauldronArea = AABB(47.0, 5.0, 39.0, 62.0, 11.0, 47.0)
    private val dragonArena = AABB(7.0, 5.0, 48.0, 105.0, 45.0, 137.0)
    private val logger = LoggerFactory.getLogger(WitherDragons::class.java)

    private val dragonHud = group("HUD") {
        hud("dragon_hud", "Dragons and relics", HudBounds(x = -8f, y = 56f, anchor = HudAnchor.CENTER_RIGHT),
            listOf("Red dragon: 2.40s · Priority", "Relics spawn: 1.50s"))
    }
    private val dragonOrder = group("Dragons") {
        text("priority_order", "Priority order", defaultDragonOrder.joinToString(", ") { it.label })
    }
    private val splitDragons = group("Dragons") { toggle("split_dragons", "Split dragon priority") }
    private val statueWaypoints = group("Dragons") { toggle("statue_waypoints", "Statue waypoints", true) }
    private val iceSprayAlerts = group("Dragons") { toggle("ice_spray_alerts", "Ice Spray alerts", true) }
    private val cauldronWaypoints = group("Relics") { toggle("cauldron_waypoints", "Cauldron waypoints", true) }
    private val relicSpawnTimer = group("Relics") { toggle("relic_spawn_timer", "Relic spawn timer", true) }

    private data class LivingDragon(val entity: EnderDragon, val since: Long, var sprayed: Boolean = false)
    private data class HeldRelic(val player: String, val pickedAt: Long)

    private val spawning = linkedMapOf<WitherDragon, Long>()
    private val livingDragons = mutableMapOf<WitherDragon, LivingDragon>()
    private val lastDragon = mutableMapOf<WitherDragon, UUID>()
    private val intactStatues = mutableSetOf<WitherDragon>()
    private val heldRelics = linkedMapOf<WitherDragon, HeldRelic>()
    private val placedRelics = mutableSetOf<WitherDragon>()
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
    private var inDragonPhase = false
    private var finished = false
    private var relicsSpawnAt: Long? = null
    private var priority: WitherDragon? = null
    private var hudLines = emptyList<String>()

    init {
        listen<ChatMessageEvent>(GsmMod.events) { if (!it.actionbar) onChat(it.plain.trim()) }
        listen<ClientTickEvent>(GsmMod.events, handler = ::onTick)
        listen<SoundEvent>(GsmMod.events, handler = ::onSound)
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        HudManager.registerCustomHud(this, dragonHud) { preview ->
            val lines = when {
                preview -> dragonHud.previewLines
                run == DungeonState.run -> hudLines
                else -> emptyList()
            }
            if (lines.isEmpty()) null else HudText.lines(lines)
        }
    }

    override fun onDisable() = clear()

    private fun clear() {
        stopPacketTap()
        run = DungeonState.run
        now = 0
        inDragonPhase = false
        finished = false
        relicsSpawnAt = null
        priority = null
        hudLines = emptyList()
        spawning.clear()
        livingDragons.clear()
        lastDragon.clear()
        intactStatues.clear()
        heldRelics.clear()
        placedRelics.clear()
    }

    private fun onChat(line: String) {
        if (run != DungeonState.run) clear()
        if (finished || DungeonState.progress?.floor != DungeonFloor.M7) return
        if (line.startsWith("☠ Defeated ") || DungeonState.progress?.abandoned == true) {
            clear()
            finished = true
            return
        }
        val message = DungeonBossParser.parse(line)
        if (message == DungeonBossMessage.RunCompleted) {
            clear()
            finished = true
            return
        }
        if (message is DungeonBossMessage.PhaseStarted && message.phase == DungeonBossPhase.WITHER_KING) {
            inDragonPhase = true
            val client = Minecraft.getInstance()
            client.level?.let { startPacketTap(client, it) }
        }
        if (!inDragonPhase && DungeonState.progress?.bossEntered != true) return
        val pickup = parseRelicPickup(line) ?: return
        if (pickup.dragon !in placedRelics) heldRelics.putIfAbsent(pickup.dragon, HeldRelic(pickup.player, now))
    }

    private fun onSound(event: SoundEvent) {
        if (run != DungeonState.run || finished || relicsSpawnAt != null) return
        val progress = DungeonState.progress ?: return
        if (progress.floor != DungeonFloor.M7 || !progress.bossEntered || progress.abandoned) return
        val sound = event.sound
        if (sound.y <= RELIC_DEATH_SOUND_MAX_Y && sound.identifier == SoundEvents.WITHER_HURT.location() &&
            FloorBossLogic.isWitherDeathSound(sound.volume, sound.pitch)
        ) relicsSpawnAt = now + RELIC_SPAWN_TICKS
    }

    private fun onTick(event: ClientTickEvent) {
        if (run != DungeonState.run) clear()
        val progress = DungeonState.progress ?: return
        if (progress.floor != DungeonFloor.M7 || !progress.bossEntered || progress.abandoned || finished) return
        val level = event.client.level ?: return
        val player = event.client.player ?: return
        now++
        if (!inDragonPhase && dragonArena.contains(player.position())) inDragonPhase = true
        if (inDragonPhase) {
            startPacketTap(event.client, level)
            livingDragons.entries.removeIf { (_, dragon) -> !dragon.entity.isAlive }
            if (now % 2 == 0L) scanDragons(level)
            if (iceSprayAlerts.value && now % 4 == 0L) scanIceSprays(level)
            spawning.entries.removeIf { it.value + 4 < now }
        }
        if (now % 4 == 0L && heldRelics.isNotEmpty()) scanPlacedRelics(level)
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
                    livingDragons.remove(dragon)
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
            ClientFeedback.sendClientMessage("${dragon.label} dragon Ice Sprayed in $timing")
        }
    }

    private fun scanPlacedRelics(level: ClientLevel) {
        val stands = level.getEntitiesOfClass(ArmorStand::class.java, cauldronArea)
        val iterator = heldRelics.iterator()
        while (iterator.hasNext()) {
            val (dragon, pickup) = iterator.next()
            val cauldron = dragon.relicCauldron
            val placed = stands.any { stand ->
                abs(stand.x - cauldron.x - 0.5) < RELIC_PLACEMENT_RANGE &&
                    abs(stand.z - cauldron.z - 0.5) < RELIC_PLACEMENT_RANGE &&
                    (SkyBlockItemUtil.metadata(stand.getItemBySlot(EquipmentSlot.HEAD)).id == dragon.relicId ||
                        SkyBlockItemUtil.metadata(stand.getItemBySlot(EquipmentSlot.MAINHAND)).id == dragon.relicId)
            }
            if (!placed) continue
            iterator.remove()
            placedRelics.add(dragon)
            val elapsed = tickSeconds((now - pickup.pickedAt).toInt())
            PopupManager.toast("${dragon.label} relic placed", "${pickup.player} · $elapsed", accentColor = dragon.color,
                tag = "m7_relic_${dragon.name}")
        }
    }

    private fun updateHud(playerName: String) {
        val pending = spawning.filterValues { it > now }
        val deadlines = pending.values
        val canSplit = splitDragons.value && deadlines.size == 2 &&
            abs(deadlines.first() - deadlines.last()) <= SIMULTANEOUS_SPAWN_TICKS
        val power = if (canSplit) {
            DungeonBossParser.parseBlessings(GsmMod.skyBlock.tabLines)[DungeonBlessing.POWER]?.value ?: 0
        } else 0
        val order = if (pending.size > 1) {
            dragonOrder.value.split(',').mapNotNull { token -> WitherDragon.entries.firstOrNull { it.label.equals(token.trim(), true) } } +
                defaultDragonOrder
        } else defaultDragonOrder
        priority = selectPriorityDragon(pending.keys.toList(), power, DungeonState.teammates[playerName.lowercase()]?.name.orEmpty(), order)
        hudLines = buildList {
            for ((dragon, deadline) in pending) {
                val suffix = if (dragon == priority) " · Priority" else ""
                add("${dragon.label} dragon: ${tickSeconds((deadline - now).toInt())}$suffix")
            }
            for ((dragon, active) in livingDragons) {
                val hp = active.entity.health
                val status = if (hp > DRAGON_HEALTH_SYNC_THRESHOLD) "${formatCoins(hp.toDouble())} HP" else "Alive"
                val sprayed = if (active.sprayed) " · Ice Sprayed" else ""
                add("${dragon.label} dragon: $status$sprayed")
            }
            if (relicSpawnTimer.value) ticksLeft(relicsSpawnAt, now)?.let { add("Relics spawn: ${tickSeconds(it)}") }
        }
    }

    private fun render(event: WorldRenderEvent) {
        if (run != DungeonState.run || finished) return
        val spawns = spawning.takeIf { statueWaypoints.value }.orEmpty()
        val relics = heldRelics.keys.takeIf { cauldronWaypoints.value }.orEmpty()
        if (spawns.isEmpty() && relics.isEmpty()) return
        WorldRenderUtil.drawGizmos(event.context, throughWalls = true) {
            for ((dragon, deadline) in spawns) {
                if (deadline <= now) continue
                val statue = dragon.statue
                val lineWidth = if (dragon == priority) 3f else 1.5f
                WorldRenderUtil.emitBox(this, dragon.spawnBox, dragon.color, lineWidth = lineWidth)
                WorldRenderUtil.emitBlockBox(this, statue.x, statue.y, statue.z, dragon.color)
            }
            for (dragon in relics) {
                val pos = dragon.relicCauldron
                WorldRenderUtil.emitBlockBox(this, pos.x, pos.y, pos.z, dragon.color)
                addText(
                    Vec3(pos.x + 0.5, pos.y + 1.4, pos.z + 0.5), "${dragon.label} relic",
                    TextGizmo.Style.forColorAndCentered(dragon.color).withScale(1f),
                )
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
                        dragon !in spawning
                    ) {
                        livingDragons.remove(dragon)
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
