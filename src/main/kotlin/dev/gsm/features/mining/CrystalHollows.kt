package dev.gsm.features.mining

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ParticlePacketTap
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.mining.CrystalHollowsLogic.CompassContext
import dev.gsm.features.mining.CrystalHollowsLogic.HollowsLocation
import dev.gsm.features.mining.CrystalHollowsLogic.TrailOutcome
import dev.gsm.features.mining.CrystalHollowsLogic.UseOutcome
import dev.gsm.features.mining.CrystalHollowsLogic.Zone
import dev.gsm.features.mining.MiningWaypointRender.Mark
import dev.gsm.features.render.WaypointParser.Position
import dev.gsm.util.ClientFeedback
import dev.gsm.util.nowMs
import net.fabricmc.fabric.api.event.player.UseItemCallback
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.Level
import net.minecraft.world.phys.Vec3
import org.slf4j.LoggerFactory

internal object CrystalHollows : Feature(
    "crystal_hollows", "Crystal Hollows Waypoints", "marks hollows spots and solves the wishing compass",
    Category.MINING, setOf(SkyBlockIsland.CRYSTAL_HOLLOWS),
) {
    private val markAreas = group(WAYPOINTS) {
        toggle("mark_areas", "Mark visited areas", true).describedAs("marks structures and npcs as you find them")
    }
    private val readChat = group(WAYPOINTS) {
        toggle("read_chat", "Shared coords", true).describedAs("marks spots people send in chat")
    }
    private val beacon = group(WAYPOINTS) { toggle("beacon", "Beacon line") }
    private val compassSolver = group(COMPASS) { toggle("wishing_compass", "Wishing compass solver", true) }

    private val logger = LoggerFactory.getLogger("GSM Crystal Hollows")
    private val store = CrystalHollowsLogic.LocationStore()
    private val chatReader = CrystalHollowsLogic.CrystalChatReader()
    private val solver = CrystalHollowsLogic.CompassSolver()
    private val particleTap = ParticlePacketTap(logger, "wishing compass")

    @Volatile
    private var marks = emptyList<Mark>()

    init {
        group(WAYPOINTS) { action("clear", "Clear waypoints") { clearWaypoints() } }
        listen<ClientTickEvent>(GsmMod.events, handler = ::onTick)
        listen<ChatMessageEvent>(GsmMod.events) { event -> if (!event.actionbar) onChat(event.plain) }
        listen<WorldRenderEvent>(GsmMod.events) { event ->
            MiningWaypointRender.render(event, marks, MiningWaypointRender.Style.BOX, beacon.value)
        }
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        UseItemCallback.EVENT.register { player, level, hand -> onUse(player, level, hand) }
    }

    override fun onDisable() = clear()

    private fun inHollows() = enabled && GsmMod.skyBlock.island == SkyBlockIsland.CRYSTAL_HOLLOWS

    private fun onTick(event: ClientTickEvent) {
        val player = event.client.player ?: return
        val level = event.client.level ?: return
        if (compassSolver.value) startPacketTap(event.client, level) else stopPacketTap()
        if (!markAreas.value) return
        val location = CrystalHollowsLogic.locationForArea(GsmMod.skyBlock.area) ?: return
        record(store.discover(location, position(player.blockPosition())))
    }

    private fun onChat(raw: String) {
        val player = Minecraft.getInstance().player
        if (CrystalHollowsLogic.isCompassFailure(raw)) solver.reset()
        if (markAreas.value && player != null) {
            for (location in chatReader.read(raw)) record(store.discover(location, position(player.blockPosition())))
        }
        if (readChat.value) {
            CrystalHollowsLogic.sharedLocation(raw, nowMs())?.let { shared -> record(store.suggest(shared.location, shared.position)) }
        }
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
        UseOutcome.IN_NUCLEUS -> "Wishing compass: use it outside the Crystal Nucleus."
        UseOutcome.TOO_CLOSE -> "Wishing compass: move further away from the first use."
        UseOutcome.STILL_READING -> "Wishing compass: still reading the last trail."
        UseOutcome.RESTARTED -> "Wishing compass: lost the last trail, starting again."
        UseOutcome.ZONE_CHANGED -> "Wishing compass: changed zone, starting again."
    }

    private fun onParticle(position: Vec3) {
        if (!inHollows() || !compassSolver.value) return
        when (val outcome = solver.particle(position, nowMs())) {
            TrailOutcome.FirstRead -> ClientFeedback.sendClientMessage("Wishing compass: now use it again somewhere else.")
            is TrailOutcome.Solved -> solved(outcome)
            null -> Unit
        }
    }

    private fun solved(outcome: TrailOutcome.Solved) {
        val raw = outcome.target ?: return ClientFeedback.sendClientMessage("Wishing compass: trails did not cross, try again.")
        val zone = Zone.of(outcome.firstStart)
        val tab = GsmMod.skyBlock.tabLines
        val context = CompassContext(
            crystalFound = zone.crystal?.let { CrystalHollowsLogic.crystalFound(tab, it) } ?: false,
            hasJungleKey = hasJungleKey(),
            hasKingsScent = CrystalHollowsLogic.hasKingsScent(tab),
        )
        val inZone = zone.contains(raw, ZONE_MARGIN)
        val location = if (inZone) CrystalHollowsLogic.compassTarget(zone, context) else HollowsLocation.UNKNOWN
        val target = if (location == HollowsLocation.JUNGLE_TEMPLE) raw.add(CrystalHollowsLogic.jungleTempleDoorOffset) else raw
        val position = position(BlockPos.containing(target))
        record(store.estimate(location, position))
        ClientFeedback.sendClientMessage("Wishing compass: ${location.label} at $position")
    }

    private fun hasJungleKey(): Boolean {
        val player = Minecraft.getInstance().player ?: return false
        return player.inventory.nonEquipmentItems.any { SkyBlockItemUtil.metadata(it).id == JUNGLE_KEY }
    }

    private fun record(changed: Boolean) {
        if (changed) marks = store.all.map { Mark(it.position, it.location.label, it.location.color) }
    }

    private fun position(pos: BlockPos) = Position(pos.x, pos.y, pos.z)

    private fun clearWaypoints() {
        store.clear()
        marks = emptyList()
    }

    private fun clear() {
        stopPacketTap()
        clearWaypoints()
        chatReader.clear()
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
    private const val WISHING_COMPASS = "WISHING_COMPASS"
    private const val JUNGLE_KEY = "JUNGLE_KEY"
    private const val EYE_HEIGHT = 1.62
    private const val ZONE_MARGIN = 100.0
}
