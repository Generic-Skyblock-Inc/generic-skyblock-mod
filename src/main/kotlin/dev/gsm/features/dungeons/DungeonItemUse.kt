package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import net.fabricmc.fabric.api.event.player.UseBlockCallback
import net.fabricmc.fabric.api.event.player.UseItemCallback
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult

internal object DungeonItemUse {
    fun heldId(player: LocalPlayer): String? = SkyBlockItemUtil.metadata(player.mainHandItem).id

    fun mage(player: LocalPlayer): DungeonUtilityLogic.Mage? {
        if (GsmMod.skyBlock.island != SkyBlockIsland.CATACOMBS) return null
        return DungeonUtilityLogic.mageInParty(player.gameProfile.name, GsmMod.skyBlock.tabLines)
    }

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
