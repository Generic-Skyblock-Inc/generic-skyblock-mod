package dev.gsm.features.events

import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.formatRemaining
import dev.gsm.util.stripFormatting
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

internal object MayorLogic {
    data class Official(val name: String, val perks: List<String>)
    data class Candidate(val name: String, val votes: Long)
    data class Election(val year: Long, val candidates: List<Candidate>) {
        val leader: Candidate? get() = candidates.maxByOrNull { it.votes }
    }

    data class Snapshot(val mayor: Official, val minister: Official?, val openElection: Election?) {
        val isJerry: Boolean get() = mayor.name == JERRY

        fun hasPerk(name: String, perkpocalypsePerk: String? = null): Boolean =
            mayor.perks.any { it.equals(name, ignoreCase = true) } ||
                minister?.perks?.any { it.equals(name, ignoreCase = true) } == true ||
                (isJerry && perkpocalypsePerk?.equals(name, ignoreCase = true) == true)
    }

    data class PerkpocalypsePerk(val perk: String, val expiresAt: Long)

    fun parse(json: JsonObject): Snapshot? {
        val mayor = json["mayor"].obj() ?: return null
        val name = mayor.text("name") ?: return null
        val minister = mayor["minister"].obj()?.let { minister ->
            minister.text("name")?.let { Official(it, listOfNotNull(minister["perk"].obj()?.text("name"))) }
        }
        val election = json["current"].obj()?.let { current ->
            val year = (current["year"] as? JsonPrimitive)?.longOrNull ?: return@let null
            Election(year, current.list("candidates").mapNotNull { candidate ->
                val candidateName = candidate.text("name") ?: return@mapNotNull null
                Candidate(candidateName, (candidate["votes"] as? JsonPrimitive)?.longOrNull ?: 0)
            })
        }
        return Snapshot(Official(name, mayor.list("perks").mapNotNull { it.text("name") }), minister, election)
    }

    fun termEndsAt(now: Long): Long = nextYearly(now, termStartOffset)

    fun electionOpensAt(now: Long): Long = nextYearly(now, electionOpenOffset)

    fun perkpocalypseSwitchAt(now: Long): Long {
        val termEnd = termEndsAt(now)
        val termStart = termEnd - SkyBlockCalendar.YEAR_MS
        val next = termStart + ((now - termStart) / PERKPOCALYPSE_MS + 1) * PERKPOCALYPSE_MS
        return minOf(next, termEnd)
    }

    fun perkpocalypsePerk(lore: List<String>): String? {
        val lines = lore.map { stripFormatting(it).trim() }
        val header = lines.indexOf(PERKPOCALYPSE_HEADER)
        if (header < 0) return null
        return lines.drop(header + 1).firstOrNull { it.isNotEmpty() }
    }

    fun isJerryMayorItem(name: String): Boolean = stripFormatting(name).trim() == "Mayor $JERRY"

    fun isHiddenJerry(raw: String): Boolean {
        val line = stripFormatting(raw).trim()
        return line.startsWith(HIDDEN_JERRY_PREFIX) && hiddenJerry.matches(line)
    }

    fun lines(
        snapshot: Snapshot?, now: Long, perkpocalypse: PerkpocalypsePerk?, jerryReadyAt: Long?, monotonicNow: Long,
        showPerks: Boolean,
    ): List<HudLine> = buildList {
        if (snapshot != null) {
            add(mayorLine(snapshot.mayor.name))
            if (showPerks) snapshot.mayor.perks.forEach { add(perkLine(snapshot.mayor.name, it)) }
            snapshot.minister?.let { add(ministerLine(it.name, it.perks.firstOrNull())) }
            val election = snapshot.openElection
            if (election != null) {
                val timer = HudText.line("Election ends", formatRemaining(termEndsAt(now) - now), HudText.AQUA)
                val leader = election.leader?.let { HudSpan(", ${it.name} leads", mayorColor(it.name)) }
                add(HudLine(timer.spans + listOfNotNull(leader)))
            } else {
                add(electionOpensLine(electionOpensAt(now) - now))
            }
            if (snapshot.isJerry) {
                val perk = perkpocalypse?.takeIf { it.expiresAt > now }?.perk?.let { HudSpan("$it, ", HudText.GOOD) }
                val switch = HudSpan(formatRemaining(perkpocalypseSwitchAt(now) - now), HudText.AQUA)
                add(HudLine(listOf(HudSpan("Perkpocalypse: ", HudText.LABEL)) + listOfNotNull(perk) + switch))
            }
        }
        if (jerryReadyAt != null) {
            val left = jerryReadyAt - monotonicNow
            add(if (left > 0) HudText.line("Hidden Jerry", formatRemaining(left), HudText.AQUA) else HudText.line("Hidden Jerry", "Ready", HudText.GOOD))
        }
    }

