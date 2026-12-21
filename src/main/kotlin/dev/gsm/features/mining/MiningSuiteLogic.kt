package dev.gsm.features.mining

import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.cleanText
import dev.gsm.util.hourlyRate

internal object MiningSuiteLogic {
    data class FetchurAnswer(val item: String, val count: Int)
    data class Position(val x: Int, val y: Int, val z: Int)
    data class MiningAnnouncement(val title: String, val subtitle: String)

    enum class Crystal(val label: String) {
        AMBER("Amber"), AMETHYST("Amethyst"), JADE("Jade"), SAPPHIRE("Sapphire"), TOPAZ("Topaz"),
    }

    enum class CrystalStatus(val label: String) {
        NOT_FOUND("Not Found"), FOUND("Found"), PLACED("Placed"),
    }

    enum class Powder(val label: String, val color: Int) {
        MITHRIL("Mithril", 0xFF00AA00.toInt()), GEMSTONE("Gemstone", 0xFFFF55FF.toInt()), GLACITE("Glacite", 0xFF55FFFF.toInt()),
    }

    sealed interface ForgeStatus {
        data class Running(val remaining: String) : ForgeStatus
        data object Ready : ForgeStatus
    }

    data class ForgeSlot(val number: Int, val item: String, val status: ForgeStatus)

    private val fetchurHint = Regex("""\[NPC] Fetchur:\h+(?:it'?s|they'?re)\h+(.+)""", RegexOption.IGNORE_CASE)
    private val fetchurAnswers = mapOf(
        "red and soft" to FetchurAnswer("Red Wool", 50),
        "yellow and see through" to FetchurAnswer("Yellow Stained Glass", 20),
        "circular and sometimes moves" to FetchurAnswer("Compass", 1),
        "expensive minerals" to FetchurAnswer("Mithril", 20),
        "useful during celebrations" to FetchurAnswer("Firework Rocket", 1),
        "hot and gives energy" to FetchurAnswer("Cheap Coffee", 1),
        "tall and can be opened" to FetchurAnswer("Wooden Door", 1),
        "brown and fluffy" to FetchurAnswer("Rabbit's Foot", 3),
        "explosive but more than usual" to FetchurAnswer("Superboom TNT", 1),
        "wearable and grows" to FetchurAnswer("Pumpkin", 1),
        "shiny and makes sparks" to FetchurAnswer("Flint and Steel", 1),
        "green and some dudes trade stuff for it" to FetchurAnswer("Emerald", 50),
        "red and white and you can mine it" to FetchurAnswer("Nether Quartz Ore", 50),
        "round and green, or purple" to FetchurAnswer("Ender Pearl", 16),
    )
    private val puzzlerPath = Regex("""\[NPC] Puzzler:\h+([▲▼◀▶]+)""")
    private val puzzlerReward = Regex("""Puzzler gave you [\d,]+ Mithril Powder for solving the puzzle!""")
    val forgeRow = Regex("""([1-9]\d*)\)\h*(.+)""")
    private val crystalRow = Regex(
        """([A-Za-z]+)(?: Crystal)?\h*:\h*(?:[✖✔]\h+)?(Not Found|Not Placed|Found|Placed)""",
        RegexOption.IGNORE_CASE,
    )
    val crystalFound = Regex("""✦\h*CRYSTAL FOUND\h*\([1-5]/5\)""")
    val crystalName = Regex("""([A-Za-z]+) Crystal""")
    private val crystalPlaced = Regex("""✦\h*You placed the ([A-Za-z]+) Crystal!""")
    private val powderRow = Regex("""(Mithril|Gemstone|Glacite)( Powder)?\h*:\h*(?:᠅\h*)?(\d+(?:,\d{3})*)""", RegexOption.IGNORE_CASE)
    private val skymallBuff = Regex(
        """New buff:\h+(.+\h+(?:Mining Speed|Mining Fortune|more Powder while mining|Pickaxe Ability cooldowns?|chance to find (?:Golden and Diamond )?Goblins|Titanium drops))\.?""",
        RegexOption.IGNORE_CASE,
    )
    private val eventNames = listOf("2x Powder", "Gone with the Wind", "Better Together", "Raffle", "Goblin Raid", "Mithril Gourmand")
    private val eventNamePattern = eventNames.joinToString("|", transform = Regex::escape)
    private val eventAnnouncement = Regex("""($eventNamePattern) (STARTED|ENDED)!""", RegexOption.IGNORE_CASE)
    private val eventUpcoming = Regex("""(?:⚑\h*)?(?:The )?($eventNamePattern)(?: event| festival)? starts in (\d+ seconds?)!""", RegexOption.IGNORE_CASE)
    private val betterTogetherActive = Regex("""The Better Together festival is active for (\d+ minutes?)!""", RegexOption.IGNORE_CASE)
    private val mayhemStat = Regex(
        """MAYHEM! You received a (?:[]\h+)?(Cold Resistance|Mining Fortune|Mining Speed) buff from your Mineshaft Mayhem perk!""",
    )
    private val mayhemOtherBuffs = mapOf(
        "MAYHEM! Your Suspicious Scrap chance was buffed by your Mineshaft Mayhem perk!" to "suspicious scrap chance",
        "MAYHEM! Your Pickaxe Ability cooldown was reduced from your Mineshaft Mayhem perk!" to "pickaxe ability cooldown",
    )
    private val corpseLoot = Regex("""(?:(Lapis|Umber|Tungsten|Vanguard) )?Corpse Loot!""", RegexOption.IGNORE_CASE)
    private val chestLockpicked = Regex("""CHEST LOCKPICKED""")
    private val nucleusBundle = Regex("""CRYSTAL NUCLEUS LOOT BUNDLE""")
    private val tabEvent = Regex("""(?:Mining )?Event: (.+)""")
    private val tabTiming = Regex("""(Ends|Starts) in: (.+)""", RegexOption.IGNORE_CASE)
    private val clockParts = Regex("""(?:(\d+)d)?\h*(?:(\d+)h)?\h*(?:(\d+)m)?\h*(?:(\d+)s)?""")
    private val eventDurations = mapOf(
        "2x Powder" to 15 * 60_000L, "Gone with the Wind" to 20 * 60_000L, "Better Together" to 20 * 60_000L,
        "Raffle" to 3 * 60_000L, "Goblin Raid" to 5 * 60_000L, "Mithril Gourmand" to 10 * 60_000L,
    )
    private const val NOT_ANNOUNCED = "Not announced"
    private const val JUNGLE_KEY = "JUNGLE_KEY"
    private const val UPCOMING_GRACE_MS = 5_000L

