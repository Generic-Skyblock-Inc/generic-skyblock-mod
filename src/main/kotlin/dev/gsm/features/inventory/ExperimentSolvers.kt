package dev.gsm.features.inventory

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerClickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.ContainerSlotDisplayEvent
import dev.gsm.core.event.TooltipEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.dungeons.DungeonBoardRevision
import dev.gsm.features.dungeons.DungeonSlotAnalysis
import dev.gsm.features.dungeons.itemPath
import dev.gsm.mixin.AbstractContainerScreenAccess
import dev.gsm.util.ClientFeedback
import dev.gsm.util.chestSlots
import dev.gsm.util.highlightSlot
import dev.gsm.util.nowMs
import dev.gsm.util.slotScreenX
import dev.gsm.util.slotScreenY
import dev.gsm.util.stripFormatting
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.core.component.DataComponents
import net.minecraft.network.chat.Component
import net.minecraft.world.inventory.ContainerInput
import net.minecraft.world.inventory.Slot
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items

@GsmFeature
internal object ExperimentSolvers : Feature(
    "experiment_solvers", "Experiment Solvers", "next click in chronomatron and ultrasequencer, remembers superpairs items",
    Category.INVENTORY, setOf(SkyBlockIsland.PRIVATE_ISLAND), defaultEnabled = true,
) {
    private const val NEXT_CLICK_COLOR = 0x72DDB3
    private const val SECOND_CLICK_COLOR = 0xF2C55C
    private const val KNOWN_PAIR_COLOR = 0xF2C55C
    private const val SEEN_ONCE_COLOR = 0x9AA3B5
    private val blockWrong = toggle("block_wrong", "Block Wrong Clicks").describedAs("hold sneak to bypass")
    private val ultrasequencerNumbers = group("Ultrasequencer") { toggle("ultrasequencer_numbers", "Keep Numbers Shown", true) }
    private val superpairsItems = group("Superpairs") { toggle("superpairs_items", "Keep Flipped Items Shown", true) }
    private val superpairsHighlights = group("Superpairs") { toggle("superpairs_highlights", "Highlight Known Pairs", true) }
    private val experimentTitle = Regex("""(Chronomatron|Ultrasequencer|Superpairs) \([^)]+\)""")
    private var experimentScreen: AbstractContainerScreen<*>? = null
    private var experiment: ExperimentSession? = null
    private var superpairs: SuperpairsBoard? = null

    internal val activeNextSlots: Set<Int> get() = experiment?.nextSlots.orEmpty()

    init {
        listen<ClientTickEvent>(GsmMod.events) {
            val screen = it.client.gui.screen() as? AbstractContainerScreen<*>
            track(screen)
            if (screen == null) return@listen
            val slots = screen.chestSlots()
            experiment?.observe(slots, screen.menu.stateId, nowMs())
            superpairs?.observe(slots)
        }
        listen<ContainerRenderEvent>(GsmMod.events) { event ->
            if (event.screen !== experimentScreen) return@listen
            val slots = event.screen.chestSlots()
            val next = experiment?.nextSlots.orEmpty()
            val second = experiment?.secondNextSlots.orEmpty() - next
            for (index in second) {
                slots.getOrNull(index)?.let { event.highlightSlot(it, SECOND_CLICK_COLOR, fillAlpha = 0x28) }
            }
            for (index in next) {
                slots.getOrNull(index)?.let { event.highlightSlot(it, NEXT_CLICK_COLOR) }
            }
            val board = superpairs?.takeIf { superpairsHighlights.value } ?: return@listen
            for ((index, memory) in board.memory) {
                val slot = slots.getOrNull(index) ?: continue
                event.highlightSlot(slot, when (memory) {
                    SuperpairsMemory.MATCH -> NEXT_CLICK_COLOR
                    SuperpairsMemory.PAIR -> KNOWN_PAIR_COLOR
                    SuperpairsMemory.SEEN -> SEEN_ONCE_COLOR
                })
            }
        }
        listen<TooltipEvent>(GsmMod.events) { event ->
            val screen = experimentScreen ?: return@listen
            val board = superpairs ?: return@listen
            if (Minecraft.getInstance().gui.screen() !== screen) return@listen
            val hovered = (screen as AbstractContainerScreenAccess).`gsm$getHoveredSlot`() ?: return@listen
            if (hovered.item !== event.stack) return@listen
            val remembered = board.remembered(hovered.index) ?: return@listen
            event.lines.add(Component.empty())
            event.lines.add(
                Component.literal("Remembered: ").withStyle(ChatFormatting.GRAY)
                    .append(remembered.hoverName.copy()),
            )
            if (remembered.`is`(Items.ENCHANTED_BOOK) || stripFormatting(remembered.hoverName.string).trim() == "Enchanted Book") {
                val enchant = remembered.get(DataComponents.LORE)?.lines().orEmpty()
                    .firstOrNull { stripFormatting(it.string).isNotBlank() }
                if (enchant != null) event.lines.add(enchant.copy())
            }
        }
        listen<ContainerSlotDisplayEvent>(GsmMod.events) { event ->
            if (event.screen !== experimentScreen) return@listen
            val index = event.slot.index
            val remembered = superpairs?.takeIf { superpairsItems.value }?.remembered(index)
                ?: experiment?.takeIf { ultrasequencerNumbers.value }?.remembered(index)
            if (remembered != null) event.display = remembered
        }
        listen<ContainerClickEvent>(GsmMod.events) { event ->
            val screen = experimentScreen ?: return@listen
            val session = experiment ?: return@listen
            if (screen.menu.containerId != event.containerId) return@listen
            if (event.input == ContainerInput.QUICK_CRAFT) return@listen
            val now = nowMs()
            session.observe(screen.chestSlots(), screen.menu.stateId, now)
            if (blockWrong.value && !Minecraft.getInstance().hasShiftDown() && session.isWrongClick(event.slot, now)) {
                event.cancel()
                ClientFeedback.sendActionbar("blocked wrong click (sneak to bypass)")
            } else {
                session.clickSent(event.slot, now)
            }
        }
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (screen is AbstractContainerScreen<*> && experimentTitle.matches(stripFormatting(screen.title.string).trim())) {
                var clickSlot: Slot? = null
                ScreenMouseEvents.beforeMouseClick(screen).register { _, click ->
                    clickSlot = null
                    if (!enabled ||
                        (click.button() != InputConstants.MOUSE_BUTTON_LEFT && click.button() != InputConstants.MOUSE_BUTTON_RIGHT)
                    ) return@register
                    val session = sessionFor(screen) ?: return@register
                    if (session.chronomatron) return@register
                    val slots = screen.chestSlots()
                    session.observe(slots, screen.menu.stateId, nowMs())
                    val slot = session.nextSlot?.let(slots::getOrNull) ?: return@register
                    val x = click.x() - slotScreenX(screen, slot)
                    val y = click.y() - slotScreenY(screen, slot)
                    if (slot.isActive && x >= 0 && x < 16 && y >= 0 && y < 16) {
                        clickSlot = slot
                        session.prepareClick(slot, screen.menu.stateId, nowMs())
                    }
                }
                ScreenMouseEvents.afterMouseClick(screen).register { _, _, consumed ->
                    val slot = clickSlot
                    clickSlot = null
                    if (slot != null) experiment?.finishClick(slot.item, consumed)
                    consumed
                }
            }
        }
    }

    override fun onDisable() = clear()

    private fun sessionFor(screen: AbstractContainerScreen<*>?): ExperimentSession? {
        track(screen)
        return experiment
    }

    private fun track(screen: AbstractContainerScreen<*>?) {
        if (screen === experimentScreen) return
        experimentScreen = screen
        val game = screen?.title?.string?.let(::stripFormatting)?.trim()?.let(experimentTitle::matchEntire)?.groupValues?.get(1)
        experiment = when (game) {
            "Chronomatron" -> ExperimentSession(chronomatron = true)
            "Ultrasequencer" -> ExperimentSession(chronomatron = false)
            else -> null
        }
        superpairs = if (game == "Superpairs") SuperpairsBoard() else null
    }

    private fun clear() {
        experimentScreen = null
        experiment = null
        superpairs = null
    }
}

