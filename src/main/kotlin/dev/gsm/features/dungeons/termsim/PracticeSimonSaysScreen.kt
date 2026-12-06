package dev.gsm.features.dungeons.termsim

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.ui.skija.RoundedBoxes
import dev.gsm.ui.skija.UiTheme
import dev.gsm.ui.skija.roundedFill
import dev.gsm.ui.skija.roundedOutline
import dev.gsm.util.ClientFeedback
import dev.gsm.util.nowMs
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.Component
import net.minecraft.sounds.SoundEvents
import kotlin.random.Random

internal class PracticeSimonSaysScreen : Screen(Component.literal("Simon Says Practice")) {
    private val sequence = mutableListOf<Int>()
    private var round = 1
    private var clickIndex = 0
    private var showingIndex = 0
    private var phase = Phase.SHOWING
    private var phaseAtMs = 0L
    private var startedAtMs = 0L
    private var finishedMs: Long? = null
    private var bestMs: Long? = null

    private enum class Phase { SHOWING, INPUT, DONE, FAILED }

    init {
        startNewRun()
    }

    private fun startNewRun() {
        sequence.clear()
        val available = (0 until GRID_CELLS).toMutableList()
        repeat(MAX_ROUND) {
            val pick = available.removeAt(Random.nextInt(available.size))
            sequence += pick
        }
        round = 1
        clickIndex = 0
        showingIndex = 0
        phase = Phase.SHOWING
        val now = nowMs()
        phaseAtMs = now
        startedAtMs = now
        finishedMs = null
    }

    private fun tickState(now: Long) {
        if (phase != Phase.SHOWING) return
        val elapsed = now - phaseAtMs
        if (elapsed < 0L) return
        val step = (elapsed / FLASH_INTERVAL_MS).toInt()
        if (step >= round) {
            phase = Phase.INPUT
            clickIndex = 0
        } else {
            showingIndex = step
        }
    }

    override fun extractRenderState(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, delta: Float) {
        super.extractRenderState(graphics, mouseX, mouseY, delta)
        val now = nowMs()
        tickState(now)
        val boardSize = GRID_SIDE * CELL_SIZE + (GRID_SIDE - 1) * CELL_GAP
        val left = (width - boardSize) / 2
        val top = (height - boardSize) / 2
        val pad = 12
        RoundedBoxes.outlined(graphics, left - pad, top - pad - 24, left + boardSize + pad, top + boardSize + pad + 20, UiTheme.panel, UiTheme.outline)

        val status = when (phase) {
            Phase.SHOWING -> "simon says practice: watch round $round/$MAX_ROUND"
            Phase.INPUT -> "simon says practice: click round $round/$MAX_ROUND (${clickIndex}/${round})"
            Phase.DONE -> "done in ${formatMs(finishedMs ?: 0L)}${bestMs?.let { ", best ${formatMs(it)}" }.orEmpty()} (r to restart)"
            Phase.FAILED -> "wrong button on round $round (r to restart)"
        }
        graphics.centeredText(font, status, width / 2, top - 20, UiTheme.text)

        val elapsed = now - phaseAtMs
        val activeFlash = if (phase == Phase.SHOWING && elapsed >= 0L && elapsed % FLASH_INTERVAL_MS < FLASH_LIT_MS) {
            sequence.getOrNull(showingIndex)
        } else null

        for (index in 0 until GRID_CELLS) {
            val row = index / GRID_SIDE
            val col = index % GRID_SIDE
            val x = left + col * (CELL_SIZE + CELL_GAP)
            val y = top + row * (CELL_SIZE + CELL_GAP)
            val hovered = mouseX in x until x + CELL_SIZE && mouseY in y until y + CELL_SIZE
            val fill = when {
                index == activeFlash -> FLASH_COLOR
                hovered -> UiTheme.hover
                else -> UiTheme.raised
            }
            graphics.roundedFill(x, y, x + CELL_SIZE, y + CELL_SIZE, fill, RoundedBoxes.CONTROL_RADIUS)
            graphics.roundedOutline(x, y, CELL_SIZE, CELL_SIZE, UiTheme.outline, RoundedBoxes.CONTROL_RADIUS)
        }
        graphics.centeredText(font, "press r to restart, esc to close", width / 2, top + boardSize + 8, UiTheme.muted)
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return super.mouseClicked(event, doubleClick)
        if (phase == Phase.DONE || phase == Phase.FAILED) {
            startNewRun()
            return true
        }
        if (phase != Phase.INPUT) return true
        val boardSize = GRID_SIDE * CELL_SIZE + (GRID_SIDE - 1) * CELL_GAP
        val left = (width - boardSize) / 2
        val top = (height - boardSize) / 2
        val mx = event.x().toInt()
        val my = event.y().toInt()
        for (index in 0 until GRID_CELLS) {
            val x = left + (index % GRID_SIDE) * (CELL_SIZE + CELL_GAP)
            val y = top + (index / GRID_SIDE) * (CELL_SIZE + CELL_GAP)
            if (mx in x until x + CELL_SIZE && my in y until y + CELL_SIZE) {
                handleCellClick(index)
                return true
            }
        }
        return super.mouseClicked(event, doubleClick)
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        if (event.key() == InputConstants.KEY_R) {
            startNewRun()
            return true
        }
        return super.keyPressed(event)
    }

    private fun handleCellClick(index: Int) {
        if (index != sequence[clickIndex]) {
            phase = Phase.FAILED
            ClientFeedback.playSound(SoundEvents.ANVIL_LAND, volume = 0.6f, pitch = 0.8f)
            return
        }
        ClientFeedback.playSound(SoundEvents.NOTE_BLOCK_PLING.value(), volume = 0.7f, pitch = 1.0f + clickIndex * 0.1f)
        clickIndex++
        if (clickIndex >= round) {
            if (round >= MAX_ROUND) {
                val elapsed = (nowMs() - startedAtMs).coerceAtLeast(1L)
                finishedMs = elapsed
                bestMs = bestMs?.let { minOf(it, elapsed) } ?: elapsed
                phase = Phase.DONE
                ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP, volume = 1f, pitch = 1.2f)
            } else {
                round++
                showingIndex = 0
                phase = Phase.SHOWING
                phaseAtMs = nowMs() + 250L
            }
        }
    }

    private fun formatMs(ms: Long): String = "${ms / 1000}.${((ms % 1000) / 10).toString().padStart(2, '0')}s"

    private companion object {
        const val GRID_SIDE = 4
        const val GRID_CELLS = GRID_SIDE * GRID_SIDE
        const val MAX_ROUND = 5
        const val CELL_SIZE = 38
        const val CELL_GAP = 6
        const val FLASH_INTERVAL_MS = 450L
        const val FLASH_LIT_MS = 300L
        const val FLASH_COLOR = 0xFF55FF55.toInt()
    }
}
