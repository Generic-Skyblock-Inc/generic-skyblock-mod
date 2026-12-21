package dev.gsm.features.farming

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.farming.CropStartLogic.Mode
import dev.gsm.features.farming.GardenSuiteLogic.Crop
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ColorUtil
import dev.gsm.util.GizmoDepth
import dev.gsm.util.InputUtil
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.gizmos.GizmoPrimitives
import net.minecraft.world.entity.player.Player
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3

@GsmFeature
internal object CropStartLocation : Feature(
    "crop_start_location", "Crop Start Location", "marks where you started each crop", Category.FARMING,
    setOf(SkyBlockIsland.GARDEN),
) {
    private val mode = dropdown("mode", "Show", Mode.entries.map { it.label }, Mode.BOTH.label)
    private val setKey = keybind("set_key", "Set Start Here")
    private val startColor = color("start_color", "Start Color", 0xFFFFFFFF.toInt(), { mode.value != Mode.LAST_FARMED.label })
    private val lastFarmedColor = color("last_farmed_color", "Last Farmed Color", 0xFFFF55FF.toInt(), { mode.value != Mode.START.label })

    private val speeds = FarmingStatsLogic.CropSpeeds()
    private val lastFarmed = LastFarmedSpots(REVEAL_DISTANCE)
    private var heldCrop: Crop? = null
    private var ticks = 0

    init {
        listen<TabListUpdateEvent>(GsmMod.events) { GardenProfileStore.observeTab(it.lines) }
        listen<ChatMessageEvent>(GsmMod.events) { if (!it.actionbar) GardenProfileStore.observeChat(it.plain) }
        GsmMod.events.subscribe<WorldChangeEvent> {
            clear()
            GardenProfileStore.worldChanged()
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        listen<ClientTickEvent>(GsmMod.events) { if (ticks++ % SCAN_TICKS == 0) tick(it.client) }
        listen<KeyPressEvent>(GsmMod.events) { event ->
            if (event.consumed || Minecraft.getInstance().gui.screen() != null || !InputUtil.matchesKey(setKey.value, event.key)) return@listen
            setStartHere()
            event.consume()
        }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        action("clear", "Clear Start Locations") { GardenProfileStore.update { it.copy(cropStartLocations = emptyMap()) } }
    }

    override fun onEnable() {
        if (!GsmMod.skyBlock.inSkyBlock || GsmMod.skyBlock.island !in islands) return
        GardenProfileStore.observeTab(GsmMod.skyBlock.tabLines)
    }

    override fun onDisable() = clear()

    private fun tick(client: Minecraft) {
        val player = client.player ?: return
        val level = client.level ?: return
        val tool = FarmingTool.read(player.mainHandItem, level.overworldClockTime)
        heldCrop = tool.crop
        val gain = speeds.observe(tool, nowMs())
        val crop = tool.crop
        if (crop == null || gain <= 0) return
        val here = player.blockSpot()
        lastFarmed.farmed(crop, here)
        val starts = GardenProfileStore.current()?.cropStartLocations ?: return
        val updated = CropStartLogic.withFirstStart(starts, crop, here) ?: return
        GardenProfileStore.update { it.copy(cropStartLocations = updated) }
        ClientFeedback.sendClientMessage("${crop.displayName.lowercase()} start location set")
    }

    private fun setStartHere() {
        val client = Minecraft.getInstance()
        val player = client.player ?: return
        val level = client.level ?: return
        val crop = FarmingTool.read(player.mainHandItem, level.overworldClockTime).crop
        if (crop == null) {
            ClientFeedback.sendClientMessage("hold a farming tool to set its start location")
            return
        }
        if (GardenProfileStore.current() == null) return
        val here = player.blockSpot()
        GardenProfileStore.update { it.copy(cropStartLocations = it.cropStartLocations + (crop.name to here)) }
        ClientFeedback.sendClientMessage("${crop.displayName.lowercase()} start location set")
    }

    private fun render(event: WorldRenderEvent) {
        val crop = heldCrop ?: return
        val shown = Mode.entries.firstOrNull { it.label == mode.value } ?: Mode.BOTH
        val camera = WorldRenderUtil.cameraPos(event.context)
        val name = crop.displayName.lowercase()
        val start = GardenProfileStore.current()?.cropStartLocations?.get(crop.name)?.takeIf { shown.showsStart }
        val last = if (shown.showsLastFarmed) Minecraft.getInstance().player?.let { lastFarmed.shown(crop, it.x, it.y, it.z) } else null
        if (start == null && last == null) return
        WorldRenderUtil.drawGizmos(event.context, GizmoDepth.THROUGH_WALLS) {
            start?.let { marker(this, camera, it, "$name start", startColor.value) }
            last?.takeIf { it != start }?.let { marker(this, camera, it, "$name last farmed", lastFarmedColor.value) }
        }
    }

    private fun marker(primitives: GizmoPrimitives, camera: Vec3, spot: BlockSpot, label: String, color: Int) {
        val box = AABB(spot.x.toDouble(), spot.y.toDouble(), spot.z.toDouble(), spot.x + 1.0, spot.y + 1.0, spot.z + 1.0)
        WorldRenderUtil.emitBox(primitives, box, color, ColorUtil.withAlpha(color, FILL_ALPHA))
        WorldRenderUtil.emitDistanceText(primitives, camera, spot.x + 0.5, spot.y + 1.5, spot.z + 0.5, label, color)
    }

    private fun Player.blockSpot(): BlockSpot = blockPosition().let { BlockSpot(it.x, it.y, it.z) }

    private fun clear() {
        speeds.reset()
        lastFarmed.clear()
        heldCrop = null
        ticks = 0
    }

    private const val SCAN_TICKS = 5
    private const val REVEAL_DISTANCE = 10.0
    private const val FILL_ALPHA = 0x40
}