data class NumberedExperimentSlot(val index: Int, val number: Int)

internal object ExperimentBoard {
    const val FIRST_TILE = 9
    const val TILES_END = 45
    const val ROUND_SLOT = 4
    const val STATUS_SLOT = 49
    private val roundPattern = Regex("""Round:\s*(\d+)""")
    private val chronoMaterials = listOf("_terracotta", "_stained_glass")

    fun numberedSlot(index: Int, hoverName: String): NumberedExperimentSlot? =
        stripFormatting(hoverName).trim().toIntOrNull()?.takeIf { it in 1..36 }
            ?.let { NumberedExperimentSlot(index, it) }

    fun ultrasequencer(slots: Collection<NumberedExperimentSlot>): List<Int> {
        val sorted = slots.sortedBy(NumberedExperimentSlot::number)
        if (sorted.withIndex().any { (index, slot) -> slot.number != index + 1 }) return emptyList()
        return sorted.map(NumberedExperimentSlot::index)
    }

    fun chronomatronColor(item: String): String? =
        chronoMaterials.firstOrNull(item::endsWith)?.let { item.removeSuffix(it).takeIf(String::isNotEmpty) }

    fun chronomatronRound(hoverName: String): Int? =
        roundPattern.find(stripFormatting(hoverName).trim())?.groupValues?.get(1)?.toIntOrNull()
}

