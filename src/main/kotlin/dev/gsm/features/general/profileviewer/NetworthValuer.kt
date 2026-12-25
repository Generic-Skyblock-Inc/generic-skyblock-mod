package dev.gsm.features.general.profileviewer

import dev.gsm.core.repo.GemstoneSlot
import dev.gsm.core.repo.HypixelItemUpgrades
import dev.gsm.core.repo.ItemUpgrades
import dev.gsm.core.repo.NetworthPrices
import dev.gsm.core.data.PriceService
import dev.gsm.core.repo.NeuRepoIndex
import dev.gsm.core.repo.UpgradeCost
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.NumericTag
import kotlin.math.floor

internal data class NetworthCatalog(val prices: NetworthPrices, val items: HypixelItemUpgrades, val averages: NetworthPrices? = null) {
    fun withListings(snapshot: PriceService.Snapshot): NetworthCatalog = if (averages == null) this else {
        copy(prices = prices.withListings({ id -> if (id in snapshot.bazaar) null else snapshot.lowestBinQuote(id) }, averages))
    }
}

internal data class Valuation(val coins: Double, val soulboundCoins: Double = 0.0) {
    companion object {
        val NONE = Valuation(0.0)
    }
}

internal class NetworthValuer(catalog: NetworthCatalog, repo: NeuRepoIndex?) {
    private val petLeveling = repo?.petLeveling
    private val reforgeStones = repo?.reforgeStones.orEmpty()
    private val prices = catalog.prices
    private val items = catalog.items

    fun commodity(id: String): Double = prices.orZero(id)

    fun item(extra: CompoundTag, count: Int, lore: List<String>, soulbound: Boolean): Valuation {
        val baseId = extra.text("id") ?: return Valuation.NONE
        val info = items[baseId]
        val id = priceId(extra, baseId)
        var base = prices.orZero(id) * count
        var added = 0.0
        if (id == "PICKONIMBUS") {
            val durability = extra.number("pickonimbus_durability")
            if (durability in 0.0..<PICKONIMBUS_DURABILITY && "pickonimbus_durability" in extra.keySet()) {
                added += base * (durability / PICKONIMBUS_DURABILITY - 1)
            }
        }
        if (prices[id] == null) added += prestigeValue(id)
        midas[id]?.let { (maxBid, maxedId) ->
            val paid = extra.number("winning_bid") + extra.number("additional_coins")
            if (paid >= maxBid) prices[maxedId]?.let { base = it }
        }
        val avarice = extra.number("collected_coins")
        if (avarice > 0) {
            val empty = prices.orZero("CROWN_OF_AVARICE")
            base = empty + (prices.orZero("CROWN_OF_AVARICE_1B") - empty) * (avarice.coerceAtMost(BILLION) / BILLION)
        }
        val enchants = extra.getCompoundOrEmpty("enchantments")
        if (id == "ENCHANTED_BOOK") {
            val worth = if (enchants.keySet().size == 1) 1.0 else ENCHANT_WORTH
            val value = enchants.keySet().sumOf { prices.orZero("ENCHANTMENT_${it.uppercase()}_${enchants.number(it).toInt()}") } * worth
            if (value > 0) base = value
        } else {
            added += enchantValue(id, enchants)
        }
        added += countedUpgrades.entries.sumOf { (key, upgrade) -> extra.number(key).coerceIn(0.0, upgrade.limit.toDouble()) * upgrade.worth(prices) }
        if (extra.number("divan_powder_coating") > 0) added += prices.orZero("DIVAN_POWDER_COATING") * 0.8
        if (id == "PULSE_RING") {
            added += floor(extra.number("thunder_charge").coerceIn(0.0, MAX_THUNDER) / THUNDER_STEP) * prices.orZero("THUNDER_IN_A_BOTTLE") * 0.8
        }
        val potatoBooks = extra.number("hot_potato_count")
        added += potatoBooks.coerceIn(0.0, 10.0) * prices.orZero("HOT_POTATO_BOOK")
        added += (potatoBooks - 10).coerceAtLeast(0.0) * prices.orZero("FUMING_POTATO_BOOK") * 0.6
        if (!id.startsWith("RUNE")) added += rune(extra)?.let { prices.orZero("RUNE_$it") * 0.6 } ?: 0.0
        extra.text("dye_item")?.let { added += prices.orZero(it.uppercase()) * 0.9 }
        if (extra.text("talisman_enrichment") != null) added += prices.orZero("ACCESSORY_ENRICHMENT") * 0.5
        if (recombobulated(extra, id, info, enchants, lore)) {
            added += prices.orZero("RECOMBOBULATOR_3000") * if (id == "BONE_BOOMERANG") 0.4 else 0.8
        }
        added += gemstoneValue(baseId, info?.gemstoneSlots.orEmpty(), extra.getCompoundOrEmpty("gems"))
        extra.text("power_ability_scroll")?.let { added += prices.orZero(it) * 0.5 }
        if (info?.category != "ACCESSORY") extra.text("modifier")?.let(reforgeStones::get)?.let { added += prices.orZero(it.stoneId) }
        added += starValue(info, maxOf(extra.digits("dungeon_item_level"), extra.digits("upgrade_level")))
        added += extra.texts("ability_scroll").sumOf { prices.orZero(it.uppercase()) }
        added += drillParts.sumOf { key -> extra.text(key)?.let { prices.orZero(it.uppercase()) } ?: 0.0 }
        if (extra.number("ethermerge") > 0) added += prices.orZero("ETHERWARP_CONDUIT")
        added += cakeBagValue(extra)
        extra.text("skin")?.takeIf { soulbound && it !in id }?.let { added += prices.orZero(it) * SOULBOUND_SKIN_WORTH }
        added += boosterValue(extra)
        var soulboundParts = 0.0
        for (part in rodParts) {
            val data = extra.getCompoundOrEmpty(part)
            val value = data.text("part")?.let { prices.orZero(it.uppercase()) } ?: continue
            added += value
            if (data.number("donated_museum") > 0) soulboundParts += value
        }
        val total = (base + added).coerceAtLeast(0.0)
        return Valuation(total, if (soulbound) total else soulboundParts)
    }

