package dev.gsm.features.general

import com.mojang.brigadier.builder.LiteralArgumentBuilder
import dev.gsm.GsmMod
import dev.gsm.command.GsmCommand
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.SoundPlayCheck
import dev.gsm.core.event.SoundVolumeCheck
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.util.ClientFeedback
import dev.gsm.util.nowMs
import dev.gsm.util.stripFormatting
import net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource
import net.minecraft.client.Minecraft
import net.minecraft.client.resources.sounds.SoundInstance
import java.util.Locale
import kotlin.math.roundToInt

@GsmFeature
internal object SoundBlocker : Feature(
    "sound_blocker", "Sound Manager", "mutes or scales volume per sound id", Category.GENERAL,
) {
    private val sounds = text("sounds", "Sound Rules")
        .describedAs("sound ids or id=percent, comma separated, * at end matches a prefix")
    private val logSounds = toggle("log_sounds", "Print Sound IDs in Chat")
    private val blockAbilityCooldownSound = toggle("block_ability_cooldown_sound", "Mute Ability Cooldown Sound")
        .describedAs("mutes the error sound when an ability is on cooldown or out of mana")
    private val recentlyLogged = mutableMapOf<String, Long>()
    private val recentIds = ArrayDeque<String>()

    @Volatile
    private var cooldownChatAt = 0L

    @Volatile
    private var parsed = SoundBlockerLogic.Parsed("", emptyList())

    init {
        action("open_manager", "Open Sound Manager") { openManager() }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar || !blockAbilityCooldownSound.value) return@listen
            if (SoundBlockerLogic.isAbilityCooldownChat(event.plain)) cooldownChatAt = nowMs()
        }
        listen<SoundPlayCheck>(GsmMod.events) { check ->
            val id = check.sound.identifier.toString()
            recordRecent(id)
            if (logSounds.value) log(id)
            if (blockAbilityCooldownSound.value &&
                SoundBlockerLogic.isAbilityCooldownSound(id, safePitch(check.sound, id), nowMs() - cooldownChatAt)
            ) {
                check.cancel()
                return@listen
            }
            val scale = SoundBlockerLogic.volumeScale(id, rules())
            if (scale != null && scale <= 0f) check.cancel()
        }
        listen<SoundVolumeCheck>(GsmMod.events) { check ->
            val scale = SoundBlockerLogic.volumeScale(check.sound.identifier.toString(), rules())
            if (scale != null) check.multiply(scale)
        }
    }

    override fun onDisable() {
        recentlyLogged.clear()
        cooldownChatAt = 0L
    }

    @GsmCommand
    internal fun command(): LiteralArgumentBuilder<FabricClientCommandSource> = literal("sounds").executes { context ->
        context.source.client.schedule(::openManager)
        1
    }

    private fun openManager() {
        val gui = Minecraft.getInstance().gui
        gui.setScreen(SoundManagerScreen(gui.screen()))
    }

    internal fun currentRules(): List<SoundBlockerLogic.Rule> = rules()

    internal fun recentSounds(): List<String> = synchronized(recentIds) { recentIds.toList() }

    internal fun setSoundVolume(id: String, percent: Int) {
        val trimmed = id.trim()
        if (SoundBlockerLogic.normalizeId(trimmed).isEmpty()) return
        val updated = SoundBlockerLogic.upsert(rules(), trimmed, percent.coerceIn(0, 100))
        sounds.value = SoundBlockerLogic.format(updated)
    }

    internal fun removeRule(id: String) {
        val trimmed = id.trim()
        val prefix = trimmed.endsWith('*')
        val normalized = SoundBlockerLogic.normalizeId(trimmed)
        val updated = rules().filterNot { it.id == normalized && it.prefix == prefix }
        sounds.value = SoundBlockerLogic.format(updated)
    }

    private fun safePitch(sound: SoundInstance, id: String): Float {
        if (id != "minecraft:entity.enderman.teleport") return 1f
        if (sound.sound == null) {
            val client: Minecraft? = Minecraft.getInstance()
            val manager = client?.soundManager ?: return 1f
            //? if >=26.3 {
            /*sound.getOrResolve(manager)
            *///?} else {
            sound.resolve(manager)
            //?}
        }
        return if (sound.sound == null) 1f else runCatching { sound.pitch }.getOrDefault(1f)
    }

    private fun recordRecent(id: String) {
        synchronized(recentIds) {
            recentIds.remove(id)
            recentIds.addFirst(id)
            while (recentIds.size > MAX_RECENT_SOUNDS) recentIds.removeLast()
        }
    }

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
    private const val MAX_RECENT_SOUNDS = 40
}

internal object SoundBlockerLogic {
    data class Rule(val id: String, val prefix: Boolean, val volumePercent: Int = 0)

    data class Parsed(val source: String, val rules: List<Rule>)

    private const val COOLDOWN_WINDOW_MS = 180L
    private const val DEFAULT_NAMESPACE = "minecraft"

    fun normalizeId(raw: String): String {
        val trimmed = raw.trim().lowercase(Locale.ROOT).removeSuffix("*")
        if (trimmed.isEmpty()) return ""
        return if (':' in trimmed) trimmed else "$DEFAULT_NAMESPACE:$trimmed"
    }

    fun parse(setting: String): List<Rule> = setting.split(',').mapNotNull { entry ->
        val trimmed = entry.trim().lowercase(Locale.ROOT)
        if (trimmed.isEmpty()) return@mapNotNull null
        val eq = trimmed.indexOf('=')
        val rawId = if (eq >= 0) trimmed.substring(0, eq).trim() else trimmed
        val volume = if (eq >= 0) {
            trimmed.substring(eq + 1).trim().removeSuffix("%").toDoubleOrNull()?.roundToInt()?.coerceIn(0, 100) ?: 0
        } else 0
        val prefix = rawId.endsWith('*')
        val id = normalizeId(rawId)
        Rule(id, prefix, volume).takeIf { id.isNotEmpty() }
    }

    fun upsert(rules: List<Rule>, id: String, volumePercent: Int): List<Rule> {
        val normalized = normalizeId(id)
        val prefix = id.trim().endsWith('*')
        val next = Rule(normalized, prefix, volumePercent.coerceIn(0, 100))
        val index = rules.indexOfFirst { it.id == normalized && it.prefix == prefix }
        if (index < 0) return rules + next
        return rules.toMutableList().apply { this[index] = next }
    }

    fun format(rules: List<Rule>): String = rules.joinToString(", ") { rule ->
        val base = if (rule.prefix) "${rule.id}*" else rule.id
        if (rule.volumePercent == 0) base else "$base=${rule.volumePercent}"
    }

    fun matches(id: String, rules: List<Rule>): Boolean =
        volumeScale(id, rules)?.let { it <= 0f } == true

    fun volumeScale(id: String, rules: List<Rule>): Float? {
        val match = rules.firstOrNull { if (it.prefix) id.startsWith(it.id) else id == it.id } ?: return null
        return match.volumePercent / 100f
    }

    fun isAbilityCooldownChat(raw: String): Boolean {
        val clean = stripFormatting(raw).trim()
        return clean.startsWith("This ability is on cooldown for ") || clean == "You don't have enough mana!"
    }

    fun isAbilityCooldownSound(id: String, pitch: Float, elapsedMs: Long): Boolean {
        if (elapsedMs !in 0L..COOLDOWN_WINDOW_MS) return false
        return (id == "minecraft:entity.enderman.teleport" && pitch <= 0.1f) || id == "minecraft:block.note_block.bass"
    }
}
