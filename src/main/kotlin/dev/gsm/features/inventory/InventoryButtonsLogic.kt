package dev.gsm.features.inventory

import dev.gsm.util.ContainerPanelBounds
import dev.gsm.util.JsonFiles
import kotlinx.serialization.Serializable
import java.nio.file.Path

@Serializable
internal enum class ButtonAnchor(val right: Boolean, val bottom: Boolean) {
    TOP_LEFT(false, false),
    TOP_RIGHT(true, false),
    BOTTOM_LEFT(false, true),
    BOTTOM_RIGHT(true, true),
}

@Serializable
internal data class InventoryButton(
    val x: Int,
    val y: Int,
    val anchor: ButtonAnchor = ButtonAnchor.TOP_LEFT,
    val icon: String = InventoryButtonsLogic.DEFAULT_ICON,
    val command: String = "",
) {
    val runnable: Boolean get() = command.isNotBlank()
}

@Serializable
internal data class InventoryButtonFile(val buttons: List<InventoryButton> = emptyList())

internal object InventoryButtonsLogic {
    const val SIZE = 18
    const val DEFAULT_ICON = "barrier"
    const val MAX_BUTTONS = 64
    const val MAX_COMMAND_LENGTH = 256
    private const val MAX_OFFSET = 4096

    data class Frame(val left: Int, val top: Int, val width: Int, val height: Int) {
        val centerX: Int get() = left + width / 2
        val centerY: Int get() = top + height / 2
    }

    data class Box(val x: Int, val y: Int) {
        val bounds get() = ContainerPanelBounds(x, y, SIZE, SIZE)

        fun contains(px: Int, py: Int): Boolean = px in x until x + SIZE && py in y until y + SIZE
    }

    fun box(button: InventoryButton, frame: Frame): Box = Box(
        (if (button.anchor.right) frame.left + frame.width else frame.left) + button.x,
        (if (button.anchor.bottom) frame.top + frame.height else frame.top) + button.y,
    )

    fun canPlace(box: Box, frame: Frame, occupied: List<ContainerPanelBounds>): Boolean =
        !box.bounds.intersects(ContainerPanelBounds(frame.left, frame.top, frame.width, frame.height)) && occupied.none(box.bounds::intersects)

    fun placed(button: InventoryButton, frame: Frame, boxX: Int, boxY: Int): InventoryButton {
        val right = boxX + SIZE / 2 > frame.centerX
        val bottom = boxY + SIZE / 2 > frame.centerY
        val anchor = ButtonAnchor.entries.first { it.right == right && it.bottom == bottom }
        val originX = if (right) frame.left + frame.width else frame.left
        val originY = if (bottom) frame.top + frame.height else frame.top
        return button.copy(
            x = (boxX - originX).coerceIn(-MAX_OFFSET, MAX_OFFSET),
            y = (boxY - originY).coerceIn(-MAX_OFFSET, MAX_OFFSET),
            anchor = anchor,
        )
    }

    fun snap(value: Int, grid: Int = 2): Int = Math.floorDiv(value, grid) * grid

    fun hit(buttons: List<InventoryButton>, frame: Frame, px: Int, py: Int): Int? =
        buttons.indices.lastOrNull { box(buttons[it], frame).contains(px, py) }

    fun cleanCommand(raw: String): String =
        raw.filterNot(Char::isISOControl).trim().trimStart('/').trim().take(MAX_COMMAND_LENGTH)

    fun cleanIcon(raw: String): String = raw.trim().lowercase().ifEmpty { DEFAULT_ICON }
}

internal class InventoryButtonStore(private val path: Path) {
    fun load(): List<InventoryButton> = JsonFiles.readRecoverable(path) { content, _ ->
        JsonFiles.prettyJson.decodeFromString<InventoryButtonFile>(content).buttons.take(InventoryButtonsLogic.MAX_BUTTONS)
    }.orEmpty()

    fun save(buttons: List<InventoryButton>) {
        val content = buttons.takeIf { it.isNotEmpty() }?.let { JsonFiles.prettyJson.encodeToString(InventoryButtonFile(it)) }
        JsonFiles.writeOrDelete(path, "gsm-inventory-buttons-", content)
    }
}

internal class InventoryButtonDraft(saved: List<InventoryButton>) {
    val buttons = saved.toMutableList()

    fun close(save: Boolean, write: (List<InventoryButton>) -> Boolean) = !save || write(buttons.toList())
}
