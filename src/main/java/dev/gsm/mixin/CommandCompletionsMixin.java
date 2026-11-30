package dev.gsm.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.mojang.brigadier.suggestion.Suggestions;
import dev.gsm.features.general.CommandCompletions;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.gui.components.CommandSuggestions;
import net.minecraft.client.gui.components.EditBox;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(CommandSuggestions.class)
abstract class CommandCompletionsMixin {
    @Shadow
    @Final
    private EditBox input;

    @ModifyExpressionValue(
        method = "updateCommandInfo",
        at = @At(
            value = "INVOKE",
            target = "Lcom/mojang/brigadier/CommandDispatcher;getCompletionSuggestions(Lcom/mojang/brigadier/ParseResults;I)Ljava/util/concurrent/CompletableFuture;"
        )
    )
    private CompletableFuture<Suggestions> gsm$addCompletions(CompletableFuture<Suggestions> server) {
        return CommandCompletions.withExtras(server, input.getValue(), input.getCursorPosition());
    }
}
