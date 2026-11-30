package dev.gsm.features.general.profileviewer

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull

internal enum class Skill(val label: String, val cosmetic: Boolean = false) {
    FARMING("farming"),
    MINING("mining"),
    COMBAT("combat"),
    FORAGING("foraging"),
    FISHING("fishing"),
    ENCHANTING("enchanting"),
    ALCHEMY("alchemy"),
    TAMING("taming"),
    CARPENTRY("carpentry"),
    HUNTING("hunting"),
    RUNECRAFTING("runecrafting", cosmetic = true),
    SOCIAL("social", cosmetic = true);

    val apiKey: String get() = "SKILL_$name"
    val capKey: String get() = name.lowercase()
}

internal enum class Slayer(val key: String, val label: String, val tiers: Int) {
    ZOMBIE("zombie", "revenant", 5),
    SPIDER("spider", "tarantula", 5),
    WOLF("wolf", "sven", 4),
    ENDERMAN("enderman", "voidgloom", 4),
    BLAZE("blaze", "inferno", 4),
    VAMPIRE("vampire", "riftstalker", 5),
}

internal enum class DungeonClass(val key: String) {
    HEALER("healer"),
    MAGE("mage"),
    BERSERK("berserk"),
    ARCHER("archer"),
    TANK("tank"),
}

internal enum class InventoryKind(val label: String, val apiKey: String) {
    INVENTORY("inventory", "inv_contents"),
    ARMOR("armor", "inv_armor"),
    EQUIPMENT("equipment", "equipment_contents"),
    WARDROBE("wardrobe", "wardrobe_contents"),
    ENDER_CHEST("ender chest", "ender_chest_contents"),
    BACKPACKS("backpacks", "backpack_contents"),
    ACCESSORIES("accessories", "talisman_bag"),
    VAULT("vault", "personal_vault_contents"),
}

internal data class SlayerStats(val xp: Double, val kills: List<Int>)

internal data class FloorStats(
    val master: Boolean,
    val floor: Int,
    val completions: Int,
    val fastestMs: Long?,
    val fastestSMs: Long?,
    val fastestSPlusMs: Long?,
) {
    val label: String get() = when {
        master -> "m$floor"
        floor == 0 -> "entrance"
        else -> "f$floor"
    }
}

internal data class DungeonStats(
    val catacombsXp: Double,
    val classXp: Map<DungeonClass, Double>,
    val selectedClass: DungeonClass?,
    val secrets: Long?,
    val floors: List<FloorStats>,
)

internal data class PetStats(
    val type: String,
    val tier: String,
    val xp: Double,
    val active: Boolean,
    val heldItem: String?,
    val skin: String?,
)

internal data class ProfileData(
    val profileId: String,
    val cuteName: String,
    val gameMode: String?,
    val selected: Boolean,
    val skyBlockLevel: Double?,
    val purse: Double?,
    val bank: Double?,
    val skillXp: Map<Skill, Double>?,
    val farmingCapBonus: Int,
    val tamingCapBonus: Int,
    val hotmXp: Double?,
    val magicalPower: Int?,
    val slayers: Map<Slayer, SlayerStats>,
    val dungeons: DungeonStats?,
    val collections: Map<String, Long>?,
    val inventories: Map<InventoryKind, List<String>>,
    val wardrobeEquippedSlot: Int?,
    val sacks: Map<String, Long>,
    val pets: List<PetStats>,
) {
    val label: String get() = listOfNotNull(cuteName.lowercase(), gameMode?.let(ProfileParser::gameModeLabel)).joinToString(" ")
}

