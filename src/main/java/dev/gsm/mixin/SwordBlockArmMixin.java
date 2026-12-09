package dev.gsm.mixin;

import dev.gsm.features.render.Viewmodel;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(PlayerModel.class)
abstract class SwordBlockArmMixin {
    @Inject(method = "setupAnim(Lnet/minecraft/client/renderer/entity/state/AvatarRenderState;)V", at = @At("TAIL"))
    private void gsm$swordBlockArm(AvatarRenderState state, CallbackInfo callback) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null || state.id != player.getId()) return;
        if (!Viewmodel.isSwordBlocking(InteractionHand.MAIN_HAND, player.getMainHandItem())) return;
        PlayerModel model = (PlayerModel) (Object) this;
        boolean rightHanded = state.mainArm == HumanoidArm.RIGHT;
        ModelPart arm = rightHanded ? model.rightArm : model.leftArm;
        arm.xRot = Viewmodel.SWORD_BLOCK_ARM_PITCH;
        arm.yRot = rightHanded ? -Viewmodel.SWORD_BLOCK_ARM_YAW : Viewmodel.SWORD_BLOCK_ARM_YAW;
        arm.zRot = 0f;
    }
}
