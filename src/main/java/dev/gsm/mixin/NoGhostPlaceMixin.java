package dev.gsm.mixin;

import dev.gsm.features.inventory.ItemProtection;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(BlockItem.class)
abstract class NoGhostPlaceMixin {
    @Inject(method = "place", at = @At("HEAD"), cancellable = true)
    private void gsm$blockGhostPlace(BlockPlaceContext context, CallbackInfoReturnable<InteractionResult> callback) {
        if (context.getLevel().isClientSide() && ItemProtection.blocksPlacing(context.getItemInHand())) {
            callback.setReturnValue(InteractionResult.FAIL);
        }
    }
}
