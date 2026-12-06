package dev.gsm.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.gsm.features.general.ChatScroll;
import java.util.function.Consumer;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.ChatComponent;
import org.joml.Matrix3x2f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ChatComponent.class)
abstract class ChatSmoothScrollMixin {
    @Shadow
    private int chatScrollbarPos;

    @WrapMethod(
        method = "extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/gui/Font;IIILnet/minecraft/client/gui/components/ChatComponent$DisplayMode;Z)V"
    )
    private void gsm$clipSmoothScroll(
        GuiGraphicsExtractor graphics, Font font, int ticks, int mouseX, int mouseY, ChatComponent.DisplayMode displayMode,
        boolean changeCursorOnInsertions, Operation<Void> original
    ) {
        boolean clipped = ChatScroll.beginFrame(graphics, (ChatComponent) (Object) this, chatScrollbarPos, displayMode.foreground);
        try {
            original.call(graphics, font, ticks, mouseX, mouseY, displayMode, changeCursorOnInsertions);
        } finally {
            if (clipped) graphics.disableScissor();
        }
    }

    @WrapMethod(
        method = "extractRenderState(Lnet/minecraft/client/gui/components/ChatComponent$ChatGraphicsAccess;IILnet/minecraft/client/gui/components/ChatComponent$DisplayMode;)V"
    )
    private void gsm$renderSmoothScrollLine(
        ChatComponent.ChatGraphicsAccess graphics, int screenHeight, int ticks, ChatComponent.DisplayMode displayMode, Operation<Void> original
    ) {
        int actual = chatScrollbarPos;
        chatScrollbarPos = ChatScroll.renderedLine(actual);
        try {
            original.call(graphics, screenHeight, ticks, displayMode);
        } finally {
            chatScrollbarPos = actual;
        }
    }

    @WrapOperation(
        method = "extractRenderState(Lnet/minecraft/client/gui/components/ChatComponent$ChatGraphicsAccess;IILnet/minecraft/client/gui/components/ChatComponent$DisplayMode;)V",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/gui/components/ChatComponent$ChatGraphicsAccess;updatePose(Ljava/util/function/Consumer;)V"
        )
    )
    private void gsm$offsetSmoothScroll(ChatComponent.ChatGraphicsAccess graphics, Consumer<Matrix3x2f> updater, Operation<Void> original) {
        original.call(graphics, updater);
        float offset = ChatScroll.offset();
        if (offset != 0.0F) graphics.updatePose(pose -> pose.translate(0.0F, offset));
    }

    @ModifyExpressionValue(
        method = "forEachLine",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/components/ChatComponent;getLinesPerPage()I")
    )
    private int gsm$smoothScrollExtraLine(int perPage) {
        return perPage + ChatScroll.extraLines();
    }

    @WrapOperation(
        method = "addMessageToDisplayQueue",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/components/ChatComponent;scrollChat(I)V")
    )
    private void gsm$keepSmoothScrollAnchored(ChatComponent chat, int lines, Operation<Void> original) {
        int before = chatScrollbarPos;
        original.call(chat, lines);
        ChatScroll.onChatShifted(chatScrollbarPos - before);
    }
}
