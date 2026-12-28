package dev.gsm.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.gsm.features.inventory.HideVanillaEnchants;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ItemStack.class)
abstract class HideVanillaEnchantsMixin {
    @ModifyExpressionValue(
        method = "addToTooltip*",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/item/component/TooltipDisplay;shows(Lnet/minecraft/core/component/DataComponentType;)Z"
        )
    )
    private boolean gsm$hideVanillaEnchants(boolean shown, @Local(argsOnly = true) DataComponentType<?> type) {
        return shown && !HideVanillaEnchants.hides(type);
    }
}
