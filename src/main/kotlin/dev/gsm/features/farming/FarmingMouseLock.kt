package dev.gsm.features.farming

import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.HudRenderEvent
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.skija.RoundedBoxes
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ColorUtil
import dev.gsm.util.InputUtil
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import kotlin.math.cbrt

internal enum class MouseMode { FREE, LOCKED, REDUCED }

internal object MouseLockLogic {
    private const val OPTION_SCALE = 0.6
    private const val OPTION_OFFSET = 0.2

    fun sensitivity(option: Double, mode: MouseMode, reducedPercent: Double): Double = when (mode) {
        MouseMode.FREE -> option
        MouseMode.LOCKED -> -OPTION_OFFSET / OPTION_SCALE
        MouseMode.REDUCED -> {
            val factor = cbrt((reducedPercent / 100).coerceIn(0.0, 1.0))
            ((option * OPTION_SCALE + OPTION_OFFSET) * factor - OPTION_OFFSET) / OPTION_SCALE
        }
    }

    fun toggled(current: MouseMode, pressed: MouseMode): MouseMode = if (current == pressed) MouseMode.FREE else pressed
}

@GsmFeature
internal object FarmingMouseLock : Feature(
    "farming_mouse_lock", "Farming Mouse Lock", "lock or slow your mouse while farming",
    Category.FARMING, setOf(SkyBlockIsland.GARDEN),
) {
    private val lockKey = keybind("lock_key", "Lock Mouse Key")
    private val reduceKey = keybind("reduce_key", "Reduce Sensitivity Key")
    private val reducedPercent = slider("reduced_percent", "Reduced Sensitivity %", 25.0, 1.0..90.0)
    private val autoReduce = toggle("auto_reduce", "Reduce While Holding a Farming Tool")
    private val groundOnly = toggle("ground_only", "Only Lock on Ground")

    @Volatile
    private var manual = MouseMode.FREE

    @Volatile
    private var holdingTool = false

    @Volatile
    private var airborne = false

    init {
        listen<KeyPressEvent>(GsmMod.events) { event ->
            if (event.consumed || Minecraft.getInstance().gui.screen() != null) return@listen
            val pressed = when {
                InputUtil.matchesKey(lockKey.value, event.key) -> MouseMode.LOCKED
                InputUtil.matchesKey(reduceKey.value, event.key) -> MouseMode.REDUCED
                else -> return@listen
            }
            manual = MouseLockLogic.toggled(manual, pressed)
            ClientFeedback.sendActionbar(when (manual) {
                MouseMode.FREE -> "mouse unlocked"
                MouseMode.LOCKED -> "mouse locked"
                MouseMode.REDUCED -> "sensitivity reduced"
            })
            event.consume()
        }
        GsmMod.events.subscribe<ClientTickEvent>(enabledCheck = { enabled || isActive() }) { tick(it.client) }
        listen<HudRenderEvent>(GsmMod.events) { renderBadge(it.graphics) }
        GsmMod.events.subscribe<WorldChangeEvent> { release() }
    }

    override fun onDisable() = release()

    @JvmStatic
    fun sensitivity(option: Double): Double = MouseLockLogic.sensitivity(option, activeMode(), reducedPercent.value)

    private fun activeMode(): MouseMode = when {
        manual == MouseMode.LOCKED && airborne -> MouseMode.FREE
        manual != MouseMode.FREE -> manual
        holdingTool -> MouseMode.REDUCED
        else -> MouseMode.FREE
    }

    private fun renderBadge(graphics: GuiGraphicsExtractor) {
        val (text, color) = when (activeMode()) {
            MouseMode.LOCKED -> "Mouse Locked" to HudText.BAD
            MouseMode.REDUCED -> "Sensitivity Reduced" to HudText.WARN
            MouseMode.FREE -> return
        }
        val font = Minecraft.getInstance().font
        val width = font.width(text) + 12
        val height = font.lineHeight + 6
        val x = (graphics.guiWidth() - width) / 2
        val y = (graphics.guiHeight() - BADGE_BOTTOM_OFFSET).coerceAtLeast(4)
        RoundedBoxes.outlined(graphics, x, y, x + width, y + height, BADGE_BG, ColorUtil.withAlpha(color, 0xC0))
        graphics.text(font, text, x + 6, y + 3, color, true)
    }

    private const val BADGE_BG = 0xD8171C20.toInt()
    private const val BADGE_BOTTOM_OFFSET = 86

    private fun isActive(): Boolean = manual != MouseMode.FREE || holdingTool || airborne

    private fun tick(client: Minecraft) {
        if (!enabled || !GsmMod.skyBlock.inSkyBlock || GsmMod.skyBlock.island != SkyBlockIsland.GARDEN) {
            if (isActive()) release()
            return
        }
        val id = client.player?.let { SkyBlockItemUtil.metadata(it.mainHandItem).id }
        holdingTool = autoReduce.value && FarmingStatsLogic.toolCrop(id, night = false) != null
        airborne = groundOnly.value && client.player?.onGround() == false
    }

    private fun release() {
        if (manual != MouseMode.FREE) ClientFeedback.sendActionbar("mouse unlocked")
        manual = MouseMode.FREE
        holdingTool = false
        airborne = false
    }
}
