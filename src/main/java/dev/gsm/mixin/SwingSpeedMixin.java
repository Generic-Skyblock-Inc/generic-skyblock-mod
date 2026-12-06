package dev.gsm.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.gsm.features.general.Viewmodel;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(LivingEntity.class)
abstract class SwingSpeedMixin {
    //? if >=26.3 {
    /*@ModifyReturnValue(
        method = "getModifiedSwingDuration(Lnet/minecraft/world/item/component/SwingAnimation;)I",
        at = @At("RETURN")
    )
    *///?} else {
    @ModifyReturnValue(method = "getCurrentSwingDuration()I", at = @At("RETURN"))
    //?}
    private int gsm$modifySwingDuration(int original) {
        if ((Object) this != Minecraft.getInstance().player) return original;
        return Viewmodel.swingDuration(original);
    }
}
