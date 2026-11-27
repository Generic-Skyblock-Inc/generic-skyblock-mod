package dev.gsm.mixin;

import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.Slot;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(AbstractContainerScreen.class)
public interface AbstractContainerScreenAccess {
    @Accessor("leftPos")
    int gsm$getLeftPos();

    @Accessor("hoveredSlot")
    @Nullable Slot gsm$getHoveredSlot();

    @Accessor("imageWidth")
    int gsm$getImageWidth();

    @Accessor("topPos")
    int gsm$getTopPos();
}
