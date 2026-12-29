package dev.gsm.features.mining

import dev.gsm.util.cleanText
import net.minecraft.ChatFormatting
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.TextColor
import java.util.EnumMap

internal object ScathaLogic {
    enum class WormKind(val label: String) { WORM("worm"), SCATHA("scatha") }

    enum class PetRarity(val label: String, val formatting: ChatFormatting, val color: Int) {
        RARE("Rare", ChatFormatting.BLUE, 0xFF5555FF.toInt()),
        EPIC("Epic", ChatFormatting.DARK_PURPLE, 0xFFAA00AA.toInt()),
        LEGENDARY("Legendary", ChatFormatting.GOLD, 0xFFFFAA00.toInt()),
    }

    private val nameplate = Regex("""\[Lv\d+]\h.*?\b(Stoneworm|Worm|Scatha)\h+[\d,.]+[kM]?(?:/[\d,.]+[kM]?)?❤""")
    private val petDrop = Regex("""PET DROP! (?:(?:RARE|EPIC|LEGENDARY) )?Scatha(?: \(\+\d+%? ?[✯\uE01A] Magic Find\))?""")
    private val magicFind = Regex("""\(\+\d+%? ?[✯\uE01A] Magic Find\)""")

    fun isSpawnMessage(raw: String): Boolean = cleanText(raw) == "You hear the sound of something approaching..."

    fun isScathaPetDrop(raw: String): Boolean = petDrop.matches(cleanText(raw))

    fun magicFindSuffix(raw: String): String? = magicFind.find(cleanText(raw))?.value

    fun petRarity(message: Component): PetRarity? {
        val part = message.toFlatList().firstOrNull { "Scatha" in it.string } ?: return null
        val color = part.style.color?.value ?: return null
        return when (color) {
            TextColor.fromLegacyFormat(ChatFormatting.GOLD)?.value -> PetRarity.LEGENDARY
            TextColor.fromLegacyFormat(ChatFormatting.DARK_PURPLE)?.value -> PetRarity.EPIC
            TextColor.fromLegacyFormat(ChatFormatting.BLUE)?.value -> PetRarity.RARE
            else -> null
        }
    }

    fun wormKind(name: String): WormKind? = when (nameplate.find(cleanText(name))?.groupValues?.get(1)) {
        "Scatha" -> WormKind.SCATHA
        "Stoneworm", "Worm" -> WormKind.WORM
        else -> null
    }

    class Tracker {
        private val spawned = EnumMap<WormKind, Long>(WormKind::class.java)
        private val killed = EnumMap<WormKind, Long>(WormKind::class.java)
        private val tracked = mutableMapOf<Int, WormKind>()
        private var heardAt: Long? = null
        private var cooldownUntil: Long? = null
        var sinceScatha = 0L
            private set
        var pets = 0L
            private set

        val hasActivity: Boolean get() = cooldownUntil != null || spawned.isNotEmpty() || pets > 0

        val trackedIds: Set<Int> get() = tracked.keys

        val identifying: Boolean get() = heardAt != null

        fun spawned(kind: WormKind): Long = spawned[kind] ?: 0

        fun killed(kind: WormKind): Long = killed[kind] ?: 0

        fun heard(now: Long) {
            heardAt = now
            cooldownUntil = now + COOLDOWN_MS
        }

        fun cooldownLeft(now: Long): Long? = cooldownUntil?.let { (it - now).coerceAtLeast(0) }

        fun cooldownEnded(now: Long): Boolean {
            val until = cooldownUntil ?: return false
            if (until > now) return false
            cooldownUntil = null
            return true
        }

        fun tick(now: Long) {
            if (heardAt?.let { now - it > IDENTIFY_WINDOW_MS } == true) heardAt = null
        }

        fun spotted(id: Int, kind: WormKind): Boolean {
            if (heardAt == null || id in tracked) return false
            heardAt = null
            tracked[id] = kind
            spawned[kind] = spawned(kind) + 1
            sinceScatha = if (kind == WormKind.SCATHA) 0 else sinceScatha + 1
            return true
        }

        fun gone(id: Int, byPlayer: Boolean) {
            val kind = tracked.remove(id) ?: return
            if (byPlayer) killed[kind] = killed(kind) + 1
        }

        fun petDropped() {
            pets++
        }

        fun leaveWorld() {
            tracked.clear()
            heardAt = null
            cooldownUntil = null
        }

        fun reset() {
            leaveWorld()
            spawned.clear()
            killed.clear()
            sinceScatha = 0
            pets = 0
        }
    }

    const val COOLDOWN_MS = 31_000L
    private const val IDENTIFY_WINDOW_MS = 5_000L
}
