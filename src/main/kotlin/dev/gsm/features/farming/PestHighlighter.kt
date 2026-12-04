package dev.gsm.features.farming

import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.farming.GardenSuiteLogic.Crop
import dev.gsm.features.farming.PestHighlighterLogic.Highlight
import dev.gsm.features.farming.PestHighlighterLogic.Pest
import dev.gsm.features.farming.PestHighlighterLogic.StereoMark
import dev.gsm.features.farming.PestHighlighterLogic.VinylItem
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.chestSlots
import dev.gsm.util.highlightSlot
import dev.gsm.util.interpolatedBox
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.core.component.DataComponents
import net.minecraft.util.ARGB
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.item.ItemStack

@GsmFeature
internal object PestHighlighter : Feature(
    "pest_highlighter", "Pest Highlighter", "outlines garden pests",
    Category.FARMING, setOf(SkyBlockIsland.GARDEN),
) {
    private val pestColor = color("pest_color", "Pest Color", 0xB62F00)
    private val contest = toggle("contest", "Contest Crop Color", true).describedAs("green for pests of the jacob crop")
    private val vinyl = toggle("vinyl", "Vinyl Color", true).describedAs("aqua for pests your vinyl attracts")
    private val stereoHelper = toggle("stereo_helper", "Stereo Harmony Helper", true)
        .describedAs("marks vinyls for the jacob crop")

    private data class Tracked(val stand: ArmorStand, val pest: Pest)
    private data class StereoCache(val screen: AbstractContainerScreen<*>, val stateId: Int, val crop: Crop?, val marks: Map<Int, StereoMark>)

    @Volatile
    private var tracked = emptyList<Tracked>()
    @Volatile
    private var colors = emptyMap<Pest, Int>()
    private var playingVinyl: String? = null
    private var contestCrop: Crop? = null
    private var stereo: StereoCache? = null
    private var ticks = 0

    init {
        listen<ClientTickEvent>(GsmMod.events) { tick(it.client) }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        listen<ContainerRenderEvent>(GsmMod.events, handler = ::renderStereo)
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (screen is AbstractContainerScreen<*> && screen.title.string == PestHighlighterLogic.STEREO_TITLE) {
                ScreenEvents.remove(screen).register { captureVinyl(screen) }
            }
        }
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { playingVinyl = null }
    }

    override fun onDisable() = clear()

    private fun tick(client: Minecraft) {
        if (ticks++ % SCAN_TICKS != 0) return
        val level = client.level ?: return
        contestCrop = GardenSuiteLogic.jacobContest(GsmMod.skyBlock.scoreboardLines)?.crop
        val activeContest = contestCrop.takeIf { contest.value }
        val vinylCrop = PestHighlighterLogic.vinylCrop(playingVinyl).takeIf { vinyl.value }
        val stands = level.entitiesForRendering().filterIsInstance<ArmorStand>()
        val nametags = stands.mapNotNull { stand ->
            stand.customName?.string?.let(PestHighlighterLogic::pestFromNametag)?.let { Tracked(stand, it) }
        }
        val found = stands.mapNotNull { stand ->
            val head = stand.getItemBySlot(EquipmentSlot.HEAD)
            if (head.isEmpty) return@mapNotNull null
            val pest = pestFromHead(head) ?: nearestNametag(stand, nametags) ?: return@mapNotNull null
            Tracked(stand, pest)
        }
        tracked = found
        colors = found.map { it.pest }.distinct().associateWith { pest ->
            when (PestHighlighterLogic.highlight(pest, activeContest, vinylCrop)) {
                Highlight.CONTEST -> CONTEST_COLOR
                Highlight.VINYL -> VINYL_COLOR
                Highlight.PEST -> pestColor.value
            }
        }
    }

    private fun pestFromHead(head: ItemStack): Pest? {
        val profile = head.get(DataComponents.PROFILE)?.partialProfile() ?: return null
        return profile.properties().get("textures").firstNotNullOfOrNull { PestHighlighterLogic.pestFromTexture(it.value()) }
    }

    private fun nearestNametag(stand: ArmorStand, nametags: List<Tracked>): Pest? =
        nametags.minByOrNull { it.stand.distanceToSqr(stand) }
            ?.takeIf { it.stand.distanceToSqr(stand) <= NAMETAG_RANGE * NAMETAG_RANGE }
            ?.pest

    private fun render(event: WorldRenderEvent) {
        val current = tracked
        if (current.isEmpty()) return
        val palette = colors
        WorldRenderUtil.drawGizmos(event.context) {
            for ((stand, pest) in current) {
                if (stand.isRemoved) continue
                val color = ARGB.opaque(palette[pest] ?: pestColor.value)
                val box = stand.interpolatedBox(event.tickDelta, BOX_INFLATE)
                WorldRenderUtil.emitBox(this, box, color, ColorUtil.withAlpha(color, 0x30))
            }
        }
    }

    private fun renderStereo(event: ContainerRenderEvent) {
        if (!stereoHelper.value || event.screen.title.string != PestHighlighterLogic.STEREO_TITLE) return
        val slots = event.screen.chestSlots()
        val stateId = event.screen.menu.stateId
        val crop = contestCrop
        val cache = stereo?.takeIf { it.screen === event.screen && it.stateId == stateId && it.crop == crop }
            ?: StereoCache(event.screen, stateId, crop, buildMap {
                for ((index, slot) in slots.withIndex()) {
                    if (slot.item.isEmpty) continue
                    PestHighlighterLogic.stereoMark(SkyBlockItemUtil.metadata(slot.item).lore, crop)?.let { put(index, it) }
                }
            }).also { stereo = it }
        for ((index, mark) in cache.marks) {
            val slot = slots.getOrNull(index) ?: continue
            event.highlightSlot(slot, if (mark == StereoMark.CONTEST_VINYL_PLAYING) PLAYING_COLOR else CONTEST_COLOR)
        }
    }

    private fun captureVinyl(screen: AbstractContainerScreen<*>) {
        if (!enabled || GsmMod.skyBlock.island != SkyBlockIsland.GARDEN) return
        val items = screen.chestSlots().filterNot { it.item.isEmpty }.map {
            val metadata = SkyBlockItemUtil.metadata(it.item)
            VinylItem(metadata.id, metadata.lore)
        }
        playingVinyl = PestHighlighterLogic.playingVinyl(items)
        stereo = null
    }

    private fun clear() {
        tracked = emptyList()
        colors = emptyMap()
        contestCrop = null
        stereo = null
        ticks = 0
    }

    private const val SCAN_TICKS = 10
    private const val BOX_INFLATE = 0.25
    private const val NAMETAG_RANGE = 3.0
    private const val CONTEST_COLOR = 0x55FF55
    private const val VINYL_COLOR = 0x00AAAA
    private const val PLAYING_COLOR = 0xFFFF55
}
