package dev.gsm.mixin;

import dev.gsm.features.chat.ChatTools;
import net.minecraft.client.gui.components.ChatComponent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

@Mixin(ChatComponent.class)
abstract class ChatHistoryLengthMixin {
    @ModifyConstant(method = {"addMessageToDisplayQueue", "addMessageToQueue", "addRecentChat"}, constant = @Constant(intValue = 100))
    private int gsm$historyLength(int vanillaLength) {
        return ChatTools.historyLength(vanillaLength);
    }
}
