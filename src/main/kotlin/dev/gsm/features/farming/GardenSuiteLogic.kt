package dev.gsm.features.farming

import dev.gsm.core.data.MarketNames
import dev.gsm.core.data.PriceService
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.util.ActiveClock
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.cleanText
import dev.gsm.util.parseDurationMillis
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import kotlin.math.abs
import kotlin.math.roundToLong

internal object GardenSuiteLogic {
    const val VISITOR_HEAD_SLOT = 13
    const val ACCEPT_OFFER_SLOT = 29
    const val VISITOR_CAPACITY = 5
    const val DEFAULT_COPPER_VALUE = 6_000.0
    const val DEFAULT_MAX_COINS_PER_COPPER = 8_000.0

    data class VisitorItem(val name: String, val id: String, val count: Long)
    data class VisitorRewards(
        val copper: Long,
        val farmingXp: Double,
        val gardenExperience: Double,
        val bonusItems: List<VisitorItem>,
    )
    data class VisitorOffer(val items: List<VisitorItem>, val rewards: VisitorRewards)
    data class ItemCost(val item: VisitorItem, val cost: Double?)
    enum class Recommendation { ACCEPT, DECLINE }
    data class VisitorValue(
        val items: List<ItemCost>,
        val totalCost: Double?,
        val coinsPerCopper: Double?,
        val copperValue: Double,
        val bonusValue: Double,
        val unpricedRewards: List<VisitorItem>,
        val net: Double?,
        val recommendation: Recommendation?,
    )

    data class VisitorPricing(val copperValue: Double, val maxCoinsPerCopper: Double)

    class VisitorOverlayCache<T : Any>(private val format: (VisitorOffer, VisitorValue) -> T) {
        private data class Slots(val menu: Any, val head: ItemStack, val accept: ItemStack) {
            fun matches(menu: Any, head: ItemStack, accept: ItemStack): Boolean =
                this.menu === menu && ItemStack.matches(this.head, head) && ItemStack.matches(this.accept, accept)
        }

        private data class QuoteKey(val priceVersion: Long, val pricing: VisitorPricing, val warnRareRewards: Boolean)

        private var slots: Slots? = null
        private var offer: VisitorOffer? = null
        private var quoteKey: QuoteKey? = null
        private var overlay: T? = null

        fun update(menu: Any, head: ItemStack, accept: ItemStack, prices: PriceService.Snapshot, pricing: VisitorPricing) =
            update(menu, head, accept, prices, pricing, warnRareRewards = true)

        fun update(
            menu: Any, head: ItemStack, accept: ItemStack, prices: PriceService.Snapshot, pricing: VisitorPricing, warnRareRewards: Boolean,
        ) {
            if (slots?.matches(menu, head, accept) != true) {
                slots = Slots(menu, head.copy(), accept.copy())
                offer = readOffer(head, accept)
                quoteKey = null
                overlay = null
            }
            val currentOffer = offer ?: return
            val key = QuoteKey(prices.snapshotVersion, pricing, warnRareRewards)
            if (key == quoteKey) return
            val value = evaluateVisitor(currentOffer, { prices.bazaar[it]?.buyPrice }, prices::unitPrice,
                copperValueCoins = pricing.copperValue, maxCoinsPerCopper = pricing.maxCoinsPerCopper)
            overlay = format(currentOffer, value)
            quoteKey = key
        }

        fun get(menu: Any, head: ItemStack, accept: ItemStack): T? =
            overlay?.takeIf { slots?.matches(menu, head, accept) == true }

        fun clear() {
            slots = null
            offer = null
            quoteKey = null
            overlay = null
        }

        private fun readOffer(head: ItemStack, accept: ItemStack): VisitorOffer? {
            if (!head.`is`(Items.PLAYER_HEAD) || accept.isEmpty) return null
            val acceptData = SkyBlockItemUtil.metadata(accept)
            if (!visitorGui(SkyBlockItemUtil.metadata(head).lore, acceptData.displayName)) return null
            return visitorOffer(acceptData.lore)
        }
    }

