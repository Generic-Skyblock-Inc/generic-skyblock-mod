package dev.gsm.features.dungeons

import net.minecraft.core.BlockPos
import net.minecraft.world.item.DyeColor

internal object FloorBossLogic {
    const val SPIRIT_BEAR_TICKS = 68
    const val LIVID_ICE_SPRAY_TICKS = 340
    const val MAXOR_CRYSTAL_TICKS = 40
    const val STORM_TERMINAL_TICKS = 60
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
    private const val STORM_CHECK_PERIOD = 20
    private const val PURPLE_AFTER_LIGHTNING = 109
    private const val PURPLE_PAD_LEAD = 41

    fun crystalPicker(line: String): String? = crystalPickup.matchEntire(line)?.groupValues?.get(1)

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
    var phase: DungeonBossPhase? = null
        private set
    var coreOpen = false
        private set
    private val pickers = linkedSetOf<String>()
    val crystalPickers: Set<String> get() = pickers
    private var phaseStart = 0L
    private var crystalsAt: Long? = null
    private var terminalsAt: Long? = null
    private var crushAt: Long? = null
    private var firstStormLightningHandled = false

    fun enter(next: DungeonBossPhase, now: Long) {
        val previous = phase
        if (previous != null && next <= previous) return
        phase = next
        phaseStart = now
        crystalsAt = null
        if (next > DungeonBossPhase.GOLDOR) terminalsAt = null
        coreOpen = false
        crushAt = null
        pickers.clear()
    }

    fun pickCrystal(player: String) {
        if (phase == DungeonBossPhase.MAXOR) pickers.add(player)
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
    fun crushRemaining(now: Long): Int? = ticksLeft(crushAt, now)

    fun purplePadRemaining(now: Long): Int? =
        crushAt?.let(FloorBossLogic::purplePadReads)?.firstOrNull { it >= now }?.minus(now)?.toInt()

    fun goldorRemaining(now: Long): Int? =
        if (phase == DungeonBossPhase.GOLDOR && !coreOpen) {
            FloorBossLogic.GOLDOR_DEATH_TICKS - ((now - phaseStart) % FloorBossLogic.GOLDOR_DEATH_TICKS).toInt()
        } else null

    fun necronRemaining(now: Long): Int? =
        if (phase == DungeonBossPhase.NECRON) ticksLeft(phaseStart + FloorBossLogic.NECRON_DPS_TICKS, now) else null

    fun clear() {
        phase = null
        coreOpen = false
        phaseStart = 0L
        firstStormLightningHandled = false
        crystalsAt = null
        terminalsAt = null
        crushAt = null
        pickers.clear()
    }
}
