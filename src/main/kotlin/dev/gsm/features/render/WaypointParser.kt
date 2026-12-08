package dev.gsm.features.render

import dev.gsm.util.stripFormatting

internal object WaypointParser {
    const val MIN_XZ = -30_000_000
    const val MAX_XZ = 30_000_000
    const val MIN_Y = -2048
    const val MAX_Y = 2048

    data class Position(val x: Int, val y: Int, val z: Int) {
        val valid: Boolean get() = x in MIN_XZ..MAX_XZ && y in MIN_Y..MAX_Y && z in MIN_XZ..MAX_XZ

        override fun toString() = "$x, $y, $z"
    }

    enum class Channel(val label: String) {
        PARTY("Party"),
        GUILD("Guild"),
        COOP("Co-op"),
        PRIVATE("Private"),
        SENT_PRIVATE("Private"),
        PUBLIC("All Chat"),
        ;

        companion object {
            val labels = entries.map { it.label }.distinct()

            fun ofPrefix(prefix: String): Channel = when (prefix) {
                "Party" -> PARTY
                "Guild", "Officer" -> GUILD
                "Co-op" -> COOP
                "From" -> PRIVATE
                "To" -> SENT_PRIVATE
                else -> PUBLIC
            }
        }
    }

    data class Waypoint(
        val position: Position,
        val label: String?,
        val sender: String?,
        val expiresAt: Long?,
        val channel: Channel? = null,
    ) {
        val name: String get() = label ?: sender ?: "Waypoint"

        fun isActive(now: Long): Boolean = expiresAt == null || now < expiresAt

        fun reachedFrom(x: Double, y: Double, z: Double): Boolean {
            val dx = position.x + 0.5 - x
            val dy = position.y + 0.5 - y
            val dz = position.z + 0.5 - z
            return dx * dx + dy * dy + dz * dz <= ARRIVAL_DISTANCE * ARRIVAL_DISTANCE
        }
    }

    private const val ARRIVAL_DISTANCE = 3.0

    private const val number = """([+-]?\d+(?:\.\d+)?)"""
    private val sender = Regex("""(?:(Party|Guild|Officer|Co-op|From|To)\s*(?:>\s*)?)?(?:\[[^\[\]\r\n]+]\s*)*([A-Za-z0-9_]{1,16})(?:\s*\[[^\[\]\r\n]+])*:\s+(.+)""")
    private val axes = Regex("""(?<![\w])x\s*[:=]\s*$number(?:\s*,\s*|\s+)y\s*[:=]\s*$number(?:\s*,\s*|\s+)z\s*[:=]\s*$number(?![\w.])""", RegexOption.IGNORE_CASE)
    private val triple = Regex("""$number(?:\s*,\s*|\s+)$number(?:\s*,\s*|\s+)$number""")
    private val bracketed = Regex("""\[\s*(${triple.pattern})\s*]|\(\s*(${triple.pattern})\s*\)""")
    private val waypointPrefix = Regex("""(?:\[GSM]|\[SkyHanni]|\[Patcher]|\[Odin])\s*|(?:waypoint|coords)\s*[:=]\s*""", RegexOption.IGNORE_CASE)

    fun parse(raw: String, now: Long, ttlMillis: Long = 60_000): Waypoint? {
        if (ttlMillis <= 0 || now > Long.MAX_VALUE - ttlMillis) return null
        val clean = stripFormatting(raw).trim()
        val startsWithLabel = waypointPrefix.find(clean)?.range?.first == 0
        val author = if (startsWithLabel) null else sender.matchEntire(clean)?.takeUnless {
            it.groupValues[2].equals("x", true)
        }
        val text = author?.groupValues?.get(3) ?: clean
        val origin = author?.let { Origin(it.groupValues[2], Channel.ofPrefix(it.groupValues[1])) }
        val axesMatch = axes.find(text)
        if (axesMatch != null) return waypoint(axesMatch, labelAround(text, axesMatch), origin, now + ttlMillis)

        val prefix = waypointPrefix.find(text)?.takeIf { it.range.first == 0 } ?: return null
        val bracket = bracketed.find(text, prefix.range.last + 1)
        if (bracket != null) {
            val coordinates = triple.matchEntire(bracket.value.substring(1, bracket.value.length - 1).trim()) ?: return null
            return waypoint(coordinates, labelAround(text, bracket), origin, now + ttlMillis)
        }

        val coordinatesText = text.drop(prefix.range.last + 1).trim()
        val coordinates = triple.matchEntire(coordinatesText) ?: return null
        return waypoint(coordinates, null, origin, now + ttlMillis)
    }

    fun cleanLabel(raw: String): String? =
        stripFormatting(raw).filterNot(Char::isISOControl).trim().take(48).ifBlank { null }

    private fun labelAround(text: String, match: MatchResult): String? {
        val before = text.take(match.range.first).replace(waypointPrefix, "").trim(' ', ':', '-', '[', '(')
            .removeSuffix(" at").trim()
        val after = text.drop(match.range.last + 1).trim(' ', ':', '-', ']', ')').removePrefix("|")
        return cleanLabel(before.ifBlank { after })
    }

    private data class Origin(val sender: String, val channel: Channel)

    private fun waypoint(match: MatchResult, label: String?, origin: Origin?, expiresAt: Long): Waypoint? {
        val (x, y, z) = match.destructured
        val preciseX = x.toDoubleOrNull() ?: return null
        val preciseY = y.toDoubleOrNull() ?: return null
        val preciseZ = z.toDoubleOrNull() ?: return null
        if (preciseX !in MIN_XZ.toDouble()..MAX_XZ.toDouble() || preciseY !in MIN_Y.toDouble()..MAX_Y.toDouble() ||
            preciseZ !in MIN_XZ.toDouble()..MAX_XZ.toDouble()
        ) return null
        val position = Position(preciseX.toInt(), preciseY.toInt(), preciseZ.toInt())
        return Waypoint(position, label, origin?.sender, expiresAt, origin?.channel)
    }
}
