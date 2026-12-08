package dev.gsm.core.skyblock

enum class SkyBlockRarity(val label: String, val color: Int, val colorCode: Char) {
    COMMON("COMMON", 0xFFFFFF, 'f'),
    UNCOMMON("UNCOMMON", 0x55FF55, 'a'),
    RARE("RARE", 0x5555FF, '9'),
    EPIC("EPIC", 0xAA00AA, '5'),
    LEGENDARY("LEGENDARY", 0xFFAA00, '6'),
    MYTHIC("MYTHIC", 0xFF55FF, 'd'),
    DIVINE("DIVINE", 0x55FFFF, 'b'),
    SPECIAL("SPECIAL", 0xFF5555, 'c'),
    VERY_SPECIAL("VERY SPECIAL", 0xFF5555, 'c'),
    ULTIMATE("ULTIMATE", 0xAA0000, '4'),
    ADMIN("ADMIN", 0xAA0000, '4'),
    UNOBTAINABLE("UNOBTAINABLE", 0x555555, '8');

    companion object {
        val LABEL_PATTERN: String = entries.joinToString("|") { it.label }
        private val byLabel = entries.associateBy { it.label }
        private val byName = entries.associateBy { it.name }

        fun ofLabel(label: String?): SkyBlockRarity? = byLabel[label]

        fun ofName(name: String?): SkyBlockRarity? = byName[name]

        fun ofPetColorCode(code: Char): SkyBlockRarity? = entries.firstOrNull { it <= MYTHIC && it.colorCode == code }
    }
}
