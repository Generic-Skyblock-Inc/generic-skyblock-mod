package dev.gsm.features.mining

import dev.gsm.features.render.WaypointParser.Position
import dev.gsm.util.stripFormatting
import java.util.EnumMap

internal object MineshaftLogic {
    enum class ShaftType(val code: String, val label: String) {
        TOPAZ_1("TOPA_1", "Topaz 1"), TOPAZ_2("TOPA_2", "Topaz 2"),
        SAPPHIRE_1("SAPP_1", "Sapphire 1"), SAPPHIRE_2("SAPP_2", "Sapphire 2"),
        AMETHYST_1("AMET_1", "Amethyst 1"), AMETHYST_2("AMET_2", "Amethyst 2"),
        AMBER_1("AMBE_1", "Amber 1"), AMBER_2("AMBE_2", "Amber 2"),
        JADE_1("JADE_1", "Jade 1"), JADE_2("JADE_2", "Jade 2"),
        TITANIUM("TITA_1", "Titanium"), UMBER("UMBE_1", "Umber"), TUNGSTEN("TUNG_1", "Tungsten"),
        VANGUARD("FAIR_1", "Vanguard"),
        RUBY_1("RUBY_1", "Ruby 1"), RUBY_2("RUBY_2", "Ruby 2"), RUBY_CRYSTAL("RUBY_C", "Ruby Crystal"),
        ONYX_1("ONYX_1", "Onyx 1"), ONYX_2("ONYX_2", "Onyx 2"), ONYX_CRYSTAL("ONYX_C", "Onyx Crystal"),
        AQUAMARINE_1("AQUA_1", "Aquamarine 1"), AQUAMARINE_2("AQUA_2", "Aquamarine 2"),
        AQUAMARINE_CRYSTAL("AQUA_C", "Aquamarine Crystal"),
        CITRINE_1("CITR_1", "Citrine 1"), CITRINE_2("CITR_2", "Citrine 2"), CITRINE_CRYSTAL("CITR_C", "Citrine Crystal"),
        PERIDOT_1("PERI_1", "Peridot 1"), PERIDOT_2("PERI_2", "Peridot 2"), PERIDOT_CRYSTAL("PERI_C", "Peridot Crystal"),
        JASPER("JASP_1", "Jasper"), JASPER_CRYSTAL("JASP_C", "Jasper Crystal"),
        OPAL("OPAL_1", "Opal"), OPAL_CRYSTAL("OPAL_C", "Opal Crystal"),
        LITTLEFOOTS_DEN("LITT_L", "Littlefoot's Den"),
    }

    enum class CorpseType(val label: String, val helmetId: String, val keyId: String?, val keyLabel: String?, val color: Int) {
        LAPIS("Lapis", "LAPIS_ARMOR_HELMET", null, null, 0xFF5555FF.toInt()),
        UMBER("Umber", "ARMOR_OF_YOG_HELMET", "UMBER_KEY", "Umber Key", 0xFFFFAA00.toInt()),
        TUNGSTEN("Tungsten", "MINERAL_HELMET", "TUNGSTEN_KEY", "Tungsten Key", 0xFFAAAAAA.toInt()),
        VANGUARD("Vanguard", "VANGUARD_HELMET", "SKELETON_KEY", "Skeleton Key", 0xFF55FFFF.toInt()),
    }

    data class CorpseStatus(val type: CorpseType, val looted: Boolean)

    private val shaftCode = Regex("""\b([A-Z]{4})_?([0-9A-Z])\b""")
    private val serverLine = Regex("""^\d{2}/\d{2}/\d{2}\s+(\S+)""")
    private val corpseLoot = Regex("""(LAPIS|UMBER|TUNGSTEN|VANGUARD) CORPSE LOOT!""", RegexOption.IGNORE_CASE)
    private val corpseRow = Regex("""(\w+): (NOT LOOTED|LOOTED)""", RegexOption.IGNORE_CASE)
    private val byCode = ShaftType.entries.associateBy(ShaftType::code)

    fun shaftType(sidebar: List<String>): ShaftType? = sidebar.asSequence().flatMap { line ->
        shaftCode.findAll(stripFormatting(line)).map { "${it.groupValues[1]}_${it.groupValues[2]}" }
    }.firstNotNullOfOrNull(byCode::get)

    fun instanceId(sidebar: List<String>): String? =
        sidebar.firstNotNullOfOrNull { serverLine.find(stripFormatting(it).trim())?.groupValues?.get(1) }

    fun corpseForHelmet(itemId: String?): CorpseType? = CorpseType.entries.firstOrNull { it.helmetId == itemId }

    fun lootedCorpse(raw: String): CorpseType? {
        val name = corpseLoot.matchEntire(stripFormatting(raw).trim())?.groupValues?.get(1) ?: return null
        return CorpseType.valueOf(name.uppercase())
    }

