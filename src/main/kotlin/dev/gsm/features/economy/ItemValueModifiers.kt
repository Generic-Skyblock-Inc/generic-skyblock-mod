package dev.gsm.features.economy

import dev.gsm.core.skyblock.SkyBlockItemData
import dev.gsm.util.stripFormatting
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.ListTag
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale

internal enum class OneTimeUpgrade(val label: String, val nbtKey: String, val itemIds: List<String>) {
    RECOMBOBULATOR("recombobulator", "rarity_upgrades", listOf("RECOMBOBULATOR_3000")),
    ART_OF_WAR("art of war", "art_of_war_count", listOf("THE_ART_OF_WAR")),
    ART_OF_PEACE("art of peace", "artOfPeaceApplied", listOf("THE_ART_OF_PEACE")),
    ETHERWARP("etherwarp", "ethermerge", listOf("ETHERWARP_CONDUIT", "ETHERWARP_MERGER")),
    WOOD_SINGULARITY("wood singularity", "wood_singularity_count", listOf("WOOD_SINGULARITY")),
    JALAPENO_BOOK("jalapeno book", "jalapeno_count", listOf("JALAPENO_BOOK")),
    BOOK_OF_STATS("book of stats", "stats_book", listOf("BOOK_OF_STATS")),
    DIVAN_POWDER_COATING("divan powder coating", "divan_powder_coating", listOf("DIVAN_POWDER_COATING")),
    MITHRIL_INFUSION("mithril infusion", "mithril_infusion", listOf("MITHRIL_INFUSION")),
    FREE_WILL("free will", "free_will", listOf("FREE_WILL")),
}

internal enum class CountedUpgrade(val label: String, val nbtKey: String, val itemId: String, val max: Int) {
    WET_BOOK("wet books", "wet_book_count", "WET_BOOK", 5),
    FARMING_FOR_DUMMIES("farming for dummies", "farming_for_dummies_count", "FARMING_FOR_DUMMIES", 5),
    OVERCLOCKER("overclockers", "levelable_overclocks", "OVERCLOCKER_3000", 10),
    POLARVOID("polarvoid books", "polarvoid", "POLARVOID_BOOK", 5),
    BOOKWORM("bookworm books", "bookworm_books", "BOOKWORM_BOOK", 5),
    TRANSMISSION_TUNER("transmission tuners", "tuned_transmission", "TRANSMISSION_TUNER", 4),
    MANA_DISINTEGRATOR("mana disintegrators", "mana_disintegrator_count", "MANA_DISINTEGRATOR", 10),
    POCKET_SACK("pocket sack in a sack", "sack_pss", "POCKET_SACK_IN_A_SACK", 3),
}

