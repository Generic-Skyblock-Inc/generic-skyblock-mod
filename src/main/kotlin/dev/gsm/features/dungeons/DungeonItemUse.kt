package dev.gsm.features.dungeons

import dev.gsm.core.skyblock.SkyBlockItemUtil
import net.fabricmc.fabric.api.event.player.UseBlockCallback
import net.fabricmc.fabric.api.event.player.UseItemCallback
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult

internal object DungeonItemUse {
    fun heldId(player: LocalPlayer): String? = SkyBlockItemUtil.metadata(player.mainHandItem).id

    fun onMainHandUse(active: () -> Boolean, onUse: (LocalPlayer) -> Unit) {
        UseItemCallback.EVENT.register { player, level, hand ->
            if (level is ClientLevel && player is LocalPlayer && hand == InteractionHand.MAIN_HAND && active()) onUse(player)
            InteractionResult.PASS
        }
        UseBlockCallback.EVENT.register { player, level, hand, _ ->
            if (level is ClientLevel && player is LocalPlayer && hand == InteractionHand.MAIN_HAND && active()) onUse(player)
            InteractionResult.PASS
        }
    }
}
