package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.event.BlockInteractEvent
import dev.gsm.core.event.BlockUpdateEvent
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.EntityInteractEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.formatSecondsHundredths
import dev.gsm.util.nowMs
import dev.gsm.util.stripFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.gizmos.GizmoPrimitives
import net.minecraft.gizmos.TextGizmo
import net.minecraft.sounds.SoundEvents
import net.minecraft.util.ARGB
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.decoration.ItemFrame
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.DyeColor
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.properties.BlockStateProperties
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3

internal enum class DeviceSolver(val label: String) {
    SIMON_SAYS("Simon Says"),
    ARROW_ALIGN("Arrow Align"),
    ARROWS_DEVICE("Arrows Device"),
    LIGHTS_ON("Lights On"),
}

@GsmFeature
internal object DeviceSolvers : Feature(
    "device_solvers", "Device Solvers", "solves the goldor devices", Category.DUNGEONS,
    islands = setOf(SkyBlockIsland.CATACOMBS), defaultEnabled = true,
) {
    private val solvers = multiSelect(
        "solvers", "Solvers", DeviceSolver.entries.map(DeviceSolver::label),
        DeviceSolver.entries.mapTo(LinkedHashSet(), DeviceSolver::label),
    )
    private val simonAnnounce = group("Simon Says") {
        toggle("simon_announce", "Announce Progress in Party Chat", visibleWhen = { solves(DeviceSolver.SIMON_SAYS) })
    }
    private val simonBlockWrong = group("Simon Says") {
        toggle("simon_block_wrong", "Block Wrong Buttons", visibleWhen = { solves(DeviceSolver.SIMON_SAYS) })
            .describedAs("hold sneak to bypass")
    }
    private val simonBreakAlert = group("Simon Says") {
        toggle("simon_break_alert", "Break Alert", visibleWhen = { solves(DeviceSolver.SIMON_SAYS) })
    }
    private val simonBreakParty = group("Simon Says") {
        toggle("simon_break_party", "Announce Breaks in Party Chat", visibleWhen = { solves(DeviceSolver.SIMON_SAYS) })
            .describedAs("only when you press the buttons")
    }
    private val simonTime = group("Simon Says") {
        toggle("simon_time", "Completion Time in Chat", visibleWhen = { solves(DeviceSolver.SIMON_SAYS) })
    }
    private val simonSize = group("Simon Says") {
        slider("simon_size", "Highlight Size", 1.0, 0.5..2.0, visibleWhen = { solves(DeviceSolver.SIMON_SAYS) })
    }
    private val arrowsCompleteAlert = group("Arrows Device") {
        toggle("arrows_complete_alert", "Device Complete Alert", true, visibleWhen = { solves(DeviceSolver.ARROWS_DEVICE) })
    }
    private val arrowsAims = group("Arrows Device") {
        toggle("arrows_aims", "Show Aim Positions", visibleWhen = { solves(DeviceSolver.ARROWS_DEVICE) })
    }

    private val nextColor = group("Colors") { color("next_color", "Next Color", 0x7F55FF55, visibleWhen = ::showsOrderColors) }
    private val secondColor = group("Colors") { color("second_color", "Second Color", 0x7FFFAA00, visibleWhen = ::showsOrderColors) }
    private val laterColor = group("Colors") { color("later_color", "Later Color", 0x7FFF5555, visibleWhen = ::showsOrderColors) }
    private val arrowsMarkedColor = group("Colors") {
        color("arrows_marked_color", "Hit Block Color", 0x7F55FFFF, visibleWhen = { solves(DeviceSolver.ARROWS_DEVICE) })
    }
    private val arrowsTargetColor = group("Colors") {
        color("arrows_target_color", "Target Block Color", 0x7FFF55FF, visibleWhen = { solves(DeviceSolver.ARROWS_DEVICE) })
    }
    private val lightsOnColor = group("Colors") {
        color("lights_on_color", "Lever Color", 0xBFFF5555.toInt(), visibleWhen = { solves(DeviceSolver.LIGHTS_ON) })
    }
    private val aimColors = listOf(nextColor, secondColor, laterColor)

    init {
        group("Simon Says") {
            action("simon_reset", "Reset Simon Says", visibleWhen = { solves(DeviceSolver.SIMON_SAYS) }) {
                simon.reset()
                simonRun.clear()
                playingSimon = false
                simonRemaining = emptyList()
            }
        }
        group("Arrows Device") {
            action("arrows_reset", "Reset Arrows Device", visibleWhen = { solves(DeviceSolver.ARROWS_DEVICE) }) { arrows.clear() }
        }
    }

    private const val ARROW_ALIGN_RANGE_SQ = 200.0
    private const val ACTIVE_STAND_PERIOD = 10L
    private const val BREAK_MESSAGE_COOLDOWN_MS = 10_000L
    private const val SIMON_BOX_DEPTH = 0.2
    private const val SIMON_DEVICE_RANGE = 16.0
    private const val SIMON_BOX_HEIGHT = 0.26
    private const val SIMON_BOX_WIDTH = 0.4
    private val simonStart = BlockPos(110, 121, 91)
    private val simonSlots = (120..123).flatMap { y -> (92..95).map { z -> BlockPos(111, y, z) } }
    private val simonSlotSet = simonSlots.toSet()
    private val arrowsTargetSet = ArrowsDeviceLogic.targets.toSet()
    private val arrowAlignArea = AABB(-3.0, 119.0, 74.0, -1.0, 126.0, 81.0)
    private val arrowsRoom = AABB(20.0, 100.0, 30.0, 89.0, 151.0, 51.0)
    private val blueTerracotta = Blocks.DYED_TERRACOTTA.pick(DyeColor.BLUE)

    private val simonRun = SimonRunTracker()
    private val simon = SimonSaysSolver(simonRun)
    private val arrows = ArrowsDeviceTracker()
    private val align = ArrowAlignTracker()
    private val targetPracticePlate = PressurePlateRelease()
    private var simonRemaining = emptyList<BlockPos>()
    private var playingSimon = false
    private var lastBreakMessageAt: Long? = null
    private var unlitLevers = emptyList<AABB>()
    private var tick = 0L
    private var run = DungeonState.run

    init {
        listen<ClientTickEvent>(GsmMod.events, handler = ::onTick)
        listen<BlockUpdateEvent>(GsmMod.events, handler = ::onBlockUpdate)
        listen<ChatMessageEvent>(GsmMod.events) { if (!it.actionbar) onChat(it.plain.trim()) }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        listen<BlockInteractEvent>(GsmMod.events, handler = ::onBlockInteract)
        listen<EntityInteractEvent>(GsmMod.events, handler = ::onEntityInteract)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
    }

    override fun onDisable() = clear()

    private fun clear() {
        run = DungeonState.run
        simon.clear()
        simonRun.clear()
        playingSimon = false
        arrows.clear()
        align.clear()
        targetPracticePlate.clear()
        simonRemaining = emptyList()
        unlitLevers = emptyList()
        tick = 0
    }

    private fun inGoldorPhase(player: Player): Boolean {
        val progress = DungeonState.progress ?: return false
        return run == DungeonState.run && !DungeonState.runFinished && !progress.abandoned &&
            DeviceSolverLogic.inGoldorPhase(progress.floor, progress.bossEntered, player.y)
    }

    private fun onTick(event: ClientTickEvent) {
        if (run != DungeonState.run) clear()
        val level = event.client.level ?: return
        val player = event.client.player ?: return
        tick++
        if (!inGoldorPhase(player)) {
            simonRemaining = emptyList()
            simonRun.interrupt()
            playingSimon = false
            unlitLevers = emptyList()
            align.clear()
            targetPracticePlate.clear()
            return
        }
        if (solves(DeviceSolver.SIMON_SAYS)) updateSimon(level) else {
            simon.clear()
            simonRun.clear()
            playingSimon = false
            simonRemaining = emptyList()
        }
        if (solves(DeviceSolver.ARROW_ALIGN)) updateArrowAlign(level, player) else align.clear()
        if (solves(DeviceSolver.ARROWS_DEVICE)) updateArrows(level, player)
        unlitLevers = if (solves(DeviceSolver.LIGHTS_ON)) findUnlitLevers(level) else emptyList()
    }

    private fun updateSimon(level: ClientLevel) {
        if (!level.hasChunk(simonStart.x shr 4, simonStart.z shr 4)) return simonRun.interrupt()
        val start = level.getBlockState(simonStart)
        val startPressed = start.`is`(Blocks.STONE_BUTTON) && start.getValue(BlockStateProperties.POWERED)
        val faces = simonSlots.associateWith { slot ->
            val state = level.getBlockState(slot)
            when {
                state.`is`(Blocks.SEA_LANTERN) -> SimonFace.LANTERN
                state.`is`(Blocks.OBSIDIAN) -> SimonFace.OBSIDIAN
                else -> SimonFace.OTHER
            }
        }
        val buttons = simonSlots.associateWith { slot -> simonButton(level.getBlockState(slot.west())) }
        simon.observe(startPressed, faces, buttons)
        simonRemaining = simon.remaining
        when (val outcome = simonRun.tick()) {
            SimonOutcome.Broken -> onSimonBroken()
            is SimonOutcome.Completed -> {
                playingSimon = false
                if (simonTime.value) ClientFeedback.sendClientMessage("simon says done in ${formatSecondsHundredths(outcome.millis)}")
            }
            null -> Unit
        }
    }

    private fun onSimonBroken() {
        if (simonBreakAlert.value) {
            PopupManager.banner("Device broken", "Simon Says", HudText.RED, sound = SoundEvents.NOTE_BLOCK_BASS.value(), tag = "simon_says_broken")
        }
        val now = nowMs()
        val cooledDown = lastBreakMessageAt?.let { now - it >= BREAK_MESSAGE_COOLDOWN_MS } ?: true
        if (simonBreakParty.value && playingSimon && cooledDown) {
            lastBreakMessageAt = now
            ClientFeedback.sendPartyChat("SS broke")
        }
        playingSimon = false
    }

    private fun onBlockUpdate(event: BlockUpdateEvent) {
        val player = Minecraft.getInstance().player ?: return
        if (!inGoldorPhase(player)) return
        val pos = event.pos
        if (solves(DeviceSolver.SIMON_SAYS)) {
            when {
                pos == simonStart -> {
                    val wasPowered = event.oldState.`is`(Blocks.STONE_BUTTON) && event.oldState.getValue(BlockStateProperties.POWERED)
                    val isPowered = event.newState.`is`(Blocks.STONE_BUTTON) && event.newState.getValue(BlockStateProperties.POWERED)
                    if (isPowered && !wasPowered) {
                        simon.onStartPressed()
                        simonRemaining = simon.remaining
                    }
                }
                pos in simonSlotSet -> {
                    simon.onFaceUpdate(pos, simonFace(event.oldState), simonFace(event.newState))
                    simonRemaining = simon.remaining
                }
                pos.east() in simonSlotSet -> {
                    simon.onButtonUpdate(pos.east(), simonButton(event.oldState), simonButton(event.newState))
                    simonRemaining = simon.remaining
                }
            }
        }
        if (solves(DeviceSolver.ARROWS_DEVICE)) {
            if (pos == PressurePlateRelease.targetPracticePlate) {
                val power = if (event.newState.`is`(Blocks.LIGHT_WEIGHTED_PRESSURE_PLATE)) event.newState.getValue(BlockStateProperties.POWER) else null
                if (targetPracticePlate.observe(power)) arrows.clear()
            } else if (pos in arrowsTargetSet && !arrows.completed) {
                arrows.onBlockUpdate(pos, arrowsBlock(event.oldState), arrowsBlock(event.newState))
            }
        }
    }

    private fun simonFace(state: BlockState): SimonFace = when {
        state.`is`(Blocks.SEA_LANTERN) -> SimonFace.LANTERN
        state.`is`(Blocks.OBSIDIAN) -> SimonFace.OBSIDIAN
        else -> SimonFace.OTHER
    }

    private fun arrowsBlock(state: BlockState): ArrowsBlock = when {
        state.`is`(Blocks.EMERALD_BLOCK) -> ArrowsBlock.EMERALD
        state.`is`(blueTerracotta) -> ArrowsBlock.BLUE_TERRACOTTA
        else -> ArrowsBlock.OTHER
    }

    private fun onBlockInteract(event: BlockInteractEvent) {
        if (event.hand != InteractionHand.MAIN_HAND || !solves(DeviceSolver.SIMON_SAYS) || !inGoldorPhase(event.player)) return
        val slot = event.hit.blockPos.east()
        if (event.hit.blockPos == simonStart) playingSimon = true
        if (slot !in simonSlotSet) return
        if (simonBlockWrong.value && !event.player.isShiftKeyDown && simonRemaining.isNotEmpty() && slot != simonRemaining.first()) {
            event.cancel()
            ClientFeedback.sendActionbar("blocked wrong simon says button (sneak to bypass)")
            return
        }
        playingSimon = true
        val round = simon.click(slot)
        if (round != null && simonAnnounce.value) ClientFeedback.sendPartyChat("SS $round/5")
        simonRemaining = simon.remaining
    }

    private fun onEntityInteract(event: EntityInteractEvent) {
        if (event.hand != InteractionHand.MAIN_HAND || !solves(DeviceSolver.ARROW_ALIGN) || !inGoldorPhase(event.player)) return
        val frame = event.entity as? ItemFrame ?: return
        if (!frame.item.`is`(Items.ARROW)) return
        val index = ArrowAlignLogic.frameIndex(frame.blockPosition()) ?: return
        align.click(index, tick)
    }

    private fun simonButton(state: BlockState): SimonButton = when {
        state.isAir -> SimonButton.MISSING
        !state.`is`(Blocks.STONE_BUTTON) -> SimonButton.RELEASED
        state.getValue(BlockStateProperties.POWERED) -> SimonButton.PRESSED
        else -> SimonButton.RELEASED
    }

    private fun updateArrowAlign(level: ClientLevel, player: LocalPlayer) {
        if (player.blockPosition().distSqr(ArrowAlignLogic.center) > ARROW_ALIGN_RANGE_SQ) return align.clear()
        val frames = level.getEntitiesOfClass(ItemFrame::class.java, arrowAlignArea) { it.isAlive && it.item.`is`(Items.ARROW) }
            .associateBy { it.blockPosition() }
        if (frames.isEmpty()) return align.clear()
        val rotations = List(ArrowAlignLogic.FRAME_COUNT) { index ->
            frames[ArrowAlignLogic.framePosition(index)]?.rotation ?: ArrowAlignLogic.MISSING
        }
        align.observe(rotations, tick)
    }

    private fun findUnlitLevers(level: ClientLevel): List<AABB> {
        val anchor = LightsOnLogic.levers.first()
        if (!level.hasChunk(anchor.x shr 4, anchor.z shr 4)) return emptyList()
        val powered = buildMap {
            for (pos in LightsOnLogic.levers) {
                val state = level.getBlockState(pos)
                if (state.`is`(Blocks.LEVER)) put(pos, state.getValue(BlockStateProperties.POWERED))
            }
        }
        return LightsOnLogic.unlit(powered).mapNotNull { pos ->
            val shape = level.getBlockState(pos).getShape(level, pos)
            if (shape.isEmpty) null else shape.bounds().move(pos)
        }
    }

    private fun plateReleased(level: ClientLevel): Boolean {
        val plate = level.getBlockState(PressurePlateRelease.targetPracticePlate)
        val power = if (plate.`is`(Blocks.LIGHT_WEIGHTED_PRESSURE_PLATE)) plate.getValue(BlockStateProperties.POWER) else null
        return targetPracticePlate.observe(power)
    }

    private fun updateArrows(level: ClientLevel, player: LocalPlayer) {
        val anchor = ArrowsDeviceLogic.targets.first()
        if (!level.hasChunk(anchor.x shr 4, anchor.z shr 4)) return
        if (plateReleased(level)) arrows.clear()
        if (arrows.completed) return
        arrows.observe(ArrowsDeviceLogic.targets.associateWith { pos ->
            val state = level.getBlockState(pos)
            when {
                state.`is`(Blocks.EMERALD_BLOCK) -> ArrowsBlock.EMERALD
                state.`is`(blueTerracotta) -> ArrowsBlock.BLUE_TERRACOTTA
                else -> ArrowsBlock.OTHER
            }
        })
        if (tick % ACTIVE_STAND_PERIOD != 0L || !ArrowsDeviceLogic.inRoom(player.x, player.y, player.z)) return
        val active = level.getEntitiesOfClass(ArmorStand::class.java, arrowsRoom) {
            it.hasCustomName() && stripFormatting(it.name.string) == "Active"
        }
        if (active.isNotEmpty()) completeArrows()
    }

    private fun onChat(line: String) {
        val player = Minecraft.getInstance().player ?: return
        if (!inGoldorPhase(player)) return
        val completedBy = ArrowsDeviceLogic.completedBy(line) ?: return
        val completer = player.level().players().firstOrNull { it.gameProfile.name() == completedBy }
        if (completer == null || completer.blockPosition().closerThan(simonStart, SIMON_DEVICE_RANGE)) simonRun.deviceCompleted()
        if (completedBy != player.gameProfile.name()) return
        val inArrowsRoom = ArrowsDeviceLogic.inRoom(player.x, player.y, player.z)
        if (inArrowsRoom && solves(DeviceSolver.ARROWS_DEVICE)) {
            if (!arrows.completed) completeArrows()
        } else {
            ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP, volume = 0.7f, pitch = 1.3f)
        }
    }

    private fun completeArrows() {
        arrows.complete()
        ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP, volume = 0.7f, pitch = 1.3f)
        if (arrowsCompleteAlert.value) PopupManager.banner("Device complete", "arrows", tag = "arrows_device_complete")
    }

    private fun render(event: WorldRenderEvent) {
        val player = Minecraft.getInstance().player ?: return
        if (!inGoldorPhase(player)) return
        val simonBoxes = simonRemaining.takeIf { solves(DeviceSolver.SIMON_SAYS) }.orEmpty()
        val clicks = align.remaining.takeIf { solves(DeviceSolver.ARROW_ALIGN) }.orEmpty()
        val levers = unlitLevers.takeIf { solves(DeviceSolver.LIGHTS_ON) }.orEmpty()
        val simonHeight = SIMON_BOX_HEIGHT * simonSize.value
        val simonWidth = SIMON_BOX_WIDTH * simonSize.value
        if (simonBoxes.isNotEmpty() || clicks.isNotEmpty() || levers.isNotEmpty()) {
            WorldRenderUtil.drawGizmos(event.context) {
                for (lever in levers) fillBlock(this, lever, lightsOnColor.value)
                simonBoxes.forEachIndexed { index, slot ->
                    val color = when (index) {
                        0 -> nextColor.value
                        1 -> secondColor.value
                        else -> laterColor.value
                    }
                    val box = AABB.ofSize(Vec3(slot.x - 0.05, slot.y + 0.5, slot.z + 0.5), SIMON_BOX_DEPTH, simonHeight, simonWidth)
                    WorldRenderUtil.emitBox(this, box, ARGB.opaque(color), color)
                    addText(
                        Vec3(slot.x - 0.18, slot.y + 0.5, slot.z + 0.5),
                        (index + 1).toString(),
                        TextGizmo.Style.forColorAndCentered(ARGB.opaque(color)).withScale(0.85f),
                    )
                }
                for ((index, count) in clicks) {
                    val center = Vec3.atCenterOf(ArrowAlignLogic.framePosition(index))
                    val color = when {
                        count < 3 -> 0xFF55FF55.toInt()
                        count < 5 -> 0xFFFFAA00.toInt()
                        else -> 0xFFFF5555.toInt()
                    }
                    addText(center.add(-0.3, 0.1, 0.0), count.toString(), TextGizmo.Style.forColorAndCentered(color).withScale(1f))
                }
            }
        }
        if (solves(DeviceSolver.ARROWS_DEVICE)) renderArrows(event)
    }

    private fun renderArrows(event: WorldRenderEvent) {
        val target = arrows.target
        val marked = arrows.marked
        val aims = arrows.aims.takeIf { arrowsAims.value }.orEmpty()
        if (target == null && marked.isEmpty() && aims.isEmpty()) return
        WorldRenderUtil.drawGizmos(event.context) {
            for (pos in marked) fillBlock(this, AABB(pos), arrowsMarkedColor.value)
            target?.let { fillBlock(this, AABB(it), arrowsTargetColor.value) }
            aims.zip(aimColors).forEach { (aim, color) ->
                fillBlock(this, AABB.ofSize(Vec3(aim.position.x, aim.position.y, aim.position.z - 0.5), 0.32, 0.32, 0.32), color.value)
            }
        }
    }

    private fun solves(solver: DeviceSolver): Boolean = solver.label in solvers.value

    private fun showsOrderColors(): Boolean = solves(DeviceSolver.SIMON_SAYS) || solves(DeviceSolver.ARROWS_DEVICE) && arrowsAims.value

    private fun fillBlock(primitives: GizmoPrimitives, box: AABB, color: Int) {
        WorldRenderUtil.emitBox(primitives, box, ARGB.opaque(color), color)
    }
}
