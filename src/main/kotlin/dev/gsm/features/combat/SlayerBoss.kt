package dev.gsm.features.combat

import dev.gsm.GsmMod
import dev.gsm.core.config.Setting
import dev.gsm.features.combat.SlayerBossLogic.Attunement
import dev.gsm.features.combat.SlayerBossLogic.Family
import dev.gsm.features.combat.SlayerBossLogic.FightUpdate
import dev.gsm.features.combat.SlayerBossLogic.NoticeStyle
import dev.gsm.features.combat.SlayerFight.Highlight
import dev.gsm.features.combat.SlayerFight.Shape
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.formatCoins
import dev.gsm.util.formatDuration
import dev.gsm.util.formatSecondsTenths
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.sounds.SoundEvents
import net.minecraft.util.ARGB
import java.util.UUID

internal class SlayerBoss(
    active: () -> Boolean,
    private val hudShown: Setting<Boolean>,
    private val spawnAndKillPopups: () -> Boolean,
    private val minibossAlert: () -> Boolean,
    private val highlightBoss: () -> Boolean,
    private val bossColor: Setting<Int>,
    private val highlightMiniboss: () -> Boolean,
    private val minibossColor: Setting<Int>,
    private val highlightBigBoys: () -> Boolean,
    private val bigBoyColor: Setting<Int>,
    private val questMinibossesOnly: Setting<Boolean>,
    private val levels: SlayerLevels,
) : SlayerFightPart(active) {
    private val bossHighlight = Highlight(Shape.NAMETAG) { bossColor.value.takeIf { enabled && highlightBoss() } }
    private val minibossHighlight = Highlight(Shape.NAMETAG) { minibossColor.value.takeIf { enabled && highlightMiniboss() } }
    private val bigBoyHighlight = Highlight(Shape.NAMETAG) { bigBoyColor.value.takeIf { enabled && highlightBigBoys() } }

    private var hitsShield: Int? = null
    private val rngMeter = SlayerRngMeter()
    private val seenMinibosses = mutableSetOf<UUID>()

    override val scansWithoutBoss: Boolean get() = highlightMiniboss() || highlightBigBoys() || minibossAlert()

    override fun fightUpdated(update: FightUpdate) {
        if (!spawnAndKillPopups()) return
        val notice = SlayerBossLogic.notice(update)
        when (notice.style) {
            NoticeStyle.BANNER -> PopupManager.banner(notice.title, notice.subtitle,
                accentColor = ARGB.opaque(bossColor.value), sound = SoundEvents.EXPERIENCE_ORB_PICKUP, tag = notice.tag)
            NoticeStyle.TOAST -> PopupManager.toast(notice.title, notice.subtitle, accentColor = SLAIN_COLOR, tag = notice.tag)
        }
    }

    override fun mobsScanned(scan: SlayerFight.MobScan) {
        if (!highlightMiniboss() && !highlightBigBoys() && !minibossAlert()) return
        val questFamily = SlayerFight.questFamily
        for ((tag, nametag) in scan.mobs) {
            if (!SlayerBossLogic.minibossShown(nametag.mob, questFamily, questMinibossesOnly.value)) continue
            val isBigBoy = nametag.mob.bigBoy
            val shouldHighlight = if (isBigBoy) highlightBigBoys() else highlightMiniboss()
            if (shouldHighlight) {
                val body = SlayerFight.findBody(tag.stand, nametag, scan.nearby)
                scan.highlights.putIfAbsent(body ?: tag.stand, if (isBigBoy) bigBoyHighlight else minibossHighlight)
            }
            if (minibossAlert() && seenMinibosses.add(tag.stand.uuid)) {
                val accent = ARGB.opaque(if (isBigBoy) bigBoyColor.value else minibossColor.value)
                PopupManager.toast("Slayer miniboss", nametag.mob.name, accentColor = accent)
            }
        }
    }

    override fun bossFound(scan: SlayerFight.BossScan) {
        if (highlightBoss()) scan.highlights[scan.boss.entity] = bossHighlight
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
        disconnected()
    }

    override fun chat(plain: String) = rngMeter.chat(plain)

    fun tick(client: Minecraft) = rngMeter.tick(client)

    fun disconnected() = rngMeter.forgetKills()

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
            val quest = SlayerFight.quest ?: return@buildList
            SlayerFight.lastKillMs?.let { add(HudText.line("Last kill", formatSecondsTenths(it))) }
            addAll(levels.hudLines(quest.title))
            addAll(rngMeter.hudLines(quest.mob.family))
        }
    }

    fun previewLines(): List<HudLine> = listOf(
        bossLine("Voidgloom Seraph IV"),
        shieldLine(30),
        elapsedLine("00:17"),
        InfernoSlayer.attunementHudLine(Attunement.AURIC, InfernoSlayer.DaggerHint.HELD),
        HudText.line("Last kill", "14.2s"),
    ) + SlayerLevels.lines(PREVIEW_LEVEL, PREVIEW_THRESHOLDS, tier = 4, xpBuff = false) + rngMeter.lines(PREVIEW_METER)

    private fun bossLine(title: String): HudLine = HudText.line("Boss", title, SlayerQuestLogic.tierColor(title) ?: HudText.AQUA)

    private fun shieldLine(hits: Int): HudLine = HudText.line("Hits shield", hits.toString(), HudText.WARN)

    private fun elapsedLine(elapsed: String): HudLine = HudText.line("Elapsed", elapsed, HudText.AQUA)

    private companion object {
        const val SLAIN_COLOR = 0xFFFFD166.toInt()
        const val HEALTH_COLOR = HudText.RED
        val PREVIEW_LEVEL = SlayerQuestLogic.LevelProgress(Family.VOIDGLOOM, 7, 120_000)
        val PREVIEW_THRESHOLDS = listOf<Long>(10, 30, 250, 1_500, 5_000, 20_000, 100_000, 400_000, 1_000_000)
        val PREVIEW_METER = SlayerRngMeterLogic.Meter(
            storedXp = 12_500, xpPerBoss = 550, goal = SlayerRngMeterLogic.Goal("Judgement Core", "JUDGEMENT_CORE", 666_666),
        )
    }
}
