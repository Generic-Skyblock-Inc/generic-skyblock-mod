package dev.gsm.features.combat

import dev.gsm.GsmMod
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.hud.ReminderParsers
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.chestSlots
import dev.gsm.util.drawFittedSlotBadge
import dev.gsm.util.formatCoins
import dev.gsm.util.nowMs
import dev.gsm.util.slotScreenX
import dev.gsm.util.slotScreenY
import dev.gsm.util.stripFormatting
import net.minecraft.world.item.ItemStack
import java.util.WeakHashMap
import kotlin.math.roundToLong

@GsmFeature
internal object BestiaryTracker : Feature("bestiary_tracker", "Bestiary Tracker", "kills to the next bestiary tier", Category.COMBAT) {
    private val menuBadges = toggle("menu_badges", "Kills Left in Bestiary Menu", true)
    private val showHud = toggle("show_hud", "Bestiary HUD", true)
    private val maxRows = slider("max_rows", "Max Mobs Shown", 3.0, 1.0..8.0, showHud::value)
    private val display = hud("hud", "Bestiary Tracker", HudBounds(x = 8f, y = 146f),
        listOf("Ghost 15: 18,000/20,000, 2.7K/h, 45m"), toggle = showHud)
    private val tracker = BestiaryProgressTracker()
    private val menuCache = WeakHashMap<ItemStack, MenuBadge>()

    private data class MenuBadge(val lore: List<String>, val text: String?)

    init {
        listen<TabListUpdateEvent>(GsmMod.events) { event ->
            if (GsmMod.skyBlock.inSkyBlock) tracker.observe(BestiaryParser.tabEntries(event.lines), nowMs())
        }
        listen<ContainerRenderEvent>(GsmMod.events) { event ->
            if (!menuBadges.value || !GsmMod.skyBlock.inSkyBlock) return@listen
            for (slot in event.screen.chestSlots()) {
                if (!slot.hasItem()) continue
                val text = menuBadge(slot.item) ?: continue
                drawFittedSlotBadge(event.graphics, slotScreenX(event.screen, slot), slotScreenY(event.screen, slot), text,
                    BADGE_COLOR, BADGE_SCALE, topLeft = false)
            }
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> { tracker.reset() }
        HudManager.registerLineHud(this, display, preview = ::previewLines) {
            if (!GsmMod.skyBlock.inSkyBlock) emptyList() else hudLines(nowMs())
        }
    }

    override fun onEnable() {
        if (GsmMod.skyBlock.inSkyBlock) tracker.observe(BestiaryParser.tabEntries(GsmMod.skyBlock.tabLines), nowMs())
    }

    override fun onDisable() {
        tracker.reset()
        menuCache.clear()
    }

    private fun hudLines(now: Long): List<HudLine> = tracker.shown(now, maxRows.value.toInt()).map { mob ->
        val entry = mob.entry
        val rate = mob.killsPerHour(now)
        val eta = rate?.let { mob.millisToNextTier(now)?.let(ReminderParsers::formatRemaining) ?: "--" }
        val progress = "${formatCoins(entry.current.toDouble())}/${formatCoins(entry.max.toDouble())}"
        mobLine("${entry.mob} ${entry.tier}", progress, entry.maxed, rate?.let(::formatCoins), eta)
    }

    private fun previewLines(): List<HudLine> = listOf(mobLine("Ghost 15", "18,000/20,000", false, "2.7K", "45m"))

    private fun mobLine(label: String, progress: String, maxed: Boolean, rate: String?, eta: String?): HudLine {
        val counts = HudText.line(label, progress, if (maxed) HudText.GOOD else HudText.WARN)
        val stats = if (rate == null || eta == null) listOf(HudSpan(", ...", HudText.MUTED))
        else listOf(HudSpan(", $rate/h, ", HudText.MUTED), HudSpan(eta, HudText.AQUA))
        return HudLine(counts.spans + stats)
    }

    private fun menuBadge(stack: ItemStack): String? {
        val lore = SkyBlockItemUtil.metadata(stack).lore
        menuCache[stack]?.takeIf { it.lore === lore }?.let { return it.text }
        val text = BestiaryParser.menuProgress(lore.map(::stripFormatting))?.let { formatCoins(it.remaining.toDouble()) }
        menuCache[stack] = MenuBadge(lore, text)
        return text
    }

    private const val BADGE_SCALE = 0.6f
    private const val BADGE_COLOR = 0xFFFFAA00.toInt()
}

internal data class BestiaryEntry(val mob: String, val tier: Int, val current: Long, val max: Long) {
    val maxed: Boolean get() = current >= max
}

internal data class BestiaryMenuProgress(val current: Long, val needed: Long) {
    val remaining: Long get() = (needed - current).coerceAtLeast(0)
}

internal object BestiaryParser {
    private const val TAB_HEADER = "Bestiary:"
    private const val TAB_SCAN_LIMIT = 12
    private val tabEntry = Regex("""^(.+) (\d+|[IVXLC]+): ([\d,.]+[kKmM]?)/([\d,.]+[kKmM]?)$""")
    private val tierProgress = Regex("""^Progress to Tier [\dIVXLC]+: [\d.]+%$""")
    private val progressNumbers = Regex("""^([\d,.]+[kKmMbB]?)/([\d,.]+[kKmMbB]?)$""")

