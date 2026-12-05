package dev.gsm.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.gsm.features.render.TexturepackRemover;
import net.minecraft.client.renderer.item.ItemModelResolver;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ItemModelResolver.class)
abstract class TexturepackRemoverModelMixin {
    @ModifyExpressionValue(
        method = {"appendItemLayers", "shouldPlaySwapAnimation", "swapAnimationScale"},
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/ItemStack;get(Lnet/minecraft/core/component/DataComponentType;)Ljava/lang/Object;")
    )
    private Object gsm$vanillaModel(Object model, @Local(argsOnly = true) ItemStack stack) {
        if (model != null && !(model instanceof Identifier)) return model;
        return TexturepackRemover.model(stack, (Identifier) model);
    }
}