    fun solveFetchur(raw: String): FetchurAnswer? {
        val hint = fetchurHint.matchEntire(cleanText(raw).replace('’', '\''))?.groupValues?.get(1) ?: return null
        return fetchurAnswers[hint.lowercase().trimEnd('.', '!', '?').replace("see-through", "see through")]
    }

    fun solvePuzzler(raw: String): Position? {
        val path = puzzlerPath.matchEntire(cleanText(raw))?.groupValues?.get(1) ?: return null
        var x = 181
        var z = 135
        for (arrow in path) {
            when (arrow) {
                '▲' -> z++
                '▼' -> z--
                '◀' -> x++
                '▶' -> x--
            }
        }
        return Position(x, 195, z)
    }

    fun puzzlerFinished(raw: String): Boolean {
        val line = cleanText(raw)
        return puzzlerReward.matches(line) || line == "[NPC] Puzzler: ✌✓" ||
            (line.startsWith("[NPC] Puzzler: ") && "tomorrow" in line)
    }

    class ForgeTracker {
        var slots = emptyList<ForgeSlot>()
            private set

        fun updateTab(lines: List<String>): List<ForgeSlot> {
            val rows = sectionRows(lines.map(::cleanText), "Forges:", forgeRow)
            val previous = slots.associateBy(ForgeSlot::number)
            val next = rows.mapNotNull { row ->
                val (number, job) = row.destructured
                val slot = number.toIntOrNull() ?: return@mapNotNull null
                val separator = job.indexOf(": ")
                if (separator <= 0) return@mapNotNull null
                val item = job.substring(0, separator)
                val remaining = job.substring(separator + 2)
                if (remaining.isBlank()) return@mapNotNull null
                val status = if (remaining.equals("Ready!", true)) ForgeStatus.Ready else ForgeStatus.Running(remaining)
                ForgeSlot(slot, item, status)
            }.distinctBy(ForgeSlot::number).sortedBy(ForgeSlot::number)
            slots = next
            return next.filter { slot ->
                val old = previous[slot.number]
                slot.status == ForgeStatus.Ready && old?.item == slot.item && old.status is ForgeStatus.Running
            }
        }

        fun clear() {
            slots = emptyList()
        }
    }

    class NucleusTracker {
        private val statuses = mutableMapOf<Crystal, CrystalStatus>()
        private val tabStatuses = mutableMapOf<Crystal, CrystalStatus>()
        private var awaitingCrystalName = false

        fun status(crystal: Crystal): CrystalStatus = statuses[crystal] ?: CrystalStatus.NOT_FOUND

