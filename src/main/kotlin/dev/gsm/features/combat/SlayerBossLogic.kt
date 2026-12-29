package dev.gsm.features.combat

import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.cleanText
import dev.gsm.util.formatSecondsTenths
import kotlinx.serialization.Serializable
import java.util.Base64
import kotlin.math.roundToLong

internal object SlayerBossLogic {
    @Serializable
    enum class Family(val rngName: String) {
        REVENANT("Zombie"), TARANTULA("Spider"), SVEN("Wolf"),
        VOIDGLOOM("Enderman"), INFERNO("Blaze"), BLOODFIEND("Vampire"),
    }

    enum class Attunement { ASHEN, AURIC, SPIRIT, CRYSTAL }

    enum class Dagger(val label: String, val attunements: Set<Attunement>, val itemNames: List<String>) {
        TWILIGHT("Twilight", setOf(Attunement.SPIRIT, Attunement.CRYSTAL),
            listOf("Twilight Dagger", "Mawdredge Dagger", "Deathripper Dagger")),
        FIREDUST("Firedust", setOf(Attunement.ASHEN, Attunement.AURIC),
            listOf("Firedust Dagger", "Kindlebane Dagger", "Pyrochaos Dagger")),
    }

    enum class Demon(val marker: String, val label: String) {
        QUAZII("ⓆⓊⒶⓏⒾⒾ", "quazii"),
        TYPHOEUS("ⓉⓎⓅⒽⓄⒺⓊⓈ", "typhoeus"),
    }
    enum class Mechanic { BEACON, NUKEKUBI, STEAK, MANIA, TWINCLAWS, ICHOR, KILLER_SPRING }

    data class Mob(val name: String, val family: Family, val miniboss: Boolean = false, val bigBoy: Boolean = false)
    data class Health(val current: Long, val maximum: Long? = null)
    data class FirePillar(val seconds: Int, val hits: Int)
    data class EggSac(val seconds: Int, val hits: Int, val required: Int)
    data class DemonTag(val demon: Demon, val health: Health?)
    data class Nametag(
        val mob: Mob,
        val tier: String?,
        val health: Health?,
        val shieldHits: Int?,
        val attunement: Attunement?,
        val mechanics: Set<Mechanic>,
    ) {
        val title: String get() = listOfNotNull(mob.name, tier).joinToString(" ")
    }

    data class RngMeter(val family: Family?, val storedXp: Long?, val percent: Double?)

    data class NameClassification(
        val nametag: Nametag?,
        val owner: String?,
        val shieldHits: Int?,
        val attunement: Attunement?,
        val firePillar: FirePillar?,
        val mechanics: Set<Mechanic>,
        val eggSac: EggSac?,
        val demon: DemonTag?,
        val twinclawsSeconds: Double?,
    )

    const val SCAN_RANGE = 40.0
    const val MECHANIC_RANGE = 22.0
    const val TWINCLAWS_COOLDOWN_MS = 5_000L
    const val PRIMORDIAL_JOCKEY = "Primordial Jockey"
    const val PRIMORDIAL_VISCOUNT = "Primordial Viscount"

    fun withinScanRange(distanceSquared: Double): Boolean = distanceSquared <= SCAN_RANGE * SCAN_RANGE

    fun minibossShown(mob: Mob, questFamily: Family?, questOnly: Boolean): Boolean =
        mob.miniboss && (!questOnly || mob.family == questFamily)

    fun isHatchlingWarning(line: String): Boolean =
        cleanText(line) == "You need to kill the Broodfather's hatchlings before it can be damaged again!"

    fun shouldScanVoidgloom(activeFamily: Family?, bossNearby: Boolean, onTheEnd: Boolean): Boolean =
        activeFamily == Family.VOIDGLOOM && (bossNearby || onTheEnd)

    private val bigBoys = setOf(
        "Deformed Revenant", "Atoned Champion", "Atoned Revenant",
        "Mutant Tarantula", PRIMORDIAL_VISCOUNT,
        "Sven Alpha", "Primal Soul", "Voidcrazed Maniac", "Burningsoul Demon",
    )

