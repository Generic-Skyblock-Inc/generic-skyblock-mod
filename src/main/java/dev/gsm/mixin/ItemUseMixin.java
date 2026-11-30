package dev.gsm.mixin;

import dev.gsm.core.event.InteractionHooks;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(MultiPlayerGameMode.class)
abstract class ItemUseMixin {
    @Inject(
        method = "useItem(Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/InteractionHand;)Lnet/minecraft/world/InteractionResult;",
        at = @At("HEAD"),
        cancellable = true
    )
    private void gsm$onItemUse(Player player, InteractionHand hand, CallbackInfoReturnable<InteractionResult> callback) {
        if (InteractionHooks.cancelItemUse(player, hand)) callback.setReturnValue(InteractionResult.FAIL);
    }
}
