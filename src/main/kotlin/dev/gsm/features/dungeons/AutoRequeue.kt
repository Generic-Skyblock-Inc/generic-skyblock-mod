package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.chat.PartyCommands
import dev.gsm.features.chat.RunEndParser
import dev.gsm.util.ClientFeedback
import dev.gsm.util.nowMs
import dev.gsm.util.stripFormatting

@GsmFeature
internal object AutoRequeue : Feature(
    "auto_requeue", "Auto Requeue", "runs /instancerequeue after a dungeon ends", Category.DUNGEONS,
    islands = setOf(SkyBlockIsland.CATACOMBS),
) {
    private val delaySec = slider("delay_sec", "Delay (seconds)", 3.0, 1.0..10.0)
    private val respectDowntime = toggle("respect_downtime", "Cancel on Downtime (!dt)", true)
    private val abortOnLeave = toggle("abort_on_leave", "Cancel When Someone Leaves", true)

    private val scheduler = AutoRequeueScheduler()
    private var run = -1
    private val party = AutoRequeueLogic()

    init {
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar) return@listen
            syncRun()
            val clean = stripFormatting(event.plain).trim()
            if (party.recordPartyLeave(clean) && abortOnLeave.value) {
                if (scheduler.cancel()) ClientFeedback.sendClientMessage("auto requeue cancelled: party member left")
                return@listen
            }
            if (!RunEndParser.isRunEnd(clean) && DungeonBossParser.parse(clean) != DungeonBossMessage.RunCompleted) return@listen
            if (abortOnLeave.value && party.blocksRequeue) {
                ClientFeedback.sendClientMessage("auto requeue skipped: party member left")
                return@listen
            }
            if (respectDowntime.value && PartyCommands.blocksRequeue()) {
                ClientFeedback.sendClientMessage("auto requeue skipped: downtime requested")
                return@listen
            }
            val now = nowMs()
            val delayMs = (delaySec.value * 1_000.0).toLong().coerceAtLeast(1_000L)
            val cooldownMs = DungeonTimers.requeueRemainingMs(now) ?: 0L
            scheduler.schedule(now, delayMs, cooldownMs)
        }
        listen<ClientTickEvent>(GsmMod.events) { event ->
            syncRun()
            if (respectDowntime.value && PartyCommands.blocksRequeue()) {
                if (scheduler.cancel()) ClientFeedback.sendClientMessage("auto requeue cancelled: downtime requested")
                return@listen
            }
            if (scheduler.pollReady(nowMs())) {
                if (abortOnLeave.value && party.blocksRequeue) {
                    ClientFeedback.sendClientMessage("auto requeue cancelled: party member left")
                } else {
                    event.client.connection?.sendCommand("instancerequeue")
                }
            }
        }
        GsmMod.events.subscribe<WorldChangeEvent> { reset() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { reset() }
    }

    override fun onDisable() {
        reset()
        DungeonTimers.clearRequeueIfUnused()
    }

    private fun reset() {
        scheduler.clear()
        party.clear()
    }

    private fun syncRun() {
        if (run == DungeonState.run) return
        run = DungeonState.run
        reset()
    }
}

internal class AutoRequeueLogic {
    private val disconnected = mutableSetOf<String>()
    private var memberLeft = false

    val blocksRequeue: Boolean get() = memberLeft || disconnected.isNotEmpty()

    fun recordPartyLeave(clean: String): Boolean {
        val change = connectionChange.matchEntire(clean)
        if (change != null) {
            val name = change.groupValues[1].lowercase()
            if (change.groupValues[2] == "rejoined") disconnected.remove(name) else disconnected.add(name)
            return false
        }
        if (!isPartyLeave(clean)) return false
        memberLeft = true
        return true
    }

    fun clear() {
        disconnected.clear()
        memberLeft = false
    }

    companion object {
        private const val MEMBER = """(?:\[[^]]+]\s*)?(\w{1,16})(?: [ቾ⚒])?"""
        private val connectionChange = Regex(
            """(?:The party leader,? )?$MEMBER has (rejoined|disconnected, they have 5 minutes to rejoin before (?:they are removed from the party|the party is disbanded))\.""",
        )
        private val leave = Regex(
            listOf(
                """$MEMBER (?:has |have )?left the party""",
                """$MEMBER (?:has been|have been|was|were) (?:removed|kicked) from (?:the|your) party(?: by $MEMBER| because .+)?""",
                """$MEMBER (?:has )?disbanded the party""",
                """(?:Your|The) party has been disbanded""",
                """The party was disbanded because .+""",
                """The party was transferred to $MEMBER because $MEMBER left""",
            ).joinToString("|", "(?:", ")[.!]?"),
            RegexOption.IGNORE_CASE,
        )

        fun isPartyLeave(clean: String): Boolean = ':' !in clean && leave.matches(clean)
    }
}

internal class AutoRequeueScheduler {
    private var executeAtMs: Long? = null
    private var firedThisRun = false

    fun schedule(nowMs: Long, delayMs: Long, cooldownRemainingMs: Long): Boolean {
        if (firedThisRun || executeAtMs != null) return false
        executeAtMs = nowMs + maxOf(delayMs, cooldownRemainingMs + 250L)
        return true
    }

    fun pollReady(nowMs: Long): Boolean {
        val target = executeAtMs ?: return false
        if (nowMs < target) return false
        executeAtMs = null
        firedThisRun = true
        return true
    }

    fun cancel(): Boolean {
        val wasPending = executeAtMs != null
        executeAtMs = null
        return wasPending
    }

    fun clear() {
        executeAtMs = null
        firedThisRun = false
    }
}
