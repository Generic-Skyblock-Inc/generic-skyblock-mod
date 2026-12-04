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
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.stripFormatting
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.gizmos.TextGizmo
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import kotlin.math.abs

@GsmFeature
internal object KingRelics : Feature(
    "king_relics", "King Relics", "m7 relic cauldrons and spawn timer", Category.DUNGEONS,
    islands = setOf(SkyBlockIsland.CATACOMBS), defaultEnabled = true,
) {
    private const val RELIC_DEATH_SOUND_MAX_Y = 100.0
    private const val RELIC_PLACEMENT_RANGE = 1.5
    private val cauldronArea = AABB(47.0, 5.0, 39.0, 62.0, 11.0, 47.0)

    private val relicHud = hud(
        "relic_hud", "Relic Spawn", HudBounds(x = 0f, y = 28f, anchor = HudAnchor.TOP_CENTER),
        listOf("relics spawn in 1.50s"),
    )
    private val cauldronWaypoints = toggle("cauldron_waypoints", "Cauldron Waypoints", true)
    private val relicSpawnTimer = toggle("relic_spawn_timer", "Relic Spawn Timer", true)

    private data class HeldRelic(val player: String, val pickedAt: Long)

    private val heldRelics = linkedMapOf<WitherDragon, HeldRelic>()
    private val placedRelics = mutableSetOf<WitherDragon>()
    private var run = DungeonState.run
    private var now = 0L
    private var witherKingStarted = false
    private var finished = false
    private var relicsSpawnAt: Long? = null
    private var hudLines = emptyList<HudLine>()

    init {
        listen<ChatMessageEvent>(GsmMod.events) { if (!it.actionbar) onChat(stripFormatting(it.plain).trim()) }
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
        witherKingStarted = false
        finished = false
        relicsSpawnAt = null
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
        if (message is DungeonBossMessage.PhaseStarted && message.phase == DungeonBossPhase.WITHER_KING) witherKingStarted = true
        if (!witherKingStarted && DungeonState.progress?.bossEntered != true) return
        val pickup = parseRelicPickup(line) ?: return
        if (pickup.dragon !in placedRelics) heldRelics.putIfAbsent(pickup.dragon, HeldRelic(pickup.player, now))
    }

    private fun onSound(event: SoundEvent) {
        if (run != DungeonState.run || finished || DungeonState.runFinished || relicsSpawnAt != null) return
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
        if (progress.floor != DungeonFloor.M7 || finished) return
        if (DungeonState.runFinished || progress.abandoned) {
            clear()
            finished = true
            return
        }
        if (!progress.bossEntered) return
        val level = event.client.level ?: return
        if (event.client.player == null) return
        now++
        if (now % 4 == 0L && heldRelics.isNotEmpty()) scanPlacedRelics(level)
        val spawnsIn = ticksLeft(relicsSpawnAt, now)?.takeIf { relicSpawnTimer.value }
        hudLines = listOfNotNull(spawnsIn?.let(::spawnLine))
    }

    private fun spawnLine(ticks: Int): HudLine =
        HudLine(listOf(HudSpan("relics spawn in ", HudText.LABEL), HudSpan(tickSeconds(ticks), HudText.AQUA)))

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
            PopupManager.toast("${dragon.label} relic placed", "${pickup.player}, $elapsed", accentColor = dragon.color,
                tag = "m7_relic_${dragon.name}")
        }
    }

    private fun render(event: WorldRenderEvent) {
        if (run != DungeonState.run || finished || !cauldronWaypoints.value || heldRelics.isEmpty()) return
        WorldRenderUtil.drawGizmos(event.context) {
            for (dragon in heldRelics.keys) {
                val pos = dragon.relicCauldron
                WorldRenderUtil.emitBlockBox(this, pos.x, pos.y, pos.z, dragon.color)
                addText(
                    Vec3(pos.x + 0.5, pos.y + 1.4, pos.z + 0.5), "${dragon.label} relic",
                    TextGizmo.Style.forColorAndCentered(dragon.color).withScale(1f),
                )
            }
        }
    }
}
