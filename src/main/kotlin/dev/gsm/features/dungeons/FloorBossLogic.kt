package dev.gsm.features.dungeons

import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.formatCoins
import dev.gsm.util.stripFormatting
import net.minecraft.core.BlockPos
import net.minecraft.world.item.DyeColor
import net.minecraft.world.phys.AABB
import kotlin.math.abs
import kotlin.math.roundToLong

internal object FloorBossLogic {
    const val SPIRIT_BEAR_TICKS = 68
    const val LIVID_ICE_SPRAY_TICKS = 340
    const val MAXOR_CRYSTAL_TICKS = 40
    const val STORM_TERMINAL_TICKS = 60
    const val GOLDOR_TERM_START_TICKS = 104
    const val GOLDOR_DEATH_TICKS = 60
    const val NECRON_DPS_TICKS = 89
    const val LIVID_OPENING = "[BOSS] Livid: Welcome, you've arrived right on time. I am Livid, the Master of Shadows."
    const val SADAN_GIANTS = "[BOSS] Sadan: ENOUGH!"
    const val NECRON_ALTERNATE_OPENING = "[BOSS] Necron: Finally, I heard so much about you. The Eye likes you very much."

    val spiritBearLamp = BlockPos(7, 77, 34)
    val lividWool = BlockPos(5, 108, 43)
    val lividNames = mapOf(
        DyeColor.WHITE to "Vendetta",
        DyeColor.MAGENTA to "Crossed",
        DyeColor.YELLOW to "Arcade",
        DyeColor.LIME to "Smile",
        DyeColor.GRAY to "Doctor",
        DyeColor.PURPLE to "Purple",
        DyeColor.BLUE to "Scream",
        DyeColor.GREEN to "Frog",
        DyeColor.RED to "Hockey",
    )
    val stormLightningLines = setOf(
        "[BOSS] Storm: ENERGY HEED MY CALL!",
        "[BOSS] Storm: THUNDER LET ME BE YOUR CATALYST!",
    )
    val stormCrushedLines = setOf(
        "[BOSS] Storm: Oof",
        "[BOSS] Storm: Ouch, that hurt!",
        "[BOSS] Storm: I should have known that I stood no chance.",
    )

    private val crystalPickup = Regex("""^(\w+) picked up an Energy Crystal!$""")
    private val crystalActivation = Regex("""[1-3]/2 Energy Crystals are now active!""")
    private const val STORM_CHECK_PERIOD = 20
    private const val PURPLE_AFTER_LIGHTNING = 109
    private const val PURPLE_PAD_LEAD = 41

    fun crystalPicker(line: String): String? = crystalPickup.matchEntire(line)?.groupValues?.get(1)

    fun crystalsActive(line: String): Boolean = crystalActivation.matches(line)

    fun inCore(x: Double, y: Double, z: Double): Boolean =
        x >= 39.0 && x < 71.0 && y >= 110.0 && y < 155.5 && z >= 54.0 && z < 118.0

    fun isWitherDeathSound(volume: Float, pitch: Float): Boolean =
        volume in 14.9f..15.1f && pitch in 0.99f..1.01f

    fun stormCrushCheck(phaseStart: Long, lightning: Long): Long {
        val checks = Math.ceilDiv(lightning + PURPLE_AFTER_LIGHTNING - phaseStart, STORM_CHECK_PERIOD.toLong())
        return phaseStart + checks * STORM_CHECK_PERIOD
    }

    fun purplePadReads(crushAt: Long): List<Long> =
        listOf(crushAt - PURPLE_PAD_LEAD - STORM_CHECK_PERIOD, crushAt - PURPLE_PAD_LEAD)
}

internal enum class BossTimerFormat(val label: String) {
    SECONDS_AND_TICKS("seconds and ticks"),
    SECONDS("seconds"),
    TICKS("ticks");

    fun format(ticks: Int): String = spans(ticks).joinToString("") { it.text }

    fun spans(ticks: Int): List<HudSpan> = when (this) {
        SECONDS_AND_TICKS -> listOf(HudSpan(tickSeconds(ticks), HudText.AQUA), HudSpan(" (${ticks}t)", HudText.MUTED))
        SECONDS -> listOf(HudSpan(tickSeconds(ticks), HudText.AQUA))
        TICKS -> listOf(HudSpan("${ticks}t", HudText.AQUA))
    }

