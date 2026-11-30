package dev.gsm.features.farming

import dev.gsm.features.farming.GardenSuiteLogic.Crop
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.stripFormatting
import java.util.EnumMap
import kotlin.math.abs

internal object FarmingStatsLogic {
    fun rareCrop(raw: String): String? = rareCrop.matchEntire(stripFormatting(raw).trim())?.groupValues?.get(1)

    data class Milestone(val tier: Int, val progress: Long, val needed: Long?) {
        val remaining: Long? get() = needed?.let { (it - progress).coerceAtLeast(0) }
        val fraction: Double? get() = needed?.takeIf { it > 0 }?.let { progress.toDouble() / it }
    }

    sealed interface TabProgress {
        data class Percent(val value: Double) : TabProgress
        data object Max : TabProgress
    }

    data class TabMilestone(val crop: Crop, val tier: Int, val progress: TabProgress)

    data class MenuMilestone(val crop: Crop, val total: Long)

    data class Angles(val yaw: Float, val pitch: Float)

    data class RankedCrop(val crop: Crop, val millisToNext: Long)

    private val rareCrop = Regex("""(?:VERY )?RARE CROP! ([^(]+?)(?: \(.*)?""")
    private val tabMilestone = Regex("""^(.+?) (\d+): (?:([\d.]+)%|(MAX))$""")
    private val harvestLine = Regex("""^Harvest (.+?) on .*""")
    private val totalLine = Regex("""^Total: ([\d,]+)$""")
    private val cropFortuneLine = Regex("""^(?:[☘\p{Co}]\s*)?(.+?) Fortune\s*:?\s*(?:[☘\p{Co}]\s*)?\+?([\d,]+(?:\.\d+)?)$""")
    private const val MAX_IDLE_MILLIS = 5_000L
    private const val MIN_ACTIVE_MILLIS = 3_000L

    private val tools = listOf(
        "THEORETICAL_HOE_WHEAT" to Crop.WHEAT,
        "THEORETICAL_HOE_CARROT" to Crop.CARROT,
        "THEORETICAL_HOE_POTATO" to Crop.POTATO,
        "THEORETICAL_HOE_WARTS" to Crop.NETHER_WART,
        "THEORETICAL_HOE_CANE" to Crop.CANE,
        "THEORETICAL_HOE_WILD_ROSE" to Crop.WILD_ROSE,
        "PUMPKIN_DICER" to Crop.PUMPKIN,
        "MELON_DICER" to Crop.MELON,
        "COCO_CHOPPER" to Crop.COCOA,
        "CACTUS_KNIFE" to Crop.CACTUS,
        "FUNGI_CUTTER" to Crop.MUSHROOM,
    )
    private const val TIME_FLOWER_TOOL = "THEORETICAL_HOE_SUNFLOWER"

    private val angles = mapOf(
        Crop.CACTUS to Angles(-90f, 0f),
        Crop.WHEAT to Angles(90f, 0f),
        Crop.CARROT to Angles(-90f, 2.8f),
        Crop.POTATO to Angles(-90f, 2.8f),
        Crop.NETHER_WART to Angles(90f, 0f),
        Crop.PUMPKIN to Angles(90f, -58.5f),
        Crop.MELON to Angles(90f, -58.5f),
        Crop.COCOA to Angles(180f, -45f),
        Crop.CANE to Angles(-135f, 0f),
        Crop.MUSHROOM to Angles(116.5f, 0f),
        Crop.SUNFLOWER to Angles(45f, 0f),
        Crop.MOONFLOWER to Angles(45f, 0f),
        Crop.WILD_ROSE to Angles(45f, 0f),
    )

    fun toolCrop(id: String?, night: Boolean): Crop? {
        if (id == null) return null
        if (id.startsWith(TIME_FLOWER_TOOL)) return if (night) Crop.MOONFLOWER else Crop.SUNFLOWER
        return tools.firstOrNull { id.startsWith(it.first) }?.second
    }

    fun isNight(dayTime: Long): Boolean = Math.floorMod(dayTime, 24_000L) >= 12_000L

    fun optimalAngles(crop: Crop): Angles = angles.getValue(crop)

    fun wrapDegrees(value: Float): Float {
        val wrapped = ((value % 360f) + 360f) % 360f
        return if (wrapped >= 180f) wrapped - 360f else wrapped
    }

    fun yawOffset(current: Float, target: Float): Float = wrapDegrees(current - target)

    fun milestoneFromTotal(thresholds: List<Long>, total: Long): Milestone? {
        if (thresholds.isEmpty() || total < 0) return null
        var remaining = total
        for ((tier, needed) in thresholds.withIndex()) {
            if (remaining < needed) return Milestone(tier, remaining, needed)
            remaining -= needed
        }
        return Milestone(thresholds.size, remaining, null)
    }

    fun milestoneFromTab(thresholds: List<Long>, tab: TabMilestone): Milestone? {
        if (thresholds.isEmpty()) return null
        if (tab.progress == TabProgress.Max || tab.tier >= thresholds.size) return Milestone(tab.tier, 0, null)
        val percent = (tab.progress as TabProgress.Percent).value.coerceIn(0.0, 100.0)
        val needed = thresholds[tab.tier]
        return Milestone(tab.tier, (needed * percent / 100).toLong(), needed)
    }

    fun advance(thresholds: List<Long>, milestone: Milestone, amount: Long): Milestone {
        if (amount <= 0) return milestone
        var tier = milestone.tier
        var progress = milestone.progress + amount
        var needed = milestone.needed ?: return milestone.copy(progress = progress)
        while (progress >= needed) {
            progress -= needed
            tier++
            needed = thresholds.getOrNull(tier) ?: return Milestone(tier, progress, null)
        }
        return Milestone(tier, progress, needed)
    }

