package dev.gsm.mixin;

import dev.gsm.features.render.NoRender;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientLevel.class)
abstract class NoRenderBlockParticlesMixin {
    @Inject(method = "addDestroyBlockEffect", at = @At("HEAD"), cancellable = true)
    private void gsm$hideDestroyParticles(BlockPos pos, BlockState state, CallbackInfo callback) {
        if (NoRender.hidesBlockParticles()) callback.cancel();
    }

    //? if >=26.3 {
    /*@Inject(method = "addBreakingParticles", at = @At("HEAD"), cancellable = true)
    private void gsm$hideBreakingParticles(BlockPos pos, Direction direction, BlockState state, CallbackInfo callback) {
        if (NoRender.hidesBlockParticles()) callback.cancel();
    }
    *///?} else {
    @Inject(method = "addBreakingBlockEffect", at = @At("HEAD"), cancellable = true)
    private void gsm$hideBreakingParticles(BlockPos pos, Direction direction, CallbackInfo callback) {
        if (NoRender.hidesBlockParticles()) callback.cancel();
    }
    //?}
}
