package dev.gsm.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.gsm.features.mining.BreakPrediction;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(MultiPlayerGameMode.class)
abstract class BreakPredictionGameModeMixin {
    @Shadow
    private boolean isDestroying;

    @Shadow
    private BlockPos destroyBlockPos;

    @Shadow
    private int destroyDelay;

    @Shadow
    private boolean sameDestroyTarget(BlockPos pos) {
        throw new AssertionError();
    }

    @WrapMethod(method = "startDestroyBlock")
    private boolean gsm$onStartDestroyBlock(BlockPos pos, Direction direction, Operation<Boolean> original) {
        boolean wasSame = this.isDestroying && this.sameDestroyTarget(pos);
        boolean started = original.call(pos, direction);
        if (started && !wasSame) {
            if (this.isDestroying && pos.equals(this.destroyBlockPos)) {
                BreakPrediction.onStartMining(pos);
            } else {
                BreakPrediction.onStopMining();
            }
        } else if (!this.isDestroying) {
            BreakPrediction.onStopMining();
        }
        return started;
    }

    @WrapMethod(method = "continueDestroyBlock")
    private boolean gsm$onContinueDestroyBlock(BlockPos pos, Direction direction, Operation<Boolean> original) {
        boolean wasContinuing = this.destroyDelay <= 0 && this.isDestroying && this.sameDestroyTarget(pos);
        boolean result = original.call(pos, direction);
        if (wasContinuing) {
            if (result && this.isDestroying && pos.equals(this.destroyBlockPos)) {
                BreakPrediction.onContinueMining(pos);
            } else {
                BreakPrediction.onStopMining();
            }
        }
        return result;
    }

    @WrapMethod(method = "stopDestroyBlock")
    private void gsm$onStopDestroyBlock(Operation<Void> original) {
        boolean wasDestroying = this.isDestroying;
        original.call();
        if (wasDestroying) {
            BreakPrediction.onStopMining();
        }
    }
}
