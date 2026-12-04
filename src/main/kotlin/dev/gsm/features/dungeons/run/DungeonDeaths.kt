package dev.gsm.features.dungeons.run

import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudText

internal class DungeonDeathLog {
    private val counts = linkedMapOf<String, Int>()

    val deaths: Map<String, Int> get() = counts

    fun observe(line: String, self: String): String? {
        val name = victim(line, self) ?: return null
        counts[name] = (counts[name] ?: 0) + 1
        return name
    }

    fun lines(): List<HudLine> = counts.entries
        .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key.lowercase() })
        .map { line(it.key, it.value) }

    fun clear() = counts.clear()

    companion object {
        fun line(name: String, deaths: Int): HudLine = HudText.line(name, deaths.toString(), HudText.BAD)

        private val death = Regex("""^☠ (?:\[[^]]+] )?(\w{1,16}) .*became a ghost\.$""")

        fun victim(line: String, self: String): String? {
            val name = death.matchEntire(line.trim())?.groupValues?.get(1) ?: return null
            return if (name == "You") self else name
        }
    }
}

internal object SecretChestMenu {
    private val titles = setOf("Chest", "Large Chest")

    fun isSecretChest(title: String): Boolean = title in titles
}

internal object RoomInfoLines {
    fun lines(roomName: String?, found: Int?, total: Int?): List<HudLine> = buildList {
        if (roomName != null) add(HudText.text(roomName.lowercase(), HudText.AQUA))
        if (found != null && total != null && total > 0) add(HudText.line("secrets", "$found/$total", HudText.progressColor(found, total)))
    }
}
