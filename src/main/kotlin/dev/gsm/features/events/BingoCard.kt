package dev.gsm.features.events

import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.TooltipEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.repo.SkyHanniRepo
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.economy.EconomyStore
import dev.gsm.features.events.BingoCardLogic.Card
import dev.gsm.features.events.BingoCardLogic.Cards
import dev.gsm.features.events.BingoCardLogic.Goal
import dev.gsm.features.inventory.StorageProfileSelector
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudText
import dev.gsm.util.chestSlots
import dev.gsm.util.highlightSlot
import dev.gsm.util.stripFormatting
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.network.chat.Component

@GsmFeature
internal object BingoCard : Feature(
    "bingo_card", "Bingo Card", "tracks goals from your bingo card", Category.EVENTS,
    defaultEnabled = true,
) {
    private val showHud = toggle("show_hud", "Bingo Card HUD", true)
    private val cardHud = hud(
        "card_hud", "Bingo Card", HudBounds(x = 8f, y = 8f),
        listOf("Personal: 7/20 done", " Lucky Looter: Gain Magic Find", "Community", " Operation: Ore: top 2.5%"),
        toggle = showHud,
    )
    private val showDone = toggle("show_done", "Show Done Goals", visibleWhen = showHud::value)
    private val goalTips = toggle("goal_tips", "Goal Guides in Tooltips", true)
    private val difficultyColors = toggle("difficulty_colors", "Difficulty Colors on the Card", true)

    private val tips = SkyHanniRepo.constant("Bingo", BingoCardLogic::parseTips)
    private val store by lazy {
        EconomyStore({ with(GsmPaths.default) { resolveFile(bingoCardFile) } }, Cards.serializer(), Cards())
    }
    private val profiles = StorageProfileSelector()
    private var cards: Cards? = null
    private var profile: String? = null
    private var card: Card? = null
    private var visibleScreen: AbstractContainerScreen<*>? = null
    private var visibleGoals = emptyMap<Int, Goal>()
    private var ticks = 0

    init {
        listen<ClientTickEvent>(GsmMod.events) { event ->
            if (++ticks % SCAN_INTERVAL_TICKS == 0) scan(event.client.gui.screen() as? AbstractContainerScreen<*>)
        }
        listen<ContainerRenderEvent>(GsmMod.events, handler = ::render)
        listen<TooltipEvent>(GsmMod.events, handler = ::tooltip)
        listen<TabListUpdateEvent>(GsmMod.events) { event -> profiles.tab(event.lines)?.let(::observeProfile) }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar) return@listen
            profiles.chat(event.plain)?.let(::observeProfile)
            if (GsmMod.skyBlock.inSkyBlock) BingoCardLogic.completedGoal(event.plain)?.let(::goalCompleted)
        }
        GsmMod.events.subscribe<WorldChangeEvent> {
            profiles.worldChanged()
            clearScreen()
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> {
            profile = null
            card = null
            clearScreen()
        }
        HudManager.registerLineHud(this, cardHud, title = "Bingo Card", preview = ::previewLines, lines = ::hudLines)
    }

    override fun onEnable() {
        if (GsmMod.skyBlock.inSkyBlock) profiles.tab(GsmMod.skyBlock.tabLines)?.let(::observeProfile)
    }

    override fun onDisable() = clearScreen()

    private fun clearScreen() {
        visibleScreen = null
        visibleGoals = emptyMap()
    }

    private fun storedCards(): Cards = cards ?: store.load().also { cards = it }

    private fun observeProfile(name: String) {
        if (profile == name) return
        val unsaved = card.takeIf { profile == null }
        profile = name
        card = storedCards().profiles[name]
        unsaved?.let(::save)
    }

    private fun scan(screen: AbstractContainerScreen<*>?) {
        if (!GsmMod.skyBlock.inSkyBlock || screen == null || stripFormatting(screen.title.string).trim() != BingoCardLogic.TITLE) {
            clearScreen()
            return
        }
        val goals = screen.chestSlots().mapIndexedNotNull { index, slot ->
            if (!slot.isActive || !slot.hasItem()) return@mapIndexedNotNull null
            val item = SkyBlockItemUtil.metadata(slot.item)
            BingoCardLogic.goal(index, item.displayName, item.lore)
        }
        visibleScreen = screen
        visibleGoals = goals.associateBy { it.slot }
        if (goals.isEmpty()) return
        val next = Card(BingoCardLogic.month(System.currentTimeMillis()), goals)
        if (next != card) save(next)
    }

    private fun goalCompleted(name: String) {
        val current = currentCard() ?: return
        BingoCardLogic.markDone(current, name)?.let(::save)
    }

    private fun save(next: Card) {
        card = next
        val name = profile ?: return
        val updated = Cards(storedCards().profiles + (name to next))
        cards = updated
        store.save(updated)
    }

    private fun currentCard(): Card? = card?.takeIf { it.month == BingoCardLogic.month(System.currentTimeMillis()) }

    private fun hudLines(): List<HudLine> {
        if (!GsmMod.skyBlock.inSkyBlock) return emptyList()
        val current = currentCard() ?: return emptyList()
        return BingoCardLogic.hudLines(current, tips.value, showDone.value)
    }

    private fun previewLines(): List<HudLine> = listOf(
        BingoCardLogic.personalLine(7, 20),
        BingoCardLogic.goalLine("Lucky Looter", "Gain Magic Find", HudText.VALUE),
        BingoCardLogic.COMMUNITY_LINE,
        BingoCardLogic.goalLine("Operation: Ore", "Top 2.5%", HudText.AQUA),
    )

    private fun render(event: ContainerRenderEvent) {
        if (!difficultyColors.value || event.screen !== visibleScreen) return
        val loaded = tips.value ?: return
        val slots = event.screen.chestSlots()
        for (goal in visibleGoals.values) {
            if (goal.done) continue
            val difficulty = loaded.forGoal(goal.name, goal.type)?.level ?: continue
            val slot = slots.getOrNull(goal.slot)?.takeIf { it.isActive && it.hasItem() } ?: continue
            event.highlightSlot(slot, difficulty.color)
        }
    }

    private fun tooltip(event: TooltipEvent) {
        if (!goalTips.value || !GsmMod.skyBlock.inSkyBlock) return
        val screen = Minecraft.getInstance().gui.screen() as? AbstractContainerScreen<*> ?: return
        if (stripFormatting(screen.title.string).trim() != BingoCardLogic.TITLE) return
        val item = SkyBlockItemUtil.metadata(event.stack)
        val goal = BingoCardLogic.goal(-1, item.displayName, item.lore) ?: return
        val tip = tips.value?.forGoal(goal.name, goal.type) ?: return
        event.lines.add(Component.empty())
        tip.level?.let { level ->
            event.lines.add(Component.literal("Difficulty: ").withStyle(ChatFormatting.GRAY).append(Component.literal(level.label).withColor(level.color)))
        }
        if (tip.guide.isNotEmpty()) {
            event.lines.add(Component.literal("Guide").withStyle(ChatFormatting.YELLOW))
            tip.guide.forEach { event.lines.add(Component.literal(" $it").withStyle(ChatFormatting.GRAY)) }
        }
        tip.found?.let { event.lines.add(Component.literal("Found by: $it").withStyle(ChatFormatting.GRAY)) }
    }

    private const val SCAN_INTERVAL_TICKS = 10
}
