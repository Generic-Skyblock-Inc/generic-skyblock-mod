package dev.gsm.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.gsm.features.mining.BreakPrediction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(LevelChunkSection.class)
abstract class BreakPredictionSectionMixin {
    @ModifyReturnValue(method = "getStates", at = @At("RETURN"))
    private PalettedContainer<BlockState> gsm$hidePredictedBlocks(PalettedContainer<BlockState> original) {
        return BreakPrediction.renderedStates((LevelChunkSection) (Object) this, original);
    }
}