internal enum class ExperimentPhase { REMEMBER, REPLAY, INACTIVE }

internal class ExperimentPattern(private val chronomatron: Boolean) {
    private var phase = ExperimentPhase.INACTIVE
    private val colors = mutableListOf<String>()
    private val replayFlashes = mutableListOf<String>()
    private var prevLitColors = emptySet<String>()
    private var awaitingNewNote = false
    private var rememberStartedAt = 0L
    private var hadReplay = false
    private var replayBoard = emptyMap<String, Set<Int>>()
    private var numbered = emptyList<Int>()
    private var expectedNumbers = 0

    var playedCount = 0
        private set

    val nextSlots: Set<Int> get() = slotsAt(playedCount)

    val secondNextSlots: Set<Int> get() = slotsAt(playedCount + 1)

    val nextSlot: Int? get() = nextSlots.firstOrNull()

    fun slotsAt(step: Int): Set<Int> = when {
        phase != ExperimentPhase.REPLAY -> emptySet()
        chronomatron -> if (awaitingNewNote) emptySet() else colors.getOrNull(step)?.let(replayBoard::get).orEmpty()
        else -> numbered.getOrNull(step)?.let(::setOf).orEmpty()
    }

    fun awaitsNumber(slot: Int): Boolean =
        phase == ExperimentPhase.REPLAY && !chronomatron && numbered.indexOf(slot) >= playedCount

