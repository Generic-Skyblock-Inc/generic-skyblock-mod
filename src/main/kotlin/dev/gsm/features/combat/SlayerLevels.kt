package dev.gsm.features.combat

import dev.gsm.core.config.GsmPaths
import dev.gsm.core.repo.NeuRepo
import dev.gsm.features.combat.SlayerBossLogic.Family
import dev.gsm.features.combat.SlayerQuestLogic.LevelProgress
import dev.gsm.features.economy.EconomyValue
import dev.gsm.features.events.Mayor
import dev.gsm.features.inventory.ProfileScoped
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudText
import dev.gsm.util.formatCoins
import dev.gsm.util.formatInteger
import kotlinx.serialization.builtins.MapSerializer

internal class SlayerLevels {
    private val profiles = ProfileScoped.tracked("slayer levels") { uuid, profile ->
        val path = GsmPaths.default.profileFile(uuid.toString(), profile, "slayer-levels", "slayer-levels")
        EconomyValue(path, MapSerializer(Family.serializer(), LevelProgress.serializer()), emptyMap())
    }

    fun chat(plain: String) {
        val store = profiles.writable ?: return
        val progress = SlayerQuestLogic.levelProgress(plain) ?: leveledUp(plain, store.current) ?: return
        store.update(store.current + (progress.family to progress))
    }

    fun hudLines(bossTitle: String): List<HudLine> {
        val family = SlayerBossLogic.nametag(bossTitle)?.mob?.family ?: return emptyList()
        val progress = profiles.current?.current?.get(family) ?: return emptyList()
        return lines(progress, thresholds(family), SlayerQuestLogic.tier(bossTitle), xpBuffActive())
    }

    private fun leveledUp(plain: String, levels: Map<Family, LevelProgress>): LevelProgress? {
        val (family, level) = SlayerQuestLogic.levelUp(plain) ?: return null
        val quest = SlayerFight.lastQuest?.takeIf { it.mob.family == family }
        val gained = quest?.let { SlayerQuestLogic.tier(it.title) }?.let { SlayerQuestLogic.xpPerBoss(family, it, xpBuffActive()) }
        return SlayerQuestLogic.leveledUp(levels[family], family, level, thresholds(family), gained ?: 0.0)
    }

    private fun thresholds(family: Family): List<Long> =
        NeuRepo.index?.leveling?.slayerXp?.get(family.rngName.lowercase()).orEmpty()

    private fun xpBuffActive(): Boolean {
        val perk = Mayor.currentPerkpocalypse?.takeIf { it.expiresAt > System.currentTimeMillis() }?.perk
        return Mayor.currentSnapshot?.hasPerk(XP_BUFF_PERK, perk) == true
    }

    companion object {
        private const val XP_BUFF_PERK = "Slayer XP Buff"

        fun lines(progress: LevelProgress, thresholds: List<Long>, tier: Int?, xpBuff: Boolean): List<HudLine> {
            val remaining = progress.xpToNext ?: return emptyList()
            val label = "${progress.family.rngName} Slayer ${progress.level}"
            val needed = thresholds.getOrNull(progress.level)
            val xp = if (needed == null) "${formatInteger(remaining)} XP left"
            else "${formatInteger((needed - remaining).coerceAtLeast(0))}/${formatCoins(needed.toDouble())} XP"
            val bosses = tier?.let { SlayerQuestLogic.bossesToLevel(remaining, progress.family, it, xpBuff) }
            return listOfNotNull(
                HudText.line(label, xp, HudText.AQUA),
                bosses?.let { HudText.line("Bosses to level ${progress.level + 1}", formatInteger(it)) },
            )
        }
    }
}
