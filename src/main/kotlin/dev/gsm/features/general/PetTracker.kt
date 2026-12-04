package dev.gsm.features.general

import dev.gsm.util.ColorUtil
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.stripFormatting

internal class PetTracker {
    enum class SwapSource { MANUAL, AUTOPET, TAB }

    data class Pet(val name: String, val level: Int?, val color: Int? = null)
    data class Status(val pet: Pet?, val source: SwapSource)

    var status: Status? = null
        private set
    private var lastTab: Status? = null

    fun updateChat(message: String, colorAt: (Int) -> Int? = { null }) {
        val plain = stripFormatting(message)
        val text = plain.trim()
        val manual = manualSwap.matchEntire(text)
        val match = manual ?: autopetSwap.matchEntire(text) ?: return
        val source = if (manual != null) SwapSource.MANUAL else SwapSource.AUTOPET
        if (manual?.groups?.get("action")?.value == "despawned") {
            status = Status(null, source)
            return
        }

        val name = match.groups["name"] ?: return
        val index = name.range.first + plain.length - plain.trimStart().length
        val color = legacyColorAt(message, index) ?: colorAt(index)
        val current = status?.pet?.takeIf { it.name == name.value }
        val level = match.groups["level"]?.value?.toIntOrNull() ?: current?.level
        status = Status(Pet(name.value, level, color ?: current?.color), source)
    }

    fun updateTab(lines: List<String>) {
        val reading = readTab(lines) ?: return
        val previous = lastTab
        if (reading == previous) return
        lastTab = reading
        val current = status
        val pet = reading.pet
        when {
            current == null -> status = reading
            pet != null && current.pet?.name == pet.name ->
                status = current.copy(pet = pet.copy(color = current.pet.color))
            current.pet?.name != pet?.name && (previous == null || previous.pet?.name != pet?.name) -> status = reading
        }
    }

    fun reset() {
        status = null
        lastTab = null
    }

    private fun readTab(lines: List<String>): Status? {
        val heading = lines.indexOfFirst { stripFormatting(it).trim().equals("Pet:", ignoreCase = true) }
        if (heading < 0) return null
        val text = lines.getOrNull(heading + 1)?.let { stripFormatting(it).trim() } ?: return null
        if (text.equals("No pet selected", ignoreCase = true) || text.equals("No Pet Equipped", ignoreCase = true)) {
            return Status(null, SwapSource.TAB)
        }
        val match = tabPet.matchEntire(text) ?: return null
        val name = match.groups["name"]?.value ?: return null
        val level = match.groups["level"]?.value?.let(SkyBlockNumbers::parseGroupedInt) ?: return null
        return Status(Pet(name, level), SwapSource.TAB)
    }

    private fun legacyColorAt(text: String, index: Int): Int? {
        if ('§' !in text) return null
        var offset = 0
        var visible = 0
        var color: Int? = null
        while (offset < text.length && visible <= index) {
            if (text[offset] == '§' && offset + 1 < text.length) {
                val code = text[offset + 1].lowercaseChar()
                val paletteIndex = "0123456789abcdef".indexOf(code)
                if (paletteIndex >= 0) color = ColorUtil.withAlpha(legacyColors[paletteIndex], 0xFF)
                if (code == 'r') color = null
                offset += 2
            } else {
                offset++
                visible++
            }
        }
        return color
    }

    private companion object {
        val manualSwap = Regex("""You (?<action>summoned|despawned) your (?:\[Lvl (?<level>\d+)] )?(?<name>.+?)(?: ✦)?!""")
        val autopetSwap = Regex("""Autopet equipped your \[Lvl (?<level>\d+)] (?:\[\d+✦] )?(?<name>.+?)(?: ✦)?!(?: VIEW RULE(?: \(\d+\))?)?""")
        val tabPet = Regex("""\[Lvl (?<level>\d+(?:,\d{3})*)] (?:\[\d+✦] )?(?<name>.+?)(?: ✦)?""")
        val legacyColors = intArrayOf(
            0x000000, 0x0000AA, 0x00AA00, 0x00AAAA, 0xAA0000, 0xAA00AA, 0xFFAA00, 0xAAAAAA,
            0x555555, 0x5555FF, 0x55FF55, 0x55FFFF, 0xFF5555, 0xFF55FF, 0xFFFF55, 0xFFFFFF,
        )
    }
}
