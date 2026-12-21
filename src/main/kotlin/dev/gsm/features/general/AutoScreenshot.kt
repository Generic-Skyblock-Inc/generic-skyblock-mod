package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.features.hud.RareDropParser
import dev.gsm.features.hud.RareDropPopups
import dev.gsm.util.ClientFeedback
import dev.gsm.util.nowMs
import dev.gsm.util.stripFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.Screenshot
import net.minecraft.network.chat.contents.TranslatableContents
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

@GsmFeature
internal object AutoScreenshot : Feature(
    "auto_screenshot", "Auto Screenshots", "takes screenshots on rare drops or chat matches", Category.GENERAL,
) {
    private val onRareDrops = group("Triggers") { toggle("on_rare_drops", "On Rare Drops", true) }
    private val customPatterns = group("Triggers") {
        text("custom_patterns", "Chat Triggers", "").describedAs("comma separated text or regex patterns")
    }
    private val useRegex = group("Triggers") { toggle("use_regex", "Regex Chat Triggers") }
    private val folder = group("Options") {
        text("folder", "Subfolder", "gsm").describedAs("saved inside screenshots/<subfolder>")
    }
    private val delayTicks = group("Options") {
        stepper("delay_ticks", "Delay (ticks)", 3.0, 0.0..20.0, 1.0) { "${it.toInt()}t" }
    }
    private val cooldownSec = group("Options") {
        stepper("cooldown_sec", "Cooldown (seconds)", 5.0, 1.0..60.0, 1.0) { "${it.toInt()}s" }
    }
    private val sendChatMessage = group("Options") { toggle("send_chat_message", "Send Chat Confirmation", true) }

    private var pendingTicks = -1
    private var pendingLabel = ""
    private var lastTakenAt = 0L
    private var cachedPatternSource = ""
    private var cachedUseRegex = false
    private var compiledRules: List<AutoScreenshotLogic.Rule> = emptyList()
    private val timestampFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss")

    init {
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar || !GsmMod.skyBlock.inSkyBlock) return@listen
            val clean = stripFormatting(event.plain).trim()
            if (clean.isEmpty()) return@listen
            if (onRareDrops.value && !RareDropPopups.enabled) {
                val drop = RareDropParser.parse(event.plain, Minecraft.getInstance().player?.gameProfile?.name)
                if (drop != null && drop.tier.rank >= RareDropParser.Tier.RARE.rank) {
                    schedule(drop.displayItem)
                    return@listen
                }
            }
            if (AutoScreenshotLogic.matches(clean, currentRules())) schedule("chat")
        }
        listen<ClientTickEvent>(GsmMod.events) { event ->
            if (pendingTicks < 0) return@listen
            if (pendingTicks-- > 0) return@listen
            capture(event.client, pendingLabel)
        }
    }

    override fun onDisable() {
        pendingTicks = -1
    }

    fun onRareDrop(itemName: String) {
        if (!enabled || !onRareDrops.value) return
        schedule(itemName)
    }

    private fun schedule(label: String) {
        val now = nowMs()
        if (now - lastTakenAt < (cooldownSec.value * 1_000).toLong()) return
        if (pendingTicks >= 0) return
        pendingLabel = label
        pendingTicks = delayTicks.value.toInt().coerceAtLeast(0)
    }

    private fun capture(client: Minecraft, label: String) {
        lastTakenAt = nowMs()
        val dir = client.gameDirectory
        val fileName = AutoScreenshotLogic.relativeFileName(folder.value, label, LocalDateTime.now().format(timestampFormat))
        val targetFile = File(File(dir, "screenshots"), fileName)
        targetFile.parentFile?.mkdirs()
        Screenshot.grab(dir, fileName, client.gameRenderer.mainRenderTarget(), 1) { result ->
            val failed = (result.contents as? TranslatableContents)?.key == "screenshot.failure"
            if (sendChatMessage.value) client.execute {
                if (failed) ClientFeedback.sendClientMessage(result.string.lowercase())
                else ClientFeedback.sendClientMessage("saved screenshot: $fileName")
            }
        }
    }

    private fun currentRules(): List<AutoScreenshotLogic.Rule> {
        val src = customPatterns.value
        val regex = useRegex.value
        if (src == cachedPatternSource && regex == cachedUseRegex) return compiledRules
        cachedPatternSource = src
        cachedUseRegex = regex
        compiledRules = AutoScreenshotLogic.parseRules(src, regex)
        return compiledRules
    }
}

internal object AutoScreenshotLogic {
    data class Rule(val literal: String?, val regex: Regex?)

    private val unsafeChars = Regex("""[^A-Za-z0-9_-]+""")

    fun parseRules(raw: String, useRegex: Boolean): List<Rule> = raw.split(',')
        .map(String::trim)
        .filter(String::isNotEmpty)
        .mapNotNull { token ->
            if (useRegex) runCatching { Rule(null, Regex(token, RegexOption.IGNORE_CASE)) }.getOrNull()
            else Rule(token.lowercase(), null)
        }

    fun matches(clean: String, rules: List<Rule>): Boolean {
        if (rules.isEmpty()) return false
        val lower = clean.lowercase()
        return rules.any { rule ->
            when {
                rule.regex != null -> rule.regex.containsMatchIn(clean)
                rule.literal != null -> rule.literal in lower
                else -> false
            }
        }
    }

    fun relativeFileName(subfolder: String, label: String, timestamp: String): String {
        val safeFolder = subfolder.trim().replace('\\', '/').split('/')
            .map { unsafeChars.replace(it, "").trim('_') }
            .filter { it.isNotEmpty() && it != "." && it != ".." }
            .joinToString("/")
        val safeLabel = unsafeChars.replace(label.trim(), "_").trim('_').take(40).ifEmpty { "capture" }
        val base = "${timestamp}_${safeLabel}.png"
        return if (safeFolder.isEmpty()) base else "$safeFolder/$base"
    }
}