    enum class Crop(val displayName: String, val marketId: String, val enchantedId: String, val compactedId: String) {
        WHEAT("Wheat", "WHEAT", "ENCHANTED_WHEAT", "ENCHANTED_HAY_BALE"),
        CARROT("Carrot", "CARROT_ITEM", "ENCHANTED_CARROT", "ENCHANTED_GOLDEN_CARROT"),
        POTATO("Potato", "POTATO_ITEM", "ENCHANTED_POTATO", "ENCHANTED_BAKED_POTATO"),
        NETHER_WART("Nether Wart", "NETHER_STALK", "ENCHANTED_NETHER_STALK", "MUTANT_NETHER_STALK"),
        PUMPKIN("Pumpkin", "PUMPKIN", "ENCHANTED_PUMPKIN", "POLISHED_PUMPKIN"),
        MELON("Melon", "MELON", "ENCHANTED_MELON", "ENCHANTED_MELON_BLOCK"),
        COCOA("Cocoa Beans", "INK_SACK:3", "ENCHANTED_COCOA", "ENCHANTED_COOKIE"),
        CANE("Sugar Cane", "SUGAR_CANE", "ENCHANTED_SUGAR", "ENCHANTED_SUGAR_CANE"),
        CACTUS("Cactus", "CACTUS", "ENCHANTED_CACTUS_GREEN", "ENCHANTED_CACTUS"),
        MUSHROOM("Mushroom", "RED_MUSHROOM", "ENCHANTED_RED_MUSHROOM", "ENCHANTED_HUGE_MUSHROOM_2"),
        SUNFLOWER("Sunflower", "DOUBLE_PLANT", "ENCHANTED_SUNFLOWER", "COMPACTED_SUNFLOWER"),
        MOONFLOWER("Moonflower", "MOONFLOWER", "ENCHANTED_MOONFLOWER", "COMPACTED_MOONFLOWER"),
        WILD_ROSE("Wild Rose", "WILD_ROSE", "ENCHANTED_WILD_ROSE", "COMPACTED_WILD_ROSE"),
    }
    data class CropProduct(val crop: Crop, val units: Int)
    data class JacobMedal(val name: String, val percentile: Double?, val target: Long?, val delta: Long?)
    data class JacobContest(
        val crop: Crop,
        val timeLeftMillis: Long?,
        val collected: Long?,
        val medal: JacobMedal?,
        val nextMedal: JacobMedal? = null,
    )
    data class Composter(
        val status: String?,
        val organicMatter: String?,
        val fuel: String?,
        val timeLeft: String?,
        val storedCompost: String? = null,
    ) {
        val shortage: String?
            get() = when {
                isEmptyResource(fuel) || reports("Out of fuel") -> "Out of fuel"
                isEmptyResource(organicMatter) || reports("Out of organic matter") -> "Out of organic matter"
                reports("Empty") -> "Empty"
                else -> null
            }

        private fun reports(value: String) = status.equals(value, true) || timeLeft.equals(value, true)

        private fun isEmptyResource(value: String?): Boolean {
            if (value == null) return false
            if (value.equals("Empty", true) || value.equals("None", true)) return true
            return amountAtStart(value) == 0.0
        }
    }
    data class PlotSpray(val name: String, val timeLeftMillis: Long)
    data class GardenTab(
        val visitors: Int?,
        val nextVisitor: String?,
        val composter: Composter?,
        val spray: PlotSpray?,
        val farmingFortune: Double?,
    )

    data class FarmingRates(val cropsPerHour: Double, val coinsPerHour: Double?)

    class FarmingSession {
        private val cropGains = mutableMapOf<Crop, Long>()
        private var inventory: Map<Crop, Long>? = null
        private var inventorySince: Long? = null
        private var lastSackReportAt: Long? = null
        private val rebaseInventory = mutableSetOf<Crop>()
        private var transferUntil = Long.MIN_VALUE
        private var contestCrop: Crop? = null
        private var contestCollected: Long? = null
        private val clock = ActiveClock(MAX_IDLE_MILLIS)

        fun observeContest(contest: JacobContest?, now: Long) {
            val crop = contest?.crop
            if (contestCrop != crop) {
                contestCrop?.let(rebaseInventory::add)
                crop?.let(rebaseInventory::add)
                contestCrop = crop
                contestCollected = contest?.collected
                return
            }
            val collected = contest?.collected ?: return
            val previous = contestCollected
            if (previous == null || collected > previous) {
                if (previous != null) record(contest.crop, collected - previous, now)
                contestCollected = collected
            }
        }

