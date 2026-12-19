package dev.gsm.features.foraging

import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.foraging.HoneycombTimerLogic.Honeycomb
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ColorUtil
import dev.gsm.util.GizmoDepth
import dev.gsm.util.WorldRenderUtil
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.util.ARGB
import net.minecraft.world.entity.decoration.ArmorStand
import org.slf4j.LoggerFactory
import java.io.IOException

@GsmFeature
internal object HoneycombTimer : Feature(
    "honeycomb_timer", "Honeycomb Timer", "remembers critter honeycomb timers", Category.FORAGING,
) {
    private val color = color("honeycomb_color", "Marker Color", 0xFF55FF55.toInt())

    private val logger = LoggerFactory.getLogger("GSM Honeycomb Timer")
    private val store by lazy { HoneycombStore(GsmPaths.default.run { resolveFile(honeycombsFile) }) }
    private var honeycombs: List<Honeycomb>? = null
    private var ticks = 0

    @Volatile
    private var shown: List<Pair<Int, Honeycomb>> = emptyList()

    init {
        listen<ClientTickEvent>(GsmMod.events) { if (++ticks % SCAN_TICKS == 0) tick(it.client) }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> { shown = emptyList() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { shown = emptyList() }
    }

    override fun onDisable() {
        shown = emptyList()
    }

    private fun tick(client: Minecraft) {
        val level = client.level
        val player = client.player
        if (level == null || player == null || !GsmMod.skyBlock.inSkyBlock) {
            shown = emptyList()
            return
        }
        val known = loaded() ?: return
        val now = System.currentTimeMillis()
        val island = GsmMod.skyBlock.island
        var updated = known
        if (island in ForagingLogic.skyBlockIslands) {
            updated = scan(level, player, island.name, updated, now)
            updated = HoneycombTimerLogic.collected(updated, island.name, player.x, player.y, player.z)
        }
        val due = HoneycombTimerLogic.due(updated, now)
        for (comb in due) {
            val name = SkyBlockIsland.entries.firstOrNull { it.name == comb.island }?.displayName ?: comb.island
            ClientFeedback.sendClientMessage(HoneycombTimerLogic.readyMessage(HoneycombTimerLogic.number(updated, comb), name))
        }
        updated = HoneycombTimerLogic.markNotified(updated, due)
        if (updated != known) save(updated)
        shown = updated.filter { it.island == island.name }.map { HoneycombTimerLogic.number(updated, it) to it }
    }

    private fun scan(level: ClientLevel, player: LocalPlayer, island: String, known: List<Honeycomb>, now: Long): List<Honeycomb> {
        var updated = known
        for (stand in level.getEntitiesOfClass(ArmorStand::class.java, player.boundingBox.inflate(SCAN_RANGE)) { it.hasCustomName() }) {
            val millis = HoneycombTimerLogic.critterMillis(stand.customName?.string ?: continue) ?: continue
            if (!player.hasLineOfSight(stand)) continue
            val ground = ground(level, stand.blockPosition())
            updated = HoneycombTimerLogic.record(updated, island, ground.x, ground.y, ground.z, now + millis, now)
        }
        return updated
    }

    private fun ground(level: ClientLevel, start: BlockPos): BlockPos {
        for (depth in 0..GROUND_SEARCH) {
            val below = start.below(depth)
            if (!level.getBlockState(below).isAir) return below
        }
        return start
    }

    private fun loaded(): List<Honeycomb>? {
        honeycombs?.let { return it }
        return try {
            store.load().also { honeycombs = it }
        } catch (error: Exception) {
            if (error !is IOException && error !is IllegalArgumentException) throw error
            logger.warn("Could not read honeycomb timers", error)
            null
        }
    }

    private fun save(updated: List<Honeycomb>) {
        honeycombs = updated
        try {
            store.save(updated)
        } catch (error: IOException) {
            logger.warn("Could not save honeycomb timers", error)
        }
    }

    private fun render(event: WorldRenderEvent) {
        if (!GsmMod.skyBlock.inSkyBlock || GsmMod.skyBlock.island !in ForagingLogic.skyBlockIslands) return
        val combs = shown
        if (combs.firstOrNull()?.second?.island != GsmMod.skyBlock.island.name) return
        val now = System.currentTimeMillis()
        val camera = WorldRenderUtil.cameraPos(event.context)
        val argb = ARGB.opaque(color.value)
        WorldRenderUtil.drawGizmos(event.context, GizmoDepth.THROUGH_WALLS) {
            for ((number, comb) in combs) {
                WorldRenderUtil.emitBlockBox(this, comb.x, comb.y, comb.z, argb, ColorUtil.withAlpha(argb, 0x30))
                WorldRenderUtil.emitDistanceText(
                    this, camera, comb.x + 0.5, comb.y + LABEL_LIFT, comb.z + 0.5,
                    HoneycombTimerLogic.label(number, comb.readyAt, now), argb,
                )
            }
        }
    }

    private const val SCAN_TICKS = 20
    private const val SCAN_RANGE = 32.0
    private const val GROUND_SEARCH = 6
    private const val LABEL_LIFT = 1.6
}