    fun observe(
        nextPhase: ExperimentPhase,
        litColors: Set<String> = emptySet(),
        numbers: List<NumberedExperimentSlot> = emptyList(),
        board: Map<String, Set<Int>> = emptyMap(),
        round: Int? = null,
        now: Long = 0L,
    ) {
        if (nextPhase != phase) {
            val previousPhase = phase
            when (nextPhase) {
                ExperimentPhase.INACTIVE -> {
                    colors.clear()
                    replayFlashes.clear()
                    prevLitColors = emptySet()
                    awaitingNewNote = false
                    hadReplay = false
                    numbered = emptyList()
                    expectedNumbers = 0
                    playedCount = 0
                }
                ExperimentPhase.REMEMBER -> {
                    replayFlashes.clear()
                    prevLitColors = if (previousPhase == ExperimentPhase.REPLAY) litColors else emptySet()
                    awaitingNewNote = false
                    rememberStartedAt = now
                    hadReplay = previousPhase == ExperimentPhase.REPLAY
                    expectedNumbers = if (numbered.isEmpty()) 0 else numbered.size + 1
                    numbered = emptyList()
                    playedCount = 0
                }
                ExperimentPhase.REPLAY -> {
                    if (chronomatron) {
                        enterChronomatronReplay(previousPhase, litColors, round)
                    } else if (previousPhase != ExperimentPhase.REMEMBER || numbered.size < expectedNumbers) {
                        numbered = emptyList()
                    }
                    playedCount = 0
                }
            }
            phase = nextPhase
        }
        if (phase == ExperimentPhase.REPLAY) {
            replayBoard = board
            if (chronomatron && awaitingNewNote) {
                val fresh = (litColors - prevLitColors).singleOrNull() ?: litColors.singleOrNull()
                if (fresh != null) applyChronomatronNote(fresh, round)
            }
            if (chronomatron) prevLitColors = litColors
            return
        }
        if (phase != ExperimentPhase.REMEMBER) return
        if (chronomatron) {
            val inGlowGrace = hadReplay && rememberStartedAt > 0L && now - rememberStartedAt < CLICK_GLOW_GRACE_MS
            val newlyLit = litColors - prevLitColors
            if (!inGlowGrace) {
                newlyLit.singleOrNull()?.let(replayFlashes::add)
            }
            prevLitColors = litColors
        } else {
            expectedNumbers = maxOf(expectedNumbers, numbers.maxOfOrNull(NumberedExperimentSlot::number) ?: 0)
            val shown = ExperimentBoard.ultrasequencer(numbers)
            if (shown.size >= expectedNumbers) numbered = shown
        }
    }

    fun played(slot: Int): Boolean {
        if (awaitingNewNote) {
            colors.clear()
            awaitingNewNote = false
            return false
        }
        if (slot !in nextSlots) return false
        playedCount++
        return true
    }

    private fun enterChronomatronReplay(previousPhase: ExperimentPhase, litColors: Set<String>, round: Int?) {
        if (previousPhase != ExperimentPhase.REMEMBER) {
            colors.clear()
            awaitingNewNote = false
            return
        }
        val lit = (litColors - prevLitColors).singleOrNull() ?: litColors.singleOrNull()
        if (lit != null) {
            applyChronomatronNote(lit, round)
            return
        }
        val expected = round ?: (colors.size + 1)
        if (replayFlashes.size == expected &&
            (colors.isEmpty() || replayFlashes.take(colors.size) == colors)
        ) {
            colors.clear()
            colors.addAll(replayFlashes)
            awaitingNewNote = false
        } else if (replayFlashes.size >= expected && colors.isNotEmpty() && replayFlashes.take(colors.size) != colors) {
            colors.clear()
            awaitingNewNote = false
        } else {
            awaitingNewNote = true
        }
    }

    private fun applyChronomatronNote(note: String, round: Int?) {
        val expected = round ?: (colors.size + 1)
        if (expected == colors.size + 1) {
            colors.add(note)
        } else {
            val candidate = if (note in prevLitColors && replayFlashes.lastOrNull() == note) {
                replayFlashes
            } else {
                replayFlashes + note
            }
            colors.clear()
            if (candidate.size == expected) colors.addAll(candidate)
        }
        awaitingNewNote = false
    }

    private companion object {
        const val CLICK_GLOW_GRACE_MS = 300L
    }
}

