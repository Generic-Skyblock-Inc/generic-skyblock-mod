package dev.gsm.features.foraging

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.gizmos.GizmoPrimitives
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.level.block.BeehiveBlock
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.StainedGlassBlock
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.Vec3

@GsmFeature
internal object TorrhusCanyon : Feature(
    "torrhus_canyon", "Torrhus Canyon", "desert temple solver, highlights and honeyhive reminders", Category.FORAGING,
    defaultEnabled = true,
) {
    private val honeyhiveReminder = group("Reminders") { toggle("honeyhive_reminder", "Honeyhive Reminder", true) }
    private val honeyhiveCooldown = group("Reminders") {
        slider("honeyhive_cooldown", "Honeyhive Cooldown (min)", 60.0, 10.0..120.0) { honeyhiveReminder.value }
    }
    private val queenBeeAlert = group("Reminders") { toggle("queen_bee_alert", "Queen Bee Alert", true) }
    private val desertTempleSolver = group("Highlights") { toggle("desert_temple_solver", "Desert Temple Solver", true) }
    private val honeyhiveHighlight = group("Highlights") { toggle("honeyhive_highlight", "Highlight Honeyhives", true) }
    private val veilshroomHighlight = group("Highlights") { toggle("ruby_veilshroom_highlight", "Highlight Ruby Veilshrooms", true) }

    private enum class Highlight(val color: Int) { HONEYHIVE(0xFF3C44AA.toInt()), RUBY_VEILSHROOM(0xFF8932B8.toInt()) }

    private val canyon = setOf(SkyBlockIsland.TORRHUS_CANYON)
    private val scanner = BlockHighlightScanner<Highlight>(radiusChunks = 6, chunksPerTick = 4)
    private val honeyhive = HoneyhiveTimer()
    private var ticks = 0

    @Volatile
    private var desertOrder: List<String> = emptyList()

    init {
        listen<ClientTickEvent>(GsmMod.events) { remindHoneyhives() }
        GsmMod.events.subscribe<ChatMessageEvent>(islandScope = canyon, enabledCheck = { enabled }) { event ->
            if (!event.actionbar) onHoneyhiveChat(event.plain)
        }
        GsmMod.events.subscribe<ClientTickEvent>(islandScope = canyon, enabledCheck = { enabled }) { tick(it.client) }
        GsmMod.events.subscribe<WorldRenderEvent>(islandScope = canyon, enabledCheck = { enabled }, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> {
            clear()
            honeyhive.reset()
        }
    }

    override fun onDisable() {
        clear()
        honeyhive.reset()
    }

    private fun clear() {
        scanner.clear()
        desertOrder = emptyList()
        ticks = 0
    }

    private fun tick(client: Minecraft) {
        val level = client.level ?: return
        val player = client.player ?: return
        ticks++
        if (honeyhiveHighlight.value || veilshroomHighlight.value) {
            scanner.tick(level, player.chunkPosition(), ::isCandidate) { scanned, pos, state -> classify(scanned, pos, state) }
        } else if (scanner.highlights.isNotEmpty()) {
            scanner.clear()
        }
        if (ticks % DESERT_SOLVE_INTERVAL == 0) {
            desertOrder = if (desertTempleSolver.value && inDesertTemple()) solveDesertTemple(level) else emptyList()
        }
    }

    private fun isCandidate(state: BlockState): Boolean =
        (honeyhiveHighlight.value && state.`is`(Blocks.BEE_NEST)) || (veilshroomHighlight.value && state.`is`(Blocks.CRIMSON_FUNGUS))

    private fun classify(level: ClientLevel, pos: BlockPos, state: BlockState): Highlight? = when {
        state.`is`(Blocks.BEE_NEST) && state.getValueOrElse(BeehiveBlock.HONEY_LEVEL, 0) == BeehiveBlock.MAX_HONEY_LEVELS &&
            !level.getBlockState(pos.above()).`is`(Blocks.BIRCH_FENCE) -> Highlight.HONEYHIVE
        state.`is`(Blocks.CRIMSON_FUNGUS) -> Highlight.RUBY_VEILSHROOM
        else -> null
    }

    private fun inDesertTemple(): Boolean = GsmMod.skyBlock.area in ForagingLogic.desertTempleAreas

    private fun solveDesertTemple(level: ClientLevel): List<String> =
        ForagingLogic.desertButtonOrder(ForagingLogic.desertGlassFloorCentre) { coord ->
            (level.getBlockState(coord.toBlockPos()).block as? StainedGlassBlock)?.color?.serializedName
        }

    private fun render(event: WorldRenderEvent) {
        val level = Minecraft.getInstance().level ?: return
        val highlights = scanner.highlights
        val desertTemple = desertTempleSolver.value && inDesertTemple()
        if (highlights.isEmpty() && !desertTemple) return
        WorldRenderUtil.drawGizmos(event.context) {
            emitBlockHighlights(level, highlights, Highlight::color) { pos, state -> if (isCandidate(state)) classify(level, pos, state) else null }
            if (desertTemple) renderDesertTemple(this, level, event)
        }
    }

    private fun renderDesertTemple(primitives: GizmoPrimitives, level: ClientLevel, event: WorldRenderEvent) {
        val camera = WorldRenderUtil.cameraPos(event.context)
        val order = desertOrder
        if (order.isNotEmpty() && !level.getBlockState(ForagingLogic.desertGlassWheelCentre.toBlockPos()).isAir) {
            order.forEachIndexed { index, color ->
                val button = ForagingLogic.desertButtons[color] ?: return@forEachIndexed
                val at = Vec3.atBottomCenterOf(button.toBlockPos()).add(0.0, 0.2, 0.2)
                WorldRenderUtil.emitDistanceText(primitives, camera, at.x, at.y, at.z, (index + 1).toString(), HudText.WHITE)
            }
        }
        for ((from, to) in ForagingLogic.desertStatueMoves) {
            val start = Vec3.atCenterOf(from.toBlockPos())
            val end = Vec3.atCenterOf(to.toBlockPos())
            primitives.addLine(start, end, HudText.WHITE, ARROW_WIDTH)
            val direction = end.subtract(start).normalize()
            val side = Vec3(-direction.z, 0.0, direction.x).scale(ARROW_HEAD)
            val back = end.subtract(direction.scale(ARROW_HEAD))
            primitives.addLine(end, back.add(side), HudText.WHITE, ARROW_WIDTH)
            primitives.addLine(end, back.subtract(side), HudText.WHITE, ARROW_WIDTH)
        }
    }

    private fun remindHoneyhives() {
        if (!GsmMod.skyBlock.inSkyBlock) return
        if (honeyhive.due(nowMs()) && honeyhiveReminder.value) {
            PopupManager.banner("honeyhives ready", "Torrhus Canyon", sound = SoundEvents.NOTE_BLOCK_PLING.value(), tag = "foraging_honeyhive")
        }
    }

    private fun onHoneyhiveChat(line: String) {
        val event = honeyhive.observe(line, nowMs(), (honeyhiveCooldown.value * 60_000).toLong())
        if (event == HoneyhiveTimer.Event.REFILLED && queenBeeAlert.value) {
            PopupManager.banner("honeyhive refilled", "queen bee", tag = "foraging_queen_bee")
        }
    }

    private const val DESERT_SOLVE_INTERVAL = 100
    private const val ARROW_WIDTH = 5f
    private const val ARROW_HEAD = 0.35
}
