package dev.gsm.features.chat

import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.mining.CommissionWaypointsLogic
import dev.gsm.util.cleanText
import java.util.Locale

internal object AbiphoneHelperLogic {
    data class CallTarget(val command: String, val label: String)

    data class ChatPrompt(val text: String, val command: String)

    sealed interface BadSignal {
        data class Named(val target: CallTarget) : BadSignal
        data object Generic : BadSignal
    }

    const val CALL_MISMYLA_COMMAND = "/call mismyla"
    const val CALL_MISMYLA_TEXT = "commission complete, click to call mismyla"
    const val REMEMBER_WINDOW_MS = 15_000L
    const val NAMED_DEDUPE_MS = 1_500L
    const val COMMISSION_DEDUPE_MS = 10_000L

    private val callCommandPattern = Regex("""^call\s+(.+)$""", RegexOption.IGNORE_CASE)
    private val whitespace = Regex("""\s+""")
    private val safeCallArg = Regex("""^[A-Za-z0-9 _'.-]{1,48}$""")
    private val abiphoneTitle = Regex("""^A[bⒷ]iphone(?:\b.*)?$""", RegexOption.IGNORE_CASE)
    private val npcPhoneLine = Regex("""^\[NPC]\s+([^:]+?):\s*✆\s*(.+)$""")
    private val abiphoneLine = Regex("""^(?:\[✆]|✆)\s*(.+)$""")
    private val fredBadSignalLines = setOf(
        "I can't really hear you right now, the signal is really bad!",
        "I'm not interested in extending my anvil warranty.",
        "You're breaking up, I CAN'T HEAR YOU!",
        "What are you saying, the forge is in the omelette???",
        "All I hear is crackling, the signal is really bad down here.",
    )
    private val npcBadSignalBody = Regex(
        """\b(?:bad signal|signal is (?:really |too )?(?:bad|weak|poor)|breaking up|all i hear is crackling|signal lost|lost signal)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val genericBadSignalBody = Regex(
        """\b(?:bad signal|weak signal|poor signal|signal (?:was |is )?(?:too )?(?:bad|weak|poor)|signal lost|lost signal|call (?:failed|dropped))\b""",
        RegexOption.IGNORE_CASE,
    )
    private val permanentNoSignal = Regex("""\b(?:no reception|no signal)\b""", RegexOption.IGNORE_CASE)
    private val commissionCompletePattern = Regex(
        """^(?:(.+?)\s+)?Commission Complete!(?:\s+Visit\s+.+to claim your rewards!)?$""",
        RegexOption.IGNORE_CASE,
    )

    private val contactCommands = mapOf(
        "captain ahone" to "ahone",
        "clerk seraphine" to "seraphine",
        "fear mongerer" to "fearmongerer",
        "frozen alex" to "frozen_alex",
        "jotraeline greatforge" to "jotraeline",
        "junker joel" to "junker_joel",
        "lumber merchant" to "lumber_merchant",
        "mad redstone engineer" to "redstone",
        "maddox the slayer" to "maddox",
        "plumber joe" to "plumberjoe",
        "queen mismyla" to "mismyla",
        "queen nyx" to "nyx",
        "spider tamer" to "spider_tamer",
        "st. jerry" to "st_jerry",
        "tia the fairy" to "tia",
        "wool weaver" to "woolweaver",
    )

    fun parseCallCommand(rawCommand: String): CallTarget? {
        val cleaned = cleanText(rawCommand).removePrefix("/").trim()
        val rawArg = callCommandPattern.matchEntire(cleaned)?.groupValues?.get(1)?.trim() ?: return null
        val arg = whitespace.replace(rawArg, " ")
        if (!safeCallArg.matches(arg)) return null
        return CallTarget("/call $arg", arg.lowercase(Locale.ROOT).replace('_', ' '))
    }

    fun parseMenuContact(rawTitle: String, rawItemName: String): CallTarget? {
        if (!abiphoneTitle.matches(cleanText(rawTitle))) return null
        val name = cleanText(rawItemName)
        return contactCommandArg(name)?.let { CallTarget("/call $it", name.lowercase(Locale.ROOT)) }
    }

    fun contactCommandArg(rawName: String): String? {
        val name = cleanText(rawName)
        if (name.isEmpty()) return null
        val key = name.lowercase(Locale.ROOT)
        contactCommands[key]?.let { return it }
        val normalized = whitespace.replace(key, "_")
        return normalized.takeIf { safeCallArg.matches(it) }
    }

    fun badSignal(rawMessage: String): BadSignal? {
        val text = cleanText(rawMessage).replace('’', '\'')
        if (text.isEmpty()) return null
        npcPhoneLine.matchEntire(text)?.let { match ->
            val npcName = match.groupValues[1].trim()
            val body = match.groupValues[2].trim()
            val isFredFailure = npcName.equals("Fred", ignoreCase = true) && body in fredBadSignalLines
            if (isFredFailure || npcBadSignalBody.containsMatchIn(body)) {
                val arg = contactCommandArg(npcName) ?: return null
                return BadSignal.Named(CallTarget("/call $arg", npcName.lowercase(Locale.ROOT)))
            }
            return null
        }
        abiphoneLine.matchEntire(text)?.let { match ->
            val body = match.groupValues[1].trim()
            if (permanentNoSignal.containsMatchIn(body)) return null
            if (genericBadSignalBody.containsMatchIn(body)) return BadSignal.Generic
        }
        return null
    }

    fun redialPrompt(target: CallTarget): ChatPrompt =
        ChatPrompt("bad signal, click to call ${target.label}", target.command)

    fun canCallMismyla(island: SkyBlockIsland, area: String?): Boolean = when (island) {
        SkyBlockIsland.DWARVEN_MINES ->
            CommissionWaypointsLogic.region(island, area) == CommissionWaypointsLogic.Region.DWARVEN
        SkyBlockIsland.CRYSTAL_HOLLOWS -> true
        else -> false
    }

    fun completedCommissionName(rawMessage: String): String? {
        val clean = cleanText(rawMessage)
        if (clean.isEmpty() || ':' in clean) return null
        val match = commissionCompletePattern.matchEntire(clean) ?: return null
        return match.groupValues[1].trim().lowercase(Locale.ROOT)
    }

    internal class CallRedialTracker(
        private val rememberWindowMs: Long = REMEMBER_WINDOW_MS,
        private val dedupeMs: Long = NAMED_DEDUPE_MS,
    ) {
        private data class PendingCall(val target: CallTarget, val recordedAtMs: Long)

        private var pending: PendingCall? = null
        private var lastPromptCommand: String? = null
        private var lastPromptAtMs: Long? = null

        fun recordCommand(rawCommand: String, now: Long): CallTarget? {
            val target = parseCallCommand(rawCommand) ?: return null
            pending = PendingCall(target, now)
            return target
        }

        fun recordMenuClick(title: String, itemName: String, now: Long): CallTarget? {
            val target = parseMenuContact(title, itemName) ?: return null
            pending = PendingCall(target, now)
            return target
        }

        fun onChat(rawMessage: String, now: Long): ChatPrompt? {
            val remembered = activePending(now)
            val signal = badSignal(rawMessage) ?: return null
            val target = when (signal) {
                is BadSignal.Named -> signal.target
                BadSignal.Generic -> remembered?.target ?: return null
            }
            pending = null
            val lastAt = lastPromptAtMs
            if (lastAt != null && now >= lastAt && now - lastAt < dedupeMs && lastPromptCommand == target.command) {
                return null
            }
            lastPromptCommand = target.command
            lastPromptAtMs = now
            return redialPrompt(target)
        }

        fun reset() {
            pending = null
            lastPromptCommand = null
            lastPromptAtMs = null
        }

        private fun activePending(now: Long): PendingCall? {
            val current = pending ?: return null
            if (now < current.recordedAtMs || now - current.recordedAtMs > rememberWindowMs) {
                pending = null
                return null
            }
            return current
        }
    }

    internal class CommissionCallTracker(private val dedupeMs: Long = COMMISSION_DEDUPE_MS) {
        private val recent = HashMap<String, Long>()

        fun onChat(rawMessage: String, island: SkyBlockIsland, area: String?, now: Long): ChatPrompt? {
            if (!canCallMismyla(island, area)) return null
            val commission = completedCommissionName(rawMessage) ?: return null
            recent.entries.removeIf { (_, at) -> now < at || now - at >= dedupeMs }
            if (commission in recent) return null
            recent[commission] = now
            return ChatPrompt(CALL_MISMYLA_TEXT, CALL_MISMYLA_COMMAND)
        }

        fun reset() = recent.clear()
    }
}
