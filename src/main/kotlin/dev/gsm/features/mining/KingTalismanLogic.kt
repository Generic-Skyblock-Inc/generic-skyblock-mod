package dev.gsm.features.mining

import dev.gsm.features.events.SkyBlockCalendar
import dev.gsm.util.stripFormatting
import net.minecraft.world.phys.Vec3

internal object KingTalismanLogic {
    val kings = listOf("Brammor", "Emkam", "Redros", "Erren", "Thormyr", "Emmor", "Grandan")

    data class Reign(val king: String, val startsAtMs: Long, val endsAtMs: Long) {
        fun active(nowMs: Long): Boolean = nowMs in startsAtMs until endsAtMs
    }

    data class Row(val king: String, val visited: Boolean, val active: Boolean, val untilMs: Long)

    val kingPosition = Vec3(129.6, 196.5, 194.1)
    const val PALACE_AREA = "Royal Palace"
    const val COMMISSIONS_MENU = "Commissions"
    const val VISIT_RANGE = 10.0
    private const val TALISMAN_MESSAGE = "You have received a King Talisman!"

    fun kingOn(dayOfMonth: Int): String = kings[(dayOfMonth + KING_DAY_OFFSET) % kings.size]

    fun reigns(nowMs: Long): List<Reign> {
        val today = SkyBlockCalendar.EPOCH_MS + Math.floorDiv(nowMs - SkyBlockCalendar.EPOCH_MS, SkyBlockCalendar.DAY_MS) *
            SkyBlockCalendar.DAY_MS
        val found = linkedMapOf<String, Reign>()
        var start = today
        while (found.size < kings.size) {
            val king = kingOn(SkyBlockCalendar.dateAt(start).day)
            found.getOrPut(king) { Reign(king, start, start + SkyBlockCalendar.DAY_MS) }
            start += SkyBlockCalendar.DAY_MS
        }
        return found.values.sortedBy(Reign::startsAtMs)
    }

    fun current(nowMs: Long): Reign = reigns(nowMs).first()

    fun rows(nowMs: Long, visited: Collection<String>): List<Row> = reigns(nowMs).map { reign ->
        val active = reign.active(nowMs)
        Row(reign.king, reign.king in visited, active, if (active) reign.endsAtMs - nowMs else reign.startsAtMs - nowMs)
    }

    fun nextMissing(nowMs: Long, visited: Collection<String>): Row? = rows(nowMs, visited).firstOrNull { !it.visited }

    fun isTalismanReceived(raw: String): Boolean = stripFormatting(raw).trim() == TALISMAN_MESSAGE

    fun shortDuration(millis: Long): String {
        val totalMinutes = millis.coerceAtLeast(0) / 60_000
        val hours = totalMinutes / 60
        val minutes = totalMinutes % 60
        return when {
            hours > 0 -> "${hours}h ${minutes}m"
            totalMinutes > 0 -> "${minutes}m"
            else -> "${millis.coerceAtLeast(0) / 1000}s"
        }
    }

    private const val KING_DAY_OFFSET = 5
}
