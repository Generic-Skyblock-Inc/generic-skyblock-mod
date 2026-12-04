package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.SoundEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import net.minecraft.client.Minecraft
import net.minecraft.core.BlockPos
import net.minecraft.sounds.SoundEvents
import net.minecraft.util.ARGB

@GsmFeature
internal object TacticalInsertion : Feature(
    "tactical_insertion", "Tactical Insertion", "teleport back timer and start block", Category.DUNGEONS,
    islands = emptySet(), defaultEnabled = true,
) {
    private val teleportTimer = toggle("tac_timer", "Teleport Back Timer", true)
    private val startBox = toggle("tac_start_box", "Mark Start Block")
    private val startBoxColor = color("tac_box_color", "Start Block Color", 0xFF55FFFF.toInt())

    private const val ITEM_ID = "TACTICAL_INSERTION"
    private const val SOUND_RANGE_SQ = 9.0
    private const val FILL_ALPHA = 0x40

    private val tracker = DungeonUtilityLogic.TacticalInsertionTracker()
    private var tick = 0L
    private var startBlock: BlockPos? = null

    init {
        listen<ClientTickEvent>(GsmMod.events, handler = ::onTick)
        listen<SoundEvent>(GsmMod.events, handler = ::onSound)
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        DungeonItemUse.onMainHandUse(::active) { player ->
            if (DungeonItemUse.heldId(player) == ITEM_ID && tracksUses()) tracker.used(tick)
        }
    }

    fun hudRemainingTicks(): Long? = if (enabled && teleportTimer.value) tracker.remaining(tick) else null

    override fun onDisable() = clear()

    private fun active() = enabled && GsmMod.skyBlock.inSkyBlock

    private fun tracksUses() = teleportTimer.value || startBox.value

    private fun onTick(event: ClientTickEvent) {
        if (!active() || event.client.player == null || event.client.level == null) {
            clear()
            return
        }
        tick++
    }

    private fun onSound(event: SoundEvent) {
        if (!active() || !tracksUses()) return
        val player = Minecraft.getInstance().player ?: return
        val sound = event.sound
        if (sound.identifier != SoundEvents.FLINTANDSTEEL_USE.location()) return
        if (player.distanceToSqr(sound.x, sound.y, sound.z) > SOUND_RANGE_SQ) return
        if (tracker.soundPlayed(tick, sound.pitch)) startBlock = player.blockPosition()
    }

    private fun render(event: WorldRenderEvent) {
        if (!active()) return
        val block = startBlock?.takeIf { startBox.value && tracker.remaining(tick) != null } ?: return
        WorldRenderUtil.drawGizmos(event.context) {
            val color = ARGB.opaque(startBoxColor.value)
            WorldRenderUtil.emitBlockBox(this, block.x, block.y, block.z, color, ColorUtil.withAlpha(color, FILL_ALPHA))
        }
    }

    private fun clear() {
        tick = 0
        tracker.clear()
        startBlock = null
    }
}
