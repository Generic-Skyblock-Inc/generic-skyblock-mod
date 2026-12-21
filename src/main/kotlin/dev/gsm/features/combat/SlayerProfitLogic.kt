package dev.gsm.features.combat

import dev.gsm.features.combat.SlayerBossLogic.Family
import dev.gsm.features.hud.SackParser
import dev.gsm.util.SortedMapStore
import dev.gsm.util.cleanText
import kotlinx.serialization.Serializable
import java.nio.file.Path

internal class SlayerProfitStore(path: Path) : SortedMapStore<SlayerProfitLogic.Tally>(
    path, "gsm-slayer-profit-", SlayerProfitLogic.Tally.serializer(), Map<String, SlayerProfitLogic.Tally>::isEmpty,
)

internal object SlayerProfitLogic {
    data class Drop(val id: String, val name: String)
    data class SackDrop(val id: String, val amount: Long)

    const val ATTRIBUTION_GRACE_MS = 20_000L
    const val INVENTORY_SETTLE_MS = 1_000L
    private val questCosts = doubleArrayOf(2_000.0, 7_500.0, 20_000.0, 50_000.0, 100_000.0)

    fun questCost(bossTitle: String, aatroxDiscount: Boolean = false): Double {
        if (family(bossTitle) == Family.BLOODFIEND) return 0.0
        val tier = SlayerQuestLogic.tier(bossTitle) ?: return 0.0
        val base = questCosts.getOrNull(tier - 1) ?: return 0.0
        return if (aatroxDiscount) base * 0.5 else base
    }

    fun totalQuestCost(bossTitle: String, bosses: Long, aatroxDiscount: Boolean = false): Double =
        questCost(bossTitle, aatroxDiscount) * bosses.coerceAtLeast(0L)

    fun netProfit(dropValue: Double, bossTitle: String, bosses: Long, aatroxDiscount: Boolean = false): Double =
        dropValue - totalQuestCost(bossTitle, bosses, aatroxDiscount)

