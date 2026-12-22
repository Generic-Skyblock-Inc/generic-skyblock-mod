package dev.gsm.features.mining

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.SoundPlayCheck
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.mining.MetalDetectorLogic.Outcome
import dev.gsm.features.mining.MetalDetectorLogic.Point
import dev.gsm.features.render.WaypointParser.Position
import dev.gsm.ui.hud.HudText
import dev.gsm.util.ClientFeedback
import dev.gsm.util.WaypointMarks
import dev.gsm.util.WaypointMarks.Mark
import dev.gsm.util.formatDuration
import dev.gsm.util.nowMs
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.entity.decoration.ArmorStand

@GsmFeature
internal object MetalDetector : Feature(
    "metal_detector", "Metal Detector Solver", "finds the divan treasure",
    Category.MINING, setOf(SkyBlockIsland.CRYSTAL_HOLLOWS), defaultEnabled = true,
) {
    private val beacon = toggle("beacon", "Beacon Line", true)
    private val foundAlert = toggle("found_alert", "Show Title When Treasure Is Located", true)
    private val timeTaken = toggle("time_taken", "Show Time Taken")
    private val muteDetector = toggle("mute_detector", "Mute Metal Detector")

    private val solver = MetalDetectorLogic.Solver()
    private var center: Position? = null
    private var centerHintShown = false
    private var ticks = 0
    private var searchStartedAt: Long? = null

    @Volatile
    private var marks = emptyList<Mark>()

    init {
        listen<ChatMessageEvent>(GsmMod.events, handler = ::onChat)
        listen<ClientTickEvent>(GsmMod.events) { findCenter(it.client) }
        listen<WorldRenderEvent>(GsmMod.events) { event ->
            if (!inMines()) return@listen
            val shown = marks
            WaypointMarks.render(event, shown, WaypointMarks.Style.BOX, beacon.value && shown.size == 1)
        }
        listen<SoundPlayCheck>(GsmMod.events) { check ->
            if (muteDetector.value && inMines() && holdingDetector() && check.sound.identifier.toString() == DETECTOR_SOUND) check.cancel()
        }
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
    }

    override fun onDisable() = clear()

    private fun inMines() = MINES_OF_DIVAN.equals(GsmMod.skyBlock.area, ignoreCase = true)

    private fun onChat(event: ChatMessageEvent) {
        if (!inMines()) return
        if (!event.actionbar) {
            val started = searchStartedAt
            if (started != null && MetalDetectorLogic.isTreasureFound(event.plain)) {
                if (timeTaken.value) ClientFeedback.sendClientMessage("metal detector: found in ${formatDuration(nowMs() - started)}")
                clearSearch()
            }
            return
        }
        val distance = MetalDetectorLogic.treasureDistance(event.plain) ?: return
        val player = Minecraft.getInstance().player ?: return
        val minesCenter = center
        if (minesCenter == null) {
            if (!centerHintShown) ClientFeedback.sendClientMessage("metal detector: walk near a keeper")
            centerHintShown = true
            return
        }
        val position = player.position()
        if (searchStartedAt == null) searchStartedAt = nowMs()
        when (val outcome = solver.read(distance, Point(position.x, position.y, position.z), minesCenter)) {
            Outcome.Waiting -> return
            Outcome.Failed -> ClientFeedback.sendClientMessage("metal detector: no match, starting again")
            is Outcome.Narrowed ->
                if (outcome.remaining == 1) treasureLocated()
                else ClientFeedback.sendClientMessage("metal detector: ${outcome.remaining} possible spots")
        }
        refreshMarks()
    }

    private fun treasureLocated() {
        ClientFeedback.sendClientMessage("metal detector: follow the waypoint")
        if (!foundAlert.value) return
        ClientFeedback.sendTitle("Treasure found", "", ChatFormatting.GREEN)
        ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP)
    }

    private fun holdingDetector(): Boolean =
        Minecraft.getInstance().player?.mainHandItem?.let { SkyBlockItemUtil.metadata(it).id } == METAL_DETECTOR

    private fun refreshMarks() {
        val candidates = solver.candidates.orEmpty()
        marks = when {
            candidates.size == 1 -> listOf(Mark(candidates.single(), "Treasure", HudText.YELLOW))
            candidates.size in 2..MAX_SHOWN -> candidates.map { Mark(it, "Possible", HudText.WHITE) }
            else -> emptyList()
        }
    }

    private fun findCenter(client: Minecraft) {
        if (!inMines()) {
            if (searchStartedAt != null) clearSearch()
            return
        }
        if (center != null || ++ticks % SCAN_INTERVAL != 0) return
        val player = client.player ?: return
        val level = client.level ?: return
        val stands = level.getEntitiesOfClass(ArmorStand::class.java, player.boundingBox.inflate(SCAN_RADIUS)) { it.hasCustomName() }
        for (stand in stands) {
            val block = stand.blockPosition()
            val found = MetalDetectorLogic.minesCenter(stand.name.string, Position(block.x, block.y, block.z)) ?: continue
            center = found
            ClientFeedback.sendClientMessage("metal detector: located the mines of divan")
            return
        }
    }

    private fun clear() {
        clearSearch()
        center = null
        centerHintShown = false
        ticks = 0
    }

    private fun clearSearch() {
        solver.reset()
        searchStartedAt = null
        marks = emptyList()
    }

    private const val MINES_OF_DIVAN = "Mines of Divan"
    private const val METAL_DETECTOR = "DWARVEN_METAL_DETECTOR"
    private const val DETECTOR_SOUND = "minecraft:block.note_block.harp"
    private const val MAX_SHOWN = 8
    private const val SCAN_INTERVAL = 20
    private const val SCAN_RADIUS = 200.0
}
