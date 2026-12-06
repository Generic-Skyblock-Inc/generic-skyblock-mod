package dev.gsm.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.gsm.features.dungeons.boss.BossHudHooks;
import dev.gsm.util.TitleDetail;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.Hud;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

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

    @Inject(method = {"setTitle", "clearTitles"}, at = @At("HEAD"))
    private void gsm$clearTitleDetail(CallbackInfo ci) {
        TitleDetail.clear();
    }

    @WrapOperation(
        method = "extractTitle",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;textWithBackdrop(Lnet/minecraft/client/gui/Font;Lnet/minecraft/network/chat/Component;IIII)V",
            ordinal = 1
        )
    )
    private void gsm$extractTitleDetail(
        GuiGraphicsExtractor graphics, Font font, Component subtitle, int x, int y, int width, int color, Operation<Void> original
    ) {
        original.call(graphics, font, subtitle, x, y, width, color);
        TitleDetail.extract(graphics, font, y, color);
    }
}
