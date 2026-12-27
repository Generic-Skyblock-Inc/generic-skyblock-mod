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
}

@Serializable
internal data class StoredEquipment(
    val normal: Map<Int, JsonElement> = emptyMap(),
    val rift: Map<Int, JsonElement> = emptyMap(),
) {
    init {
        require(normal.keys.all { it in 0 until EquipmentSlotsLogic.SLOT_COUNT }) { "Equipment slot out of range" }
        require(rift.keys.all { it in 0 until EquipmentSlotsLogic.SLOT_COUNT }) { "Rift equipment slot out of range" }
    }

    fun forRealm(realm: EquipmentRealm): Map<Int, JsonElement> = when (realm) {
        EquipmentRealm.NORMAL -> normal
        EquipmentRealm.RIFT -> rift
    }

    fun withRealm(realm: EquipmentRealm, items: Map<Int, JsonElement>): StoredEquipment = when (realm) {
        EquipmentRealm.NORMAL -> copy(normal = items)
        EquipmentRealm.RIFT -> copy(rift = items)
    }

    fun isEmpty(): Boolean = normal.isEmpty() && rift.isEmpty()
}

internal object EquipmentSlotsLogic {
    const val SLOT_COUNT = 4
    const val SLOT_STEP = 18
    const val SLOT_INNER = 16
    const val PANEL_BORDER = 7
    const val PANEL_GAP = 2
    const val PANEL_WIDTH = PANEL_BORDER + SLOT_STEP + PANEL_BORDER
    const val PANEL_HEIGHT = PANEL_BORDER + SLOT_COUNT * SLOT_STEP + PANEL_BORDER
    const val MIN_MENU_ROWS = 5
    const val COMMAND = "equipment"
    const val MENU_TITLE = "Your Equipment and Stats"
    val MENU_SLOTS = listOf(10, 19, 28, 37)

    data class FrameSlice(val dx: Int, val dy: Int, val u: Int, val v: Int, val width: Int, val height: Int)

    data class SlotBox(val index: Int, val frameX: Int, val frameY: Int, val itemX: Int, val itemY: Int) {
        val bounds: ContainerPanelBounds get() = ContainerPanelBounds(frameX, frameY, SLOT_STEP, SLOT_STEP)

        fun contains(px: Int, py: Int): Boolean = px in frameX until frameX + SLOT_STEP && py in frameY until frameY + SLOT_STEP
    }

    data class Layout(val panel: ContainerPanelBounds, val slots: List<SlotBox>) {
        fun slotAt(px: Int, py: Int): SlotBox? = slots.firstOrNull { it.contains(px, py) }
    }

    val FRAME_SLICES = listOf(
        FrameSlice(0, 0, 0, 0, PANEL_BORDER, PANEL_BORDER),
        FrameSlice(PANEL_BORDER, 0, PANEL_BORDER, 0, SLOT_STEP, PANEL_BORDER),
        FrameSlice(PANEL_BORDER + SLOT_STEP, 0, 169, 0, PANEL_BORDER, PANEL_BORDER),
        FrameSlice(0, PANEL_BORDER, 0, PANEL_BORDER, PANEL_BORDER, SLOT_COUNT * SLOT_STEP),
        FrameSlice(PANEL_BORDER + SLOT_STEP, PANEL_BORDER, 169, 83, PANEL_BORDER, SLOT_COUNT * SLOT_STEP),
        FrameSlice(0, PANEL_BORDER + SLOT_COUNT * SLOT_STEP, 0, 159, PANEL_BORDER, PANEL_BORDER),
        FrameSlice(PANEL_BORDER, PANEL_BORDER + SLOT_COUNT * SLOT_STEP, PANEL_BORDER, 159, SLOT_STEP, PANEL_BORDER),
        FrameSlice(PANEL_BORDER + SLOT_STEP, PANEL_BORDER + SLOT_COUNT * SLOT_STEP, 169, 159, PANEL_BORDER, PANEL_BORDER),
    )

    fun isEquipmentMenu(title: String): Boolean = stripFormatting(title).trim().equals(MENU_TITLE, ignoreCase = true)

    fun realmFor(island: SkyBlockIsland): EquipmentRealm? = when (island) {
        SkyBlockIsland.RIFT -> EquipmentRealm.RIFT
        SkyBlockIsland.UNKNOWN -> null
        else -> EquipmentRealm.NORMAL
    }

    fun isEmptyPlaceholder(emptyStack: Boolean, skyBlockId: String?, stainedGlassPane: Boolean, displayName: String): Boolean {
        if (emptyStack) return true
        if (skyBlockId != null) return false
        if (stainedGlassPane) return true
        return cleanText(displayName).startsWith("Empty", ignoreCase = true)
    }

    fun layout(
        leftPos: Int,
        topPos: Int,
        screenWidth: Int,
        screenHeight: Int,
        recipeBookOpen: Boolean,
    ): Layout? {
        if (recipeBookOpen) return null
        val panelX = leftPos - PANEL_WIDTH - PANEL_GAP
        val panelY = topPos
        if (panelX < 0 || panelY < 0 || panelX + PANEL_WIDTH > screenWidth || panelY + PANEL_HEIGHT > screenHeight) return null
        val slots = List(SLOT_COUNT) { index ->
            val frameX = panelX + PANEL_BORDER
            val frameY = panelY + PANEL_BORDER + index * SLOT_STEP
            SlotBox(index, frameX, frameY, frameX + 1, frameY + 1)
        }
        return Layout(ContainerPanelBounds(panelX, panelY, PANEL_WIDTH, PANEL_HEIGHT), slots)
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