        fun observeInventory(counts: Map<Crop, Long>?, now: Long, sackReport: Boolean = false) {
            val previous = inventory
            inventory = counts
            if (counts == null) {
                inventorySince = null
                lastSackReportAt = null
            } else if (previous == null) {
                inventorySince = now
            }
            val activeSince = if (sackReport && counts != null) {
                val previousReport = lastSackReportAt?.takeIf { now - it in 1..MAX_SACK_REPORT_MILLIS }
                lastSackReportAt = now
                maxOf(inventorySince ?: now, previousReport ?: (now - SACK_REPORT_MILLIS))
            } else null
            if (previous != null && counts != null && now >= transferUntil) {
                for ((crop, count) in counts) {
                    if (crop == contestCrop || crop in rebaseInventory) continue
                    record(crop, count - (previous[crop] ?: 0), now, activeSince)
                }
            }
            rebaseInventory.clear()
        }

        fun externalTransfer(now: Long) {
            transferUntil = now + TRANSFER_SETTLE_MILLIS
        }

        fun rates(price: (String) -> Double?): FarmingRates? {
            val elapsedMillis = clock.elapsed
            if (elapsedMillis < 1_000) return null
            var value = 0.0
            var fullyPriced = true
            for ((crop, count) in cropGains) {
                val pricePerCrop = unitSalePrice(crop, price)
                if (pricePerCrop == null) fullyPriced = false else value += pricePerCrop * count
            }
            val perHour = 3_600_000.0 / elapsedMillis
            return FarmingRates(cropGains.values.sum() * perHour, (value * perHour).takeIf { fullyPriced })
        }

        fun reset() {
            cropGains.clear()
            inventory = null
            inventorySince = null
            lastSackReportAt = null
            rebaseInventory.clear()
            transferUntil = Long.MIN_VALUE
            contestCrop = null
            contestCollected = null
            clock.reset()
        }

        private fun record(crop: Crop, units: Long, now: Long, activeSince: Long? = null) {
            if (units <= 0) return
            cropGains[crop] = (cropGains[crop] ?: 0) + units
            clock.activity(now, activeSince)
        }
    }

