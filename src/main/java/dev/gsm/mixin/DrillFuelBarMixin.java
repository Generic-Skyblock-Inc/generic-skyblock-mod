package dev.gsm.mixin;

import dev.gsm.features.mining.MiningParsers;
import dev.gsm.features.mining.PickaxeAbility;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ItemStack.class)
abstract class DrillFuelBarMixin {
    @Inject(method = "isBarVisible", at = @At("HEAD"), cancellable = true)
    private void gsm$showDrillFuel(CallbackInfoReturnable<Boolean> callback) {
        if (PickaxeAbility.drillFuelBar((ItemStack) (Object) this) != null) callback.setReturnValue(true);
    }

    @Inject(method = "getBarWidth", at = @At("HEAD"), cancellable = true)
    private void gsm$drillFuelWidth(CallbackInfoReturnable<Integer> callback) {
        MiningParsers.FuelBar bar = PickaxeAbility.drillFuelBar((ItemStack) (Object) this);
        if (bar != null) callback.setReturnValue(bar.getWidth());
    }

    @Inject(method = "getBarColor", at = @At("HEAD"), cancellable = true)
    private void gsm$drillFuelColor(CallbackInfoReturnable<Integer> callback) {
        MiningParsers.FuelBar bar = PickaxeAbility.drillFuelBar((ItemStack) (Object) this);
        if (bar != null) callback.setReturnValue(bar.getColor());
    }
}
