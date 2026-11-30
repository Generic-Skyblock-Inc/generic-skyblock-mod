package dev.gsm.features.events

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
        return line.startsWith(HIDDEN_JERRY_PREFIX) && hiddenJerry.containsMatchIn(line)
    }

    fun lines(
        snapshot: Snapshot?, now: Long, perkpocalypse: PerkpocalypsePerk?, jerryReadyAt: Long?, monotonicNow: Long,
        showPerks: Boolean,
    ): List<String> = buildList {
        if (snapshot != null) {
            add("mayor: ${snapshot.mayor.name}")
            if (showPerks) snapshot.mayor.perks.forEach { add(" $it") }
            snapshot.minister?.let { minister ->
                add("minister: ${minister.name}" + minister.perks.firstOrNull()?.let { " · $it" }.orEmpty())
            }
            val election = snapshot.openElection
            if (election != null) {
                val leader = election.leader?.let { " · ${it.name} leads" }.orEmpty()
                add("election ends: ${formatRemaining(termEndsAt(now) - now)}$leader")
            } else {
                add("election opens: ${formatRemaining(electionOpensAt(now) - now)}")
            }
            if (snapshot.isJerry) {
                val perk = perkpocalypse?.takeIf { it.expiresAt > now }?.perk?.let { "$it · " }.orEmpty()
                add("perkpocalypse: $perk${formatRemaining(perkpocalypseSwitchAt(now) - now)}")
            }
        }
        if (jerryReadyAt != null) {
            val left = jerryReadyAt - monotonicNow
            add("hidden jerry: ${if (left > 0) formatRemaining(left) else "ready"}")
        }
    }

    private fun nextYearly(now: Long, offset: Long): Long {
        val yearStart = now - Math.floorMod(now - SkyBlockCalendar.EPOCH_MS, SkyBlockCalendar.YEAR_MS)
        val candidate = yearStart + offset
        return if (candidate > now) candidate else candidate + SkyBlockCalendar.YEAR_MS
    }

    private fun JsonElement?.obj(): JsonObject? = this as? JsonObject

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.list(key: String): List<JsonObject> = (this[key] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()

    const val JERRY = "Jerry"
    const val HIDDEN_JERRY_COOLDOWN_MS = 6 * 60_000L
    private const val PERKPOCALYPSE_HEADER = "Perkpocalypse Perks:"
    private const val HIDDEN_JERRY_PREFIX = "☺ "
    private val hiddenJerry = Regex("""\b\w+ Jerry\b""")
    private const val PERKPOCALYPSE_MS = 6 * 3_600_000L
    private val termStartOffset = SkyBlockCalendar.Month.LATE_SPRING.ordinal * SkyBlockCalendar.MONTH_MS + 26 * SkyBlockCalendar.DAY_MS
    private val electionOpenOffset = SkyBlockCalendar.Month.LATE_SUMMER.ordinal * SkyBlockCalendar.MONTH_MS + 26 * SkyBlockCalendar.DAY_MS
}
