package dev.gsm.features.general

import dev.gsm.util.ShortTimeUnit
import dev.gsm.util.formatShortDuration
import dev.gsm.util.stripFormatting

internal object PreviousServersLogic {
    private val serverLine = Regex("""^\d{2}/\d{2}/\d{2}\s+([A-Za-z]+\d+[A-Za-z]*)""")

    fun serverId(sidebar: List<String>): String? =
        sidebar.firstNotNullOfOrNull { serverLine.find(stripFormatting(it).trim())?.groupValues?.get(1) }

    fun ago(millis: Long): String {
        val seconds = millis.coerceAtLeast(0) / 1000
        return if (seconds < 60) "${seconds}s" else formatShortDuration(seconds, ShortTimeUnit.HOURS, ShortTimeUnit.MINUTES)
    }
}

internal class ServerHistory(private val maxEntries: Int = 25) {
    data class Visit(val id: String, val firstSeenAt: Long, val lastSeenAt: Long)

    private val visits = LinkedHashMap<String, Visit>()

    var current: String? = null
        private set

    fun enter(id: String, now: Long): Visit? {
        if (id == current) return null
        leave(now)
        current = id
        val previous = visits.remove(id)
        visits[id] = Visit(id, previous?.firstSeenAt ?: now, now)
        while (visits.size > maxEntries) visits.remove(visits.keys.first())
        return previous
    }

    fun leave(now: Long) {
        val id = current ?: return
        visits[id]?.let { visits[id] = it.copy(lastSeenAt = now) }
        current = null
    }

    fun recent(now: Long): List<Visit> = visits.values.reversed().map { if (it.id == current) it.copy(lastSeenAt = now) else it }
}
