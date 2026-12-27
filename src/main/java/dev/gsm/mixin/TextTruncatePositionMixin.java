package dev.gsm.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.gsm.util.DrawnText;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSink;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(targets = "net.minecraft.client.StringSplitter$1")
abstract class TextTruncatePositionMixin {
    @WrapOperation(
        method = "accept(Lnet/minecraft/network/chat/Style;Ljava/lang/String;)Ljava/util/Optional;",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/util/StringDecomposer;iterateFormatted(Ljava/lang/String;Lnet/minecraft/network/chat/Style;Lnet/minecraft/util/FormattedCharSink;)Z"
        )
    )
    private boolean gsm$truncateOriginalText(String text, Style style, FormattedCharSink output, Operation<Boolean> original) {
        return DrawnText.withoutReplacing(() -> original.call(text, style, output));
    }
}
