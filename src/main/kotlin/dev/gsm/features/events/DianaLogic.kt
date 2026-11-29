package dev.gsm.features.events

import dev.gsm.util.stripFormatting

internal object DianaLogic {
    enum class Creature(val displayName: String) {
        MINOS_INQUISITOR("Minos Inquisitor"),
        MINOS_CHAMPION("Minos Champion"),
        GAIA_CONSTRUCT("Gaia Construct"),
        SIAMESE_LYNXES("Siamese Lynxes"),
    }

    sealed interface Message {
        data class Burrow(val current: Int, val total: Int, val finished: Boolean) : Message
        data class Spawn(val creature: Creature) : Message
        data class Drop(val item: String) : Message
    }

    private val progress = Regex("""You (dug out a Griffin Burrow|finished the Griffin burrow chain)! \((\d+)/(\d+)\)""")
    private val spawn = Regex("""(?:Oh|Uh oh|Yikes|Oi|Good Grief|Danger|Woah)! You dug out (?:a )?(.+)!""")
    private val treasure = Regex("""(?:(?:(?:VERY|CRAZY) )?RARE DROP!|Wow!) You dug out (?:a )?(.+)!""")
    private val coins = Regex("""[\d,]+ [Cc]oins""")
    private val inquisitorName = Regex("""(?:\[Lv\.?\s*\d+]\s*)?Minos Inquisitor(?:\s+[\d,.]+[kKmMbB]?(?:/[\d,.]+[kKmMbB]?)?\s*[❤♥])?""")
    private val creaturesByName = Creature.entries.associateBy(Creature::displayName)

    fun parse(raw: String): Message? {
        val line = stripFormatting(raw).trim()
        progress.matchEntire(line)?.let { match ->
            val (action, currentText, totalText) = match.destructured
            val current = currentText.toIntOrNull() ?: return null
            val total = totalText.toIntOrNull() ?: return null
            val finished = action == "finished the Griffin burrow chain"
            if (current !in 1..total || (finished && current != total)) return null
            return Message.Burrow(current, total, finished)
        }

        spawn.matchEntire(line)?.groupValues?.get(1)?.let(creaturesByName::get)?.let { return Message.Spawn(it) }
        val item = treasure.matchEntire(line)?.groupValues?.get(1) ?: return null
        return item.takeUnless(coins::matches)?.let(Message::Drop)
    }

    fun isInquisitorName(raw: String): Boolean = inquisitorName.matches(stripFormatting(raw).trim())

    class InquisitorScan {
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
        val inquisitors: Int = 0,
        val feathers: Int = 0,
        val drops: Int = 0,
    ) {
        fun record(message: Message): Session = when (message) {
            is Message.Burrow -> copy(chain = message, burrows = burrows + 1)
            is Message.Spawn -> if (message.creature == Creature.MINOS_INQUISITOR) copy(inquisitors = inquisitors + 1) else this
            is Message.Drop -> copy(
                feathers = feathers + if (message.item == "Griffin Feather") 1 else 0,
                drops = drops + 1,
            )
        }
    }
    private const val SCAN_INTERVAL_TICKS = 5
}
