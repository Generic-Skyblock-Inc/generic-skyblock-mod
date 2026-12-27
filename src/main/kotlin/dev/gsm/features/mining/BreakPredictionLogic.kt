package dev.gsm.features.mining

import dev.gsm.core.repo.NeuMiningBlock
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.util.cleanText

internal data class MiningPos(val x: Int, val y: Int, val z: Int)

internal data class ToolIdentity(val id: String, val uuid: String?)

internal data class MiningBlockSpec(
    val strength: Int,
    val breakingPower: Int,
    val instantAt30x: Boolean,
)

internal data class ServerUpdateOutcome(
    val clearedPrediction: Boolean,
    val needsRerender: Boolean,
    val extraRestored: List<MiningPos> = emptyList(),
)

internal class MiningBlockCatalog(blocks: List<NeuMiningBlock>) {
    private data class Key(val blockId: String, val islandMode: String?)

    private val entries = HashMap<Key, MiningBlockSpec?>()

    init {
        for (block in blocks) {
            if (block.strength <= 0) continue
            for (variant in block.variants) {
                val blockId = variant.blockId.lowercase()
                val spec = MiningBlockSpec(
                    strength = mithrilStrengths[blockId]?.takeIf { block.baseDrop == "MITHRIL_ORE" } ?: block.strength,
                    breakingPower = block.breakingPower.coerceAtLeast(0),
                    instantAt30x = isRegularBlock(block),
                )
                if (variant.islands.isEmpty()) {
                    putSpec(Key(blockId, null), spec)
                } else {
                    for (island in variant.islands) {
                        putSpec(Key(blockId, island.lowercase()), spec)
                    }
                }
            }
        }
    }

    fun lookup(blockId: String, islandMode: String?): MiningBlockSpec? {
        val normalizedId = blockId.lowercase()
        val normalizedMode = islandMode?.lowercase()
        if (normalizedMode != null) {
            val specificKey = Key(normalizedId, normalizedMode)
            if (specificKey in entries) return entries[specificKey]
        }
        return entries[Key(normalizedId, null)]
    }

    private fun putSpec(key: Key, spec: MiningBlockSpec) {
        if (key !in entries) {
            entries[key] = spec
        } else if (entries[key] != spec) {
            entries[key] = null
        }
    }

    private companion object {
        val mithrilStrengths = mapOf(
            "minecraft:gray_wool" to 500, "minecraft:cyan_terracotta" to 500, "minecraft:light_blue_wool" to 1500,
        )
        val regularBlockDrops = setOf("HARD_STONE", "STONE", "COBBLESTONE")

        fun isRegularBlock(block: NeuMiningBlock): Boolean =
            block.baseDrop in regularBlockDrops ||
                block.name.equals("Hardstone", ignoreCase = true) ||
                block.name.equals("Hard Stone", ignoreCase = true)
    }
}

internal object BreakPredictionLogic {
    const val MIN_SOFTCAP_TICKS = 4
    const val MAX_PREDICT_TICKS = 1_200
    const val DEFAULT_PING_MS = 150
    const val PING_MARGIN_MS = 250L
    const val MAX_PING_MS = 1_500
    const val MAX_TIMEOUT_MS = 2_000L
    const val MAX_SPEED_AGE_MS = 15_000L
    const val SPEED_SETTLE_MS = 2_000L
    const val WRONG_GUESS_LIMIT = 3
    const val PAUSE_DURATION_MS = 10_000L

    val allowedIslands: Set<SkyBlockIsland> = setOf(
        SkyBlockIsland.GOLD_MINE,
        SkyBlockIsland.DEEP_CAVERNS,
        SkyBlockIsland.DWARVEN_MINES,
        SkyBlockIsland.GLACITE_TUNNELS,
        SkyBlockIsland.CRYSTAL_HOLLOWS,
        SkyBlockIsland.MINESHAFT,
        SkyBlockIsland.CRIMSON_ISLE,
        SkyBlockIsland.THE_END,
        SkyBlockIsland.SPIDERS_DEN,
        SkyBlockIsland.JERRYS_WORKSHOP,
    )

    private val tabMiningSpeed = Regex("""^(?:[⸕\p{Co}]\s*)?Mining Speed:\s*(?:[⸕\p{Co}]\s*)?([\d,]+(?:\.\d+)?)$""")
    private val loreBreakingPower = Regex("""^(?:[\p{Co}]\s*)?Breaking Power\s+(\d+)$""")
    private val speedAbilities = setOf("Mining Speed Boost", "Maniac Miner", "Gemstone Infusion")

    fun isAllowed(inSkyBlock: Boolean, island: SkyBlockIsland): Boolean = inSkyBlock && island in allowedIslands

