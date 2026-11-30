package dev.gsm.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.gsm.features.general.NoRender;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.inventory.AbstractRecipeBookScreen;
import net.minecraft.client.gui.screens.recipebook.RecipeBookComponent;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(AbstractRecipeBookScreen.class)
abstract class NoRenderRecipeBookMixin {
    @Shadow @Final private RecipeBookComponent<?> recipeBookComponent;

    @WrapOperation(
        method = "initButton()V",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/gui/screens/inventory/AbstractRecipeBookScreen;addRenderableWidget(Lnet/minecraft/client/gui/components/events/GuiEventListener;)Lnet/minecraft/client/gui/components/events/GuiEventListener;"
        )
    )
    private GuiEventListener gsm$hideRecipeBookButton(
        AbstractRecipeBookScreen<?> screen, GuiEventListener button, Operation<GuiEventListener> original
    ) {
        if (NoRender.hidesRecipeBookButton() && !recipeBookComponent.isVisible()) return button;
        return original.call(screen, button);
    }

    @Inject(method = "lambda$initButton$0(Lnet/minecraft/client/gui/components/Button;)V", at = @At("TAIL"))
    private void gsm$hideClosedRecipeBookButton(Button button, CallbackInfo callback) {
        if (NoRender.hidesRecipeBookButton() && !recipeBookComponent.isVisible()) button.visible = false;
    }
}