    private const val MAX_IDLE_MILLIS = 5_000L
    private const val SACK_REPORT_MILLIS = 30_000L
    private const val MAX_SACK_REPORT_MILLIS = 35_000L
    private const val TRANSFER_SETTLE_MILLIS = 1_000L
    private const val COMPACTOR_RATIO = 160
    private const val NUMBER = """[\d,]+(?:\.\d+)?[KMB]?"""
    private const val MEDALS = "Diamond|Platinum|Gold|Silver|Bronze"
    private val offersAccepted = Regex("""Offers Accepted:\s*([\d,]+)""", RegexOption.IGNORE_CASE)
    private val itemQuantity = Regex("""(.+?)\s+[x×]\s*([\d,]+)""", RegexOption.IGNORE_CASE)
    private val numericReward = Regex("""\+\s*($NUMBER)\s+(Copper|Farming XP|Garden Experience|Garden XP)(?:\s+.*)?""", RegexOption.IGNORE_CASE)
    private val rewardSuffix = Regex("""\s+(?:[♥❤✦★]|\p{Co})+\s*$""")
    private val numberAtStart = Regex("""^\s*($NUMBER)(?![\d.,])""", RegexOption.IGNORE_CASE)
    private val visitorCount = Regex("""Visitors:\s*\(?(\d+)\)?""", RegexOption.IGNORE_CASE)
    private val contestHeading = Regex("""Jacob['’]s (?:Farming )?Contest(?:\s*:\s*(.*))?""", RegexOption.IGNORE_CASE)
    private val contestCrop = Regex("""^(?:[○☘\p{Co}]\s*)?(?:Crop:\s*)?(.+?)(?:\s+Contest)?(?:\s+($NUMBER[dhms](?:\s*\d+[hms])*|\d{1,3}:\d{2}(?::\d{2})?))?$""", RegexOption.IGNORE_CASE)
    private val collectedCrops = Regex("""(?:Collected(?: Crops)?|Crops Collected)(?::\s*|\s+)($NUMBER)(?:\s+.*)?""", RegexOption.IGNORE_CASE)
    private val heldMedal = Regex("""($MEDALS) with ($NUMBER)""", RegexOption.IGNORE_CASE)
    private val nextMedal = Regex("""($MEDALS) (?:has|requires) \+($NUMBER)""", RegexOption.IGNORE_CASE)
    private val medal = Regex("""(?:(?:Medal|Bracket):\s*)?($MEDALS|No Medal|None)(?:\s*\(Top\s+(\d+(?:\.\d+)?)%\))?(?:(?:\s*:\s*|\s+)([+-]?$NUMBER)(?:\s+.*)?)?""", RegexOption.IGNORE_CASE)
    private val sprayLine = Regex("""(?:Spray|Plot Spray|Sprayonator):\s*(.+?)\s*\(([^()]+)\)""", RegexOption.IGNORE_CASE)
    private val fortuneAfter = Regex("""^(?:[☘\p{Co}]\s*)?Farming Fortune\s*:?\s*(?:[☘\p{Co}]\s*)?\+?($NUMBER)(?:\s+.*)?$""", RegexOption.IGNORE_CASE)
    private val fortuneBefore = Regex("""^(?:[☘\p{Co}]\s*)?\+?($NUMBER)\s+(?:[☘\p{Co}]\s*)?Farming Fortune$""", RegexOption.IGNORE_CASE)
    private val longerDuration = Regex("""(?:(\d+)d)?\s*(?:(\d+)h)?\s*(?:(\d+)m)?\s*(?:(\d+)s)?""", RegexOption.IGNORE_CASE)
    private val colonDuration = Regex("""(?:(\d+):)?(\d+):(\d{2})""")
    private val idAliases = mapOf(
        "CARROT" to "CARROT_ITEM",
        "POTATO" to "POTATO_ITEM",
        "NETHER_WART" to "NETHER_STALK",
        "ENCHANTED_NETHER_WART" to "ENCHANTED_NETHER_STALK",
        "MUTANT_NETHER_WART" to "MUTANT_NETHER_STALK",
        "HAY_BALE" to "HAY_BLOCK",
        "MELON" to "MELON_BLOCK",
        "MELON_SLICE" to "MELON",
        "ENCHANTED_MELON" to "ENCHANTED_MELON_BLOCK",
        "ENCHANTED_MELON_SLICE" to "ENCHANTED_MELON",
        "COCOA_BEAN" to "INK_SACK:3",
        "COCOA_BEANS" to "INK_SACK:3",
        "ENCHANTED_COCOA_BEAN" to "ENCHANTED_COCOA",
        "ENCHANTED_COCOA_BEANS" to "ENCHANTED_COCOA",
        "BROWN_MUSHROOM_BLOCK" to "HUGE_MUSHROOM_1",
        "RED_MUSHROOM_BLOCK" to "HUGE_MUSHROOM_2",
        "ENCHANTED_BROWN_MUSHROOM_BLOCK" to "ENCHANTED_HUGE_MUSHROOM_1",
        "ENCHANTED_RED_MUSHROOM_BLOCK" to "ENCHANTED_HUGE_MUSHROOM_2",
        "SUNFLOWER" to "DOUBLE_PLANT",
        "DEDICATION_IV" to "ENCHANTMENT_DEDICATION_4",
        "SPACE_HELMET" to "DCTR_SPACE_HELM",
    )
    private val cropNames = Crop.entries.associateBy { it.displayName.lowercase() } + mapOf(
        "carrots" to Crop.CARROT, "potatoes" to Crop.POTATO, "melon slices" to Crop.MELON,
        "melon slice" to Crop.MELON, "mushrooms" to Crop.MUSHROOM,
        "red mushroom" to Crop.MUSHROOM, "red mushrooms" to Crop.MUSHROOM,
        "brown mushroom" to Crop.MUSHROOM, "brown mushrooms" to Crop.MUSHROOM,
    )
    private val cropProducts = buildMap {
        for (crop in Crop.entries) {
            put(crop.marketId, CropProduct(crop, 1))
            put(crop.enchantedId, CropProduct(crop, COMPACTOR_RATIO))
            put(crop.compactedId, CropProduct(crop, COMPACTOR_RATIO * COMPACTOR_RATIO))
        }
        put("BROWN_MUSHROOM", CropProduct(Crop.MUSHROOM, 1))
        put("ENCHANTED_BROWN_MUSHROOM", CropProduct(Crop.MUSHROOM, COMPACTOR_RATIO))
        put("ENCHANTED_HUGE_MUSHROOM_1", CropProduct(Crop.MUSHROOM, COMPACTOR_RATIO * COMPACTOR_RATIO))
        put("ENCHANTED_HAY_BLOCK", CropProduct(Crop.WHEAT, 9 * COMPACTOR_RATIO))
        put("HAY_BLOCK", CropProduct(Crop.WHEAT, 9))
    }
    private val rareRewardNames = setOf(
        "overgrown grass", "green bandana", "flowering bouquet", "dedication iv", "music rune i", "space helmet",
        "cultivating i", "replenish i", "delicate v", "copper dye", "jungle key", "fruit bowl", "harvest harbinger v",
        "hypercharge chip", "quickdraw chip", "farming exp boost", "velvet top hat", "cashmere jacket", "satin trousers",
        "oxford shoes", "wild strawberry dye", "unfulfilled jerryseed",
    )
    private val knownRewards = setOf("OVERGROWN_GRASS", "GREEN_BANDANA", "FLOWERING_BOUQUET", "ENCHANTMENT_DEDICATION_4", "DCTR_SPACE_HELM")
    private val composterFields = setOf("organic matter", "fuel", "time left", "stored compost", "status")