    fun parseTabMiningSpeed(tabLines: List<String>): Double? =
        tabLines.firstNotNullOfOrNull { line ->
            val raw = tabMiningSpeed.matchEntire(cleanText(line))?.groupValues?.get(1) ?: return@firstNotNullOfOrNull null
            raw.replace(",", "").toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 }
        }

    fun parseBreakingPower(lore: List<String>): Int? =
        lore.firstNotNullOfOrNull { line ->
            loreBreakingPower.matchEntire(cleanText(line))?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it >= 0 }
        }

    fun isSpeedAbilityUsed(rawChat: String): Boolean = MiningParsers.usedAbility(rawChat) in speedAbilities

    fun effectiveSpeed(miningSpeed: Double, hasMiningPenalty: Boolean): Double =
        if (hasMiningPenalty) miningSpeed / 5.0 else miningSpeed

    fun breakTicks(
        strength: Int,
        miningSpeed: Double,
        hasMiningPenalty: Boolean = false,
        instantAt30x: Boolean = false,
    ): Int? {
        if (strength <= 0 || !miningSpeed.isFinite() || miningSpeed <= 0.0) return null
        val effective = effectiveSpeed(miningSpeed, hasMiningPenalty)
        if (!effective.isFinite() || effective <= 0.0) return null
        val instant = if (instantAt30x) effective >= 30.0 * strength else effective > 60.0 * strength
        if (instant) return 1
        val ticks = Math.round((30.0 * strength) / effective)
        if (ticks <= 0L) return 1
        if (ticks > MAX_PREDICT_TICKS) return null
        return ticks.coerceAtLeast(MIN_SOFTCAP_TICKS.toLong()).toInt()
    }

    fun timeoutMs(pingMs: Int?): Long {
        val ping = (pingMs ?: DEFAULT_PING_MS).coerceIn(0, MAX_PING_MS).toLong()
        return (ping + PING_MARGIN_MS).coerceAtMost(MAX_TIMEOUT_MS)
    }
}

