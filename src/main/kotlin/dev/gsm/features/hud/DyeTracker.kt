package dev.gsm.features.hud

import com.mojang.blaze3d.platform.InputConstants
import com.mojang.brigadier.arguments.LongArgumentType
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import dev.gsm.GsmMod
import dev.gsm.command.GsmCommand
import dev.gsm.command.literal
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.combat.SlayerBossLogic
import dev.gsm.features.combat.SlayerFight
import dev.gsm.features.fishing.FishingCatch
import dev.gsm.features.fishing.TrophyFishLogic
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.skija.RoundedBoxes
import dev.gsm.ui.skija.roundedFill
import dev.gsm.util.ClientFeedback
import dev.gsm.util.formatInteger
import net.fabricmc.fabric.api.client.command.v2.ClientCommands.argument
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.EditBox
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.commands.SharedSuggestionProvider
import net.minecraft.network.chat.Component
import net.minecraft.sounds.SoundEvents
import java.util.Locale

@GsmFeature
internal object DyeTracker : Feature(
    "dye_tracker", "Dye Tracker", "dye rolls, effective odds and cumulative chance", Category.HUD,
) {
    private val showHud = toggle("show_hud", "Dye Tracker HUD", true)
    private val display = hud("hud", "Dye Tracker HUD", HudBounds(x = 8f, y = 240f), listOf(
        "Aquamarine Dye", "rolls: 1,240", "odds: 1 / 2.86M", "chance: 0.04%",
    ), toggle = showHud)
    private val vincent2x = toggle("vincent_2x", "Vincent 2x Multiplier")
        .describedAs("doubles odds for the tracked dye")
    private val overbloom = toggle("overbloom", "Overbloom 1.5x Multiplier")
    private val manualMagicFind = slider("manual_magic_find", "Fallback Magic Find", 0.0, 0.0..600.0)
        .describedAs("used when magic find isnt in tab")

    private val store by lazy { DyeStore(GsmPaths.default.resolveFile(GsmPaths.default.dyesFile)).also(DyeStore::load) }
    private var tabMagicFind: Double? = null

    init {
        action("open_overview", "Open Dye Overview") { openScreen() }
        listen<TabListUpdateEvent>(GsmMod.events) { event ->
            tabMagicFind = DyeDropParser.tabMagicFind(event.lines)
        }
        GsmMod.events.subscribe<WorldChangeEvent> { tabMagicFind = null }
        GsmMod.events.subscribe<ServerDisconnectEvent> { tabMagicFind = null }
        listen<FishingCatch>(GsmMod.events) { catch ->
            val island = GsmMod.skyBlock.island
            val dyeId = when (island) {
                SkyBlockIsland.CRIMSON_ISLE -> "carmine"
                SkyBlockIsland.JERRYS_WORKSHOP -> "iceberg"
                else -> "aquamarine"
            }
            recordRoll(dyeId, catch.quantity.toLong())
        }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar || !GsmMod.skyBlock.inSkyBlock) return@listen
            val plain = event.plain
            val selfName = Minecraft.getInstance().player?.gameProfile?.name
            DyeDropParser.droppedDye(plain, selfName)?.let { dye ->
                store.recordDrop(dye.id)
                store.save()
                ClientFeedback.sendTitle(dye.displayName.lowercase(), "dye drop", ChatFormatting.LIGHT_PURPLE)
                ClientFeedback.playSound(SoundEvents.PLAYER_LEVELUP)
                return@listen
            }
            if (TrophyFishLogic.catch(plain) != null) {
                recordRoll("nadeshiko", 1L)
                return@listen
            }
            val rollDyes = DyeDropParser.chatRollDyes(plain)
            if (rollDyes.isNotEmpty()) {
                val target = if (rollDyes.size == 1) rollDyes.first() else resolveSlayerDye(rollDyes)
                if (target != null) recordRoll(target, 1L)
            }
        }
        HudManager.registerLineHud(this, display, preview = ::previewLines, lines = ::hudLines)
    }

    override fun onEnable() {
        if (GsmMod.skyBlock.inSkyBlock) {
            tabMagicFind = DyeDropParser.tabMagicFind(GsmMod.skyBlock.tabLines)
        }
    }

    override fun onDisable() {
        tabMagicFind = null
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

    private fun resolveSlayerDye(candidates: List<String>): String? {
        val family = SlayerFight.lastQuestFamily
        if (family != null) {
            return when (family) {
                SlayerBossLogic.Family.REVENANT -> "matcha"
                SlayerBossLogic.Family.TARANTULA -> "brick_red"
                SlayerBossLogic.Family.VOIDGLOOM -> "byzantium"
                SlayerBossLogic.Family.BLOODFIEND -> "sangria"
                else -> null
            }
        }
        return candidates.firstOrNull { it == store.state.pinnedId }
    }

    private fun recordRoll(id: String, count: Long) {
        if (count <= 0L) return
        store.addRolls(id, count)
        store.save()
    }

    private fun hudLines(): List<HudLine> {
        if (!GsmMod.skyBlock.inSkyBlock) return emptyList()
        val dye = pinnedDye()
        val prog = store.progress(dye.id)
        val eff = DyeCatalog.effectiveDenominator(dye, currentMagicFind(), vincent2x.value, overbloom.value)
        val chance = DyeCatalog.cumulativeChance(prog.rolls, eff) * 100.0
        return buildList {
            add(HudLine(listOf(HudSpan(dye.displayName, dye.color))))
            add(HudText.line("rolls", formatInteger(prog.rolls), HudText.VALUE))
            add(HudText.line("odds", "1 / ${DyeCatalog.formatDenominator(eff)}", HudText.AQUA))
            add(HudText.line("chance", "${"%.2f".format(Locale.US, chance)}%", if (chance >= 50.0) HudText.GOOD else HudText.COINS))
            if (prog.drops > 0) add(HudText.line("drops", prog.drops.toString(), HudText.GOOD))
        }
    }

    private fun previewLines(): List<HudLine> = listOf(
        HudLine(listOf(HudSpan("Aquamarine Dye", 0xFF7FFFD4.toInt()))),
        HudText.line("rolls", "1,240", HudText.VALUE),
        HudText.line("odds", "1 / 2.86M", HudText.AQUA),
        HudText.line("chance", "0.04%", HudText.COINS),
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

internal class DyeOverviewScreen(private val parent: Screen?) : Screen(Component.literal("dye odds")) {
    private lateinit var search: EditBox
    private var rows: List<DyeDefinition> = DyeCatalog.entries
    private var scroll = 0.0

    override fun init() {
        val previous = if (::search.isInitialized) search.value else ""
        search = EditBox(font, MARGIN, MARGIN, width - MARGIN * 2, INPUT_HEIGHT, Component.literal("search dyes"))
        search.setMaxLength(80)
        search.setHint(Component.literal("search dye name or source"))
        search.value = previous
        search.setResponder { refresh() }
        addRenderableWidget(search)
        setInitialFocus(search)
        refresh()
    }

    private fun refresh() {
        val q = search.value.trim().lowercase()
        rows = if (q.isEmpty()) DyeCatalog.entries else DyeCatalog.entries.filter {
            q in it.displayName.lowercase() || q in it.source.lowercase() || q in it.activity.label
        }
        val maxScroll = (rows.size - visibleRows).coerceAtLeast(0)
        scroll = scroll.coerceIn(0.0, maxScroll.toDouble())
    }

    private val listTop: Int get() = MARGIN * 2 + INPUT_HEIGHT
    private val statusY: Int get() = height - MARGIN - font.lineHeight
    private val visibleRows: Int get() = ((statusY - listTop - 4) / ROW_HEIGHT).coerceAtLeast(1)

    override fun extractRenderState(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, delta: Float) {
        super.extractRenderState(graphics, mouseX, mouseY, delta)
        val right = width - MARGIN
        val pinnedId = DyeTracker.pinnedDye().id
        val mf = DyeTracker.currentMagicFind()
        val v2 = DyeTracker.currentVincent2x()
        val ob = DyeTracker.currentOverbloom()
        val shown = rows.drop(scroll.toInt()).take(visibleRows)
        for ((index, dye) in shown.withIndex()) {
            val y = listTop + index * ROW_HEIGHT
            val hovered = mouseY in y until y + ROW_HEIGHT - 2 && mouseX in MARGIN until right
            val pinned = dye.id == pinnedId
            graphics.roundedFill(MARGIN, y, right, y + ROW_HEIGHT - 2, if (hovered) ROW_HOVER else if (pinned) ROW_PINNED else ROW_BG, RoundedBoxes.CONTROL_RADIUS)
            graphics.roundedFill(MARGIN + 5, y + 4, MARGIN + 15, y + ROW_HEIGHT - 6, dye.color, 2f)

            val prog = DyeTracker.progress(dye.id)
            val eff = DyeCatalog.effectiveDenominator(dye, mf, v2, ob)
            val chance = DyeCatalog.cumulativeChance(prog.rolls, eff) * 100.0
            val title = if (pinned) "${dye.displayName} [pinned]" else dye.displayName
            graphics.text(font, title, MARGIN + 20, y + 6, dye.color, false)

            val info = "${dye.source} | ${formatInteger(prog.rolls)} rolls | 1/${DyeCatalog.formatDenominator(eff)} | ${"%.2f".format(Locale.US, chance)}%"
            val infoX = (right - font.width(info) - 8).coerceAtLeast(MARGIN + 150)
            graphics.text(font, font.plainSubstrByWidth(info, (right - infoX - 4).coerceAtLeast(20)), infoX, y + 6, TEXT, false)
        }
        val mods = buildList {
            add("mf: ${"%.0f".format(Locale.US, mf)}")
            if (v2) add("vincent 2x")
            if (ob) add("overbloom 1.5x")
            add("click a dye to pin to hud")
        }.joinToString(", ")
        graphics.text(font, mods, MARGIN, statusY, MUTED, false)
    }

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
        val maxScroll = (rows.size - visibleRows).coerceAtLeast(0)
        scroll = (scroll - vertical * 2.0).coerceIn(0.0, maxScroll.toDouble())
        return true
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        if (event.key() == InputConstants.KEY_ESCAPE) {
            onClose()
            return true
        }
        return super.keyPressed(event)
    }

    override fun onClose() {
        minecraft.gui.setScreen(parent)
    }

    private companion object {
        const val MARGIN = 14
        const val INPUT_HEIGHT = 20
        const val ROW_HEIGHT = 22
        const val ROW_BG = 0xAA171C20.toInt()
        const val ROW_PINNED = 0xCC1E2C36.toInt()
        const val ROW_HOVER = 0xCC242D35.toInt()
        const val TEXT = 0xFFEAECEF.toInt()
        const val MUTED = 0xFF9AA3AD.toInt()
    }
}
