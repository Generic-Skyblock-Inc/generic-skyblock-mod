package dev.gsm.features.economy

import dev.gsm.GsmMod
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.mixin.AbstractContainerScreenAccess
import dev.gsm.ui.skija.UiTheme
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
import net.minecraft.world.inventory.ContainerInput
import net.minecraft.world.inventory.Slot
import com.mojang.blaze3d.platform.InputConstants
import kotlin.math.floor

internal object BazaarQuickQuantities : Feature(
    "bazaar_quick_quantities", "Bazaar Quick Quantities", "preset amount buttons for bazaar custom amounts", Category.ECONOMY,
) {
    private val amounts = text("amounts", "Amounts", "64, 256, 1024, 2240").describedAs("comma separated")
    private val closeSign = toggle("close_sign", "Close sign after filling", true)
    private var pending: Pending? = null
    private var customAmountClickedAt: Long? = null

    private data class Pending(val amount: Long, val requestedAt: Long)

    init {
        listen<ContainerRenderEvent>(GsmMod.events, priority = -120, handler = ::render)
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            when (screen) {
                is AbstractSignEditScreen -> bindSign(screen)
                is AbstractContainerScreen<*> -> bindMenu(screen)
            }
        }
    }

    override fun onDisable() {
        pending = null
        customAmountClickedAt = null
    }

    private fun active(): Boolean = enabled && GsmMod.skyBlock.inSkyBlock

    private fun bindMenu(screen: AbstractContainerScreen<*>) {
        if (screen.menu !is ChestMenu) return
        ScreenMouseEvents.allowMouseClick(screen).register { _, event ->
            if (!active()) return@register true
            val customAmount = customAmountSlot(screen) ?: return@register true
            if ((screen as AbstractContainerScreenAccess).`gsm$getHoveredSlot`() === customAmount) {
                customAmountClickedAt = nowMs()
                return@register true
            }
            if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return@register true
            val amount = buttonAt(screen, floor(event.x()).toInt(), floor(event.y()).toInt()) ?: return@register true
            requestAmount(screen, customAmount, amount)
            false
        }
    }

    private fun bindSign(screen: AbstractSignEditScreen) {
        if (!active()) return
        val now = nowMs()
        val request = pending?.takeIf { now - it.requestedAt <= SIGN_WINDOW_MS }
        pending = null
        if (request != null) {
            var filled = false
            ScreenEvents.afterTick(screen).register { _ ->
                if (filled || Minecraft.getInstance().gui.screen() !== screen) return@register
                filled = true
                fill(screen, request.amount, closeSign.value)
            }
            return
        }
        val clickedAt = customAmountClickedAt ?: return
        customAmountClickedAt = null
        if (now - clickedAt > SIGN_WINDOW_MS) return
        val presets = BazaarQuantityLogic.parseAmounts(amounts.value)
        val widgets = Screens.getWidgets(screen)
        for ((index, amount) in presets.withIndex()) {
            val y = SIGN_BUTTON_TOP + index * (SIGN_BUTTON_HEIGHT + 2)
            widgets += Button.builder(Component.literal(BazaarQuantityLogic.label(amount))) { fill(screen, amount, closeSign.value) }
                .bounds(screen.width / 2 + SIGN_BUTTON_OFFSET, y, SIGN_BUTTON_WIDTH, SIGN_BUTTON_HEIGHT)
                .build()
        }
    }

    private fun fill(screen: AbstractSignEditScreen, amount: Long, close: Boolean) {
        screen.keyPressed(selectAllKey())
        for (char in amount.toString()) screen.charTyped(CharacterEvent(char.code))
        if (close) screen.onClose()
    }

    private fun selectAllKey(): KeyEvent =
        //? if >=26.3 {
        /*KeyEvent(InputConstants.KEY_A, 'a'.code, InputQuirks.EDIT_SHORTCUT_KEY_MODIFIER)
        *///?} else {
        KeyEvent(InputConstants.KEY_A, 0, InputQuirks.EDIT_SHORTCUT_KEY_MODIFIER)
        //?}

    private fun requestAmount(screen: AbstractContainerScreen<*>, slot: Slot, amount: Long) {
        val client = Minecraft.getInstance()
        val player = client.player ?: return
        pending = Pending(amount, nowMs())
        client.gameMode?.handleContainerInput(screen.menu.containerId, slot.index, 0, ContainerInput.PICKUP, player)
    }

    private fun customAmountSlot(screen: AbstractContainerScreen<*>): Slot? {
        if (!BazaarQuantityLogic.isQuantityMenu(stripFormatting(screen.title.string).trim())) return null
        val player = Minecraft.getInstance().player ?: return null
        return screen.menu.slots.firstOrNull { slot ->
            slot.container !== player.inventory && slot.hasItem() &&
                stripFormatting(slot.item.hoverName.string).trim() == BazaarQuantityLogic.CUSTOM_AMOUNT
        }
    }

    private fun layout(screen: AbstractContainerScreen<*>): List<Pair<Long, BazaarQuantityLogic.Box>> {
        val access = screen as AbstractContainerScreenAccess
        val presets = BazaarQuantityLogic.parseAmounts(amounts.value)
        val font = Minecraft.getInstance().font
        val width = presets.maxOfOrNull { font.width(BazaarQuantityLogic.label(it)) + 12 } ?: return emptyList()
        return presets.mapIndexedNotNull { index, amount ->
            BazaarQuantityLogic.button(
                index, access.`gsm$getLeftPos`() + access.`gsm$getImageWidth`(), access.`gsm$getTopPos`(), width, screen.width,
            )?.let { amount to it }
        }
    }

    private fun buttonAt(screen: AbstractContainerScreen<*>, mouseX: Int, mouseY: Int): Long? =
        layout(screen).firstOrNull { (_, box) -> box.contains(mouseX, mouseY) }?.first

    private fun render(event: ContainerRenderEvent) {
        if (!active() || customAmountSlot(event.screen) == null) return
        val font = Minecraft.getInstance().font
        for ((amount, box) in layout(event.screen)) {
            val hover = box.contains(event.mouseX, event.mouseY)
            event.graphics.fill(box.x, box.y, box.x + box.width, box.y + box.height, if (hover) UiTheme.hover else UiTheme.raised)
            event.graphics.outline(box.x, box.y, box.width, box.height, if (hover) UiTheme.accent else UiTheme.outline)
            val label = BazaarQuantityLogic.label(amount)
            event.graphics.text(font, label, box.x + (box.width - font.width(label)) / 2, box.y + (box.height - 8) / 2,
                if (hover) UiTheme.text else UiTheme.secondary, false)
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
    const val BUTTON_HEIGHT = 16
    private const val BUTTON_GAP = 3
    private const val PANEL_GAP = 4
    private val quantityTitle = Regex(""".+ ➜ Instant Buy|How many do you want\?""")

    data class Box(val x: Int, val y: Int, val width: Int, val height: Int) {
        fun contains(px: Int, py: Int): Boolean = px in x until x + width && py in y until y + height
    }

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

    fun button(index: Int, panelRight: Int, panelTop: Int, width: Int, screenWidth: Int): Box? {
        if (index !in 0 until MAX_BUTTONS || width <= 0) return null
        val x = panelRight + PANEL_GAP
        if (x + width > screenWidth) return null
        return Box(x, panelTop + index * (BUTTON_HEIGHT + BUTTON_GAP), width, BUTTON_HEIGHT)
    }
}
