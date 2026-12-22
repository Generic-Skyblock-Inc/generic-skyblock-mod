package dev.gsm.features.combat

import dev.gsm.core.config.Setting
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.combat.SlayerBossLogic.Family
import dev.gsm.features.combat.SlayerBossLogic.MECHANIC_RANGE
import dev.gsm.features.combat.SlayerBossLogic.Mechanic
import dev.gsm.features.combat.SlayerFight.Highlight
import dev.gsm.features.combat.SlayerFight.Shape
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import net.minecraft.sounds.SoundEvents
import java.util.Locale

internal class RiftstalkerSlayer(
    active: () -> Boolean,
    private val holyIceAlert: () -> Boolean,
    private val holyIceDelay: Setting<Double>,
    private val killerSprings: () -> Boolean,
) : SlayerFightPart(active, setOf(SkyBlockIsland.RIFT)) {
    private val ichorHighlight = Highlight(Shape.SKULL) { ICHOR_COLOR.takeIf { enabled } }
    private val steakHighlight = Highlight(Shape.NAMETAG) { STEAK_COLOR.takeIf { enabled } }
    private val killerSpringHighlight = Highlight(Shape.SKULL) { KILLER_SPRING_COLOR.takeIf { enabled && killerSprings() } }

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
        if (holyIce.update(Mechanic.TWINCLAWS in phases, scan.now, holyIceDelay.value.toLong()) && holyIceAlert()) {
            PopupManager.banner("holy ice", "twinclaws incoming", accentColor = HOLY_ICE_COLOR, durationMs = 1_500,
                sound = SoundEvents.NOTE_BLOCK_PLING.value(), tag = "slayer_holy_ice", urgent = true)
        }
        for (stand in scan.stands) {
            if (stand.distanceToSqr(position) > MECHANIC_RANGE * MECHANIC_RANGE) continue
            when (SlayerFight.skullMechanic(stand)) {
                Mechanic.ICHOR -> scan.highlights[stand] = ichorHighlight
                Mechanic.KILLER_SPRING -> if (killerSprings()) scan.highlights[stand] = killerSpringHighlight
                else -> Unit
            }
        }
        if (Mechanic.STEAK in phases) {
            scan.highlights[boss.entity] = steakHighlight
            if (Mechanic.STEAK !in vampirePhases) {
                PopupManager.banner("STEAK NOW!", boss.nametag.title, accentColor = STEAK_COLOR,
                    sound = SoundEvents.NOTE_BLOCK_PLING.value(), tag = "slayer_steak", urgent = true)
            }
        }
        if (Mechanic.TWINCLAWS in phases && Mechanic.TWINCLAWS !in vampirePhases) {
            PopupManager.banner("TWINCLAWS!", accentColor = ICHOR_COLOR, durationMs = 1_750, tag = "slayer_twinclaws", urgent = true)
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
        twinclawsSeconds?.let { add(HudText.line("Twinclaws", String.format(Locale.ROOT, "%.1fs", it), HudText.AQUA)) }
    }

    private companion object {
        const val STEAK_COLOR = 0xFFFFD166.toInt()
        const val ICHOR_COLOR = 0xFFF83B78.toInt()
        const val HOLY_ICE_COLOR = 0xFF9BE7FF.toInt()
        const val KILLER_SPRING_COLOR = 0xFFFF8A3D.toInt()
    }
}