    fun tabEntries(lines: List<String>): List<BestiaryEntry> {
        val clean = lines.map(::stripFormatting)
        val header = clean.indexOfFirst { it.trim() == TAB_HEADER }
        if (header < 0) return emptyList()
        return clean.drop(header + 1).take(TAB_SCAN_LIMIT).takeWhile { it.isNotBlank() && it.first().isWhitespace() }
            .mapNotNull { tabEntry(it.trim()) }
    }

    fun tabEntry(line: String): BestiaryEntry? {
        val (mob, tierText, current, max) = tabEntry.matchEntire(line)?.destructured ?: return null
        val tier = tierText.toIntOrNull() ?: SkyBlockNumbers.parseRomanNumeral(tierText) ?: return null
        val currentKills = SkyBlockNumbers.parseCompactNumber(current)?.roundToLong() ?: return null
        val maxKills = SkyBlockNumbers.parseCompactNumber(max)?.roundToLong()?.takeIf { it > 0 } ?: return null
        return BestiaryEntry(mob.trim(), tier, currentKills, maxKills)
    }

    fun menuProgress(lore: List<String>): BestiaryMenuProgress? {
        for (index in 1 until lore.size) {
            if (!tierProgress.matches(lore[index - 1].trim())) continue
            val numbers = lore[index].trim().substringAfterLast(' ')
            val (current, needed) = progressNumbers.matchEntire(numbers)?.destructured ?: return null
            val currentKills = SkyBlockNumbers.parseCompactNumber(current)?.roundToLong() ?: return null
            val neededKills = SkyBlockNumbers.parseCompactNumber(needed)?.roundToLong()?.takeIf { it > 0 } ?: return null
            return BestiaryMenuProgress(currentKills, neededKills)
        }
        return null
    }
}

internal class BestiaryMobProgress(entry: BestiaryEntry, now: Long) {
    private data class Kills(val at: Long, val amount: Long)

    var entry: BestiaryEntry = entry
        private set
    var lastProgressAt: Long = now
        private set
    private val recent = ArrayDeque<Kills>()

    fun update(next: BestiaryEntry, now: Long) {
        val gained = when {
            next.tier != entry.tier -> 1L
            else -> next.current - entry.current
        }
        entry = next
        if (gained <= 0) return
        lastProgressAt = now
        recent.addLast(Kills(now, gained))
        prune(now)
    }

    fun killsInWindow(now: Long): Long {
        prune(now)
        return recent.sumOf(Kills::amount)
    }

    fun killsPerHour(now: Long): Double? {
        val kills = killsInWindow(now)
        if (kills < MIN_KILLS_FOR_RATE) return null
        val first = recent.first()
        val elapsed = (now - first.at).coerceAtLeast(MIN_ELAPSED_MS)
        return (kills - first.amount) * HOUR_MS.toDouble() / elapsed
    }

    fun millisToNextTier(now: Long): Long? {
        val rate = killsPerHour(now)?.takeIf { it > 0 } ?: return null
        val remaining = (entry.max - entry.current).coerceAtLeast(0)
        if (remaining == 0L) return null
        return (remaining / rate * HOUR_MS).roundToLong()
    }

    fun stale(now: Long): Boolean = now - lastProgressAt > INACTIVITY_MS

    private fun prune(now: Long) {
        while (recent.isNotEmpty() && now - recent.first().at > RATE_WINDOW_MS) recent.removeFirst()
    }

    companion object {
        const val INACTIVITY_MS = 120_000L
        const val RATE_WINDOW_MS = 300_000L
        const val MIN_KILLS_FOR_RATE = 10L
        private const val MIN_ELAPSED_MS = 1_000L
        private const val HOUR_MS = 3_600_000L
    }
}

internal class BestiaryProgressTracker {
    private val mobs = linkedMapOf<String, BestiaryMobProgress>()

    fun observe(entries: List<BestiaryEntry>, now: Long) {
        for (entry in entries) {
            if (entry.maxed) {
                mobs.remove(entry.mob)
                continue
            }
            val known = mobs[entry.mob]
            if (known == null) mobs[entry.mob] = BestiaryMobProgress(entry, now) else known.update(entry, now)
        }
        mobs.values.removeIf { it.stale(now) }
    }

    fun shown(now: Long, limit: Int): List<BestiaryMobProgress> = mobs.values
        .filter { !it.stale(now) && it.killsInWindow(now) > 0 }
        .sortedByDescending { it.killsInWindow(now) }
        .take(limit.coerceAtLeast(0))

    fun reset() = mobs.clear()
}
