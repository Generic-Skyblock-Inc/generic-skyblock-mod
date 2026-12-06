package dev.gsm.mixin;

import dev.gsm.features.render.TexturepackRemover;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.FilePackResources;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.IoSupplier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.io.InputStream;

@Mixin(FilePackResources.class)
abstract class TexturepackRemoverShaderMixin {
    @Inject(
        method = "getResource(Lnet/minecraft/server/packs/PackType;Lnet/minecraft/resources/Identifier;)Lnet/minecraft/server/packs/resources/IoSupplier;",
        at = @At("HEAD"),
        cancellable = true
    )
    private void gsm$stripServerShaders(PackType type, Identifier id, CallbackInfoReturnable<IoSupplier<InputStream>> callback) {
        if (TexturepackRemover.stripsShaderResource(((PackResources) (Object) this).location(), type, id)) {
            callback.setReturnValue(null);
        }
    }

    @Inject(
        method = "listResources(Lnet/minecraft/server/packs/PackType;Ljava/lang/String;Ljava/lang/String;Lnet/minecraft/server/packs/PackResources$ResourceOutput;)V",
        at = @At("HEAD"),
        cancellable = true
    )
    private void gsm$stripServerShaderList(PackType type, String namespace, String path, PackResources.ResourceOutput output, CallbackInfo callback) {
        if (TexturepackRemover.stripsShaderPrefix(((PackResources) (Object) this).location(), type, namespace, path)) {
            callback.cancel();
        }
    }
}
