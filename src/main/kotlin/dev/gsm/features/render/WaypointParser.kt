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

    data class Waypoint(val position: Position, val label: String?, val sender: String?, val expiresAt: Long?) {
        val name: String get() = label ?: sender ?: "Waypoint"

        fun isActive(now: Long): Boolean = expiresAt == null || now < expiresAt
    }

    private const val number = """([+-]?\d+)"""
    private val sender = Regex("""(?:(?:Party|Guild|Officer|Co-op|From|To)\s*(?:>\s*)?)?(?:\[[^\[\]\r\n]+]\s*)*([A-Za-z0-9_]{1,16})(?:\s*\[[^\[\]\r\n]+])*:\s+(.+)""")
    private val axes = Regex("""(?<![\w])x\s*[:=]\s*$number(?:\s*,\s*|\s+)y\s*[:=]\s*$number(?:\s*,\s*|\s+)z\s*[:=]\s*$number(?![\w.])""", RegexOption.IGNORE_CASE)
    private val triple = Regex("""$number(?:\s*,\s*|\s+)$number(?:\s*,\s*|\s+)$number""")
    private val bracketed = Regex("""\[\s*(${triple.pattern})\s*]|\(\s*(${triple.pattern})\s*\)""")
    private val waypointPrefix = Regex("""(?:\[GSM]|\[SkyHanni]|\[Patcher]|\[Odin])\s*|(?:waypoint|coords)\s*[:=]\s*""", RegexOption.IGNORE_CASE)

    fun parse(raw: String, now: Long, ttlMillis: Long = 60_000): Waypoint? {
        if (ttlMillis <= 0 || now > Long.MAX_VALUE - ttlMillis) return null
        val clean = stripFormatting(raw).trim()
        val startsWithLabel = waypointPrefix.find(clean)?.range?.first == 0
        val author = if (startsWithLabel) null else sender.matchEntire(clean)?.takeUnless {
            it.groupValues[1].equals("x", true)
        }
        val text = author?.groupValues?.get(2) ?: clean
        val senderName = author?.groupValues?.get(1)
        val axesMatch = axes.find(text)
        if (axesMatch != null) return waypoint(axesMatch, labelAround(text, axesMatch), senderName, now + ttlMillis)

        val prefix = waypointPrefix.find(text)?.takeIf { it.range.first == 0 } ?: return null
        val bracket = bracketed.find(text, prefix.range.last + 1)
        if (bracket != null) {
            val coordinates = triple.matchEntire(bracket.value.substring(1, bracket.value.length - 1).trim()) ?: return null
            return waypoint(coordinates, labelAround(text, bracket), senderName, now + ttlMillis)
        }

        val coordinatesText = text.drop(prefix.range.last + 1).trim()
        val coordinates = triple.matchEntire(coordinatesText) ?: return null
        return waypoint(coordinates, null, senderName, now + ttlMillis)
    }

    fun cleanLabel(raw: String): String? =
        stripFormatting(raw).filterNot(Char::isISOControl).trim().take(48).ifBlank { null }

    private fun labelAround(text: String, match: MatchResult): String? {
        val before = text.take(match.range.first).replace(waypointPrefix, "").trim(' ', ':', '-', '[', '(')
            .removeSuffix(" at").trim()
        val after = text.drop(match.range.last + 1).trim(' ', ':', '-', ']', ')')
        return cleanLabel(before.ifBlank { after })
    }

    private fun waypoint(match: MatchResult, label: String?, sender: String?, expiresAt: Long): Waypoint? {
        val (x, y, z) = match.destructured
        val position = Position(
            x.toIntOrNull() ?: return null,
            y.toIntOrNull() ?: return null,
            z.toIntOrNull() ?: return null,
        )
        if (!position.valid) return null
        return Waypoint(position, label, sender, expiresAt)
    }
}