    fun tabMilestones(raw: List<String>): List<TabMilestone> {
        val lines = raw.map { stripFormatting(it).trim() }
        val heading = lines.indexOf("Crop Milestones:")
        if (heading < 0) return emptyList()
        return lines.drop(heading + 1).takeWhile { it.isNotEmpty() && !it.endsWith(":") }.mapNotNull { line ->
            val match = tabMilestone.matchEntire(line) ?: return@mapNotNull null
            val crop = GardenSuiteLogic.cropByName(match.groupValues[1]) ?: return@mapNotNull null
            val tier = match.groupValues[2].toIntOrNull() ?: return@mapNotNull null
            val progress = if (match.groupValues[4].isNotEmpty()) TabProgress.Max
            else TabProgress.Percent(match.groupValues[3].toDoubleOrNull() ?: return@mapNotNull null)
            TabMilestone(crop, tier, progress)
        }
    }

    fun menuMilestone(lore: List<String>): MenuMilestone? {
        val lines = lore.map { stripFormatting(it).trim() }
        val crop = lines.firstNotNullOfOrNull { harvestLine.matchEntire(it)?.groupValues?.get(1) }
            ?.let(GardenSuiteLogic::cropByName) ?: return null
        val total = lines.firstNotNullOfOrNull { totalLine.matchEntire(it)?.groupValues?.get(1) }
            ?.let(SkyBlockNumbers::parseGroupedLong) ?: return null
        return MenuMilestone(crop, total)
    }

    fun cropFortune(raw: List<String>, crop: Crop): Double? = raw.firstNotNullOfOrNull { line ->
        val match = cropFortuneLine.matchEntire(stripFormatting(line).trim()) ?: return@firstNotNullOfOrNull null
        val named = GardenSuiteLogic.cropByName(match.groupValues[1]) ?: return@firstNotNullOfOrNull null
        if (named != crop) null else SkyBlockNumbers.parseGroupedDouble(match.groupValues[2])
    }

    fun rankByTimeToNext(milestones: Map<Crop, Milestone>, speeds: Map<Crop, Double>): List<RankedCrop> =
        milestones.mapNotNull { (crop, milestone) ->
            val remaining = milestone.remaining ?: return@mapNotNull null
            val perHour = speeds[crop]?.takeIf { it > 0 } ?: return@mapNotNull null
            RankedCrop(crop, (remaining / perHour * 3_600_000).toLong())
        }.sortedBy { it.millisToNext }

    fun span(millis: Long): String {
        val seconds = millis.coerceAtLeast(0) / 1_000
        val days = seconds / 86_400
        val hours = seconds % 86_400 / 3_600
        val minutes = seconds % 3_600 / 60
        return when {
            days > 0 -> "${days}d ${hours}h"
            hours > 0 -> "${hours}h ${minutes}m"
            minutes > 0 -> "${minutes}m ${seconds % 60}s"
            else -> "${seconds}s"
        }
    }

    class CropSpeeds {
        private class Rate(var gained: Long = 0, var activeMillis: Long = 0, var lastGainAt: Long? = null)

        private val rates = EnumMap<Crop, Rate>(Crop::class.java)
        private var tool: String? = null
        private var counter: Long? = null

        fun observe(toolKey: String?, crop: Crop?, toolCounter: Long?, now: Long): Long {
            val previousTool = tool
            val previousCounter = counter
            tool = toolKey
            counter = toolCounter
            if (crop == null || toolKey == null || toolCounter == null || previousTool != toolKey || previousCounter == null) return 0
            val gain = toolCounter - previousCounter
            if (gain <= 0) return 0
            val rate = rates.getOrPut(crop, ::Rate)
            rate.lastGainAt?.let { rate.activeMillis += (now - it).coerceIn(0, MAX_IDLE_MILLIS) }
            rate.lastGainAt = now
            rate.gained += gain
            return gain
        }

        fun perHour(crop: Crop): Double? {
            val rate = rates[crop] ?: return null
            if (rate.activeMillis < MIN_ACTIVE_MILLIS) return null
            return rate.gained * 3_600_000.0 / rate.activeMillis
        }

        fun all(): Map<Crop, Double> = rates.keys.mapNotNull { crop -> perHour(crop)?.let { crop to it } }.toMap()

        fun activeHours(crop: Crop): Double? = rates[crop]?.activeMillis?.takeIf { it >= MIN_ACTIVE_MILLIS }?.div(3_600_000.0)

        fun reset() {
            rates.clear()
            tool = null
            counter = null
        }
    }

    class MilestoneBook {
        private val states = EnumMap<Crop, Milestone>(Crop::class.java)

        val all: Map<Crop, Milestone> get() = states

        operator fun get(crop: Crop): Milestone? = states[crop]

        fun observeTab(entry: TabMilestone, thresholds: List<Long>) {
            val fromTab = milestoneFromTab(thresholds, entry) ?: return
            val known = states[entry.crop]
            if (known != null && known.tier == fromTab.tier && closeEnough(known, fromTab)) return
            states[entry.crop] = fromTab
        }

        fun observeTotal(crop: Crop, total: Long, thresholds: List<Long>) {
            milestoneFromTotal(thresholds, total)?.let { states[crop] = it }
        }

        fun add(crop: Crop, amount: Long, thresholds: List<Long>) {
            val known = states[crop] ?: return
            states[crop] = advance(thresholds, known, amount)
        }

        fun reset() = states.clear()

        private fun closeEnough(known: Milestone, tab: Milestone): Boolean {
            val needed = tab.needed ?: return known.needed == null
            return abs(known.progress - tab.progress) <= needed * TAB_TOLERANCE
        }

        private companion object {
            const val TAB_TOLERANCE = 0.011
        }
    }
}
