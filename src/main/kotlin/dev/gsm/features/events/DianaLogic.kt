package dev.gsm.features.events

import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.stripFormatting
import java.util.Locale

internal object DianaLogic {
    enum class Creature(val displayName: String, val rare: Boolean = false) {
        MINOS_INQUISITOR("Minos Inquisitor", rare = true),
        SPHINX("Sphinx", rare = true),
        KING_MINOS("King Minos", rare = true),
        MANTICORE("Manticore", rare = true),
        MINOS_CHAMPION("Minos Champion"),
        MINOTAUR("Minotaur"),
        GAIA_CONSTRUCT("Gaia Construct"),
        SIAMESE_LYNXES("Siamese Lynxes"),
        MINOS_HUNTER("Minos Hunter"),
        CRETAN_BULL("Cretan Bull"),
        HARPY("Harpy"),
        STRANDED_NYMPH("Stranded Nymph"),
    }

    enum class Drop(val displayName: String, val itemId: String, private val pattern: Regex = exact(displayName)) {
        GRIFFIN_FEATHER("Griffin Feather", "GRIFFIN_FEATHER"),
        BRAIDED_GRIFFIN_FEATHER("Braided Griffin Feather", "BRAIDED_GRIFFIN_FEATHER"),
        MYTHOS_FRAGMENT("Mythos Fragment", "MYTHOS_FRAGMENT"),
        CROWN_OF_GREED("Crown of Greed", "CROWN_OF_GREED"),
        WASHED_UP_SOUVENIR("Washed-up Souvenir", "WASHED_UP_SOUVENIR"),
        ANTIQUE_REMEDIES("Antique Remedies", "ANTIQUE_REMEDIES"),
        CROCHET_TIGER_PLUSHIE("Crochet Tiger Plushie", "CROCHET_TIGER_PLUSHIE"),
        DWARF_TURTLE_SHELMET("Dwarf Turtle Shelmet", "DWARF_TURTLE_SHELMET"),
        CRETAN_URN("Cretan Urn", "CRETAN_URN"),
        HILT_OF_REVELATIONS("Hilt of Revelations", "HILT_OF_REVELATIONS"),
        DAEDALUS_STICK("Daedalus Stick", "DAEDALUS_STICK"),
        MINOS_RELIC("Minos Relic", "MINOS_RELIC"),
        CHIMERA("Chimera", "ENCHANTMENT_ULTIMATE_CHIMERA_1", Regex("""Enchanted Book.*\bChimera\b.*""")),
        LOOTING_7("Looting 7", "ENCHANTMENT_LOOTING_NEW_7", Regex("""Enchanted Book.*\bLooting (?:7|VII)\b.*""")),
        MANTI_CORE("Manti-core", "MANTI_CORE"),
        FATEFUL_STINGER("Fateful Stinger", "FATEFUL_STINGER"),
        FABLED_STINGER("Fabled Stinger", "FABLED_STINGER"),
        SHIMMERING_WOOL("Shimmering Wool", "SHIMMERING_WOOL"),
        BRAIN_FOOD("Brain Food", "BRAIN_FOOD"),
        MYTH_THE_FISH("Myth the Fish", "MYTH_THE_FISH"),
        MYTHOLOGICAL_DYE("Mythological Dye", "DYE_MYTHOLOGICAL"),
        ;

        fun matches(name: String) = pattern.matches(name)
    }

    sealed interface Message {
        data class Burrow(val current: Int, val total: Int, val finished: Boolean) : Message
        data object BurrowDug : Message
        data class Spawn(val creature: Creature) : Message
        data class Treasure(val drop: Drop?) : Message
        data class Coins(val amount: Long) : Message
        data class MobDrop(val drop: Drop) : Message
        data class Dye(val player: String) : Message
        data object Death : Message
        data object Cleared : Message
    }

    data class SharedMob(val player: String, val creature: Creature, val x: Int, val y: Int, val z: Int)

