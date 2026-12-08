package dev.gsm.features.combat

import dev.gsm.core.config.Setting
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.combat.SlayerBossLogic.EggSac
import dev.gsm.features.combat.SlayerBossLogic.Family
import dev.gsm.features.combat.SlayerBossLogic.MECHANIC_RANGE
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import net.minecraft.sounds.SoundEvents
import java.util.UUID

internal class TarantulaSlayer(
    active: () -> Boolean,
    private val eggSacHits: Setting<Boolean>,
    private val hatchlingAlert: Setting<Boolean>,
) : SlayerFightPart(active, setOf(SkyBlockIsland.SPIDERS_DEN, SkyBlockIsland.CRIMSON_ISLE)) {
    private var eggSac: EggSac? = null
    private val seenEggSacs = mutableSetOf<UUID>()

    override fun chat(plain: String) {
        if (hatchlingAlert.value && SlayerBossLogic.isHatchlingWarning(plain)) {
            PopupManager.banner("boss invulnerable", "kill the hatchlings", accentColor = EGG_SAC_COLOR,
                durationMs = 2_000, tag = "slayer_hatchlings")
        }
    }

    override fun mechanicsScanned(scan: SlayerFight.BossScan) {
        if (scan.family != Family.TARANTULA) return
        if (!eggSacHits.value) {
            eggSac = null
            return
        }
        val sacs = scan.tags.mapNotNull { tag ->
            val sac = tag.classification.eggSac ?: return@mapNotNull null
            val distance = tag.stand.distanceToSqr(scan.origin)
            if (distance > MECHANIC_RANGE * MECHANIC_RANGE) null else Triple(tag.stand, sac, distance)
        }
        eggSac = sacs.minByOrNull { it.third }?.second
        val fresh = sacs.filter { (stand, _, _) -> seenEggSacs.add(stand.uuid) }
        if (fresh.isNotEmpty()) {
            PopupManager.banner("egg sac", "shoot it", accentColor = EGG_SAC_COLOR,
                durationMs = 1_500, sound = SoundEvents.NOTE_BLOCK_PLING.value(), tag = "slayer_egg_sac")
        }
    }

    override fun bossLost() {
        eggSac = null
    }

    override fun fightCleared() {
        eggSac = null
    }

    override fun worldCleared() {
        seenEggSacs.clear()
    }

    override fun bossHudLines(): List<HudLine> = listOfNotNull(eggSac?.let(::eggSacLine))

    private fun eggSacLine(sac: EggSac): HudLine = HudLine(
        HudText.line("egg sac", "${sac.hits}/${sac.required} hits", HudText.progressColor(sac.hits, sac.required)).spans +
            HudSpan(", ${sac.seconds}s", HudText.AQUA),
    )

    private companion object {
        const val EGG_SAC_COLOR = 0xFFB46CFF.toInt()
    }
}