        fun updateTab(lines: List<String>) {
            for (row in sectionRows(lines.map(::cleanText), "Crystals:", crystalRow)) {
                val (name, label) = row.destructured
                val crystal = crystalNamed(name) ?: continue
                val status = when (label.lowercase()) {
                    "not found" -> CrystalStatus.NOT_FOUND
                    "placed" -> CrystalStatus.PLACED
                    else -> CrystalStatus.FOUND
                }
                val previous = tabStatuses.put(crystal, status)
                if (previous != status) statuses[crystal] = status
            }
        }

        fun updateChat(raw: String) {
            for (line in raw.lineSequence().map(::cleanText).filter(String::isNotEmpty)) {
                crystalPlaced.matchEntire(line)?.groupValues?.get(1)?.let(::crystalNamed)?.let {
                    statuses[it] = CrystalStatus.PLACED
                }
                if (awaitingCrystalName) {
                    crystalName.matchEntire(line)?.groupValues?.get(1)?.let(::crystalNamed)?.let {
                        if (status(it) != CrystalStatus.PLACED) statuses[it] = CrystalStatus.FOUND
                    }
                }
                awaitingCrystalName = crystalFound.matches(line)
            }
        }

        fun clear() {
            statuses.clear()
            tabStatuses.clear()
            awaitingCrystalName = false
        }
    }

    fun powderBalances(lines: List<String>): Map<Powder, Long> {
        val cleaned = lines.map(::cleanText)
        val rows = sectionRows(cleaned, "Powders:", powderRow).asSequence() +
            cleaned.asSequence().mapNotNull(powderRow::matchEntire).filter { it.groupValues[2].isNotEmpty() }
        return buildMap {
            for (row in rows) {
                val (name, _, balance) = row.destructured
                val powder = Powder.entries.first { it.label.equals(name, true) }
                SkyBlockNumbers.parseGroupedLong(balance)?.let { put(powder, it) }
            }
        }
    }

    class PowderSession {
        private val balances = mutableMapOf<Powder, Long>()
        private val gains = mutableMapOf<Powder, Long>()
        private var runningSince: Long? = null
        private var lastActivityAt: Long? = null
        private var previousElapsed = 0L
        var chestsOpened = 0L
            private set

        val hasActivity: Boolean get() = chestsOpened > 0 || gains.values.any { it > 0 }

        fun gained(powder: Powder): Long = gains[powder] ?: 0

        fun hourlyRate(powder: Powder, now: Long): Double? = hourly(gained(powder).toDouble(), now)

        fun hourly(amount: Double, now: Long): Double? = hourlyRate(amount, elapsed(now))

        fun isPaused(now: Long): Boolean =
            runningSince == null || lastActivityAt?.let { now - it > IDLE_PAUSE_MS } == true

        fun updateTab(lines: List<String>, now: Long) {
            var gained = false
            for ((powder, balance) in powderBalances(lines)) {
                if (runningSince == null) runningSince = now
                val previous = balances.put(powder, balance) ?: continue
                if (balance > previous) {
                    gains[powder] = gained(powder) + balance - previous
                    gained = true
                }
            }
            if (gained) recordActivity(now)
        }

        fun updateChat(raw: String, now: Long) {
            if (cleanText(raw) != "You have successfully picked the lock on this chest!") return
            if (runningSince == null) runningSince = now
            chestsOpened++
            recordActivity(now)
        }

        fun leaveWorld(now: Long) {
            previousElapsed = elapsed(now)
            runningSince = null
            lastActivityAt = null
            balances.clear()
        }

        fun reset(now: Long) {
            previousElapsed = 0
            if (runningSince != null) runningSince = now
            lastActivityAt = null
            gains.clear()
            chestsOpened = 0
        }

        private fun recordActivity(now: Long) {
            val last = lastActivityAt
            val started = runningSince
            if (last != null && started != null && now - last > IDLE_PAUSE_MS) {
                previousElapsed += (last - started).coerceAtLeast(0)
                runningSince = now
            }
            lastActivityAt = now
        }

        private fun elapsed(now: Long): Long {
            val started = runningSince ?: return previousElapsed
            val last = lastActivityAt
            val end = if (last != null && now - last > IDLE_PAUSE_MS) last else now
            return previousElapsed + (end - started).coerceAtLeast(0)
        }

        companion object {
            const val IDLE_PAUSE_MS = 60_000L
        }
    }

    class ChestRewards {
        private val reader = MiningLoot.Reader(chestLockpicked)
        val loot = MiningLoot.Ledger()
        var chests = 0L
            private set

