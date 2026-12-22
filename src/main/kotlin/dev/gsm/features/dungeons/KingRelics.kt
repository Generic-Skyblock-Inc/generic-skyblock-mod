package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.ServerTickEvent
import dev.gsm.core.event.SoundEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.SortedMapStore
import dev.gsm.util.GizmoDepth
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.formatSecondsHundredths
import dev.gsm.util.nowMs
import dev.gsm.util.stripFormatting
import kotlinx.serialization.builtins.serializer
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.gizmos.TextGizmo
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import kotlin.math.abs
import kotlin.math.roundToInt

@GsmFeature
internal object KingRelics : Feature(
    "king_relics", "King Relics", "m7 relic cauldrons and spawn timer", Category.DUNGEONS,
    islands = setOf(SkyBlockIsland.CATACOMBS), defaultEnabled = true,
) {
    private const val RELIC_DEATH_SOUND_MAX_Y = 100.0
    private const val RELIC_PLACEMENT_RANGE = 1.5
    private const val WITHER_KING_ARENA_MAX_Y = 45.0
    private const val NECRON_DEATH_LINE = "[BOSS] Necron: All this, for nothing..."
    private val cauldronArea = AABB(47.0, 5.0, 39.0, 62.0, 11.0, 47.0)

    private val cauldronWaypoints = group("Waypoints & Tracer") { toggle("cauldron_waypoints", "Cauldron Waypoints", true) }
    private val prePickupCauldron = group("Waypoints & Tracer") {
        toggle("pre_pickup_cauldron", "Show Class Cauldron Before Pickup", true, visibleWhen = { cauldronWaypoints.value })
    }
    private val relicTracer = group("Waypoints & Tracer") {
        toggle("relic_tracer", "Relic Tracer", true)
            .describedAs("draws a line to your class relic until its picked up")
    }
    private val tracerWidth = group("Waypoints & Tracer") {
        slider("tracer_width", "Tracer Width", 2.5, 1.0..6.0, visibleWhen = { relicTracer.value })
    }
    private val relicSpawnTimer = group("Timer & PBs") { toggle("relic_spawn_timer", "Relic Spawn Timer", true) }
    private val relicHud = group("Timer & PBs") {
        hud(
            "relic_hud", "Relic Spawn", HudBounds(x = 0f, y = 64f, anchor = HudAnchor.TOP_CENTER),
            listOf("Relics spawn in 1.50s"), toggle = relicSpawnTimer,
        )
    }
    private val relicPbsEnabled = group("Timer & PBs") { toggle("relic_pbs", "Track Relic Placement PBs", true) }

    private data class HeldRelic(val player: String, val pickedAtMs: Long)

    private val relicPbs by lazy {
        SortedMapStore(GsmPaths.default.resolveFile(GsmPaths.default.relicPbsFile), "gsm-relic-pbs-", Long.serializer(), Map<String, Long>::isEmpty)
    }
    private val heldRelics = linkedMapOf<WitherDragon, HeldRelic>()
    private val placedRelics = mutableSetOf<WitherDragon>()
    private var run = DungeonState.run
    private var now = 0L
    private var necronStarted = false
    private var witherKingStarted = false
    private var finished = false
    private var relicsSpawnAt: Long? = null
    private var relicSpawnSoundPlayed = false
    private var hudLines = emptyList<HudLine>()

    init {
        listen<ChatMessageEvent>(GsmMod.events) { if (!it.actionbar) onChat(stripFormatting(it.plain).trim()) }
        listen<ServerTickEvent>(GsmMod.events) {
            if (run != DungeonState.run) clear()
            val progress = DungeonState.progress ?: return@listen
            if (progress.floor != DungeonFloor.M7 || finished || !progress.bossEntered || DungeonState.runFinished || progress.abandoned) return@listen
            now++
            updateHud()
        }
        listen<ClientTickEvent>(GsmMod.events, handler = ::onTick)
        listen<SoundEvent>(GsmMod.events, handler = ::onSound)
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        HudManager.registerLineHud(this, relicHud, preview = { listOf(spawnLine(30)) }) {
            if (run == DungeonState.run) hudLines else emptyList()
        }
    }

    override fun onDisable() = clear()

    private fun clear() {
        run = DungeonState.run
        now = 0
        necronStarted = false
        witherKingStarted = false
        finished = false
        relicsSpawnAt = null
        relicSpawnSoundPlayed = false
        hudLines = emptyList()
        heldRelics.clear()
        placedRelics.clear()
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
        val phase = (message as? DungeonBossMessage.PhaseStarted)?.phase
        if (phase == DungeonBossPhase.NECRON || line == FloorBossLogic.NECRON_ALTERNATE_OPENING) necronStarted = true
        if (phase == DungeonBossPhase.WITHER_KING) {
            witherKingStarted = true
            if (line == NECRON_DEATH_LINE && relicsSpawnAt == null) {
                relicsSpawnAt = now + RELIC_SPAWN_TICKS
                relicSpawnSoundPlayed = false
            }
        }
        if (!witherKingStarted && DungeonState.progress?.bossEntered != true) return
        val pickup = parseRelicPickup(line) ?: return
        if (pickup.dragon !in placedRelics) heldRelics.putIfAbsent(pickup.dragon, HeldRelic(pickup.player, nowMs()))
    }

    private fun onSound(event: SoundEvent) {
        if (run != DungeonState.run || finished || DungeonState.runFinished || relicsSpawnAt != null) return
        val progress = DungeonState.progress ?: return
        if (progress.floor != DungeonFloor.M7 || !progress.bossEntered || progress.abandoned) return
        val sound = event.sound
        if (sound.y <= RELIC_DEATH_SOUND_MAX_Y && sound.identifier == SoundEvents.WITHER_HURT.location() &&
            FloorBossLogic.isWitherDeathSound(sound.volume, sound.pitch)
        ) {
            relicsSpawnAt = now + RELIC_SPAWN_TICKS
            relicSpawnSoundPlayed = false
        }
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
        if (event.client.player == null) return
        if (heldRelics.isNotEmpty()) scanPlacedRelics(level)
        updateHud()
    }

    private fun updateHud() {
        val target = relicsSpawnAt
        if (target != null && now >= target && !relicSpawnSoundPlayed) {
            relicSpawnSoundPlayed = true
            if (relicSpawnTimer.value) {
                ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP, volume = 1f, pitch = 1.4f)
            }
        }
        val spawnsIn = ticksLeft(relicsSpawnAt, now)?.takeIf { relicSpawnTimer.value }
        hudLines = listOfNotNull(spawnsIn?.let(::spawnLine))
    }

    private fun spawnLine(ticks: Int): HudLine {
        val ratio = (1.0 - ticks.toDouble() / RELIC_SPAWN_TICKS).coerceIn(0.0, 1.0)
        val filled = (ratio * 10.0).roundToInt().coerceIn(0, 10)
        val bar = "[" + "|".repeat(filled) + ".".repeat(10 - filled) + "]"
        return HudLine(listOf(
            HudSpan("Relics spawn in ", HudText.LABEL),
            HudSpan(tickSeconds(ticks), HudText.AQUA),
            HudSpan(" $bar", HudText.MUTED),
        ))
    }

    private fun scanPlacedRelics(level: ClientLevel) {
        val stands = level.getEntitiesOfClass(ArmorStand::class.java, cauldronArea)
        val iterator = heldRelics.iterator()
        val self = Minecraft.getInstance().player?.gameProfile?.name()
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
            val elapsedMs = (nowMs() - pickup.pickedAtMs).coerceAtLeast(0L)
            val elapsed = formatSecondsHundredths(elapsedMs)
            val isOwn = self != null && pickup.player.equals(self, ignoreCase = true)
            var pbSuffix = ""
            if (isOwn && relicPbsEnabled.value && elapsedMs > 0L) {
                val stored = runCatching { relicPbs.load().toMutableMap() }.getOrDefault(mutableMapOf())
                val prev = stored[dragon.name]
                val isNew = prev == null || elapsedMs < prev
                if (isNew) {
                    stored[dragon.name] = elapsedMs
                    runCatching { relicPbs.save(stored) }
                }
                pbSuffix = when {
                    prev == null -> ", first pb"
                    isNew -> ", new pb, was ${formatSecondsHundredths(prev)}"
                    else -> ", pb ${formatSecondsHundredths(prev)}"
                }
                ClientFeedback.sendClientMessage("${dragon.label.lowercase()} relic placed in $elapsed$pbSuffix")
            }
            PopupManager.toast("${dragon.label} relic placed", "${pickup.player}, $elapsed$pbSuffix", accentColor = dragon.color,
                tag = "m7_relic_${dragon.name}")
        }
    }

    private fun unclaimedClassRelic(self: String): WitherDragon? {
        if (heldRelics.values.any { it.player.equals(self, ignoreCase = true) }) return null
        return relicForClass(DungeonState.teammates[self]?.name.orEmpty())?.takeIf { it !in placedRelics }
    }

    private fun render(event: WorldRenderEvent) {
        if (run != DungeonState.run || finished) return
        val player = Minecraft.getInstance().player ?: return
        val classRelic = if (necronStarted || witherKingStarted) unclaimedClassRelic(player.gameProfile.name().lowercase()) else null
        val targets = linkedSetOf<WitherDragon>()
        if (cauldronWaypoints.value) {
            targets.addAll(heldRelics.keys)
            if (prePickupCauldron.value && witherKingStarted) classRelic?.let(targets::add)
        }
        val traced = classRelic?.takeIf { relicTracer.value && it !in heldRelics && player.y <= WITHER_KING_ARENA_MAX_Y }
        if (targets.isEmpty() && traced == null) return
        WorldRenderUtil.drawGizmos(event.context, GizmoDepth.THROUGH_WALLS) {
            for (dragon in targets) {
                val pos = dragon.relicCauldron
                WorldRenderUtil.emitBlockBox(this, pos.x, pos.y, pos.z, dragon.color)
                addText(
                    Vec3(pos.x + 0.5, pos.y + 1.4, pos.z + 0.5), "${dragon.label} relic",
                    TextGizmo.Style.forColorAndCentered(dragon.color).withScale(1f),
                )
            }
            if (traced != null) {
                val eye = WorldRenderUtil.cameraPos(event.context).add(player.getViewVector(event.tickDelta))
                WorldRenderUtil.emitPolyline(
                    this,
                    listOf(eye, Vec3.atCenterOf(traced.relicPad)),
                    traced.color,
                    lineWidth = tracerWidth.value.toFloat(),
                )
            }
        }
    }
}