    fun visitorGui(headLore: List<String>, offerName: String): Boolean =
        cleanText(offerName).equals("Accept Offer", true) &&
            headLore.any { line ->
                val text = cleanText(line)
                text.startsWith("Times Visited:", ignoreCase = true) || text.equals("Times Visited", true) ||
                    offersAccepted.matches(text)
            }

    fun bazaarId(displayName: String): String {
        val normalized = SkyBlockNumbers.normalizeItemId(displayName)
        return idAliases[normalized] ?: MarketNames.ids(normalized).firstOrNull() ?: normalized
    }

    fun visitorOffer(raw: List<String>): VisitorOffer? {
        val lines = raw.map(::cleanText)
        val heading = lines.indexOfFirst { heading(it, "Items Required") }
        if (heading < 0) return null
        val items = lines.drop(heading + 1).takeWhile { it.isNotEmpty() && !heading(it, "Rewards") }
            .map { visitorItem(it) ?: return null }
        if (items.isEmpty()) return null

        val rewardHeading = lines.indexOfFirst { heading(it, "Rewards") }
        val rewardLines = if (rewardHeading >= 0) lines.drop(rewardHeading + 1).dropWhile(String::isEmpty)
            .takeWhile(String::isNotEmpty) else lines.drop(heading + 1 + items.size)
        var copper = 0L
        var farmingXp = 0.0
        var gardenExperience = 0.0
        val bonuses = buildList {
            for (line in rewardLines) {
                val match = numericReward.matchEntire(line)
                if (match != null) {
                    val amount = amount(match.groupValues[1]) ?: continue
                    when (match.groupValues[2].lowercase()) {
                        "copper" -> count(match.groupValues[1])?.let { copper += it }
                        "farming xp" -> farmingXp += amount
                        else -> gardenExperience += amount
                    }
                    continue
                }
                val item = visitorItem(line.replace(rewardSuffix, "").removePrefix("+").trim()) ?: continue
                if (item.id in knownRewards || rewardHeading >= 0 && !line.endsWith('!')) add(item)
            }
        }
        return VisitorOffer(items, VisitorRewards(copper, farmingXp, gardenExperience, bonuses))
    }

    fun rareRewards(offer: VisitorOffer): List<VisitorItem> =
        offer.rewards.bonusItems.filter { cleanText(it.name).lowercase() in rareRewardNames }

