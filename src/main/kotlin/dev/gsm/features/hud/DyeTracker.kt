package dev.gsm.features.hud

import com.mojang.brigadier.arguments.LongArgumentType
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import dev.gsm.GsmMod
import dev.gsm.command.GsmCommand
import dev.gsm.command.literal
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ContainerClickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.features.combat.SlayerFight
import dev.gsm.features.combat.SlayerQuestLogic
import dev.gsm.features.fishing.FishingCatch
import dev.gsm.ui.hud.HudItems
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.ui.screen.ThemedListScreen
import dev.gsm.ui.skija.RoundedBoxes
import dev.gsm.ui.skija.UiTheme
import dev.gsm.ui.skija.roundedFill
import dev.gsm.util.ClientFeedback
import dev.gsm.util.formatInteger
import dev.gsm.util.stripFormatting
import net.fabricmc.fabric.api.client.command.v2.ClientCommands.argument
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.commands.SharedSuggestionProvider
import net.minecraft.sounds.SoundEvents
import java.util.Locale

@GsmFeature
internal object DyeTracker : Feature(
    "dye_tracker", "Dye Tracker", "dye rolls, effective odds and cumulative chance", Category.HUD,
) {
    private const val DEFAULT_SLAYER_TIER = 4

    private val showHud = toggle("show_hud", "Dye Tracker HUD", true)
    private val display = hud("hud", "Dye Tracker HUD", HudBounds(x = 8f, y = 240f), listOf(
        "Aquamarine Dye", "Rolls: 1,240", "Odds: 1 / 2.86M", "Chance: 0.04%",
    ), toggle = showHud)
    private val vincent2x = toggle("vincent_2x", "Vincent 2x Multiplier")
        .describedAs("doubles odds for the tracked dye")
    private val overbloom = toggle("overbloom", "Overbloom 1.5x Multiplier")
    private val manualMagicFind = slider("manual_magic_find", "Fallback Magic Find", 0.0, 0.0..600.0)
        .describedAs("used when magic find isnt in tab")

    private val store by lazy { DyeStore(GsmPaths.default.resolveFile(GsmPaths.default.dyesFile)).also(DyeStore::load) }
    private var tabMagicFind: Double? = null
    private var superpairsTier: Int? = null

    init {
        action("open_overview", "Open Dye Overview") { openScreen() }
        listen<TabListUpdateEvent>(GsmMod.events) { event ->
            tabMagicFind = DyeDropParser.tabMagicFind(event.lines)
        }
        GsmMod.events.subscribe<WorldChangeEvent> { clearSession() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clearSession() }
        listen<ContainerClickEvent>(GsmMod.events) {
            val screen = Minecraft.getInstance().gui.screen() ?: return@listen
            val title = stripFormatting(screen.title.string).trim()
            if (title.startsWith("Superpairs (")) {
                superpairsTier = DyeCatalog.byId.getValue("nadeshiko").tier(title.substringAfter('(').removeSuffix(")"))
            }
        }
        listen<FishingCatch>(GsmMod.events) { catch ->
            for ((id, tier) in DyeDropParser.fishingRolls(catch.creature)) {
                recordRoll(id, catch.quantity.toLong(), tier)
            }
        }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar || !GsmMod.skyBlock.inSkyBlock) return@listen
            val plain = event.plain
            val selfName = Minecraft.getInstance().player?.gameProfile?.name
            DyeDropParser.droppedDye(plain, selfName)?.let { dye ->
                if (dye.id == "nadeshiko") superpairsTier = null
                store.recordDrop(dye.id)
                store.save()
                PopupManager.banner(dye.displayName, "dye drop", HudText.GOLD, sound = SoundEvents.PLAYER_LEVELUP)
                return@listen
            }
            if (plain.trim() == "You claimed the Superpairs rewards!") {
                superpairsTier?.let { recordRoll("nadeshiko", 1L, it) }
                superpairsTier = null
                return@listen
            }
            val rollDyes = DyeDropParser.chatRollDyes(plain)
            if (rollDyes.isEmpty()) return@listen
            if (rollDyes.first() in DyeCatalog.slayerDyes.values) {
                resolveSlayerDye(rollDyes)?.let { recordRoll(it, 1L, questTier(it)) }
            } else {
                for (id in rollDyes) recordRoll(id, 1L, DyeDropParser.chatTier(id, plain))
            }
        }
        HudManager.registerLineHud(this, display, preview = ::previewLines, lines = ::hudLines)
    }

    override fun onEnable() {
        if (GsmMod.skyBlock.inSkyBlock) {
            tabMagicFind = DyeDropParser.tabMagicFind(GsmMod.skyBlock.tabLines)
        }
    }

    override fun onDisable() = clearSession()

    private fun clearSession() {
        tabMagicFind = null
        superpairsTier = null
    }

    internal fun currentMagicFind(): Double = tabMagicFind ?: manualMagicFind.value

    internal fun currentVincent2x(): Boolean = vincent2x.value

    internal fun currentOverbloom(): Boolean = overbloom.value

    internal fun pinnedDye(): DyeDefinition = DyeCatalog.byId[store.state.pinnedId] ?: DyeCatalog.entries.first()

    internal fun progress(id: String): DyeProgress = store.progress(id)

    internal fun pin(id: String) {
        store.pin(id)
        store.save()
    }

    internal fun reset(id: String?) {
        store.reset(id)
        store.save()
    }

    internal fun addManualRolls(id: String, count: Long) {
        recordRoll(id, count)
    }

    private fun resolveSlayerDye(candidates: List<String>): String? =
        SlayerFight.lastQuestFamily?.let(DyeCatalog.slayerDyes::get) ?: candidates.firstOrNull { it == store.state.pinnedId }

    private fun questTier(dyeId: String): Int? = SlayerFight.lastQuest
        ?.takeIf { DyeCatalog.slayerDyes[it.mob.family] == dyeId }?.let { SlayerQuestLogic.tier(it.title) }

    internal fun shownTier(dye: DyeDefinition): Int? {
        if (dye.tierDenominators.isEmpty()) return null
        val mostCommon = store.progress(dye.id).tierRolls.maxByOrNull { it.value }?.key
        return if (dye.activity == DyeActivity.SLAYER) questTier(dye.id) ?: mostCommon ?: DEFAULT_SLAYER_TIER
        else mostCommon ?: 1
    }

    private fun denominator(dye: DyeDefinition, tier: Int?): Double =
        DyeCatalog.effectiveDenominator(dye, currentMagicFind(), vincent2x.value, overbloom.value, tier)

    internal fun chance(dye: DyeDefinition): Double =
        DyeCatalog.chance(store.progress(dye.id)) { tier -> denominator(dye, tier) } * 100.0

    internal fun oddsValue(dye: DyeDefinition, tier: Int?, separator: String): String =
        "1$separator${DyeCatalog.formatDenominator(denominator(dye, tier))}"

    internal fun oddsText(dye: DyeDefinition, separator: String): String {
        val tier = shownTier(dye)
        val odds = oddsValue(dye, tier, separator)
        val label = tier?.let(dye::tierLabel) ?: return odds
        return "$odds ($label)"
    }

    private fun recordRoll(id: String, count: Long, tier: Int? = null) {
        if (count <= 0L) return
        store.addRolls(id, count, tier)
        store.save()
    }

    private fun hudLines(): List<HudLine> {
        if (!GsmMod.skyBlock.inSkyBlock) return emptyList()
        val dye = pinnedDye()
        val prog = store.progress(dye.id)
        val chance = chance(dye)
        return buildList {
            add(HudLine(listOf(HudSpan(dye.displayName, dye.color)), HudItems.icon(HudItems.idOf(dye.displayName))))
            add(HudText.line("Rolls", formatInteger(prog.rolls), HudText.VALUE))
            add(HudText.line("Odds", oddsText(dye, " / "), HudText.AQUA))
            add(HudText.line("Chance", "${"%.2f".format(Locale.US, chance)}%", if (chance >= 50.0) HudText.GOOD else HudText.COINS))
            if (prog.drops > 0) add(HudText.line("Drops", prog.drops.toString(), HudText.GOOD))
        }
    }

    private fun previewLines(): List<HudLine> = listOf(
        HudLine(listOf(HudSpan("Aquamarine Dye", 0xFF7FFFD4.toInt())), HudItems.icon(HudItems.idOf("Aquamarine Dye"))),
        HudText.line("Rolls", "1,240", HudText.VALUE),
        HudText.line("Odds", "1 / 2.86M", HudText.AQUA),
        HudText.line("Chance", "0.04%", HudText.COINS),
    )

    private fun openScreen() {
        val client = Minecraft.getInstance()
        client.execute { client.gui.setScreen(DyeOverviewScreen(client.gui.screen())) }
    }

    @GsmCommand
    fun command(): LiteralArgumentBuilder<FabricClientCommandSource> = literal("dyes", "opens the dye odds list")
        .executes {
            openScreen()
            1
        }
        .then(literal("pin", "picks the dye the tracker follows").then(argument("dye", StringArgumentType.greedyString())
            .suggests { _, builder -> SharedSuggestionProvider.suggest(DyeCatalog.entries.map { it.id }, builder) }
            .executes { ctx ->
                val target = DyeCatalog.find(StringArgumentType.getString(ctx, "dye"))
                if (target == null) {
                    ClientFeedback.sendClientMessage("unknown dye")
                    return@executes 0
                }
                pin(target.id)
                ClientFeedback.sendClientMessage("pinned ${target.displayName.lowercase()}")
                1
            }))
        .then(literal("add", "adds rolls to a dye by hand").then(argument("dye", StringArgumentType.word())
            .suggests { _, builder -> SharedSuggestionProvider.suggest(DyeCatalog.entries.map { it.id }, builder) }
            .then(argument("count", LongArgumentType.longArg(1L)).executes { ctx ->
                val target = DyeCatalog.find(StringArgumentType.getString(ctx, "dye")) ?: return@executes 0
                val count = LongArgumentType.getLong(ctx, "count")
                addManualRolls(target.id, count)
                ClientFeedback.sendClientMessage("added ${formatInteger(count)} rolls to ${target.displayName.lowercase()}")
                1
            })))
        .then(literal("reset", "resets rolls for the pinned dye")
            .executes {
                reset(pinnedDye().id)
                ClientFeedback.sendClientMessage("reset rolls for ${pinnedDye().displayName.lowercase()}")
                1
            }
            .then(literal("all", "resets rolls for every dye").executes {
                reset(null)
                ClientFeedback.sendClientMessage("reset all dye rolls")
                1
            }))
}

