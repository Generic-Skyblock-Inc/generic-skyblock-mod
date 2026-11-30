package dev.gsm.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.gsm.features.mining.MiningFixes;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(ClientLevel.class)
abstract class GemstoneBlockUpdateMixin {
    @WrapMethod(method = "setServerVerifiedBlockState")
    private void gsm$resyncGemstonePanes(BlockPos pos, BlockState state, int flags, Operation<Void> original) {
        ClientLevel level = (ClientLevel) (Object) this;
        BlockState before = level.getBlockState(pos);
        original.call(pos, state, flags);
        MiningFixes.serverBlockChanged(level, pos, before);
    }
}