    fun pet(pet: PetStats, soulbound: Boolean): Valuation {
        val boosted = pet.shownTier
        val level = petLeveling?.takeIf { it.levels.isNotEmpty() }?.let { ProfileLeveling.pet(pet.type, boosted, pet.xp, it) }
        val key = "${pet.tier}_${pet.type}"
        fun at(milestone: Int): Double {
            val plain = prices.orZero("LVL_${milestone}_$key")
            return pet.skin?.let { maxOf(plain, prices.orZero("LVL_${milestone}_${key}_SKINNED_$it")) } ?: plain
        }
        val low = at(1)
        val high = at(100)
        val highest = at(200)
        val current = level?.level ?: 1
        val base = when {
            current < 100 -> {
                val offset = petLeveling?.rarityOffset?.get(boosted) ?: 0
                val xpTo100 = petLeveling?.levels.orEmpty().drop(offset).take(99).sum()
                if (xpTo100 > 0 && high != low) low + (high - low) / xpTo100 * pet.xp else high
            }
            current == 100 -> high
            current < 200 && highest != high -> high + (highest - high) / 100 * (current - 100)
            else -> highest.takeIf { it > 0 } ?: high
        }
        var value = base + (pet.heldItem?.let(prices::get) ?: 0.0)
        if (soulbound && pet.skin != null) value += prices.orZero("PET_SKIN_${pet.skin}") * SOULBOUND_SKIN_WORTH
        if (pet.type == "PRECURSOR_DRONE") value += pet.droneMods.sumOf(prices::orZero)
        val candied = pet.candyUsed > 0 && pet.type !in candyProofPets && pet.xp - pet.candyUsed * CANDY_XP < maxPetXp(pet, boosted)
        if (candied) value -= (base * 0.35).coerceAtMost(if (current == 100) 5_000_000.0 else 2_500_000.0)
        return Valuation(value.coerceAtLeast(0.0), if (soulbound) value.coerceAtLeast(0.0) else 0.0)
    }