        fun chat(raw: String) {
            for (block in reader.read(raw)) {
                chests++
                loot.add(block.drops)
            }
        }

        fun perChest(powder: Powder): Long? = if (chests == 0L) null else loot.powder(powder) / chests

        fun leaveWorld() = reader.clear()

        fun reset() {
            reader.clear()
            loot.clear()
            chests = 0
        }
    }

    enum class ProfessorPayment(val label: String, val items: List<String>) {
        ROBOT_PARTS("Robot parts", listOf(
            "CONTROL_SWITCH", "ELECTRON_TRANSMITTER", "FTX_3070", "ROBOTRON_REFLECTOR", "SUPERLITE_MOTOR", "SYNTHETIC_HEART",
        )),
        APPARATUS("Precursor apparatus", listOf("PRECURSOR_APPARATUS")),
    }

    class NucleusRuns {
        private val reader = MiningLoot.Reader(nucleusBundle)
        val loot = MiningLoot.Ledger()
        var runs = 0L
            private set

        fun chat(raw: String) {
            for (block in reader.read(raw)) {
                runs++
                loot.add(block.drops)
            }
        }

        fun cost(payment: ProfessorPayment, price: (String) -> Double?): Double =
            runs * (payment.items + JUNGLE_KEY).sumOf { price(it) ?: 0.0 }

        fun leaveWorld() = reader.clear()

        fun reset() {
            reader.clear()
            loot.clear()
            runs = 0
        }
    }

    data class ScheduledEvent(val name: String, val at: Long)

    class EventSchedule {
        var active: ScheduledEvent? = null
            private set
        var upcoming: ScheduledEvent? = null
            private set

        fun updateTab(lines: List<String>, now: Long) {
            val cleaned = lines.map(::cleanText)
            val index = cleaned.indexOfFirst { tabEvent.matches(it) }
            if (index < 0) return
            val name = requireNotNull(tabEvent.matchEntire(cleaned[index])).groupValues[1]
            if (name.equals(NOT_ANNOUNCED, true)) {
                active = null
                return
            }
            val label = eventNames.firstOrNull { it.equals(name, true) } ?: return
            val timing = cleaned.getOrNull(index + 1)?.let(tabTiming::matchEntire) ?: return
            val (kind, clock) = timing.destructured
            val millis = parseClock(clock) ?: return
            if (kind.equals("Ends", true)) start(label, now + millis) else upcoming = ScheduledEvent(label, now + millis)
        }

        fun updateChat(raw: String, now: Long) {
            for (line in raw.lineSequence().map { cleanText(it).trimStart('-', '▬', '━').trimStart() }) {
                eventAnnouncement.matchEntire(line)?.let {
                    val label = eventLabel(it.groupValues[1])
                    if (it.groupValues[2].equals("STARTED", true)) start(label, now + (eventDurations[label] ?: 0))
                    else if (active?.name == label) active = null
                }
                eventUpcoming.matchEntire(line)?.let {
                    val seconds = it.groupValues[2].substringBefore(' ').toLongOrNull() ?: return@let
                    upcoming = ScheduledEvent(eventLabel(it.groupValues[1]), now + seconds * 1_000)
                }
            }
        }

        fun expire(now: Long) {
            if (active?.let { it.at <= now } == true) active = null
            if (upcoming?.let { it.at <= now - UPCOMING_GRACE_MS } == true) upcoming = null
        }

        fun clear() {
            active = null
            upcoming = null
        }

        private fun start(label: String, endsAt: Long) {
            active = ScheduledEvent(label, endsAt)
            if (upcoming?.name == label) upcoming = null
        }
    }

    fun parseClock(text: String): Long? {
        val match = clockParts.matchEntire(text.trim()) ?: return null
        val (days, hours, minutes, seconds) = match.destructured
        if (days.isEmpty() && hours.isEmpty() && minutes.isEmpty() && seconds.isEmpty()) return null
        val d = days.ifEmpty { "0" }.toIntOrNull() ?: return null
        val h = hours.ifEmpty { "0" }.toIntOrNull() ?: return null
        val m = minutes.ifEmpty { "0" }.toIntOrNull() ?: return null
        val s = seconds.ifEmpty { "0" }.toIntOrNull() ?: return null
        return (d * 86_400L + h * 3_600L + m * 60L + s) * 1_000
    }

    fun skymallPerk(raw: String): String? = skymallBuff.matchEntire(cleanText(raw))?.groupValues?.get(1)

