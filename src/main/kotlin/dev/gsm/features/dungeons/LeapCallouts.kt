package dev.gsm.features.dungeons

import dev.gsm.util.cleanText

internal class LeapCallouts {
    private class Callout(val place: String, val saidAt: Long)

    private val callouts = mutableMapOf<String, Callout>()

    fun observe(raw: String, team: Set<String>, now: Long) {
        val line = cleanText(raw)
        if (DungeonBossParser.parse(line) is DungeonBossMessage.PhaseStarted) return clear()
        val (sender, message) = partyMessage.matchEntire(line)?.destructured ?: return
        val name = sender.lowercase()
        if (name !in team) return
        val place = parse(message)
        if (place != null) callouts[name] = Callout(place, now) else if (leaving.matches(message)) callouts.remove(name)
    }

    fun place(name: String, now: Long): String? =
        callouts[name.lowercase()]?.takeIf { now - it.saidAt < SHOWN_MS }?.place

    fun clear() = callouts.clear()

    companion object {
        const val SHOWN_MS = 60_000L
        private val partyMessage = Regex("""Party > (?:\[[^]]*]\s*)?(\w{1,16})(?: [ቾ⚒])?: ?(.+)""")
        private val leaving = Regex("""(?:leap(?:ing|ed)|teleport(?:ing|ed)) to \w.*""", RegexOption.IGNORE_CASE)
        private const val ENDING = """(?:\s*[!.,|(\[-].*)?"""
        private val early = Regex(
            """(?:(?:i'?m )?(?:at|in|entered) )?(?:early enter(?:ed|ing)?|ee) ?([2-4]?)$ENDING""",
            RegexOption.IGNORE_CASE,
        )
        private val place = Regex(
            """(?:i'?m )?(?:at|in|inside|entered) (?:the )?(?:(ss|simon says)|(i4|(?:4th|fourth) dev(?:ice)?)|(core|mid|tunnel|p ?[1-5]|s ?[1-4]))$ENDING""",
            RegexOption.IGNORE_CASE,
        )

        fun parse(message: String): String? {
            val body = message.trim()
            early.matchEntire(body)?.let { return "early enter ${it.groupValues[1]}".trim() }
            val (simon, fourthDevice, area) = place.matchEntire(body)?.destructured ?: return null
            return when {
                simon.isNotEmpty() -> "at ss"
                fourthDevice.isNotEmpty() -> "at i4"
                else -> "at ${area.lowercase().replace(" ", "")}"
            }
        }
    }
}
