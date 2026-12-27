package dev.gsm.mixin;

import dev.gsm.features.general.StreamerMode;
import dev.gsm.util.DrawnText;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSink;
import net.minecraft.util.StringDecomposer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(StringDecomposer.class)
abstract class StreamerModeTextMixin {
    @ModifyVariable(
        method = "iterateFormatted(Ljava/lang/String;ILnet/minecraft/network/chat/Style;Lnet/minecraft/network/chat/Style;Lnet/minecraft/util/FormattedCharSink;)Z",
        at = @At("HEAD"),
        argsOnly = true,
        ordinal = 0
    )
    private static String gsm$hideStreamerText(
        String string, String original, int offset, Style currentStyle, Style resetStyle, FormattedCharSink output
    ) {
        return DrawnText.canReplace(offset) ? StreamerMode.replace(string) : string;
    }
}
