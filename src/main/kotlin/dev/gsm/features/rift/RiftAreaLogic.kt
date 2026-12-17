package dev.gsm.features.rift

import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.SortedMapStore
import dev.gsm.util.formatSecondsTenths
import dev.gsm.util.stripFormatting
import kotlinx.serialization.Serializable
import java.nio.file.Path
import java.util.Locale

internal data class ParticlePoint(val x: Double, val y: Double, val z: Double) {
    fun distanceSq(other: ParticlePoint): Double {
        val dx = x - other.x
        val dy = y - other.y
        val dz = z - other.z
        return dx * dx + dy * dy + dz * dz
    }
}

internal class BerberisTracker {
    data class Spot(val point: ParticlePoint, val groundY: Double, val settled: Boolean)

    private class Berberis(var current: ParticlePoint, var lastMs: Long) {
        var moving = true
        var groundY: Double? = null
    }

    private val tracked = mutableListOf<Berberis>()

    fun onFirework(point: ParticlePoint, now: Long) {
        val berberis = tracked.filter { it.current.distanceSq(point) < SAME_BERBERIS_SQ }.minByOrNull { it.current.distanceSq(point) }
        if (berberis == null) {
            tracked += Berberis(point, now)
            return
        }
        val moved = berberis.current != point
        if (!moved) berberis.groundY = point.y - 1
        berberis.moving = moved
        berberis.current = point
        berberis.lastMs = now
    }

    fun spots(now: Long): List<Spot> {
        tracked.removeAll { now - it.lastMs > EXPIRE_MS }
        return tracked.mapNotNull { berberis -> berberis.groundY?.let { Spot(berberis.current, it, !berberis.moving) } }
    }

    fun reset() = tracked.clear()

    private companion object {
        const val SAME_BERBERIS_SQ = 8.0
        const val EXPIRE_MS = 500L
    }
}

internal class MotesOrbTracker {
    data class Orb(val point: ParticlePoint, val pickedUp: Boolean)

    private class Tracked(var point: ParticlePoint, val startMs: Long) {
        var lastMs = startMs
        var particles = 0
        var pickedUp = false
    }

    private val tracked = mutableListOf<Tracked>()

    fun onEffectParticle(point: ParticlePoint, now: Long) {
        val orb = tracked.firstOrNull { it.point.distanceSq(point) < SAME_ORB_SQ } ?: Tracked(point, now).also { tracked += it }
        orb.point = point
        orb.lastMs = now
        orb.particles++
        orb.pickedUp = false
    }

    fun onPickup(player: ParticlePoint) {
        tracked.minByOrNull { it.point.distanceSq(player) }?.pickedUp = true
    }

    fun orbs(now: Long): List<Orb> {
        tracked.removeAll { now - it.lastMs > EXPIRE_MS }
        return tracked.mapNotNull { orb ->
            val ageSeconds = (now - orb.startMs) / 1000.0
            if (ageSeconds < MIN_AGE_SECONDS || orb.particles / ageSeconds !in ORB_RATE) return@mapNotNull null
            Orb(orb.point, orb.pickedUp || now - orb.lastMs > PICKED_UP_MS)
        }
    }

    fun reset() = tracked.clear()

    companion object {
        private const val SAME_ORB_SQ = 9.0
        private const val EXPIRE_MS = 2_000L
        private const val PICKED_UP_MS = 300L
        private const val MIN_AGE_SECONDS = 0.5
        private val ORB_RATE = 60.0..90.0

        fun isPickup(message: String): Boolean = stripFormatting(message).trim().let { it.startsWith("ORB! Picked up +") && "Motes" in it }
    }
}

internal class SplatterHearts {
    private var lastMs: Long? = null
    private var shown = emptySet<ParticlePoint>()
    private val current = mutableSetOf<ParticlePoint>()

    fun onHeart(point: ParticlePoint, now: Long) {
        val last = lastMs
        if (last == null || now - last > BURST_GAP_MS) {
            shown = current.toSet()
            current.clear()
        }
        lastMs = now
        current += point
    }