    private val drops: Map<Family, List<Drop>> = mapOf(
        Family.REVENANT to listOf(
            Drop("REVENANT_FLESH", "Revenant Flesh"), Drop("FOUL_FLESH", "Foul Flesh"),
            Drop("UNDEAD_CATALYST", "Undead Catalyst"), Drop("ENCHANTMENT_SMITE_6", "Enchanted Book (Smite VI)"),
            Drop("BEHEADED_HORROR", "Beheaded Horror"), Drop("REVENANT_CATALYST", "Revenant Catalyst"),
            Drop("REVENANT_VISCERA", "Revenant Viscera"), Drop("SCYTHE_BLADE", "Scythe Blade"),
            Drop("SEVERED_HAND", "Severed Hand"), Drop("SHARD_OF_THE_SHREDDED", "Shredded Sinew"),
            Drop("WARDEN_HEART", "Warden Heart"), Drop("FESTERING_MAGGOT", "Festering Maggot"),
            Drop("DYE_MATCHA", "Matcha Dye"),
        ),
        Family.TARANTULA to listOf(
            Drop("TARANTULA_WEB", "Tarantula Web"), Drop("TOXIC_ARROW_POISON", "Toxic Arrow Poison"),
            Drop("SPIDER_CATALYST", "Spider Catalyst"),
            Drop("ENCHANTMENT_BANE_OF_ARTHROPODS_6", "Enchanted Book (Bane of Arthropods VI)"),
            Drop("FLY_SWATTER", "Fly Swatter"), Drop("TARANTULA_TALISMAN", "Tarantula Talisman"),
            Drop("DIGESTED_MOSQUITO", "Digested Mosquito"), Drop("TARANTULA_SILK", "Tarantula Silk"),
            Drop("TARANTULA_CATALYST", "Tarantula Catalyst"), Drop("VIAL_OF_VENOM", "Vial of Venom"),
            Drop("SHRIVELED_WASP", "Shriveled Wasp"), Drop("ENSNARED_SNAIL", "Ensnared Snail"),
            Drop("PRIMORDIAL_EYE", "Primordial Eye"), Drop("DYE_BRICK_RED", "Brick Red Dye"),
        ),
        Family.SVEN to listOf(
            Drop("WOLF_TOOTH", "Wolf Tooth"), Drop("GOLDEN_TOOTH", "Golden Tooth"),
            Drop("HAMSTER_WHEEL", "Hamster Wheel"), Drop("ENCHANTMENT_CRITICAL_6", "Enchanted Book (Critical VI)"),
            Drop("GRIZZLY_BAIT", "Grizzly Salmon"), Drop("RED_CLAW_EGG", "Red Claw Egg"),
            Drop("OVERFLUX_CAPACITOR", "Overflux Capacitor"), Drop("FURBALL", "Furball"),
            Drop("DYE_CELESTE", "Celeste Dye"),
        ),
        Family.VOIDGLOOM to listOf(
            Drop("NULL_SPHERE", "Null Sphere"), Drop("TWILIGHT_ARROW_POISON", "Twilight Arrow Poison"),
            Drop("SUMMONING_EYE", "Summoning Eye"), Drop("ENCHANTMENT_MANA_STEAL_1", "Enchanted Book (Mana Steal I)"),
            Drop("TRANSMISSION_TUNER", "Transmission Tuner"), Drop("NULL_ATOM", "Null Atom"),
            Drop("HAZMAT_ENDERMAN", "Hazmat Enderman"), Drop("POCKET_ESPRESSO_MACHINE", "Pocket Espresso Machine"),
            Drop("ENCHANTMENT_SMARTY_PANTS_1", "Enchanted Book (Smarty Pants I)"),
            Drop("HANDY_BLOOD_CHALICE", "Handy Blood Chalice"), Drop("SINFUL_DICE", "Sinful Dice"),
            Drop("EXCEEDINGLY_RARE_ENDER_ARTIFACT_UPGRADER", "Exceedingly Rare Ender Artifact Upgrade"),
            Drop("ETHERWARP_MERGER", "Etherwarp Merger"), Drop("JUDGEMENT_CORE", "Judgement Core"),
            Drop("ENDSTONE_IDOL", "End Stone Idol"), Drop("DYE_BYZANTIUM", "Byzantium Dye"),
        ),
        Family.INFERNO to listOf(
            Drop("DERELICT_ASHE", "Derelict Ashe"), Drop("ENCHANTED_BLAZE_POWDER", "Enchanted Blaze Powder"),
            Drop("ARROW_BUNDLE_MAGMA", "Bundle of Magma Arrows"), Drop("MANA_DISINTEGRATOR", "Mana Disintegrator"),
            Drop("SCORCHED_BOOKS", "Scorched Books"), Drop("KELVIN_INVERTER", "Kelvin Inverter"),
            Drop("BLAZE_ROD_DISTILLATE", "Blaze Rod Distillate"), Drop("GLOWSTONE_DUST_DISTILLATE", "Glowstone Distillate"),
            Drop("MAGMA_CREAM_DISTILLATE", "Magma Cream Distillate"), Drop("NETHER_STALK_DISTILLATE", "Nether Wart Distillate"),
            Drop("CRUDE_GABAGOOL_DISTILLATE", "Gabagool Distillate"), Drop("ARCHFIEND_DICE", "Archfiend Dice"),
            Drop("ENCHANTMENT_FIRE_ASPECT_3", "Enchanted Book (Fire Aspect III)"),
            Drop("ENCHANTMENT_ULTIMATE_REITERATE_1", "Enchanted Book (Duplex I)"),
            Drop("HIGH_CLASS_ARCHFIEND_DICE", "High Class Archfiend Dice"),
            Drop("WILSON_ENGINEERING_PLANS", "Wilson's Engineering Plans"), Drop("SUBZERO_INVERTER", "Subzero Inverter"),
            Drop("SCORCHED_POWER_CRYSTAL", "Scorched Power Crystal"), Drop("FLAWED_OPAL_GEM", "Flawed Opal Gemstone"),
            Drop("DYE_FLAME", "Flame Dye"),
        ),
        Family.BLOODFIEND to listOf(
            Drop("COVEN_SEAL", "Coven Seal"), Drop("BUBBA_BLISTER", "Bubba Blister"),
            Drop("CHOCOLATE_CHIP", "Fang-tastic Chocolate Chip"), Drop("GUARDIAN_LUCKY_BLOCK", "Guardian Lucky Block"),
            Drop("MCGRUBBER_BURGER", "McGrubber's Burger"), Drop("UNFANGED_VAMPIRE_PART", "Unfanged Vampire Part"),
            Drop("ENCHANTED_BOOK_BUNDLE_THE_ONE", "Enchanted Book Bundle"), Drop("DYE_SANGRIA", "Sangria Dye"),
        ),
    )
    private val names = drops.values.flatten().associate { it.id to it.name }

    fun drops(family: Family): List<Drop> = drops[family].orEmpty()

    fun isDrop(family: Family, id: String): Boolean = drops(family).any { it.id == id }

    fun dropForName(family: Family, name: String): String? {
        val cleanText = cleanText(name)
        return drops(family).firstOrNull { it.name.equals(cleanText, ignoreCase = true) }?.id
    }

    fun displayName(id: String): String = names[id] ?: id

    fun family(questTitle: String): Family? = SlayerBossLogic.nametag(questTitle)?.mob?.family

