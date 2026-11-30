package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.event.BlockInteractEvent
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.EntityInteractEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.dungeons.boss.LightsOnLogic
import dev.gsm.features.dungeons.boss.PressurePlateRelease
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.stripFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.gizmos.GizmoPrimitives
import net.minecraft.gizmos.TextGizmo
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

internal object DeviceSolvers : Feature(
    "device_solvers", "Device Solvers", "solves the goldor devices", Category.DUNGEONS,
    islands = setOf(SkyBlockIsland.CATACOMBS), defaultEnabled = true,
) {
    private val simonSays = group("Simon Says") { toggle("simon_says", "Simon Says solver", true) }
    private val simonNextColor = group("Simon Says") { color("simon_next_color", "Next button", 0x7F55FF55) }
    private val simonSecondColor = group("Simon Says") { color("simon_second_color", "Second button", 0x7FFFAA00) }
    private val simonLaterColor = group("Simon Says") { color("simon_later_color", "Later buttons", 0x7FFF5555) }
    private val simonAnnounce = group("Simon Says") { toggle("simon_announce", "Announce progress in party chat") }
    private val simonBlockWrong = group("Simon Says") { toggle("simon_block_wrong", "Block wrong clicks") }
    private val simonSneakBypass = group("Simon Says") { toggle("simon_sneak_bypass", "Sneak to allow wrong clicks", true) }
    private val arrowAlign = group("Arrow Align") { toggle("arrow_align", "Arrow Align solver", true) }
    private val arrowAlignBlockWrong = group("Arrow Align") { toggle("arrow_align_block_wrong", "Block wrong clicks") }
    private val arrowAlignSneakBypass = group("Arrow Align") { toggle("arrow_align_sneak_bypass", "Sneak to allow wrong clicks", true) }
    private val arrowsDevice = group("Arrows Device") { toggle("arrows_device", "Arrows Device solver", true) }
    private val arrowsCompleteAlert = group("Arrows Device") { toggle("arrows_complete_alert", "Device complete alert", true) }
    private val arrowsMarkedColor = group("Arrows Device") { color("arrows_marked_color", "Hit blocks", 0x7F55FFFF) }
    private val arrowsTargetColor = group("Arrows Device") { color("arrows_target_color", "Target block", 0x7FFF55FF) }
    private val arrowsAims = group("Arrows Device") { toggle("arrows_aims", "Show aim positions") }
    private val arrowsAimColors = group("Arrows Device") {
        listOf(
            color("arrows_first_aim_color", "First aim", 0x7F55FF55),
            color("arrows_second_aim_color", "Second aim", 0x7FFFAA00),
            color("arrows_third_aim_color", "Third aim", 0x7FFF5555),
        )
    }

    private val lightsOn = group("Lights On") { toggle("lights_on", "lights on solver", true) }
    private val lightsOnColor = group("Lights On") { color("lights_on_color", "lever color", 0xBFFF5555.toInt()) }

    init {
        group("Arrows Device") { action("arrows_reset", "Reset Arrows Device") { arrows.clear() } }
    }

    private const val ARROW_ALIGN_RANGE_SQ = 200.0
    private const val ACTIVE_STAND_PERIOD = 10L
    private val simonStart = BlockPos(110, 121, 91)
    private val simonSlots = (120..123).flatMap { y -> (92..95).map { z -> BlockPos(111, y, z) } }
    private val arrowAlignArea = AABB(-3.0, 119.0, 74.0, -1.0, 126.0, 81.0)
    private val arrowsRoom = AABB(20.0, 100.0, 30.0, 89.0, 151.0, 51.0)
    private val blueTerracotta = Blocks.DYED_TERRACOTTA.pick(DyeColor.BLUE)

    private val simon = SimonSaysSolver()
    private val arrows = ArrowsDeviceTracker()
    private val align = ArrowAlignTracker()
    private val targetPracticePlate = PressurePlateRelease()
    private var simonRemaining = emptyList<BlockPos>()
    private var unlitLevers = emptyList<AABB>()
    private var tick = 0L

    init {
        listen<ClientTickEvent>(GsmMod.events, handler = ::onTick)
        listen<ChatMessageEvent>(GsmMod.events) { if (!it.actionbar) onChat(it.plain.trim()) }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        listen<BlockInteractEvent>(GsmMod.events, handler = ::onBlockInteract)
        listen<EntityInteractEvent>(GsmMod.events, handler = ::onEntityInteract)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
    }

    override fun onDisable() = clear()

    private fun clear() {
        simon.clear()
        arrows.clear()
        align.clear()
        targetPracticePlate.clear()
        simonRemaining = emptyList()
        unlitLevers = emptyList()
        tick = 0
    }

    private fun inGoldorPhase(player: Player): Boolean {
        val progress = DungeonState.progress ?: return false
        return !progress.abandoned && DeviceSolverLogic.inGoldorPhase(progress.floor, progress.bossEntered, player.y)
    }

    private fun onTick(event: ClientTickEvent) {
        val level = event.client.level ?: return
        val player = event.client.player ?: return
        tick++
        if (!inGoldorPhase(player)) {
            simonRemaining = emptyList()
            unlitLevers = emptyList()
            align.clear()
            return
        }
        if (simonSays.value) updateSimon(level)
        if (arrowAlign.value) updateArrowAlign(level, player) else align.clear()
        if (arrowsDevice.value) updateArrows(level, player)
        unlitLevers = if (lightsOn.value) findUnlitLevers(level) else emptyList()
    }

    private fun updateSimon(level: ClientLevel) {
        if (!level.hasChunk(simonStart.x shr 4, simonStart.z shr 4)) return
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
    }

    private fun onBlockInteract(event: BlockInteractEvent) {
        if (event.hand != InteractionHand.MAIN_HAND || !simonSays.value || !inGoldorPhase(event.player)) return
        val slot = event.hit.blockPos.east()
        if (slot !in simonSlots) return
        val blockWrong = DeviceSolverLogic.blocksWrongClicks(simonBlockWrong.value, simonSneakBypass.value, event.player.isShiftKeyDown)
        when (val click = simon.click(slot, blockWrong)) {
            SimonClick.Blocked -> event.cancel()
            is SimonClick.Allowed -> {
                val round = click.completedRound
                if (round != null && simonAnnounce.value) ClientFeedback.sendPartyChat("SS $round/5")
            }
        }
        simonRemaining = simon.remaining
    }

    private fun onEntityInteract(event: EntityInteractEvent) {
        if (event.hand != InteractionHand.MAIN_HAND || !arrowAlign.value || !inGoldorPhase(event.player)) return
        val frame = event.entity as? ItemFrame ?: return
        if (!frame.item.`is`(Items.ARROW)) return
        val index = ArrowAlignLogic.frameIndex(frame.blockPosition()) ?: return
        val blockWrong = DeviceSolverLogic.blocksWrongClicks(
            arrowAlignBlockWrong.value, arrowAlignSneakBypass.value, event.player.isShiftKeyDown,
        )
        if (align.click(index, blockWrong, tick) == ClickVerdict.BLOCK) event.cancel()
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
        if (arrows.completed || !level.hasChunk(anchor.x shr 4, anchor.z shr 4)) return
        if (plateReleased(level)) arrows.clear()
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
        if (arrows.completed || !arrowsDevice.value) return
        val player = Minecraft.getInstance().player ?: return
        if (!inGoldorPhase(player) || !ArrowsDeviceLogic.inRoom(player.x, player.y, player.z)) return
        if (ArrowsDeviceLogic.completedBy(line) == player.gameProfile.name()) completeArrows()
    }

    private fun completeArrows() {
        arrows.complete()
        if (arrowsCompleteAlert.value) PopupManager.banner("Device Complete", "Arrows Device", tag = "arrows_device_complete")
    }

    private fun render(event: WorldRenderEvent) {
        val player = Minecraft.getInstance().player ?: return
        if (!inGoldorPhase(player)) return
        val simonBoxes = simonRemaining.takeIf { simonSays.value }.orEmpty()
        val clicks = align.remaining.takeIf { arrowAlign.value }.orEmpty()
        val levers = unlitLevers.takeIf { lightsOn.value }.orEmpty()
        if (simonBoxes.isNotEmpty() || clicks.isNotEmpty() || levers.isNotEmpty()) {
            WorldRenderUtil.drawGizmos(event.context) {
                for (lever in levers) fillBlock(this, lever, lightsOnColor.value)
                simonBoxes.forEachIndexed { index, slot ->
                    val color = when (index) {
                        0 -> simonNextColor.value
                        1 -> simonSecondColor.value
                        else -> simonLaterColor.value
                    }
                    val box = AABB(slot.x - 0.15, slot.y + 0.37, slot.z + 0.3, slot.x + 0.05, slot.y + 0.63, slot.z + 0.7)
                    WorldRenderUtil.emitBox(this, box, ARGB.opaque(color), color)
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
        if (arrowsDevice.value) renderArrows(event)
    }

    private fun renderArrows(event: WorldRenderEvent) {
        val target = arrows.target
        val marked = arrows.marked
        val aims = arrows.aims.takeIf { arrowsAims.value }.orEmpty()
        if (target == null && marked.isEmpty() && aims.isEmpty()) return
        WorldRenderUtil.drawGizmos(event.context) {
            for (pos in marked) fillBlock(this, AABB(pos), arrowsMarkedColor.value)
            target?.let { fillBlock(this, AABB(it), arrowsTargetColor.value) }
            aims.zip(arrowsAimColors).forEach { (aim, color) ->
                fillBlock(this, AABB.unitCubeFromLowerCorner(aim.position.add(-0.5, -0.5, -0.1)), color.value)
            }
        }
    }

    private fun fillBlock(primitives: GizmoPrimitives, box: AABB, color: Int) {
        WorldRenderUtil.emitBox(primitives, box, ARGB.opaque(color), color)
    }
}
