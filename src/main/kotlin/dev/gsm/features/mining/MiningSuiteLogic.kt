package dev.gsm.features.mining

import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.stripFormatting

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

    enum class Powder(val label: String) {
        MITHRIL("Mithril"), GEMSTONE("Gemstone"), GLACITE("Glacite"),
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
        "round and green or purple" to FetchurAnswer("Ender Pearl", 16),
    )
    private val puzzlerPath = Regex("""\[NPC] Puzzler:\h+([▲▼◀▶]+)""")
    private val puzzlerReward = Regex("""Puzzler gave you [\d,]+ Mithril Powder for solving the puzzle!""")
    private val forgeRow = Regex("""([1-9]\d*)\)\h*(.+)""")
    private val crystalRow = Regex("""([A-Za-z]+)(?: Crystal)?\h*:\h*(Not Found|Not Placed|Found|Placed)""", RegexOption.IGNORE_CASE)
    private val crystalFound = Regex("""✦\h*CRYSTAL FOUND\h*\([1-5]/5\)""")
    private val crystalName = Regex("""([A-Za-z]+) Crystal""")
    private val crystalPlaced = Regex("""✦\h*You placed the ([A-Za-z]+) Crystal!""")
    private val powderRow = Regex("""(Mithril|Gemstone|Glacite)( Powder)?\h*:\h*(?:᠅\h*)?(\d+(?:,\d{3})*)""", RegexOption.IGNORE_CASE)
    private val skymallBuff = Regex(
        """New buff:\h+(.+\h+(?:Mining Speed|Mining Fortune|more Powder while mining|Pickaxe Ability cooldowns?|chance to find (?:Golden and Diamond )?Goblins|Titanium drops))\.?""",
        RegexOption.IGNORE_CASE,
    )
    private val eventNames = listOf("2x Powder", "Gone with the Wind", "Better Together", "Raffle", "Goblin Raid", "Mithril Gourmand")
    private val eventNamePattern = eventNames.joinToString("|", transform = Regex::escape)
    private val eventStarted = Regex("""(?:Mining Event:\h*)?($eventNamePattern) (?:has )?(?:started|begun)!""", RegexOption.IGNORE_CASE)
    private val eventUpcoming = Regex("""(?:⚑\h*)?(?:The )?($eventNamePattern)(?: event| festival)? starts in (\d+ seconds?)!""", RegexOption.IGNORE_CASE)
    private val betterTogetherActive = Regex("""The Better Together festival is active for (\d+ minutes?)!""", RegexOption.IGNORE_CASE)
    private val mayhem = Regex("""Mineshaft Mayhem(?:!|:| activated!)(?:\h*(.+))?""", RegexOption.IGNORE_CASE)
    private val corpseLoot = Regex("""(?:(Lapis|Umber|Tungsten|Vanguard) )?Corpse Loot!""", RegexOption.IGNORE_CASE)

    fun solveFetchur(raw: String): FetchurAnswer? {
        val hint = fetchurHint.matchEntire(clean(raw).replace('’', '\''))?.groupValues?.get(1) ?: return null
        return fetchurAnswers[hint.lowercase().trimEnd('.', '!', '?').replace("see-through", "see through")]
    }

    fun solvePuzzler(raw: String): Position? {
        val path = puzzlerPath.matchEntire(clean(raw))?.groupValues?.get(1) ?: return null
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
        val line = clean(raw)
        return puzzlerReward.matches(line) || line == "[NPC] Puzzler: ✌✓" ||
            (line.startsWith("[NPC] Puzzler: ") && "tomorrow" in line)
    }

    class ForgeTracker {
        var slots = emptyList<ForgeSlot>()
            private set

        fun updateTab(lines: List<String>): List<ForgeSlot> {
            val rows = sectionRows(lines.map(::clean), "Forges:", forgeRow)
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
            for (row in sectionRows(lines.map(::clean), "Crystals:", crystalRow)) {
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
            for (line in raw.lineSequence().map(::clean).filter(String::isNotEmpty)) {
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
        val cleaned = lines.map(::clean)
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
        private var previousElapsed = 0L
        var chestsOpened = 0L
            private set

        val hasActivity: Boolean get() = chestsOpened > 0 || gains.values.any { it > 0 }

        fun gained(powder: Powder): Long = gains[powder] ?: 0

        fun hourlyRate(powder: Powder, now: Long): Double? =
            elapsed(now).takeIf { it >= 1_000 }?.let { gained(powder) * 3_600_000.0 / it }

        fun updateTab(lines: List<String>, now: Long) {
            for ((powder, balance) in powderBalances(lines)) {
                if (runningSince == null) runningSince = now
                val previous = balances.put(powder, balance) ?: continue
                if (balance > previous) gains[powder] = gained(powder) + balance - previous
            }
        }

        fun updateChat(raw: String, now: Long) {
            if (clean(raw) != "You have successfully picked the lock on this chest!") return
            if (runningSince == null) runningSince = now
            chestsOpened++
        }

        fun leaveWorld(now: Long) {
            previousElapsed = elapsed(now)
            runningSince = null
            balances.clear()
        }

        fun reset(now: Long) {
            previousElapsed = 0
            if (runningSince != null) runningSince = now
            gains.clear()
            chestsOpened = 0
        }

        private fun elapsed(now: Long): Long = previousElapsed + (runningSince?.let { (now - it).coerceAtLeast(0) } ?: 0)
    }

    fun skymallPerk(raw: String): String? = skymallBuff.matchEntire(clean(raw))?.groupValues?.get(1)

    fun miningAnnouncement(raw: String): MiningAnnouncement? {
        for (line in raw.lineSequence().map { clean(it).trimStart('-', '▬', '━').trimStart() }) {
            eventStarted.find(line)?.takeIf { it.range.first == 0 }?.let {
                return MiningAnnouncement(eventLabel(it.groupValues[1]), "Started")
            }
            eventUpcoming.find(line)?.takeIf { it.range.first == 0 }?.let {
                return MiningAnnouncement(eventLabel(it.groupValues[1]), "Starts in ${it.groupValues[2]}")
            }
            betterTogetherActive.matchEntire(line)?.let {
                return MiningAnnouncement("Better Together", "Active for ${it.groupValues[1]}")
            }
            mayhem.matchEntire(line)?.let { return MiningAnnouncement("Mineshaft Mayhem", it.groupValues[1]) }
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

    private fun clean(raw: String) = stripFormatting(raw).trim()
}