    fun mayorColor(name: String): Int = mayorColors[name] ?: HudText.VALUE

    fun mayorLine(name: String): HudLine = HudText.line("Mayor", name, mayorColor(name))

    fun perkLine(mayor: String, perk: String): HudLine = HudText.text(" $perk", mayorColor(mayor))

    fun ministerLine(name: String, perk: String?): HudLine {
        val line = HudText.line("Minister", name, mayorColor(name))
        return if (perk == null) line else HudLine(line.spans + HudSpan(", $perk", HudText.MUTED))
    }

    fun electionOpensLine(leftMs: Long): HudLine = HudText.line("Election opens", formatRemaining(leftMs), HudText.AQUA)

    private fun nextYearly(now: Long, offset: Long): Long {
        val yearStart = now - Math.floorMod(now - SkyBlockCalendar.EPOCH_MS, SkyBlockCalendar.YEAR_MS)
        val candidate = yearStart + offset
        return if (candidate > now) candidate else candidate + SkyBlockCalendar.YEAR_MS
    }

    private fun JsonElement?.obj(): JsonObject? = this as? JsonObject

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.list(key: String): List<JsonObject> = (this[key] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()

    const val JERRY = "Jerry"
    private const val DARK_AQUA = 0xFF00AAAA.toInt()
    private const val DARK_GREEN = 0xFF00AA00.toInt()
    private const val GOLD = 0xFFFFAA00.toInt()
    private const val LIGHT_PURPLE = 0xFFFF55FF.toInt()
    private val mayorColors = mapOf(
        "Aatrox" to DARK_AQUA,
        "Cole" to HudText.YELLOW,
        "Diana" to DARK_GREEN,
        "Diaz" to GOLD,
        "Finnegan" to HudText.RED,
        "Foxy" to LIGHT_PURPLE,
        "Marina" to HudText.AQUA,
        "Paul" to HudText.RED,
        "Scorpius" to LIGHT_PURPLE,
        JERRY to LIGHT_PURPLE,
        "Derpy" to LIGHT_PURPLE,
    )
    const val HIDDEN_JERRY_COOLDOWN_MS = 6 * 60_000L
    private const val PERKPOCALYPSE_HEADER = "Perkpocalypse Perks:"
    private const val HIDDEN_JERRY_PREFIX = "☺ "
    private const val JERRY_MOB = "(?:Green|Blue|Purple|Golden) Jerry"
    private val hiddenJerry = Regex(
        "$HIDDEN_JERRY_PREFIX(?:(?:There is a|You discovered a|You found a|You located a hidden) $JERRY_MOB" +
            "|A wild $JERRY_MOB spawned|A $JERRY_MOB appeared|Some $JERRY_MOB was hiding, but you found it)!"
    )
    private const val PERKPOCALYPSE_MS = 6 * 3_600_000L
    private val termStartOffset = SkyBlockCalendar.Month.LATE_SPRING.ordinal * SkyBlockCalendar.MONTH_MS + 26 * SkyBlockCalendar.DAY_MS
    private val electionOpenOffset = SkyBlockCalendar.Month.LATE_SUMMER.ordinal * SkyBlockCalendar.MONTH_MS + 26 * SkyBlockCalendar.DAY_MS
}