    fun frozenCorpses(tab: List<String>): List<CorpseStatus> {
        val lines = tab.map { stripFormatting(it).trim() }
        val start = lines.indexOfFirst { it.equals("Frozen Corpses:", true) }
        if (start < 0) return emptyList()
        return lines.asSequence().drop(start + 1).map(corpseRow::matchEntire).takeWhile { it != null }.mapNotNull { row ->
            val (name, state) = requireNotNull(row).destructured
            val type = CorpseType.entries.firstOrNull { it.label.equals(name, true) } ?: return@mapNotNull null
            CorpseStatus(type, state.equals("LOOTED", true))
        }.toList()
    }

    fun keysNeeded(corpses: List<CorpseStatus>): Map<CorpseType, Int> =
        corpses.filter { !it.looted && it.type.keyId != null }.groupingBy(CorpseStatus::type).eachCount()

    fun caveInLeft(enteredAt: Long, now: Long): Long = (CAVE_IN_MS - (now - enteredAt)).coerceAtLeast(0)

    fun shareCommand(type: CorpseType, position: Position): String =
        "/pc x: ${position.x}, y: ${position.y}, z: ${position.z} | (${type.label} Corpse)"

    class CorpseProfit {
        private val reader = MiningLoot.Reader(corpseLoot)
        private val looted = EnumMap<CorpseType, Long>(CorpseType::class.java)
        private val keysSaved = EnumMap<CorpseType, Long>(CorpseType::class.java)
        private var keySavePending = false
        val loot = MiningLoot.Ledger()

        val corpses: Long get() = looted.values.sum()

        fun looted(type: CorpseType): Long = looted[type] ?: 0

        fun keysUsed(type: CorpseType): Long =
            if (type.keyId == null) 0 else (looted(type) - (keysSaved[type] ?: 0)).coerceAtLeast(0)

        fun chat(raw: String) {
            if (stripFormatting(raw).trim() == KEY_SAVED) keySavePending = true
            for (block in reader.read(raw)) {
                val type = CorpseType.valueOf(block.header.groupValues[1].uppercase())
                looted[type] = looted(type) + 1
                if (keySavePending && type.keyId != null) keysSaved[type] = (keysSaved[type] ?: 0) + 1
                keySavePending = false
                loot.add(block.drops)
            }
        }

        fun keyCost(price: (String) -> Double?): Double = CorpseType.entries.sumOf { type ->
            val key = type.keyId ?: return@sumOf 0.0
            keysUsed(type) * (price(key) ?: 0.0)
        }

        fun leaveWorld() {
            reader.clear()
            keySavePending = false
        }

        fun reset() {
            leaveWorld()
            looted.clear()
            keysSaved.clear()
            loot.clear()
        }
    }

    class Corpse(val id: Int, val type: CorpseType, val position: Position) {
        var seen = false
        var looted = false
    }

    class CorpseLocator {
        private val corpses = linkedMapOf<Int, Corpse>()

        val all: Collection<Corpse> get() = corpses.values

        fun track(id: Int, type: CorpseType, position: Position): Corpse =
            corpses.getOrPut(id) { Corpse(id, type, position) }

        fun loot(type: CorpseType, player: Position): Corpse? {
            val corpse = corpses.values.filter { it.type == type && !it.looted }
                .minByOrNull { distanceSquared(it.position, player) } ?: return null
            corpse.looted = true
            return corpse
        }

        fun clear() = corpses.clear()
    }

    private const val CAVE_IN_MS = 60_000L
    private const val KEY_SAVED = "LUCKY! Your Resourceful perk saved your key from being consumed!"

    private fun distanceSquared(a: Position, b: Position): Long {
        val dx = (a.x - b.x).toLong()
        val dy = (a.y - b.y).toLong()
        val dz = (a.z - b.z).toLong()
        return dx * dx + dy * dy + dz * dz
    }

    class PityCounter {
        var pity: Int = 0
            private set

        fun blockBroken(blockId: String) {
            val weight = pityWeight(blockId)
            if (weight > 0) pity = (pity + weight).coerceAtMost(PITY_CAP)
        }

        fun reset() {
            pity = 0
        }

        companion object {
            const val PITY_CAP = 2_000

            fun pityWeight(blockId: String): Int {
                val id = blockId.lowercase()
                return when {
                    "stained_glass" in id -> 4
                    "packed_ice" in id || "glacite" in id || "prismarine" in id || "wool" in id || "terracotta" in id ||
                        "clay" in id || "cobblestone" in id || "polished_diorite" in id || "red_sandstone" in id -> 2
                    "stone" in id || "snow" in id -> 1
                    else -> 0
                }
            }
        }
    }
}
