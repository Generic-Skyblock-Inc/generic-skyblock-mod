package dev.gsm.features.inventory

import dev.gsm.util.ContainerPanelBounds
import dev.gsm.util.JsonFiles
import dev.gsm.util.stripFormatting
import kotlinx.serialization.Serializable
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.file.Path
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.math.abs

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
    val size: Int = InventoryButtonsLogic.SIZE,
    val label: String = "",
    val menu: String = "",
) {
    val runnable: Boolean get() = command.isNotBlank()
    val side: Int get() = size.coerceIn(InventoryButtonsLogic.MIN_SIZE, InventoryButtonsLogic.MAX_SIZE)
    val textOnly: Boolean get() = label.isNotBlank() && icon == InventoryButtonsLogic.DEFAULT_ICON
}

@Serializable
internal data class InventoryButtonFile(val buttons: List<InventoryButton> = emptyList())

internal object InventoryButtonsLogic {
    const val SIZE = 18
    const val MIN_SIZE = 12
    const val MAX_SIZE = 64
    const val GAP = 2
    const val DEFAULT_ICON = "barrier"
    const val MAX_BUTTONS = 64
    const val MAX_COMMAND_LENGTH = 256
    const val MAX_ICON_LENGTH = 64
    const val MAX_LABEL_LENGTH = 16
    const val MAX_MENU_LENGTH = 48
    private const val MAX_OFFSET = 4096
    private const val SNAP_DISTANCE = 3
    private const val CORNER = 4
    private const val FREE_SPOT_STEPS = 24
    private val spotDirections = listOf(0 to 1, 1 to 0, 0 to -1, -1 to 0)

    data class Frame(val left: Int, val top: Int, val width: Int, val height: Int) {
        val centerX: Int get() = left + width / 2
        val centerY: Int get() = top + height / 2
        val bounds get() = ContainerPanelBounds(left, top, width, height)
    }

    data class Box(val x: Int, val y: Int, val side: Int = SIZE) {
        val right: Int get() = x + side
        val bottom: Int get() = y + side
        val bounds get() = ContainerPanelBounds(x, y, side, side)

        fun contains(px: Int, py: Int): Boolean = px in x until right && py in y until bottom

        fun onScreen(width: Int, height: Int): Boolean = x >= 0 && y >= 0 && right <= width && bottom <= height
    }

    data class Span(val start: Int, val end: Int, val gap: Int = 0)

    data class Merged(val buttons: List<InventoryButton>, val added: Int, val skipped: Int)

    fun box(button: InventoryButton, frame: Frame): Box = Box(
        (if (button.anchor.right) frame.left + frame.width else frame.left) + button.x,
        (if (button.anchor.bottom) frame.top + frame.height else frame.top) + button.y,
        button.side,
    )

    fun canPlace(box: Box, frame: Frame, occupied: List<ContainerPanelBounds>): Boolean =
        !box.bounds.intersects(frame.bounds) && occupied.none(box.bounds::intersects)

    fun placed(button: InventoryButton, frame: Frame, box: Box): InventoryButton =
        placed(button.copy(size = box.side), frame, box.x, box.y)

    fun placed(button: InventoryButton, frame: Frame, boxX: Int, boxY: Int): InventoryButton {
        val right = boxX + button.side / 2 > frame.centerX
        val bottom = boxY + button.side / 2 > frame.centerY
        val anchor = ButtonAnchor.entries.first { it.right == right && it.bottom == bottom }
        val originX = if (right) frame.left + frame.width else frame.left
        val originY = if (bottom) frame.top + frame.height else frame.top
        return button.copy(x = offset(boxX - originX), y = offset(boxY - originY), anchor = anchor)
    }

    fun snap(value: Int, grid: Int = 2): Int = Math.floorDiv(value, grid) * grid

    fun snapStart(start: Int, side: Int, spans: List<Span>): Int =
        nearest(start, spans.flatMap { listOf(it.start, it.end - side, it.end + it.gap, it.start - side - it.gap) }) ?: snap(start)

    fun corner(box: Box, px: Int, py: Int): ButtonAnchor? {
        fun near(distance: Int) = distance in -1 until CORNER
        return ButtonAnchor.entries.firstOrNull {
            near(if (it.right) box.right - 1 - px else px - box.x) && near(if (it.bottom) box.bottom - 1 - py else py - box.y)
        }
    }

    fun resized(box: Box, corner: ButtonAnchor, cornerX: Int, cornerY: Int, sides: List<Int> = emptyList()): Box {
        val width = if (corner.right) cornerX - box.x else box.right - cornerX
        val height = if (corner.bottom) cornerY - box.y else box.bottom - cornerY
        val dragged = maxOf(width, height)
        val side = (nearest(dragged, sides) ?: dragged).coerceIn(MIN_SIZE, MAX_SIZE)
        return Box(if (corner.right) box.x else box.right - side, if (corner.bottom) box.y else box.bottom - side, side)
    }

    fun freeSpot(box: Box, fits: (Box) -> Boolean): Box? {
        for (step in 1..FREE_SPOT_STEPS) {
            val distance = step * (box.side + GAP)
            spotDirections.map { (x, y) -> box.copy(x = box.x + x * distance, y = box.y + y * distance) }.firstOrNull(fits)?.let { return it }
        }
        return null
    }

