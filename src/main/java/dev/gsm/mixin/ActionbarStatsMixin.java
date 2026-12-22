package dev.gsm.mixin;

import dev.gsm.features.hud.SkillProgress;
import dev.gsm.features.hud.StatusBars;
import net.minecraft.client.gui.Hud;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(Hud.class)
abstract class ActionbarStatsMixin {
    @ModifyVariable(method = "setOverlayMessage", at = @At("HEAD"), argsOnly = true)
    private Component gsm$hideActionbarStats(Component message) {
        return SkillProgress.withoutSkillXp(StatusBars.withoutStats(message));
    }
}
