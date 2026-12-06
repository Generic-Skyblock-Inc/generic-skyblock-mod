package dev.gsm.features.slayers

import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.slayers.SlayerBossLogic.Family
import dev.gsm.features.slayers.SlayerBossLogic.MECHANIC_RANGE
import dev.gsm.features.slayers.SlayerBossLogic.Mechanic
import dev.gsm.features.slayers.SlayerFight.Highlight
import dev.gsm.features.slayers.SlayerFight.Shape
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import net.minecraft.sounds.SoundEvents
import java.util.Locale

@GsmFeature
internal object RiftstalkerSlayer : SlayerFightFeature(
    "riftstalker_slayer", "Riftstalker", "vampire phases and holy ice", defaultEnabled = true,
    islands = setOf(SkyBlockIsland.RIFT),
) {
    private const val STEAK_COLOR = 0xFFFFD166.toInt()
    private const val ICHOR_COLOR = 0xFFF83B78.toInt()
    private const val HOLY_ICE_COLOR = 0xFF9BE7FF.toInt()
    private const val KILLER_SPRING_COLOR = 0xFFFF8A3D.toInt()

    private val holyIceAlert = toggle("holy_ice_alert", "Holy Ice Indicator", true)
    private val holyIceDelay = slider("holy_ice_delay", "Holy Ice Delay (ms)", 250.0, 0.0..1_500.0)
    private val killerSprings = toggle("killer_spring_highlight", "Killer Spring Highlight", true)

    private val ichorHighlight = Highlight(Shape.SKULL) { ICHOR_COLOR.takeIf { enabled } }
    private val steakHighlight = Highlight(Shape.NAMETAG) { STEAK_COLOR.takeIf { enabled } }
    private val killerSpringHighlight = Highlight(Shape.SKULL) { KILLER_SPRING_COLOR.takeIf { enabled && killerSprings.value } }

    private var vampirePhases = emptySet<Mechanic>()
    private val holyIce = SlayerBossLogic.HolyIce()
    private var twinclawsSeconds: Double? = null

    override fun mechanicsScanned(scan: SlayerFight.BossScan) {
        if (scan.family != Family.BLOODFIEND) return
        val boss = scan.boss
        val position = scan.origin
        val phases = boss.nametag.mechanics.toMutableSet()
        var twinclaws: Double? = null
        for (tag in scan.tags) {
            val stand = tag.stand
            val distance = stand.distanceToSqr(position)
            if (distance > MECHANIC_RANGE * MECHANIC_RANGE) continue
            val mechanics = tag.classification.mechanics
            if (Mechanic.ICHOR in mechanics) scan.highlights[stand] = ichorHighlight
            if (distance <= 25.0) {
                phases.addAll(mechanics)
                twinclaws = twinclaws ?: tag.classification.twinclawsSeconds
            }
        }
        twinclawsSeconds = twinclaws
        if (holyIce.update(Mechanic.TWINCLAWS in phases, scan.now, holyIceDelay.value.toLong()) && holyIceAlert.value) {
            PopupManager.banner("holy ice", "twinclaws incoming", accentColor = HOLY_ICE_COLOR, durationMs = 1_500,
                sound = SoundEvents.NOTE_BLOCK_PLING.value(), tag = "slayer_holy_ice")
        }
        for (stand in scan.stands) {
            if (stand.distanceToSqr(position) > MECHANIC_RANGE * MECHANIC_RANGE) continue
            when (SlayerFight.skullMechanic(stand)) {
                Mechanic.ICHOR -> scan.highlights[stand] = ichorHighlight
                Mechanic.KILLER_SPRING -> if (killerSprings.value) scan.highlights[stand] = killerSpringHighlight
                else -> Unit
            }
        }
        if (Mechanic.STEAK in phases) {
            scan.highlights[boss.entity] = steakHighlight
            if (Mechanic.STEAK !in vampirePhases) {
                PopupManager.banner("STEAK NOW!", boss.nametag.title, accentColor = STEAK_COLOR,
                    sound = SoundEvents.NOTE_BLOCK_PLING.value(), tag = "slayer_steak")
            }
        }
        if (Mechanic.TWINCLAWS in phases && Mechanic.TWINCLAWS !in vampirePhases) {
            PopupManager.banner("TWINCLAWS!", accentColor = ICHOR_COLOR, durationMs = 1_750, tag = "slayer_twinclaws")
        }
        vampirePhases = phases
    }

    override fun bossLost() {
        twinclawsSeconds = null
    }

    override fun fightCleared() {
        vampirePhases = emptySet()
        twinclawsSeconds = null
        holyIce.reset()
    }

    override fun bossHudLines(): List<HudLine> = buildList {
        if (SlayerFight.activeBoss != null && Mechanic.MANIA in vampirePhases) add(HudText.line("Phase", "MANIA", HudText.BAD))
        twinclawsSeconds?.let { add(HudText.line("twinclaws", String.format(Locale.ROOT, "%.1fs", it), HudText.AQUA)) }
    }
}
