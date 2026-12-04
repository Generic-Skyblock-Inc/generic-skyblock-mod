package dev.gsm.features.farming

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.ui.hud.HudContent
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import net.minecraft.client.Minecraft
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs

@GsmFeature
internal object YawAndPitch : Feature(
    "yaw_and_pitch", "Yaw and Pitch", "view angles and the best angles for the held crop",
    Category.FARMING, setOf(SkyBlockIsland.GARDEN),
) {
    private val anglesHud = hud("yaw_pitch", "Yaw and Pitch", HudBounds(x = 0f, y = 24f, anchor = HudAnchor.CENTER), listOf(
        "Yaw: 90.00", "Pitch: 0.00", "Wheat angle: 90 / 0",
    ))
    private val angleHints = toggle("angle_hints", "Crop Angle Hints", true)

    private val decimals = NumberFormat.getNumberInstance(Locale.US).apply {
        minimumFractionDigits = 2
        maximumFractionDigits = 2
    }
    private val heldTool = HeldToolSampler()

    init {
        listen<ClientTickEvent>(GsmMod.events) { heldTool.sample(it.client) }
        GsmMod.events.subscribe<WorldChangeEvent> { heldTool.clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { heldTool.clear() }
        HudManager.registerCustomHud(this, anglesHud, everyFrame = true) { preview -> if (preview) previewContent() else anglesContent() }
    }

    override fun onDisable() = heldTool.clear()

    private fun anglesContent(): HudContent? {
        val crop = heldTool.crop ?: return null
        val player = Minecraft.getInstance().player ?: return null
        val yaw = FarmingStatsLogic.wrapDegrees(player.yRot)
        val pitch = player.xRot
        val lines = buildList {
            if (!angleHints.value) {
                add(plainAngleLine("Yaw", decimals.format(yaw)))
                add(plainAngleLine("Pitch", decimals.format(pitch)))
                return@buildList
            }
            val target = FarmingStatsLogic.optimalAngles(crop)
            val yawOff = FarmingStatsLogic.yawOffset(yaw, target.yaw)
            val pitchOff = pitch - target.pitch
            add(angleLine("Yaw", yaw, yawOff))
            add(angleLine("Pitch", pitch, pitchOff))
            add(targetLine(crop.displayName, angle(target.yaw), angle(target.pitch)))
        }
        return HudContent(lines)
    }

    private fun previewContent(): HudContent = HudContent(listOf(
        plainAngleLine("Yaw", "90.00"),
        plainAngleLine("Pitch", "0.00"),
        targetLine("Wheat", "90", "0"),
    ))

    private fun plainAngleLine(label: String, value: String): HudLine = HudText.line(label, value, HudText.AQUA)

    private fun targetLine(crop: String, yaw: String, pitch: String): HudLine = HudText.line("$crop angle", "$yaw / $pitch", HudText.GOOD)

    private fun angleLine(label: String, value: Float, offset: Float): HudLine {
        val color = if (abs(offset) <= ANGLE_TOLERANCE) HudText.GOOD else HudText.BAD
        val sign = if (offset > 0) "+" else ""
        return HudLine(listOf(
            HudSpan("$label: ", HudText.LABEL),
            HudSpan(decimals.format(value), HudText.VALUE),
            HudSpan(" ($sign${decimals.format(offset)})", color),
        ))
    }

    private fun angle(value: Float): String = if (value % 1f == 0f) value.toInt().toString() else value.toString()

    private const val ANGLE_TOLERANCE = 0.5f
}
