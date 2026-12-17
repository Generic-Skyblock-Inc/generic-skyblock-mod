package dev.gsm.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.gsm.features.inventory.ItemCustomization;
import net.minecraft.client.color.item.Dye;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Dye.class)
abstract class ItemLookDyeMixin {
    @ModifyReturnValue(method = "calculate", at = @At("RETURN"))
    private int gsm$customDye(int color, @Local(argsOnly = true) ItemStack stack, @Local(argsOnly = true) LivingEntity owner) {
        return ItemCustomization.itemDye(stack, owner, color);
    }
}
