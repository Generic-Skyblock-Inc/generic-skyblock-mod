package dev.gsm.features.crimson

import dev.gsm.core.config.GsmPaths
import dev.gsm.features.crimson.CrimsonIsleParser.Boss
import dev.gsm.features.crimson.KuudraChestProfit.Key
import dev.gsm.features.crimson.ReputationTracker.Faction
import dev.gsm.features.render.WaypointParser.Position
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.JsonFiles
import dev.gsm.util.JsonStore
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.stripFormatting
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Path
import java.util.UUID
import kotlin.math.floor

@Serializable
internal data class DailyBossesData(
    val quests: Set<String> = emptySet(),
    val minibosses: Set<Boss> = emptySet(),
    val kuudra: Set<Key> = emptySet(),
)

internal class DailyBosses(initial: DailyBossesData = DailyBossesData()) {
    var data = initial
        private set

    fun onChat(raw: String): Boolean {
        val line = stripFormatting(raw).trim()
        val boss = Boss.entries.firstOrNull { line == "${it.label.uppercase()} DOWN!" } ?: return false
        if (boss in data.minibosses) return false
        data = data.copy(minibosses = data.minibosses + boss)
        return true
    }

    fun kuudraComplete(tier: Key): Boolean {
        if (tier in data.kuudra) return false
        data = data.copy(kuudra = data.kuudra + tier)
        return true
    }

    fun questsSeen(names: Set<String>): Boolean {
        if (names.isEmpty() || names == data.quests) return false
        data = if (data.quests.isNotEmpty() && data.quests.none(names::contains)) DailyBossesData(quests = names) else data.copy(quests = names)
        return true
    }

    fun hudLines(showMinibosses: Boolean, showKuudra: Boolean): List<HudLine> = buildList {
        if (showMinibosses) {
            add(countLine("Minibosses", data.minibosses.size, Boss.entries.size))
            Boss.entries.filterNot(data.minibosses::contains).forEach { add(todoLine(it.label)) }
        }
        if (showKuudra) {
            add(countLine("Kuudra", data.kuudra.size, Key.entries.size))
            Key.entries.filterNot(data.kuudra::contains).forEach { add(todoLine(tierName(it))) }
        }
    }

    private fun countLine(label: String, done: Int, total: Int): HudLine =
        HudText.line(label, "$done/$total", HudText.progressColor(done, total))

    private fun todoLine(name: String): HudLine =
        HudLine(listOf(HudSpan(" $name: ", HudText.VALUE), HudSpan(ReputationTracker.Status.ACCEPTED.label, ReputationTracker.Status.ACCEPTED.color)))

    private fun tierName(key: Key): String = "T${key.ordinal + 1} ${key.name.lowercase().replaceFirstChar(Char::uppercase)}"
}

internal class DailyBossesStore(path: Path) : JsonStore<DailyBossesData>(
    path, "gsm-crimson-dailies-", DailyBossesData.serializer(), DailyBossesData(), { it == DailyBossesData() },
) {
    constructor(paths: GsmPaths, uuid: UUID) :
        this(paths.accountFile(uuid.toString(), "crimson-dailies", "crimson-dailies"))

    constructor(paths: GsmPaths, uuid: UUID, profile: String) : this(
        paths.profileFile(
            uuid.toString(), profile, "crimson-dailies", "crimson-dailies",
            paths.accountFile(uuid.toString(), "crimson-dailies", "crimson-dailies"),
        ),
    )
}

internal class ReputationQuestCatalog private constructor(private val locations: Map<String, Position>) {
    fun locationOf(questName: String): Position? {
        val name = stripFormatting(questName).trim()
        kuudraQuest.matchEntire(name)?.let { return locations["KUUDRA:${it.groupValues[1].lowercase()}"] }
        val base = name.substringBefore(" Rank ")
        return locations[base.lowercase()]
    }

    companion object {
        private val kuudraQuest = Regex("""Kill Kuudra (\w+) Tier""")

        fun parse(content: String): ReputationQuestCatalog {
            val root = JsonFiles.compactJson.parseToJsonElement(content).jsonObject
            val locations = buildMap {
                for ((category, quests) in root) {
                    for ((name, quest) in quests.jsonObject) {
                        val position = quest.jsonObject["location"]?.let(::position) ?: continue
                        val key = if (category == "KUUDRA") "KUUDRA:${name.lowercase()}" else name.lowercase()
                        put(key, position)
                    }
                }
            }
            require(locations.isNotEmpty()) { "No crimson quest locations" }
            return ReputationQuestCatalog(locations)
        }

        private fun position(element: JsonElement): Position? {
            val parts = element.jsonArray.mapNotNull { it.jsonPrimitive.content.toDoubleOrNull() }
            if (parts.size != 3 || parts.any { !it.isFinite() }) return null
            return Position(floor(parts[0]).toInt(), floor(parts[1]).toInt(), floor(parts[2]).toInt())
        }
    }
}

internal class RescueRoutes private constructor(private val routes: Map<Faction, Map<String, List<Position>>>) {
    fun route(faction: Faction, tier: String): List<Position>? = routes[faction]?.get(tier)

