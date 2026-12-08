package dev.gsm.mixin;

import dev.gsm.core.event.InteractionHooks;
import dev.gsm.features.inventory.SlotLock;
import dev.gsm.features.render.Viewmodel;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(MultiPlayerGameMode.class)
abstract class MultiPlayerGameModeMixin {
    @Inject(
        method = "handleContainerInput(IIILnet/minecraft/world/inventory/ContainerInput;Lnet/minecraft/world/entity/player/Player;)V",
        at = @At("HEAD"),
        cancellable = true
    )
    private void gsm$onContainerClick(int containerId, int slot, int button, ContainerInput input, Player player, CallbackInfo callback) {
        if (SlotLock.blockContainerClick(containerId, slot, button, input, player)
            || InteractionHooks.cancelContainerClick(containerId, slot, button, input, player)) {
            callback.cancel();
        }
    }

    @Inject(
        method = "useItemOn(Lnet/minecraft/client/player/LocalPlayer;Lnet/minecraft/world/InteractionHand;Lnet/minecraft/world/phys/BlockHitResult;)Lnet/minecraft/world/InteractionResult;",
        at = @At("HEAD"),
        cancellable = true
    )
    private void gsm$onBlockUse(LocalPlayer player, InteractionHand hand, BlockHitResult hit, CallbackInfoReturnable<InteractionResult> callback) {
        if (InteractionHooks.cancelBlockUse(player, hand, hit)) callback.setReturnValue(InteractionResult.FAIL);
    }

    @Inject(
        method = "startDestroyBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/Direction;)Z",
        at = @At("HEAD"),
        cancellable = true
    )
    private void gsm$stopBreakStartWhileBlocking(BlockPos pos, Direction direction, CallbackInfoReturnable<Boolean> callback) {
        if (Viewmodel.blocksMiningWhileSwordBlocking()) callback.setReturnValue(false);
    }

    @Inject(
        method = "continueDestroyBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/Direction;)Z",
        at = @At("HEAD"),
        cancellable = true
    )
    private void gsm$stopBreakContinueWhileBlocking(BlockPos pos, Direction direction, CallbackInfoReturnable<Boolean> callback) {
        if (Viewmodel.blocksMiningWhileSwordBlocking()) callback.setReturnValue(false);
    }

    @Inject(
        method = "interact(Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/EntityHitResult;Lnet/minecraft/world/InteractionHand;)Lnet/minecraft/world/InteractionResult;",
        at = @At("HEAD"),
        cancellable = true
    )
    private void gsm$onEntityInteract(Player player, Entity entity, EntityHitResult hit, InteractionHand hand, CallbackInfoReturnable<InteractionResult> callback) {
        if (InteractionHooks.cancelEntityInteract(player, entity, hit, hand)) callback.setReturnValue(InteractionResult.CONSUME);
    }

    @Inject(
        method = "attack(Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/entity/Entity;)V",
        at = @At("HEAD"),
        cancellable = true
    )
    private void gsm$onEntityAttack(Player player, Entity entity, CallbackInfo callback) {
        if (InteractionHooks.cancelEntityAttack(player, entity)) callback.cancel();
    }
}
