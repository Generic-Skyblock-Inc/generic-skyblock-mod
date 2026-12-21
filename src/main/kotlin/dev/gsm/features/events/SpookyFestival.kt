package dev.gsm.features.events

import dev.gsm.GsmMod
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.formatRemaining
import dev.gsm.util.nowMs
import net.minecraft.ChatFormatting
import net.minecraft.sounds.SoundEvents

@GsmFeature
internal object SpookyFestival : Feature(
    "spooky_festival", "Spooky Festival", "primal fear timer, quick maths and chest alerts", Category.EVENTS,
    defaultEnabled = true,
) {
    private val showHud = group("Primal Fear") { toggle("show_hud", "Spooky HUD", true) }
    private val spookyHud = group("Primal Fear") {
        hud("spooky_hud", "Primal Fear", HudBounds(x = 8f, y = 152f), listOf("primal fear: 2m 10s"), toggle = showHud)
    }
    private val primalFearAlert = group("Primal Fear") { toggle("primal_fear_alert", "Primal Fear Ready Alert", true) }
    private val mathSolver = group("Solvers & Chests") {
        toggle("math_solver", "Quick Maths Solver", true).describedAs("click the answer to put it in chat")
    }
    private val spookyChestAlert = group("Solvers & Chests") { toggle("spooky_chest_alert", "Spooky Chest Alert", true) }
    private val spookyChestSound = group("Solvers & Chests") {
        toggle("spooky_chest_sound", "Spooky Chest Sound", true, spookyChestAlert::value)
    }

    private var primalFearAt: Long? = null
    private var primalFearNotified = false

    init {
        listen<ChatMessageEvent>(GsmMod.events, handler = ::onChat)
        listen<ClientTickEvent>(GsmMod.events) {
            if (GsmMod.skyBlock.inSkyBlock) tickPrimalFear(nowMs())
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> {
            clearTimers()
        }
        HudManager.registerLineHud(this, spookyHud, preview = { listOf(primalFearLine(PREVIEW_PRIMAL_FEAR_MS)) }, lines = ::hudLines)
    }

    override fun onDisable() = clearTimers()

    private fun clearTimers() {
        primalFearAt = null
        primalFearNotified = false
    }

    private fun onChat(event: ChatMessageEvent) {
        if (event.actionbar || !GsmMod.skyBlock.inSkyBlock) return
        val plain = event.plain
        if (SpookyLogic.isPrimalFearSpawn(plain)) {
            primalFearAt = nowMs()
            primalFearNotified = false
            return
        }
        SpookyLogic.mathQuestion(plain)?.let { question ->
            if (mathSolver.value) showMathAnswer(question)
            return
        }
        val chest = SpookyLogic.chest(plain) ?: return
        if (!spookyChestAlert.value) return
        ClientFeedback.sendTitle(chest.title, "", ChatFormatting.GOLD, stay = 35)
        if (spookyChestSound.value) ClientFeedback.playSound(SoundEvents.NOTE_BLOCK_PLING.value(), volume = 1f, pitch = 1.5f)
    }

    private fun showMathAnswer(question: String) {
        val answer = SpookyLogic.solve(question) ?: return
        ClientFeedback.prefillChat("quick maths: $answer (click to put it in chat)", answer.toString())
    }

    private fun tickPrimalFear(now: Long) {
        val spawnedAt = primalFearAt ?: return
        val readyAt = SpookyLogic.primalFearReadyAt(spawnedAt, SpookyLogic.fear(GsmMod.skyBlock.tabLines))
        if (now - readyAt > PRIMAL_FEAR_FORGET_MS) {
            primalFearAt = null
            return
        }
        if (now < readyAt || primalFearNotified) return
        primalFearNotified = true
        if (primalFearAlert.value) PopupManager.toast("primal fear ready", "", sound = SoundEvents.NOTE_BLOCK_PLING.value(), tag = "spooky_primal_fear")
    }

    private fun hudLines(): List<HudLine> {
        if (!GsmMod.skyBlock.inSkyBlock) return emptyList()
        val spawnedAt = primalFearAt ?: return emptyList()
        val left = SpookyLogic.primalFearReadyAt(spawnedAt, SpookyLogic.fear(GsmMod.skyBlock.tabLines)) - nowMs()
        return listOf(primalFearLine(left))
    }

    private fun primalFearLine(leftMs: Long): HudLine =
        if (leftMs > 0) HudText.line("primal fear", formatRemaining(leftMs), HudText.AQUA) else HudText.line("primal fear", "ready", HudText.GOOD)

    private const val PRIMAL_FEAR_FORGET_MS = 20 * 60_000L
    private const val PREVIEW_PRIMAL_FEAR_MS = 130_000L
}
