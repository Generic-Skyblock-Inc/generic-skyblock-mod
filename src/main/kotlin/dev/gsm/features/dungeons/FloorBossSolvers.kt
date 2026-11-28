package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.SoundEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.interpolatedBox
import dev.gsm.util.stripFormatting
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.gizmos.TextGizmo
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.entity.boss.wither.WitherBoss
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.FlowerPotBlock
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.chunk.status.ChunkStatus
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import java.util.function.Predicate

internal object FloorBossSolvers : Feature(
    "floor_boss_solvers", "Floor Boss Solvers & Timers", "boss highlights and countdowns", Category.DUNGEONS,
    islands = setOf(SkyBlockIsland.CATACOMBS), defaultEnabled = true,
) {
    private const val ARENA_RADIUS = 44
    private const val ARENA_HEIGHT_RADIUS = 8
    private const val MAXOR_DAMAGEABLE_HEALTH = 500f
    private val flowerPot = Predicate<BlockState> { it.block is FlowerPotBlock }
    private val maxorCenter = Vec3(73.5, 221.0, 73.5)
    private val maxorArena = AABB.ofSize(maxorCenter, 96.0, 36.0, 96.0)
    private val lividNamesByWool = FloorBossLogic.lividNames.entries.associate { (color, name) ->
        Blocks.WOOL.pick(color) to "$name Livid"
    }

    private val bossTimerHud = group("HUD") {
        hud("boss_timer_hud", "Boss timers", HudBounds(y = 80f, anchor = HudAnchor.TOP_CENTER),
            listOf("Goldor death tick: 1.50s (30t)", "Core entrance: 3/5"))
    }
    private val spiritBearTimer = group("F4 / M4") { toggle("spirit_bear_timer", "Spirit Bear timer", true) }
    private val lividHighlight = group("F5 / M5") { toggle("livid_highlight", "Livid highlight", true) }
    private val lividIceSpray = group("F5 / M5") { toggle("livid_ice_spray", "Ice Spray reminder", true) }
    private val terracottaTimers = group("F6 / M6") { toggle("terracotta_timers", "Terracotta timers", true) }
    private val maxorTimers = group("F7 / M7") { toggle("maxor_timers", "Maxor crystals", true) }
    private val stormTimers = group("F7 / M7") { toggle("storm_timers", "Storm timers", true) }
    private val goldorTimers = group("F7 / M7") { toggle("goldor_timers", "Goldor clock and Core counter", true) }
    private val necronTimer = group("F7 / M7") { toggle("necron_timer", "Necron DPS timer", true) }

    private data class PotLabel(val position: BlockPos, val text: String, val color: Int, val ticks: Int)
    private data class CoreCount(val inside: Int, val total: Int)

    private val spiritBear = SpiritBearTimer()
    private val terracottas = TerracottaWakeups()
    private val floorSeven = FloorSevenTimers()
    private var run = DungeonState.run
    private var now = 0L
    private var completed = false
    private var lividIceSprayAt: Long? = null
    private var lividStarted = false
    private var livid: Player? = null
    private var terracottaArena: BlockPos? = null
    private var potLabels = emptyList<PotLabel>()
    private var maxor: WitherBoss? = null
    private var maxorDamageable = false
    private var coreCount: CoreCount? = null
    private var hudLines = emptyList<String>()

    init {
        listen<ChatMessageEvent>(GsmMod.events) { if (!it.actionbar) onChat(it.plain.trim()) }
        listen<ClientTickEvent>(GsmMod.events, handler = ::onTick)
        listen<SoundEvent>(GsmMod.events, handler = ::onSound)
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        HudManager.registerCustomHud(this, bossTimerHud) { preview ->
            val lines = when {
                preview -> bossTimerHud.previewLines
                run == DungeonState.run -> hudLines
                else -> emptyList()
            }
            if (lines.isEmpty()) null else HudText.lines(lines)
        }
    }

    override fun onDisable() = clear()

    private fun clear() {
        run = DungeonState.run
        now = 0
        completed = false
        spiritBear.clear()
        terracottas.clear()
        floorSeven.clear()
        lividIceSprayAt = null
        lividStarted = false
        livid = null
        terracottaArena = null
        potLabels = emptyList()
        maxor = null
        maxorDamageable = false
        coreCount = null
        hudLines = emptyList()
    }

    private fun onChat(line: String) {
        if (run != DungeonState.run) clear()
        if (completed) return
        val progress = DungeonState.progress ?: return
        val message = DungeonBossParser.parse(line)
        if (message == DungeonBossMessage.RunCompleted || progress.abandoned || line.startsWith("☠ Defeated ")) {
            clear()
            completed = true
            return
        }
        when (progress.floor) {
            DungeonFloor.F5, DungeonFloor.M5 -> if (line == FloorBossLogic.LIVID_OPENING && !lividStarted) {
                lividStarted = true
                lividIceSprayAt = now + FloorBossLogic.LIVID_ICE_SPRAY_TICKS
            }
            DungeonFloor.F6, DungeonFloor.M6 -> {
                terracottas.observeChat(line)
                if (terracottas.finished) potLabels = emptyList()
            }
            DungeonFloor.F7, DungeonFloor.M7 -> when {
                message is DungeonBossMessage.PhaseStarted -> floorSeven.enter(message.phase, now)
                message == DungeonBossMessage.CoreOpening -> floorSeven.openCore()
                line == FloorBossLogic.NECRON_ALTERNATE_OPENING -> floorSeven.enter(DungeonBossPhase.NECRON, now)
                line in FloorBossLogic.stormLightningLines -> floorSeven.stormLightning(now)
                line in FloorBossLogic.stormCrushedLines -> floorSeven.stormCrushed()
                floorSeven.phase == DungeonBossPhase.MAXOR -> FloorBossLogic.crystalPicker(line)?.let(floorSeven::pickCrystal)
            }
            else -> Unit
        }
    }

    private fun onSound(event: SoundEvent) {
        if (run != DungeonState.run || completed) return
        if (event.sound.identifier == SoundEvents.WITHER_HURT.location() &&
            FloorBossLogic.isWitherDeathSound(event.sound.volume, event.sound.pitch)
        ) floorSeven.stormHurt(now)
    }

    private fun onTick(event: ClientTickEvent) {
        if (run != DungeonState.run) clear()
        val progress = DungeonState.progress ?: return
        if (!progress.bossEntered || progress.abandoned || completed) return
        val level = event.client.level ?: return
        val player = event.client.player ?: return
        now++
        when (progress.floor) {
            DungeonFloor.F4, DungeonFloor.M4 -> updateSpiritBear(level)
            DungeonFloor.F5, DungeonFloor.M5 -> updateLivid(level)
            DungeonFloor.F6, DungeonFloor.M6 -> if (terracottaTimers.value && !terracottas.finished) {
                val arena = terracottaArena ?: player.blockPosition().also { terracottaArena = it }
                if (now % 4 == 0L) scanTerracottaPots(level, arena, progress.floor)
                potLabels = terracottas.active(now).map { (position, ticks) ->
                    val color = when {
                        ticks > 100 -> HudText.GREEN
                        ticks > 40 -> HudText.YELLOW
                        else -> HudText.RED
                    }
                    PotLabel(position, tickSeconds(ticks), color, ticks)
                }
            }
            DungeonFloor.F7, DungeonFloor.M7 -> {
                if (maxorTimers.value && floorSeven.phase == DungeonBossPhase.MAXOR) updateMaxor(level)
                if (goldorTimers.value && floorSeven.coreOpen && now % 4 == 0L) updateCoreCount(level, player)
            }
            else -> Unit
        }
        updateHud()
    }

    private fun updateSpiritBear(level: ClientLevel) {
        val position = FloorBossLogic.spiritBearLamp
        if (!level.hasChunk(position.x shr 4, position.z shr 4)) return
        val lamp = when (level.getBlockState(position).block) {
            Blocks.COAL_BLOCK -> SpiritBearTimer.Lamp.COAL
            Blocks.SEA_LANTERN -> SpiritBearTimer.Lamp.LANTERN
            else -> SpiritBearTimer.Lamp.OTHER
        }
        if (spiritBear.observe(lamp, now) && spiritBearTimer.value) {
            PopupManager.banner("Spirit Bear", "Spawns in ${tickSeconds(FloorBossLogic.SPIRIT_BEAR_TICKS)}", tag = "spirit_bear")
        }
    }

    private fun updateLivid(level: ClientLevel) {
        if (lividIceSprayAt == now) {
            lividIceSprayAt = null
            if (lividIceSpray.value) PopupManager.banner("Ice Spray Livid", tag = "livid_ice_spray")
        }
        if (!lividHighlight.value || now % 4 != 0L) return
        val target = lividNamesByWool[level.getBlockState(FloorBossLogic.lividWool).block]
        livid = target?.let { name -> level.players().firstOrNull { it.isAlive && stripFormatting(it.name.string) == name } }
    }

    private fun scanTerracottaPots(level: ClientLevel, arena: BlockPos, floor: DungeonFloor) {
        terracottas.removeMissing { level.hasChunk(it.x shr 4, it.z shr 4) && !flowerPot.test(level.getBlockState(it)) }
        val minChunkX = (arena.x - ARENA_RADIUS) shr 4
        val maxChunkX = (arena.x + ARENA_RADIUS) shr 4
        val minChunkZ = (arena.z - ARENA_RADIUS) shr 4
        val maxChunkZ = (arena.z + ARENA_RADIUS) shr 4
        val minY = maxOf(level.minY, arena.y - ARENA_HEIGHT_RADIUS)
        val maxY = minOf(level.maxY, arena.y + ARENA_HEIGHT_RADIUS)
        for (chunkX in minChunkX..maxChunkX) for (chunkZ in minChunkZ..maxChunkZ) {
            val chunk = level.chunkSource.getChunk(chunkX, chunkZ, ChunkStatus.FULL, false) ?: continue
            for (sectionY in (minY shr 4)..(maxY shr 4)) {
                val section = chunk.getSection(chunk.getSectionIndexFromSectionY(sectionY))
                if (!section.maybeHas(flowerPot)) continue
                val baseX = chunkX shl 4
                val baseY = sectionY shl 4
                val baseZ = chunkZ shl 4
                for (x in 0..15) for (z in 0..15) {
                    val dx = baseX + x - arena.x
                    val dz = baseZ + z - arena.z
                    if (dx * dx + dz * dz > ARENA_RADIUS * ARENA_RADIUS) continue
                    for (y in maxOf(0, minY - baseY)..minOf(15, maxY - baseY)) {
                        if (flowerPot.test(section.getBlockState(x, y, z))) {
                            terracottas.observePot(BlockPos(baseX + x, baseY + y, baseZ + z), floor, now)
                        }
                    }
                }
            }
        }
    }

    private fun updateMaxor(level: ClientLevel) {
        if (maxor?.isAlive != true && now % 4 == 0L) {
            maxor = level.getEntitiesOfClass(WitherBoss::class.java, maxorArena) {
                it.isAlive && (!it.hasCustomName() || it.name.string.contains("Maxor"))
            }.minByOrNull { it.distanceToSqr(maxorCenter) }
        }
        val boss = maxor?.takeIf { it.isAlive } ?: return
        val damageable = boss.health >= MAXOR_DAMAGEABLE_HEALTH
        if (damageable && !maxorDamageable) floorSeven.maxorLaser(now)
        maxorDamageable = damageable
    }

    private fun updateCoreCount(level: ClientLevel, player: Player) {
        val team = DungeonState.teammates.keys + player.gameProfile.name().lowercase()
        val inside = level.players().count {
            it.gameProfile.name().lowercase() in team && FloorBossLogic.inCore(it.x, it.y, it.z)
        }
        coreCount = CoreCount(inside, team.size)
    }

    private fun updateHud() {
        hudLines = buildList {
            if (spiritBearTimer.value) addTimer("Spirit Bear", spiritBear.remaining(now))
            if (lividIceSpray.value) addTimer("Ice Spray Livid", ticksLeft(lividIceSprayAt, now))
            if (terracottaTimers.value) addTimer("Terracotta wake-up", potLabels.minOfOrNull { it.ticks })
            if (maxorTimers.value) {
                addTimer("Maxor crystals respawn", floorSeven.crystalsRemaining(now))
                val pickers = floorSeven.crystalPickers
                if (pickers.isNotEmpty()) add("Crystal pickups: ${pickers.joinToString(", ")}")
            }
            if (stormTimers.value) {
                addTimer("Terminals open", floorSeven.terminalsRemaining(now))
                addTimer("Purple pad", floorSeven.purplePadRemaining(now))
                addTimer("Lightning crush", floorSeven.crushRemaining(now))
            }
            if (goldorTimers.value) {
                addTimer("Goldor death tick", floorSeven.goldorRemaining(now))
                if (floorSeven.coreOpen) coreCount?.let { add("Core entrance: ${it.inside}/${it.total}") }
            }
            if (necronTimer.value) addTimer("Necron DPS", floorSeven.necronRemaining(now))
        }
    }

    private fun MutableList<String>.addTimer(label: String, ticks: Int?) {
        if (ticks != null) add("$label: ${tickSeconds(ticks)} (${ticks}t)")
    }

    private fun render(event: WorldRenderEvent) {
        if (run != DungeonState.run || completed) return
        val body = livid?.takeIf { lividHighlight.value && it.isAlive }
        val labels = potLabels.takeIf { terracottaTimers.value }.orEmpty()
        if (body == null && labels.isEmpty()) return
        WorldRenderUtil.drawGizmos(event.context, throughWalls = true) {
            if (body != null) {
                WorldRenderUtil.emitBox(this, body.interpolatedBox(event.tickDelta, inflate = 0.06), 0xFFFF55FF.toInt())
            }
            for ((pos, label, color) in labels) {
                addText(Vec3(pos.x + 0.5, pos.y + 1.0, pos.z + 0.5), label, TextGizmo.Style.forColorAndCentered(color).withScale(1f))
            }
        }
    }
}