    fun isSackMessage(raw: String): Boolean = cleanText(raw).startsWith("[Sacks]")

    fun sackDrops(family: Family, changes: List<SackParser.Change>): List<SackDrop> = changes.mapNotNull { change ->
        if (change.delta <= 0) return@mapNotNull null
        dropForName(family, change.name)?.let { SackDrop(it, change.delta) }
    }

    @Serializable
    data class Tally(val bosses: Long = 0, val items: Map<String, Long> = emptyMap()) {
        init {
            require(bosses >= 0 && items.values.all { it > 0 })
        }

        fun withBoss(): Tally = copy(bosses = bosses + 1)

        fun withDrop(id: String, amount: Long): Tally {
            require(amount > 0)
            return copy(items = items + (id to (items[id] ?: 0) + amount))
        }
    }

    data class Line(val id: String, val amount: Long, val value: Double?)
    data class Valuation(val lines: List<Line>, val total: Double, val unpriced: Long) {
        fun perBoss(bosses: Long): Double? = if (bosses > 0) total / bosses else null
    }

    fun value(tally: Tally, price: (String) -> Double?): Valuation {
        val lines = tally.items.map { (id, amount) -> Line(id, amount, price(id)?.times(amount)) }
            .sortedWith(compareByDescending<Line> { it.value ?: -1.0 }.thenByDescending { it.amount }.thenBy { it.id })
        return Valuation(lines, lines.sumOf { it.value ?: 0.0 }, lines.filter { it.value == null }.sumOf { it.amount })
    }

    class Ledger {
        private val tallies = linkedMapOf<String, Tally>()
        val all: Map<String, Tally> get() = tallies

        operator fun get(boss: String): Tally = tallies[boss] ?: Tally()

        fun recordBoss(boss: String) {
            tallies[boss] = get(boss).withBoss()
        }

        fun recordDrop(boss: String, id: String, amount: Long) {
            tallies[boss] = get(boss).withDrop(id, amount)
        }

        fun replace(next: Map<String, Tally>) {
            tallies.clear()
            tallies.putAll(next)
        }

        fun clear() = tallies.clear()
    }

    class Attribution(private val graceMs: Long = ATTRIBUTION_GRACE_MS) {
        private var boss: String? = null
        private var endedAtMs: Long? = null

        var last: String? = null
            private set

        var questNumber = 0
            private set

        fun quest(title: String?, nowMs: Long) {
            if (title != null) {
                if (title != boss || endedAtMs != null) questNumber++
                boss = title
                last = title
                endedAtMs = null
            } else if (boss != null && endedAtMs == null) {
                endedAtMs = nowMs
            }
        }

        fun current(nowMs: Long): String? {
            val ended = endedAtMs ?: return boss
            return boss.takeIf { nowMs - ended <= graceMs }
        }

        fun clearActiveQuest() {
            boss = null
            endedAtMs = null
        }

        fun reset() {
            clearActiveQuest()
            last = null
        }
    }

    data class Gain(val boss: String, val id: String, val amount: Int)

    class InventoryDelta(private val settleMs: Long = INVENTORY_SETTLE_MS) {
        private class Pending(val gain: Gain, val observedAtMs: Long)

        private var last: Map<String, Int>? = null
        private var questNumber: Int? = null
        private val highWater = mutableMapOf<String, Int>()
        private val pending = ArrayDeque<Pending>()
        private var transferUntilMs = Long.MIN_VALUE

        fun observe(boss: String, questNumber: Int, counts: Map<String, Int>, nowMs: Long) {
            if (questNumber != this.questNumber) {
                this.questNumber = questNumber
                highWater.clear()
                last?.let(highWater::putAll)
            }
            val counting = last != null && nowMs >= transferUntilMs
            last = counts
            for ((id, count) in counts) {
                val mark = highWater[id] ?: 0
                if (count <= mark) continue
                highWater[id] = count
                if (counting) pending.addLast(Pending(Gain(boss, id, count - mark), nowMs))
            }
        }

        fun settled(nowMs: Long): List<Gain> = buildList {
            while (pending.firstOrNull()?.let { nowMs - it.observedAtMs >= settleMs } == true) add(pending.removeFirst().gain)
        }

        fun flush(): List<Gain> = pending.map { it.gain }.also { pending.clear() }

        fun externalTransfer(nowMs: Long) {
            pending.clear()
            last = null
            transferUntilMs = nowMs + settleMs
        }

        fun invalidate() {
            last = null
        }

        fun reset() {
            invalidate()
            questNumber = null
            highWater.clear()
            pending.clear()
            transferUntilMs = Long.MIN_VALUE
        }
    }
}
