package dev.gsm.features.inventory

import dev.gsm.core.config.ConfigManager
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

internal object QuickNavMigration {
    const val ROW_KEY = "quick_nav_row"
    private const val PER_ROW = 7
    private const val SLOTS = PER_ROW * 2
    private const val TAB_SIZE = 22
    private const val TAB_PITCH = 25
    private const val EDGE = 2

    private val defaults = listOf(
        "nether_star /sbmenu", "diamond_sword /skills", "painting /collection", "bone /pets", "leather_chestplate /wardrobe",
        "armor_stand /eq", "ender_chest /storage", "gold_block /ah", "emerald /bz", "crafting_table /craft", "bundle /sacks",
        "player_head /loadout",
    )

    fun row(settings: Map<String, JsonElement>): JsonArray = JsonArray(List(SLOTS) { index ->
        settings["button_${index + 1}"] ?: JsonPrimitive(defaults.getOrElse(index) { "" })
    })

    fun buttons(row: JsonElement?): List<InventoryButton> = (row as? JsonArray).orEmpty().take(SLOTS).mapIndexedNotNull { index, slot ->
        val text = (slot as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
        val split = text.indexOfFirst(Char::isWhitespace)
        if (split <= 0) return@mapIndexedNotNull null
        val top = index < PER_ROW
        InventoryButtonsLogic.clean(InventoryButton(
            x = EDGE + index % PER_ROW * TAB_PITCH,
            y = if (top) -TAB_SIZE - EDGE else EDGE,
            anchor = if (top) ButtonAnchor.TOP_LEFT else ButtonAnchor.BOTTOM_LEFT,
            icon = text.take(split),
            command = text.substring(split),
            size = TAB_SIZE,
        )).takeIf(InventoryButton::runnable)
    }

    fun merged(row: List<InventoryButton>, own: List<InventoryButton>): List<InventoryButton> {
        val commands = own.mapTo(HashSet()) { it.command.lowercase() }
        return row.filter { it.command.lowercase() !in commands }.take(InventoryButtonsLogic.MAX_BUTTONS - own.size) + own
    }

    fun migration(buttons: () -> List<InventoryButton>, save: (List<InventoryButton>) -> Boolean) =
        ConfigManager.RetiredMigration(InventoryButtons) { retired ->
            val row = buttons(retired[ROW_KEY])
            if (row.isNotEmpty() && save(merged(row, buttons()))) setOf(ROW_KEY) else emptySet()
        }
}
