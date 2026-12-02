package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.event.SoundPlayCheck
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.util.ClientFeedback
import dev.gsm.util.nowMs

@GsmFeature
internal object SoundBlocker : Feature("sound_blocker", "Sound Blocker", "mutes sounds you list", Category.GENERAL) {
    private val sounds = text("sounds", "muted sounds").describedAs("sound ids, comma separated, * at the end matches a prefix")
    private val logSounds = toggle("log_sounds", "print sound ids in chat")
    private val recentlyLogged = mutableMapOf<String, Long>()

    @Volatile
    private var parsed = SoundBlockerLogic.Parsed("", emptyList())

    init {
        listen<SoundPlayCheck>(GsmMod.events) { check ->
            val id = check.sound.identifier.toString()
            if (logSounds.value) log(id)
            if (SoundBlockerLogic.matches(id, rules())) check.cancel()
        }
    }

    override fun onDisable() = recentlyLogged.clear()

    private fun rules(): List<SoundBlockerLogic.Rule> {
        val setting = sounds.value
        val cached = parsed
        if (cached.source == setting) return cached.rules
        return SoundBlockerLogic.Parsed(setting, SoundBlockerLogic.parse(setting)).also { parsed = it }.rules
    }

    private fun log(id: String) {
        val now = nowMs()
        val last = recentlyLogged[id]
        if (last != null && now - last < LOG_REPEAT_MS) return
        recentlyLogged[id] = now
        ClientFeedback.sendClientMessage("sound $id")
    }

    private const val LOG_REPEAT_MS = 3_000L
}

internal object SoundBlockerLogic {
    data class Rule(val id: String, val prefix: Boolean)

    data class Parsed(val source: String, val rules: List<Rule>)

    fun parse(setting: String): List<Rule> = setting.split(',').mapNotNull { entry ->
        val trimmed = entry.trim().lowercase()
        val prefix = trimmed.endsWith('*')
        val id = trimmed.removeSuffix("*").let { if (':' in it || it.isEmpty()) it else "$DEFAULT_NAMESPACE:$it" }
        Rule(id, prefix).takeIf { id.isNotEmpty() }
    }

    fun matches(id: String, rules: List<Rule>): Boolean =
        rules.any { if (it.prefix) id.startsWith(it.id) else id == it.id }

    private const val DEFAULT_NAMESPACE = "minecraft"
}
