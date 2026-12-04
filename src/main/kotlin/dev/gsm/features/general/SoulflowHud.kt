package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudText
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.stripFormatting
import java.text.NumberFormat
import java.util.Locale

@GsmFeature
internal object SoulflowHud : Feature("soulflow_hud", "Soulflow HUD", "soulflow from the tab list", Category.GENERAL) {
    private val hud = hud("soulflow_hud", "Soulflow", HudBounds(x = -8f, y = -40f, anchor = HudAnchor.BOTTOM_RIGHT),
        listOf("soulflow: 12,345"))
    private var amount: Long? = null
    private val numbers = NumberFormat.getIntegerInstance(Locale.US)

    init {
        listen<TabListUpdateEvent>(GsmMod.events) { event ->
            SoulflowParser.amount(event.lines)?.let { amount = it }
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> { amount = null }
        HudManager.registerLineHud(this, hud, preview = { listOf(soulflowLine(12_345)) }) {
            val shown = amount
            if (shown == null || !GsmMod.skyBlock.inSkyBlock) emptyList() else listOf(soulflowLine(shown))
        }
    }

    private fun soulflowLine(amount: Long): HudLine = HudText.line("soulflow", numbers.format(amount), SOULFLOW_COLOR)

    private const val SOULFLOW_COLOR = 0xFF00AAAA.toInt()

    override fun onDisable() {
        amount = null
    }
}

internal object SoulflowParser {
    private val soulflowLine = Regex("""^Soulflow: ([\d,]+)""")

    fun amount(lines: List<String>): Long? = lines.firstNotNullOfOrNull { line ->
        soulflowLine.find(stripFormatting(line).trim())?.groupValues?.get(1)?.let(SkyBlockNumbers::parseGroupedLong)
    }
}
