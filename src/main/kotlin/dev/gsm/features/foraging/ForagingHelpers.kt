package dev.gsm.features.foraging

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ChatReceiveCheck
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.SoundEvent
import dev.gsm.core.event.SoundPlayCheck
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.foraging.ForagingLogic.Facing
import dev.gsm.features.foraging.ForagingLogic.SweepTree
import dev.gsm.ui.hud.HudContent
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.chestSlots
import dev.gsm.util.drawFittedSlotBadge
import dev.gsm.util.formatCoins
import dev.gsm.util.highlightSlot
import dev.gsm.util.nowMs
import dev.gsm.util.slotScreenX
import dev.gsm.util.slotScreenY
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.gizmos.GizmoPrimitives
import net.minecraft.sounds.SoundEvents
import net.minecraft.tags.BlockTags
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.inventory.Slot
import net.minecraft.world.item.Item
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.BeehiveBlock
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.SeaPickleBlock
import net.minecraft.world.level.block.StainedGlassBlock
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.properties.BlockStateProperties
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3

@GsmFeature
internal object ForagingHelpers : Feature(
    "foraging_helpers", "Foraging Helpers", "tree, temple and foraging helpers", Category.FORAGING,
    defaultEnabled = true,
) {
    private val treeFelledAlert = group("Trees") { toggle("tree_felled_alert", "Tree felled alert") }
    private val sweepOverlay = group("Trees") {
        toggle("sweep_overlay", "sweep overlay", true)
    }
    private val sweepOverlayColor = group("Trees") { color("sweep_overlay_color", "Sweep overlay color", 0xFFFF9600.toInt()) }
    private val sweepDetails = group("Trees") { toggle("sweep_details", "Sweep details", true) }
    private val hideSweepChat = group("Trees") { toggle("hide_sweep_chat", "hide sweep details chat") }
    private val sweepDetailsHud = group("Trees") {
        hud("sweep_details_hud", "Sweep details", HudBounds(x = 8f, y = 8f), listOf(
            "Fig Tree", "Toughness: 3.5", "Sweep: 157.5 (210)", "Logs: 12", "Wrong style: -25%",
        ))
    }
    private val treeProgress = group("Trees") { toggle("tree_progress", "Tree break progress", true) }
    private val treeProgressAxeOnly = group("Trees") { toggle("tree_progress_axe_only", "only show tree progress with an axe") }
    private val muteTreeBreaking = group("Trees") { toggle("mute_tree_breaking", "Mute tree breaking") }
    private val treeProgressHud = group("Trees") {
        hud("tree_progress_hud", "Tree break progress", HudBounds(x = 0f, y = 24f, anchor = HudAnchor.CENTER), listOf("Fig Tree: 37%"))
    }
    private val forestTempleSolver = group("Galatea") { toggle("forest_temple_solver", "Forest Temple solver", true) }
    private val tunerSolver = group("Galatea") { toggle("tuner_solver", "Tuner solver", true) }
    private val lushlilacHighlight = group("Galatea") { toggle("lushlilac_highlight", "Highlight Lushlilac", true) }
    private val seaLumiesHighlight = group("Galatea") { toggle("sea_lumies_highlight", "Highlight Sea Lumies", true) }
    private val seaLumiesMinimum = group("Galatea") { slider("sea_lumies_minimum", "Minimum Sea Lumies", 3.0, 1.0..4.0) }
    private val silencePhantoms = group("Galatea") { toggle("silence_phantoms", "silence phantoms") }
    private val muteFusionMachine = group("Galatea") {
        toggle("mute_fusion_machine", "Mute fusion machine").describedAs("mutes firework blasts on galatea")
    }
    private val desertTempleSolver = group("Torrhus Canyon") { toggle("desert_temple_solver", "Desert Temple solver", true) }
    private val honeyhiveHighlight = group("Torrhus Canyon") { toggle("honeyhive_highlight", "Highlight Honeyhives", true) }
    private val veilshroomHighlight = group("Torrhus Canyon") {
        toggle("ruby_veilshroom_highlight", "Highlight Ruby Veilshrooms", true)
    }
    private val honeyhiveReminder = group("Torrhus Canyon") { toggle("honeyhive_reminder", "Honeyhive reminder", true) }
    private val honeyhiveCooldown = group("Torrhus Canyon") {
        slider("honeyhive_cooldown", "Honeyhive cooldown (min)", 60.0, 10.0..120.0)
    }
    private val queenBeeAlert = group("Torrhus Canyon") { toggle("queen_bee_alert", "Queen bee alert", true) }
    private val hotfLevels = group("Heart of the Forest") { toggle("hotf_levels", "Perk levels", true) }
    private val hotfHighlight = group("Heart of the Forest") { toggle("hotf_highlight", "Highlight affordable perks", true) }
    private val hotfReminderToggle = group("Heart of the Forest") {
        toggle("hotf_reminder", "Perk upgrade reminder", true).describedAs("open heart of the forest to load costs")
    }

    private enum class HighlightBlock(val color: Int) {
        LUSHLILAC(0xFFC74EBD.toInt()), SEA_LUMIES(0xFF169C9C.toInt()), HONEYHIVE(0xFF3C44AA.toInt()), RUBY_VEILSHROOM(0xFF8932B8.toInt())
    }

    private enum class SweepSite { GALATEA, TORRHUS_CANYON, HUB, THE_PARK }

    private data class SweepPreview(val target: BlockPos, val logs: List<BlockCoord>)

    private val sweepIslands = ForagingLogic.skyBlockIslands + setOf(SkyBlockIsland.HUB, SkyBlockIsland.THE_PARK)

    private val scanner = BlockHighlightScanner<HighlightBlock>(radiusChunks = 6, chunksPerTick = 4)
    private val sweepTracker = SweepDetailsTracker()
    private val tuner = TunerTracker()
    private val hotfReminder = HotfReminder()
    private val honeyhive = HoneyhiveTimer()
    private var tunerScreen: AbstractContainerScreen<*>? = null
    private var sweepStat: Double? = null
    private var sweepStatWarned = false
    private var ticks = 0
    private var reminderTicks = 0

    @Volatile
    private var island: ForagingIsland? = null

    @Volatile
    private var treeProgressValue: ForagingLogic.TreeProgress? = null

    @Volatile
    private var desertOrder: List<String> = emptyList()

    @Volatile
    private var sweepPreview: SweepPreview? = null

    private val figLogs = setOf(Blocks.STRIPPED_SPRUCE_LOG, Blocks.STRIPPED_SPRUCE_WOOD)
    private val mangroveLogs = setOf(Blocks.MANGROVE_LOG, Blocks.MANGROVE_WOOD)
    private val helixBirchLogs = setOf(Blocks.STRIPPED_BIRCH_LOG, Blocks.STRIPPED_BIRCH_WOOD)
    private val helixMangroveLogs = setOf(Blocks.STRIPPED_MANGROVE_LOG, Blocks.STRIPPED_MANGROVE_WOOD)
    private val oakLogs = setOf(Blocks.OAK_LOG, Blocks.OAK_WOOD)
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
        listen<ClientTickEvent>(GsmMod.events) {
            tickTuner(it.client)
            tickReminders(it.client)
        }
        listen<ChatMessageEvent>(GsmMod.events) { event -> if (!event.actionbar) onReminderChat(event.plain) }
        listen<TabListUpdateEvent>(GsmMod.events) { event ->
            if (GsmMod.skyBlock.inSkyBlock) event.lines.firstNotNullOfOrNull(HotfLogic::whispers)?.let(::observeWhispers)
        }
        listen<ContainerRenderEvent>(GsmMod.events, handler = ::renderHotf)
        GsmMod.events.subscribe<ServerDisconnectEvent> {
            hotfReminder.reset()
            honeyhive.reset()
        }
        GsmMod.events.subscribe<ClientTickEvent>(islandScope = sweepIslands, enabledCheck = { enabled }) { tick(it.client) }
        GsmMod.events.subscribe<TabListUpdateEvent>(islandScope = sweepIslands, enabledCheck = { enabled }) {
            sweepStat = ForagingLogic.sweepStat(it.lines)
        }
        GsmMod.events.subscribe<ChatMessageEvent>(islandScope = sweepIslands, enabledCheck = { enabled }) { event ->
            if (!event.actionbar) onChat(event.plain)
        }
        GsmMod.events.subscribe<ChatReceiveCheck>(islandScope = sweepIslands, enabledCheck = { enabled }) { check ->
            if (hideSweepChat.value && sweepDetails.value && sweepTracker.isSweepLine(check.message.plain, nowMs())) check.hide()
        }
        listen<SoundEvent>(GsmMod.events, handler = ::onSound)
        GsmMod.events.subscribe<SoundPlayCheck>(islandScope = setOf(SkyBlockIsland.GALATEA), enabledCheck = { enabled }) { check ->
            if (silencePhantoms.value && check.sound.identifier in phantomSounds) check.cancel()
            if (muteFusionMachine.value && ForagingLogic.isFusionMachineSound(check.sound.identifier.toString())) check.cancel()
        }
        GsmMod.events.subscribe<SoundPlayCheck>(islandScope = sweepIslands, enabledCheck = { enabled }) { check ->
            if (muteTreeBreaking.value && ForagingLogic.isTreeBreakSound(check.sound.identifier.toString())) check.cancel()
        }
        GsmMod.events.subscribe<WorldRenderEvent>(islandScope = sweepIslands, enabledCheck = { enabled }, handler = ::render)
        listen<ContainerRenderEvent>(GsmMod.events, handler = ::renderTuner)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        HudManager.registerCustomHud(this, sweepDetailsHud, ::sweepDetailsDisplay)
        HudManager.registerTextHud(this, treeProgressHud) {
            if (!GsmMod.skyBlock.inSkyBlock || GsmMod.skyBlock.island !in ForagingLogic.skyBlockIslands) return@registerTextHud emptyList()
            treeProgressValue?.takeIf { treeProgress.value }?.let { listOf("${it.tree}: ${it.progress}") }.orEmpty()
        }
    }

    override fun onDisable() {
        clear()
        hotfReminder.reset()
        honeyhive.reset()
    }

    private fun clear() {
        scanner.clear()
        sweepTracker.clear()
        tuner.reset()
        tunerScreen = null
        sweepStat = null
        sweepStatWarned = false
        reminderTicks = 0
        island = null
        treeProgressValue = null
        desertOrder = emptyList()
        sweepPreview = null
        ticks = 0
    }

    private fun tick(client: Minecraft) {
        val current = ForagingLogic.island(GsmMod.skyBlock.island)
        if (current != island) {
            scanner.clear()
            desertOrder = emptyList()
            island = current
        }
        val level = client.level ?: return
        val player = client.player ?: return
        sweepPreview = if (sweepOverlay.value) findSweepPreview(client, level, current) else null
        if (current == null) {
            treeProgressValue = null
            return
        }
        ticks++
        if (anyBlockHighlight(current)) {
            scanner.tick(level, player.chunkPosition(), { isCandidate(it, current) }) { lvl, pos, state -> classify(lvl, pos, state, current) }
        } else if (scanner.highlights.isNotEmpty()) {
            scanner.clear()
        }
        if (ticks % TREE_SCAN_INTERVAL == 0) treeProgressValue = if (showTreeProgress(player)) scanTreeProgress(client) else null
        if (ticks % DESERT_SOLVE_INTERVAL == 0) {
            desertOrder = if (desertTempleSolver.value && inDesertTemple(current)) solveDesertTemple(level) else emptyList()
        }
    }

    private fun showTreeProgress(player: LocalPlayer): Boolean =
        treeProgress.value && (!treeProgressAxeOnly.value || ForagingLogic.isAxe(SkyBlockItemUtil.metadata(player.mainHandItem).id))

    private fun onChat(line: String) {
        if (treeFelledAlert.value && island != null) {
            ForagingLogic.felledTree(line)?.let { PopupManager.banner("Tree felled", "$it Tree", tag = "foraging_tree_felled") }
        }
        if (sweepDetails.value) sweepTracker.observe(line, nowMs())
    }

    private fun anyBlockHighlight(current: ForagingIsland): Boolean = when (current) {
        ForagingIsland.GALATEA -> lushlilacHighlight.value || seaLumiesHighlight.value
        ForagingIsland.TORRHUS_CANYON -> honeyhiveHighlight.value || veilshroomHighlight.value
    }

    private fun isCandidate(state: BlockState, current: ForagingIsland): Boolean = when (current) {
        ForagingIsland.GALATEA -> (lushlilacHighlight.value && state.`is`(Blocks.FLOWERING_AZALEA)) ||
            (seaLumiesHighlight.value && state.`is`(Blocks.SEA_PICKLE))
        ForagingIsland.TORRHUS_CANYON -> (honeyhiveHighlight.value && state.`is`(Blocks.BEE_NEST)) ||
            (veilshroomHighlight.value && state.`is`(Blocks.CRIMSON_FUNGUS))
    }

    private fun classify(level: ClientLevel, pos: BlockPos, state: BlockState, current: ForagingIsland): HighlightBlock? = when {
        current == ForagingIsland.GALATEA && state.`is`(Blocks.FLOWERING_AZALEA) -> HighlightBlock.LUSHLILAC
        current == ForagingIsland.GALATEA && state.`is`(Blocks.SEA_PICKLE) &&
            state.getValueOrElse(SeaPickleBlock.PICKLES, 0) >= seaLumiesMinimum.value.toInt() -> HighlightBlock.SEA_LUMIES
        current == ForagingIsland.TORRHUS_CANYON && state.`is`(Blocks.BEE_NEST) &&
            state.getValueOrElse(BeehiveBlock.HONEY_LEVEL, 0) == BeehiveBlock.MAX_HONEY_LEVELS &&
            !level.getBlockState(pos.above()).`is`(Blocks.BIRCH_FENCE) -> HighlightBlock.HONEYHIVE
        current == ForagingIsland.TORRHUS_CANYON && state.`is`(Blocks.CRIMSON_FUNGUS) -> HighlightBlock.RUBY_VEILSHROOM
        else -> null
    }

    private fun scanTreeProgress(client: Minecraft): ForagingLogic.TreeProgress? {
        val level = client.level ?: return null
        val player = client.player ?: return null
        val stands = level.getEntitiesOfClass(ArmorStand::class.java, player.boundingBox.inflate(TREE_SCAN_RANGE)) { it.hasCustomName() }
            .map { ForagingLogic.TreeStand(it.x, it.y, it.z, it.customName?.string.orEmpty()) }
        return ForagingLogic.treeProgress(stands, player.name.string, player.x, player.y, player.z)
    }

    private fun inDesertTemple(current: ForagingIsland): Boolean =
        current == ForagingIsland.TORRHUS_CANYON && GsmMod.skyBlock.area in ForagingLogic.desertTempleAreas

    private fun solveDesertTemple(level: ClientLevel): List<String> =
        ForagingLogic.desertButtonOrder(ForagingLogic.desertGlassFloorCentre) { coord ->
            (level.getBlockState(coord.toBlockPos()).block as? StainedGlassBlock)?.color?.serializedName
        }

    private fun render(event: WorldRenderEvent) {
        val current = island
        val client = Minecraft.getInstance()
        val level = client.level ?: return
        val highlights = scanner.highlights
        val forestTemple = current == ForagingIsland.GALATEA && forestTempleSolver.value && GsmMod.skyBlock.area == FOREST_TEMPLE
        val desertTemple = current != null && desertTempleSolver.value && inDesertTemple(current)
        if (highlights.isNotEmpty() || forestTemple || desertTemple) {
            WorldRenderUtil.drawGizmos(event.context) {
                for ((pos, kind) in highlights) {
                    if (current == null) continue
                    val state = level.getBlockState(pos)
                    if (!isCandidate(state, current) || classify(level, pos, state, current) != kind) continue
                    val box = blockBox(level, pos, state)
                    WorldRenderUtil.emitBox(this, box, kind.color, ColorUtil.withAlpha(kind.color, 0x66))
                }
                if (forestTemple) renderForestTemple(this, level, event)
                if (desertTemple) renderDesertTemple(this, level, event)
            }
        }
        if (sweepOverlay.value) renderSweepOverlay(event, client)
    }

    private fun blockBox(level: ClientLevel, pos: BlockPos, state: BlockState): AABB {
        val shape = state.getShape(level, pos)
        val local = if (shape.isEmpty) AABB(0.0, 0.0, 0.0, 1.0, 1.0, 1.0) else shape.bounds()
        return local.move(pos.x.toDouble(), pos.y.toDouble(), pos.z.toDouble())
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

    private fun findSweepPreview(client: Minecraft, level: ClientLevel, current: ForagingIsland?): SweepPreview? {
        val player = client.player ?: return null
        val site = when {
            current == ForagingIsland.GALATEA -> SweepSite.GALATEA
            current == ForagingIsland.TORRHUS_CANYON -> SweepSite.TORRHUS_CANYON
            GsmMod.skyBlock.island == SkyBlockIsland.HUB -> SweepSite.HUB
            GsmMod.skyBlock.island == SkyBlockIsland.THE_PARK -> SweepSite.THE_PARK
            else -> return null
        }
        if (SkyBlockItemUtil.metadata(player.mainHandItem).id !in ForagingLogic.sweepAxes) return null
        val target = targetedBlock(client) ?: return null
        val tree = sweepTree(level.getBlockState(target), site) ?: return null
        val sweep = sweepStat
        if (sweep == null) {
            if (!sweepStatWarned) {
                sweepStatWarned = true
                ClientFeedback.sendClientMessage("sweep overlay needs the sweep stat in your tab list (/tablist)")
            }
            return null
        }
        val limit = ForagingLogic.maxSweptLogs(sweep, tree)
        val logs = ForagingLogic.connectedLogs(
            BlockCoord(target.x, target.y, target.z), limit,
            isLog = { sweepTree(level.getBlockState(it.toBlockPos()), site) != null },
            sameTree = { a, b -> site != SweepSite.TORRHUS_CANYON || helixBirch(level, a) == helixBirch(level, b) },
        )
        return if (logs.isEmpty()) null else SweepPreview(target, logs)
    }

    private fun targetedBlock(client: Minecraft): BlockPos? {
        val hit = client.hitResult as? BlockHitResult ?: return null
        return hit.blockPos.takeIf { hit.type == HitResult.Type.BLOCK }
    }

    private fun renderSweepOverlay(event: WorldRenderEvent, client: Minecraft) {
        val preview = sweepPreview ?: return
        if (targetedBlock(client) != preview.target) return
        val color = sweepOverlayColor.value
        WorldRenderUtil.drawGizmos(event.context) {
            for (log in preview.logs) {
                WorldRenderUtil.emitBlockBox(this, log.x, log.y, log.z, ColorUtil.withAlpha(color, 0xFF), ColorUtil.withAlpha(color, 0x40))
            }
        }
    }

    private fun sweepTree(state: BlockState, site: SweepSite): SweepTree? {
        val block = state.block
        return when (site) {
            SweepSite.GALATEA -> when (block) {
                in figLogs -> SweepTree.FIG
                in mangroveLogs -> SweepTree.MANGROVE
                else -> null
            }
            SweepSite.TORRHUS_CANYON -> if (block in helixBirchLogs || block in helixMangroveLogs) SweepTree.HELIX else null
            SweepSite.HUB -> if (block in oakLogs) SweepTree.BASIC else null
            SweepSite.THE_PARK -> if (state.`is`(BlockTags.LOGS)) SweepTree.BASIC else null
        }
    }

    private fun helixBirch(level: ClientLevel, coord: BlockCoord): Boolean =
        level.getBlockState(coord.toBlockPos()).block in helixBirchLogs

    private fun sweepDetailsDisplay(preview: Boolean): HudContent? {
        if (preview) return HudText.lines(sweepDetailsHud.previewLines, "Sweep Details")
        if (!sweepDetails.value || !GsmMod.skyBlock.inSkyBlock || GsmMod.skyBlock.island !in sweepIslands) return null
        val details = sweepTracker.visible(nowMs()) ?: return null
        return HudContent(buildList {
            addAll(HudText.lines(emptyList(), "Sweep Details").lines)
            details.tree?.let { addAll(HudText.value("Tree", it, HudText.GREEN).lines) }
            details.toughness?.let { addAll(HudText.value("Toughness", it, HudText.WHITE).lines) }
            val sweep = if (details.effectiveSweep < details.maxSweep) {
                "${formatSweep(details.effectiveSweep)} (${formatSweep(details.maxSweep)})"
            } else formatSweep(details.maxSweep)
            val sweepColor = if (details.effectiveSweep < details.maxSweep) HudText.RED else HudText.GREEN
            addAll(HudText.value("Sweep", sweep, sweepColor).lines)
            details.logs?.let { addAll(HudText.value("Logs", it, HudText.GREEN).lines) }
            details.throwPenalty?.let { addAll(HudText.value("Axe throw", "$it%", HudText.RED).lines) }
            details.stylePenalty?.let { addAll(HudText.value("Wrong style", "$it%", HudText.RED).lines) }
            details.correctStyle?.let { addAll(HudText.value("Use", it, HudText.YELLOW).lines) }
        })
    }

    private fun formatSweep(value: Double): String = if (value % 1.0 == 0.0) value.toInt().toString() else "%.1f".format(java.util.Locale.ROOT, value)

    private fun tickReminders(client: Minecraft) {
        if (!GsmMod.skyBlock.inSkyBlock) return
        if (honeyhive.due(nowMs()) && honeyhiveReminder.value) {
            PopupManager.banner("honeyhives ready", "torrhus canyon", sound = SoundEvents.NOTE_BLOCK_PLING.value(), tag = "foraging_honeyhive")
        }
        if (++reminderTicks % HOTF_SCAN_TICKS != 0) return
        val screen = client.gui.screen() as? AbstractContainerScreen<*> ?: return
        if (screen.title.string != HotfLogic.MENU_TITLE) return
        val items = screen.chestSlots().filter { it.hasItem() }.map { SkyBlockItemUtil.metadata(it.item) }
        hotfReminder.observeMenu(items.mapNotNull { HotfLogic.perk(it.displayName, it.lore) })
        items.firstNotNullOfOrNull { item -> item.lore.firstNotNullOfOrNull(HotfLogic::whispers) }?.let(::observeWhispers)
    }

    private fun onReminderChat(line: String) {
        if (!GsmMod.skyBlock.inSkyBlock || GsmMod.skyBlock.island != SkyBlockIsland.TORRHUS_CANYON) return
        val event = honeyhive.observe(line, nowMs(), (honeyhiveCooldown.value * 60_000).toLong())
        if (event == HoneyhiveTimer.Event.REFILLED && queenBeeAlert.value) {
            PopupManager.banner("honeyhive refilled", "queen bee", tag = "foraging_queen_bee")
        }
    }

    private fun observeWhispers(whispers: Long) {
        val perk = hotfReminder.observeWhispers(whispers) ?: return
        if (!hotfReminderToggle.value) return
        PopupManager.banner("hotf perk ready", "${perk.name} costs ${formatCoins((perk.cost ?: 0).toDouble())} whispers", sound = SoundEvents.PLAYER_LEVELUP, tag = "foraging_hotf")
    }

    private fun renderHotf(event: ContainerRenderEvent) {
        if (!GsmMod.skyBlock.inSkyBlock || (!hotfLevels.value && !hotfHighlight.value) || event.screen.title.string != HotfLogic.MENU_TITLE) return
        for (slot in event.screen.chestSlots()) {
            if (!slot.isActive || !slot.hasItem()) continue
            val item = SkyBlockItemUtil.metadata(slot.item)
            val perk = HotfLogic.perk(item.displayName, item.lore) ?: continue
            if (hotfHighlight.value && perk.affordable) event.highlightSlot(slot, ColorUtil.rgb(HudText.GREEN))
            if (hotfLevels.value) {
                drawFittedSlotBadge(event.graphics, slotScreenX(event.screen, slot), slotScreenY(event.screen, slot), perk.level.toString(),
                    if (perk.cost == null) HOTF_MAXED else HudText.WHITE, topLeft = false)
            }
        }
    }

    private fun tunerScreenOrNull(client: Minecraft): AbstractContainerScreen<*>? {
        if (!tunerSolver.value || !GsmMod.skyBlock.inSkyBlock || GsmMod.skyBlock.island != SkyBlockIsland.GALATEA) return null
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

    private fun BlockCoord.toBlockPos() = BlockPos(x, y, z)

    private const val FOREST_TEMPLE = "Forest Temple"
    private const val TUNER_TITLE = "Tune Frequency"
    private const val TREE_SCAN_INTERVAL = 4
    private const val TREE_SCAN_RANGE = 24.0
    private const val DESERT_SOLVE_INTERVAL = 100
    private const val ARROW_WIDTH = 5f
    private const val ARROW_HEAD = 0.35
    private const val HOTF_SCAN_TICKS = 10
    private const val HOTF_MAXED = 0xFFFFAA00.toInt()
}
