package dev.gsm.mixin;

import java.util.List;
import net.minecraft.client.gui.components.PlayerTabOverlay;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(PlayerTabOverlay.class)
public interface PlayerTabOverlayAccess {
    @Accessor("header")
    @Nullable Component gsm$getHeader();

    @Accessor("footer")
    @Nullable Component gsm$getFooter();

    @Invoker("getPlayerInfos")
    List<PlayerInfo> gsm$getOrderedPlayers();
}
