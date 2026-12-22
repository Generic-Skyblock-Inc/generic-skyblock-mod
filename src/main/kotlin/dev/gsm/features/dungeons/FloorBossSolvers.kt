package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.EntityRenderCheck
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
import dev.gsm.util.ColorUtil
import dev.gsm.util.SortedMapStore
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.formatSecondsHundredths
import dev.gsm.util.interpolatedBox
import dev.gsm.util.nowMs
import dev.gsm.util.stripFormatting
import kotlinx.serialization.builtins.serializer
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.gizmos.TextGizmo
import net.minecraft.sounds.SoundEvents
import net.minecraft.util.ARGB
import net.minecraft.world.entity.boss.wither.WitherBoss
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.FlowerPotBlock
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.chunk.status.ChunkStatus
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import java.util.function.Predicate

@GsmFeature
internal object FloorBossSolvers : Feature(
    "floor_boss_solvers", "Floor Bosses", "boss highlights and countdowns", Category.DUNGEONS,
    islands = setOf(SkyBlockIsland.CATACOMBS), defaultEnabled = true,
) {
    private const val ARENA_RADIUS = 44
    private const val ARENA_HEIGHT_RADIUS = 8
    private const val MAXOR_DAMAGEABLE_HEALTH = 500f
    private const val SPIRIT_BOW_COLOR = 0xFFAA55FF.toInt()
    private const val GROUND_SEARCH_DEPTH = 4
    private const val GIANT_SCAN_RANGE = 64.0
    private const val GIANT_LABEL_COLOR = 0xFFFF5555.toInt()
    private const val SADAN_PLAYER_NAME = "Sadan "
    private val thornArena = AABB(-40.0, 60.0, -40.0, 50.0, 110.0, 50.0)
    private val flowerPot = Predicate<BlockState> { it.block is FlowerPotBlock }
    private val maxorCenter = Vec3(73.5, 221.0, 73.5)
    private val maxorArena = AABB.ofSize(maxorCenter, 96.0, 36.0, 96.0)
    private val lividNamesByWool = FloorBossLogic.lividNames.entries.associate { (color, name) ->
        Blocks.WOOL.pick(color) to "$name Livid"
    }

    private val showHud = group("HUD") { toggle("show_hud", "Boss Timers HUD", true) }
    private val bossTimerHud = group("HUD") {
        hud("boss_timer_hud", "Boss Timers", HudBounds(x = 0f, y = 86f, anchor = HudAnchor.TOP_CENTER),
            listOf("Storm pad: 0.75s (15t)", "Goldor death tick: 1.50s (30t)", "Core entrance: 3/5"), toggle = showHud)
    }
    private val timerFormat = group("HUD") {
        dropdown(
            "timer_format", "Timer Format", BossTimerFormat.entries.map { it.label }, BossTimerFormat.SECONDS_AND_TICKS.label,
            visibleWhen = { showHud.value && anyTimerEnabled() },
        )
    }
    private val guardianHealth = group("F3 / M3") { toggle("guardian_health", "Guardian Health", true) }
    private val spiritBearTimer = group("F4 / M4") { toggle("spirit_bear_timer", "Spirit Bear Timer", true) }
    private val spiritBearKills = group("F4 / M4") { toggle("spirit_bear_kills", "Spirit Bear Kill Count", true) }
    private val spiritBowBox = group("F4 / M4") { toggle("spirit_bow_box", "Spirit Bow Box", true) }
    private val spiritBowTimer = group("F4 / M4") { toggle("spirit_bow_timer", "Spirit Bow Timer", true) }
    private val lividHighlight = group("F5 / M5") { toggle("livid_highlight", "Livid Highlight", true) }
    private val lividColor = group("F5 / M5") {
        color("livid_color", "Livid Color", 0xFFFF55FF.toInt(), visibleWhen = { lividHighlight.value })
    }
    private val lividTitle = group("F5 / M5") { toggle("livid_title", "Show Correct Livid Name") }
    private val lividIceSpray = group("F5 / M5") { toggle("livid_ice_spray", "Ice Spray Reminder", true) }
    private val hideWrongLivids = group("F5 / M5") { toggle("hide_wrong_livids", "Hide Wrong Livids") }
    private val terracottaTimers = group("F6 / M6") { toggle("terracotta_timers", "Terracotta Timers", true) }
    private val giantHp = group("F6 / M6") { toggle("giant_hp_labels", "Giant HP at Their Feet", true) }
    private val maxorTimers = group("F7 / M7") { toggle("maxor_timers", "Maxor Crystals", true) }
    private val maxorCrystalAlert = group("F7 / M7") { toggle("maxor_crystal_alert", "Crystal Place Alert and PB", true) }
    private val stormTimers = group("F7 / M7") { toggle("storm_timers", "Storm Timers", true) }
    private val goldorTimers = group("F7 / M7") { toggle("goldor_timers", "Goldor Clock and Core Counter", true) }
    private val goldorCountUp = group("F7 / M7") { toggle("goldor_count_up", "Goldor Tick Count Up", visibleWhen = { goldorTimers.value }) }
    private val compactTickHud = group("F7 / M7") { toggle("compact_tick_hud", "Compact Goldor Tick", visibleWhen = { goldorTimers.value }) }
    private val necronTimer = group("F7 / M7") { toggle("necron_timer", "Necron DPS Timer", true) }
    private val stormPadTimer = group("F7 / M7") { toggle("storm_pad_timer", "Storm Pad and Lightning", true) }
    private val witherHighlight = group("F7 / M7") { toggle("wither_highlight", "Visible Wither Boss Highlight") }
    private val witherColor = group("F7 / M7") {
        color("wither_color", "Wither Color", 0xFFFF5555.toInt(), visibleWhen = { witherHighlight.value })
    }

    private data class PotLabel(val position: BlockPos, val text: String, val color: Int, val ticks: Int)
    private data class CoreCount(val inside: Int, val total: Int)
    private data class GiantLabel(val stand: ArmorStand, val text: String)

    private val spiritBear = SpiritBearTimer()
    private val spiritBow = SpiritBowTimer()
    private var bearKills: String? = null
    private var spiritBowBoxes = emptyList<AABB>()
    private var lividTarget: String? = null
    private val terracottas = TerracottaWakeups()
    private val floorSeven = FloorSevenTimers()
    private val storm = StormTimers()
    private var professorStarted = false
    private var guardianLines = emptyList<HudLine>()
    private val crystalPbs by lazy {
        SortedMapStore(GsmPaths.default.resolveFile(GsmPaths.default.crystalPbsFile), "gsm-crystal-pbs-", Long.serializer(), Map<String, Long>::isEmpty)
    }
    private var run = DungeonState.run
    private var now = 0L
    private var clientTick = 0L
    private var crystalPickedAtMs: Long? = null
    private var completed = false
    private var lividIceSprayAt: Long? = null
    private var lividStarted = false
    private var livid: Player? = null
    private val lividName = LividNameReveal()
    private var terracottaArena: BlockPos? = null
    private var potLabels = emptyList<PotLabel>()
    private val giants = GiantLabels()
    private var giantLabels = emptyList<GiantLabel>()
    private var maxor: WitherBoss? = null
    private var maxorDamageable = false
    private var visibleWither: WitherBoss? = null
    private var coreCount: CoreCount? = null
    private var hudLines = emptyList<HudLine>()

    init {
        listen<ChatMessageEvent>(GsmMod.events) { if (!it.actionbar) onChat(stripFormatting(it.plain).trim()) }
        listen<ServerTickEvent>(GsmMod.events) {
            if (run != DungeonState.run) clear()
            val progress = DungeonState.progress ?: return@listen
            if (!progress.bossEntered || completed || DungeonState.runFinished || progress.abandoned) return@listen
            now++
            updateHud()
        }
        listen<ClientTickEvent>(GsmMod.events, handler = ::onTick)
        listen<SoundEvent>(GsmMod.events, handler = ::onSound)
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        listen<EntityRenderCheck>(GsmMod.events) { check ->
            val correct = lividTarget?.takeIf { hideWrongLivids.value } ?: return@listen
            val entity = check.entity
            if ((entity is Player || entity is ArmorStand) && LividLogic.isWrongLivid(entity.name.string, correct)) check.hide()
        }
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        HudManager.registerLineHud(this, bossTimerHud, preview = ::previewLines) {
            if (run == DungeonState.run) hudLines else emptyList()
        }
    }

    override fun onDisable() = clear()

    private fun clear() {
        run = DungeonState.run
        now = 0
        clientTick = 0
        crystalPickedAtMs = null
        completed = false
        spiritBear.clear()
        spiritBow.clear()
        bearKills = null
        spiritBowBoxes = emptyList()
        lividTarget = null
        terracottas.clear()
        floorSeven.clear()
        storm.clear()
        professorStarted = false
        guardianLines = emptyList()
        lividIceSprayAt = null
        lividStarted = false
        livid = null
        lividName.clear()
        terracottaArena = null
        potLabels = emptyList()
        giants.clear()
        giantLabels = emptyList()
        maxor = null
        maxorDamageable = false
        visibleWither = null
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
            DungeonFloor.F3, DungeonFloor.M3 -> if (line == GuardianHealthParser.PROFESSOR_OPENING) professorStarted = true
            DungeonFloor.F4, DungeonFloor.M4 -> spiritBow.observeChat(line, now)
            DungeonFloor.F5, DungeonFloor.M5 -> if (line == FloorBossLogic.LIVID_OPENING && !lividStarted) {
                lividStarted = true
                lividIceSprayAt = now + FloorBossLogic.LIVID_ICE_SPRAY_TICKS
            }
            DungeonFloor.F6, DungeonFloor.M6 -> {
                giants.observeChat(line)
                terracottas.observeChat(line)
                if (terracottas.finished) potLabels = emptyList()
            }
            DungeonFloor.F7, DungeonFloor.M7 -> when {
                message is DungeonBossMessage.PhaseStarted -> {
                    val previous = floorSeven.phase
                    floorSeven.enter(message.phase, now)
                    if (floorSeven.phase != previous) {
                        if (message.phase != DungeonBossPhase.MAXOR) crystalPickedAtMs = null
                        if (message.phase == DungeonBossPhase.STORM) storm.stormStarted(now) else storm.stormEnded()
                    }
                }
                line == GoldorTaskChat.STORM_DEFEATED -> {
                    floorSeven.stormCrushed()
                    storm.stormEnded()
                }
                message == DungeonBossMessage.CoreOpening -> floorSeven.openCore()
                line == FloorBossLogic.NECRON_ALTERNATE_OPENING -> floorSeven.enter(DungeonBossPhase.NECRON, now)
                line in FloorBossLogic.stormLightningLines -> floorSeven.stormLightning(now)
                line in FloorBossLogic.stormCrushedLines -> floorSeven.stormCrushed()
                floorSeven.phase == DungeonBossPhase.MAXOR -> {
                    val self = Minecraft.getInstance().player?.gameProfile?.name()
                    FloorBossLogic.crystalPicker(line)?.let { picker ->
                        floorSeven.pickCrystal(picker)
                        if (self != null && picker.equals(self, ignoreCase = true)) {
                            crystalPickedAtMs = nowMs()
                            if (maxorCrystalAlert.value) PopupManager.banner("place crystal", "", tag = "maxor_crystal_place", urgent = true)
                        }
                    }
                    FloorBossLogic.crystalPlacer(line)?.let { placer ->
                        if (self != null && placer.equals(self, ignoreCase = true)) {
                            crystalPickedAtMs?.let { pickedAt -> recordCrystalPlace(progress.floor, nowMs() - pickedAt) }
                            crystalPickedAtMs = null
                        }
                    }
                }
            }
            else -> Unit
        }
    }

    fun observeTitle(title: String) {
        if (!enabled || run != DungeonState.run || completed) return
        val progress = DungeonState.progress ?: return
        if ((progress.floor == DungeonFloor.F4 || progress.floor == DungeonFloor.M4) && progress.bossEntered) {
            spiritBow.observeTitle(stripFormatting(title), now)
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
        if (DungeonState.runFinished || progress.abandoned) {
            if (!completed) {
                clear()
                completed = true
            }
            return
        }
        if (!progress.bossEntered || completed) return
        val level = event.client.level ?: return
        val player = event.client.player ?: return
        clientTick++
        when (progress.floor) {
            DungeonFloor.F3, DungeonFloor.M3 -> if (guardianHealth.value && professorStarted && clientTick % 4 == 0L) updateGuardians(level)
            DungeonFloor.F4, DungeonFloor.M4 -> {
                updateSpiritBear(level)
                if (clientTick % 4 == 0L) updateThornArena(level, progress.floor)
            }
            DungeonFloor.F5, DungeonFloor.M5 -> updateLivid(level)
            DungeonFloor.F6, DungeonFloor.M6 -> {
                if (clientTick % 4 == 0L) giantLabels = if (giantHp.value && giants.active) scanGiants(level, player) else emptyList()
                if (terracottaTimers.value && !terracottas.finished) updateTerracottas(level, player, progress.floor)
            }
            DungeonFloor.F7, DungeonFloor.M7 -> {
                if (maxorTimers.value && floorSeven.phase == DungeonBossPhase.MAXOR) updateMaxor(level)
                if (goldorTimers.value && floorSeven.coreOpen && clientTick % 4 == 0L) updateCoreCount(level, player)
                if (witherHighlight.value && clientTick % 2 == 0L) {
                    val area = AABB.ofSize(player.position(), 120.0, 80.0, 120.0)
                    visibleWither = level.getEntitiesOfClass(WitherBoss::class.java, area) { wither ->
                        wither.isAlive && !wither.isInvisible && wither.invulnerableTicks != 800 && wither.maxHealth > 300f &&
                            player.hasLineOfSight(wither)
                    }.minByOrNull { it.distanceToSqr(player) }
                } else if (!witherHighlight.value) {
                    visibleWither = null
                }
            }
            else -> Unit
        }
        updateHud()
    }

    private fun recordCrystalPlace(floor: DungeonFloor, elapsedMs: Long) {
        if (elapsedMs <= 0L) return
        val key = floor.name
        val stored = runCatching { crystalPbs.load().toMutableMap() }.getOrDefault(mutableMapOf())
        val prev = stored[key]
        val isNewPb = prev == null || elapsedMs < prev
        if (isNewPb) {
            stored[key] = elapsedMs
            runCatching { crystalPbs.save(stored) }
        }
        if (maxorCrystalAlert.value) {
            val formatted = formatSecondsHundredths(elapsedMs)
            val suffix = when {
                prev == null -> ", first pb"
                isNewPb -> ", new pb, was ${formatSecondsHundredths(prev)}"
                else -> ", pb ${formatSecondsHundredths(prev)}"
            }
            ClientFeedback.sendClientMessage("crystal placed in $formatted$suffix")
        }
    }

    private fun updateTerracottas(level: ClientLevel, player: Player, floor: DungeonFloor) {
        val arena = terracottaArena ?: player.blockPosition().also { terracottaArena = it }
        if (clientTick % 4 == 0L) scanTerracottaPots(level, arena, floor)
        potLabels = terracottas.active(now).map { (position, ticks) ->
            val color = when {
                ticks > 100 -> HudText.GREEN
                ticks > 40 -> HudText.YELLOW
                else -> HudText.RED
            }
            PotLabel(position, tickSeconds(ticks), color, ticks)
        }
    }

    private fun scanGiants(level: ClientLevel, player: Player): List<GiantLabel> {
        val sadanIsPlayer = level.players().any { it.name.string == SADAN_PLAYER_NAME }
        val area = AABB.ofSize(player.position(), GIANT_SCAN_RANGE * 2, GIANT_SCAN_RANGE * 2, GIANT_SCAN_RANGE * 2)
        return level.getEntitiesOfClass(ArmorStand::class.java, area) { stand ->
            stand.isAlive && stand.hasCustomName() && GiantLabels.isGiantLabel(stand.name.string, sadanIsPlayer) &&
                player.hasLineOfSight(stand)
        }.map { GiantLabel(it, stripFormatting(it.name.string)) }
    }

    private fun updateGuardians(level: ClientLevel) {
        val names = level.getEntitiesOfClass(ArmorStand::class.java, GuardianHealthParser.bossRoom) { it.hasCustomName() }
            .map { it.name.string }
        guardianLines = GuardianHealthParser.lines(names)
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
            PopupManager.banner("Spirit Bear", "spawns in ${tickSeconds(FloorBossLogic.SPIRIT_BEAR_TICKS)}", tag = "spirit_bear")
        }
    }

    private fun updateThornArena(level: ClientLevel, floor: DungeonFloor) {
        bearKills = if (spiritBearKills.value) {
            val lamps = ThornLogic.bearLamps(floor)
            if (lamps.all { level.hasChunk(it.x shr 4, it.z shr 4) }) {
                "${lamps.count { level.getBlockState(it).`is`(Blocks.SEA_LANTERN) }}/${lamps.size}"
            } else null
        } else null
        spiritBowBoxes = if (spiritBowBox.value) {
            level.getEntitiesOfClass(ArmorStand::class.java, thornArena) {
                stripFormatting(it.name.string).trim() == ThornLogic.SPIRIT_BOW_NAME
            }.map { bowBox(level, it) }
        } else emptyList()
    }

    private fun bowBox(level: ClientLevel, stand: ArmorStand): AABB {
        val start = stand.blockPosition()
        val ground = (0..GROUND_SEARCH_DEPTH).map { start.below(it) }.firstOrNull { !level.getBlockState(it).isAir } ?: start
        return AABB(ground.x + 0.25, ground.y + 1.0, ground.z + 0.25, ground.x + 0.75, ground.y + 2.975, ground.z + 0.75)
    }

    private fun updateLivid(level: ClientLevel) {
        val sprayAt = lividIceSprayAt
        if (sprayAt != null && now >= sprayAt) {
            lividIceSprayAt = null
            if (lividIceSpray.value) PopupManager.banner("Ice Spray Livid", tag = "livid_ice_spray", urgent = true)
        }
        if (!(lividHighlight.value || lividTitle.value || hideWrongLivids.value) || clientTick % 4 != 0L) return
        val target = lividNamesByWool[level.getBlockState(FloorBossLogic.lividWool).block]
        lividTarget = target?.takeIf { hideWrongLivids.value && lividStarted && lividIceSprayAt == null }
        if (lividTitle.value && lividStarted) {
            lividName.observe(target, invulnerabilityOver = lividIceSprayAt == null)?.let {
                PopupManager.banner(it, accentColor = lividColor.value, tag = "livid_name")
            }
        }
        livid = target?.takeIf { lividHighlight.value }?.let { name ->
            level.players().firstOrNull { it.isAlive && stripFormatting(it.name.string) == name }
        }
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
        if (maxor?.isAlive != true && clientTick % 4 == 0L) {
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
            if (guardianHealth.value) addAll(guardianLines)
            if (spiritBearTimer.value) addTimer("Spirit Bear", spiritBear.remaining(now))
            if (spiritBearKills.value && spiritBear.remaining(now) == null) {
                bearKills?.let { add(HudText.line("Spirit Bear kills", it)) }
            }
            if (spiritBowTimer.value) addTimer("Spirit Bow", spiritBow.remaining(now))
            if (lividIceSpray.value) addTimer("Ice spray Livid", ticksLeft(lividIceSprayAt, now))
            if (terracottaTimers.value) addTimer("Terracotta wake-up", potLabels.minOfOrNull { it.ticks })
            if ((maxorTimers.value || maxorCrystalAlert.value) && crystalPickedAtMs != null && floorSeven.phase == DungeonBossPhase.MAXOR) {
                add(HudLine(listOf(HudSpan("place crystal", HudText.WARN))))
            }
            if (maxorTimers.value) {
                addTimer("Maxor crystals respawn", floorSeven.crystalsRemaining(now))
                val pickers = floorSeven.crystalPickers
                if (pickers.isNotEmpty()) add(HudText.line("Crystal pickups", pickers.joinToString(", ")))
            }
            if (stormPadTimer.value) {
                addTimer("Storm pad", storm.padRemaining(now))
                addTimer("Storm lightning", storm.lightningRemaining(now))
            }
            if (stormTimers.value) {
                addTimer("Terminals open", floorSeven.terminalsRemaining(now))
                addTimer("Purple pad", floorSeven.purplePadRemaining(now))
                addTimer("Lightning crush", floorSeven.crushRemaining(now))
            }
        if (goldorTimers.value) {
                addTimer("Terminals start", floorSeven.termStartRemaining(now))
                val goldorTick = if (goldorCountUp.value) floorSeven.goldorCountUp(now) else floorSeven.goldorRemaining(now)
                if (goldorTick != null) {
                    if (compactTickHud.value) {
                        val color = if (goldorCountUp.value) {
                            when {
                                goldorTick >= 50 -> HudText.RED
                                goldorTick >= 40 -> HudText.WARN
                                else -> HudText.GOOD
                            }
                        } else {
                            when {
                                goldorTick <= 10 -> HudText.RED
                                goldorTick <= 20 -> HudText.WARN
                                else -> HudText.GOOD
                            }
                        }
                        val spans = when (BossTimerFormat.fromLabel(timerFormat.value)) {
                            BossTimerFormat.SECONDS_AND_TICKS -> listOf(HudSpan(tickSeconds(goldorTick), color), HudSpan(" (${goldorTick}t)", HudText.MUTED))
                            BossTimerFormat.SECONDS -> listOf(HudSpan(tickSeconds(goldorTick), color))
                            BossTimerFormat.TICKS -> listOf(HudSpan("${goldorTick}t", color))
                        }
                        add(HudLine(spans))
                    } else {
                        addTimer(if (goldorCountUp.value) "goldor tick" else "goldor death tick", goldorTick)
                    }
                }
                if (floorSeven.coreOpen) coreCount?.let { add(coreLine(it.inside, it.total)) }
            }
            if (necronTimer.value) addTimer("Necron DPS", floorSeven.necronRemaining(now))
        }
    }

    private fun anyTimerEnabled(): Boolean =
        spiritBearTimer.value || spiritBowTimer.value || lividIceSpray.value || terracottaTimers.value ||
            maxorTimers.value || stormPadTimer.value || stormTimers.value || goldorTimers.value || necronTimer.value

    private fun MutableList<HudLine>.addTimer(label: String, ticks: Int?) {
        if (ticks != null) add(timerLine(label, ticks))
    }

    private fun previewLines(): List<HudLine> =
        listOf(timerLine("Storm pad", 15), timerLine("Goldor death tick", 30), coreLine(3, 5))

    private fun timerLine(label: String, ticks: Int): HudLine =
        HudLine(listOf(HudSpan("$label: ", HudText.LABEL)) + BossTimerFormat.fromLabel(timerFormat.value).spans(ticks))

    private fun coreLine(inside: Int, total: Int): HudLine =
        HudText.line("Core entrance", "$inside/$total", HudText.progressColor(inside, total))

    private fun render(event: WorldRenderEvent) {
        if (run != DungeonState.run || completed) return
        val body = livid?.takeIf { lividHighlight.value && it.isAlive }
        val bossWither = visibleWither?.takeIf { witherHighlight.value && it.isAlive && !it.isInvisible }
        val labels = potLabels.takeIf { terracottaTimers.value }.orEmpty()
        val bows = spiritBowBoxes.takeIf { spiritBowBox.value }.orEmpty()
        val giantTexts = giantLabels.takeIf { giantHp.value }.orEmpty().filter { it.stand.isAlive }
        if (body == null && bossWither == null && labels.isEmpty() && bows.isEmpty() && giantTexts.isEmpty()) return
        val camera = WorldRenderUtil.cameraPos(event.context)
        WorldRenderUtil.drawGizmos(event.context) {
            for ((stand, text) in giantTexts) {
                val position = stand.getPosition(event.tickDelta)
                WorldRenderUtil.emitDistanceText(this, camera, position.x, position.y - GiantLabels.FEET_OFFSET, position.z, text, GIANT_LABEL_COLOR)
            }
            for (box in bows) WorldRenderUtil.emitBox(this, box, SPIRIT_BOW_COLOR)
            if (body != null) {
                val color = ARGB.opaque(lividColor.value)
                WorldRenderUtil.emitBox(this, body.interpolatedBox(event.tickDelta, inflate = 0.06), color, ColorUtil.withAlpha(color, 0x38))
            }
            if (bossWither != null) {
                WorldRenderUtil.emitBox(this, bossWither.interpolatedBox(event.tickDelta, inflate = 0.1), witherColor.value, lineWidth = 2.5f)
            }
            for ((pos, label, color) in labels) {
                addText(Vec3(pos.x + 0.5, pos.y + 1.0, pos.z + 0.5), label, TextGizmo.Style.forColorAndCentered(color).withScale(1f))
            }
        }
    }
}