    private fun maxPetXp(pet: PetStats, tier: String): Double {
        val leveling = petLeveling ?: return 0.0
        val offset = leveling.offset(pet.type, tier)
        return (leveling.levels.drop(offset).take(99) + leveling.extraLevels[pet.type].orEmpty()).sum().toDouble()
    }

    private fun priceId(extra: CompoundTag, id: String): String {
        extra.text("skin")?.let { skin ->
            val skinned = "${id}_SKINNED_$skin"
            if (prices.orZero(skinned) > prices.orZero(id) && prices[id] != null) return skinned
        }
        if (id == "PARTY_HAT_SLOTH") {
            extra.text("party_hat_emoji")?.let { "${id}_${it.uppercase()}" }?.takeIf { prices[it] != null }?.let { return it }
        }
        if (id == "RUNE" || id == "UNIQUE_RUNE") rune(extra)?.let { return "RUNE_$it".uppercase() }
        if (id == "NEW_YEAR_CAKE") return "NEW_YEAR_CAKE_${extra.number("new_years_cake").toInt()}"
        if (id in coloredHats) extra.text("party_hat_color")?.let { return "${id}_${it.uppercase()}" }
        val edition = "edition" in extra.keySet()
        if (edition && (id == "DCTR_SPACE_HELM" || id == "ANCIENT_ELEVATOR")) return "${id}_EDITIONED"
        if (id == "CREATIVE_MIND" && !edition) return "CREATIVE_MIND_UNEDITIONED"
        if (extra.number("is_shiny") > 0 && prices["${id}_SHINY"] != null) return "${id}_SHINY"
        val unstarred = id.removePrefix("STARRED_")
        if (unstarred != id && prices[id] == null && prices[unstarred] != null) return unstarred
        return id
    }

    private fun rune(extra: CompoundTag): String? {
        val runes = extra.getCompoundOrEmpty("runes")
        val type = runes.keySet().firstOrNull() ?: return null
        return "${type}_${runes.number(type).toInt()}"
    }

    private fun enchantValue(id: String, enchants: CompoundTag): Double {
        var value = 0.0
        val turboItems = HashSet<String>()
        for (key in enchants.keySet()) {
            val name = key.uppercase()
            val applied = enchants.number(key).toInt()
            if (name in blockedEnchants[id].orEmpty() || name == "SCAVENGER" && applied == 5) continue
            val level = if (name in stackingEnchants) 1 else applied
            if (name == "EFFICIENCY" && level >= 6 && id !in silexFreeItems) {
                value += (level - if (id == "STONK_PICKAXE") 6 else 5) * prices.orZero("SIL_EX") * 0.75
            }
            enchantUpgrades[name]?.let { (item, tier) -> if (level >= tier) value += prices.orZero(item) * 0.8 }
            if (name.startsWith("TURBO_")) {
                if (level >= 6 && turboItems.add("TURBO_GOURD")) value += prices.orZero("TURBO_GOURD") * 0.8
                if (level >= 7 && turboItems.add("ENCHANTED_TURBO_GOURD")) value += prices.orZero("ENCHANTED_TURBO_GOURD") * 0.8
            }
            value += prices.orZero("ENCHANTMENT_${name}_$level") * (enchantWorth[name] ?: ENCHANT_WORTH)
        }
        return value
    }

    private fun recombobulated(extra: CompoundTag, id: String, info: ItemUpgrades?, enchants: CompoundTag, lore: List<String>): Boolean {
        if (extra.number("rarity_upgrades") <= 0 || extra.number("item_tier") > 0) return false
        val lastLine = lore.lastOrNull().orEmpty()
        return !enchants.isEmpty || info?.category in recombCategories || id in recombItems ||
            "ACCESSORY" in lastLine || "HATCESSORY" in lastLine
    }