    private val mobs = buildMap {
        fun register(family: Family, bosses: List<String>, vararg minibosses: String) {
            for (name in bosses) put(name, Mob(name, family))
            for (name in minibosses) put(name, Mob(name, family, miniboss = true, bigBoy = name in bigBoys))
        }
        register(Family.REVENANT, listOf("Revenant Horror", "Atoned Horror"),
            "Revenant Sycophant", "Revenant Champion", "Deformed Revenant", "Atoned Champion", "Atoned Revenant")
        register(Family.TARANTULA, listOf("Tarantula Broodfather", "Conjoined Brood"),
            "Tarantula Vermin", "Tarantula Beast", "Mutant Tarantula", PRIMORDIAL_JOCKEY, PRIMORDIAL_VISCOUNT)
        register(Family.SVEN, listOf("Sven Packmaster", "Packmaster Soul"),
            "Pack Enforcer", "Sven Follower", "Sven Alpha", "Follower Soul", "Primal Soul")
        register(Family.VOIDGLOOM, listOf("Voidgloom Seraph"), "Voidling Devotee", "Voidling Radical", "Voidcrazed Maniac")
        register(Family.INFERNO, listOf("Inferno Demonlord"), "Flare Demon", "Kindleheart Demon", "Burningsoul Demon")
        register(Family.BLOODFIEND, listOf("Riftstalker Bloodfiend", "Bloodfiend"))
    }
    private val mobPattern = Regex(
        """^[^\p{L}\p{N}]*(?:Lv\.?\s*\d+][^\p{L}\p{N}]*)?(${mobs.keys.joinToString("|", transform = Regex::escape)})\b(?:\s+(VI|IV|V|III|II|I)\b)?""",
    )
    private val namedSpawn = Regex("""SLAYER BOSS! The .+ spawned!""")
    private const val HP_VALUE = "[0-9][0-9,]*(?:\\.[0-9]+)?[kKmMbB]?"
    private val healthPattern = Regex("""(?<![\w.,/])($HP_VALUE)(?:\s*/\s*($HP_VALUE))?\s*❤""")
    private val hitsPattern = Regex("""\b(\d+)\s+Hits?\b""", RegexOption.IGNORE_CASE)
    private val pillarPattern = Regex("""(\d+)s\s+(\d+)\s+hits""", RegexOption.IGNORE_CASE)
    private val eggSacPattern = Regex("""(\d+)s\s+(\d+)/(\d+)""")
    private val twinclawsTimerPattern = Regex("""\bTWINCLAWS\b\D*(\d+(?:\.\d+)?)s\b""")
    private val infernoMaxHealth = longArrayOf(2_500_000, 10_000_000, 45_000_000, 150_000_000)
    private val attunementPattern = Regex("""\b(ASHEN|AURIC|SPIRIT|CRYSTAL)\b""")
    private val steakPattern = Regex("""\bSTEAK\b|❤\s*҉""")
    private val maniaPattern = Regex("""\bMANIA\b""")
    private val twinclawsPattern = Regex("""\bTWINCLAWS\b""")
    private val ichorPattern = Regex("""\b(?:BLOOD\s+)?ICHOR\b""", RegexOption.IGNORE_CASE)
    private val nukekubiPattern = Regex("""\bNUKEKUBI(?:\s+FIXATION)?\b""", RegexOption.IGNORE_CASE)
    private val beaconPattern = Regex("""(?:YANG\s+GLYPH|BEACON)[!.]?""", RegexOption.IGNORE_CASE)
    private val ownerPattern = Regex("""(\w{1,16})'s? SLAYER BOSS""")
    private val rngPattern = Regex(
        """(?:(Zombie|Spider|Wolf|Enderman|Blaze|Vampire) (?:Slayer )?)?RNG Meter\s*(?:[-–:]\s*)?(?:(\d{1,3}(?:,\d{3})+|\d+)\s+Stored XP)?\s*(?:\(?([\d]+(?:\.\d+)?)%\)?)?""",
        RegexOption.IGNORE_CASE,
    )
    private val skullPattern = Regex("""textures\.minecraft\.net/texture/([a-f0-9]+)""")
    private const val NUKEKUBI_TEXTURE = "eb07594e2df273921a77c101d0bfdfa1115abed5b9b2029eb496ceba9bdbb4b3"
    private const val ICHOR_TEXTURE = "c0340923a6de4825a176813d133503eff186db0896e32b6704928c2a2bf68422"
    private const val KILLER_SPRING_TEXTURE = "77f7a7bc8ac86f23ca7bf98afeb76960227e1832fe209a3026f6ceb8bde74f54"

