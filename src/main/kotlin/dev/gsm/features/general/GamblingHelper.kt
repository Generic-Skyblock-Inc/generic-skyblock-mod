package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ChatReceiveCheck
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.HudRenderEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.mining.MiningLoot
import dev.gsm.mixin.AbstractContainerScreenAccess
import dev.gsm.ui.skija.RoundedBoxes
import dev.gsm.ui.skija.roundedFill
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.chestSlots
import dev.gsm.util.formatCoins
import dev.gsm.util.nowMs
import dev.gsm.util.stripFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.world.item.ItemStack
import kotlin.math.floor
import kotlin.math.pow
import kotlin.random.Random

@GsmFeature
internal object GamblingHelper : Feature(
    "gambling_helper", "Loot Reveal", "slot machine reveal for chest and corpse loot", Category.GENERAL,
    setOf(SkyBlockIsland.CATACOMBS, SkyBlockIsland.DUNGEON_HUB, SkyBlockIsland.MINESHAFT),
) {
    private val chestSpinMode = dropdown("chest_spin", "Reward Chest Spin", GamblingLogic.ChestSpinMode.labels,
        GamblingLogic.ChestSpinMode.HIGH_TIER.label)
    private val vanguardCorpse = toggle("vanguard_corpse", "Vanguard Corpse Spin", true)
    private val vanguardHideChat = toggle("vanguard_hide_chat", "Hide Vanguard Loot Chat")
        .describedAs("hides corpse loot lines in chat while spinning")
    private val spinSeconds = slider("spin_seconds", "Spin Time", 3.0, 1.0..10.0)
    private val vanguardParser = VanguardLootParser()
    private var hidingVanguardBlock = false
    private var hidingVanguardLines = 0
    private var hidingVanguardSince = 0L
    private var chestSpin: ChestSpin? = null
    private var corpseSpin: CorpseSpin? = null

    private class ChestSpin(val containerId: Int, val items: List<ItemStack>, val machine: SlotMachine, val winnerLabel: String)

    private class CorpseSpin(val names: List<String>, val machine: SlotMachine, val winnerLabel: String)

    init {
        listen<ContainerRenderEvent>(GsmMod.events) { event ->
            if (GsmMod.skyBlock.inSkyBlock) renderChest(event)
        }
        listen<ChatReceiveCheck>(GsmMod.events) { check ->
            if (check.message.actionbar || !vanguardCorpse.value || !vanguardHideChat.value) return@listen
            val clean = stripFormatting(check.message.plain).trim()
            if (clean == "VANGUARD CORPSE LOOT!") {
                hidingVanguardBlock = true
                hidingVanguardLines = 0
                hidingVanguardSince = nowMs()
                check.hide()
                return@listen
            }
            if (hidingVanguardBlock) {
                val expired = nowMs() - hidingVanguardSince > VANGUARD_HIDE_TIMEOUT_MS || hidingVanguardLines >= VANGUARD_HIDE_MAX_LINES
                if (expired) {
                    hidingVanguardBlock = false
                    return@listen
                }
                hidingVanguardLines++
                check.hide()
                if (clean.startsWith("▬▬▬▬▬▬▬▬")) hidingVanguardBlock = false
            }
        }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar || !vanguardCorpse.value) return@listen
            val loot = vanguardParser.accept(event.plain) ?: return@listen
            corpseSpin = startCorpseSpin(loot)
        }
        listen<HudRenderEvent>(GsmMod.events) { event -> renderCorpse(event.graphics) }
        GsmMod.events.subscribe<WorldChangeEvent> { reset() }
    }

    override fun onDisable() = reset()

    private fun reset() {
        chestSpin = null
        corpseSpin = null
        hidingVanguardBlock = false
        vanguardParser.reset()
    }

    private fun spinMillis(): Long = (spinSeconds.value * 1_000).toLong()

    private fun renderChest(event: ContainerRenderEvent) {
        val screen = event.screen
        val containerId = screen.menu.containerId
        val current = chestSpin?.takeIf { it.containerId == containerId } ?: startChestSpin(screen) ?: return
        chestSpin = current
        val elapsed = current.machine.elapsed(nowMs())
        if (current.machine.finished(elapsed)) return
        drawChestMachine(event.graphics, screen, current, elapsed)
    }

    private fun startChestSpin(screen: AbstractContainerScreen<*>): ChestSpin? {
        val type = stripFormatting(screen.title.string).removeSuffix(" Chest")
        if (!GamblingLogic.ChestSpinMode.of(chestSpinMode.value).spins(type)) return null
        val slots = screen.chestSlots()
        val open = slots.getOrNull(OPEN_CHEST_SLOT)?.item
        if (open == null || open.isEmpty || stripFormatting(open.hoverName.string) != OPEN_CHEST_NAME) return null
        val rewards = slots.take(REWARD_SLOTS).map { it.item }.filter { stack ->
            if (stack.isEmpty) return@filter false
            val data = SkyBlockItemUtil.metadata(stack)
            data.id != null || ESSENCE in data.displayName
        }
        if (rewards.isEmpty()) return null
        val prices = GsmMod.prices.currentSnapshot()
        val values = rewards.map { stack ->
            val data = SkyBlockItemUtil.metadata(stack)
            val unit = data.marketId?.let(prices::unitPrice)
                ?: SkyBlockNumbers.candidateMarketIds(data.displayName).firstNotNullOfOrNull(prices::unitPrice)
            (unit ?: 0.0) * stack.count
        }
        val winner = GamblingLogic.bestIndex(values) ?: return null
        val name = stripFormatting(rewards[winner].hoverName.string)
        val label = if (values[winner] > 0) "$name, ${formatCoins(values[winner])}" else name
        return ChestSpin(screen.menu.containerId, rewards, SlotMachine.start(rewards.size, winner, spinMillis(), nowMs(), Random.Default), label)
    }

    private fun startCorpseSpin(loot: List<VanguardLoot>): CorpseSpin? {
        if (loot.isEmpty()) return null
        val prices = GsmMod.prices.currentSnapshot()
        val values = loot.map { item ->
            (GamblingLogic.corpseLootMarketIds(item.name).firstNotNullOfOrNull(prices::unitPrice) ?: 0.0) * item.amount
        }
        val winner = GamblingLogic.bestIndex(values) ?: return null
        val names = loot.map { if (it.amount > 1) "${it.name} x${it.amount}" else it.name }
        val label = if (values[winner] > 0) "${names[winner]}, ${formatCoins(values[winner])}" else names[winner]
        return CorpseSpin(names, SlotMachine.start(names.size, winner, spinMillis(), nowMs(), Random.Default), label)
    }

    private fun drawChestMachine(graphics: GuiGraphicsExtractor, screen: AbstractContainerScreen<*>, spin: ChestSpin, elapsed: Long) {
        val access = screen as AbstractContainerScreenAccess
        val left = access.`gsm$getLeftPos`() + GRID_LEFT
        val top = access.`gsm$getTopPos`() + GRID_TOP
        RoundedBoxes.outlined(graphics, left, top, left + GRID_WIDTH, top + GRID_HEIGHT, PANEL_COLOR, BORDER_COLOR)
        val centerY = top + GRID_HEIGHT / 2 - ITEM_SIZE / 2
        graphics.enableScissor(left + 1, top + 1, left + GRID_WIDTH - 1, top + GRID_HEIGHT - 1)
        try {
            spin.machine.reels.forEachIndexed { index, reel ->
                val x = left + GRID_WIDTH / 2 - ITEM_SIZE / 2 + (index - 1) * REEL_SPACING
                graphics.roundedFill(x - 2, top + 2, x + ITEM_SIZE + 2, top + GRID_HEIGHT - 2, REEL_COLOR, RoundedBoxes.CONTROL_RADIUS)
                val position = reel.position(elapsed)
                val base = floor(position).toInt()
                val offset = ((position - base) * ITEM_STEP).toInt()
                for (step in -1..2) {
                    val item = reel.symbols.getOrNull(base + step)?.let(spin.items::getOrNull) ?: continue
                    graphics.item(item, x, centerY + (step * ITEM_STEP) - offset)
                }
            }
        } finally {
            graphics.disableScissor()
        }
        if (spin.machine.settled(elapsed)) drawCentered(graphics, spin.winnerLabel, left + GRID_WIDTH / 2, top + GRID_HEIGHT - LABEL_INSET)
    }

    private fun renderCorpse(graphics: GuiGraphicsExtractor) {
        val spin = corpseSpin ?: return
        val elapsed = spin.machine.elapsed(nowMs())
        if (spin.machine.finished(elapsed)) {
            corpseSpin = null
            return
        }
        val reel = spin.machine.reels.last()
        val text = if (spin.machine.settled(elapsed)) spin.winnerLabel else spin.names[reel.symbolAt(elapsed)]
        val centerX = graphics.guiWidth() / 2
        val y = graphics.guiHeight() / CORPSE_HEIGHT_DIVISOR
        val font = Minecraft.getInstance().font
        val width = maxOf(font.width(text), font.width(CORPSE_TITLE)) + 2 * CORPSE_PADDING
        val height = 2 * font.lineHeight + 3 * CORPSE_PADDING
        RoundedBoxes.outlined(graphics, centerX - width / 2, y, centerX + width / 2, y + height, PANEL_COLOR, BORDER_COLOR)
        drawCentered(graphics, CORPSE_TITLE, centerX, y + CORPSE_PADDING, TITLE_COLOR)
        val color = if (spin.machine.settled(elapsed)) WINNER_COLOR else SPINNING_COLOR
        drawCentered(graphics, text, centerX, y + 2 * CORPSE_PADDING + font.lineHeight, color)
    }

    private fun drawCentered(graphics: GuiGraphicsExtractor, text: String, centerX: Int, y: Int, color: Int = WINNER_COLOR) {
        val font = Minecraft.getInstance().font
        graphics.text(font, text, centerX - font.width(text) / 2, y, color, true)
    }

    private const val OPEN_CHEST_SLOT = 31
    private const val OPEN_CHEST_NAME = "Open Reward Chest"
    private const val REWARD_SLOTS = 27
    private const val ESSENCE = " Essence"
    private const val GRID_LEFT = 7
    private const val GRID_TOP = 17
    private const val GRID_WIDTH = 162
    private const val GRID_HEIGHT = 54
    private const val ITEM_SIZE = 16
    private const val ITEM_STEP = 18
    private const val REEL_SPACING = 28
    private const val LABEL_INSET = 10
    private const val CORPSE_TITLE = "vanguard loot"
    private const val CORPSE_PADDING = 4
    private const val CORPSE_HEIGHT_DIVISOR = 4
    private const val VANGUARD_HIDE_MAX_LINES = 16
    private const val VANGUARD_HIDE_TIMEOUT_MS = 2_000L
    private const val PANEL_COLOR = 0xF0171C20.toInt()
    private const val REEL_COLOR = 0xFF2A3036.toInt()
    private const val BORDER_COLOR = 0xFFC470B9.toInt()
    private const val TITLE_COLOR = 0xFFC470B9.toInt()
    private const val WINNER_COLOR = 0xFFFFAA00.toInt()
    private const val SPINNING_COLOR = 0xFFFFFFFF.toInt()
}

