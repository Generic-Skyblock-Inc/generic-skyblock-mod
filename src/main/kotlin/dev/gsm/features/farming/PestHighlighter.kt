package dev.gsm.features.farming

import dev.gsm.GsmMod
import dev.gsm.core.config.Setting
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.WorldRenderEvent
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
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.core.component.DataComponents
import net.minecraft.util.ARGB
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.item.ItemStack

internal class PestHighlighter(
    private val highlightPests: Setting<Boolean>,
    private val pestColor: Setting<Int>,
    private val contestColor: Setting<Boolean>,
    private val vinylColor: Setting<Boolean>,
) {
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

    fun tick(client: Minecraft) {
        if (ticks++ % SCAN_TICKS != 0) return
        val level = client.level ?: return
        contestCrop = GardenSuiteLogic.jacobContest(GsmMod.skyBlock.scoreboardLines)?.crop
        if (!highlightPests.value) {
            tracked = emptyList()
            colors = emptyMap()
            return
        }
        val activeContest = contestCrop.takeIf { contestColor.value }
        val vinylCrop = PestHighlighterLogic.vinylCrop(playingVinyl).takeIf { vinylColor.value }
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

    fun render(event: WorldRenderEvent) {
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

    fun renderStereo(event: ContainerRenderEvent) {
        if (event.screen.title.string != PestHighlighterLogic.STEREO_TITLE) return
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

    fun captureVinyl(screen: AbstractContainerScreen<*>) {
        val items = screen.chestSlots().filterNot { it.item.isEmpty }.map {
            val metadata = SkyBlockItemUtil.metadata(it.item)
            VinylItem(metadata.id, metadata.lore)
        }
        playingVinyl = PestHighlighterLogic.playingVinyl(items)
        stereo = null
    }

    fun forgetVinyl() {
        playingVinyl = null
    }

    fun clear() {
        tracked = emptyList()
        colors = emptyMap()
        contestCrop = null
        stereo = null
        ticks = 0
    }

    private fun pestFromHead(head: ItemStack): Pest? {
        val profile = head.get(DataComponents.PROFILE)?.partialProfile() ?: return null
        return profile.properties().get("textures").firstNotNullOfOrNull { PestHighlighterLogic.pestFromTexture(it.value()) }
    }

    private fun nearestNametag(stand: ArmorStand, nametags: List<Tracked>): Pest? =
        nametags.minByOrNull { it.stand.distanceToSqr(stand) }
            ?.takeIf { it.stand.distanceToSqr(stand) <= NAMETAG_RANGE * NAMETAG_RANGE }
            ?.pest

    private companion object {
        const val SCAN_TICKS = 10
        const val BOX_INFLATE = 0.25
        const val NAMETAG_RANGE = 3.0
        const val CONTEST_COLOR = 0x55FF55
        const val VINYL_COLOR = 0x00AAAA
        const val PLAYING_COLOR = 0xFFFF55
    }
}
