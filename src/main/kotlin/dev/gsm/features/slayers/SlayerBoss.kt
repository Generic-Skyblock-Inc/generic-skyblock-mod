package dev.gsm.features.slayers

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.feature.GsmFeature
import dev.gsm.features.slayers.SlayerBossLogic.Attunement
import dev.gsm.features.slayers.SlayerBossLogic.Family
import dev.gsm.features.slayers.SlayerBossLogic.FightUpdate
import dev.gsm.features.slayers.SlayerBossLogic.RngMeter
import dev.gsm.features.slayers.SlayerFight.Highlight
import dev.gsm.features.slayers.SlayerFight.Shape
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.formatCoins
import dev.gsm.util.formatDuration
import dev.gsm.util.nowMs
import net.minecraft.sounds.SoundEvents
import net.minecraft.util.ARGB
import java.util.Locale
import java.util.UUID

@GsmFeature
internal object SlayerBoss : SlayerFightFeature(
    "slayer_boss_fight", "Slayer Boss", "boss hud, alerts and highlights", defaultEnabled = true,
) {
    private const val MINIBOSS_COLOR = 0xFFFF933E.toInt()
    private const val BIG_BOY_COLOR = 0xFFFF3E7F.toInt()
    private const val SLAIN_COLOR = 0xFFFFD166.toInt()
    private const val RNG_METER_COLOR = 0xFFFF55FF.toInt()
    private const val HEALTH_COLOR = HudText.RED

    private val bossHud = group("HUD") {
        hud("boss_hud", "Slayer Boss", HudBounds(x = -8f, y = 56f, anchor = HudAnchor.TOP_RIGHT),
            listOf("Boss: Voidgloom Seraph IV", "Hits shield: 30", "Elapsed: 00:17", "attunement: auric, firedust ✔",
                "Last kill: 14.2s", "RNG Meter: 12,500 Stored XP"))
    }
    private val spawnAndKillPopups = group("Alerts") { toggle("spawn_and_kill_popups", "Spawn and Kill Popups", true) }
    private val minibossAlert = group("Alerts") { toggle("miniboss_alert", "Miniboss Alert", true) }
    private val highlightBoss = group("World Highlights") { toggle("highlight_boss", "Boss Highlight", true) }
    private val bossColor = group("World Highlights") { color("boss_color", "Boss Color", 0xFFFF5252.toInt()) }
    private val highlightMiniboss = group("World Highlights") { toggle("highlight_miniboss", "Miniboss Highlight", true) }
    private val minibossColor = group("World Highlights") { color("miniboss_color", "Miniboss Color", MINIBOSS_COLOR) }
    private val highlightBigBoys = group("World Highlights") { toggle("highlight_big_boys", "Big Boy Highlight", true) }
    private val bigBoyColor = group("World Highlights") { color("big_boy_color", "Big Boy Color", BIG_BOY_COLOR) }
    private val questMinibossesOnly = group("World Highlights") { toggle("quest_minibosses_only", "Only Minibosses of Your Quest") }

    private val bossHighlight = Highlight(Shape.NAMETAG) { bossColor.value.takeIf { enabled && highlightBoss.value } }
    private val minibossHighlight = Highlight(Shape.NAMETAG) { minibossColor.value.takeIf { enabled && highlightMiniboss.value } }
    private val bigBoyHighlight = Highlight(Shape.NAMETAG) { bigBoyColor.value.takeIf { enabled && highlightBigBoys.value } }

    private var hitsShield: Int? = null
    private val rngMeters = mutableMapOf<Family?, RngMeter>()
    private val seenMinibosses = mutableSetOf<UUID>()

    override val scansWithoutBoss: Boolean get() = highlightMiniboss.value || highlightBigBoys.value || minibossAlert.value

    init {
        listen<ChatMessageEvent>(GsmMod.events, handler = ::trackRngMeter)
        GsmMod.events.subscribe<ServerDisconnectEvent> { clearRngMeters() }
        HudManager.registerLineHud(this, bossHud, preview = ::previewLines, lines = ::hudLines)
    }

    override fun fightUpdated(update: FightUpdate) {
        if (!spawnAndKillPopups.value) return
        when (update) {
            is FightUpdate.Spawned -> PopupManager.banner("Slayer Spawned", update.name,
                accentColor = ARGB.opaque(bossColor.value), sound = SoundEvents.EXPERIENCE_ORB_PICKUP, tag = "slayer_spawn")
            is FightUpdate.Slain -> PopupManager.toast("Boss Slain", "TTK: ${SlayerQuestLogic.seconds(update.ttkMs)}",
                accentColor = SLAIN_COLOR, tag = "slayer_slain")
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

    private fun trackRngMeter(event: ChatMessageEvent) {
        if (event.actionbar || !GsmMod.skyBlock.inSkyBlock) return
        val meter = SlayerBossLogic.rngMeter(event.plain) ?: return
        val key = meter.family ?: SlayerFight.lastQuestFamily
        val previous = rngMeters[key]
        val xp = meter.storedXp ?: previous?.storedXp
        val percent = meter.percent ?: previous?.percent?.takeIf { xp == previous.storedXp }
        rngMeters[key] = RngMeter(key, xp, percent)
    }

    private fun clearRngMeters() {
        rngMeters.clear()
    }

    private fun hudLines(): List<HudLine> {
        if (!GsmMod.skyBlock.inSkyBlock) return emptyList()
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
            SlayerFight.lastKillMs?.let { add(HudText.line("Last kill", SlayerQuestLogic.seconds(it))) }
            rngMeters[family]?.let { meter ->
                val xp = meter.storedXp?.let(::storedXp)
                val percent = meter.percent?.let { "${it.toBigDecimal().stripTrailingZeros().toPlainString()}%" }
                val progress = if (xp != null && percent != null) "$xp ($percent)" else xp ?: percent
                if (progress != null) add(rngMeterLine(progress))
            }
        }
    }

    private fun previewLines(): List<HudLine> = listOf(
        bossLine("Voidgloom Seraph IV"),
        shieldLine(30),
        elapsedLine("00:17"),
        InfernoSlayer.attunementHudLine(Attunement.AURIC, InfernoSlayer.DaggerHint.HELD),
        HudText.line("Last kill", "14.2s"),
        rngMeterLine(storedXp(12_500)),
    )

    private fun storedXp(xp: Long): String = String.format(Locale.ROOT, "%,d Stored XP", xp)

    private fun bossLine(title: String): HudLine = HudText.line("Boss", title, SlayerQuestLogic.tierColor(title) ?: HudText.AQUA)

    private fun shieldLine(hits: Int): HudLine = HudText.line("Hits shield", hits.toString(), HudText.WARN)

    private fun elapsedLine(elapsed: String): HudLine = HudText.line("Elapsed", elapsed, HudText.AQUA)

    private fun rngMeterLine(progress: String): HudLine = HudText.line("RNG Meter", progress, RNG_METER_COLOR)
}