internal class SpinReel(val symbols: List<Int>, val stopAtMs: Long) {
    fun position(elapsedMs: Long): Double {
        val last = (symbols.size - 1).coerceAtLeast(0)
        if (stopAtMs <= 0 || elapsedMs >= stopAtMs) return last.toDouble()
        val progress = (elapsedMs.coerceAtLeast(0).toDouble() / stopAtMs)
        return (1 - (1 - progress).pow(3)) * last
    }

    fun symbolAt(elapsedMs: Long): Int = symbols[floor(position(elapsedMs)).toInt()]
}

internal class SlotMachine(val reels: List<SpinReel>, private val startedAt: Long, private val holdMs: Long) {
    private val stopAt = reels.maxOf(SpinReel::stopAtMs)

    fun elapsed(now: Long): Long = now - startedAt

    fun settled(elapsedMs: Long): Boolean = elapsedMs >= stopAt

    fun finished(elapsedMs: Long): Boolean = elapsedMs >= stopAt + holdMs

    companion object {
        private val reelStops = listOf(0.6, 0.8, 1.0)
        private val reelLengths = listOf(18, 24, 30)
        private const val HOLD_MS = 1_500L

        fun start(poolSize: Int, winner: Int, durationMs: Long, now: Long, random: Random): SlotMachine {
            val reels = reelStops.indices.map { index ->
                SpinReel(GamblingLogic.reel(poolSize, winner, reelLengths[index], random), (durationMs * reelStops[index]).toLong())
            }
            return SlotMachine(reels, now, HOLD_MS)
        }
    }
}

