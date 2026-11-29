package dev.gsm.features.farming

import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.farming.GreenhouseLogic.CellState
import dev.gsm.features.farming.GreenhouseLogic.Corner
import dev.gsm.features.farming.GreenhouseLogic.Layout
import dev.gsm.features.farming.GreenhouseLogic.Marker
import dev.gsm.features.farming.GreenhouseLogic.MarkerKind
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.util.ARGB
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.phys.AABB
import kotlin.math.floor

internal object Greenhouse : Feature(
    "greenhouse_helper", "Greenhouse Helper", "previews a pasted layout in your greenhouse",
    Category.FARMING, setOf(SkyBlockIsland.GARDEN),
) {
    private val mutationSpots = toggle("mutation_spots", "Show mutation spots", true)

    @Volatile
    private var preview: Preview? = null
    private var layout: Layout? = null
    private var corner: Corner? = null
    private var ticks = 0

    private data class Preview(val corner: Corner, val markers: List<Marker>)

    init {
        group("Layout") {
            action("paste", "Paste layout from clipboard") { paste() }
                .describedAs("skyshards or skymutations link, stand in your greenhouse plot")
            action("rotate_left", "Rotate left") { transform(Layout::rotatedLeft) }
            action("rotate_right", "Rotate right") { transform(Layout::rotatedRight) }
            action("mirror", "Mirror") { transform(Layout::mirrored) }
            action("clear", "Clear layout") { clearLayout() }
        }
        listen<ClientTickEvent>(GsmMod.events) { if (ticks++ % SCAN_TICKS == 0) refresh(it.client) }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> { preview = null }
    }

    override fun onDisable() {
        preview = null
    }

    private fun paste() {
        val client = Minecraft.getInstance()
        val player = client.player
        if (player == null || !GsmMod.skyBlock.inSkyBlock || GsmMod.skyBlock.island != SkyBlockIsland.GARDEN) {
            ClientFeedback.sendClientMessage("Greenhouse: stand in your greenhouse plot to paste a layout")
            return
        }
        val decoded = GreenhouseLogic.decode(client.keyboardHandler.clipboard)
        if (decoded == null) {
            ClientFeedback.sendClientMessage("Greenhouse: clipboard has no valid layout")
            return
        }
        layout = decoded
        corner = GreenhouseLogic.corner(player.x, player.z)
        ClientFeedback.sendClientMessage("Greenhouse: layout loaded")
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
        WorldRenderUtil.drawGizmos(event.context, throughWalls = false) {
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
}
