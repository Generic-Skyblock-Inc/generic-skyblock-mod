package dev.gsm.mixin;

import dev.gsm.features.general.ClientTweaks;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(BowItem.class)
abstract class BowItemMixin {
    @Inject(
        method = "use(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/InteractionHand;)Lnet/minecraft/world/InteractionResult;",
        at = @At("HEAD"),
        cancellable = true
    )
    private void gsm$stopShortbowPullback(Level level, Player player, InteractionHand hand, CallbackInfoReturnable<InteractionResult> callback) {
        if (level.isClientSide() && ClientTweaks.stopsPullback(player.getItemInHand(hand))) {
            callback.setReturnValue(InteractionResult.PASS);
        }
    }
}
