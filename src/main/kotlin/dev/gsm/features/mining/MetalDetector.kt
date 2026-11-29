package dev.gsm.features.mining

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.mining.MetalDetectorLogic.Outcome
import dev.gsm.features.mining.MetalDetectorLogic.Point
import dev.gsm.features.mining.MiningWaypointRender.Mark
import dev.gsm.features.render.WaypointParser.Position
import dev.gsm.ui.hud.HudText
import dev.gsm.util.ClientFeedback
import net.minecraft.client.Minecraft
import net.minecraft.world.entity.decoration.ArmorStand

internal object MetalDetector : Feature(
    "metal_detector", "Metal Detector Solver", "finds the divan treasure",
    Category.MINING, setOf(SkyBlockIsland.CRYSTAL_HOLLOWS),
) {
    private val beacon = toggle("beacon", "Beacon line", true)

    private val solver = MetalDetectorLogic.Solver()
    private var center: Position? = null
    private var centerHintShown = false
    private var ticks = 0

    @Volatile
    private var marks = emptyList<Mark>()

    init {
        listen<ChatMessageEvent>(GsmMod.events, handler = ::onChat)
        listen<ClientTickEvent>(GsmMod.events) { findCenter(it.client) }
        listen<WorldRenderEvent>(GsmMod.events) { event ->
            val shown = marks
            MiningWaypointRender.render(event, shown, MiningWaypointRender.Style.BOX, beacon.value && shown.size == 1)
        }
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
    }

    override fun onDisable() = clear()

    private fun inMines() = GsmMod.skyBlock.area == MINES_OF_DIVAN

    private fun onChat(event: ChatMessageEvent) {
        if (!inMines()) return
        if (!event.actionbar) {
            if (MetalDetectorLogic.isTreasureFound(event.plain)) {
                solver.reset()
                marks = emptyList()
            }
            return
        }
        val distance = MetalDetectorLogic.treasureDistance(event.plain) ?: return
        val player = Minecraft.getInstance().player ?: return
        val minesCenter = center
        if (minesCenter == null) {
            if (!centerHintShown) ClientFeedback.sendClientMessage("Metal detector: walk near a Keeper so the mines can be located.")
            centerHintShown = true
            return
        }
        val position = player.position()
        when (val outcome = solver.read(distance, Point(position.x, position.y, position.z), minesCenter)) {
            Outcome.Waiting -> return
            Outcome.Failed -> ClientFeedback.sendClientMessage("Metal detector: no spot matches, starting again.")
            is Outcome.Narrowed ->
                if (outcome.remaining == 1) ClientFeedback.sendClientMessage("Metal detector: treasure found, follow the waypoint.")
                else ClientFeedback.sendClientMessage("Metal detector: ${outcome.remaining} possible spots.")
        }
        refreshMarks()
    }

    private fun refreshMarks() {
        val candidates = solver.candidates.orEmpty()
        marks = when {
            candidates.size == 1 -> listOf(Mark(candidates.single(), "Treasure", HudText.YELLOW))
            candidates.size in 2..MAX_SHOWN -> candidates.map { Mark(it, "Possible", HudText.WHITE) }
            else -> emptyList()
        }
    }

    private fun findCenter(client: Minecraft) {
        if (center != null || !inMines() || ++ticks % SCAN_INTERVAL != 0) return
        val player = client.player ?: return
        val level = client.level ?: return
        val stands = level.getEntitiesOfClass(ArmorStand::class.java, player.boundingBox.inflate(SCAN_RADIUS)) { it.hasCustomName() }
        for (stand in stands) {
            val block = stand.blockPosition()
            val found = MetalDetectorLogic.minesCenter(stand.name.string, Position(block.x, block.y, block.z)) ?: continue
            center = found
            ClientFeedback.sendClientMessage("Metal detector: located the Mines of Divan.")
            return
        }
    }

    private fun clear() {
        solver.reset()
        center = null
        centerHintShown = false
        ticks = 0
        marks = emptyList()
    }

    private const val MINES_OF_DIVAN = "Mines of Divan"
    private const val MAX_SHOWN = 8
    private const val SCAN_INTERVAL = 20
    private const val SCAN_RADIUS = 200.0
}
