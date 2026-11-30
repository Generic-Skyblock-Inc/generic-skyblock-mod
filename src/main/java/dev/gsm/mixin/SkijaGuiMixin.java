package dev.gsm.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.gsm.ui.skija.gpu.SkijaGpu;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.Gui;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(Gui.class)
abstract class SkijaGuiMixin {
    @WrapMethod(method = "extractRenderState(Lnet/minecraft/client/DeltaTracker;ZZ)V")
    private void gsm$batchSkija(DeltaTracker delta, boolean renderLevel, boolean tick, Operation<Void> original) {
        SkijaGpu.extractGui(() -> original.call(delta, renderLevel, tick));
    }
}
