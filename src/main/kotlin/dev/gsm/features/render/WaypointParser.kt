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
    private const val PLAUSIBLE_MIN_XZ = -10_000
    private const val PLAUSIBLE_MAX_XZ = 10_000
    private const val PLAUSIBLE_MIN_Y = -64
    private const val PLAUSIBLE_MAX_Y = 320
    private const val MAX_UNPREFIXED_LABEL_WORDS = 4
    private const val MAX_PUBLIC_BRACKET_LABEL_WORDS = 2

    private const val number = """([+-]?\d+(?:\.\d+)?)"""
    private const val intCoord = """([+-]?\d{1,5})"""
    private val sender = Regex("""(?:(Party|Guild|Officer|Co-op|From|To)\s*(?:>\s*)?)?(?:\[[^\[\]\r\n]+]\s*)*([A-Za-z0-9_]{1,16})(?:\s*\[[^\[\]\r\n]+])*:\s+(.+)""")
    private val axes = Regex("""(?<![\w])x\s*[:=]\s*$number(?:\s*,\s*|\s+)y\s*[:=]\s*$number(?:\s*,\s*|\s+)z\s*[:=]\s*$number(?![\w.])""", RegexOption.IGNORE_CASE)
    private val triple = Regex("""$number(?:\s*,\s*|\s+)$number(?:\s*,\s*|\s+)$number""")
    private val bracketed = Regex("""\[\s*(${triple.pattern})\s*]|\(\s*(${triple.pattern})\s*\)""")
    private val squareBracketed = Regex("""^\[\s*$intCoord(?:\s*,\s*|\s+)$intCoord(?:\s*,\s*|\s+)$intCoord\s*](?:\s+(.*))?$""")
    private val plainSpaceCoords = Regex("""^$intCoord\s+$intCoord\s+$intCoord(?:\s+(.*))?$""")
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
        val expiresAt = now + ttlMillis
        val axesMatch = axes.find(text)
        if (axesMatch != null) return waypoint(axesMatch, labelAround(text, axesMatch), origin, expiresAt)

        val prefix = waypointPrefix.find(text)?.takeIf { it.range.first == 0 }
        if (prefix != null) {
            val bracket = bracketed.find(text, prefix.range.last + 1)
            if (bracket != null) {
                val coordinates = triple.matchEntire(bracket.value.substring(1, bracket.value.length - 1).trim()) ?: return null
                return waypoint(coordinates, labelAround(text, bracket), origin, expiresAt)
            }
            val coordinatesText = text.drop(prefix.range.last + 1).trim()
            val coordinates = triple.matchEntire(coordinatesText) ?: return null
            return waypoint(coordinates, null, origin, expiresAt)
        }

        val maxBracketWords = if (origin?.channel == Channel.PUBLIC) MAX_PUBLIC_BRACKET_LABEL_WORDS else MAX_UNPREFIXED_LABEL_WORDS
        squareBracketed.matchEntire(text)?.let { match ->
            return plausibleWaypoint(match, origin, expiresAt, maxBracketWords)
        }
        plainSpaceCoords.matchEntire(text)?.let { match ->
            return plausibleWaypoint(match, origin, expiresAt, MAX_UNPREFIXED_LABEL_WORDS)
        }
        return null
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

    private fun plausibleWaypoint(match: MatchResult, origin: Origin?, expiresAt: Long, maxLabelWords: Int): Waypoint? {
        val x = match.groupValues[1].toIntOrNull() ?: return null
        val y = match.groupValues[2].toIntOrNull() ?: return null
        val z = match.groupValues[3].toIntOrNull() ?: return null
        if (x !in PLAUSIBLE_MIN_XZ..PLAUSIBLE_MAX_XZ || y !in PLAUSIBLE_MIN_Y..PLAUSIBLE_MAX_Y ||
            z !in PLAUSIBLE_MIN_XZ..PLAUSIBLE_MAX_XZ
        ) return null
        val rawLabel = match.groupValues[4].trim(' ', ':', '-', '|')
        if (rawLabel.isNotEmpty()) {
            if (rawLabel.first().isDigit()) return null
            if (rawLabel.split(Regex("""\s+""")).size > maxLabelWords) return null
        }
        return Waypoint(Position(x, y, z), cleanLabel(rawLabel), origin?.sender, expiresAt, origin?.channel)
    }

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
