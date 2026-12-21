package dev.gsm.features.foraging

import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.SoundEvent
import dev.gsm.core.event.SoundPlayCheck
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.foraging.ForagingLogic.Facing
import dev.gsm.ui.hud.HudText
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.chestSlots
import dev.gsm.util.highlightSlot
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.Direction
import net.minecraft.gizmos.GizmoPrimitives
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.inventory.Slot
import net.minecraft.world.item.Item
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.SeaPickleBlock
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.properties.BlockStateProperties
import net.minecraft.world.phys.Vec3

@GsmFeature
internal object Galatea : Feature(
    "galatea", "Galatea", "forest temple and tuner solvers, highlights and mutes", Category.FORAGING,
    setOf(SkyBlockIsland.GALATEA), defaultEnabled = true,
) {
    private val lushlilacHighlight = group("Highlights") { toggle("lushlilac_highlight", "Highlight Lushlilac", true) }
    private val seaLumiesHighlight = group("Highlights") { toggle("sea_lumies_highlight", "Highlight Sea Lumies", true) }
    private val seaLumiesMinimum = group("Highlights") {
        slider("sea_lumies_minimum", "Minimum Sea Lumies", 3.0, 1.0..4.0) { seaLumiesHighlight.value }
    }
    private val forestTempleSolver = group("Helpers") { toggle("forest_temple_solver", "Forest Temple Solver", true) }
    private val tunerSolver = group("Helpers") { toggle("tuner_solver", "Tuner Solver", true) }
    private val silencePhantoms = group("Helpers") { toggle("silence_phantoms", "Silence Phantoms") }
    private val muteFusionMachine = group("Helpers") {
        toggle("mute_fusion_machine", "Mute Fusion Machine").describedAs("mutes firework blasts on galatea")
    }

    private enum class Highlight(val color: Int) { LUSHLILAC(0xFFC74EBD.toInt()), SEA_LUMIES(0xFF169C9C.toInt()) }

    private val scanner = BlockHighlightScanner<Highlight>(radiusChunks = 6, chunksPerTick = 4)
    private val tuner = TunerTracker()
    private var tunerScreen: AbstractContainerScreen<*>? = null

    private val phantomSounds = listOf(
        SoundEvents.PHANTOM_AMBIENT, SoundEvents.PHANTOM_BITE, SoundEvents.PHANTOM_DEATH,
        SoundEvents.PHANTOM_FLAP, SoundEvents.PHANTOM_HURT, SoundEvents.PHANTOM_SWOOP,
    ).map { it.location() }.toSet()

    private val tunerDyes: List<Item> = listOf(
        Items.DYE.magenta(), Items.DYE.lightBlue(), Items.DYE.yellow(), Items.DYE.lime(), Items.DYE.pink(),
        Items.DYE.cyan(), Items.DYE.purple(), Items.LAPIS_LAZULI, Items.COCOA_BEANS, Items.DYE.green(),
        Items.DYE.red(), Items.BONE_MEAL, Items.DYE.orange(),
    )
    private val tunerPanes: List<Item> = listOf(
        Items.STAINED_GLASS_PANE.magenta(), Items.STAINED_GLASS_PANE.lightBlue(), Items.STAINED_GLASS_PANE.yellow(),
        Items.STAINED_GLASS_PANE.lime(), Items.STAINED_GLASS_PANE.pink(), Items.STAINED_GLASS_PANE.cyan(),
        Items.STAINED_GLASS_PANE.purple(), Items.STAINED_GLASS_PANE.blue(), Items.STAINED_GLASS_PANE.brown(),
        Items.STAINED_GLASS_PANE.green(), Items.STAINED_GLASS_PANE.red(), Items.STAINED_GLASS_PANE.white(),
        Items.STAINED_GLASS_PANE.orange(),
    )

    init {
        listen<ClientTickEvent>(GsmMod.events) { event ->
            tickTuner(event.client)
            tickHighlights(event.client)
        }
        listen<SoundEvent>(GsmMod.events, handler = ::onSound)
        listen<SoundPlayCheck>(GsmMod.events) { check ->
            if (silencePhantoms.value && check.sound.identifier in phantomSounds) check.cancel()
            if (muteFusionMachine.value && ForagingLogic.isFusionMachineSound(check.sound.identifier.toString())) check.cancel()
        }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        listen<ContainerRenderEvent>(GsmMod.events, handler = ::renderTuner)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
    }

    override fun onDisable() = clear()

    private fun clear() {
        scanner.clear()
        tuner.reset()
        tunerScreen = null
    }

    private fun tickHighlights(client: Minecraft) {
        val level = client.level ?: return
        val player = client.player ?: return
        if (lushlilacHighlight.value || seaLumiesHighlight.value) {
            scanner.tick(level, player.chunkPosition(), ::isCandidate) { _, _, state -> classify(state) }
        } else if (scanner.highlights.isNotEmpty()) {
            scanner.clear()
        }
    }

    private fun isCandidate(state: BlockState): Boolean =
        (lushlilacHighlight.value && state.`is`(Blocks.FLOWERING_AZALEA)) || (seaLumiesHighlight.value && state.`is`(Blocks.SEA_PICKLE))

    private fun classify(state: BlockState): Highlight? = when {
        state.`is`(Blocks.FLOWERING_AZALEA) -> Highlight.LUSHLILAC
        state.`is`(Blocks.SEA_PICKLE) && state.getValueOrElse(SeaPickleBlock.PICKLES, 0) >= seaLumiesMinimum.value.toInt() -> Highlight.SEA_LUMIES
        else -> null
    }

    private fun render(event: WorldRenderEvent) {
        val level = Minecraft.getInstance().level ?: return
        val highlights = scanner.highlights
        val forestTemple = forestTempleSolver.value && GsmMod.skyBlock.area == FOREST_TEMPLE
        if (highlights.isEmpty() && !forestTemple) return
        WorldRenderUtil.drawGizmos(event.context) {
            emitBlockHighlights(level, highlights, Highlight::color) { _, state -> if (isCandidate(state)) classify(state) else null }
            if (forestTemple) renderForestTemple(this, level, event)
        }
    }

    private fun renderForestTemple(primitives: GizmoPrimitives, level: ClientLevel, event: WorldRenderEvent) {
        val camera = WorldRenderUtil.cameraPos(event.context)
        for (tile in ForagingLogic.forestTempleTiles) {
            val wall = terracottaFacing(level.getBlockState(tile.wall.toBlockPos())) ?: continue
            val floor = terracottaFacing(level.getBlockState(tile.floor.toBlockPos())) ?: continue
            val rotations = ForagingLogic.terracottaRotations(wall, floor)
            if (rotations == 0) continue
            val center = Vec3.atCenterOf(tile.floor.toBlockPos()).add(0.0, 1.0, 0.0)
            WorldRenderUtil.emitDistanceText(primitives, camera, center.x, center.y, center.z, rotations.toString(), HudText.AQUA)
        }
    }

    private fun terracottaFacing(state: BlockState): Facing? {
        if (!state.`is`(Blocks.GLAZED_TERRACOTTA.orange()) || !state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) return null
        return when (state.getValue(BlockStateProperties.HORIZONTAL_FACING)) {
            Direction.NORTH -> Facing.NORTH
            Direction.EAST -> Facing.EAST
            Direction.SOUTH -> Facing.SOUTH
            Direction.WEST -> Facing.WEST
            else -> null
        }
    }

    private fun tunerScreenOrNull(client: Minecraft): AbstractContainerScreen<*>? {
        if (!tunerSolver.value) return null
        val screen = client.gui.screen() as? AbstractContainerScreen<*> ?: return null
        return screen.takeIf { it.title.string == TUNER_TITLE }
    }

    private fun tickTuner(client: Minecraft) {
        val screen = tunerScreenOrNull(client)
        if (screen !== tunerScreen) {
            tuner.reset()
            tunerScreen = screen
        }
        if (screen == null) return
        tuner.observeTargetSlot(targetPaneSlot(screen))
    }

    private fun targetPaneSlot(screen: AbstractContainerScreen<*>): Int? {
        val slots = screen.chestSlots()
        return TunerTracker.targetSlots.firstOrNull { index -> slots.getOrNull(index)?.item?.item in tunerPanes }
    }

    private fun onSound(event: SoundEvent) {
        val screen = tunerScreen ?: return
        if (event.sound.identifier != SoundEvents.NOTE_BLOCK_BASS.value().location()) return
        val heard = TunerTracker.Pitch.fromSound(event.sound.pitch) ?: return
        val current = screen.chestSlots().getOrNull(TunerTracker.PITCH_SLOT)?.item
            ?.let { TunerTracker.currentPitch(SkyBlockItemUtil.metadata(it).lore) } ?: return
        tuner.observePitch(heard, current)
    }

    private fun renderTuner(event: ContainerRenderEvent) {
        if (event.screen !== tunerScreen) return
        val slots = event.screen.chestSlots()
        val targetPane = targetPaneSlot(event.screen)?.let { tunerPanes.indexOf(slots[it].item.item) }
        val dyeSlot = slots.getOrNull(TunerTracker.COLOR_SLOT)
        val dye = dyeSlot?.item?.item?.let(tunerDyes::indexOf)?.takeIf { it >= 0 }
        if (dyeSlot != null && dye != null && targetPane != null) {
            tunerBadge(event, dyeSlot, TunerTracker.cycleClicks(dye, targetPane, tunerDyes.size))
        }
        val speedSlot = slots.getOrNull(TunerTracker.SPEED_SLOT)
        val speed = speedSlot?.item?.let { TunerTracker.currentSpeed(SkyBlockItemUtil.metadata(it).lore) }
        val targetSpeed = tuner.targetSpeed
        if (speedSlot != null && speed != null && targetSpeed != null) {
            tunerBadge(event, speedSlot, TunerTracker.cycleClicks(speed - 1, targetSpeed - 1, TunerTracker.SPEEDS))
        }
        val pitchSlot = slots.getOrNull(TunerTracker.PITCH_SLOT)
        val pitch = pitchSlot?.item?.let { TunerTracker.currentPitch(SkyBlockItemUtil.metadata(it).lore) }
        val targetPitch = tuner.targetPitch
        if (pitchSlot != null && pitch != null && targetPitch != null) {
            tunerBadge(event, pitchSlot, TunerTracker.cycleClicks(pitch.ordinal, targetPitch.ordinal, TunerTracker.Pitch.entries.size))
        }
    }

    private fun tunerBadge(event: ContainerRenderEvent, slot: Slot, clicks: Int) {
        val color = if (clicks == 0) HudText.GREEN else HudText.YELLOW
        event.highlightSlot(slot, ColorUtil.rgb(color), clicks.toString())
    }

    private const val FOREST_TEMPLE = "Forest Temple"
    private const val TUNER_TITLE = "Tune Frequency"
}
