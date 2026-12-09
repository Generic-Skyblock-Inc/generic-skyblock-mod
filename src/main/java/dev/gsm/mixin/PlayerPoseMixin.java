package dev.gsm.mixin;

import dev.gsm.features.render.Viewmodel;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Player.class)
abstract class PlayerPoseMixin {
    @Inject(method = "updatePlayerPose()V", at = @At("TAIL"))
    private void gsm$recordOwnPose(CallbackInfo callback) {
        Viewmodel.recordOwnPose((Player) (Object) this);
    }
}
