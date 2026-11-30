package dev.gsm.features.general

import dev.gsm.util.formatCoins
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.text.NumberFormat
import java.util.Locale

internal enum class PresenceLine(val label: String) { PURSE("Purse"), BITS("Bits"), AREA("Area"), CUSTOM("custom text") }

internal data class PresenceActivity(val details: String?, val state: String?, val startedAtEpochSeconds: Long?)

internal data class PresenceSnapshot(
    val island: String?,
    val area: String?,
    val purse: Double?,
    val bits: Long?,
    val startedAtEpochSeconds: Long?,
    val customText: String = "",
)

internal object DiscordPresenceLogic {
    private const val MIN_FIELD = 2
    private const val MAX_FIELD = 128
    private val applicationId = Regex("""\d{17,20}""")
    private val bitsFormat = NumberFormat.getIntegerInstance(Locale.US)

    fun validApplicationId(id: String): Boolean = applicationId.matches(id.trim())

    fun activity(snapshot: PresenceSnapshot, line: PresenceLine): PresenceActivity {
        val island = snapshot.island ?: "SkyBlock"
        val state = when (line) {
            PresenceLine.PURSE -> snapshot.purse?.takeIf(Double::isFinite)?.let { "Purse: ${formatCoins(it)}" }
            PresenceLine.BITS -> snapshot.bits?.let { "Bits: ${bitsFormat.format(it)}" }
            PresenceLine.AREA -> snapshot.area?.takeIf { it != island }
            PresenceLine.CUSTOM -> snapshot.customText
        }
        return PresenceActivity(field(island), state?.let(::field), snapshot.startedAtEpochSeconds?.takeIf { it > 0 })
    }

    fun handshake(applicationId: String): String = buildJsonObject {
        put("v", 1)
        put("client_id", applicationId.trim())
    }.toString()

    fun setActivity(pid: Long, activity: PresenceActivity?, nonce: String): String = buildJsonObject {
        put("cmd", "SET_ACTIVITY")
        putJsonObject("args") {
            put("pid", pid)
            if (activity == null) put("activity", JsonNull) else put("activity", activityJson(activity))
        }
        put("nonce", nonce)
    }.toString()

    private fun activityJson(activity: PresenceActivity): JsonObject = buildJsonObject {
        activity.details?.let { put("details", it) }
        activity.state?.let { put("state", it) }
        activity.startedAtEpochSeconds?.let { start -> putJsonObject("timestamps") { put("start", start) } }
    }

    private fun field(text: String): String? = text.trim().take(MAX_FIELD).takeIf { it.length >= MIN_FIELD }
}