    companion object {
        fun fromLabel(label: String): BossTimerFormat = entries.firstOrNull { it.label == label } ?: SECONDS_AND_TICKS
    }
}

internal class LividNameReveal {
    private var initial: String? = null
    private var revealed = false

    fun observe(target: String?, invulnerabilityOver: Boolean): String? {
        if (revealed || target == null) return null
        val first = initial ?: target.also { initial = it }
        if (target == first && !invulnerabilityOver) return null
        revealed = true
        return target
    }

    fun clear() {
        initial = null
        revealed = false
    }
}

internal fun ticksLeft(deadline: Long?, now: Long): Int? =
    deadline?.minus(now)?.takeIf { it > 0 }?.toInt()

internal fun tickSeconds(ticks: Int): String =
    "${ticks / 20}.${((ticks % 20) * 5).toString().padStart(2, '0')}s"

internal class SpiritBearTimer {
    enum class Lamp { COAL, LANTERN, OTHER }

    private var lamp: Lamp? = null
    private var spawnAt: Long? = null

    fun observe(next: Lamp, now: Long): Boolean {
        val started = lamp == Lamp.COAL && next == Lamp.LANTERN
        if (started) spawnAt = now + FloorBossLogic.SPIRIT_BEAR_TICKS
        if (next == Lamp.COAL) spawnAt = null
        lamp = next
        return started
    }

    fun remaining(now: Long): Int? = ticksLeft(spawnAt, now)

    fun clear() {
        lamp = null
        spawnAt = null
    }
}

internal class TerracottaWakeups {
    private val pots = mutableMapOf<BlockPos, Long>()
    var finished = false
        private set

    fun observeChat(line: String) {
        if (line != FloorBossLogic.SADAN_GIANTS) return
        pots.clear()
        finished = true
    }

    fun observePot(position: BlockPos, floor: DungeonFloor, now: Long) {
        if (finished) return
        val duration = when (floor) {
            DungeonFloor.F6 -> 300
            DungeonFloor.M6 -> 240
            else -> return
        }
        pots.putIfAbsent(position, now + duration)
    }

    fun removeMissing(isMissing: (BlockPos) -> Boolean) {
        pots.keys.removeIf(isMissing)
    }

    fun active(now: Long): Map<BlockPos, Int> =
        buildMap { for ((position, deadline) in pots) ticksLeft(deadline, now)?.let { put(position, it) } }

    fun clear() {
        pots.clear()
        finished = false
    }
}

internal class FloorSevenTimers {
    private class CrystalPickup(val pickedAtMs: Long) {
        var seen = false
        var removedAtMs: Long? = null
        var activatedAtMs: Long? = null
    }

    var phase: DungeonBossPhase? = null
        private set
    var coreOpen = false
        private set
    private val pickers = linkedSetOf<String>()
    val crystalPickers: Set<String> get() = pickers
    private var pickup: CrystalPickup? = null
    val placingCrystal: Boolean get() = pickup != null
    private var phaseStart = 0L
    private var crystalsAt: Long? = null
    private var terminalsAt: Long? = null
    private var termStartAt: Long? = null
    private var crushAt: Long? = null
    private var firstStormLightningHandled = false

    fun enter(next: DungeonBossPhase, now: Long) {
        val previous = phase
        if (previous != null && next <= previous) return
        phase = next
        phaseStart = now
        pickup = null
        crystalsAt = null
        if (next == DungeonBossPhase.GOLDOR) termStartAt = now + FloorBossLogic.GOLDOR_TERM_START_TICKS
        if (next > DungeonBossPhase.GOLDOR) {
            terminalsAt = null
            termStartAt = null
        }
        coreOpen = false
        crushAt = null
        pickers.clear()
    }

    fun pickCrystal(player: String) {
        if (phase == DungeonBossPhase.MAXOR) pickers.add(player)
    }