    private val progress = Regex("""You (dug out a Griffin Burrow|finished the Griffin burrow chain)! \((\d+)/(\d+)\)""")
    private val spawn = Regex("""(?:[\p{L} ]+! )?You dug out (?:a |an )?(.+)!""")
    private val coins = Regex("""Wow! You dug out ([\d,]+) coins!""")
    private val treasure = Regex("""(?:(?:(?:VERY|CRAZY) )?RARE DROP!|Wow!) You dug out (?:a |an )?(.+)!""")
    private val justDug = Regex("""[\p{L} ]+! You just dug out (?:a |an )?(.+?)!.*""")
    private val mobDrop = Regex("""(?:(?:VERY|CRAZY|INSANE) )?RARE DROP! (?:an? )?(.+?)(?: \(\+[\d,.]+%? ?[✯\uE01A] Magic Find\))?!?""")
    private val dye = Regex("""WOW! (?:\[[^\]]+] )?(\w{1,16}) found an? Mythological Dye.*""")
    private val death = Regex("""☠ You (?:were killed by .+|died.*|fell .+|burned to death.*|suffocated.*|drowned.*)""")
    private const val CLEARED = "Poof! You have cleared your griffin burrows!"
    private val sphinxOption = Regex("""([ABC])\) (.+)""")
    private val sharedCoords = Regex(
        """(?:Party > )?(?:\[[^\]]+] |[^\w\s\[] )*(\w{1,16}): (?:\[SBO\] )?x: (-?\d+),? y: (-?\d+),? z: (-?\d+)\s*\|?\s*(.*)""",
    )
    private val inquisitorCoords = Regex(
        """(?:Party > )?(?:\[[^\]]+] |[^\w\s\[] )*(\w{1,16}): A MINOS INQUISITOR has spawned near \[.*] at Coords (-?\d+) (-?\d+) (-?\d+)""",
    )
    private val creaturesByName = Creature.entries.associateBy(Creature::displayName)
    private val rareMobName = Regex(
        """(?:\[Lv\.?\s*\d+]\s*)?(${Creature.entries.filter(Creature::rare).joinToString("|") { Regex.escape(it.displayName) }})(?:\s+[\d,.]+[kKmMbB]?(?:/[\d,.]+[kKmMbB]?)?\s*[❤♥])?""",
    )
    private val sphinxAnswers = mapOf(
        "How do you obtain the Dark Purple Dye?" to "Dark Auction",
        "How many floors are there in The Catacombs?" to "7",
        "What does Junker Joel collect?" to "Junk",
        "What is the first type of slayer Maddox offers?" to "Zombie",
        "What item do you use to kill Pests?" to "Vacuum",
        "What type of mob is exclusive to the Fishing Festival?" to "Shark",
        "Where is the Titanoboa found?" to "Backwater Bayou",
        "Where is Trevor the Trapper found?" to "Mushroom Desert",
        "Which item rarity comes after Mythic?" to "Divine",
        "Which of these is NOT a pet?" to "Slime",
        "Which of these is NOT a type of Gemstone?" to "Prismite",
        "Which type of Gemstone has the lowest Breaking Power?" to "Ruby",
        "Who helps you apply Rod Parts?" to "Roddy",
        "Who owns the Gold Essence Shop?" to "Marigold",
        "Who runs the Chocolate Factory?" to "Hoppity",
    ).mapKeys { it.key.lowercase() }

    private fun exact(name: String) = Regex(Regex.escape(name))

    val rareCreatureNames = Creature.entries.filter(Creature::rare).map(Creature::displayName)

    fun isCommonMobDig(raw: String): Boolean = (parse(raw) as? Message.Spawn)?.creature?.rare == false

    fun percentOf(count: Int, total: Int): String? {
        if (total <= 0) return null
        return String.format(Locale.US, "%.2f%%", count * 100.0 / total)
    }

    fun drop(name: String): Drop? = Drop.entries.firstOrNull { it.matches(name.trim()) }