    fun visible(now: Long): Set<ParticlePoint> {
        val last = lastMs ?: return emptySet()
        return if (now - last > VISIBLE_MS) emptySet() else shown
    }

    fun reset() {
        lastMs = null
        shown = emptySet()
        current.clear()
    }

    companion object {
        const val PARTICLE_COUNT = 3
        private const val BURST_GAP_MS = 50L
        private const val VISIBLE_MS = 300L
    }
}

internal class SunGeckoFight {
    enum class Modifier(val label: String) {
        REVIVAL("Revival"), COMBO_MANIC("Combo Manic"), TIME_SLICED("Time Sliced"), BUFFANTICS("Buffantics"),
        COLLECTIVE("Collective"), BRAND_NEW_DANCE("Brand New Dance"), CULMINATION("Culmination"),
    }

    data class Health(val current: Int, val max: Int)

    private val modifiers = linkedSetOf<Modifier>()
    val activeModifiers: Set<Modifier> get() = modifiers
    var health: Health? = null
        private set
    private var firstPhase = true
    private var combo = 1
    private var hits = 0
    private var lastHitMs: Long? = null
    private var timeSlicedMs = 0L
    private var readingModifiers = false

    fun onActionbar(plain: String, now: Long) {
        val match = comboBar.find(stripFormatting(plain)) ?: return
        val nextHits = match.groupValues[1].count { it == FULL } + match.groupValues[3].count { it == FULL }
        val nextCombo = match.groupValues[2].toInt()
        if (nextHits > hits || nextCombo > combo) lastHitMs = now
        hits = nextHits
        combo = nextCombo
    }

    fun onChat(plain: String) {
        val line = stripFormatting(plain).trim()
        when {
            line == MODIFIERS_HEADER -> {
                readingModifiers = true
                modifiers.clear()
            }
            readingModifiers && line.isNotEmpty() && line.all { it == RULE } -> readingModifiers = false
            readingModifiers -> Modifier.entries.filter { it.label in line }.forEach(modifiers::add)
        }
    }

    fun onScoreboard(lines: List<String>) {
        val text = lines.firstNotNullOfOrNull { bigDamage.matchEntire(stripFormatting(it).trim()) }?.groupValues?.get(1) ?: return
        modifiers += Modifier.TIME_SLICED
        timeSlicedMs = RiftDurations.parse(text) ?: return
    }

    fun onBossHealth(next: Health) {
        val previous = health
        if (previous != null && next.current > previous.current) {
            firstPhase = false
            modifiers += Modifier.REVIVAL
        }
        health = next
    }

    fun requiredHits(): Int {
        var total = MAX_HITS
        if (Modifier.CULMINATION in modifiers) total--
        if (Modifier.TIME_SLICED in modifiers && timeSlicedMs > TIME_SLICED_THRESHOLD_MS) total--
        return total
    }

    fun comboWindowMs(hasComboMania: Boolean): Long {
        var window = COMBO_WINDOW_MS
        if (hasComboMania) window += COMBO_MANIA_BONUS_MS
        if (Modifier.COLLECTIVE in modifiers) window += modifiers.size * COLLECTIVE_BONUS_MS
        return window
    }

    fun lines(now: Long, hasComboMania: Boolean): List<HudLine> = buildList {
        health?.let { (current, max) ->
            val revival = Modifier.REVIVAL in modifiers
            val shown = if (revival && firstPhase) current + max else current
            add(healthLine(shown, if (revival) max * 2 else max))
        }
        add(comboLine(hits.coerceAtMost(requiredHits()), requiredHits(), combo))
        val window = comboWindowMs(hasComboMania)
        val left = lastHitMs?.let { window - (now - it) }?.takeIf { it > 0 } ?: window
        add(comboTimerLine(left))
        if (modifiers.isNotEmpty()) {
            add(HudText.line("modifiers", modifiers.joinToString(", ") { it.label.lowercase(Locale.ROOT) }, HudText.WARN))
        }
    }

