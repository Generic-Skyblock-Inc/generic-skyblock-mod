package dev.gsm.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.gsm.util.DrawnText;
import net.minecraft.client.StringSplitter;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSink;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(StringSplitter.class)
abstract class TextSplitPositionMixin {
    @WrapOperation(
        method = {
            "splitLines(Ljava/lang/String;ILnet/minecraft/network/chat/Style;ZLnet/minecraft/client/StringSplitter$LinePosConsumer;)V",
            "splitLines(Lnet/minecraft/network/chat/FormattedText;ILnet/minecraft/network/chat/Style;Ljava/util/function/BiConsumer;)V"
        },
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/util/StringDecomposer;iterateFormatted(Ljava/lang/String;ILnet/minecraft/network/chat/Style;Lnet/minecraft/network/chat/Style;Lnet/minecraft/util/FormattedCharSink;)Z"
        )
    )
    private boolean gsm$splitOriginalText(
        String text, int offset, Style style, Style resetStyle, FormattedCharSink output, Operation<Boolean> original
    ) {
        return DrawnText.withoutReplacing(() -> original.call(text, offset, style, resetStyle, output));
    }

    @WrapOperation(
        method = "findLineBreak",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/util/StringDecomposer;iterateFormatted(Ljava/lang/String;Lnet/minecraft/network/chat/Style;Lnet/minecraft/util/FormattedCharSink;)Z"
        )
    )
    private boolean gsm$breakOriginalText(String text, Style style, FormattedCharSink output, Operation<Boolean> original) {
        return DrawnText.withoutReplacing(() -> original.call(text, style, output));
    }
}