    fun parse(raw: String): Message? {
        val line = stripFormatting(raw).trim()
        if (line == "You dug out a Griffin Burrow!") return Message.BurrowDug
        progress.matchEntire(line)?.let { match ->
            val (action, currentText, totalText) = match.destructured
            val current = currentText.toIntOrNull() ?: return null
            val total = totalText.toIntOrNull() ?: return null
            val finished = action == "finished the Griffin burrow chain"
            if (current !in 1..total || (finished && current != total)) return null
            return Message.Burrow(current, total, finished)
        }
        if (line == CLEARED) return Message.Cleared
        if (death.matches(line)) return Message.Death
        coins.matchEntire(line)?.let { match ->
            return SkyBlockNumbers.parseGroupedLong(match.groupValues[1])?.let(Message::Coins)
        }
        spawn.matchEntire(line)?.groupValues?.get(1)?.let(creaturesByName::get)?.let { return Message.Spawn(it) }
        treasure.matchEntire(line)?.let { return Message.Treasure(drop(it.groupValues[1])) }
        justDug.matchEntire(line)?.let { return Message.Treasure(drop(it.groupValues[1])) }
        dye.matchEntire(line)?.let { return Message.Dye(it.groupValues[1]) }
        mobDrop.matchEntire(line)?.let { match -> return drop(match.groupValues[1])?.let(Message::MobDrop) }
        return null
    }

    fun rareMob(raw: String): Creature? =
        rareMobName.matchEntire(stripFormatting(raw).trim())?.groupValues?.get(1)?.let(creaturesByName::getValue)

    fun sphinxAnswer(raw: String): String? = sphinxAnswers[stripFormatting(raw).trim().lowercase()]

    fun sphinxOption(raw: String, answer: String): Char? {
        val match = sphinxOption.matchEntire(stripFormatting(raw).trim()) ?: return null
        return match.groupValues[1].single().takeIf { match.groupValues[2].trim().equals(answer, ignoreCase = true) }
    }

    fun sharedMob(raw: String): SharedMob? {
        val text = stripFormatting(raw).trim()
        inquisitorCoords.matchEntire(text)?.let { match ->
            val (player, x, y, z) = match.destructured
            return sharedMob(player, Creature.MINOS_INQUISITOR, x, y, z)
        }
        val match = sharedCoords.matchEntire(text) ?: return null
        val (player, x, y, z, label) = match.destructured
        val creature = if (label.isBlank()) {
            Creature.MINOS_INQUISITOR
        } else {
            Creature.entries.filter(Creature::rare).firstOrNull { label.contains(it.displayName, ignoreCase = true) } ?: return null
        }
        return sharedMob(player, creature, x, y, z)
    }

    private fun sharedMob(player: String, creature: Creature, x: String, y: String, z: String): SharedMob? =
        SharedMob(player, creature, x.toIntOrNull() ?: return null, y.toIntOrNull() ?: return null, z.toIntOrNull() ?: return null)

    class RareMobScan {
        private var ticksUntilScan = 0

        fun shouldScan(): Boolean {
            if (ticksUntilScan > 0) {
                ticksUntilScan--
                return false
            }
            ticksUntilScan = SCAN_INTERVAL_TICKS - 1
            return true
        }

        fun reset() {
            ticksUntilScan = 0
        }
    }

    data class Session(
        val chain: Message.Burrow? = null,
        val burrows: Int = 0,
        val mobs: Map<Creature, Int> = emptyMap(),
        val mobsSinceRare: Map<Creature, Int> = emptyMap(),
        val loot: Map<Drop, Int> = emptyMap(),
        val coins: Long = 0,
    ) {
        val totalMobs get() = mobs.values.sum()

        fun record(message: Message): Session = when (message) {
            is Message.Burrow -> copy(chain = message, burrows = burrows + 1)
            Message.BurrowDug -> copy(chain = null, burrows = burrows + 1)
            is Message.Spawn -> spawned(message.creature)
            is Message.Treasure -> message.drop?.let(::looted) ?: this
            is Message.MobDrop -> looted(message.drop)
            is Message.Coins -> copy(coins = coins + message.amount)
            is Message.Dye, Message.Death, Message.Cleared -> this
        }

        fun looted(drop: Drop) = copy(loot = loot + (drop to (loot[drop] ?: 0) + 1))

        fun since(creature: Creature): Int = mobsSinceRare[creature] ?: totalMobs

        private fun spawned(creature: Creature): Session {
            val since = Creature.entries.filter(Creature::rare).associateWith { rare ->
                if (rare == creature) 0 else since(rare) + 1
            }
            return copy(mobs = mobs + (creature to (mobs[creature] ?: 0) + 1), mobsSinceRare = since)
        }
    }

    private const val SCAN_INTERVAL_TICKS = 5
}
