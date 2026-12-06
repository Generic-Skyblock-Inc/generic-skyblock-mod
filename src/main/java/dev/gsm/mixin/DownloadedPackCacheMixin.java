package dev.gsm.mixin;

import dev.gsm.features.render.TexturepackRemover;
import net.minecraft.client.resources.server.DownloadedPackSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(DownloadedPackSource.class)
abstract class DownloadedPackCacheMixin {
    @Inject(method = "cleanupAfterDisconnect()V", at = @At("HEAD"), cancellable = true)
    private void gsm$keepHypixelPack(CallbackInfo callback) {
        if (TexturepackRemover.keepsPackOnDisconnect()) {
            callback.cancel();
        }
    }
}
