package dev.gsm.features.general.profileviewer

import dev.gsm.core.net.SkyBlockProfiles
import dev.gsm.util.obj
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull

internal enum class Skill(val label: String, val cosmetic: Boolean = false) {
    FARMING("Farming"),
    MINING("Mining"),
    COMBAT("Combat"),
    FORAGING("Foraging"),
    FISHING("Fishing"),
    ENCHANTING("Enchanting"),
    ALCHEMY("Alchemy"),
    TAMING("Taming"),
    CARPENTRY("Carpentry"),
    HUNTING("Hunting"),
    RUNECRAFTING("Runecrafting", cosmetic = true),
    SOCIAL("Social", cosmetic = true);

    val apiKey: String get() = "SKILL_$name"
    val capKey: String get() = name.lowercase()
}

internal enum class Slayer(val key: String, val label: String, val tiers: Int) {
    ZOMBIE("zombie", "Revenant", 5),
    SPIDER("spider", "Tarantula", 5),
    WOLF("wolf", "Sven", 4),
    ENDERMAN("enderman", "Voidgloom", 4),
    BLAZE("blaze", "Inferno", 4),
    VAMPIRE("vampire", "Riftstalker", 5),
}

internal enum class DungeonClass(val key: String, val label: String) {
    HEALER("healer", "Healer"),
    MAGE("mage", "Mage"),
    BERSERK("berserk", "Berserk"),
    ARCHER("archer", "Archer"),
    TANK("tank", "Tank"),
}

internal enum class InventoryKind(val label: String, val apiKey: String) {
    INVENTORY("Inventory", "inv_contents"),
    ARMOR("Armor", "inv_armor"),
    EQUIPMENT("Equipment", "equipment_contents"),
    WARDROBE("Wardrobe", "wardrobe_contents"),
    ENDER_CHEST("Ender Chest", "ender_chest_contents"),
    BACKPACKS("Backpacks", "backpack_contents"),
    ACCESSORIES("Accessories", "talisman_bag"),
    VAULT("Vault", "personal_vault_contents"),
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
        master -> "M$floor"
        floor == 0 -> "Entrance"
        else -> "F$floor"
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

internal data class MiningPowder(
    val mithril: Long,
    val gemstone: Long,
    val glacite: Long,
) {
    val total: Long get() = mithril + gemstone + glacite
}

internal enum class KuudraTier(val apiKey: String, val label: String) {
    BASIC("none", "Basic"),
    HOT("hot", "Hot"),
    BURNING("burning", "Burning"),
    FIERY("fiery", "Fiery"),
    INFERNAL("infernal", "Infernal"),
}

internal data class CrimsonStats(
    val faction: String?,
    val mageReputation: Int?,
    val barbarianReputation: Int?,
    val kuudraCompletions: Map<KuudraTier, Int>,
) {
    val totalKuudra: Int get() = kuudraCompletions.values.sum()
}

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
    val selectedPower: String? = null,
    val fairySouls: Int? = null,
    val powder: MiningPowder? = null,
    val crimson: CrimsonStats? = null,
    val coopSize: Int = 1,
) {
    val label: String get() = listOfNotNull(cuteName, gameMode?.let(ProfileParser::gameModeLabel)).joinToString(" ")
}

internal object ProfileParser {
    fun profiles(root: JsonObject, uuid: String): List<ProfileData> {
        val member = SkyBlockProfiles.memberKey(uuid)
        return SkyBlockProfiles.all(root).mapNotNull { profile(it, member) }
            .sortedByDescending { it.selected }
    }

    fun gameModeLabel(mode: String): String? = when (mode.lowercase()) {
        "ironman" -> "Ironman"
        "island", "stranded" -> "Stranded"
        "bingo" -> "Bingo"
        else -> null
    }

