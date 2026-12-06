package dev.gsm.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.gsm.features.fishing.FishingExtras;
import net.minecraft.tags.FluidTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.projectile.FishingHook;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(FishingHook.class)
abstract class FishingHookMixin {
    @WrapOperation(
        method = "tick",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/material/FluidState;is(Lnet/minecraft/tags/TagKey;)Z")
    )
    private boolean gsm$treatLavaAsWaterForBobber(FluidState fluidState, TagKey<Fluid> tag, Operation<Boolean> original) {
        if (original.call(fluidState, tag)) return true;
        return tag == FluidTags.WATER && FishingExtras.fixBobberEnabled() && fluidState.is(FluidTags.LAVA);
    }
}
