package dev.gsm.features.events

internal object SkyBlockCalendar {
    const val EPOCH_MS = 1_560_275_700_000L
    const val HOUR_MS = 50_000L
    const val DAY_MS = 24 * HOUR_MS
    const val MONTH_MS = 31 * DAY_MS
    const val YEAR_MS = 12 * MONTH_MS

    enum class Month(val displayName: String) {
        EARLY_SPRING("Early Spring"),
        SPRING("Spring"),
        LATE_SPRING("Late Spring"),
        EARLY_SUMMER("Early Summer"),
        SUMMER("Summer"),
        LATE_SUMMER("Late Summer"),
        EARLY_AUTUMN("Early Autumn"),
        AUTUMN("Autumn"),
        LATE_AUTUMN("Late Autumn"),
        EARLY_WINTER("Early Winter"),
        WINTER("Winter"),
        LATE_WINTER("Late Winter"),
    }

    enum class Event(val displayName: String) {
        DARK_AUCTION("Dark Auction"),
        JACOBS_CONTEST("Jacob's Farming Contest"),
        NEW_YEAR("New Year Celebration"),
        SPOOKY_FESTIVAL("Spooky Festival"),
        SEASON_OF_JERRY("Season of Jerry"),
        TRAVELING_ZOO("Traveling Zoo"),
        FALLEN_STAR_CULT("Cult of the Fallen Star"),
    }

    data class Date(val year: Long, val month: Month, val day: Int, val hour: Int, val minute: Int)

    data class Occurrence(val event: Event, val startsAtMs: Long, val endsAtMs: Long? = null) {
        fun startsInMs(nowMs: Long): Long = (startsAtMs - nowMs).coerceAtLeast(0L)

        fun active(nowMs: Long): Boolean = endsAtMs != null && nowMs >= startsAtMs && nowMs < endsAtMs
    }

    private data class Window(val offsetMs: Long, val durationMs: Long)

    private val newYear = listOf(days(Month.LATE_WINTER, 29, 3))
    private val spooky = listOf(days(Month.AUTUMN, 29, 3))
    private val jerry = listOf(days(Month.LATE_WINTER, 24, 3))
    private val zoo = listOf(days(Month.EARLY_SUMMER, 1, 3), days(Month.EARLY_WINTER, 1, 3))
    private val cult = listOf(7, 14, 21, 28).map { day -> Window((day - 1) * DAY_MS, 6 * HOUR_MS) }

    fun dateAt(nowMs: Long): Date {
        require(nowMs >= EPOCH_MS)
        val elapsed = nowMs - EPOCH_MS
        return Date(
            year = elapsed / YEAR_MS + 1,
            month = Month.entries[(elapsed % YEAR_MS / MONTH_MS).toInt()],
            day = (elapsed % MONTH_MS / DAY_MS).toInt() + 1,
            hour = (elapsed % DAY_MS / HOUR_MS).toInt(),
            minute = (elapsed % HOUR_MS * 60 / HOUR_MS).toInt(),
        )
    }

    fun upcoming(nowMs: Long): List<Occurrence> = Event.entries.map { next(it, nowMs) }
        .sortedWith(compareBy({ it.startsInMs(nowMs) }, Occurrence::startsAtMs))

    fun next(event: Event, nowMs: Long): Occurrence = when (event) {
        Event.DARK_AUCTION -> hourly(event, nowMs, 55)
        Event.JACOBS_CONTEST -> hourly(event, nowMs, 15)
        Event.NEW_YEAR -> recurring(event, nowMs, YEAR_MS, newYear)
        Event.SPOOKY_FESTIVAL -> recurring(event, nowMs, YEAR_MS, spooky)
        Event.SEASON_OF_JERRY -> recurring(event, nowMs, YEAR_MS, jerry)
        Event.TRAVELING_ZOO -> recurring(event, nowMs, YEAR_MS, zoo)
        Event.FALLEN_STAR_CULT -> recurring(event, nowMs, MONTH_MS, cult)
    }

    private fun hourly(event: Event, nowMs: Long, minute: Int): Occurrence {
        val startOfHour = nowMs - Math.floorMod(nowMs, REAL_HOUR_MS)
        val start = startOfHour + minute * REAL_MINUTE_MS
        return Occurrence(event, if (start >= nowMs) start else start + REAL_HOUR_MS)
    }

    private fun recurring(event: Event, nowMs: Long, cycleMs: Long, windows: List<Window>): Occurrence {
        val offset = Math.floorMod(nowMs - EPOCH_MS, cycleMs)
        val cycleStart = nowMs - offset
        val window = windows.firstOrNull { offset < it.offsetMs + it.durationMs }
        val start = if (window != null) cycleStart + window.offsetMs else cycleStart + cycleMs + windows.first().offsetMs
        val duration = (window ?: windows.first()).durationMs
        return Occurrence(event, start, start + duration)
    }

    private fun days(month: Month, firstDay: Int, duration: Int) =
        Window(month.ordinal * MONTH_MS + (firstDay - 1) * DAY_MS, duration * DAY_MS)

    private const val REAL_MINUTE_MS = 60_000L
    private const val REAL_HOUR_MS = 60 * REAL_MINUTE_MS
}
