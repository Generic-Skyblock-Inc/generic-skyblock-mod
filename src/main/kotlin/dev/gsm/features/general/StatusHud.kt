package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.SkyBlockTextUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.ui.hud.HudContent
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import java.text.NumberFormat
import java.util.Locale
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours

internal object StatusHud : Feature(
    "status_hud", "Status & Buffs HUD", "shows skyblock buffs, economy and system info", Category.GENERAL,
) {
    private val buffsHud = group("Buffs & Economy") { hud("buffs_hud", "Buffs & Economy", HudBounds(x = 8f, y = 24f)) }
    private val systemHud = group("System Info") {
        hud("system_hud", "System Info", HudBounds(x = 8f, y = -8f, anchor = HudAnchor.BOTTOM_LEFT))
    }
    private val showPurse = group("Buffs & Economy") { toggle("show_purse", "Show purse", true) }
    private val showBits = group("Buffs & Economy") { toggle("show_bits", "Show bits", true) }
    private val showCookie = group("Buffs & Economy") { toggle("show_cookie", "Show Booster Cookie", true) }
    private val showGodPot = group("Buffs & Economy") { toggle("show_god_pot", "Show God Potion", true) }
    private val showArea = group("Buffs & Economy") { toggle("show_area", "Show island and area", true) }
    private val showFps = group("System Info") { toggle("show_fps", "Show FPS", true) }
    private val showPing = group("System Info") { toggle("show_ping", "Show ping", true) }
    private val showCoords = group("System Info") { toggle("show_coords", "Show coordinates", true) }
    private val showFacing = group("System Info") { toggle("show_facing", "Show facing", true) }
    private val showTps = group("System Info") { toggle("show_tps", "Show client TPS", true) }

    private val purseFormat = NumberFormat.getNumberInstance(Locale.US).apply { maximumFractionDigits = 2 }
    private val bitsFormat = NumberFormat.getIntegerInstance(Locale.US)
    private val tpsFormat = NumberFormat.getNumberInstance(Locale.US).apply {
        minimumFractionDigits = 1
        maximumFractionDigits = 1
    }
    private val tps = ClientTpsTracker()
    private var status: PlayerStatusParser.Status? = null

    init {
        GsmMod.events.subscribe<SkyBlockTextUpdateEvent>(enabledCheck = { enabled }) { refreshStatus() }
        GsmMod.events.subscribe<WorldChangeEvent>(enabledCheck = { enabled }) { clear() }
        listen<ClientTickEvent>(GsmMod.events) {
            if (it.client.player == null || !showTps.value) tps.reset()
            else tps.tick(nowMs())
        }

        HudManager.registerCustomHud(this, buffsHud, ::renderBuffs)
        HudManager.registerCustomHud(this, systemHud, ::renderSystem)
    }

    override fun onEnable() = refreshStatus()

    override fun onDisable() = clear()

    private fun refreshStatus() {
        val state = GsmMod.skyBlock
        if (!state.inSkyBlock) {
            clear()
            return
        }
        status = PlayerStatusParser.parse(state.scoreboardLines, state.tabLines)
    }

    private fun clear() {
        status = null
        tps.reset()
    }

    private fun renderBuffs(preview: Boolean): HudContent? {
        val state = GsmMod.skyBlock
        if (!preview && !state.inSkyBlock) return null
        val lines = buildList {
            if (showPurse.value) {
                val purse = if (preview) 12_345_678.9 else state.purse ?: status?.purse
                add(line("Purse", purse?.let(purseFormat::format), HudText.YELLOW))
            }
            if (showBits.value) {
                val bits = if (preview) 2_450L else state.bits ?: status?.bits
                add(line("Bits", bits?.let(bitsFormat::format), HudText.AQUA))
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
                add(line("Area", location))
            }
        }
        return lines.takeIf { it.isNotEmpty() }?.let(::HudContent)
    }

    private fun renderSystem(preview: Boolean): HudContent? {
        if (!preview && !GsmMod.skyBlock.inSkyBlock) return null
        val client = Minecraft.getInstance()
        val player = client.player
        if (!preview && player == null) return null
        val lines = buildList {
            if (showFps.value) add(line("FPS", (if (preview) 144 else client.fps).toString()))
            if (showPing.value) {
                val ping = if (preview) 42 else player?.let { client.connection?.getPlayerInfo(it.uuid)?.latency }
                add(line("Ping", ping?.let { "$it ms" }))
            }
            if (showCoords.value) {
                val coords = if (preview) "-24 72 112" else player?.blockPosition()?.let { "${it.x} ${it.y} ${it.z}" }
                add(line("XYZ", coords))
            }
            if (showFacing.value) {
                val facing = if (preview) "North" else player?.direction?.getName()?.replaceFirstChar(Char::uppercase)
                add(line("Facing", facing))
            }
            if (showTps.value) {
                val rate = if (preview) 20.0 else tps.rate
                add(line("Client TPS", rate?.let(tpsFormat::format)))
            }
        }
        return lines.takeIf { it.isNotEmpty() }?.let(::HudContent)
    }

    private fun buffLine(label: String, buff: PlayerStatusParser.Buff?, warning: Duration): HudLine = when (buff) {
        null -> line(label, null)
        PlayerStatusParser.Buff.Inactive -> line(label, "Inactive", HudText.RED)
        is PlayerStatusParser.Buff.Active -> line(label, buff.text, if (buff.remaining < warning) HudText.RED else HudText.GREEN)
    }

    private fun line(label: String, value: String?, color: Int = HudText.WHITE): HudLine =
        HudLine(listOf(HudSpan("$label: ", HudText.GRAY), HudSpan(value ?: "Unknown", if (value == null) HudText.GRAY else color)))
}