internal data class ItemModifiers(
    val id: String,
    val marketId: String,
    val rarity: String?,
    val dungeonItem: Boolean,
    val stars: Int,
    val reforge: String?,
    val hotPotatoBooks: Int,
    val oneTime: Set<OneTimeUpgrade>,
    val counted: Map<CountedUpgrade, Int>,
    val enchantments: Map<String, Int>,
    val gemstones: List<String>,
    val unlockedGemSlots: List<String>,
    val powerScroll: String?,
    val enrichment: String?,
    val skin: String?,
    val dye: String?,
    val rune: String?,
    val abilityScrolls: List<String>,
    val drillParts: List<String>,
    val rodParts: List<String>,
    val boosters: List<String>,
) {
    val recombobulated: Boolean get() = OneTimeUpgrade.RECOMBOBULATOR in oneTime

    companion object {
        private val gemstoneTypes = setOf(
            "RUBY", "AMETHYST", "JADE", "SAPPHIRE", "AMBER", "TOPAZ", "JASPER", "OPAL", "AQUAMARINE", "CITRINE", "ONYX", "PERIDOT",
        )
        private val gemstoneQualities = setOf("ROUGH", "FLAWED", "FINE", "FLAWLESS", "PERFECT")
        private val drillPartKeys = listOf("drill_part_upgrade_module", "drill_part_engine", "drill_part_fuel_tank")
        private val rodPartKeys = listOf("hook", "line", "sinker")
        private val witherScrolls = listOf("IMPLOSION_SCROLL", "WITHER_SHIELD_SCROLL", "SHADOW_WARP_SCROLL")

        fun read(custom: CompoundTag, marketId: String, rarity: String?, lore: List<String>): ItemModifiers? {
            val id = SkyBlockItemData.id(custom) ?: return null
            return ItemModifiers(
                id = id,
                marketId = marketId,
                rarity = rarity,
                dungeonItem = lore.any { "DUNGEON " in stripFormatting(it) },
                stars = custom.positiveInt("upgrade_level") ?: custom.positiveInt("dungeon_item_level") ?: 0,
                reforge = custom.text("modifier"),
                hotPotatoBooks = custom.positiveInt("hot_potato_count") ?: 0,
                oneTime = OneTimeUpgrade.entries.filterTo(LinkedHashSet()) { custom.positiveInt(it.nbtKey) != null },
                counted = CountedUpgrade.entries.mapNotNull { upgrade -> custom.positiveInt(upgrade.nbtKey)?.let { upgrade to it } }.toMap(),
                enchantments = custom.getCompound("enchantments").orElse(null)?.let { tag ->
                    tag.keySet().mapNotNull { name -> tag.positiveInt(name)?.let { name to it } }.toMap()
                }.orEmpty(),
                gemstones = custom.getCompound("gems").orElse(null)?.let(::gemstones).orEmpty(),
                unlockedGemSlots = custom.getCompound("gems").orElse(null)?.getList("unlocked_slots")?.orElse(null)?.strings().orEmpty(),
                powerScroll = custom.text("power_ability_scroll"),
                enrichment = custom.text("talisman_enrichment")?.let { "TALISMAN_ENRICHMENT_${it.uppercase()}" },
                skin = custom.text("skin"),
                dye = custom.text("dye_item"),
                rune = custom.getCompound("runes").orElse(null)?.let { runes ->
                    runes.keySet().firstNotNullOfOrNull { name -> runes.positiveInt(name)?.let { "${name.uppercase()}_RUNE;$it" } }
                },
                abilityScrolls = custom.getList("ability_scroll").orElse(null)?.strings().orEmpty()
                    .flatMap { if (it == "ULTIMATE_WITHER_SCROLL") witherScrolls else listOf(it) }
                    .distinct(),
                drillParts = drillPartKeys.mapNotNull { custom.text(it)?.uppercase() },
                rodParts = rodPartKeys.mapNotNull { key -> custom.getCompound(key).orElse(null)?.text("part")?.uppercase() },
                boosters = custom.getList("boosters").orElse(null)?.strings().orEmpty().map { "${it.uppercase()}_BOOSTER" },
            )
        }

        private fun gemstones(gems: CompoundTag): List<String> = gems.keySet().mapNotNull { slot ->
            if (slot.endsWith("_gem") || slot == "unlocked_slots") return@mapNotNull null
            val quality = (gems.text(slot) ?: gems.getCompound(slot).orElse(null)?.text("quality"))?.uppercase()
                ?.takeIf { it in gemstoneQualities } ?: return@mapNotNull null
            val slotType = slot.substringBefore('_').uppercase()
            val type = slotType.takeIf { it in gemstoneTypes }
                ?: gems.text("${slot}_gem")?.uppercase()?.takeIf { it in gemstoneTypes }
                ?: return@mapNotNull null
            "${quality}_${type}_GEM"
        }

        private fun CompoundTag.positiveInt(key: String): Int? = getInt(key).orElse(null)?.takeIf { it > 0 }

        private fun CompoundTag.text(key: String): String? = getString(key).orElse(null)?.takeIf(String::isNotBlank)

        private fun ListTag.strings(): List<String> = indices.mapNotNull { getString(it).orElse(null)?.takeIf(String::isNotBlank) }
    }
}

internal object ObtainedDate {
    private val legacyFormat = DateTimeFormatter.ofPattern("M/d/yy h:mm a", Locale.US)
    private val displayFormat = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
    private val hypixelZone = ZoneId.of("America/New_York")

    fun read(custom: CompoundTag): Instant? {
        val tag = custom.get("timestamp") ?: return null
        val millis = tag.asLong().orElse(null) ?: tag.asString().orElse(null)?.trim()?.toLongOrNull()
        if (millis != null) return Instant.ofEpochMilli(millis).takeIf { millis > 0 }
        val text = tag.asString().orElse(null)?.trim()?.takeIf(String::isNotEmpty) ?: return null
        return try {
            LocalDateTime.parse(text.uppercase(Locale.US), legacyFormat).atZone(hypixelZone).toInstant()
        } catch (_: DateTimeParseException) {
            null
        }
    }

    fun format(instant: Instant, zone: ZoneId): String = displayFormat.format(instant.atZone(zone)).lowercase(Locale.ENGLISH)

    fun age(obtained: Instant, now: Instant): String {
        val days = Duration.between(obtained, now).toDays().coerceAtLeast(0)
        val years = days / DAYS_PER_YEAR
        val remainingDays = days % DAYS_PER_YEAR
        return when {
            years > 0 -> "${years}y ${remainingDays}d"
            days > 0 -> "${days}d"
            else -> "today"
        }
    }

    private const val DAYS_PER_YEAR = 365
}
