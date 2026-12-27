package dev.gsm.features.farming

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.GsmMod
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.mixin.AbstractSignEditScreenAccess
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents
import net.fabricmc.fabric.api.client.screen.v1.Screens
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.components.Button
import net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.InputQuirks
import net.minecraft.client.input.KeyEvent
import net.minecraft.network.chat.Component

@GsmFeature
internal object RancherPresets : Feature(
    "rancher_presets", "Rancher's Boots Presets", "crop speed buttons in the rancher's boots sign", Category.FARMING,
) {
    private val presets = text("presets", "Presets", RancherPresetsLogic.defaultPresets)
        .describedAs("comma separated crop and speed, like wheat 93, cane 328")

    init {
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (screen is AbstractSignEditScreen) bindSign(screen)
        }
    }

    private fun active(): Boolean = enabled && GsmMod.skyBlock.inSkyBlock

    private fun bindSign(screen: AbstractSignEditScreen) {
        if (!active()) return
        val lines = (screen as AbstractSignEditScreenAccess).`gsm$getMessages`().toList()
        if (!RancherPresetsLogic.isRancherSign(lines)) return
        val parsed = RancherPresetsLogic.parsePresets(presets.value)
        if (parsed.isEmpty()) return
        val font = Minecraft.getInstance().font
        val placements = RancherPresetsLogic.layout(parsed, screen.width, screen.height, font::width)
        if (placements.isEmpty()) return
        var currentLine = 0
        ScreenKeyboardEvents.afterKeyPress(screen).register { _, key ->
            when {
                key.isUp -> currentLine = (currentLine - 1) and 3
                key.isDown || key.isConfirmation -> currentLine = (currentLine + 1) and 3
            }
        }
        val widgets = Screens.getWidgets(screen)
        for (placement in placements) {
            widgets += Button.builder(Component.literal(placement.preset.label)) {
                if (!active()) return@builder
                while (currentLine != 0) {
                    screen.keyPressed(KeyEvent(InputConstants.KEY_UP, 0, 0))
                    currentLine = (currentLine - 1) and 3
                }
                replaceLine(screen, placement.preset.speed.toString())
                screen.focused = null
            }
                .bounds(placement.x, placement.y, placement.width, placement.height)
                .build()
        }
    }

    private fun replaceLine(screen: AbstractSignEditScreen, text: String) {
        screen.keyPressed(selectAllKey())
        for (char in text) screen.charTyped(CharacterEvent(char.code))
    }

    private fun selectAllKey(): KeyEvent =
        //? if >=26.3 {
        /*KeyEvent(InputConstants.KEY_A, 'a'.code, InputQuirks.EDIT_SHORTCUT_KEY_MODIFIER)
        *///?} else {
        KeyEvent(InputConstants.KEY_A, 0, InputQuirks.EDIT_SHORTCUT_KEY_MODIFIER)
        //?}
}