    fun reset() {
        modifiers.clear()
        health = null
        firstPhase = true
        combo = 1
        hits = 0
        lastHitMs = null
        timeSlicedMs = 0
        readingModifiers = false
    }

    companion object {
        const val AREA = "Time Chamber"
        const val COMBO_MANIA_TALISMAN = "COMBO_MANIA_TALISMAN"
        private const val MAX_HITS = 10
        private const val FULL = '⬛'
        private const val RULE = '▬'
        private const val MODIFIERS_HEADER = "ACTIVE MODIFIERS!"
        private const val TIME_SLICED_THRESHOLD_MS = 150_000L
        private const val COMBO_WINDOW_MS = 4_700L
        private const val COMBO_MANIA_BONUS_MS = 500L
        private const val COLLECTIVE_BONUS_MS = 200L
        private val comboBar = Regex("""\[([⬛⬜]+) x(\d+) ([⬛⬜]+)]""")
        private val bigDamage = Regex("""Big damage in: (.+)""")
        private val bossName = Regex("""Sun Gecko\s+([\d,]+)/([\d,]+)❤""")

        fun healthLine(current: Int, max: Int): HudLine =
            HudLine(listOf(HudSpan("sun gecko ", HudText.LABEL), HudSpan("$current/$max❤", HudText.RED)))

        fun comboLine(hits: Int, required: Int, combo: Int): HudLine = HudLine(listOf(
            HudSpan("combo ", HudText.LABEL),
            HudSpan("$hits/$required", HudText.progressColor(hits, required)),
            HudSpan(" x$combo", HudText.AQUA),
        ))

        fun comboTimerLine(leftMs: Long): HudLine =
            HudLine(listOf(HudSpan("combo timer ", HudText.LABEL), HudSpan(formatSecondsTenths(leftMs), HudText.AQUA)))

        fun bossHealth(name: String): Health? {
            val plain = stripFormatting(name)
            if ('?' in plain) return null
            val match = bossName.find(plain) ?: return null
            val current = SkyBlockNumbers.parseGroupedLong(match.groupValues[1])?.toInt() ?: return null
            val max = SkyBlockNumbers.parseGroupedLong(match.groupValues[2])?.toInt()?.takeIf { it > 0 } ?: return null
            return Health(current, max)
        }
    }
}

internal object CruxTalisman {
    const val ID_PREFIX = "CRUX_TALISMAN"

    data class Crux(val name: String, val tier: Int, val kills: Int?, val needed: Int?) {
        val maxed: Boolean get() = kills == null
        val left: Int? get() = if (kills == null || needed == null) null else (needed - kills).coerceAtLeast(0)
    }

    private val line = Regex("""^(\S+)\s+(\w+):\s*(?:(\d+)/(\d+) kills|MAXED)$""")

    fun cruxes(lore: List<String>): List<Crux> = lore.mapNotNull { raw ->
        val match = line.matchEntire(stripFormatting(raw).trim()) ?: return@mapNotNull null
        val tier = tier(match.groupValues[1]) ?: return@mapNotNull null
        Crux(match.groupValues[2], tier, match.groups[3]?.value?.toInt(), match.groups[4]?.value?.toInt())
    }

    private fun tier(text: String): Int? = when {
        text == "-" -> 0
        text.all(Char::isDigit) -> text.toInt()
        else -> SkyBlockNumbers.parseRomanNumeral(text)
    }

    fun summary(cruxes: List<Crux>): String? = if (cruxes.isEmpty()) null else summaryLine(cruxes).text

    fun lines(cruxes: List<Crux>): List<HudLine> {
        if (cruxes.isEmpty()) return emptyList()
        return listOf(summaryLine(cruxes)) + cruxes.filter { !it.maxed }.map(::cruxLine)
    }

