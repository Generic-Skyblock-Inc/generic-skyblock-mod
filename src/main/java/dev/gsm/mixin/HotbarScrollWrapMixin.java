package dev.gsm.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.gsm.features.inventory.InputTweaks;
import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(MouseHandler.class)
abstract class HotbarScrollWrapMixin {
    @WrapOperation(
        method = "onScroll",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/ScrollWheelHandler;getNextScrollWheelSelection(DII)I")
    )
    private int gsm$noHotbarWrap(double amount, int selected, int size, Operation<Integer> original) {
        return InputTweaks.hotbarSelection(amount, selected, size, original.call(amount, selected, size));
    }
}
