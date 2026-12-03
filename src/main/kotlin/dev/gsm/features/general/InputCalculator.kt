package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.event.SignSubmitEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.mixin.AbstractSignEditScreenAccess
import dev.gsm.ui.hud.HudText
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen

@GsmFeature
internal object InputCalculator : Feature(
    "input_calculator", "Input Calculator", "does math typed into bazaar and ah signs", Category.GENERAL,
    defaultEnabled = true,
) {
    private const val PREVIEW_Y = 55

    private val replaceInput = toggle("replace_input", "Submit the Result", true)
        .describedAs("replaces the expression with its value when the sign closes")
    private val closeWithEnter = toggle("close_with_enter", "Close with Enter", true)
    private val requireEquals = toggle("require_equals", "Only When It Starts with =")

    init {
        listen<SignSubmitEvent>(GsmMod.events, handler = ::submit)
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (screen !is AbstractSignEditScreen || !enabled || !GsmMod.skyBlock.inSkyBlock) return@register
            ScreenEvents.afterExtract(screen).register { _, graphics, _, _, _ -> render(screen, graphics) }
            ScreenKeyboardEvents.allowKeyPress(screen).register { _, key ->
                if (key.isConfirmation && enabled && closeWithEnter.value && InputCalculatorLogic.isCalculatorSign(signText(screen))) {
                    screen.onClose()
                    return@register false
                }
                true
            }
        }
    }

    private fun signText(screen: AbstractSignEditScreen): List<String> = (screen as AbstractSignEditScreenAccess).`gsm$getMessages`().toList()

    private fun render(screen: AbstractSignEditScreen, graphics: GuiGraphicsExtractor) {
        if (!enabled) return
        val lines = signText(screen)
        if (!InputCalculatorLogic.isCalculatorSign(lines)) return
        val preview = InputCalculatorLogic.preview(lines.firstOrNull().orEmpty(), requireEquals.value) ?: return
        val (text, color) = when (preview) {
            is InputCalculatorLogic.Preview.Value -> "= ${preview.text}" to HudText.GREEN
            is InputCalculatorLogic.Preview.Invalid -> preview.message to HudText.RED
        }
        graphics.centeredText(Minecraft.getInstance().font, text, screen.width / 2, PREVIEW_Y, color)
    }

    private fun submit(event: SignSubmitEvent) {
        if (!replaceInput.value) return
        val lines = event.lines
        if (!InputCalculatorLogic.isCalculatorSign(lines)) return
        val result = InputCalculatorLogic.submission(
            lines.firstOrNull().orEmpty(), InputCalculatorLogic.isPriceInput(lines), requireEquals.value,
        ) ?: return
        event.replaceLine(0, result)
    }
}
