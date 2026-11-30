package dev.gsm.mixin;

import java.util.List;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(ChatComponent.class)
public interface ChatComponentAccess {
    @Accessor("allMessages")
    List<GuiMessage> gsm$getAllMessages();

    @Accessor("trimmedMessages")
    List<GuiMessage.Line> gsm$getTrimmedMessages();

    @Accessor("chatScrollbarPos")
    int gsm$getChatScrollbarPos();

    @Invoker("refreshTrimmedMessages")
    void gsm$refreshTrimmedMessages();
}
