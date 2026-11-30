package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.event.BlockInteractEvent
import dev.gsm.core.event.EntityInteractEvent
import dev.gsm.core.event.ItemUseEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.util.ClientFeedback
import dev.gsm.util.nowMs
import dev.gsm.util.stripFormatting
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.player.Player

internal object PetItemLock : Feature(
    "pet_item_lock", "Pet Item Lock", "sneak to use pet items so you dont swap one onto a pet by accident", Category.GENERAL,
) {
    private var lastFeedbackAt: Long? = null

    init {
        listen<BlockInteractEvent>(GsmMod.events) { event -> if (blocks(event.player, event.hand)) event.cancel() }
        listen<EntityInteractEvent>(GsmMod.events) { event -> if (blocks(event.player, event.hand)) event.cancel() }
        listen<ItemUseEvent>(GsmMod.events) { event -> if (blocks(event.player, event.hand)) event.cancel() }
    }

    private fun blocks(player: Player, hand: InteractionHand): Boolean {
        if (!GsmMod.skyBlock.inSkyBlock || player.isShiftKeyDown) return false
        val metadata = SkyBlockItemUtil.metadata(player.getItemInHand(hand))
        if (!PetItemLockLogic.isPetItem(metadata.id, metadata.lore)) return false
        val now = nowMs()
        if (lastFeedbackAt.let { it == null || now - it >= FEEDBACK_INTERVAL_MS }) {
            lastFeedbackAt = now
            ClientFeedback.sendActionbar("pet item locked, sneak to use it")
            ClientFeedback.playSound(SoundEvents.NOTE_BLOCK_BASS.value(), volume = 0.35f, pitch = 0.9f)
        }
        return true
    }

    private const val FEEDBACK_INTERVAL_MS = 1_000L
}

internal object PetItemLockLogic {
    fun isPetItem(id: String?, lore: List<String>): Boolean {
        if (id.isNullOrEmpty()) return false
        if ("PET_ITEM" in id && !id.endsWith("_DROP")) return true
        if (id.endsWith("CARROT_CANDY") || id.startsWith("PET_SKIN_")) return true
        return lore.any { "PET ITEM" in stripFormatting(it) }
    }
}
