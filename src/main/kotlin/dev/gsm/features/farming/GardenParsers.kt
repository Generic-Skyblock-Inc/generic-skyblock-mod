package dev.gsm.features.farming

import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.cleanText
import dev.gsm.util.parseDurationMillis

internal object GardenParsers {
    data class Spawn(val plot: String, val count: Int)
    data class OfflineSpawns(val plots: List<String>, val count: Int)
    data class Spray(val plot: String, val bait: String, val amount: Int) {
        val durationMillis: Long
            get() = when (amount) {
                3 -> 45 * 60_000L
                5 -> 60 * 60_000L
                else -> 30 * 60_000L
            }
    }
    data class Pests(val alive: Int?, val plots: List<String>?, val plot: PlotPests? = null)
    data class PlotPests(val name: String, val count: Int?)
    sealed interface PestCooldown {
        data object Ready : PestCooldown
        data object MaxPests : PestCooldown
        data class Waiting(val remaining: Long) : PestCooldown
    }
    data class Repellent(val tier: String, val remaining: Long)
    sealed interface SprayStatus {
        data object None : SprayStatus
        data class Active(val bait: String, val remaining: Long) : SprayStatus
    }

    private val single = Regex("""\w+! A .+? Pest has appeared in (?:Plot - (.+)|The Barn)!""")
    private val multiple = Regex("""\w+! (\d+) .+? Pests? have spawned in (?:Plot - (.+)|The Barn)!""")
    private val offline = Regex("""GROSS! While you were offline, (?:(?:([\d,]+)(?: [\uE018\uE07F])?)|[\uE018\uE07F]) Pests? spawned in Plots (.+)!""")
    private val currentPlot = Regex("""(?:Plot - (.+?)|(The Barn))(?:\s*[\uE018\uE07F]\s*x(\d+))?""")
    private val tabSpray = Regex("""Spray: (.+?) \(([^()]+)\)""")
    private val spray = Regex("""SPRAYONATOR! You sprayed Plot - (.+?) with (?:(\d+) )?(.+)!""")
    private val counts = Regex("""(?:Pests|Alive|Active Pests|Total Pests):\s*(?:[\p{Co}]\s*)?x?(\d+)(?:/\d+)?(?:\s+Alive)?""", RegexOption.IGNORE_CASE)
    private val areaCount = Regex("""(?:The Garden|Plot - .+?)\s*[\uE018\uE07F]\s*x(\d+)""")
    private val plots = Regex("""(?:Active )?Plots:\s*(.*)""", RegexOption.IGNORE_CASE)
    private val cooldown = Regex("""Cooldown: (.+)""")
    private val repellent = Regex("""Repellent: (.+?) \(([^()]+)\)""")
    private val fullTraps = Regex("""Full Traps: (.+)""")
    private val noBaitTraps = Regex("""No Bait: (.+)""")
    private val trapNumber = Regex("""#(\d+)""")
    private const val PEST_WIDGET_LINES = 10
    private const val COOLDOWN_READY = "READY"
    private const val COOLDOWN_MAX_PESTS = "MAX PESTS"
    private val plotSeparators = Regex(""",\s*|\s+and\s+""")

    fun spawn(raw: String): Spawn? {
        val text = cleanText(raw)
        single.matchEntire(text)?.let { return Spawn(it.groupValues[1].ifEmpty { "The Barn" }, 1) }
        val match = multiple.matchEntire(text) ?: return null
        val amount = match.groupValues[1].toIntOrNull()?.takeIf { it > 0 } ?: return null
        return Spawn(match.groupValues[2].ifEmpty { "The Barn" }, amount)
    }

    fun offlineSpawns(raw: String): OfflineSpawns? {
        val (reportedCount, plots) = offline.matchEntire(cleanText(raw))?.destructured ?: return null
        val affected = plotNames(plots).takeIf { it.isNotEmpty() } ?: return null
        val count = if (reportedCount.isEmpty()) affected.size else {
            SkyBlockNumbers.parseGroupedInt(reportedCount)?.takeIf { it > 0 } ?: return null
        }
        return OfflineSpawns(affected, count)
    }

    fun sprayStatus(raw: List<String>): SprayStatus? = raw.firstNotNullOfOrNull { line ->
        val text = cleanText(line)
        if (text == "Spray: None") SprayStatus.None else tabSpray.matchEntire(text)?.let {
            val (bait, duration) = it.destructured
            parseDurationMillis(duration)?.let { remaining -> SprayStatus.Active(bait, remaining) }
        }
    }