    fun observeCrystalChat(line: String, self: String?, nowMs: Long): Boolean {
        if (phase != DungeonBossPhase.MAXOR) return false
        FloorBossLogic.crystalPicker(line)?.let { picker ->
            pickCrystal(picker)
            if (!picker.equals(self, ignoreCase = true)) return false
            pickup = CrystalPickup(nowMs)
            return true
        }
        val local = pickup ?: return false
        when {
            line == "The Energy Laser is charging up!" -> pickup = null
            self != null && DungeonDeathLog.victim(line, self) == self -> pickup = null
            local.seen && FloorBossLogic.crystalsActive(line) -> local.activatedAtMs = nowMs
        }
        return false
    }

    fun observeCrystalSlot(name: String, nowMs: Long): Long? {
        val local = pickup ?: return null
        if ("Energy Crystal" in stripFormatting(name)) {
            local.seen = true
            local.removedAtMs = null
            return null
        }
        if (!local.seen) return null
        val removed = local.removedAtMs ?: nowMs.also { local.removedAtMs = it }
        val active = local.activatedAtMs
        if (active != null && abs(removed - active) <= CRYSTAL_SYNC_MS) {
            pickup = null
            return removed - local.pickedAtMs
        }
        if (nowMs - removed > CRYSTAL_SYNC_MS) pickup = null
        return null
    }

    fun maxorLaser(now: Long) {
        if (phase != DungeonBossPhase.MAXOR) return
        val previous = crystalsAt
        if (previous != null && now < previous) return
        crystalsAt = now + FloorBossLogic.MAXOR_CRYSTAL_TICKS
        pickers.clear()
    }

    fun stormHurt(now: Long) {
        if ((phase == DungeonBossPhase.STORM || phase == DungeonBossPhase.GOLDOR) && terminalsAt == null) {
            terminalsAt = now + FloorBossLogic.STORM_TERMINAL_TICKS
            crushAt = null
        }
    }

    fun stormLightning(now: Long) {
        if (phase == DungeonBossPhase.STORM && !firstStormLightningHandled && terminalsAt == null) {
            firstStormLightningHandled = true
            crushAt = FloorBossLogic.stormCrushCheck(phaseStart - 1, now)
        }
    }

    fun stormCrushed() {
        firstStormLightningHandled = true
        crushAt = null
    }

    fun openCore() {
        if (phase == DungeonBossPhase.GOLDOR) coreOpen = true
    }

    fun crystalsRemaining(now: Long): Int? = ticksLeft(crystalsAt, now)
    fun terminalsRemaining(now: Long): Int? = ticksLeft(terminalsAt, now)
    fun termStartRemaining(now: Long): Int? = ticksLeft(termStartAt, now)
    fun crushRemaining(now: Long): Int? = ticksLeft(crushAt, now)

    fun purplePadRemaining(now: Long): Int? =
        crushAt?.let(FloorBossLogic::purplePadReads)?.firstOrNull { it >= now }?.minus(now)?.toInt()

    fun goldorRemaining(now: Long): Int? =
        if (phase == DungeonBossPhase.GOLDOR && !coreOpen) {
            FloorBossLogic.GOLDOR_DEATH_TICKS - ((now - phaseStart) % FloorBossLogic.GOLDOR_DEATH_TICKS).toInt()
        } else null

    fun goldorCountUp(now: Long): Int? =
        if (phase == DungeonBossPhase.GOLDOR && !coreOpen) {
            ((now - phaseStart).coerceAtLeast(0L) % FloorBossLogic.GOLDOR_DEATH_TICKS).toInt()
        } else null

    fun necronRemaining(now: Long): Int? =
        if (phase == DungeonBossPhase.NECRON) ticksLeft(phaseStart + FloorBossLogic.NECRON_DPS_TICKS, now) else null

    fun clear() {
        phase = null
        coreOpen = false
        phaseStart = 0L
        firstStormLightningHandled = false
        pickup = null
        crystalsAt = null
        terminalsAt = null
        termStartAt = null
        crushAt = null
        pickers.clear()
    }

    private companion object {
        const val CRYSTAL_SYNC_MS = 250L
    }
}

