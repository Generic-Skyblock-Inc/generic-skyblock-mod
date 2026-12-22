package dev.gsm.features.farming

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.ParticleSpawnCheck
import dev.gsm.core.event.SoundEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.farming.GreenhouseExtrasLogic.Cell
import dev.gsm.features.farming.GreenhouseExtrasLogic.DnaColor
import dev.gsm.features.farming.GreenhouseExtrasLogic.PhantomleafEvent
import dev.gsm.features.farming.GreenhouseExtrasLogic.Swap
import dev.gsm.features.farming.GreenhouseLogic.CellState
import dev.gsm.features.farming.GreenhouseLogic.Corner
import dev.gsm.features.farming.GreenhouseLogic.Layout
import dev.gsm.features.farming.GreenhouseLogic.Marker
import dev.gsm.features.farming.GreenhouseLogic.MarkerKind
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.chestSlots
import dev.gsm.util.highlightSlot
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.chat.Style
import net.minecraft.sounds.SoundEvents
import net.minecraft.util.ARGB
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.item.ItemStack
import net.minecraft.world.phys.AABB
import java.util.Optional
import kotlin.math.abs
import kotlin.math.floor

@GsmFeature
internal object Greenhouse : Feature(
    "greenhouse_helper", "Greenhouse", "layout preview, water levels and greenhouse solvers",
    Category.FARMING, setOf(SkyBlockIsland.GARDEN),
) {
    private val mutationSpots = toggle("mutation_spots", "Mutation Spots", true)
    private val growthReminder = group("Growth Stage") {
        toggle("growth_reminder", "Growth Reminder", true).describedAs("open crop diagnostics to sync the timer")
    }
    private val growthHud = group("Growth Stage") {
        hud(
            "growth_stage", "Growth Stage Timer", HudBounds(x = 0f, y = 28f, anchor = HudAnchor.TOP_CENTER),
            listOf("Next growth stage: 1h 12m"), toggle = growthReminder,
        )
    }
    private val phantomleafSolver = group("Solvers") { toggle("phantomleaf_solver", "Phantomleaf Solver", true) }
    private val dnaSolver = group("Solvers") { toggle("dna_solver", "DNA Analyzer Solver", true).describedAs("highlights the next swap") }

    private val waterLabels = group("Watering") { toggle("water_labels", "Water Level Labels") }
    private val hideCanParticles = group("Watering") { toggle("hide_watering_particles", "Hide Watering Can Particles") }
    private val watering = GreenhouseWatering()

    @Volatile
    private var preview: Preview? = null
    private var layout: Layout? = null
    private var corner: Corner? = null
    private var ticks = 0

    private data class Preview(val corner: Corner, val markers: List<Marker>)
    private data class DnaHint(val screen: AbstractContainerScreen<*>, val stateId: Int, val swap: Swap?)

    private var phantomSearching = false
    private var phantomLastX: Double? = null
    private var phantomLastZ: Double? = null

    @Volatile
    private var phantomCells = emptySet<Cell>()
    private var dnaHint: DnaHint? = null
    private var notifiedGrowthAt: Long? = null

    init {
        group("Layout") {
            action("paste", "Paste Layout") { paste() }
                .describedAs("paste a skyshards or skymutations link")
            action("rotate_left", "Rotate Left") { transform(Layout::rotatedLeft) }
            action("rotate_right", "Rotate Right") { transform(Layout::rotatedRight) }
            action("mirror", "Mirror") { transform(Layout::mirrored) }
            action("clear", "Clear Layout") { clearLayout() }
        }
        listen<ClientTickEvent>(GsmMod.events) { event ->
            if (!phantomleafSolver.value && (phantomSearching || phantomCells.isNotEmpty())) resetPhantomleaf()
            watering.tick(event.client, waterLabels.value)
            if (ticks++ % SCAN_TICKS != 0) return@listen
            refresh(event.client)
            readDiagnostics(event.client)
            checkGrowth()
        }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        listen<WorldRenderEvent>(GsmMod.events, handler = ::renderPhantomleaf)
        listen<WorldRenderEvent>(GsmMod.events, handler = watering::render)
        listen<ParticleSpawnCheck>(GsmMod.events) { event ->
            if (hideCanParticles.value && watering.isCanParticle(event.particle)) event.cancel()
        }
        listen<ContainerRenderEvent>(GsmMod.events, handler = ::renderDna)
        listen<SoundEvent>(GsmMod.events, handler = ::onSound)
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar) return@listen
            GardenProfileStore.observeChat(event.plain)
            when (GreenhouseExtrasLogic.phantomleafEvent(event.plain)) {
                PhantomleafEvent.START -> if (phantomleafSolver.value) {
                    resetPhantomleaf()
                    phantomSearching = true
                }
                PhantomleafEvent.END -> resetPhantomleaf()
                null -> Unit
            }
        }
        listen<TabListUpdateEvent>(GsmMod.events) { GardenProfileStore.observeTab(it.lines) }
        GsmMod.events.subscribe<WorldChangeEvent> {
            preview = null
            resetPhantomleaf()
            dnaHint = null
            watering.clear()
            GardenProfileStore.worldChanged()
        }
        HudManager.registerLineHud(this, growthHud, preview = { listOf(growthLine(GROWTH_PREVIEW_MS)) }, lines = ::growthLines)
    }

    private fun growthLines(): List<HudLine> {
        if (!growthReminder.value) return emptyList()
        val at = GardenProfileStore.current()?.greenhouseNextStageAt ?: return emptyList()
        return listOf(growthLine(at - System.currentTimeMillis()))
    }

    private fun growthLine(left: Long): HudLine =
        if (left <= 0) HudText.line(GROWTH_LABEL, "ready", HudText.GOOD)
        else HudText.line(GROWTH_LABEL, FarmingStatsLogic.span(left), HudText.AQUA)

    override fun onEnable() {
        if (!GsmMod.skyBlock.inSkyBlock || GsmMod.skyBlock.island !in islands) return
        GardenProfileStore.observeTab(GsmMod.skyBlock.tabLines)
    }

    override fun onDisable() {
        preview = null
        resetPhantomleaf()
        dnaHint = null
        watering.clear()
    }

    private fun readDiagnostics(client: Minecraft) {
        if (!growthReminder.value) return
        val screen = client.gui.screen() as? AbstractContainerScreen<*> ?: return
        if (screen.title.string != GreenhouseExtrasLogic.DIAGNOSTICS_TITLE) return
        val item = screen.chestSlots().getOrNull(GreenhouseExtrasLogic.GROWTH_SLOT)?.item ?: return
        val left = GreenhouseExtrasLogic.nextStageMillis(SkyBlockItemUtil.metadata(item).lore) ?: return
        val at = System.currentTimeMillis() + left
        val known = GardenProfileStore.current()?.greenhouseNextStageAt
        if (known != null && abs(known - at) < GROWTH_SYNC_TOLERANCE_MS) return
        GardenProfileStore.update { it.copy(greenhouseNextStageAt = at) }
    }

    private fun checkGrowth() {
        if (!growthReminder.value) return
        val at = GardenProfileStore.current()?.greenhouseNextStageAt ?: return
        val elapsed = System.currentTimeMillis() - at
        if (at == notifiedGrowthAt || elapsed < 0) return
        notifiedGrowthAt = at
        if (elapsed > GROWTH_STALE_MS) return
        PopupManager.toast("Greenhouse", "growth stage ready", sound = SoundEvents.NOTE_BLOCK_PLING.value())
    }

    private fun onSound(event: SoundEvent) {
        if (!phantomleafSolver.value || !phantomSearching) return
        if (!GreenhouseExtrasLogic.isPhantomleafPing(event.sound.identifier.path, event.sound.pitch)) return
        val player = Minecraft.getInstance().player ?: return
        val stillX = phantomLastX
        val stillZ = phantomLastZ
        phantomLastX = player.x
        phantomLastZ = player.z
        if (stillX == null || stillZ == null || stillX != player.x || stillZ != player.z) return
        val radius = GreenhouseExtrasLogic.phantomDistance(event.sound.volume)
        val found = GreenhouseExtrasLogic.phantomCandidates(player.x, player.z, radius)
        phantomCells = GreenhouseExtrasLogic.narrow(phantomCells, found)
    }

    private fun renderPhantomleaf(event: WorldRenderEvent) {
        if (!phantomleafSolver.value) return
        val cells = phantomCells
        if (cells.isEmpty()) return
        val color = if (cells.size == 1) SPOT else PHANTOM_MANY
        WorldRenderUtil.drawGizmos(event.context) {
            for (cell in cells) {
                WorldRenderUtil.emitBlockBox(
                    this, cell.x, GreenhouseExtrasLogic.PHANTOMLEAF_Y, cell.z, ARGB.opaque(color), ColorUtil.withAlpha(color, 0x40),
                )
            }
        }
    }

    private fun resetPhantomleaf() {
        phantomSearching = false
        phantomLastX = null
        phantomLastZ = null
        phantomCells = emptySet()
    }

    private fun renderDna(event: ContainerRenderEvent) {
        if (!dnaSolver.value || !GreenhouseExtrasLogic.isDnaMenu(event.screen.title.string)) return
        val slots = event.screen.chestSlots()
        val stateId = event.screen.menu.stateId
        val hint = dnaHint?.takeIf { it.screen === event.screen && it.stateId == stateId }
            ?: DnaHint(event.screen, stateId, solveDna(slots.map { it.item })).also { dnaHint = it }
        val swap = hint.swap ?: return
        for (row in listOf(swap.first, swap.second)) {
            slots.getOrNull(GreenhouseExtrasLogic.dnaSlot(swap.column, row))?.let { event.highlightSlot(it, SPOT) }
        }
    }

    private fun solveDna(items: List<ItemStack>): Swap? {
        val board = (0 until GreenhouseExtrasLogic.DNA_COLUMNS).map { column ->
            (0 until GreenhouseExtrasLogic.DNA_ROWS).map { row ->
                val stack = items.getOrNull(GreenhouseExtrasLogic.dnaSlot(column, row)) ?: return null
                dnaColor(stack) ?: return null
            }
        }
        val allowEnds = GardenRepo.data?.dnaSolverAllowsEnds ?: false
        return GreenhouseExtrasLogic.solveDna(board, allowEnds)?.firstOrNull()
    }

    private fun dnaColor(stack: ItemStack): DnaColor? {
        if (stack.isEmpty || !stack.hoverName.string.trim().startsWith("DNA")) return null
        val style = stack.hoverName.visit({ style, text ->
            if (text.isBlank()) Optional.empty() else Optional.of(style)
        }, Style.EMPTY).orElse(null) ?: return null
        return DnaColor.of(style.color?.value)
    }

    private fun paste() {
        val client = Minecraft.getInstance()
        val player = client.player
        if (player == null || !GsmMod.skyBlock.inSkyBlock || GsmMod.skyBlock.island != SkyBlockIsland.GARDEN) {
            ClientFeedback.sendClientMessage("greenhouse: stand in your greenhouse plot to paste a layout")
            return
        }
        val decoded = GreenhouseLogic.decode(client.keyboardHandler.clipboard)
        if (decoded == null) {
            ClientFeedback.sendClientError("greenhouse: clipboard has no valid layout")
            return
        }
        layout = decoded
        corner = GreenhouseLogic.corner(player.x, player.z)
        ClientFeedback.sendClientMessage("greenhouse: layout loaded")
        refresh(client)
    }

    private fun transform(change: (Layout) -> Layout) {
        val current = layout ?: return
        layout = change(current)
        refresh(Minecraft.getInstance())
    }

    private fun clearLayout() {
        layout = null
        corner = null
        preview = null
    }

    private fun refresh(client: Minecraft) {
        val target = layout
        val anchor = corner
        val player = client.player
        val level = client.level
        if (!enabled || target == null || anchor == null || player == null || level == null ||
            !GreenhouseLogic.inPlot(anchor, player.x, player.z)
        ) {
            preview = null
            return
        }
        val states = scan(level, anchor)
        preview = Preview(anchor, GreenhouseLogic.markers(target, { x, z -> states[x * SIZE + z] }, mutationSpots.value))
    }

    private fun scan(level: ClientLevel, anchor: Corner): List<CellState> {
        val area = AABB(
            anchor.x.toDouble(), anchor.y.toDouble(), anchor.z.toDouble(),
            (anchor.x + SIZE).toDouble(), (anchor.y + COLUMN_HEIGHT).toDouble(), (anchor.z + SIZE).toDouble(),
        )
        val heads = HashMap<Int, CellState>()
        for (stand in level.getEntitiesOfClass(ArmorStand::class.java, area)) {
            val head = stand.getItemBySlot(EquipmentSlot.HEAD)
            if (head.isEmpty) continue
            val x = floor(stand.x).toInt() - anchor.x
            val z = floor(stand.z).toInt() - anchor.z
            if (x !in 0 until SIZE || z !in 0 until SIZE) continue
            val state = GreenhouseLogic.headState(head.hoverName.string)
            val cell = x * SIZE + z
            if (heads[cell] !is CellState.Planted) heads[cell] = state
        }
        return List(SIZE * SIZE) { cell ->
            heads[cell] ?: run {
                val pos = BlockPos(anchor.x + cell / SIZE, anchor.y + 1, anchor.z + cell % SIZE)
                GreenhouseLogic.blockState(BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).block).path)
            }
        }
    }

    private fun render(event: WorldRenderEvent) {
        val current = preview ?: return
        if (current.markers.isEmpty()) return
        val camera = WorldRenderUtil.cameraPos(event.context)
        WorldRenderUtil.drawGizmos(event.context) {
            for (marker in current.markers) {
                val x = current.corner.x + marker.x
                val y = current.corner.y + 1
                val z = current.corner.z + marker.z
                when (marker.kind) {
                    MarkerKind.PLACE -> {
                        WorldRenderUtil.emitBlockBox(this, x, y, z, ARGB.opaque(PLACE), ColorUtil.withAlpha(PLACE, 0x30))
                        WorldRenderUtil.emitDistanceText(
                            this, camera, x + 0.5, y + 1.3, z + 0.5, marker.crop?.name.orEmpty(), ARGB.opaque(PLACE),
                            maxDistanceSq = LABEL_DISTANCE_SQ,
                        )
                    }
                    MarkerKind.WRONG, MarkerKind.MUTATION_BLOCKED ->
                        WorldRenderUtil.emitBlockBox(this, x, y, z, ARGB.opaque(WRONG), ColorUtil.withAlpha(WRONG, 0x40))
                    MarkerKind.MUTATION_SPOT -> WorldRenderUtil.emitBox(
                        this, AABB(x.toDouble(), y - 0.05, z.toDouble(), x + 1.0, y + 0.1, z + 1.0), ARGB.opaque(SPOT),
                    )
                }
            }
        }
    }

    private const val SIZE = GreenhouseLogic.SIZE
    private const val COLUMN_HEIGHT = 6
    private const val SCAN_TICKS = 20
    private const val LABEL_DISTANCE_SQ = 24.0 * 24.0
    private const val PLACE = 0x55FFFF
    private const val WRONG = 0xFF5555
    private const val SPOT = 0x55FF55
    private const val PHANTOM_MANY = 0xFFFF55
    private const val GROWTH_SYNC_TOLERANCE_MS = 5_000L
    private const val GROWTH_STALE_MS = 60 * 60_000L
    private const val GROWTH_PREVIEW_MS = 72 * 60_000L
    private const val GROWTH_LABEL = "Next growth stage"
}
