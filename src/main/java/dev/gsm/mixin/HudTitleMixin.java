package dev.gsm.mixin;

import dev.gsm.features.dungeons.boss.BossHudHooks;
import net.minecraft.client.gui.Hud;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(Hud.class)
abstract class HudTitleMixin {
    @ModifyVariable(method = "setTitle", at = @At("HEAD"), argsOnly = true)
    private Component gsm$replaceTitle(Component title) {
        return BossHudHooks.title(title);
    }

    @ModifyVariable(method = "setSubtitle", at = @At("HEAD"), argsOnly = true)
    private Component gsm$replaceSubtitle(Component subtitle) {
        return BossHudHooks.title(subtitle);
    }
}
