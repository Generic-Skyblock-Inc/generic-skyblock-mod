package dev.gsm.features.economy

import dev.gsm.GsmMod
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.mixin.AbstractContainerScreenAccess
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.nowMs
import dev.gsm.util.stripFormatting
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.fabricmc.fabric.api.client.screen.v1.Screens
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.components.Button
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.InputQuirks
import net.minecraft.client.input.KeyEvent
import net.minecraft.network.chat.Component
import net.minecraft.world.inventory.ChestMenu
import net.minecraft.world.inventory.Slot
import com.mojang.blaze3d.platform.InputConstants
import kotlin.math.floor

@GsmFeature
internal object BazaarQuickQuantities : Feature(
    "bazaar_quick_quantities", "Bazaar Quick Quantities", "preset amount buttons for bazaar custom amounts", Category.ECONOMY,
) {
    private val amounts = text("amounts", "Amounts", "64, 256, 1024, 2240").describedAs("comma separated")
    private var customAmountClickedAt: Long? = null

    init {
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            when (screen) {
                is AbstractSignEditScreen -> bindSign(screen)
                is AbstractContainerScreen<*> -> bindMenu(screen)
            }
        }
    }

    override fun onDisable() {
        customAmountClickedAt = null
    }

    private fun active(): Boolean = enabled && GsmMod.skyBlock.inSkyBlock

    private fun bindMenu(screen: AbstractContainerScreen<*>) {
        if (screen.menu !is ChestMenu) return
        ScreenMouseEvents.allowMouseClick(screen).register { _, event ->
            if (!active()) return@register true
            val customAmount = customAmountSlot(screen) ?: return@register true
            if (event.button() == InputConstants.MOUSE_BUTTON_LEFT &&
                (screen as AbstractContainerScreenAccess).`gsm$getHoveredSlot`() === customAmount
            ) customAmountClickedAt = nowMs()
            true
        }
    }

    private fun bindSign(screen: AbstractSignEditScreen) {
        if (!active()) return
        val now = nowMs()
        val clickedAt = customAmountClickedAt ?: return
        customAmountClickedAt = null
        if (now - clickedAt > SIGN_WINDOW_MS) return
        val presets = BazaarQuantityLogic.parseAmounts(amounts.value)
        val widgets = Screens.getWidgets(screen)
        for ((index, amount) in presets.withIndex()) {
            val y = SIGN_BUTTON_TOP + index * (SIGN_BUTTON_HEIGHT + 2)
            widgets += Button.builder(Component.literal(BazaarQuantityLogic.label(amount))) { if (active()) fill(screen, amount) }
                .bounds(screen.width / 2 + SIGN_BUTTON_OFFSET, y, SIGN_BUTTON_WIDTH, SIGN_BUTTON_HEIGHT)
                .build()
        }
    }

    private fun fill(screen: AbstractSignEditScreen, amount: Long) {
        screen.keyPressed(selectAllKey())
        for (char in amount.toString()) screen.charTyped(CharacterEvent(char.code))
    }

    private fun selectAllKey(): KeyEvent =
        //? if >=26.3 {
        /*KeyEvent(InputConstants.KEY_A, 'a'.code, InputQuirks.EDIT_SHORTCUT_KEY_MODIFIER)
        *///?} else {
        KeyEvent(InputConstants.KEY_A, 0, InputQuirks.EDIT_SHORTCUT_KEY_MODIFIER)
        //?}

    private fun customAmountSlot(screen: AbstractContainerScreen<*>): Slot? {
        if (!BazaarQuantityLogic.isQuantityMenu(stripFormatting(screen.title.string).trim())) return null
        val player = Minecraft.getInstance().player ?: return null
        return screen.menu.slots.firstOrNull { slot ->
            slot.container !== player.inventory && slot.hasItem() &&
                stripFormatting(slot.item.hoverName.string).trim() == BazaarQuantityLogic.CUSTOM_AMOUNT
        }
    }

    private const val SIGN_WINDOW_MS = 3_000L
    private const val SIGN_BUTTON_TOP = 65
    private const val SIGN_BUTTON_OFFSET = 60
    private const val SIGN_BUTTON_WIDTH = 50
    private const val SIGN_BUTTON_HEIGHT = 20
}

internal object BazaarQuantityLogic {
    const val CUSTOM_AMOUNT = "Custom Amount"
    const val MAX_BUTTONS = 6
    private const val MAX_DIGITS = 9
    private val quantityTitle = Regex(""".+ ➜ Instant Buy|How many do you want\?""")

    fun isQuantityMenu(title: String): Boolean = quantityTitle.matches(title)

    fun parseAmounts(text: String): List<Long> = text.split(',', ';')
        .mapNotNull { part ->
            val value = SkyBlockNumbers.parseCompactNumber(part.trim()) ?: return@mapNotNull null
            if (!value.isFinite() || value < 1.0 || value != floor(value)) return@mapNotNull null
            value.toLong().takeIf { it.toString().length <= MAX_DIGITS }
        }
        .distinct()
        .take(MAX_BUTTONS)

    fun label(amount: Long): String = when {
        amount >= 1_000_000 && amount % 1_000_000 == 0L -> "${amount / 1_000_000}m"
        amount >= 10_000 && amount % 1_000 == 0L -> "${amount / 1_000}k"
        else -> amount.toString()
    }
}