internal data class VanguardLoot(val name: String, val amount: Int)

internal class VanguardLootParser {
    private var loot: MutableList<VanguardLoot>? = null

    fun accept(line: String): List<VanguardLoot>? {
        val clean = stripFormatting(line).trim()
        if (clean == START) {
            loot = mutableListOf()
            return null
        }
        val collecting = loot ?: return null
        if (clean.startsWith(END)) {
            loot = null
            return collecting
        }
        if (collecting.size >= MAX_ITEMS) {
            loot = null
            return null
        }
        val match = item.matchEntire(clean.trimStart { !it.isLetterOrDigit() && it != '(' }) ?: return null
        val amount = match.groupValues[2].takeIf(String::isNotEmpty)?.let(SkyBlockNumbers::parseGroupedLong)?.toInt() ?: 1
        collecting += VanguardLoot(match.groupValues[1], amount.coerceAtLeast(1))
        return null
    }

    fun reset() {
        loot = null
    }

    private companion object {
        const val START = "VANGUARD CORPSE LOOT!"
        const val END = "▬▬▬▬▬▬▬▬"
        const val MAX_ITEMS = 30
        val item = Regex("""(.+?)(?: x([\d,]+))?""")
    }
}

internal object GamblingLogic {
    private val highTierChests = setOf("Obsidian", "Bedrock")
    private val rewardChests = setOf("Wood", "Gold", "Diamond", "Emerald", "Obsidian", "Bedrock")

    enum class ChestSpinMode(val label: String) {
        OFF("off"),
        HIGH_TIER("obsidian and bedrock"),
        EVERY("every chest"),
        ;

        fun spins(chestType: String): Boolean = when (this) {
            OFF -> false
            HIGH_TIER -> chestType in highTierChests
            EVERY -> chestType in rewardChests
        }

        companion object {
            val labels = entries.map(ChestSpinMode::label)

            fun of(label: String): ChestSpinMode = entries.first { it.label == label }
        }
    }

    fun bestIndex(values: List<Double>): Int? = values.indices.maxByOrNull { values[it] }

    fun corpseLootMarketIds(name: String): List<String> =
        (listOfNotNull(MiningLoot.itemId(name) { null }) + SkyBlockNumbers.candidateMarketIds(name)).distinct()

    fun reel(poolSize: Int, winner: Int, length: Int, random: Random): List<Int> {
        require(poolSize > 0 && winner in 0 until poolSize && length > 0)
        return List(length) { index -> if (index == length - 1) winner else random.nextInt(poolSize) }
    }
}