    private fun summaryLine(cruxes: List<Crux>): HudLine =
        summaryLine(cruxes.count { it.maxed }, cruxes.size, cruxes.filter { !it.maxed }.minByOrNull { it.left ?: Int.MAX_VALUE })

    fun summaryLine(maxed: Int, total: Int, closest: Crux?): HudLine {
        val head = HudText.line("crux", "$maxed/$total maxed", HudText.progressColor(maxed, total))
        val left = closest?.left ?: return head
        return HudLine(head.spans + HudSpan(", ${closest.name.lowercase(Locale.ROOT)} $left kills to go", HudText.MUTED))
    }

    fun cruxLine(crux: Crux): HudLine {
        val kills = crux.kills ?: 0
        val needed = crux.needed ?: 0
        return HudLine(listOf(
            HudSpan("${crux.name.lowercase(Locale.ROOT)} ${crux.tier}, ", HudText.LABEL),
            HudSpan("${crux.kills}/${crux.needed}", HudText.progressColor(kills, needed)),
        ))
    }
}

internal object LivingMetalSuit {
    const val ATTRIBUTE = "lm_evo"
    private const val MAX_PROGRESS = 100
    private const val SUIT = "living metal suit"

    data class Piece(val name: String, val progress: Int?)

    fun lines(pieces: List<Piece>): List<HudLine> {
        if (pieces.none { it.progress != null }) return emptyList()
        val total = pieces.sumOf { (it.progress ?: 0).coerceIn(0, MAX_PROGRESS) } / pieces.size
        if (pieces.all { (it.progress ?: 0) >= MAX_PROGRESS }) return listOf(progressLine(SUIT, "maxed", HudText.GOOD))
        return listOf(suitLine(total)) + pieces.map(::pieceLine)
    }

    fun suitLine(percent: Int): HudLine = progressLine(SUIT, "$percent%", RiftHudColors.percent(percent.toDouble()))

    fun pieceLine(piece: Piece): HudLine {
        val name = stripFormatting(piece.name).trim().lowercase(Locale.ROOT)
        val progress = piece.progress?.coerceAtMost(MAX_PROGRESS) ?: return progressLine(name, "not started", HudText.MUTED)
        val color = if (progress >= MAX_PROGRESS) HudText.GOOD else RiftHudColors.percent(progress.toDouble())
        return progressLine(name, "$progress%", color)
    }

    private fun progressLine(name: String, value: String, color: Int): HudLine =
        HudLine(listOf(HudSpan("$name ", HudText.LABEL), HudSpan(value, color)))
}

internal class PunchcardTracker {
    private val punched = linkedSetOf<String>()
    private var server: String? = null
    private var full = false

    val count: Int get() = if (full) LIMIT else punched.size

    fun onChat(message: String): Boolean {
        val line = stripFormatting(message).trim()
        punchedPattern.matchEntire(line)?.let { return punched.add(it.groupValues[1]) }
        if (line == LIMIT_MESSAGE) {
            full = true
            return true
        }
        return false
    }

    fun onScoreboard(lines: List<String>) {
        val next = lines.firstNotNullOfOrNull { serverLine.find(stripFormatting(it).trim())?.groupValues?.get(1) } ?: return
        if (server != null && server != next) reset()
        server = next
    }

    fun lines(): List<HudLine> = if (count == 0) emptyList() else listOf(line(count))

    fun reset() {
        punched.clear()
        full = false
    }

    companion object {
        private const val LIMIT = 20
        private const val LIMIT_MESSAGE = "UH OH! You reached the limit of 20 players you can punch in one session!"
        private val punchedPattern = Regex("""^PUNCHCARD! You punched (?:\[[^\]]+] )?(\w+) and both regained .*""")
        private val serverLine = Regex("""^\d{2}/\d{2}/\d{2}\s+(\S+)""")

        fun line(count: Int): HudLine = HudText.line("punchcard", "$count/$LIMIT", HudText.progressColor(count, LIMIT))
    }
}