internal class ExperimentSession(val chronomatron: Boolean) {
    private val pattern = ExperimentPattern(chronomatron)
    private val board = DungeonBoardRevision()
    private val instruction = DungeonSlotAnalysis { stack ->
        val name = if (stack.isEmpty) "" else stripFormatting(stack.hoverName.string).trim()
        when {
            name == "Remember the pattern!" -> ExperimentPhase.REMEMBER
            name.startsWith("Timer:") -> ExperimentPhase.REPLAY
            name.isEmpty() && stack.`is`(Items.GLOWSTONE) -> ExperimentPhase.REMEMBER
            name.isEmpty() && stack.`is`(Items.CLOCK) -> ExperimentPhase.REPLAY
            else -> ExperimentPhase.INACTIVE
        }
    }
    private val numberedItems = mutableMapOf<Int, ItemStack>()
    private var phase = ExperimentPhase.INACTIVE
    private var pendingClick: ReplayClick? = null
    private var sentClicks = 0
    private var lastSentAt = 0L

    val nextSlots: Set<Int> get() = pattern.nextSlots

    val secondNextSlots: Set<Int> get() = pattern.secondNextSlots

    val nextSlot: Int? get() = pattern.nextSlot

    fun remembered(slot: Int): ItemStack? = if (pattern.awaitsNumber(slot)) numberedItems[slot] else null

    fun isWrongClick(slot: Int, now: Long): Boolean {
        if (slot !in ExperimentBoard.FIRST_TILE until ExperimentBoard.TILES_END) return false
        val expected = expectedClicks(now)
        if (expected.isEmpty()) return false
        return slot !in expected
    }

    fun clickSent(slot: Int, now: Long) {
        if (chronomatron) {
            if (slot in ExperimentBoard.FIRST_TILE until ExperimentBoard.TILES_END) pattern.played(slot)
            return
        }
        if (slot !in expectedClicks(now)) return
        sentClicks++
        lastSentAt = now
    }

    private fun expectedClicks(now: Long): Set<Int> {
        if (chronomatron) return pattern.nextSlots
        if (sentClicks < pattern.playedCount || now - lastSentAt >= ACK_WINDOW_MS) sentClicks = pattern.playedCount
        return pattern.slotsAt(sentClicks)
    }

    fun observe(slots: List<Slot>, stateId: Int, now: Long) {
        val nextPhase = slots.getOrNull(ExperimentBoard.STATUS_SLOT)?.let(instruction::forSlot) ?: ExperimentPhase.INACTIVE
        if (!chronomatron) {
            if (nextPhase == ExperimentPhase.REPLAY) confirmClick(slots, stateId, now) else pendingClick = null
            if (pendingClick != null) return
        }
        val tiles = if (nextPhase == ExperimentPhase.INACTIVE) emptyList()
        else slots.subList(ExperimentBoard.FIRST_TILE, ExperimentBoard.TILES_END)
        val boardChanged = board.update(tiles)
        if (nextPhase == phase && !boardChanged) return
        if (nextPhase != phase) {
            sentClicks = 0
            if (nextPhase == ExperimentPhase.REMEMBER) numberedItems.clear()
        }
        phase = nextPhase
        when {
            phase == ExperimentPhase.INACTIVE -> pattern.observe(phase, now = now)
            chronomatron -> observeColors(tiles, slots.getOrNull(ExperimentBoard.ROUND_SLOT), now)
            phase == ExperimentPhase.REMEMBER -> pattern.observe(phase, numbers = tiles.mapNotNull { slot ->
                val item = slot.item
                if (item.isEmpty) null else ExperimentBoard.numberedSlot(slot.index, item.hoverName.string)
                    ?.also { numberedItems[slot.index] = item.copy() }
            }, now = now)
            else -> pattern.observe(phase, now = now)
        }
    }

    fun prepareClick(slot: Slot, stateId: Int, now: Long) {
        if (chronomatron || slot.index != nextSlot) return
        pendingClick = ReplayClick(slot.index, slot.item.copy(), stateId, now)
    }

    fun finishClick(predictedItem: ItemStack, consumed: Boolean) {
        if (consumed) pendingClick?.predictedItem = predictedItem else pendingClick = null
    }