    fun evaluateVisitor(
        offer: VisitorOffer,
        materialPrice: (String) -> Double?,
        rewardPrice: (String) -> Double? = materialPrice,
        copperValueCoins: Double = DEFAULT_COPPER_VALUE,
        maxCoinsPerCopper: Double = DEFAULT_MAX_COINS_PER_COPPER,
    ): VisitorValue {
        val items = offer.items.map { ItemCost(it, priced(it, materialPrice)) }
        val totalCost = items.sumOf { it.cost ?: 0.0 }.takeIf { it.isFinite() && items.all { item -> item.cost != null } }
        val copper = offer.rewards.copper
        val copperValue = copper * copperValueCoins
        val coinsPerCopper = totalCost?.takeIf { copper > 0 }?.div(copper)
        val unpricedRewards = mutableListOf<VisitorItem>()
        val bonusValue = offer.rewards.bonusItems.sumOf {
            priced(it, rewardPrice) ?: run {
                unpricedRewards.add(it)
                0.0
            }
        }
        val net = totalCost?.let { (copperValue + bonusValue - it).takeIf(Double::isFinite) }
        val recommendation = when {
            net == null -> null
            net >= 0 || coinsPerCopper != null && coinsPerCopper < maxCoinsPerCopper -> Recommendation.ACCEPT
            unpricedRewards.isEmpty() -> Recommendation.DECLINE
            else -> null
        }
        return VisitorValue(items, totalCost, coinsPerCopper, copperValue, bonusValue, unpricedRewards, net, recommendation)
    }

    fun jacobContest(raw: List<String>): JacobContest? {
        val lines = raw.map(::cleanText)
        val (index, header) = lines.withIndex().firstNotNullOfOrNull { (index, line) ->
            contestHeading.matchEntire(line)?.let { index to it.groupValues[1] }
        } ?: return null
        val details = lines.drop(index + 1).take(6).filter(String::isNotEmpty)
        val (crop, inlineTime) = (listOf(header) + details).firstNotNullOfOrNull { line ->
            val match = contestCrop.matchEntire(line) ?: return@firstNotNullOfOrNull null
            val crop = cropNames[match.groupValues[1].lowercase()] ?: return@firstNotNullOfOrNull null
            crop to duration(match.groupValues[2])
        } ?: return null
        val timeLeft = inlineTime ?: details.firstNotNullOfOrNull { line ->
            field(line, "Time Left")?.let(::duration) ?: duration(line)
        }
        val held = details.firstNotNullOfOrNull(heldMedal::matchEntire)
        val collected = details.firstNotNullOfOrNull { line ->
            collectedCrops.matchEntire(line)?.groupValues?.get(1)?.let(::count)
        } ?: held?.let { count(it.groupValues[2]) }
        val bracket = held?.let { JacobMedal(medalName(it.groupValues[1]), null, null, null) } ?: details.firstNotNullOfOrNull { line ->
            val match = medal.matchEntire(line) ?: return@firstNotNullOfOrNull null
            val (label, percent, progress) = match.destructured
            val delta = progress.takeIf { it.startsWith('+') || it.startsWith('-') }
                ?.let { value -> count(value.drop(1))?.let { if (value.startsWith('-')) -it else it } }
            JacobMedal(medalName(label), percent.toDoubleOrNull(), if (delta == null) count(progress) else null, delta)
        }
        val next = details.firstNotNullOfOrNull { line ->
            val match = nextMedal.matchEntire(line) ?: return@firstNotNullOfOrNull null
            JacobMedal(medalName(match.groupValues[1]), null, null, count(match.groupValues[2]))
        }
        return JacobContest(crop, timeLeft, collected, bracket, next)
    }

    private fun medalName(label: String) = label.lowercase().replaceFirstChar(Char::uppercaseChar)

    fun tab(raw: List<String>): GardenTab {
        val lines = raw.map(::cleanText)
        val visitors = lines.firstNotNullOfOrNull { visitorCount.matchEntire(it)?.groupValues?.get(1)?.toIntOrNull() }
        val nextVisitor = lines.firstNotNullOfOrNull { field(it, "Next Visitor") }
        val composter = lines.indexOfFirst { it.startsWith("Composter:", true) }.takeIf { it >= 0 }?.let { index ->
            val fields = lines.drop(index + 1).takeWhile { it.substringBefore(':').trim().lowercase() in composterFields }
            Composter(
                status = field(lines[index], "Composter") ?: fields.firstNotNullOfOrNull { field(it, "Status") },
                organicMatter = fields.firstNotNullOfOrNull { field(it, "Organic Matter") },
                fuel = fields.firstNotNullOfOrNull { field(it, "Fuel") },
                timeLeft = fields.firstNotNullOfOrNull { field(it, "Time Left") },
                storedCompost = fields.firstNotNullOfOrNull { field(it, "Stored Compost") },
            )
        }
        val spray = (GardenParsers.sprayStatus(lines) as? GardenParsers.SprayStatus.Active)
            ?.let { PlotSpray(it.bait, it.remaining) }
            ?: lines.firstNotNullOfOrNull { line ->
                val match = sprayLine.matchEntire(line) ?: return@firstNotNullOfOrNull null
                duration(match.groupValues[2])?.let { PlotSpray(match.groupValues[1], it) }
            }
        return GardenTab(visitors, nextVisitor, composter, spray, farmingFortune(lines))
    }

