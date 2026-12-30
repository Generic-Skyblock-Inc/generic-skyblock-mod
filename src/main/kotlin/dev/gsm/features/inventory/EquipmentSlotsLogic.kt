package dev.gsm.features.inventory

import dev.gsm.core.config.GsmPaths
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.util.ContainerPanelBounds
import dev.gsm.util.JsonFiles
import dev.gsm.util.cleanText
import dev.gsm.util.stripFormatting
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.charset.CharacterCodingException
import java.nio.file.Path
import java.util.UUID

internal enum class EquipmentRealm {
    NORMAL,
    RIFT,
    SAFARI,
}

@Serializable
internal data class StoredEquipment(
    val normal: Map<Int, JsonElement> = emptyMap(),
    val rift: Map<Int, JsonElement> = emptyMap(),
    val safari: Map<Int, JsonElement> = emptyMap(),
) {
    init {
        require(normal.keys.all { it in 0 until EquipmentSlotsLogic.SLOT_COUNT }) { "Equipment slot out of range" }
        require(rift.keys.all { it in 0 until EquipmentSlotsLogic.SLOT_COUNT }) { "Rift equipment slot out of range" }
        require(safari.keys.all { it in 0 until EquipmentSlotsLogic.SLOT_COUNT }) { "Safari equipment slot out of range" }
    }

    fun forRealm(realm: EquipmentRealm): Map<Int, JsonElement> = when (realm) {
        EquipmentRealm.NORMAL -> normal
        EquipmentRealm.RIFT -> rift
        EquipmentRealm.SAFARI -> safari
    }

    fun withRealm(realm: EquipmentRealm, items: Map<Int, JsonElement>): StoredEquipment = when (realm) {
        EquipmentRealm.NORMAL -> copy(normal = items)
        EquipmentRealm.RIFT -> copy(rift = items)
        EquipmentRealm.SAFARI -> copy(safari = items)
    }

    fun isEmpty(): Boolean = normal.isEmpty() && rift.isEmpty() && safari.isEmpty()
}

internal object EquipmentSlotsLogic {
    const val SLOT_COUNT = 4
    const val SLOT_STEP = 18
    const val COLUMN_X = 76
    const val COLUMN_Y = 7
    const val OFFHAND_X = 77
    const val OFFHAND_Y = 62
    const val OCCUPIED_OFFHAND_X = 154
    const val NARROW_SCREEN_WIDTH = 379
    const val MIN_MENU_ROWS = 5
    const val COMMAND = "stats"
    private const val MENU_TITLE = "Stats & Equipment"
    private val wornSlots = listOf(10, 19, 28, 37)

    data class SlotBox(val index: Int, val frameX: Int, val frameY: Int, val itemX: Int, val itemY: Int) {
        val bounds: ContainerPanelBounds get() = ContainerPanelBounds(frameX, frameY, SLOT_STEP, SLOT_STEP)

        fun contains(px: Int, py: Int): Boolean = px in frameX until frameX + SLOT_STEP && py in frameY until frameY + SLOT_STEP
    }

    data class Layout(val panel: ContainerPanelBounds, val slots: List<SlotBox>) {
        fun slotAt(px: Int, py: Int): SlotBox? = slots.firstOrNull { it.contains(px, py) }
    }

    fun isEquipmentMenu(title: String): Boolean = when (WardrobeLogic.menu(title)) {
        WardrobeMenu.EQUIPMENT, WardrobeMenu.LOADOUTS -> true
        WardrobeMenu.ARMOR -> false
        null -> stripFormatting(title).trim().equals(MENU_TITLE, ignoreCase = true)
    }

    fun wornSlots(title: String, itemName: (Int) -> String): List<Int>? {
        if (WardrobeLogic.menu(title) != WardrobeMenu.EQUIPMENT) return wornSlots
        val set = WardrobeMenu.EQUIPMENT.equipSlots.indexOfFirst { WardrobeLogic.isEquippedButton(itemName(it)) }
        return if (set < 0) null else CustomWardrobeLogic.pieceSlots(set)
    }

    fun realmFor(island: SkyBlockIsland): EquipmentRealm? = when (island) {
        SkyBlockIsland.RIFT -> EquipmentRealm.RIFT
        SkyBlockIsland.CRITTER_SAFARI -> EquipmentRealm.SAFARI
        SkyBlockIsland.UNKNOWN -> null
        else -> EquipmentRealm.NORMAL
    }

    fun isEmptyPlaceholder(emptyStack: Boolean, skyBlockId: String?, stainedGlassPane: Boolean, displayName: String): Boolean {
        if (emptyStack) return true
        if (skyBlockId != null) return false
        if (stainedGlassPane) return true
        return cleanText(displayName).startsWith("Empty", ignoreCase = true)
    }

    fun layout(leftPos: Int, topPos: Int): Layout {
        val frameX = leftPos + COLUMN_X
        val top = topPos + COLUMN_Y
        val slots = List(SLOT_COUNT) { index ->
            val frameY = top + index * SLOT_STEP
            SlotBox(index, frameX, frameY, frameX + 1, frameY + 1)
        }
        return Layout(ContainerPanelBounds(frameX, top, SLOT_STEP, SLOT_COUNT * SLOT_STEP), slots)
    }
}

internal class EquipmentSlotsStore(private val path: Path) : ProfileData {
    constructor(paths: GsmPaths, uuid: UUID, profile: String) :
        this(paths.profileFile(uuid.toString(), profile, "equipment-slots", "equipment-slots"))

    private val logger = LoggerFactory.getLogger(EquipmentSlotsStore::class.java)
    private var loaded = false
    private var unreadable: Exception? = null
    private var dirty = false
    var data: StoredEquipment = StoredEquipment()
        private set

    fun load(): StoredEquipment {
        if (loaded) return data
        data = try {
            JsonFiles.readRecoverable(path) { content, _ ->
                JsonFiles.prettyJson.decodeFromString<StoredEquipment>(content)
            }.also { unreadable = null } ?: StoredEquipment()
        } catch (error: Exception) {
            when (error) {
                is IllegalArgumentException, is CharacterCodingException -> unreadable = null
                is IOException, is SecurityException -> unreadable = error
                else -> throw error
            }
            logger.warn("Could not read cached equipment slots", error)
            StoredEquipment()
        }
        loaded = true
        return data
    }

    fun update(realm: EquipmentRealm, items: Map<Int, JsonElement>): Boolean {
        if (!loaded) load()
        val next = data.withRealm(realm, items)
        if (next == data) return false
        data = next
        dirty = true
        flush()
        return true
    }

    override fun flush() {
        if (!dirty) return
        if (unreadable != null) return
        try {
            val content = if (data.isEmpty()) null else JsonFiles.prettyJson.encodeToString(data)
            JsonFiles.writeOrDelete(path, "gsm-equipment-slots-", content)
            dirty = false
        } catch (error: Exception) {
            if (error !is IOException && error !is SecurityException) throw error
            logger.warn("Could not save cached equipment slots", error)
        }
    }
}