internal class BreakPredictionSession(
    private val maxSpeedAgeMs: Long = BreakPredictionLogic.MAX_SPEED_AGE_MS,
    private val speedSettleMs: Long = BreakPredictionLogic.SPEED_SETTLE_MS,
    private val wrongGuessLimit: Int = BreakPredictionLogic.WRONG_GUESS_LIMIT,
    private val pauseDurationMs: Long = BreakPredictionLogic.PAUSE_DURATION_MS,
) {
    private data class ActiveDig(
        val pos: MiningPos,
        val tool: ToolIdentity,
        val breakTicks: Int,
        val effectiveSpeed: Double,
        var elapsedTicks: Int,
        var lastTickId: Long,
        var invalidated: Boolean = false,
        var predicted: Boolean = false,
    )

    private data class PendingPrediction(
        val pos: MiningPos,
        val predictedAtMs: Long,
        val expiresAtMs: Long,
    )

    private var tabSpeed: Double? = null
    private var tabSpeedAtMs: Long = Long.MIN_VALUE
    private var currentTool: ToolIdentity? = null
    private var speedStaleUntilMs: Long = Long.MIN_VALUE
    private var staleBaselineSpeed: Double? = null
    private var activeDig: ActiveDig? = null
    private val pending = LinkedHashMap<MiningPos, PendingPrediction>()
    private var pausedUntilMs: Long = Long.MIN_VALUE

    var consecutiveWrongGuesses: Int = 0
        private set

    val hasSpeed: Boolean get() = tabSpeed != null
    val hasPending: Boolean get() = pending.isNotEmpty()
    val hasState: Boolean get() = activeDig != null || pending.isNotEmpty() || tabSpeed != null || currentTool != null

    fun isPending(pos: MiningPos): Boolean = pos in pending

    fun isPaused(nowMs: Long): Boolean = nowMs < pausedUntilMs

    fun observeTabSpeed(speed: Double?, nowMs: Long) {
        if (speed == null || !speed.isFinite() || speed <= 0.0) {
            tabSpeed = null
            tabSpeedAtMs = Long.MIN_VALUE
            activeDig?.invalidated = true
            return
        }
        val baseline = staleBaselineSpeed
        if (speedStaleUntilMs != Long.MIN_VALUE && (baseline == null || speed != baseline)) {
            speedStaleUntilMs = Long.MIN_VALUE
            staleBaselineSpeed = null
        }
        if (tabSpeed != null && speed != tabSpeed) {
            activeDig?.invalidated = true
        }
        tabSpeed = speed
        tabSpeedAtMs = nowMs
    }

    fun keepSpeedFresh(nowMs: Long) {
        if (tabSpeed != null) tabSpeedAtMs = nowMs
    }

    fun observeHeldTool(tool: ToolIdentity?, nowMs: Long) {
        if (tool == currentTool) return
        val hadTool = currentTool != null
        currentTool = tool
        activeDig = null
        if (hadTool && tool != null) {
            markSpeedStale(nowMs)
        }
    }

    fun onSpeedAbilityUsed(nowMs: Long) {
        activeDig?.invalidated = true
        markSpeedStale(nowMs)
    }

    fun startDig(
        pos: MiningPos,
        spec: MiningBlockSpec?,
        tool: ToolIdentity,
        heldBreakingPower: Int?,
        hasMiningPenalty: Boolean,
        pingMs: Int?,
        tickId: Long,
        nowMs: Long,
    ): MiningPos? {
        observeHeldTool(tool, nowMs)
        activeDig = null
        if (isPaused(nowMs) || pos in pending) return null
        if (spec == null || spec.strength <= 0) return null
        if (spec.breakingPower > 0 && (heldBreakingPower == null || heldBreakingPower < spec.breakingPower)) return null
        val speed = freshSpeed(nowMs) ?: return null
        val ticks = BreakPredictionLogic.breakTicks(spec.strength, speed, hasMiningPenalty, spec.instantAt30x) ?: return null
        val effective = BreakPredictionLogic.effectiveSpeed(speed, hasMiningPenalty)
        if (ticks == 1) {
            activeDig = ActiveDig(pos, tool, ticks, effective, elapsedTicks = 1, lastTickId = tickId, predicted = true)
            pending[pos] = PendingPrediction(pos, nowMs, nowMs + BreakPredictionLogic.timeoutMs(pingMs))
            return pos
        }
        activeDig = ActiveDig(pos, tool, ticks, effective, elapsedTicks = 0, lastTickId = tickId)
        return null
    }

    fun continueDig(
        pos: MiningPos,
        tool: ToolIdentity,
        hasMiningPenalty: Boolean,
        pingMs: Int?,
        tickId: Long,
        nowMs: Long,
    ): MiningPos? {
        val dig = activeDig ?: return null
        if (dig.pos != pos || dig.tool != tool) {
            activeDig = null
            return null
        }
        if (dig.invalidated || dig.predicted) return null
        if (isPaused(nowMs)) {
            dig.invalidated = true
            return null
        }
        val speed = freshSpeed(nowMs)
        if (speed == null) {
            dig.invalidated = true
            return null
        }
        val effective = BreakPredictionLogic.effectiveSpeed(speed, hasMiningPenalty)
        if (effective != dig.effectiveSpeed) {
            dig.invalidated = true
            return null
        }
        if (tickId <= dig.lastTickId) return null
        dig.lastTickId = tickId
        dig.elapsedTicks += 1
        if (dig.elapsedTicks >= dig.breakTicks) {
            dig.predicted = true
            pending[pos] = PendingPrediction(pos, nowMs, nowMs + BreakPredictionLogic.timeoutMs(pingMs))
            return pos
        }
        return null
    }

    fun stopDig() {
        activeDig = null
    }

    fun onServerBlockUpdate(pos: MiningPos, changed: Boolean, nowMs: Long): ServerUpdateOutcome {
        if (changed && activeDig?.pos == pos) {
            activeDig = null
        }
        val removed = pending.remove(pos) ?: return ServerUpdateOutcome(clearedPrediction = false, needsRerender = false)
        if (changed) {
            consecutiveWrongGuesses = 0
            return ServerUpdateOutcome(clearedPrediction = true, needsRerender = false)
        }
        if (activeDig?.pos == removed.pos) {
            activeDig = null
        }
        val extra = recordWrongGuess(nowMs)
        return ServerUpdateOutcome(clearedPrediction = true, needsRerender = true, extraRestored = extra)
    }

    fun tickTimeouts(nowMs: Long): List<MiningPos> {
        if (pending.isEmpty()) return emptyList()
        val expired = pending.values.filter { nowMs >= it.expiresAtMs }.map { it.pos }
        if (expired.isEmpty()) return emptyList()
        val restored = ArrayList<MiningPos>(expired.size)
        for (pos in expired) {
            if (pending.remove(pos) == null) continue
            if (activeDig?.pos == pos) activeDig = null
            restored += pos
            restored += recordWrongGuess(nowMs)
        }
        return restored
    }

    fun dropPending(pos: MiningPos): Boolean {
        if (activeDig?.pos == pos) activeDig = null
        return pending.remove(pos) != null
    }

    fun clearAll(): List<MiningPos> {
        val restored = pending.keys.toList()
        pending.clear()
        activeDig = null
        tabSpeed = null
        tabSpeedAtMs = Long.MIN_VALUE
        currentTool = null
        speedStaleUntilMs = Long.MIN_VALUE
        staleBaselineSpeed = null
        consecutiveWrongGuesses = 0
        pausedUntilMs = Long.MIN_VALUE
        return restored
    }

    private fun freshSpeed(nowMs: Long): Double? {
        val speed = tabSpeed ?: return null
        if (tabSpeedAtMs == Long.MIN_VALUE || nowMs - tabSpeedAtMs > maxSpeedAgeMs) return null
        if (speedStaleUntilMs != Long.MIN_VALUE && nowMs < speedStaleUntilMs) return null
        return speed
    }

    private fun markSpeedStale(nowMs: Long) {
        staleBaselineSpeed = tabSpeed
        speedStaleUntilMs = nowMs + speedSettleMs
    }

    private fun recordWrongGuess(nowMs: Long): List<MiningPos> {
        consecutiveWrongGuesses += 1
        if (consecutiveWrongGuesses < wrongGuessLimit) return emptyList()
        consecutiveWrongGuesses = 0
        pausedUntilMs = nowMs + pauseDurationMs
        activeDig = null
        if (pending.isEmpty()) return emptyList()
        val drained = pending.keys.toList()
        pending.clear()
        return drained
    }
}
