package dev.gsm.mixin;

import dev.gsm.core.event.EntityRenderHooks;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(EntityRenderDispatcher.class)
abstract class EntityRenderDispatcherMixin {
    //? if >=26.3 {
    /*@Inject(
        method = "shouldRender(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/client/renderer/culling/Frustum;DDDF)Z",
        at = @At("HEAD"),
        cancellable = true
    )
    private void gsm$hideEntity(
        Entity entity, Frustum culler, double camX, double camY, double camZ, float partialTicks,
        CallbackInfoReturnable<Boolean> callback
    ) {
        if (EntityRenderHooks.hidden(entity)) callback.setReturnValue(false);
    }
    *///?} else {
    @Inject(
        method = "shouldRender(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/client/renderer/culling/Frustum;DDD)Z",
        at = @At("HEAD"),
        cancellable = true
    )
    private void gsm$hideEntity(
        Entity entity, Frustum culler, double camX, double camY, double camZ, CallbackInfoReturnable<Boolean> callback
    ) {
        if (EntityRenderHooks.hidden(entity)) callback.setReturnValue(false);
    }
    //?}
}