    fun nametag(raw: String): Nametag? = parseNametag(cleanText(raw))

    fun classifyName(raw: String, activeFamily: Family?): NameClassification {
        val name = cleanText(raw)
        val owner = parseOwner(name)
        val nametag = if (owner == null) parseNametag(name) else null
        return NameClassification(
            nametag,
            if (activeFamily != null) owner else null,
            if (activeFamily == Family.VOIDGLOOM) nametag?.shieldHits ?: parseShieldHits(name) else null,
            if (activeFamily == Family.INFERNO) nametag?.attunement ?: parseAttunement(name) else null,
            if (activeFamily == Family.INFERNO) parseFirePillar(name) else null,
            if (activeFamily != null) parseMechanics(name, activeFamily) else emptySet(),
            if (activeFamily == Family.TARANTULA) parseEggSac(name) else null,
            if (activeFamily == Family.INFERNO) parseDemon(name) else null,
            if (activeFamily == Family.BLOODFIEND) parseTwinclawsSeconds(name) else null,
        )
    }

    fun eggSac(raw: String): EggSac? = parseEggSac(cleanText(raw))

    private fun parseEggSac(name: String): EggSac? {
        val match = eggSacPattern.matchEntire(name) ?: return null
        val required = match.groupValues[3].toIntOrNull()?.takeIf { it > 0 } ?: return null
        return EggSac(match.groupValues[1].toIntOrNull() ?: return null, match.groupValues[2].toIntOrNull() ?: return null, required)
    }

    fun demon(raw: String): DemonTag? = parseDemon(cleanText(raw))

    private fun parseDemon(name: String): DemonTag? {
        val demon = Demon.entries.firstOrNull { it.marker in name } ?: return null
        return DemonTag(demon, parseHealth(name.substringAfter(demon.marker)))
    }

    fun twinclawsSeconds(raw: String): Double? = parseTwinclawsSeconds(cleanText(raw))

    private fun parseTwinclawsSeconds(name: String): Double? =
        twinclawsTimerPattern.find(name)?.groupValues?.get(1)?.toDoubleOrNull()

    fun dagger(attunement: Attunement): Dagger = Dagger.entries.first { attunement in it.attunements }

    fun heldDagger(itemName: String): Dagger? {
        val name = cleanText(itemName)
        return Dagger.entries.firstOrNull { dagger -> dagger.itemNames.any { it in name } }
    }

    fun infernoMaxHealth(tier: Int): Long? = infernoMaxHealth.getOrNull(tier - 1)

    private fun parseNametag(name: String): Nametag? {
        val match = mobPattern.find(name) ?: return null
        val mob = mobs.getValue(match.groupValues[1])
        val details = name.substring(match.range.last + 1).trim()
        return Nametag(
            mob, match.groups[2]?.value, parseHealth(details),
            if (mob.family == Family.VOIDGLOOM) parseShieldHits(details) else null,
            if (mob.family == Family.INFERNO) parseAttunement(details) else null,
            parseMechanics(details, mob.family),
        )
    }

    private fun parseHealth(details: String): Health? {
        val hp = healthPattern.find(details) ?: return null
        val current = parseHp(hp.groupValues[1]) ?: return null
        val maximum = hp.groups[2]?.value?.let { parseHp(it) ?: return null }
        return Health(current, maximum)
    }

