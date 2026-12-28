package dev.gsm.features.dungeons

import dev.gsm.util.stripFormatting
import kotlin.math.roundToInt

internal object SecretWaypointLogic {
    enum class SecretType(val label: String) {
        CHEST("Chest"),
        ITEM("Item"),
        BAT("Bat"),
        LEVER("Lever"),
        ESSENCE("Wither Essence"),
        REDSTONE_KEY("Redstone Key"),
        FAIRY_SOUL("Fairy Soul"),
    }

    const val ALREADY_SEARCHED = "This chest has already been searched!"
    const val FAIRY_SOUL_TEXTURE = "b96923ad247310007f6ae5d326d847ad53864cf16c3565a181dc8e6b20be2387"
    private val secretBatMaxHealths = setOf(100f, 200f, 400f, 800f)
    private val witherEssenceOwners = setOf("2865274b-3097-394e-8149-ec629c72d850", "e0f3e929-869e-3dca-9504-54c666ee6f23")
    private const val REDSTONE_KEY_OWNER = "fed95410-aba1-39df-9b95-1d4f361eb66e"
    private val secretItems = listOf(
        "Decoy", "Inflatable Jerry", "Spirit Leap", "Trap", "Training Weights", "Defuse Kit", "Dungeon Chest Key",
        "Treasure Talisman", "Revive Stone", "Architect's First Draft", "Secret Dye", "Candycomb",
    )
    private val healingPotion = Regex("""\bHeal(?:ing|th)(?: Potion)? (?:VIII|8)\b""", RegexOption.IGNORE_CASE)

    data class SecretRoom(val tiles: Set<RoomTile>, val type: RoomType?) {
        val minX get() = tiles.minOf(RoomTile::minX)
        val minZ get() = tiles.minOf(RoomTile::minZ)
        val maxX get() = tiles.maxOf(RoomTile::maxX)
        val maxZ get() = tiles.maxOf(RoomTile::maxZ)
        val hasSecrets get() = type != RoomType.PUZZLE && type != RoomType.ENTRANCE && type != RoomType.FAIRY && type != RoomType.BLOOD

        fun includes(blockX: Int, blockZ: Int) = RoomTile.at(blockX, blockZ) in tiles
    }

    fun currentRoom(tile: RoomTile, mapRooms: List<DungeonMapRoom>, unmappedTiles: Set<RoomTile> = setOf(tile)): SecretRoom {
        val mapped = mapRooms.firstOrNull { DungeonMapCell(tile.x, tile.z) in it.cells }
            ?.takeIf { it.type != RoomType.EMPTY && it.type != RoomType.UNEXPLORED }
            ?: return SecretRoom(unmappedTiles, null)
        return SecretRoom(mapped.cells.mapTo(mutableSetOf()) { RoomTile(it.x, it.y) }, mapped.type)
    }

    fun labelWithDistance(label: String, distance: Double): String = "$label ${distance.roundToInt()}m"

    fun skullType(ownerId: String?, textureHash: String? = null): SecretType? = when {
        ownerId in witherEssenceOwners -> SecretType.ESSENCE
        ownerId == REDSTONE_KEY_OWNER -> SecretType.REDSTONE_KEY
        isFairySoulTexture(textureHash) -> SecretType.FAIRY_SOUL
        else -> null
    }

    fun isFairySoulTexture(textureHash: String?): Boolean =
        textureHash != null && textureHash.equals(FAIRY_SOUL_TEXTURE, ignoreCase = true)

    fun supportsAdaptiveBox(type: SecretType): Boolean =
        type == SecretType.ESSENCE || type == SecretType.REDSTONE_KEY

    fun isSecretBat(maxHealth: Float): Boolean = maxHealth in secretBatMaxHealths

    fun isSecretItem(displayName: String): Boolean {
        val name = stripFormatting(displayName).trim()
        return secretItems.any { name.contains(it, ignoreCase = true) } || healingPotion.containsMatchIn(name)
    }

    class CollectedSecrets(private val searchedWindowTicks: Long = 20) {
        private val collected = mutableSetOf<Long>()
        private var lastChest: Long? = null
        private var lastChestTick = 0L

        operator fun contains(position: Long) = position in collected

        fun collect(position: Long) {
            collected.add(position)
        }

        fun chestUsed(position: Long, tick: Long) {
            lastChest = position
            lastChestTick = tick
        }

        fun onChat(message: String, tick: Long): Boolean {
            val chest = lastChest ?: return false
            if (message != ALREADY_SEARCHED || tick - lastChestTick !in 0..searchedWindowTicks) return false
            lastChest = null
            return collected.add(chest)
        }

        fun clear() {
            collected.clear()
            lastChest = null
            lastChestTick = 0
        }
    }
}
