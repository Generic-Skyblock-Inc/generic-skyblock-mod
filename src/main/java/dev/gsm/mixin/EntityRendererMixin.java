package dev.gsm.mixin;

import dev.gsm.core.event.EntityGlowHooks;
import dev.gsm.core.event.NameTagHooks;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(EntityRenderer.class)
abstract class EntityRendererMixin {
    @Inject(
        method = "extractNameTags(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/client/renderer/entity/state/EntityRenderState;FDD)V",
        at = @At("TAIL")
    )
    private void gsm$rewriteNameTag(Entity entity, EntityRenderState state, float partialTick, double nameRangeSq, double scoreRangeSq, CallbackInfo callback) {
        Component name = state.nameTag;
        if (name != null) state.nameTag = NameTagHooks.rewrite(entity, name);
    }

    @Inject(
        method = "extractRenderState(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/client/renderer/entity/state/EntityRenderState;F)V",
        at = @At("TAIL")
    )
    private void gsm$applyGlow(Entity entity, EntityRenderState state, float partialTick, CallbackInfo callback) {
        state.outlineColor = EntityGlowHooks.outlineColor(entity, state.outlineColor);
    }
}
