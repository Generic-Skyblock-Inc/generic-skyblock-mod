package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.event.BlockInteractEvent
import dev.gsm.core.event.EntityInteractEvent
import dev.gsm.core.event.ItemUseEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.util.ClientFeedback
import dev.gsm.util.nowMs
import dev.gsm.util.stripFormatting
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.player.Player

@GsmFeature
internal object PetItemLock : Feature(
    "pet_item_lock", "Pet Item Warning", "shows a warning when using a pet item", Category.GENERAL,
) {
    private var lastFeedbackAt: Long? = null

    init {
        listen<BlockInteractEvent>(GsmMod.events) { event -> warnOnUse(event.player, event.hand) }
        listen<EntityInteractEvent>(GsmMod.events) { event -> warnOnUse(event.player, event.hand) }
        listen<ItemUseEvent>(GsmMod.events) { event -> warnOnUse(event.player, event.hand) }
    }

    private fun warnOnUse(player: Player, hand: InteractionHand) {
        if (!GsmMod.skyBlock.inSkyBlock || player.isShiftKeyDown) return
        val metadata = SkyBlockItemUtil.metadata(player.getItemInHand(hand))
        if (!PetItemLockLogic.isPetItem(metadata.id, metadata.lore)) return
        val now = nowMs()
        if (lastFeedbackAt.let { it == null || now - it >= FEEDBACK_INTERVAL_MS }) {
            lastFeedbackAt = now
            ClientFeedback.sendActionbar("using a pet item")
            ClientFeedback.playSound(SoundEvents.NOTE_BLOCK_BASS.value(), volume = 0.35f, pitch = 0.9f)
        }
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