    fun clearsSprays(raw: String): Boolean =
        cleanText(raw) == "SPLASH! Your Garden was cleared of all active Sprayonator effects!"

    fun currentPlot(raw: List<String>): PlotPests? = raw.firstNotNullOfOrNull { line ->
        val text = cleanText(line).trimStart('⏣', 'ф', '\uE067', '\uE020').trim()
        currentPlot.matchEntire(text)?.let {
            PlotPests(it.groupValues[1].ifEmpty { it.groupValues[2] }, it.groupValues[3].toIntOrNull())
        }
    }

    fun spray(raw: String): Spray? {
        val match = spray.matchEntire(cleanText(raw)) ?: return null
        val amount = match.groupValues[2].ifEmpty { "1" }.toIntOrNull()?.takeIf { it > 0 } ?: return null
        return Spray(match.groupValues[1], match.groupValues[3], amount)
    }

    fun pests(raw: List<String>): Pests {
        val lines = raw.map(::cleanText)
        val heading = lines.indexOf("Pests:")
        val widget = if (heading >= 0) pestWidget(lines, heading) else emptyList()
        val alive = lines.firstNotNullOfOrNull { counts.matchEntire(it)?.groupValues?.get(1)?.toIntOrNull() }
            ?: sidebarPests(widget)
        val plots = lines.firstNotNullOfOrNull { line ->
            plots.matchEntire(line)?.groupValues?.get(1)?.let(::plotNames)
        }
        return Pests(alive, plots, currentPlot(widget))
    }

    fun pestCooldown(raw: List<String>): PestCooldown? = pestWidget(raw).firstNotNullOfOrNull { line ->
        val value = cooldown.matchEntire(line)?.groupValues?.get(1) ?: return@firstNotNullOfOrNull null
        when {
            value.startsWith(COOLDOWN_READY) -> PestCooldown.Ready
            value.startsWith(COOLDOWN_MAX_PESTS) -> PestCooldown.MaxPests
            else -> GardenSuiteLogic.duration(value)?.let {
                if (it == 0L) PestCooldown.Ready else PestCooldown.Waiting(it)
            }
        }
    }

    fun repellent(raw: List<String>): Repellent? = pestWidget(raw).firstNotNullOfOrNull { line ->
        val (tier, time) = repellent.matchEntire(line)?.destructured ?: return@firstNotNullOfOrNull null
        GardenSuiteLogic.duration(time)?.let { Repellent(tier.lowercase(), it) }
    }

    private fun pestWidget(raw: List<String>): List<String> {
        val lines = raw.map(::cleanText)
        return pestWidget(lines, lines.indexOf("Pests:"))
    }

    private fun pestWidget(lines: List<String>, heading: Int): List<String> =
        if (heading < 0) emptyList() else lines.drop(heading + 1).take(PEST_WIDGET_LINES).takeWhile(String::isNotEmpty)

    fun hasNoRepellent(raw: List<String>): Boolean = pestWidget(raw).any { it.equals("Repellent: None", true) }

    fun fullTraps(raw: List<String>): Set<Int>? = trapNumbers(raw, fullTraps)

    fun noBaitTraps(raw: List<String>): Set<Int>? = trapNumbers(raw, noBaitTraps)

    private fun trapNumbers(raw: List<String>, label: Regex): Set<Int>? = raw.firstNotNullOfOrNull { line ->
        val value = label.matchEntire(cleanText(line))?.groupValues?.get(1) ?: return@firstNotNullOfOrNull null
        if (value.equals("None", true)) emptySet()
        else trapNumber.findAll(value).mapNotNullTo(sortedSetOf<Int>()) { it.groupValues[1].toIntOrNull() }.takeIf { it.isNotEmpty() }
    }

    fun sidebarPests(raw: List<String>): Int? = raw.firstNotNullOfOrNull { line ->
        val text = cleanText(line).trimStart('⏣', 'ф', '\uE067', '\uE020').trim()
        areaCount.matchEntire(text)?.takeIf { text.startsWith("The Garden") }?.groupValues?.get(1)?.toIntOrNull()
            ?: 0.takeIf { text == "The Garden" }
    }

    private fun plotNames(raw: String): List<String> =
        raw.split(plotSeparators).map(String::trim).filter { it.isNotEmpty() && !it.equals("None", true) }.distinct()
}