internal object KillZoneWarning {
    private const val STEP_MS = 250L
    private const val STEPS = 12
    private val warning = Regex("""^⚠ Get back in the arena or you will DIE(!+) ⚠$""")

    fun deadlineMs(message: String, now: Long): Long? {
        val exclamations = warning.matchEntire(stripFormatting(message).trim())?.groupValues?.get(1)?.length ?: return null
        return now + STEP_MS * (STEPS - exclamations).coerceAtLeast(0)
    }
}

internal object Bacte {
    const val FINAL_PHASE = 5
    const val TENTACLE_FLOOR_Y = 68
    val TENTACLE_SIZES = 4..8
    private val growing = Regex("""^(.+) is growing into (.+)!$""")

    fun phase(message: String): Int? = growing.matchEntire(stripFormatting(message).trim())?.groupValues?.get(2)?.length

    fun tentacleLabel(phase: Int?, hits: Int): String {
        if (phase == FINAL_PHASE) return if (hits == 1) "1 hit" else "$hits hits"
        val max = if (phase == FINAL_PHASE - 1) 3 else 4
        return "${(max - hits).coerceAtLeast(0)}/$max❤"
    }
}

internal class TentacleHits {
    private val hits = mutableMapOf<Int, Int>()
    private val lastHurt = mutableMapOf<Int, Int>()

    fun update(id: Int, hurtTime: Int): Int {
        val previous = lastHurt.put(id, hurtTime) ?: 0
        val count = hits.getOrPut(id) { 0 }
        if (hurtTime > previous) hits[id] = count + 1
        return hits.getValue(id)
    }

    fun retain(ids: Set<Int>) {
        hits.keys.retainAll(ids)
        lastHurt.keys.retainAll(ids)
    }

    fun reset() {
        hits.clear()
        lastHurt.clear()
    }
}

internal object VoltMood {
    enum class State(val skullKey: String, val color: Int) {
        FRIENDLY("VOLT_FRIENDLY", 0xFF55FF55.toInt()),
        HOSTILE("VOLT_HOSTILE", 0xFFFF5555.toInt()),
        LIGHTNING("VOLT_DOING_LIGHTNING", 0xFF5555FF.toInt()),
    }

    const val LIGHTNING_RANGE = 7.0
    const val CHARGE_MS = 12_000L
}

internal class VoltCharges {
    private val chargingSince = mutableMapOf<Int, Long>()

    fun update(id: Int, state: VoltMood.State, distanceSq: Double, now: Long) {
        if (state != VoltMood.State.LIGHTNING) {
            chargingSince.remove(id)
            return
        }
        if (id !in chargingSince && distanceSq <= VoltMood.LIGHTNING_RANGE * VoltMood.LIGHTNING_RANGE) chargingSince[id] = now
    }

    fun remainingMs(id: Int, now: Long): Long? = chargingSince[id]?.let { VoltMood.CHARGE_MS - (now - it) }?.takeIf { it > 0 }

    fun retain(ids: Set<Int>) = chargingSince.keys.retainAll(ids)

    fun reset() = chargingSince.clear()
}

internal object KloonCompletion {
    const val VISOR = "RETRO_ENCABULATING_VISOR"
    private val colorSet = Regex("""^You've set the color of this terminal to (\w+)!$""")

    fun completed(message: String, nearest: KloonTerminal?): KloonTerminal? {
        val color = colorSet.matchEntire(stripFormatting(message).trim())?.groupValues?.get(1) ?: return null
        return KloonTerminal.entries.firstOrNull { it.name == color }?.takeIf { it == nearest }
    }
}

@Serializable
internal data class RiftProgress(val kloonTerminals: Set<String> = emptySet())

internal class RiftProgressStore(path: Path) :
    SortedMapStore<RiftProgress>(path, "gsm-rift-progress-", RiftProgress.serializer(), Map<*, *>::isEmpty)