    fun shieldHits(raw: String): Int? = parseShieldHits(cleanText(raw))

    private fun parseShieldHits(name: String): Int? = hitsPattern.find(name)?.groupValues?.get(1)?.toIntOrNull()

    fun attunement(raw: String): Attunement? = parseAttunement(cleanText(raw))

    private fun parseAttunement(name: String): Attunement? = attunementPattern.find(name)?.groupValues?.get(1)?.let(Attunement::valueOf)

    fun firePillar(raw: String): FirePillar? = parseFirePillar(cleanText(raw))

    private fun parseFirePillar(name: String): FirePillar? {
        val match = pillarPattern.matchEntire(name) ?: return null
        return FirePillar(match.groupValues[1].toIntOrNull() ?: return null, match.groupValues[2].toIntOrNull() ?: return null)
    }

    fun mechanics(raw: String, family: Family): Set<Mechanic> = parseMechanics(cleanText(raw), family)

    private fun parseMechanics(name: String, family: Family): Set<Mechanic> =
        when (family) {
            Family.VOIDGLOOM -> when {
                beaconPattern.matches(name) -> setOf(Mechanic.BEACON)
                nukekubiPattern.containsMatchIn(name) -> setOf(Mechanic.NUKEKUBI)
                else -> emptySet()
            }
            Family.BLOODFIEND -> buildSet {
                if (steakPattern.containsMatchIn(name)) add(Mechanic.STEAK)
                if (maniaPattern.containsMatchIn(name)) add(Mechanic.MANIA)
                if (twinclawsPattern.containsMatchIn(name)) add(Mechanic.TWINCLAWS)
                if (ichorPattern.containsMatchIn(name)) add(Mechanic.ICHOR)
            }
            else -> emptySet()
        }

    fun skullMechanic(texture: String): Mechanic? {
        val decoded = try {
            Base64.getDecoder().decode(texture).decodeToString()
        } catch (_: IllegalArgumentException) {
            return null
        }
        return when (skullPattern.find(decoded)?.groupValues?.get(1)) {
            NUKEKUBI_TEXTURE -> Mechanic.NUKEKUBI
            ICHOR_TEXTURE -> Mechanic.ICHOR
            KILLER_SPRING_TEXTURE -> Mechanic.KILLER_SPRING
            else -> null
        }
    }

    fun owner(raw: String): String? = parseOwner(cleanText(raw))

    private fun parseOwner(name: String): String? = ownerPattern.matchEntire(name)?.groupValues?.get(1)

    fun rngMeter(raw: String): RngMeter? {
        val match = rngPattern.matchEntire(cleanText(raw)) ?: return null
        val family = Family.entries.firstOrNull { it.rngName.equals(match.groupValues[1], ignoreCase = true) }
        val xp = match.groups[2]?.value?.let { SkyBlockNumbers.parseGroupedLong(it) ?: return null }
        val percent = match.groups[3]?.value?.let {
            SkyBlockNumbers.parseGroupedDouble(it)?.takeIf { value -> value in 0.0..100.0 } ?: return null
        }
        if (xp == null && percent == null) return null
        return RngMeter(family, xp, percent)
    }

    private fun parseHp(text: String): Long? = SkyBlockNumbers.parseCompactNumber(text)?.roundToLong()

    class FirePits {
        private var lastHealth: Long? = null

        fun update(tier: Int?, health: Health?): Boolean {
            val current = health?.current ?: return false
            val previous = lastHealth
            lastHealth = current
            if (tier == null || tier < 3 || previous == null) return false
            val threshold = (health.maximum ?: infernoMaxHealth(tier) ?: return false) / 3
            return previous > threshold && current <= threshold
        }

        fun reset() {
            lastHealth = null
        }
    }

    class HolyIce {
        private var seenAtMs: Long? = null
        private var alertedAtMs: Long? = null

