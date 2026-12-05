package dev.gsm.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.gsm.features.render.TexturepackRemover;
import net.minecraft.client.renderer.special.PlayerHeadSpecialRenderer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ResolvableProfile;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(PlayerHeadSpecialRenderer.class)
abstract class TexturepackRemoverHeadMixin {
    @ModifyExpressionValue(
        method = "extractArgument(Lnet/minecraft/world/item/ItemStack;)Lnet/minecraft/client/renderer/PlayerSkinRenderCache$RenderInfo;",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/ItemStack;get(Lnet/minecraft/core/component/DataComponentType;)Ljava/lang/Object;")
    )
    private Object gsm$vanillaHead(Object profile, @Local(argsOnly = true) ItemStack stack) {
        if (profile != null && !(profile instanceof ResolvableProfile)) return profile;
        return TexturepackRemover.profile(stack, (ResolvableProfile) profile);
    }
}