    fun hit(buttons: List<InventoryButton>, frame: Frame, px: Int, py: Int): Int? =
        buttons.indices.lastOrNull { box(buttons[it], frame).contains(px, py) }

    fun showsIn(button: InventoryButton, title: String, inventory: Boolean, onlyInventory: Boolean): Boolean =
        if (button.menu.isBlank()) inventory || !onlyInventory else title.contains(button.menu, ignoreCase = true)

    fun merge(current: List<InventoryButton>, incoming: List<InventoryButton>, frame: Frame, width: Int, height: Int): Merged {
        val buttons = current.toMutableList()
        val taken = current.mapTo(mutableListOf()) { box(it, frame).bounds }
        for (button in incoming) {
            val box = box(button, frame)
            if (buttons.size >= MAX_BUTTONS || !box.onScreen(width, height) || !canPlace(box, frame, taken)) continue
            buttons += button
            taken += box.bounds
        }
        val added = buttons.size - current.size
        return Merged(buttons, added, incoming.size - added)
    }

    fun clean(button: InventoryButton): InventoryButton = button.copy(
        x = offset(button.x), y = offset(button.y), icon = cleanIcon(button.icon.take(MAX_ICON_LENGTH)), command = cleanCommand(button.command),
        size = button.side, label = cleanLabel(button.label), menu = cleanMenu(button.menu),
    )

    fun cleanCommand(raw: String): String =
        raw.filterNot(Char::isISOControl).trim().trimStart('/').trim().take(MAX_COMMAND_LENGTH)

    fun cleanIcon(raw: String): String = raw.trim().lowercase().ifEmpty { DEFAULT_ICON }

    fun cleanLabel(raw: String): String = cleanText(raw, MAX_LABEL_LENGTH)

    fun cleanMenu(raw: String): String = cleanText(raw, MAX_MENU_LENGTH)

    private fun cleanText(raw: String, length: Int): String =
        stripFormatting(raw).filterNot(Char::isISOControl).trim().take(length).trim()

    private fun offset(value: Int): Int = value.coerceIn(-MAX_OFFSET, MAX_OFFSET)

    private fun nearest(value: Int, candidates: List<Int>): Int? =
        candidates.minByOrNull { abs(it - value) }?.takeIf { abs(it - value) <= SNAP_DISTANCE }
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

internal object InventoryButtonShare {
    private const val PREFIX = "GSMB1:"
    private const val MAX_TEXT_LENGTH = 256 * 1024

    fun encode(buttons: List<InventoryButton>): String {
        val bytes = ByteArrayOutputStream()
        GZIPOutputStream(bytes).use { it.write(JsonFiles.compactJson.encodeToString(InventoryButtonFile(buttons)).encodeToByteArray()) }
        return PREFIX + Base64.getEncoder().encodeToString(bytes.toByteArray())
    }

    fun decode(text: String): List<InventoryButton> {
        if (text.length > MAX_TEXT_LENGTH) return emptyList()
        val input = text.trim()
        return try {
            val json = if (input.startsWith(PREFIX)) unpack(input.removePrefix(PREFIX)) else input
            JsonFiles.compactJson.decodeFromString<InventoryButtonFile>(json).buttons
                .map(InventoryButtonsLogic::clean).filter(InventoryButton::runnable).take(InventoryButtonsLogic.MAX_BUTTONS)
        } catch (_: IOException) {
            emptyList()
        } catch (_: IllegalArgumentException) {
            emptyList()
        }
    }

    private fun unpack(code: String): String {
        val bytes = GZIPInputStream(Base64.getDecoder().decode(code).inputStream()).use { it.readNBytes(MAX_TEXT_LENGTH + 1) }
        require(bytes.size <= MAX_TEXT_LENGTH) { "buttons are too big" }
        return bytes.decodeToString(throwOnInvalidSequence = true)
    }
}

internal class InventoryButtonDraft(saved: List<InventoryButton>) {
    val buttons = saved.toMutableList()
    private val undoSteps = ArrayDeque<List<InventoryButton>>()
    private val redoSteps = ArrayDeque<List<InventoryButton>>()
    private var lastGroup: Any? = null
    val canUndo: Boolean get() = undoSteps.isNotEmpty()
    val canRedo: Boolean get() = redoSteps.isNotEmpty()

    fun change(group: Any? = null, edit: MutableList<InventoryButton>.() -> Unit) {
        val before = buttons.toList()
        buttons.edit()
        if (buttons == before) return
        redoSteps.clear()
        if (group == null || group != lastGroup) {
            undoSteps += before
            if (undoSteps.size > MAX_STEPS) undoSteps.removeFirst()
        }
        lastGroup = group
    }

    fun undo(): Boolean = step(undoSteps, redoSteps)

    fun redo(): Boolean = step(redoSteps, undoSteps)

    fun close(save: Boolean, write: (List<InventoryButton>) -> Boolean) = !save || write(buttons.toList())

    private fun step(from: ArrayDeque<List<InventoryButton>>, to: ArrayDeque<List<InventoryButton>>): Boolean {
        val target = from.removeLastOrNull() ?: return false
        to += buttons.toList()
        buttons.clear()
        buttons += target
        lastGroup = null
        return true
    }

    private companion object {
        const val MAX_STEPS = 100
    }
}