        fun update(twinclaws: Boolean, nowMs: Long, delayMs: Long): Boolean {
            if (!twinclaws) {
                seenAtMs = null
                return false
            }
            val seen = seenAtMs ?: nowMs.also { seenAtMs = it }
            if (nowMs - seen < delayMs) return false
            val last = alertedAtMs
            if (last != null && nowMs - last < TWINCLAWS_COOLDOWN_MS) return false
            alertedAtMs = nowMs
            return true
        }

        fun reset() {
            seenAtMs = null
            alertedAtMs = null
        }
    }

    sealed interface FightUpdate {
        data class Spawned(val name: String) : FightUpdate
        data class Slain(val ttkMs: Long) : FightUpdate
    }

    enum class NoticeStyle { BANNER, TOAST }

    data class Notice(val style: NoticeStyle, val title: String, val subtitle: String, val tag: String)

    fun notice(update: FightUpdate): Notice = when (update) {
        is FightUpdate.Spawned -> Notice(NoticeStyle.BANNER, "Slayer spawned", update.name, "slayer_spawn")
        is FightUpdate.Slain ->
            Notice(NoticeStyle.TOAST, "Boss slain", "ttk ${formatSecondsTenths(update.ttkMs)}", "slayer_slain")
    }

    class Fight {
        var quest: Nametag? = null
            private set
        var spawnedAtMs: Long? = null
            private set
        var lastKillMs: Long? = null
            private set
        private var sidebarMissingAtMs: Long? = null
        var awaitingNextQuest = false
            private set

        fun scoreboard(lines: List<String>, nowMs: Long): FightUpdate? {
            val next = SlayerParsers.scoreboard(lines)
            val boss = next?.boss?.let(::nametag)
            if (next == null || boss == null) {
                if (sidebarMissingAtMs == null) sidebarMissingAtMs = nowMs
                expireSidebar(nowMs)
                return null
            }
            sidebarMissingAtMs = null
            if (quest?.title != boss.title && spawnedAtMs != null) spawnedAtMs = null
            quest = boss
            return when (next.phase) {
                SlayerParsers.Phase.GRIND -> {
                    spawnedAtMs = null
                    awaitingNextQuest = false
                    null
                }
                SlayerParsers.Phase.BOSS -> spawn(nowMs)
                SlayerParsers.Phase.SLAIN -> slay(nowMs)
            }
        }

        fun chat(line: String, nowMs: Long): FightUpdate? = when (SlayerParsers.chat(line)) {
            SlayerParsers.Message.STARTED -> {
                clearQuest()
                null
            }
            SlayerParsers.Message.SLAIN -> slay(nowMs)
            SlayerParsers.Message.COMPLETED -> slay(nowMs).also { endQuest() }
            SlayerParsers.Message.COCOONED -> {
                slay(nowMs)
                endQuest()
                null
            }
            SlayerParsers.Message.ENDED -> {
                endQuest()
                null
            }
            null -> {
                val plain = cleanText(line)
                if (plain == "SLAYER BOSS SPAWNED!" || namedSpawn.matches(plain)) spawn(nowMs) else null
            }
        }

        fun expireSidebar(nowMs: Long) {
            val missing = sidebarMissingAtMs ?: return
            if (nowMs - missing >= 2_000) {
                quest = null
                spawnedAtMs = null
            }
        }

        fun clearQuest() {
            quest = null
            spawnedAtMs = null
            sidebarMissingAtMs = null
            awaitingNextQuest = false
        }

        private fun endQuest() {
            clearQuest()
            awaitingNextQuest = true
        }

        private fun spawn(nowMs: Long): FightUpdate.Spawned? {
            val name = quest?.title ?: return null
            if (awaitingNextQuest || spawnedAtMs != null) return null
            spawnedAtMs = nowMs
            return FightUpdate.Spawned(name)
        }

        private fun slay(nowMs: Long): FightUpdate.Slain? {
            awaitingNextQuest = true
            val start = spawnedAtMs ?: return null
            spawnedAtMs = null
            return FightUpdate.Slain(nowMs - start).also { lastKillMs = it.ttkMs }
        }
    }
}