    private fun confirmClick(slots: List<Slot>, stateId: Int, now: Long) {
        val click = pendingClick ?: return
        if (now - click.at >= ACK_WINDOW_MS || click.index != nextSlot) {
            pendingClick = null
            return
        }
        val item = slots.getOrNull(click.index)?.item ?: return
        val predictedItem = click.predictedItem ?: return
        if (stateId == click.stateId || item === predictedItem || ItemStack.matches(item, click.previousItem)) return
        pattern.played(click.index)
        pendingClick = null
    }

    private fun observeColors(tiles: List<Slot>, roundSlot: Slot?, now: Long) {
        val colored = tiles.mapNotNull { slot ->
            if (!slot.hasItem()) return@mapNotNull null
            val key = itemPath(slot.item)
            ExperimentBoard.chronomatronColor(key)?.let { Triple(it, slot, key) }
        }
        val litColors = colored.asSequence()
            .filter { (_, slot, key) -> key.endsWith("_terracotta") || slot.item.hasFoil() }
            .map { it.first }
            .toSet()
        val replay = if (phase == ExperimentPhase.REPLAY) {
            colored.groupBy({ it.first }, { it.second.index }).mapValues { it.value.toSet() }
        } else {
            emptyMap()
        }
        val round = roundSlot?.takeIf(Slot::hasItem)?.item?.hoverName?.string?.let(ExperimentBoard::chronomatronRound)
        pattern.observe(phase, litColors = litColors, board = replay, round = round, now = now)
    }

    private data class ReplayClick(
        val index: Int,
        val previousItem: ItemStack,
        val stateId: Int,
        val at: Long,
        var predictedItem: ItemStack? = null,
    )

    private companion object {
        const val ACK_WINDOW_MS = 2_000L
    }
}

internal enum class SuperpairsMemory { MATCH, PAIR, SEEN }

internal class SuperpairsBoard {
    private val revision = DungeonBoardRevision()
    private val cards = mutableSetOf<Int>()
    private val flipped = mutableMapOf<Int, ItemStack>()

    var memory = emptyMap<Int, SuperpairsMemory>()
        private set

    fun remembered(slot: Int): ItemStack? = if (slot in memory) flipped[slot] else null

    fun observe(slots: List<Slot>) {
        if (slots.size < ExperimentBoard.TILES_END) return
        val tiles = slots.subList(ExperimentBoard.FIRST_TILE, ExperimentBoard.TILES_END)
        if (!revision.update(tiles)) return
        val faceDown = mutableListOf<Int>()
        val faceUp = mutableListOf<ItemStack>()
        var awaitingSecond = false
        for (slot in tiles) {
            val item = slot.item
            if (item.isEmpty) continue
            val name = item.hoverName.string
            if (name in FACE_DOWN_NAMES) {
                cards += slot.index
                faceDown += slot.index
                if (name == SECOND_CLICK_NAME) awaitingSecond = true
            } else if (slot.index in cards) {
                flipped[slot.index] = item.copy()
                faceUp += item
            }
        }
        val known = faceDown.filter(flipped::containsKey)
        val unpaired = if (!awaitingSecond) emptyList() else faceUp.filter { card ->
            faceUp.count { ItemStack.matches(it, card) } % 2 == 1
        }
        memory = known.associateWith { slot ->
            val item = flipped.getValue(slot)
            when {
                unpaired.any { ItemStack.matches(it, item) } -> SuperpairsMemory.MATCH
                known.any { it != slot && ItemStack.matches(flipped.getValue(it), item) } -> SuperpairsMemory.PAIR
                else -> SuperpairsMemory.SEEN
            }
        }
    }

    private companion object {
        const val SECOND_CLICK_NAME = "Click a second button!"
        val FACE_DOWN_NAMES = setOf("?", "Click any button!", SECOND_CLICK_NAME, "Next button is instantly rewarded!")
    }
}
