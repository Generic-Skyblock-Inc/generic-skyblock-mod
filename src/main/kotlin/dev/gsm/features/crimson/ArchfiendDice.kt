package dev.gsm.features.crimson

import dev.gsm.GsmMod
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.features.fishing.DiceCounts
import dev.gsm.features.fishing.DiceTotals
import dev.gsm.features.fishing.FishingProfiles
import dev.gsm.ui.hud.HudItems
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.ClientFeedback
import dev.gsm.util.formatCoins
import dev.gsm.util.formatInteger
import dev.gsm.util.nowMs
import dev.gsm.util.stripFormatting

internal enum class DiceKind(val label: String, val itemId: String, val rollCost: Double, val sixPayout: Double) {
    ARCHFIEND("Archfiend Dice", "ARCHFIEND_DICE", 666_000.0, 15_000_000.0),
    HIGH_CLASS("High Class Archfiend Dice", "HIGH_CLASS_ARCHFIEND_DICE", 6_600_000.0, 100_000_000.0);

    val rollMessage = Regex("""Your ${Regex.escape(label)} rolled an? (\d)!.*""")
}

internal object DiceRolls {
    const val DYE_ID = "DYE_ARCHFIEND"
    private const val SIX = 6
    private const val SEVEN = 7

    data class Roll(val kind: DiceKind, val number: Int)

    fun parse(raw: String): Roll? {
        val text = stripFormatting(raw).trim()
        val kind = DiceKind.entries.firstOrNull { it.rollMessage.matches(text) } ?: return null
        val number = kind.rollMessage.matchEntire(text)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 1..7 } ?: return null
        return Roll(kind, number)
    }

    fun profit(roll: Roll, dicePrice: Double?, dyePrice: Double?): Double = when (roll.number) {
        SIX -> roll.kind.sixPayout - (dicePrice ?: 0.0) - roll.kind.rollCost
        SEVEN -> (dyePrice ?: 0.0) - (dicePrice ?: 0.0) - roll.kind.rollCost
        else -> -roll.kind.rollCost
    }

    fun record(counts: DiceCounts, roll: Roll, profit: Double) {
        counts.rolls++
        if (roll.number == SIX) counts.sixes++
        if (roll.number == SEVEN) counts.sevens++
        counts.profit += profit
    }

    fun counts(totals: DiceTotals, kind: DiceKind): DiceCounts = when (kind) {
        DiceKind.ARCHFIEND -> totals.archfiend
        DiceKind.HIGH_CLASS -> totals.highClass
    }
}

@GsmFeature
internal object ArchfiendDice : Feature("archfiend_dice", "Archfiend Dice", "archfiend dice profit", Category.CRIMSON) {
    private val view = dropdown("view", "Show", listOf(SESSION, TOTAL), SESSION)
    private val display = hud("tracker", "Archfiend Dice", HudBounds(x = 8f, y = 66f), listOf(
        "Archfiend Dice: 1,000 rolls, 10x 6, 5x 7", "Profit: 1.5M", "High Class Archfiend Dice: 100 rolls, 2x 6, 1x 7",
        "Profit: -500K", "Total: 1M",
    ))
    private val session = DiceTotals()
    private var rolledAt: Long? = null

    init {
        action("reset_session", "Reset Session", ::resetSession)
        GsmMod.events.subscribe<ServerDisconnectEvent> { resetSession() }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (!event.actionbar) DiceRolls.parse(event.plain)?.let(::rolled)
        }
        HudManager.registerLineHud(this, display, "Archfiend Dice", preview = ::previewLines, lines = ::lines)
    }

    private fun resetSession() {
        DiceKind.entries.forEach { kind -> DiceRolls.counts(session, kind).reset() }
        rolledAt = null
    }

    private fun rolled(roll: DiceRolls.Roll) {
        rolledAt = nowMs()
        val prices = GsmMod.prices.snapshot
        val profit = DiceRolls.profit(roll, prices.unitPrice(roll.kind.itemId), prices.unitPrice(DiceRolls.DYE_ID))
        DiceRolls.record(DiceRolls.counts(session, roll.kind), roll, profit)
        FishingProfiles.current()?.let { data ->
            DiceRolls.record(DiceRolls.counts(data.dice, roll.kind), roll, profit)
            FishingProfiles.save()
        }
        if (roll.number >= 6) ClientFeedback.sendClientMessage("rolled ${roll.number} on ${roll.kind.label.lowercase()}: ${signed(profit)}")
    }

    private fun lines(): List<HudLine> {
        if (!GsmMod.skyBlock.inSkyBlock || rolledAt?.let { nowMs() - it <= VISIBLE_MS } != true) return emptyList()
        val totals = if (view.value == TOTAL) FishingProfiles.current()?.dice ?: return emptyList() else session
        val rows = DiceKind.entries.map { it to DiceRolls.counts(totals, it) }.filter { it.second.rolls > 0 }
        if (rows.isEmpty()) return emptyList()
        return buildList {
            for ((kind, counts) in rows) {
                add(rollsLine(kind, counts.rolls, counts.sixes, counts.sevens))
                add(profitLine("Profit", counts.profit))
            }
            add(profitLine("Total", rows.sumOf { it.second.profit }))
        }
    }

    private fun previewLines(): List<HudLine> = listOf(
        rollsLine(DiceKind.ARCHFIEND, 1_000, 10, 5),
        profitLine("Profit", 1_500_000.0),
        rollsLine(DiceKind.HIGH_CLASS, 100, 2, 1),
        profitLine("Profit", -500_000.0),
        profitLine("Total", 1_000_000.0),
    )

    private fun rollsLine(kind: DiceKind, rolls: Int, sixes: Int, sevens: Int): HudLine = HudItems.line(
        kind.label,
        HudSpan(": ", HudText.LABEL), HudSpan("${formatInteger(rolls)} rolls", HudText.VALUE),
        HudSpan(", ", HudText.LABEL), HudSpan("${sixes}x 6", HudText.GOOD),
        HudSpan(", ", HudText.LABEL), HudSpan("${sevens}x 7", HudText.AQUA),
        id = kind.itemId,
    )

    internal fun profitLine(label: String, amount: Double): HudLine =
        HudText.line(label, signed(amount), if (amount < 0) HudText.BAD else HudText.COINS)

    private fun signed(amount: Double) = if (amount > 0) "+${formatCoins(amount)}" else formatCoins(amount)

    private const val SESSION = "session"
    private const val TOTAL = "total"
    private const val VISIBLE_MS = 300_000L
}
