package dev.gsm.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.gsm.GsmMod;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(AbstractContainerScreen.class)
public abstract class AbstractContainerScreenMixin {
    @Shadow
    protected @Nullable Slot hoveredSlot;

    @Inject(method = "extractSlots(Lnet/minecraft/client/gui/GuiGraphicsExtractor;II)V", at = @At("HEAD"))
    private void gsm$beforeSlots(GuiGraphicsExtractor graphics, int mouseX, int mouseY, CallbackInfo ci) {
        GsmMod.beforeContainerSlots((AbstractContainerScreen<?>) (Object) this, graphics, mouseX, mouseY);
    }

    @Inject(method = "extractContents(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IIF)V", at = @At("TAIL"))
    private void gsm$afterContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta, CallbackInfo ci) {
        GsmMod.afterContainerContents((AbstractContainerScreen<?>) (Object) this, graphics, mouseX, mouseY, delta);
    }

    @ModifyExpressionValue(
        method = "extractSlot(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/world/inventory/Slot;II)V",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/inventory/Slot;getItem()Lnet/minecraft/world/item/ItemStack;", ordinal = 0)
    )
    private ItemStack gsm$slotDisplayStack(ItemStack stack, @Local(argsOnly = true) Slot slot) {
        return GsmMod.containerSlotDisplay((AbstractContainerScreen<?>) (Object) this, slot, stack);
    }

    @ModifyExpressionValue(
        method = "extractTooltip(Lnet/minecraft/client/gui/GuiGraphicsExtractor;II)V",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/inventory/Slot;getItem()Lnet/minecraft/world/item/ItemStack;", ordinal = 0)
    )
    private ItemStack gsm$tooltipDisplayStack(ItemStack stack) {
        Slot slot = hoveredSlot;
        return slot == null ? stack : GsmMod.containerSlotDisplay((AbstractContainerScreen<?>) (Object) this, slot, stack);
    }
}
