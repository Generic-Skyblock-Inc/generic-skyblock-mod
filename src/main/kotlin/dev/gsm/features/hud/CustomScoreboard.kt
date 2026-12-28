package dev.gsm.features.hud

import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.event.ScoreboardUpdateEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.events.Mayor
import dev.gsm.features.events.MayorLogic
import dev.gsm.features.hud.scoreboard.MaxwellData
import dev.gsm.features.hud.scoreboard.MaxwellFile
import dev.gsm.features.hud.scoreboard.MaxwellParser
import dev.gsm.features.hud.scoreboard.MayorInfo
import dev.gsm.features.hud.scoreboard.NumberDisplay
import dev.gsm.features.hud.scoreboard.NumberFormatStyle
import dev.gsm.features.hud.scoreboard.PartyTracker
import dev.gsm.features.hud.scoreboard.QuiverReader
import dev.gsm.features.hud.scoreboard.QuiverStatus
import dev.gsm.features.hud.scoreboard.ScoreboardAlign
import dev.gsm.features.hud.scoreboard.ScoreboardData
import dev.gsm.features.hud.scoreboard.ScoreboardFrame
import dev.gsm.features.hud.scoreboard.ScoreboardLayout
import dev.gsm.features.hud.scoreboard.ScoreboardLines
import dev.gsm.features.hud.scoreboard.ScoreboardOptions
import dev.gsm.features.hud.scoreboard.ScoreboardOrder
import dev.gsm.features.hud.scoreboard.ScoreboardPrefix
import dev.gsm.features.hud.scoreboard.ScoreboardRow
import dev.gsm.features.hud.scoreboard.ScoreboardTabData
import dev.gsm.features.hud.scoreboard.SlayerStats
import dev.gsm.features.hud.scoreboard.SlayerStatsTracker
import dev.gsm.ui.hud.HudContent
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudRect
import dev.gsm.ui.hud.HudSize
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudStyle
import dev.gsm.ui.hud.SkijaHudText
import dev.gsm.ui.skija.UiTheme
import dev.gsm.ui.skija.roundedFill
import dev.gsm.ui.skija.roundedOutline
import dev.gsm.util.InputUtil
import dev.gsm.util.chestSlots
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.ChatScreen
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.locale.Language
import net.minecraft.network.chat.Component
import net.minecraft.util.ARGB
import org.slf4j.LoggerFactory
import java.io.IOException
import kotlin.math.ceil
import java.time.LocalTime
import java.time.temporal.ChronoUnit

