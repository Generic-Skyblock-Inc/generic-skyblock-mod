package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.SkyBlockTextUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.ui.hud.HudContent
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudText
import java.text.NumberFormat
import java.util.Locale
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours

@GsmFeature
internal object PurseAndBuffsHud : Feature(
    "purse_and_buffs_hud", "Purse and Buffs HUD", "purse, bits, buff timers and your area", Category.GENERAL,
) {
    private val display = hud("buffs_hud", "Purse and Buffs", HudBounds(x = 8f, y = 8f))
    private val showPurse = toggle("show_purse", "Show Purse", true)
    private val showBits = toggle("show_bits", "Show Bits", true)
    private val showCookie = toggle("show_cookie", "Show Booster Cookie", true)
    private val showGodPot = toggle("show_god_pot", "Show God Potion", true)
    private val showArea = toggle("show_area", "Show Island and Area", true)

    private val purseFormat = NumberFormat.getNumberInstance(Locale.US).apply { maximumFractionDigits = 2 }
    private val bitsFormat = NumberFormat.getIntegerInstance(Locale.US)
    private var status: PlayerStatusParser.Status? = null

    init {
        GsmMod.events.subscribe<SkyBlockTextUpdateEvent>(enabledCheck = { enabled }) { refreshStatus() }
        GsmMod.events.subscribe<WorldChangeEvent>(enabledCheck = { enabled }) { status = null }
        HudManager.registerCustomHud(this, display, ::render)
    }

    override fun onEnable() = refreshStatus()

    override fun onDisable() {
        status = null
    }

    private fun refreshStatus() {
        val state = GsmMod.skyBlock
        status = if (state.inSkyBlock) PlayerStatusParser.parse(state.scoreboardLines, state.tabLines) else null
    }

    private fun render(preview: Boolean): HudContent? {
        val state = GsmMod.skyBlock
        if (!preview && !state.inSkyBlock) return null
        val lines = buildList {
            if (showPurse.value) {
                val purse = if (preview) 12_345_678.9 else state.purse ?: status?.purse
                add(statusLine("Purse", purse?.let(purseFormat::format), HudText.COINS))
            }
            if (showBits.value) {
                val bits = if (preview) 2_450L else state.bits ?: status?.bits
                add(statusLine("Bits", bits?.let(bitsFormat::format), HudText.AQUA))
            }
            if (showCookie.value) {
                val cookie = if (preview) PlayerStatusParser.Buff.Active("2d 4h", 2.days + 4.hours) else status?.cookie
                add(buffLine("Booster Cookie", cookie, 1.days))
            }
            if (showGodPot.value) {
                val godPotion = if (preview) PlayerStatusParser.Buff.Active("8h", 8.hours) else status?.godPotion
                add(buffLine("God Potion", godPotion, 1.hours))
            }
            if (showArea.value) {
                val island = state.island.displayName
                val area = state.area
                val location = when {
                    preview -> "Hub / Village"
                    area == null || area == island -> island
                    state.island == SkyBlockIsland.UNKNOWN -> area
                    else -> "$island / $area"
                }
                add(statusLine("Area", location))
            }
        }
        return lines.takeIf { it.isNotEmpty() }?.let(::HudContent)
    }

    private fun buffLine(label: String, buff: PlayerStatusParser.Buff?, warning: Duration): HudLine = when (buff) {
        null -> statusLine(label, null)
        PlayerStatusParser.Buff.Inactive -> statusLine(label, "Inactive", HudText.BAD)
        is PlayerStatusParser.Buff.Active -> statusLine(label, buff.text, if (buff.remaining < warning) HudText.BAD else HudText.GOOD)
    }
}