    private fun gemstoneValue(baseId: String, slots: List<GemstoneSlot>, gems: CompoundTag): Double {
        if (gems.isEmpty || slots.isEmpty()) return 0.0
        val unlockedNames = gems.texts("unlocked_slots").toMutableList()
        val tracksUnlocks = "unlocked_slots" in gems.keySet()
        val free = gems.keySet().filterTo(mutableListOf()) { !it.endsWith("_gem") && it != "unlocked_slots" }
        var value = 0.0
        var slotCosts = 0.0
        for (slot in slots) {
            val unlock = if (slot.costs != null && tracksUnlocks) unlockedNames.indexOfFirst { it.startsWith(slot.type) } else -1
            if (unlock >= 0) unlockedNames.removeAt(unlock)
            val key = free.firstOrNull { it.startsWith(slot.type) }
            if (unlock >= 0 || key != null && !tracksUnlocks) {
                slotCosts += slot.costs.orEmpty().sumOf { cost -> cost.coins + (cost.item?.let { prices.orZero(it) * cost.amount } ?: 0.0) }
            }
            if (key == null) continue
            free.remove(key)
            val type = if (slot.type in mixedSlots) gems.text("${key}_gem") else slot.type
            val quality = gems.text(key) ?: gems.getCompoundOrEmpty(key).text("quality")
            value += prices.orZero("${quality}_${type}_GEM".uppercase())
        }
        val slotWorth = when {
            divanArmor.matches(baseId) -> 0.9
            kuudraArmor.matches(baseId) -> 0.6
            else -> 0.0
        }
        return value + slotCosts * slotWorth
    }

    private fun starValue(info: ItemUpgrades?, stars: Int): Double {
        if (info == null || info.stars.isEmpty() || stars <= 0) return 0.0
        val masterStarValue = if (stars > 5 && info.stars.size <= 5) masterStars.take(stars - 5).sumOf(prices::orZero) else 0.0
        return masterStarValue + info.stars.take(stars).sumOf { star -> star.sumOf(::costOf) }
    }

    private fun prestigeValue(id: String): Double {
        val match = kuudraArmor.matchEntire(id) ?: return 0.0
        val tier = kuudraTiers.indexOf(match.groupValues[2])
        if (tier < 0) return 0.0
        val piece = id.removePrefix("${kuudraTiers[tier]}_")
        var value = 0.0
        for (lower in kuudraTiers.drop(tier + 1).map { "${it}_$piece" } + piece) {
            val info = items[lower]
            value += info?.stars.orEmpty().flatten().sumOf(::costOf)
            value += info?.prestige?.costs.orEmpty().sumOf(::costOf)
            prices[lower]?.let { return value + it }
        }
        return value
    }

    private fun costOf(cost: UpgradeCost): Double = when {
        cost.essence != null -> prices.orZero("ESSENCE_${cost.essence}") * cost.amount * 0.75
        cost.item != null -> prices.orZero(cost.item) * cost.amount
        else -> 0.0
    }

    private fun cakeBagValue(extra: CompoundTag): Double {
        val data = extra.getByteArray("new_year_cake_bag_data").orElse(null) ?: return 0.0
        val cakes = (ProfileNbt.decode(data) as? DecodedInventory.Items)?.slots.orEmpty()
        return cakes.filterNotNull().sumOf { cake ->
            if ("new_years_cake" in cake.extra.keySet()) prices.orZero("NEW_YEAR_CAKE_${cake.extra.number("new_years_cake").toInt()}") else 0.0
        }
    }

    private fun boosterValue(extra: CompoundTag): Double {
        val tiers = extra.getCompoundOrEmpty("booster_tiers")
        if (tiers.isEmpty) return extra.texts("boosters").sumOf { prices.orZero("${it.uppercase()}_BOOSTER") } * BOOSTER_WORTH
        return tiers.keySet().sumOf { key ->
            val booster = "${key.uppercase()}_BOOSTER"
            val upgrades = petTiers.drop(1).take((tiers.number(key).toInt() - 1).coerceAtLeast(0)).sumOf { prices.orZero("${booster}_$it") }
            (prices[booster] ?: prices.orZero("${booster}_COMMON")) + upgrades
        } * BOOSTER_WORTH
    }