    fun farmingFortune(raw: List<String>): Double? = raw.firstNotNullOfOrNull {
        val text = cleanText(it)
        (fortuneAfter.matchEntire(text) ?: fortuneBefore.matchEntire(text))?.groupValues?.get(1)?.let(::amount)
    }

    fun cropProduct(id: String): CropProduct? = cropProducts[id]

    fun cropByName(name: String): Crop? = cropNames[cleanText(name).lowercase()]

    private fun unitSalePrice(crop: Crop, price: (String) -> Double?): Double? {
        if (crop == Crop.MUSHROOM) {
            val red = price(crop.enchantedId).positivePrice()
            val brown = price("ENCHANTED_BROWN_MUSHROOM").positivePrice()
            val enchanted = listOfNotNull(red, brown)
            if (enchanted.isNotEmpty()) return enchanted.average() / COMPACTOR_RATIO
            return listOfNotNull(price(crop.marketId).positivePrice(), price("BROWN_MUSHROOM").positivePrice())
                .takeIf { it.isNotEmpty() }?.average()
        }
        return price(crop.enchantedId).positivePrice()?.div(COMPACTOR_RATIO)
            ?: price(crop.marketId).positivePrice()
    }

    private fun visitorItem(line: String): VisitorItem? {
        if (line.isBlank()) return null
        val match = itemQuantity.matchEntire(line)
        val name = match?.groupValues?.get(1) ?: line
        val id = bazaarId(name).takeIf(String::isNotEmpty) ?: return null
        val count = if (match == null) 1 else SkyBlockNumbers.parseGroupedLong(match.groupValues[2]) ?: return null
        return VisitorItem(name, id, count).takeIf { count > 0 }
    }

    private fun priced(item: VisitorItem, price: (String) -> Double?): Double? =
        price(item.id).positivePrice()?.times(item.count)?.takeIf(Double::isFinite)

    private fun Double?.positivePrice() = this?.takeIf { it.isFinite() && it > 0 }
    private fun heading(line: String, name: String) = line.removeSuffix(":").equals(name, true)
    private fun field(line: String, label: String): String? =
        line.substringAfter(':', "").trim().takeIf { it.isNotEmpty() && line.substringBefore(':').equals(label, true) }

    private fun amountAtStart(text: String): Double? = numberAtStart.find(text)?.groupValues?.get(1)?.let(::amount)

    private fun count(raw: String): Long? = amount(raw)?.takeIf { it < Long.MAX_VALUE }?.let { value ->
        value.roundToLong().takeIf { abs(value - it) < 0.001 }
    }

    private fun amount(raw: String): Double? = SkyBlockNumbers.parseCompactNumber(raw)?.takeIf { it >= 0 }

    fun duration(text: String): Long? {
        if (text.isBlank()) return null
        parseDurationMillis(text.lowercase())?.let { return it }
        val seconds = colonDuration.matchEntire(text)?.let { match ->
            val (hours, minutes, seconds) = match.destructured
            (hours.toDoubleOrNull() ?: 0.0) * 3_600 + minutes.toDouble() * 60 + seconds.toDouble()
        } ?: longerDuration.matchEntire(text)?.let { match ->
            val parts = match.groupValues.drop(1).map { it.toDoubleOrNull() ?: 0.0 }
            parts.zip(listOf(86_400, 3_600, 60, 1)).sumOf { (value, factor) -> value * factor }
        } ?: return null
        return (seconds * 1_000).takeIf { it.isFinite() && it < Long.MAX_VALUE }?.toLong()
    }
}