internal object ThornLogic {
    const val SPIRIT_BOW_NAME = "Spirit Bow"
    private val normalLamps = listOf(
        BlockPos(-3, 77, 33), BlockPos(-9, 77, 31), BlockPos(-16, 77, 26), BlockPos(-20, 77, 20), BlockPos(-23, 77, 13),
        BlockPos(-24, 77, 6), BlockPos(-24, 77, 0), BlockPos(-22, 77, -7), BlockPos(-18, 77, -13), BlockPos(-12, 77, -19),
        BlockPos(-5, 77, -22), BlockPos(1, 77, -24), BlockPos(8, 77, -24), BlockPos(14, 77, -23), BlockPos(21, 77, -19),
        BlockPos(27, 77, -14), BlockPos(31, 77, -8), BlockPos(33, 77, -1), BlockPos(34, 77, 5), BlockPos(33, 77, 12),
        BlockPos(31, 77, 19), BlockPos(27, 77, 25), BlockPos(20, 77, 30), BlockPos(14, 77, 33), BlockPos(7, 77, 34),
    )
    private val masterLamps = listOf(
        BlockPos(-2, 77, 33), BlockPos(-7, 77, 32), BlockPos(-13, 77, 28), BlockPos(-17, 77, 24), BlockPos(-21, 77, 18),
        BlockPos(-23, 77, 13), BlockPos(-24, 77, 7), BlockPos(-24, 77, 2), BlockPos(-23, 77, -4), BlockPos(-21, 77, -9),
        BlockPos(-17, 77, -14), BlockPos(-12, 77, -19), BlockPos(-6, 77, -22), BlockPos(-1, 77, -23), BlockPos(5, 77, -24),
        BlockPos(10, 77, -24), BlockPos(16, 77, -22), BlockPos(21, 77, -19), BlockPos(27, 77, -15), BlockPos(30, 77, -10),
        BlockPos(32, 77, -5), BlockPos(34, 77, 1), BlockPos(34, 77, 7), BlockPos(33, 77, 12), BlockPos(31, 77, 18),
        BlockPos(28, 77, 23), BlockPos(23, 77, 28), BlockPos(18, 77, 31), BlockPos(12, 77, 33), BlockPos(7, 77, 34),
    )

    fun bearLamps(floor: DungeonFloor): List<BlockPos> = if (floor == DungeonFloor.M4) masterLamps else normalLamps
}

internal class SpiritBowTimer {
    private var expiresAt: Long? = null

    fun observeChat(line: String, now: Long) {
        when {
            line == DROPPED -> expiresAt = now + DROPPED_TICKS
            line == DISINTEGRATED || isShotResolved(line) -> expiresAt = null
        }
    }

    fun observeTitle(title: String, now: Long) {
        if (title.contains(PICKED_UP, ignoreCase = true)) expiresAt = now + HELD_TICKS
    }

    fun remaining(now: Long): Int? = ticksLeft(expiresAt, now)

    fun clear() {
        expiresAt = null
    }

    private fun isShotResolved(line: String): Boolean = when {
        line.startsWith(THORN_PREFIX) -> thornHitLines.any(line::contains)
        line.startsWith(CROWD_PREFIX) -> crowdLines.any(line::contains)
        else -> false
    }

    companion object {
        const val DROPPED_TICKS = 320
        const val HELD_TICKS = 420
        const val DROPPED = "The Spirit Bow has dropped!"
        const val DISINTEGRATED = "The Spirit Bow disintegrates as you fire off the shot!"
        private const val PICKED_UP = "picked up"
        private const val THORN_PREFIX = "[BOSS] Thorn: "
        private const val CROWD_PREFIX = "[CROWD]"
        private val thornHitLines = listOf("another wound", "My energy, it goes away", "dizzy", "a delicate feeling")
        private val crowdLines = listOf(
            "That wasn't fair!! He can't fight back!!", "how to damage", "Cheaters!", "BOOOO",
            "missing easy shots like that", "missed the shot!", "Keep dodging", "no thumbs", "can't aim",
        )
    }
}

internal object LividLogic {
    private val lividNames = FloorBossLogic.lividNames.values.map { "$it Livid" }

    fun isWrongLivid(entityName: String, correct: String): Boolean {
        val name = stripFormatting(entityName)
        return !name.contains(correct) && lividNames.any(name::contains)
    }
}

internal class GiantLabels {
    var active = false
        private set