internal object ProfileParser {
    fun profiles(root: JsonObject, uuid: String): List<ProfileData> {
        val member = uuid.replace("-", "").lowercase()
        return (root["profiles"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let { profile -> profile(profile, member) } }
            .sortedByDescending { it.selected }
    }

    fun gameModeLabel(mode: String): String? = when (mode) {
        "ironman" -> "ironman"
        "island" -> "stranded"
        "bingo" -> "bingo"
        else -> null
    }

    private fun profile(profile: JsonObject, memberId: String): ProfileData? {
        val members = profile.obj("members") ?: return null
        val member = members.obj(memberId) ?: return null
        val playerData = member.obj("player_data")
        val inventory = member.obj("inventory")
        return ProfileData(
            profileId = profile.text("profile_id") ?: return null,
            cuteName = profile.text("cute_name") ?: "profile",
            gameMode = profile.text("game_mode"),
            selected = (profile["selected"] as? JsonPrimitive)?.booleanOrNull == true,
            skyBlockLevel = member.obj("leveling")?.number("experience")?.let { it / 100.0 },
            purse = member.obj("currencies")?.number("coin_purse"),
            bank = profile.obj("banking")?.number("balance"),
            skillXp = playerData?.obj("experience")?.let { experience ->
                Skill.entries.associateWith { experience.number(it.apiKey) ?: 0.0 }
            },
            farmingCapBonus = member.obj("jacobs_contest")?.obj("perks")?.number("farming_level_cap")?.toInt() ?: 0,
            tamingCapBonus = (member.obj("pets_data")?.obj("pet_care")?.get("pet_types_sacrificed") as? JsonArray)?.size ?: 0,
            hotmXp = member.obj("mining_core")?.number("experience"),
            magicalPower = member.obj("accessory_bag_storage")?.number("highest_magical_power")?.toInt(),
            slayers = slayers(member.obj("slayer")?.obj("slayer_bosses")),
            dungeons = member.obj("dungeons")?.let(::dungeons),
            collections = collections(members),
            inventories = inventory?.let(::inventories).orEmpty(),
            wardrobeEquippedSlot = inventory?.number("wardrobe_equipped_slot")?.toInt()?.takeIf { it > 0 },
            sacks = inventory?.obj("sacks_counts")?.entries?.mapNotNull { (id, count) ->
                (count as? JsonPrimitive)?.doubleOrNull?.toLong()?.takeIf { it > 0 }?.let { id to it }
            }?.toMap().orEmpty(),
            pets = (member.obj("pets_data")?.get("pets") as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let(::pet) },
        )
    }

    private fun slayers(bosses: JsonObject?): Map<Slayer, SlayerStats> = Slayer.entries.mapNotNull { slayer ->
        val boss = bosses?.obj(slayer.key) ?: return@mapNotNull null
        val kills = (0 until slayer.tiers).map { tier -> boss.number("boss_kills_tier_$tier")?.toInt() ?: 0 }
        slayer to SlayerStats(boss.number("xp") ?: 0.0, kills)
    }.toMap()

    private fun dungeons(dungeons: JsonObject): DungeonStats? {
        val types = dungeons.obj("dungeon_types") ?: return null
        val classes = dungeons.obj("player_classes")
        return DungeonStats(
            catacombsXp = types.obj("catacombs")?.number("experience") ?: 0.0,
            classXp = DungeonClass.entries.associateWith { classes?.obj(it.key)?.number("experience") ?: 0.0 },
            selectedClass = dungeons.text("selected_dungeon_class")?.let { key -> DungeonClass.entries.firstOrNull { it.key == key } },
            secrets = dungeons.number("secrets")?.toLong(),
            floors = floors(types.obj("catacombs"), master = false) + floors(types.obj("master_catacombs"), master = true),
        )
    }

    private fun floors(type: JsonObject?, master: Boolean): List<FloorStats> {
        if (type == null) return emptyList()
        val completions = type.obj("tier_completions")
        val fastest = type.obj("fastest_time")
        val fastestS = type.obj("fastest_time_s")
        val fastestSPlus = type.obj("fastest_time_s_plus")
        val floors = listOfNotNull(completions, fastest).flatMap { it.keys }.mapNotNull(String::toIntOrNull).toSortedSet()
        return floors.filter { !master || it > 0 }.map { floor ->
            val key = floor.toString()
            FloorStats(
                master = master,
                floor = floor,
                completions = completions?.number(key)?.toInt() ?: 0,
                fastestMs = fastest?.millis(key),
                fastestSMs = fastestS?.millis(key),
                fastestSPlusMs = fastestSPlus?.millis(key),
            )
        }
    }

    private fun collections(members: JsonObject): Map<String, Long>? {
        val perMember = members.values.mapNotNull { (it as? JsonObject)?.obj("collection") }
        if (perMember.isEmpty()) return null
        val totals = HashMap<String, Long>()
        for (collection in perMember) {
            for ((id, amount) in collection) {
                val count = (amount as? JsonPrimitive)?.doubleOrNull?.toLong() ?: continue
                totals.merge(id, count, Long::plus)
            }
        }
        return totals
    }

    private fun inventories(inventory: JsonObject): Map<InventoryKind, List<String>> = InventoryKind.entries.mapNotNull { kind ->
        val encoded = when (kind) {
            InventoryKind.BACKPACKS -> inventory.obj(kind.apiKey)?.entries
                ?.sortedBy { (slot, _) -> slot.toIntOrNull() ?: Int.MAX_VALUE }
                ?.mapNotNull { (_, value) -> (value as? JsonObject)?.text("data") }
            InventoryKind.ACCESSORIES -> listOfNotNull(inventory.obj("bag_contents")?.obj(kind.apiKey)?.text("data"))
            else -> listOfNotNull(inventory.obj(kind.apiKey)?.text("data"))
        }
        encoded?.takeIf { it.isNotEmpty() }?.let { kind to it }
    }.toMap()

    private fun pet(pet: JsonObject): PetStats? = PetStats(
        type = pet.text("type") ?: return null,
        tier = pet.text("tier") ?: "COMMON",
        xp = pet.number("exp") ?: 0.0,
        active = (pet["active"] as? JsonPrimitive)?.booleanOrNull == true,
        heldItem = pet.text("heldItem"),
        skin = pet.text("skin"),
    )

    private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank)

    private fun JsonObject.number(key: String): Double? = (this[key] as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() }

    private fun JsonObject.millis(key: String): Long? = number(key)?.toLong()?.takeIf { it > 0 }

    private fun JsonArray?.orEmpty(): List<JsonElement> = this ?: emptyList()
}