    companion object {
        fun parse(content: String): RescueRoutes {
            val root = JsonFiles.compactJson.parseToJsonElement(content).jsonObject
            val routes = mapOf(Faction.BARBARIAN to "barb", Faction.MAGE to "mage").mapValues { (_, key) ->
                root[key]?.jsonObject?.mapValues { (_, points) -> points.jsonArray.map { point(it) } }.orEmpty()
            }
            require(routes.values.any { it.isNotEmpty() }) { "No rescue mission routes" }
            return RescueRoutes(routes)
        }

        internal fun point(element: JsonElement): Position {
            val text = element.jsonPrimitive.content
            val parts = text.split(':').map { it.trim().toDouble() }
            require(parts.size == 3 && parts.all { it.isFinite() }) { "Bad route point: $text" }
            return Position(floor(parts[0]).toInt(), floor(parts[1]).toInt(), floor(parts[2]).toInt())
        }
    }
}

internal class RescueMission {
    enum class Event { START, CAUGHT, STOP, COMPLETED }

    var tier: String? = null
        private set

    fun readMenu(title: String, centerItemName: String?): Boolean {
        if (stripFormatting(title).trim() != MENU_TITLE || centerItemName == null) return false
        val letter = tierLine.matchEntire(stripFormatting(centerItemName).trim())?.groupValues?.get(1) ?: return false
        tier = tierLetters[letter] ?: return false
        return true
    }

    fun routeKey(sVariant: String): String? = tier?.let { if (it == "S") "S$sVariant" else it }

    fun reset() {
        tier = null
    }

    companion object {
        private const val MENU_TITLE = "Rescue"
        private const val AGENT_START = "[NPC] Undercover Agent: Here's what you need to do."
        private const val CAUGHT = "The guards captured you and threw you out."
        private const val TIMEOUT = "You took too long and the agents found someone else."
        private const val AFRAID = "[NPC] Undercover Agent: It's too dangerous for you?"
        private const val RAN_AWAY = "You left the area and failed your rescue mission."
        private const val COMPLETED = "You completed your rescue quest!"
        private val tierLine = Regex("""(\S) Rescue Mission""")
        private val tierLetters = mapOf("Ⓢ" to "S", "Ⓐ" to "A", "Ⓑ" to "B", "Ⓒ" to "C", "Ⓓ" to "D")

        fun parseChat(raw: String): Event? {
            val line = stripFormatting(raw).trim()
            return when {
                line == AGENT_START -> Event.START
                line == CAUGHT -> Event.CAUGHT
                line == TIMEOUT || line == AFRAID || line == RAN_AWAY -> Event.STOP
                line.startsWith(COMPLETED) -> Event.COMPLETED
                else -> null
            }
        }
    }
}

internal enum class CrimsonNpc(val label: String, val cooldownMs: Long, val faction: Faction?) {
    PABLO("Pablo", 300_000L, null),
    SIRIH("Sirih", 60_000L, Faction.BARBARIAN),
    AVORIUS("Avorius", 15_000L, Faction.MAGE),
}

internal data class NpcRequest(val npc: CrimsonNpc, val itemName: String, val itemId: String)

internal object CrimsonNpcRequests {
    private val pablo = listOf(
        Regex("""\[NPC] Pablo: (?:✆ )?Are you available\? I desperately need an? ([\w ]+) today\."""),
        Regex("""\[NPC] Pablo: (?:✆ )?Bring me that ([\w ]+) as soon as you can!"""),
        Regex("""\[NPC] Pablo: (?:✆ )?Could you bring me an? ([\w ]+)\?"""),
        Regex("""\[NPC] Pablo: (?:✆ )?I really need an? ([\w ]+) today, do you have one you could spare\?"""),
    )
    private val sirih = Regex("""\[NPC] Sirih:(?: ✆)? Oink[.?]""")
    private val avorius = setOf(
        "[NPC] Avorius: I am quite thirsty all the time, it's a rare condition.",
        "[NPC] Avorius: There is no sunlight either, it would be quite accommodating for a Vampire.",
        "[NPC] Avorius: Why are you looking at me that way? I am not a Vampire, you are!",
    )

    fun parse(raw: String): NpcRequest? {
        val line = stripFormatting(raw).trim()
        pablo.firstNotNullOfOrNull { it.matchEntire(line) }?.let { match ->
            val flower = match.groupValues[1].trim()
            return NpcRequest(CrimsonNpc.PABLO, flower, SkyBlockNumbers.normalizeItemId(flower))
        }
        if (sirih.matches(line)) return NpcRequest(CrimsonNpc.SIRIH, "Sulphur", "SULPHUR_ORE")
        if (line in avorius) return NpcRequest(CrimsonNpc.AVORIUS, "Cup of Blood", "CUP_OF_BLOOD")
        return null
    }

    fun sackCommand(request: NpcRequest): String = "/gfs ${request.itemId} 1"
}

internal object VolcanoStatus {
    private val volcano = Regex("""^Volcano: (\S+)""")

    fun parse(tabLines: List<String>): String? =
        tabLines.firstNotNullOfOrNull { volcano.find(stripFormatting(it).trim())?.groupValues?.get(1) }
}