@GsmFeature
internal object CustomScoreboard : Feature(
    "custom_scoreboard", "Custom Scoreboard", "customize the sidebar", Category.HUD,
) {
    private const val QUIVER_SLOT = 8
    private const val SCAN_INTERVAL_TICKS = 10
    private const val DIMMED_ALPHA = 0x55

    private val display = hud("hud", "Custom Scoreboard", HudBounds(x = -4f, y = 0f, anchor = HudAnchor.CENTER_RIGHT))
    private val entries = multiSelect("entries", "Entries", ScoreboardEntry.entries.map { it.label },
        ScoreboardEntry.entries.filter { it.shownByDefault }.mapTo(linkedSetOf()) { it.label })
    private val order = text("order", "Line Order").describedAs("comma separated entries")
    private val customTitle = text("custom_title", "Custom Title").describedAs("use & for colors")
    private val compactPurse = toggle("compact_purse", "Compact Purse", visibleWhen = { shows(ScoreboardEntry.PURSE) })
    private val gaps = toggle("gaps", "Gaps Between Groups", true)
    private val hideVanilla = toggle("hide_vanilla", "Hide Vanilla Sidebar", true)

    private val numberFormat = group("Numbers") {
        dropdown("number_format", "Number Format", NumberFormatStyle.entries.map { it.label }, NumberFormatStyle.LONG.label)
    }
    private val numberDisplay = group("Numbers") {
        dropdown("number_display", "Number Style", NumberDisplay.entries.map { it.label }, NumberDisplay.LABEL_FIRST.label)
    }
    private val hideZero = group("Numbers") { toggle("hide_zero", "Hide Zero Values") }

    private val time24h = group("Lines") { toggle("time_24h", "24h IRL Time", visibleWhen = { shows(ScoreboardEntry.IRL_TIME) }) }
    private val profileName = group("Lines") {
        toggle("profile_name", "Profile Name Instead of Type", visibleWhen = { shows(ScoreboardEntry.PROFILE) })
    }
    private val magicalPower = group("Lines") {
        toggle("magical_power", "Magical Power Next to Power", true) { shows(ScoreboardEntry.MAXWELL_POWER) }
    }
    private val arrowPercent = group("Lines") {
        toggle("arrow_percent", "Arrows as Percent", visibleWhen = { shows(ScoreboardEntry.QUIVER) })
    }
    private val mayorDetails = group("Lines") {
        multiSelect("mayor_details", "Mayor Details", MayorDetail.entries.map(MayorDetail::label),
            MayorDetail.entries.mapTo(linkedSetOf(), MayorDetail::label)) { shows(ScoreboardEntry.MAYOR) }
    }
    private val partyEverywhere = group("Lines") {
        toggle("party_everywhere", "Party Everywhere", true) { shows(ScoreboardEntry.PARTY) }
            .describedAs("otherwise limited to dungeon hub, crimson and mines")
    }
    private val partyLimit = group("Lines") { slider("party_limit", "Max Party Members", 5.0, 1.0..10.0) { shows(ScoreboardEntry.PARTY) } }

    private val background = group("Appearance") { toggle("background", "Background") }
    private val backgroundColor = group("Appearance") {
        color("background_color", "Background Color", 0x80000000.toInt(), visibleWhen = { background.value })
    }
    private val outline = group("Appearance") { toggle("outline", "Outline") }
    private val outlineColor = group("Appearance") {
        color("outline_color", "Outline Color", 0xFF32A1DB.toInt(), visibleWhen = { outline.value })
    }
    private val padding = group("Appearance") { slider("padding", "Padding", 2.0, 0.0..10.0) }
    private val titleAlign = group("Appearance") {
        dropdown("title_align", "Title Alignment", ScoreboardAlign.entries.map { it.label }, ScoreboardAlign.CENTER.label)
    }
    private val lineAlign = group("Appearance") {
        dropdown("line_align", "Line Alignment", ScoreboardAlign.entries.map { it.label }, ScoreboardAlign.LEFT.label)
    }

    private val hideWhen = group("Visibility") {
        multiSelect("hide_when", "Hide When", ScoreboardCover.entries.map(ScoreboardCover::label))
            .describedAs("by default inverts the rest so holding tab shows it")
    }
    private val toggleKey = group("Visibility") { keybind("toggle_key", "Show or Hide Key") }

    private val prefixes = group("Prefixes") {
        ScoreboardPrefix.entries.associateWith { prefix ->
            text("prefix_${prefix.id}", prefix.default) { shows(prefix.entry) }.describedAs("blank keeps ${prefix.default}, & for colors")
        }
    }

    private data class Appearance(val background: Int?, val outline: Int?)

    private data class RenderKey(
        val rows: List<ScoreboardRow>, val frame: ScoreboardFrame, val appearance: Appearance,
        val font: Font, val style: HudStyle, val language: Language, val configRevision: Long,
    )

    private val logger = LoggerFactory.getLogger("GSM Custom Scoreboard")
    private val maxwellFile by lazy { MaxwellFile(with(GsmPaths.default) { resolveFile(scoreboardMaxwellFile) }) }
    private val party = PartyTracker()
    private val slayerStats = SlayerStatsTracker()
    private val previewData = ScoreboardData(
        board = ScoreboardParser.parse("SKYBLOCK", listOf(
            "11/29/26 m12AB", "", "Late Winter 12th", "§79:40pm §e☀", "§7⏣ §bVillage", "",
            "Purse: 12,345,678", "Bits: 2,450", "Copper: 1,204", "", "Objective", "§eTalk to the Elizabeth", "",
            "Slayer Quest", "§5Revenant Horror IV", "§7(§e1,234§7/§c2,400§7) Combat XP", "", "www.hypixel.net",
        )),
        tab = ScoreboardTabData(
            profileName = "Apple", skyblockLevel = 287, skyblockXp = 26, bank = "1.2B", gems = "1,240", soulflow = "761",
            pet = "§7[Lvl 100] §6Golden Dragon", petProgress = "MAX LEVEL",
        ),
        island = SkyBlockIsland.HUB,
        irlTime = LocalTime.of(21, 40),
        mayor = MayorInfo("Diana", listOf("Mythological Ritual", "Pet XP Buff"), "Paul", listOf("EZPZ"), 4 * 86_400_000L),
        party = PartyTracker.Party("hannibal2", listOf("hannibal2", "Moulberry", "Empa_")),
        quiver = QuiverStatus("Flint Arrow", 2_304),
        maxwell = MaxwellData("Sighted", 1_263, listOf(MaxwellData.Tuning("❁", "34", "Strength"), MaxwellData.Tuning("✎", "20", "Intelligence"))),
        slayerStats = SlayerStats(7, "12,345", "4,500"),
    )

    private var board: ScoreboardParser.Board? = null
    private var tab = ScoreboardTabData()
    private var quiver: QuiverStatus? = null
    private var maxwell: MaxwellData? = null
    private var maxwellKey: String? = null
    private var maxwellProfiles: MutableMap<String, MaxwellData>? = null
    private var maxwellUnreadable = false
    private var ticks = 0
    private var lastInput: Pair<ScoreboardData, ScoreboardOptions>? = null
    private var rows: List<ScoreboardRow> = emptyList()
    private var renderKey: RenderKey? = null
    private var renderContent: HudContent? = null
    private var hiddenByKey = false

    init {
        listen<KeyPressEvent>(GsmMod.events) { event ->
            if (event.consumed || Minecraft.getInstance().gui.screen() != null || !InputUtil.matchesKey(toggleKey.value, event.key)) {
                return@listen
            }
            hiddenByKey = !hiddenByKey
            event.consume()
        }
        listen<ScoreboardUpdateEvent>(GsmMod.events) { board = ScoreboardParser.parse(it.title, it.styledLines) }
        listen<TabListUpdateEvent>(GsmMod.events) { readTab(it.styledLines) }
        listen<ChatMessageEvent>(GsmMod.events) { if (!it.actionbar) onChat(it.plain) }
        listen<ClientTickEvent>(GsmMod.events) { onTick(it.client) }
        GsmMod.events.subscribe<WorldChangeEvent> {
            board = null
            rows = emptyList()
            lastInput = null
            quiver = null
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> {
            party.reset()
            slayerStats.reset()
            tab = ScoreboardTabData()
        }
        HudManager.registerSidebarHud(this, display) { preview ->
            when {
                preview -> {
                    if (GsmMod.skyBlock.inSkyBlock && board != null) {
                        refresh()
                        if (rows.isNotEmpty()) return@registerSidebarHud render(rows)
                    }
                    render(ScoreboardLines.rows(previewData, options()))
                }
                !GsmMod.skyBlock.inSkyBlock || board == null || hiddenByScreen() -> null
                else -> render(rows)
            }
        }
        HudElementRegistry.replaceElement(VanillaHudElements.SCOREBOARD) { vanilla ->
            HudElement { graphics, delta -> if (!hidesVanilla()) vanilla.extractRenderState(graphics, delta) }
        }
    }

    override fun onDisable() {
        hiddenByKey = false
        board = null
        rows = emptyList()
        lastInput = null
        renderKey = null
        renderContent = null
    }

    override fun onEnable() {
        val state = GsmMod.skyBlock
        if (!state.inSkyBlock) return
        if (shows(ScoreboardEntry.MAYOR)) Mayor.refreshData()
        board = ScoreboardParser.parse("SKYBLOCK", state.styledScoreboardLines)
        readTab(state.styledTabLines)
        refresh()
    }

    private fun hidesVanilla(): Boolean =
        enabled && GsmMod.skyBlock.inSkyBlock && (hiddenByKey || hideVanilla.value && board != null && rows.isNotEmpty())

    private fun shows(entry: ScoreboardEntry): Boolean = entry.label in entries.value

    private fun hiddenByScreen(): Boolean {
        val client = Minecraft.getInstance()
        return isScoreboardHidden(
            hideWhen.value,
            hiddenByKey,
            chatOpen = client.gui.screen() is ChatScreen,
            f3Open = client.debugEntries.isOverlayVisible,
            tabHeld = client.options.keyPlayerList.isDown,
        )
    }

    private fun readTab(lines: List<String>) {
        tab = ScoreboardTabData.parse(lines)
        syncMaxwellProfile()
    }

    private fun onChat(plain: String) {
        Minecraft.getInstance().player?.scoreboardName?.let { party.onChat(plain, it) }
        slayerStats.onChat(plain, SlayerStatsTracker.family(board?.get(ScoreboardEntry.SLAYER).orEmpty()))
        MaxwellParser.chatPower(plain)?.let { power -> updateMaxwell((maxwell ?: MaxwellData()).copy(power = power)) }
    }

    private fun onTick(client: Minecraft) {
        if (!GsmMod.skyBlock.inSkyBlock) return
        if (shows(ScoreboardEntry.MAYOR)) Mayor.refreshData()
        if (ticks++ % SCAN_INTERVAL_TICKS == 0) {
            quiver = client.player?.inventory?.getItem(QUIVER_SLOT)?.let { QuiverReader.read(SkyBlockItemUtil.metadata(it).lore) }
            (client.gui.screen() as? AbstractContainerScreen<*>)?.let(::readContainer)
        }
        refresh()
    }

    private fun readContainer(screen: AbstractContainerScreen<*>) {
        val title = screen.title.string
        if (!MaxwellParser.readsScreen(title)) return
        val items = screen.chestSlots().filter { it.hasItem() }.map { slot ->
            val metadata = SkyBlockItemUtil.metadata(slot.item)
            MaxwellParser.Item(metadata.displayName, metadata.lore)
        }
        MaxwellParser.container(title, items, maxwell ?: MaxwellData())?.let(::updateMaxwell)
    }

    private fun refresh() {
        val current = board ?: return
        val input = data(current) to options()
        if (input == lastInput) return
        lastInput = input
        rows = ScoreboardLines.rows(input.first, input.second)
    }

    private fun data(board: ScoreboardParser.Board): ScoreboardData {
        val family = SlayerStatsTracker.family(board[ScoreboardEntry.SLAYER])
        return ScoreboardData(
            board = board,
            tab = tab,
            island = GsmMod.skyBlock.island,
            irlTime = LocalTime.now().truncatedTo(ChronoUnit.MINUTES),
            mayor = mayorInfo(),
            party = party.party,
            quiver = quiver,
            maxwell = maxwell,
            slayerStats = slayerStats.stats(family),
        )
    }

    private fun mayorInfo(): MayorInfo? {
        val snapshot = Mayor.currentSnapshot ?: return null
        val now = System.currentTimeMillis()
        val remaining = (MayorLogic.termEndsAt(now) - now) / 1000 * 1000
        return MayorInfo(snapshot.mayor.name, snapshot.mayor.perks, snapshot.minister?.name,
            snapshot.minister?.perks.orEmpty(), remaining)
    }

    private fun options(): ScoreboardOptions {
        val selected = entries.value
        return ScoreboardOptions(
            shown = ScoreboardEntry.entries.filterTo(mutableSetOf()) { it.label in selected },
            compactPurse = compactPurse.value,
            gaps = gaps.value,
            customTitle = customTitle.value,
            order = ScoreboardOrder.parse(order.value),
            numberFormat = NumberFormatStyle.entries.first { it.label == numberFormat.value },
            numberDisplay = NumberDisplay.entries.first { it.label == numberDisplay.value },
            hideZero = hideZero.value,
            prefixes = prefixes.mapValues { it.value.value },
            time24h = time24h.value,
            profileName = profileName.value,
            magicalPower = magicalPower.value,
            arrowPercent = arrowPercent.value,
            mayorTimer = MayorDetail.TIMER.label in mayorDetails.value,
            mayorPerks = MayorDetail.PERKS.label in mayorDetails.value,
            minister = MayorDetail.MINISTER.label in mayorDetails.value,
            partyEverywhere = partyEverywhere.value,
            partyLimit = partyLimit.value.toInt(),
        )
    }

    private fun render(rows: List<ScoreboardRow>): HudContent? {
        if (rows.isEmpty()) return null
        val client = Minecraft.getInstance()
        val style = HudManager.style()
        val frame = ScoreboardFrame(
            padding.value.toInt().coerceAtLeast(if (outline.value || style.shadow) 1 else 0),
            ScoreboardAlign.entries.first { it.label == titleAlign.value },
            ScoreboardAlign.entries.first { it.label == lineAlign.value },
        )
        val appearance = Appearance(backgroundColor.value.takeIf { background.value }, outlineColor.value.takeIf { outline.value })
        val key = RenderKey(rows, frame, appearance, client.font, style, Language.getInstance(), GsmMod.features.configRevision)
        if (key == renderKey) return renderContent
        val font = client.font
        val layout = ScoreboardLayout.layout(rows, frame) {
            val component = style.component(it)
            if (style.usesVectorFont) ceil(SkijaHudText.measureVectorWidth(component, style.menuFont)).toInt()
            else font.width(component)
        }
        val texts = layout.spans.map { style.component(it.span.text) }
        val content = HudContent(emptyList(), HudSize(layout.width.toFloat(), layout.height.toFloat())) { graphics, rect, scale, dimmed ->
            val outline = appearance.outline?.let { if (dimmed) ARGB.color(ARGB.alpha(it) * DIMMED_ALPHA / 255, it) else it }
            if (style.usesVectorFont) {
                val spans = layout.spans.mapIndexed { index, placed ->
                    val color = textColor(placed.span, dimmed)
                    SkijaHudText.ScoreboardSpan(texts[index], placed.x.toFloat(), placed.y.toFloat(), color)
                }
                SkijaHudText.renderScoreboard(graphics, rect, scale, layout.width, layout.height, appearance.background, outline, spans, style, dimmed)
            } else {
                draw(graphics, font, rect, scale, dimmed, layout, texts, appearance.copy(outline = outline), style.shadow)
            }
        }
        renderKey = key
        renderContent = content
        return content
    }

    private fun draw(
        graphics: GuiGraphicsExtractor, font: Font, rect: HudRect, scale: Float, dimmed: Boolean,
        layout: ScoreboardLayout.Layout, texts: List<Component>, appearance: Appearance, shadow: Boolean,
    ) {
        val pose = graphics.pose()
        pose.pushMatrix()
        try {
            pose.translate(rect.x, rect.y)
            pose.scale(scale, scale)
            if (!dimmed) appearance.background?.let { graphics.roundedFill(0, 0, layout.width, layout.height, it) }
            appearance.outline?.let { graphics.roundedOutline(0, 0, layout.width, layout.height, it) }
            layout.spans.forEachIndexed { index, placed ->
                val color = textColor(placed.span, dimmed)
                graphics.text(font, texts[index], placed.x, placed.y, color, shadow)
            }
        } finally {
            pose.popMatrix()
        }
    }

    private fun textColor(span: HudSpan, dimmed: Boolean): Int {
        val readable = UiTheme.readable(span.color)
        return if (dimmed) ARGB.color(DIMMED_ALPHA, readable) else readable
    }

    private fun syncMaxwellProfile() {
        val key = maxwellProfileKey()
        if (key == maxwellKey) return
        maxwellKey = key
        maxwell = key?.let { storedMaxwell()?.get(it) }
    }

    private fun updateMaxwell(next: MaxwellData) {
        if (next == maxwell) return
        maxwell = next
        val key = maxwellKey ?: return
        val stored = storedMaxwell() ?: return
        stored[key] = next
        try {
            maxwellFile.save(stored)
        } catch (error: IOException) {
            logger.warn("Could not save maxwell data", error)
        }
    }

    private fun storedMaxwell(): MutableMap<String, MaxwellData>? {
        maxwellProfiles?.let { return it }
        if (maxwellUnreadable) return null
        return try {
            maxwellFile.load().toMutableMap().also { maxwellProfiles = it }
        } catch (error: Exception) {
            if (error !is IOException && error !is IllegalArgumentException) throw error
            logger.warn("Could not read maxwell data", error)
            maxwellUnreadable = true
            null
        }
    }

    private fun maxwellProfileKey(): String? {
        val profile = tab.profileName ?: return null
        val player = Minecraft.getInstance().player ?: return null
        return "${player.uuid}/$profile"
    }
}

internal enum class MayorDetail(val label: String) {
    TIMER("Timer"),
    PERKS("Perks"),
    MINISTER("Minister"),
}

internal enum class ScoreboardCover(val label: String) {
    BY_DEFAULT("By Default"),
    CHAT("Chat Open"),
    F3("F3 Open"),
    TAB("Tab Held"),
}

internal fun isScoreboardHidden(
    covers: Set<String>, toggledByKey: Boolean, chatOpen: Boolean, f3Open: Boolean, tabHeld: Boolean,
): Boolean {
    val coverActive = (ScoreboardCover.CHAT.label in covers && chatOpen) ||
        (ScoreboardCover.F3.label in covers && f3Open) ||
        (ScoreboardCover.TAB.label in covers && tabHeld)
    return if (ScoreboardCover.BY_DEFAULT.label in covers) {
        !(coverActive || toggledByKey)
    } else {
        toggledByKey || coverActive
    }
}
