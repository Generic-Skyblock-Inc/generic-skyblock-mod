package dev.gsm.features.overlay

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.ui.skija.UiTheme
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.world.inventory.ContainerInput
import kotlin.math.roundToInt

internal interface ContainerOverlay {
    fun covers(screen: AbstractContainerScreen<*>): Boolean
    fun draw(screen: AbstractContainerScreen<*>, graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int)
}

internal enum class OverlayButton(val containerButton: Int) {
    LEFT(0),
    RIGHT(1),
}

internal data class OverlayClick(val x: Int, val y: Int, val button: OverlayButton, val shift: Boolean)

internal class OverlayPresses {
    private val owned = HashSet<Int>()

    fun press(button: Int, claimed: Boolean): Boolean {
        if (claimed) owned += button else owned -= button
        return claimed
    }

    fun owns(button: Int): Boolean = button in owned

    fun release(button: Int): Boolean = owned.remove(button)
}

internal class OverlayTarget {
    private var bound: AbstractContainerScreen<*>? = null
    private var dismissed: AbstractContainerScreen<*>? = null

    fun bind(screen: AbstractContainerScreen<*>) {
        bound = screen
        ScreenEvents.remove(screen).register {
            if (bound === screen) bound = null
            if (dismissed === screen) dismissed = null
        }
    }

    fun shows(screen: AbstractContainerScreen<*>): Boolean = screen === bound && screen !== dismissed

    fun dismiss(screen: AbstractContainerScreen<*>) {
        if (screen === bound) dismissed = screen
    }

    fun clear() {
        bound = null
        dismissed = null
    }
}

internal object ContainerOverlays {
    const val TOP_BAR = 22
    const val MARGIN = 8
    private const val VANILLA_LABEL = "vanilla view"
    private val overlays = mutableListOf<ContainerOverlay>()

    fun register(overlay: ContainerOverlay) {
        if (overlay !in overlays) overlays += overlay
    }

    fun covering(screen: AbstractContainerScreen<*>): ContainerOverlay? = overlays.firstOrNull { it.covers(screen) }

    fun captureInput(
        screen: AbstractContainerScreen<*>, overlay: ContainerOverlay, onClick: (OverlayClick) -> Unit, onScroll: (Double) -> Unit,
    ) {
        val presses = OverlayPresses()
        ScreenMouseEvents.allowMouseClick(screen).register { _, event ->
            if (!presses.press(event.button(), overlay.covers(screen))) return@register true
            val button = when (event.button()) {
                InputConstants.MOUSE_BUTTON_LEFT -> OverlayButton.LEFT
                InputConstants.MOUSE_BUTTON_RIGHT -> OverlayButton.RIGHT
                else -> null
            }
            if (button != null) onClick(OverlayClick(event.x().roundToInt(), event.y().roundToInt(), button, event.hasShiftDown()))
            false
        }
        ScreenMouseEvents.allowMouseRelease(screen).register { _, event -> !presses.release(event.button()) }
        ScreenMouseEvents.allowMouseDrag(screen).register { _, event, _, _ -> !presses.owns(event.button()) }
        ScreenMouseEvents.allowMouseScroll(screen).register { _, _, _, _, vertical ->
            if (!overlay.covers(screen)) return@register true
            onScroll(vertical)
            false
        }
    }

    fun clickSlot(screen: AbstractContainerScreen<*>, slot: Int, button: OverlayButton, input: ContainerInput = ContainerInput.PICKUP) {
        val client = Minecraft.getInstance()
        val player = client.player ?: return
        client.gameMode?.handleContainerInput(screen.menu.containerId, slot, button.containerButton, input, player)
    }

    fun drawFrame(graphics: GuiGraphicsExtractor, screen: AbstractContainerScreen<*>, title: String, hint: String, mouseX: Int, mouseY: Int) {
        val font = Minecraft.getInstance().font
        graphics.fill(0, 0, screen.width, screen.height, UiTheme.scrim)
        graphics.fill(0, 0, screen.width, TOP_BAR, UiTheme.panel)
        val buttonX = vanillaButtonX(screen)
        val shownTitle = font.plainSubstrByWidth(title, (buttonX - 2 * MARGIN).coerceAtLeast(0))
        graphics.text(font, shownTitle, MARGIN, 7, UiTheme.text, false)
        val hintX = MARGIN + font.width(shownTitle) + 8
        if (hintX + font.width(hint) < buttonX - MARGIN) graphics.text(font, hint, hintX, 7, UiTheme.muted, false)
        val hovered = hitsVanillaButton(screen, mouseX, mouseY)
        graphics.fill(buttonX, 4, screen.width - MARGIN, TOP_BAR - 4, if (hovered) UiTheme.hover else UiTheme.raised)
        graphics.text(font, VANILLA_LABEL, buttonX + 5, 7, if (hovered) UiTheme.text else UiTheme.secondary, false)
    }

    fun hitsVanillaButton(screen: AbstractContainerScreen<*>, x: Int, y: Int): Boolean =
        y in 4 until TOP_BAR - 4 && x in vanillaButtonX(screen) until screen.width - MARGIN

    private fun vanillaButtonX(screen: AbstractContainerScreen<*>): Int =
        screen.width - MARGIN - Minecraft.getInstance().font.width(VANILLA_LABEL) - 10
}