    private fun profile(profile: JsonObject, memberId: String): ProfileData? {
        val members = profile.obj("members") ?: return null
        val member = members.obj(memberId) ?: return null
        val playerData = member.obj("player_data")
        val inventory = member.obj("inventory")
        val accessoryBag = member.obj("accessory_bag_storage")
        val miningCore = member.obj("mining_core")
        return ProfileData(
            profileId = profile.text("profile_id") ?: return null,
            cuteName = profile.text("cute_name") ?: "profile",
            gameMode = profile.text("game_mode"),
            selected = SkyBlockProfiles.isSelected(profile),
            skyBlockLevel = member.obj("leveling")?.number("experience")?.let { it / 100.0 },
            purse = member.obj("currencies")?.number("coin_purse"),
            bank = profile.obj("banking")?.number("balance"),
            skillXp = playerData?.obj("experience")?.let { experience ->
                Skill.entries.associateWith { experience.number(it.apiKey) ?: 0.0 }
            },
            farmingCapBonus = member.obj("jacobs_contest")?.obj("perks")?.number("farming_level_cap")?.toInt() ?: 0,
            tamingCapBonus = (member.obj("pets_data")?.obj("pet_care")?.get("pet_types_sacrificed") as? JsonArray)?.size ?: 0,
            hotmXp = member.obj("skill_tree")?.obj("experience")?.number("mining"),
            magicalPower = accessoryBag?.number("highest_magical_power")?.toInt(),
            slayers = slayers(member.obj("slayer")?.obj("slayer_bosses")),
            dungeons = member.obj("dungeons")?.let(::dungeons),
            collections = collections(members),
            inventories = inventory?.let(::inventories).orEmpty(),
            wardrobeEquippedSlot = inventory?.number("wardrobe_equipped_slot")?.toInt()?.takeIf { it > 0 },
            sacks = inventory?.obj("sacks_counts")?.entries?.mapNotNull { (id, count) ->
                (count as? JsonPrimitive)?.doubleOrNull?.toLong()?.takeIf { it > 0 }?.let { id to it }
            }?.toMap().orEmpty(),
            pets = (member.obj("pets_data")?.get("pets") as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let(::pet) },
            selectedPower = accessoryBag?.text("selected_power")?.let(ProfileText::titleCase),
            fairySouls = member.obj("fairy_soul")?.number("total_collected")?.toInt(),
            powder = miningCore?.let(::powder),
            crimson = member.obj("nether_island_player_data")?.let(::crimson),
            coopSize = members.size.coerceAtLeast(1),
        )
    }

    private fun powder(miningCore: JsonObject): MiningPowder? {
        fun total(name: String): Long {
            val current = miningCore.number("powder_$name")?.toLong() ?: 0L
            val spent = miningCore.number("powder_spent_$name")?.toLong() ?: 0L
            return (current + spent).coerceAtLeast(0L)
        }
        val mithril = total("mithril")
        val gemstone = total("gemstone")
        val glacite = total("glacite")
        return if (mithril > 0 || gemstone > 0 || glacite > 0) MiningPowder(mithril, gemstone, glacite) else null
    }

    private fun crimson(nether: JsonObject): CrimsonStats? {
        val faction = nether.text("selected_faction")?.let(ProfileText::titleCase)
        val mage = nether.number("mages_reputation")?.toInt()
        val barb = nether.number("barbarians_reputation")?.toInt()
        val kuudra = nether.obj("kuudra_completed_tiers")
        val tiers = KuudraTier.entries.associateWith { kuudra?.number(it.apiKey)?.toInt()?.coerceAtLeast(0) ?: 0 }
        if (faction == null && mage == null && barb == null && tiers.values.all { it == 0 }) return null
        return CrimsonStats(faction, mage, barb, tiers)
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
        val floors = listOfNotNull(completions, fastest, fastestS, fastestSPlus)
            .flatMap { it.keys }.mapNotNull(String::toIntOrNull).toSortedSet()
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

    private fun JsonObject.text(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.takeIf(String::isNotBlank)

    private fun JsonObject.number(key: String): Double? = (this[key] as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() }

    private fun JsonObject.millis(key: String): Long? = number(key)?.toLong()?.takeIf { it > 0 }
}
