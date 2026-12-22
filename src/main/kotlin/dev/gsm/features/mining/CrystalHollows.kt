package dev.gsm.features.mining

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ParticlePacketTap
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.mining.CrystalHollowsLogic.CompassContext
import dev.gsm.features.mining.CrystalHollowsLogic.HollowsLocation
import dev.gsm.features.mining.CrystalHollowsLogic.MarkerSource
import dev.gsm.features.mining.CrystalHollowsLogic.TrailOutcome
import dev.gsm.features.mining.CrystalHollowsLogic.UseOutcome
import dev.gsm.features.mining.CrystalHollowsLogic.Zone
import dev.gsm.features.render.WaypointParser.Position
import dev.gsm.ui.hud.HudContent
import dev.gsm.ui.hud.HudManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ColorUtil
import dev.gsm.util.WaypointMarks
import dev.gsm.util.WaypointMarks.Mark
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.nowMs
import net.fabricmc.fabric.api.event.player.UseItemCallback
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.gizmos.GizmoPrimitives
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.Level
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import org.slf4j.LoggerFactory

@GsmFeature
internal object CrystalHollows : Feature(
    "crystal_hollows", "Crystal Hollows", "hollows waypoints and compass solver",
    Category.MINING, setOf(SkyBlockIsland.CRYSTAL_HOLLOWS), defaultEnabled = true,
) {
    private val markAreas = group(WAYPOINTS) {
        toggle("mark_areas", "Mark Visited Areas and NPCs", true)
    }
    private val readChat = group(WAYPOINTS) {
        toggle("read_chat", "Mark Coords from Chat", true)
    }
    private val beacon = group(WAYPOINTS) { toggle("beacon", "Beacon Line") }
    private val deathWaypoint = group(WAYPOINTS) {
        toggle("death_waypoint", "Death Waypoint", true)
    }
    private val compassSolver = group(COMPASS) { toggle("wishing_compass", "Wishing Compass Solver", true) }
    private val areaWalls = group(AREAS) { toggle("area_walls", "Outline the Current Zone") }
    private val nucleusBarriers = group(AREAS) { toggle("nucleus_barriers", "Nucleus Barriers") }
    private val showMap = group(MAP) { toggle("show_map", "Map HUD", true) }
    private val mapHud = group(MAP) {
        hud("crystals_map", "Crystals Map", HudBounds(x = 8f, y = 40f, anchor = HudAnchor.CENTER_LEFT), toggle = showMap)
    }

    private val logger = LoggerFactory.getLogger("GSM Crystal Hollows")
    private val store = CrystalHollowsLogic.LocationStore()
    private val chatReader = CrystalHollowsLogic.CrystalChatReader()
    private val solver = CrystalHollowsLogic.CompassSolver()
    private val particleTap = ParticlePacketTap(logger, "wishing compass")

    @Volatile
    private var marks = emptyList<Mark>()

    @Volatile
    private var deathMarks = emptyList<Mark>()
    private val deaths = DeathSpotTracker()

    @Volatile
    private var mapMarkers = emptyList<CrystalHollowsLogic.Marker>()
    private val nucleus = MiningSuiteLogic.NucleusTracker()

    init {
        group(WAYPOINTS) { action("clear", "Clear Waypoints") { clearWaypoints() } }
        listen<ClientTickEvent>(GsmMod.events, handler = ::onTick)
        listen<ChatMessageEvent>(GsmMod.events) { event -> if (!event.actionbar) onChat(event.plain) }
        listen<TabListUpdateEvent>(GsmMod.events) { nucleus.updateTab(it.lines) }
        listen<WorldRenderEvent>(GsmMod.events) { event ->
            WaypointMarks.render(event, marks + deathMarks.takeIf { deathWaypoint.value }.orEmpty(),
                WaypointMarks.Style.BOX, beacon.value)
            renderAreas(event)
        }
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        HudManager.registerCustomHud(this, mapHud, everyFrame = true, renderer = ::mapContent)
        UseItemCallback.EVENT.register { player, level, hand -> onUse(player, level, hand) }
    }

    override fun onEnable() {
        if (GsmMod.skyBlock.island == SkyBlockIsland.CRYSTAL_HOLLOWS) nucleus.updateTab(GsmMod.skyBlock.tabLines)
    }

    override fun onDisable() = clear()

    private fun inHollows() = enabled && GsmMod.skyBlock.inSkyBlock && GsmMod.skyBlock.island == SkyBlockIsland.CRYSTAL_HOLLOWS

    private fun onTick(event: ClientTickEvent) {
        val player = event.client.player ?: return
        val level = event.client.level ?: return
        if (compassSolver.value) startPacketTap(event.client, level)
        else {
            stopPacketTap()
            solver.reset()
        }
        deaths.tick(position(player.blockPosition()))
        if (!markAreas.value) return
        val location = CrystalHollowsLogic.locationForArea(GsmMod.skyBlock.area) ?: return
        record(store.mark(location, position(player.blockPosition()), MarkerSource.AREA))
    }

    private fun onChat(raw: String) {
        val player = Minecraft.getInstance().player
        if (CrystalHollowsLogic.isCompassFailure(raw)) solver.reset()
        if (deathWaypoint.value && DeathSpotTracker.isOwnDeath(raw)) markDeath()
        nucleus.updateChat(raw)
        if (markAreas.value && player != null) {
            for (location in chatReader.read(raw)) record(store.mark(location, position(player.blockPosition()), MarkerSource.CHAT))
        }
        if (readChat.value) {
            CrystalHollowsLogic.sharedLocation(raw, nowMs())?.let { shared ->
                record(store.mark(shared.location, shared.position, MarkerSource.SHARED))
            }
        }
    }

    private fun markDeath() {
        val spot = deaths.deathSpot() ?: return
        deathMarks = (listOf(Mark(spot, "Death", DEATH_COLOR)) + deathMarks.map { it.copy(label = "Old death") })
            .take(DeathSpotTracker.MAX_SPOTS)
        ClientFeedback.sendClientMessage("death waypoint at ${spot.x}, ${spot.y}, ${spot.z}")
    }

    private fun onUse(player: Player, level: Level, hand: InteractionHand): InteractionResult {
        if (level !is ClientLevel || player !is LocalPlayer || !inHollows() || !compassSolver.value) return InteractionResult.PASS
        if (SkyBlockItemUtil.metadata(player.getItemInHand(hand)).id != WISHING_COMPASS) return InteractionResult.PASS
        val outcome = solver.use(player.position().add(0.0, EYE_HEIGHT, 0.0), nowMs())
        useMessage(outcome)?.let(ClientFeedback::sendClientMessage)
        return if (outcome.cancelsUse) InteractionResult.FAIL else InteractionResult.PASS
    }

    private fun useMessage(outcome: UseOutcome): String? = when (outcome) {
        UseOutcome.FIRST_STARTED, UseOutcome.SECOND_STARTED -> null
        UseOutcome.IN_NUCLEUS -> "wishing compass: leave the crystal nucleus first"
        UseOutcome.TOO_CLOSE -> "wishing compass: move further from the first spot"
        UseOutcome.STILL_READING -> "wishing compass: still reading the trail"
        UseOutcome.RESTARTED -> "wishing compass: lost the trail, starting again"
        UseOutcome.ZONE_CHANGED -> "wishing compass: zone changed, starting again"
    }

    private fun onParticle(position: Vec3) {
        if (!inHollows() || !compassSolver.value) return
        when (val outcome = solver.particle(position, nowMs())) {
            TrailOutcome.FirstRead -> ClientFeedback.sendClientMessage("wishing compass: use it again from another spot")
            is TrailOutcome.Solved -> solved(outcome)
            null -> Unit
        }
    }

    private fun solved(outcome: TrailOutcome.Solved) {
        val raw = outcome.target ?: return ClientFeedback.sendClientMessage("wishing compass: trails didnt cross")
        val zone = Zone.of(outcome.firstStart)
        val tab = GsmMod.skyBlock.tabLines
        val context = CompassContext(
            crystalFound = CrystalHollowsLogic.crystalFound(zone, nucleus),
            hasJungleKey = hasJungleKey(),
            hasKingsScent = CrystalHollowsLogic.hasKingsScent(tab),
        )
        val inZone = zone.contains(raw, ZONE_MARGIN)
        val location = if (inZone) CrystalHollowsLogic.compassTarget(zone, context) else HollowsLocation.UNKNOWN
        val target = if (location == HollowsLocation.JUNGLE_TEMPLE) raw.add(CrystalHollowsLogic.jungleTempleDoorOffset) else raw
        val position = position(BlockPos.containing(target))
        record(store.mark(location, position, MarkerSource.COMPASS))
        ClientFeedback.sendClientMessage("wishing compass: ${location.label.lowercase()} at $position")
    }

    private fun hasJungleKey(): Boolean {
        val player = Minecraft.getInstance().player ?: return false
        return player.inventory.nonEquipmentItems.any { SkyBlockItemUtil.metadata(it).id == JUNGLE_KEY }
    }

    private fun record(changed: Boolean) {
        if (!changed) return
        mapMarkers = store.all
        marks = mapMarkers.map { Mark(it.position, it.location.label, it.location.color) }
    }

    private fun renderAreas(event: WorldRenderEvent) {
        if (!areaWalls.value && !nucleusBarriers.value) return
        val zone = Zone.of(WorldRenderUtil.cameraPos(event.context))
        WorldRenderUtil.drawGizmos(event.context) {
            if (areaWalls.value) {
                val color = CrystalHollowsLogic.zoneColor(zone)
                emitWalls(this, CrystalHollowsLogic.zoneBox(zone), ColorUtil.withAlpha(color, WALL_ALPHA))
                WorldRenderUtil.emitBox(this, CrystalHollowsLogic.zoneBox(zone), color)
            }
            if (nucleusBarriers.value && zone == Zone.CRYSTAL_NUCLEUS) {
                for (barrier in CrystalHollowsLogic.nucleusBarriers) {
                    WorldRenderUtil.emitBox(this, barrier.box, barrier.color, ColorUtil.withAlpha(barrier.color, BARRIER_ALPHA))
                }
            }
        }
    }

    private fun emitWalls(primitives: GizmoPrimitives, box: AABB, color: Int) {
        val corners = listOf(
            Vec3(box.minX, box.minY, box.minZ), Vec3(box.maxX, box.minY, box.minZ),
            Vec3(box.maxX, box.minY, box.maxZ), Vec3(box.minX, box.minY, box.maxZ),
            Vec3(box.minX, box.maxY, box.minZ), Vec3(box.maxX, box.maxY, box.minZ),
            Vec3(box.maxX, box.maxY, box.maxZ), Vec3(box.minX, box.maxY, box.maxZ),
        )
        for ((a, b, c, d) in boxFaces) {
            primitives.addQuad(corners[a], corners[b], corners[c], corners[d], color)
            primitives.addQuad(corners[d], corners[c], corners[b], corners[a], color)
        }
    }

    private val boxFaces = listOf(
        listOf(0, 1, 2, 3), listOf(4, 7, 6, 5), listOf(0, 4, 5, 1),
        listOf(1, 5, 6, 2), listOf(2, 6, 7, 3), listOf(3, 7, 4, 0),
    )

    private fun mapContent(preview: Boolean): HudContent {
        if (preview) return CrystalsMap.content(CrystalsMap.preview)
        val player = Minecraft.getInstance().player?.let { CrystalsMap.PlayerDot(it.x, it.y, it.z, it.yRot) }
        return CrystalsMap.content(CrystalsMap.State(mapMarkers, MiningSuiteLogic.Crystal.entries.associateWith(nucleus::status), player))
    }

    private fun position(pos: BlockPos) = Position(pos.x, pos.y, pos.z)

    private fun clearWaypoints() {
        store.clear()
        marks = emptyList()
        mapMarkers = emptyList()
        deathMarks = emptyList()
    }

    private fun clear() {
        stopPacketTap()
        clearWaypoints()
        chatReader.clear()
        deaths.clear()
        nucleus.clear()
        solver.reset()
    }

    private fun startPacketTap(client: Minecraft, level: ClientLevel) {
        particleTap.attach(client) { packet, isCurrent ->
            if (packet.particle.type == ParticleTypes.HAPPY_VILLAGER) {
                val position = Vec3(packet.x, packet.y, packet.z)
                client.execute {
                    if (client.level === level && isCurrent()) onParticle(position)
                }
            }
        }
    }

    private fun stopPacketTap() = particleTap.detach()

    private const val WAYPOINTS = "Waypoints"
    private const val COMPASS = "Wishing Compass"
    private const val AREAS = "Areas"
    private const val MAP = "Map"
    private const val WALL_ALPHA = 0x22
    private const val DEATH_COLOR = 0xFFFF5555.toInt()
    private const val BARRIER_ALPHA = 0x30
    private const val WISHING_COMPASS = "WISHING_COMPASS"
    private const val JUNGLE_KEY = "JUNGLE_KEY"
    private const val EYE_HEIGHT = 1.62
    private const val ZONE_MARGIN = 100.0
}