    fun observeChat(line: String) {
        if (!line.startsWith(SADAN_PREFIX)) return
        when {
            GIANTS_RELEASED in line -> active = true
            SADAN_DEFEATED.any { it in line } -> active = false
        }
    }

    fun clear() {
        active = false
    }

    companion object {
        const val FEET_OFFSET = 10.0
        private const val SADAN_PREFIX = "[BOSS] Sadan"
        private const val GIANTS_RELEASED = "My giants! Unleashed!"
        private val SADAN_DEFEATED = listOf("It was inevitable.", "NOOOOOOOOO")
        private val namedGiants = listOf("The Diamond Giant", "Bigfoot", "L.A.S.R.", "Jolly Pink Giant", "Mutant Giant")

        fun isGiantLabel(raw: String, sadanIsPlayer: Boolean): Boolean {
            val name = stripFormatting(raw)
            if ('❤' !in name) return false
            return (!sadanIsPlayer && "﴾ Sadan" in name) || "Giant" in name || namedGiants.any { it in name }
        }
    }
}

internal class StormTimers {
    private var stormStart: Long? = null
    private var lightningAt: Long? = null

    fun stormStarted(now: Long) {
        if (stormStart != null) return
        stormStart = now
        lightningAt = now + LIGHTNING_TICKS
    }

    fun stormEnded() {
        stormStart = null
        lightningAt = null
    }

    fun padRemaining(now: Long): Int? =
        stormStart?.let { PAD_PERIOD - Math.floorMod(now - it, PAD_PERIOD.toLong()).toInt() }

    fun lightningRemaining(now: Long): Int? = ticksLeft(lightningAt, now)

    fun clear() = stormEnded()

    companion object {
        const val PAD_PERIOD = 20
        const val LIGHTNING_TICKS = 520
    }
}

internal data class GuardianHealth(val name: String, val health: String)

internal object GuardianHealthParser {
    const val PROFESSOR_OPENING = "[BOSS] The Professor: I was burdened with terrible news recently..."
    val bossRoom = AABB(-32.0, 65.0, -32.0, 34.0, 100.0, 36.0)
    private val guardian = Regex("""^(?:.*\s)?(\w+) Guardian ([\d.,]+[kKmMbB]?)❤$""")
    private val professor = Regex("""^﴾ The Professor ([\d.,]+[kKmMbB]?)❤ ﴿$""")

    fun parse(nameplate: String): GuardianHealth? {
        val line = stripFormatting(nameplate).trim()
        professor.matchEntire(line)?.let { return GuardianHealth("Professor", it.groupValues[1]) }
        val (kind, health) = guardian.matchEntire(line)?.destructured ?: return null
        return GuardianHealth("$kind Guardian", health)
    }

    private const val HEALTH_COLOR = HudText.RED

    fun lines(nameplates: List<String>): List<HudLine> =
        nameplates.mapNotNull(::parse).distinctBy(GuardianHealth::name).sortedBy(GuardianHealth::name)
            .map { HudText.line(it.name, it.health, HEALTH_COLOR) }
}

internal object BossBarHealth {
    private data class MaxHealth(val normal: Double, val master: Double)

    private val bosses = mapOf(
        "Thorn" to MaxHealth(4.0, 6.0),
        "Maxor" to MaxHealth(100_000_000.0, 800_000_000.0),
        "Storm" to MaxHealth(400_000_000.0, 1_000_000_000.0),
        "Goldor" to MaxHealth(750_000_000.0, 1_200_000_000.0),
        "Necron" to MaxHealth(1_000_000_000.0, 1_400_000_000.0),
    )

    fun maxHealth(barName: String, floor: DungeonFloor): Double? {
        val health = bosses[stripFormatting(barName).trim()] ?: return null
        return if (floor.name.startsWith("M")) health.master else health.normal
    }

    fun label(barName: String, progress: Float, floor: DungeonFloor): String? {
        if (!progress.isFinite()) return null
        val max = maxHealth(barName, floor) ?: return null
        val current = (progress.coerceIn(0f, 1f) * max).roundToLong().toDouble()
        return "${formatCoins(current)}/${formatCoins(max)}❤"
    }
}
