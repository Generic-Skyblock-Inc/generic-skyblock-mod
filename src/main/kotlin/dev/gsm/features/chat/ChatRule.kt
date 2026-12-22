package dev.gsm.features.chat

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement

@Serializable
internal enum class RuleMatch(val label: String) {
    @SerialName("contains") CONTAINS("Contains"),
    @SerialName("starts_with") STARTS_WITH("Starts With"),
    @SerialName("exact") EXACT("Exact"),
    @SerialName("regex") REGEX("Regex"),
}

@Serializable
internal enum class RuleAction(val label: String) {
    @SerialName("hide") HIDE("Hide"),
    @SerialName("replace") REPLACE("Replace"),
    @SerialName("alert") ALERT("Alert"),
}

@Serializable
internal data class ChatRule(
    val match: String = "",
    val mode: RuleMatch = RuleMatch.CONTAINS,
    @SerialName("match_case") val matchCase: Boolean = false,
    val action: RuleAction = RuleAction.HIDE,
    val text: String = "",
    val sound: Boolean = true,
    val enabled: Boolean = true,
) {
    val isBlank: Boolean get() = match.isBlank() && text.isBlank()

    fun sameAs(other: ChatRule): Boolean = copy(enabled = other.enabled) == other
}

internal object ChatRuleCodec {
    const val MAX_RULES = 100
    private const val MAX_STORED = 200
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encode(rules: List<ChatRule>): String = if (rules.isEmpty()) "" else json.encodeToString(rules)

    fun requireReadable(text: String): String {
        if (text.isBlank()) return text
        val entries = json.parseToJsonElement(text) as? JsonArray
        require(entries != null && (entries.isEmpty() || entries.any { rule(it) != null })) { "unreadable chat rules" }
        return text
    }

    fun decode(text: String): List<ChatRule> {
        if (text.isBlank()) return emptyList()
        val entries = try {
            json.parseToJsonElement(text) as? JsonArray
        } catch (_: SerializationException) {
            null
        }
        return entries.orEmpty().mapNotNull(::rule).filterNot(ChatRule::isBlank).take(MAX_STORED)
    }

    private fun rule(element: JsonElement): ChatRule? = try {
        json.decodeFromJsonElement(ChatRule.serializer(), element)
    } catch (_: SerializationException) {
        null
    }
}
