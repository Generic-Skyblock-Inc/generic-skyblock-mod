package dev.gsm.features.combat

import dev.gsm.GsmMod
import dev.gsm.core.config.Setting
import dev.gsm.features.combat.SlayerBossLogic.Attunement
import dev.gsm.features.combat.SlayerBossLogic.Family
import dev.gsm.features.combat.SlayerBossLogic.FightUpdate
import dev.gsm.features.combat.SlayerBossLogic.NoticeStyle
import dev.gsm.features.combat.SlayerBossLogic.RngMeter
import dev.gsm.features.combat.SlayerFight.Highlight
import dev.gsm.features.combat.SlayerFight.Shape
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.formatCoins
import dev.gsm.util.formatDuration
import dev.gsm.util.formatInteger
import dev.gsm.util.formatSecondsTenths
import dev.gsm.util.nowMs
import net.minecraft.sounds.SoundEvents
import net.minecraft.util.ARGB
import java.util.UUID

internal class SlayerBoss(
    active: () -> Boolean,
    private val hudShown: Setting<Boolean>,
    private val spawnAndKillPopups: Setting<Boolean>,
    private val minibossAlert: Setting<Boolean>,
    private val highlightBoss: Setting<Boolean>,
    private val bossColor: Setting<Int>,
    private val highlightMiniboss: Setting<Boolean>,
    private val minibossColor: Setting<Int>,
    private val highlightBigBoys: Setting<Boolean>,
    private val bigBoyColor: Setting<Int>,
    private val questMinibossesOnly: Setting<Boolean>,
) : SlayerFightPart(active) {
    private val bossHighlight = Highlight(Shape.NAMETAG) { bossColor.value.takeIf { enabled && highlightBoss.value } }
    private val minibossHighlight = Highlight(Shape.NAMETAG) { minibossColor.value.takeIf { enabled && highlightMiniboss.value } }
    private val bigBoyHighlight = Highlight(Shape.NAMETAG) { bigBoyColor.value.takeIf { enabled && highlightBigBoys.value } }

    private var hitsShield: Int? = null
    private val rngMeters = mutableMapOf<Family?, RngMeter>()
    private val seenMinibosses = mutableSetOf<UUID>()

    override val scansWithoutBoss: Boolean get() = highlightMiniboss.value || highlightBigBoys.value || minibossAlert.value

    override fun fightUpdated(update: FightUpdate) {
        if (!spawnAndKillPopups.value) return
        val notice = SlayerBossLogic.notice(update)
        when (notice.style) {
            NoticeStyle.BANNER -> PopupManager.banner(notice.title, notice.subtitle,
                accentColor = ARGB.opaque(bossColor.value), sound = SoundEvents.EXPERIENCE_ORB_PICKUP, tag = notice.tag)
            NoticeStyle.TOAST -> PopupManager.toast(notice.title, notice.subtitle, accentColor = SLAIN_COLOR, tag = notice.tag)
        }
    }

    override fun mobsScanned(scan: SlayerFight.MobScan) {
        if (!highlightMiniboss.value && !highlightBigBoys.value && !minibossAlert.value) return
        val questFamily = SlayerFight.questFamily
        for ((tag, nametag) in scan.mobs) {
            if (!SlayerBossLogic.minibossShown(nametag.mob, questFamily, questMinibossesOnly.value)) continue
            val isBigBoy = nametag.mob.bigBoy
            val shouldHighlight = if (isBigBoy) highlightBigBoys.value else highlightMiniboss.value
            if (shouldHighlight) {
                val body = SlayerFight.findBody(tag.stand, nametag, scan.nearby)
                scan.highlights.putIfAbsent(body ?: tag.stand, if (isBigBoy) bigBoyHighlight else minibossHighlight)
            }
            if (minibossAlert.value && seenMinibosses.add(tag.stand.uuid)) {
                val accent = ARGB.opaque(if (isBigBoy) bigBoyColor.value else minibossColor.value)
                PopupManager.toast("Slayer Miniboss", nametag.mob.name, accentColor = accent)
            }
        }
    }

    override fun bossFound(scan: SlayerFight.BossScan) {
        if (highlightBoss.value) scan.highlights[scan.boss.entity] = bossHighlight
        if (scan.family != Family.VOIDGLOOM) return
        hitsShield = scan.boss.nametag.shieldHits ?: run {
            val position = scan.boss.tag.stand.position()
            scan.tags.asSequence().filter { it.stand.distanceToSqr(position) <= 2.25 }
                .firstNotNullOfOrNull { it.classification.shieldHits }
        }
    }

    override fun bossLost() {
        hitsShield = null
    }

    override fun fightCleared() {
        hitsShield = null
    }

    override fun worldCleared() {
        seenMinibosses.clear()
    }

    override fun reset() {
        super.reset()
        clearRngMeters()
    }

    override fun chat(plain: String) {
        val meter = SlayerBossLogic.rngMeter(plain) ?: return
        val key = meter.family ?: SlayerFight.lastQuestFamily
        val previous = rngMeters[key]
        val xp = meter.storedXp ?: previous?.storedXp
        val percent = meter.percent ?: previous?.percent?.takeIf { xp == previous.storedXp }
        rngMeters[key] = RngMeter(key, xp, percent)
    }

    fun clearRngMeters() {
        rngMeters.clear()
    }

    fun hudLines(): List<HudLine> {
        if (!hudShown.value || !GsmMod.skyBlock.inSkyBlock) return emptyList()
        return buildList {
            SlayerFight.spawnedAtMs?.let { start ->
                add(bossLine(SlayerFight.quest?.title.orEmpty()))
                val health = SlayerFight.activeBoss?.nametag?.health
                hitsShield?.let { add(shieldLine(it)) }
                if (health != null) {
                    val current = formatCoins(health.current.toDouble())
                    val maximum = health.maximum?.let { "/${formatCoins(it.toDouble())}" }.orEmpty()
                    add(HudText.line("HP", "$current$maximum ❤", HEALTH_COLOR))
                }
                add(elapsedLine(formatDuration(nowMs() - start)))
                addAll(SlayerFight.bossHudLines())
            }
            val family = SlayerFight.questFamily ?: return@buildList
            SlayerFight.lastKillMs?.let { add(HudText.line("Last kill", formatSecondsTenths(it))) }
            rngMeters[family]?.let { meter ->
                val xp = meter.storedXp?.let(::storedXp)
                val percent = meter.percent?.let { "${it.toBigDecimal().stripTrailingZeros().toPlainString()}%" }
                val progress = if (xp != null && percent != null) "$xp ($percent)" else xp ?: percent
                if (progress != null) add(rngMeterLine(progress))
            }
        }
    }

    fun previewLines(): List<HudLine> = listOf(
        bossLine("Voidgloom Seraph IV"),
        shieldLine(30),
        elapsedLine("00:17"),
        InfernoSlayer.attunementHudLine(Attunement.AURIC, InfernoSlayer.DaggerHint.HELD),
        HudText.line("Last kill", "14.2s"),
        rngMeterLine(storedXp(12_500)),
    )

    private fun storedXp(xp: Long): String = "${formatInteger(xp)} Stored XP"

    private fun bossLine(title: String): HudLine = HudText.line("Boss", title, SlayerQuestLogic.tierColor(title) ?: HudText.AQUA)

    private fun shieldLine(hits: Int): HudLine = HudText.line("Hits shield", hits.toString(), HudText.WARN)

    private fun elapsedLine(elapsed: String): HudLine = HudText.line("Elapsed", elapsed, HudText.AQUA)

    private fun rngMeterLine(progress: String): HudLine = HudText.line("RNG Meter", progress, RNG_METER_COLOR)

    private companion object {
        const val SLAIN_COLOR = 0xFFFFD166.toInt()
        const val RNG_METER_COLOR = 0xFFFF55FF.toInt()
        const val HEALTH_COLOR = HudText.RED
    }
}