internal class DyeOverviewScreen(parent: Screen?) : ThemedListScreen("Dye Odds", parent) {
    private var rows: List<DyeDefinition> = DyeCatalog.entries
    private var scroll = 0.0

    override fun init() {
        addSearch("Search dye name or source", onChange = ::refresh)
        refresh()
    }

    private fun refresh() {
        val q = search.value.trim().lowercase()
        rows = if (q.isEmpty()) DyeCatalog.entries else DyeCatalog.entries.filter {
            q in it.displayName.lowercase() || q in it.id || q in it.source.lowercase() || q in it.activity.label
        }
        scroll = scroll.coerceIn(0.0, maxScroll())
    }

    private val statusY: Int get() = height - margin - font.lineHeight
    private val visibleRows: Int get() = ((statusY - listTop - 4) / ROW_HEIGHT).coerceAtLeast(1)

    private fun maxScroll() = (rows.size - visibleRows).coerceAtLeast(0).toDouble()

    override fun extractRenderState(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, delta: Float) {
        super.extractRenderState(graphics, mouseX, mouseY, delta)
        val pinnedId = DyeTracker.pinnedDye().id
        val mf = DyeTracker.currentMagicFind()
        val v2 = DyeTracker.currentVincent2x()
        val ob = DyeTracker.currentOverbloom()
        val chanceX = right - 6
        val oddsX = chanceX - CHANCE_WIDTH
        val rollsX = oddsX - ODDS_WIDTH
        for ((index, dye) in rows.drop(scroll.toInt()).take(visibleRows).withIndex()) {
            val y = listTop + index * ROW_HEIGHT
            val hovered = mouseY in y until y + ROW_HEIGHT && mouseX in margin until right
            val pinned = dye.id == pinnedId
            if (hovered || pinned) {
                graphics.roundedFill(margin, y, right, y + ROW_HEIGHT, if (hovered) UiTheme.hover else UiTheme.selected, RoundedBoxes.CONTROL_RADIUS)
            }
            graphics.roundedFill(margin + 5, y + 6, margin + 15, y + ROW_HEIGHT - 6, dye.color, RoundedBoxes.CONTROL_RADIUS)

            val rolls = DyeTracker.progress(dye.id).rolls
            val chance = DyeTracker.chance(dye)
            val textWidth = (rollsX - ROLLS_WIDTH - margin - 24).coerceAtLeast(0)
            graphics.text(font, font.plainSubstrByWidth(dye.displayName, textWidth), margin + 22, y + 2, UiTheme.readable(dye.color), false)
            val detail = if (pinned) "Pinned, ${dye.source}" else dye.source
            graphics.text(font, font.plainSubstrByWidth(detail, textWidth), margin + 22, y + 11, UiTheme.muted, false)
            textRight(graphics, "${formatInteger(rolls)} rolls", rollsX, y + 6, UiTheme.secondary)
            if (dye.tierNames.isEmpty()) {
                textRight(graphics, DyeTracker.oddsText(dye, "/"), oddsX, y + 6, UiTheme.secondary)
            } else {
                val tier = DyeTracker.shownTier(dye)
                textRight(graphics, DyeTracker.oddsValue(dye, tier, "/"), oddsX, y + 2, UiTheme.secondary)
                textRight(graphics, tier?.let(dye::tierLabel).orEmpty(), oddsX, y + 11, UiTheme.muted)
            }
            textRight(graphics, "${"%.2f".format(Locale.US, chance)}%", chanceX, y + 6, UiTheme.text)
        }
        if (rows.isEmpty()) graphics.centeredText(font, "no matches", width / 2, height / 2, UiTheme.muted)
        val mods = buildList {
            add("${"%.0f".format(Locale.US, mf)} magic find")
            if (v2) add("vincent 2x")
            if (ob) add("overbloom 1.5x")
            add("click a dye to pin it to the hud")
        }.joinToString(", ")
        graphics.text(font, mods, margin, statusY, UiTheme.muted, false)
    }

    private fun textRight(graphics: GuiGraphicsExtractor, text: String, x: Int, y: Int, color: Int) =
        graphics.text(font, text, x - font.width(text), y, color, false)

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        if (super.mouseClicked(event, doubleClick)) return true
        val index = ((event.y() - listTop) / ROW_HEIGHT).toInt()
        if (event.y() < listTop || index !in 0 until visibleRows) return false
        val dye = rows.getOrNull(scroll.toInt() + index) ?: return false
        DyeTracker.pin(dye.id)
        ClientFeedback.sendClientMessage("pinned ${dye.displayName.lowercase()}")
        return true
    }

    override fun mouseScrolled(mouseX: Double, mouseY: Double, horizontal: Double, vertical: Double): Boolean {
        scroll = (scroll - vertical * 2.0).coerceIn(0.0, maxScroll())
        return true
    }

    private companion object {
        const val ROW_HEIGHT = 22
        const val ROLLS_WIDTH = 75
        const val ODDS_WIDTH = 75
        const val CHANCE_WIDTH = 50
    }
}
