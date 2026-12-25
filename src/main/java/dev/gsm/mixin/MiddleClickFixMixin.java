package dev.gsm.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.gsm.features.dungeons.TerminalMiddleClick;
import dev.gsm.features.inventory.InputTweaks;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ContainerInput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(AbstractContainerScreen.class)
abstract class MiddleClickFixMixin {
    @Shadow private boolean doubleclick;

    @ModifyExpressionValue(
        method = "mouseClicked(Lnet/minecraft/client/input/MouseButtonEvent;Z)Z",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/player/LocalPlayer;hasInfiniteMaterials()Z")
    )
    private boolean gsm$middleClickFix(boolean original) {
        return original || InputTweaks.allowMiddleClick((AbstractContainerScreen<?>) (Object) this);
    }

    @WrapOperation(
        method = "slotClicked(Lnet/minecraft/world/inventory/Slot;IILnet/minecraft/world/inventory/ContainerInput;)V",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/multiplayer/MultiPlayerGameMode;handleContainerInput(IIILnet/minecraft/world/inventory/ContainerInput;Lnet/minecraft/world/entity/player/Player;)V"
        )
    )
    private void gsm$clickTerminal(
        MultiPlayerGameMode gameMode, int containerId, int slot, int button, ContainerInput input, Player player, Operation<Void> original
    ) {
        if (TerminalMiddleClick.click((AbstractContainerScreen<?>) (Object) this, slot, button, input)) doubleclick = false;
        else original.call(gameMode, containerId, slot, button, input, player);
    }
}
