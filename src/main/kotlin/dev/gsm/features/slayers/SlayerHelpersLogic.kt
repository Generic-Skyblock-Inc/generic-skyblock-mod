package dev.gsm.features.slayers

import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.slayers.SlayerBossLogic.Family
import dev.gsm.util.stripFormatting

internal object SlayerHelpersLogic {
    enum class Shield(val color: Int) {
        ASHEN(0xFF555555.toInt()),
        AURIC(0xFFFFFF55.toInt()),
        SPIRIT(0xFFFFFFFF.toInt()),
        CRYSTAL(0xFF55FFFF.toInt()),
        IMMUNE(0xFFFF5555.toInt()),
    }

    enum class ChatSpam { ATTUNEMENT, MINIBOSS_SPAWN }

    const val ATTUNEMENT_TAG_RANGE = 2.5
    const val LAZER_DURATION_MS = 8_000L
    const val LAZER_COOLDOWN_MS = 10_000L
    const val MADDOX_COMMAND = "/call slayer"

    private val shieldPattern = Regex("""\b(ASHEN|AURIC|SPIRIT|CRYSTAL|IMMUNE)\b""")
    private val rewardsMenu = Regex(""".*Slayer LVL Rewards""")
    private val attunementSpam = Regex("""Strike using the .+ attunement on your dagger!|Your hit was reduced by Hellion Shield!""")
    private val minibossSpawn = Regex("""SLAYER MINI-BOSS .+ has spawned!""")
    private val svenPup = Regex("""(?:\[Lv\d+] )?Sven Pup\b.*""")

    fun shield(raw: String): Shield? = shieldPattern.find(clean(raw))?.groupValues?.get(1)?.let(Shield::valueOf)

    fun isQuestFailure(raw: String): Boolean = when (clean(raw)) {
        "SLAYER QUEST FAILED!", "Your Slayer Quest has been cancelled!" -> true
        else -> false
    }

    fun isQuestComplete(raw: String): Boolean = clean(raw) == "SLAYER QUEST COMPLETE!"

    fun chatSpam(raw: String): ChatSpam? {
        val line = clean(raw)
        return when {
            attunementSpam.matches(line) -> ChatSpam.ATTUNEMENT
            minibossSpawn.matches(line) -> ChatSpam.MINIBOSS_SPAWN
            else -> null
        }
    }

    fun isSvenPupName(raw: String): Boolean = svenPup.matches(clean(raw))

    fun isRewardsMenu(title: String): Boolean = rewardsMenu.matches(clean(title))

    fun isUnclaimedReward(lore: List<String>): Boolean = lore.lastOrNull()?.let(::clean) == "Click to claim rewards!"

    private val spiderSounds = listOf("entity.spider.", "entity.silverfish.", "entity.skeleton.", "entity.bat.hurt")
    private val blazeSounds = listOf(
        "entity.blaze.", "entity.ghast.shoot", "block.fire.ambient", "block.lava.pop", "entity.lightning_bolt.",
    )

    fun soundFamily(path: String): Family? = when {
        path.startsWith("entity.wolf") -> Family.SVEN
        path.startsWith("entity.enderman.") -> Family.VOIDGLOOM
        spiderSounds.any(path::startsWith) -> Family.TARANTULA
        blazeSounds.any(path::startsWith) -> Family.INFERNO
        else -> null
    }

    fun mutesOn(family: Family, island: SkyBlockIsland, questFamily: Family?): Boolean = when (family) {
        Family.SVEN -> island == SkyBlockIsland.HUB || island == SkyBlockIsland.THE_PARK
        Family.VOIDGLOOM -> island == SkyBlockIsland.THE_END
        Family.TARANTULA -> island == SkyBlockIsland.SPIDERS_DEN || (island == SkyBlockIsland.CRIMSON_ISLE && questFamily != Family.INFERNO)
        Family.INFERNO -> island == SkyBlockIsland.CRIMSON_ISLE
        Family.REVENANT, Family.BLOODFIEND -> false
    }

    enum class QuestWarning { NO_QUEST, WRONG_SLAYER }

    const val QUEST_WARNING_COOLDOWN_MS = 10_000L
    const val QUEST_WARNING_RANGE = 6.0
    const val WEAPON_USE_WINDOW_MS = 500L
    const val SLAIN_GRACE_MS = 5_000L

    private val areaFamilies = mapOf(
        "Graveyard" to Family.REVENANT, "Revenant Cave" to Family.REVENANT, "Crypts" to Family.REVENANT,
        "Spider Mound" to Family.TARANTULA, "Arachne's Burrow" to Family.TARANTULA, "Arachne's Sanctuary" to Family.TARANTULA,
        "Burning Desert" to Family.TARANTULA,
        "Ruins" to Family.SVEN, "Howling Cave" to Family.SVEN, "Soul Cave" to Family.SVEN, "Spirit Cave" to Family.SVEN,
        "Void Sepulture" to Family.VOIDGLOOM, "Zealot Bruiser Hideout" to Family.VOIDGLOOM, "Dragon's Nest" to Family.VOIDGLOOM,
        "Stronghold" to Family.INFERNO, "The Wasteland" to Family.INFERNO, "Smoldering Tomb" to Family.INFERNO,
    )
    private val familyLabels = mapOf(
        Family.REVENANT to "revenant", Family.TARANTULA to "tarantula", Family.SVEN to "sven",
        Family.VOIDGLOOM to "voidgloom", Family.INFERNO to "inferno", Family.BLOODFIEND to "vampire",
    )

    fun areaFamily(area: String?): Family? = area?.trim()?.let(areaFamilies::get)

    fun questWarning(areaFamily: Family, questFamily: Family?, questDone: Boolean): QuestWarning? = when {
        questFamily == null || questDone -> QuestWarning.NO_QUEST
        questFamily != areaFamily -> QuestWarning.WRONG_SLAYER
        else -> null
    }

    fun warningText(warning: QuestWarning, areaFamily: Family, questFamily: Family?): Pair<String, String> = when (warning) {
        QuestWarning.NO_QUEST -> "no slayer quest" to "start one for this ${label(areaFamily)} area"
        QuestWarning.WRONG_SLAYER -> "wrong slayer" to "you have ${questFamily?.let(::label)}, this area is ${label(areaFamily)}"
    }

    fun label(family: Family): String = familyLabels.getValue(family)

    class QuestWarningCooldown {
        private var lastWarningMs: Long? = null

        fun tryWarn(nowMs: Long): Boolean {
            val last = lastWarningMs
            if (last != null && nowMs - last < QUEST_WARNING_COOLDOWN_MS) return false
            lastWarningMs = nowMs
            return true
        }

        fun reset() {
            lastWarningMs = null
        }
    }

    class LazerTimer {
        private var startedAtMs: Long? = null
        private var riding = false

        fun update(ridingNow: Boolean, nowMs: Long) {
            val start = startedAtMs
            if (ridingNow && !riding && (start == null || nowMs - start >= LAZER_COOLDOWN_MS)) startedAtMs = nowMs
            riding = ridingNow
        }

        fun remainingMs(nowMs: Long): Long? {
            val start = startedAtMs ?: return null
            if (!riding) return null
            return (LAZER_DURATION_MS - (nowMs - start)).takeIf { it > 0 }
        }

        fun reset() {
            startedAtMs = null
            riding = false
        }
    }

    private fun clean(text: String) = stripFormatting(text).trim()
}