    enum class SkyMallPerk(val label: String, private val marker: String) {
        MINING_SPEED("Mining Speed", "Mining Speed"),
        MINING_FORTUNE("Mining Fortune", "Mining Fortune"),
        POWDER("Powder", "Powder"),
        PICKAXE_COOLDOWN("Pickaxe cooldown", "Pickaxe Ability"),
        GOBLINS("Goblins", "Goblins"),
        TITANIUM("Titanium", "Titanium");

        companion object {
            fun of(perk: String): SkyMallPerk? = entries.firstOrNull { perk.contains(it.marker, ignoreCase = true) }
        }
    }

    sealed interface Heat {
        data class Level(val value: Int) : Heat
        data object Immune : Heat
    }

    private val heatLine = Regex("""Heat: (?:(\d+)|IMMUNE)♨?""")

    fun heat(scoreboard: List<String>): Heat? = scoreboard.firstNotNullOfOrNull { line ->
        val match = heatLine.matchEntire(cleanText(line)) ?: return@firstNotNullOfOrNull null
        val level = match.groupValues[1]
        if (level.isEmpty()) Heat.Immune else level.toIntOrNull()?.let(Heat::Level)
    }

    fun isMonolithLooted(raw: String): Boolean = cleanText(raw).startsWith("MONOLITH! You found a mysterious Dark Monolith")

    fun isHighHeatPant(id: String, heat: Heat?, y: Double): Boolean =
        id == WOLF_PANT && y <= MAGMA_FIELDS_TOP && heat is Heat.Level && heat.value >= HIGH_HEAT

    fun miningAnnouncement(raw: String): MiningAnnouncement? {
        for (line in raw.lineSequence().map { cleanText(it).trimStart('-', '▬', '━').trimStart() }) {
            eventAnnouncement.matchEntire(line)?.let {
                val (name, status) = it.destructured
                return MiningAnnouncement(eventLabel(name), status.lowercase())
            }
            eventUpcoming.matchEntire(line)?.let {
                return MiningAnnouncement(eventLabel(it.groupValues[1]), "Starts in ${it.groupValues[2]}")
            }
            betterTogetherActive.matchEntire(line)?.let {
                return MiningAnnouncement("Better Together", "Active for ${it.groupValues[1]}")
            }
            val perk = mayhemOtherBuffs[line] ?: mayhemStat.matchEntire(line)?.groupValues?.get(1)?.lowercase()
            if (perk != null) return MiningAnnouncement("mineshaft mayhem", perk)
            corpseLoot.matchEntire(line)?.let {
                return MiningAnnouncement("Corpse Loot", it.groupValues[1].lowercase().replaceFirstChar(Char::titlecase))
            }
        }
        return null
    }

    private fun eventLabel(name: String) = eventNames.first { it.equals(name, true) }

    private fun crystalNamed(name: String) = Crystal.entries.firstOrNull { it.label.equals(name, true) }

    private fun sectionRows(lines: List<String>, title: String, pattern: Regex): List<MatchResult> {
        val start = lines.indexOfFirst { it.equals(title, true) }
        if (start < 0) return emptyList()
        return lines.asSequence().drop(start + 1).map(pattern::matchEntire).takeWhile { it != null }.filterNotNull().toList()
    }

    private val powderGhast = Regex("""^Find the Powder Ghast near the (.+?)[!.]?$""")

    fun powderGhastArea(raw: String): String? = powderGhast.matchEntire(cleanText(raw))?.groupValues?.get(1)

    const val RAFFLE = "Raffle"

    class RaffleTracker {
        private val registered = Regex("""^You registered .+ in the raffle event!$""")
        private val warned = mutableSetOf<Int>()
        private var lastJukebox: Position? = null

        var box: Position? = null
            private set

        fun jukeboxUsed(position: Position) {
            lastJukebox = position
        }

        fun chat(raw: String) {
            val line = cleanText(raw)
            if (registered.matches(line) || line == NO_TICKETS) lastJukebox?.let { box = it }
        }

        fun warning(secondsLeft: Long): Int? {
            val due = WARNING_SECONDS.firstOrNull { secondsLeft <= it && it !in warned } ?: return null
            warned += WARNING_SECONDS.filter { it >= due }
            return due
        }

        fun end() {
            warned.clear()
            lastJukebox = null
            box = null
        }

        private companion object {
            const val NO_TICKETS = "No tickets to put in the box..."
            val WARNING_SECONDS = listOf(5, 15)
        }
    }

    private const val WOLF_PANT = "minecraft:entity.wolf.pant"
    private const val MAGMA_FIELDS_TOP = 65.0
    private const val HIGH_HEAT = 90
}