    private data class CountedUpgrade(val item: String, val factor: Double, val limit: Int = Int.MAX_VALUE) {
        fun worth(prices: NetworthPrices): Double = prices.orZero(item) * factor
    }

    private companion object {
        const val BILLION = 1_000_000_000.0
        const val PICKONIMBUS_DURABILITY = 2_000.0
        const val MAX_THUNDER = 5_000_000.0
        const val THUNDER_STEP = 50_000.0
        const val CANDY_XP = 1_000_000.0
        const val ENCHANT_WORTH = 0.85
        const val BOOSTER_WORTH = 0.8
        const val SOULBOUND_SKIN_WORTH = 0.8
        val divanArmor = Regex("DIVAN_(HELMET|CHESTPLATE|LEGGINGS|BOOTS|PENDANT)")
        val kuudraArmor = Regex("((HOT|BURNING|FIERY|INFERNAL)_)?(AURORA|CRIMSON|TERROR|HOLLOW|FERVOR)_(HELMET|CHESTPLATE|LEGGINGS|BOOTS)")
        val kuudraTiers = listOf("INFERNAL", "FIERY", "BURNING", "HOT")
        val petTiers = listOf("COMMON", "UNCOMMON", "RARE", "EPIC", "LEGENDARY", "MYTHIC", "DIVINE", "SPECIAL", "VERY_SPECIAL", "ULTIMATE")
        val candyProofPets = setOf("ENDER_DRAGON", "GOLDEN_DRAGON", "SCATHA", "JADE_DRAGON", "ROSE_DRAGON")
        val midas = mapOf(
            "MIDAS_SWORD" to (50_000_000 to "MIDAS_SWORD_50M"),
            "STARRED_MIDAS_SWORD" to (250_000_000 to "STARRED_MIDAS_SWORD_250M"),
            "MIDAS_STAFF" to (100_000_000 to "MIDAS_STAFF_100M"),
            "STARRED_MIDAS_STAFF" to (500_000_000 to "STARRED_MIDAS_STAFF_500M"),
        )
        val countedUpgrades = mapOf(
            "sack_pss" to CountedUpgrade("POCKET_SACK_IN_A_SACK", 0.7, limit = 3),
            "wood_singularity_count" to CountedUpgrade("WOOD_SINGULARITY", 0.5),
            "jalapeno_count" to CountedUpgrade("JALAPENO_BOOK", 0.8),
            "tuned_transmission" to CountedUpgrade("TRANSMISSION_TUNER", 0.7),
            "mana_disintegrator_count" to CountedUpgrade("MANA_DISINTEGRATOR", 0.8),
            "art_of_war_count" to CountedUpgrade("THE_ART_OF_WAR", 0.6),
            "artOfPeaceApplied" to CountedUpgrade("THE_ART_OF_PEACE", 0.8),
            "farming_for_dummies_count" to CountedUpgrade("FARMING_FOR_DUMMIES", 0.5),
            "polarvoid" to CountedUpgrade("POLARVOID_BOOK", 1.0),
            "levelable_overclocks" to CountedUpgrade("OVERCLOCKER_3000", 0.9),
        )
        val drillParts = listOf("drill_part_upgrade_module", "drill_part_fuel_tank", "drill_part_engine")
        val rodParts = listOf("line", "hook", "sinker")
        val mixedSlots = setOf("COMBAT", "OFFENSIVE", "DEFENSIVE", "MINING", "UNIVERSAL", "CHISEL")
        val masterStars = listOf("FIRST", "SECOND", "THIRD", "FOURTH", "FIFTH").map { "${it}_MASTER_STAR" }
        val coloredHats = setOf("PARTY_HAT_CRAB", "PARTY_HAT_CRAB_ANIMATED", "BALLOON_HAT_2024", "BALLOON_HAT_2025")
        val stackingEnchants = setOf("EXPERTISE", "COMPACT", "ABSORB", "CULTIVATING", "CHAMPION", "HECATOMB", "TOXOPHILITE")
        val silexFreeItems = setOf("PROMISING_SPADE", "PROMISING_AXE")
        val blockedEnchants = buildMap {
            for (bow in listOf("BONE_BOOMERANG", "DEATH_BOW")) put(bow, setOf("OVERLOAD", "POWER", "ULTIMATE_SOUL_EATER"))
            for (tool in listOf("AXE", "HOE")) {
                put("GARDENING_$tool", setOf("REPLENISH"))
                put("ADVANCED_GARDENING_$tool", setOf("REPLENISH"))
            }
        }
        val enchantWorth = mapOf(
            "COUNTER_STRIKE" to 0.2,
            "BIG_BRAIN" to 0.35,
            "ULTIMATE_INFERNO" to 0.35,
            "OVERLOAD" to 0.35,
            "ULTIMATE_SOUL_EATER" to 0.35,
            "ULTIMATE_FATAL_TEMPO" to 0.65,
        )
        val enchantUpgrades = mapOf(
            "SCAVENGER" to ("GOLDEN_BOUNTY" to 6),
            "PESTERMINATOR" to ("PESTHUNTING_GUIDE" to 6),
            "LUCK_OF_THE_SEA" to ("GOLD_BOTTLE_CAP" to 7),
            "PISCARY" to ("TROUBLED_BUBBLE" to 7),
            "FRAIL" to ("SEVERED_PINCER" to 7),
            "SPIKED_HOOK" to ("OCTOPUS_TENDRIL" to 7),
            "CHARM" to ("CHAIN_END_TIMES" to 6),
            "SMITE" to ("SEVERED_HAND" to 7),
            "ENDER_SLAYER" to ("ENDSTONE_IDOL" to 7),
            "BANE_OF_ARTHROPODS" to ("ENSNARED_SNAIL" to 7),
            "VENOMOUS" to ("FATEFUL_STINGER" to 7),
            "THORNS" to ("PRICKLY_CREEPER" to 4),
            "SCUBA" to ("VIBRANT_CORAL" to 6),
            "FOREST_PLEDGE" to ("WATER_HYACINTH" to 6),
            "KARMA" to ("FORESTS_FAVOR" to 6),
            "STEALTH" to ("DISTANT_ECHO" to 6),
            "BUTCHER" to ("NATURE_SPIRIT" to 7),
            "CRITICAL" to ("POINTY_EYE" to 7),
        )
        val recombCategories = setOf("ACCESSORY", "NECKLACE", "GLOVES", "BRACELET", "BELT", "CLOAK", "VACUUM")
        val recombItems = listOf("DIVAN", "FERMENTO").flatMap { set ->
            listOf("HELMET", "CHESTPLATE", "LEGGINGS", "BOOTS").map { "${set}_$it" }
        }.toSet() + setOf("SHADOW_ASSASSIN_CLOAK", "STARRED_SHADOW_ASSASSIN_CLOAK")
    }
}

private fun CompoundTag.text(key: String): String? = getString(key).orElse(null)?.takeIf(String::isNotBlank)

private fun CompoundTag.number(key: String): Double = when (val tag = get(key)) {
    is NumericTag -> tag.doubleValue()
    null -> 0.0
    else -> tag.asString().orElse(null)?.toDoubleOrNull() ?: 0.0
}

private fun CompoundTag.digits(key: String): Int = when (val tag = get(key)) {
    is NumericTag -> tag.intValue()
    null -> 0
    else -> tag.asString().orElse("").filter(Char::isDigit).toIntOrNull() ?: 0
}

private fun CompoundTag.texts(key: String): List<String> {
    val list = getListOrEmpty(key)
    return (0 until list.size).mapNotNull { list.getString(it).orElse(null) }
}
