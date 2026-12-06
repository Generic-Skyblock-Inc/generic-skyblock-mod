package dev.gsm.features.slayers

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.slayers.SlayerBossLogic.Attunement
import dev.gsm.features.slayers.SlayerBossLogic.Demon
import dev.gsm.features.slayers.SlayerBossLogic.DemonTag
import dev.gsm.features.slayers.SlayerBossLogic.Family
import dev.gsm.features.slayers.SlayerBossLogic.FirePillar
import dev.gsm.features.slayers.SlayerBossLogic.MECHANIC_RANGE
import dev.gsm.features.slayers.SlayerFight.Highlight
import dev.gsm.features.slayers.SlayerFight.Shape
import dev.gsm.features.slayers.SlayerFight.Tag
import dev.gsm.features.slayers.SlayerHelpersLogic.Shield
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.formatCoins
import dev.gsm.util.formatDuration
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.monster.Blaze
import net.minecraft.world.entity.monster.skeleton.WitherSkeleton
import net.minecraft.world.entity.monster.zombie.ZombifiedPiglin
import net.minecraft.world.phys.Vec3
import java.util.Locale

@GsmFeature
internal object InfernoSlayer : SlayerFightFeature(
    "inferno_slayer", "Inferno", "attunements, fire pits and demons", defaultEnabled = true,
    islands = setOf(SkyBlockIsland.CRIMSON_ISLE),
) {
    private const val PILLAR_COLOR = 0xFFFF4545.toInt()
    private const val AURIC_COLOR = 0xFFFFD166.toInt()
    private const val ASHEN_COLOR = 0xFFA2A2AA.toInt()
    private const val SPIRIT_COLOR = 0xFFF7F5FF.toInt()
    private const val CRYSTAL_COLOR = 0xFF58E4FF.toInt()
    private const val HEALTH_COLOR = HudText.RED

    private val attunementsAndPillars = toggle("blaze_helpers", "Attunements and Fire Pillars", true)
    private val firePitsWarning = toggle("fire_pits_warning", "Fire Pits Warning", true)
    private val demonHud = toggle("demon_hud", "Demon HP and Timer", true)
    private val daggerHint = toggle("dagger_hint", "Dagger to Use", true)
    private val attunementHighlights = toggle("attunement_highlights", "Attunement Highlights")
        .describedAs("colours the boss and demons by dagger attunement")

    private val pillarHighlight = Highlight(Shape.PILLAR) { PILLAR_COLOR.takeIf { enabled && attunementsAndPillars.value } }
    private val shieldHighlights = Shield.entries.associateWith { shield ->
        Highlight(Shape.NAMETAG) { shield.color.takeIf { enabled && attunementHighlights.value } }
    }

    private var lastAttunement: Attunement? = null
    private var lastPillar: FirePillar? = null
    private var demons = emptyMap<Demon, DemonTag>()
    private var demonsSinceMs: Long? = null
    private var currentAttunement: Attunement? = null
    private val firePits = SlayerBossLogic.FirePits()

    override val scansWithoutBoss: Boolean get() = attunementHighlights.value

    init {
        listen<ChatMessageEvent>(GsmMod.events, handler = ::onChat)
    }

    private fun onChat(event: ChatMessageEvent) {
        if (event.actionbar || !GsmMod.skyBlock.inSkyBlock || SlayerFight.spawnedAtMs == null) return
        if (SlayerFight.lastQuestFamily == Family.INFERNO && attunementsAndPillars.value && event.plain.startsWith("Strike using the ")) {
            SlayerBossLogic.attunement(event.plain)?.let(::announceAttunement)
        }
    }

    override fun mobsScanned(scan: SlayerFight.MobScan) {
        if (!attunementHighlights.value) return
        applyShieldHighlights(scan.nearby, scan.tags, scan.highlights)
    }

    override fun mechanicsScanned(scan: SlayerFight.BossScan) {
        if (scan.family != Family.INFERNO) return
        if (attunementHighlights.value) applyShieldHighlights(scan.nearby, scan.tags, scan.highlights)
        val origin = scan.origin
        scanDemons(origin, scan.tags, scan.now)
        if (firePits.update(SlayerFight.quest?.tier?.let(SkyBlockNumbers::parseRomanNumeral), scan.boss.nametag.health) &&
            firePitsWarning.value
        ) {
            PopupManager.banner("fire pits", "get off the ground", accentColor = PILLAR_COLOR, durationMs = 2_000,
                sound = SoundEvents.EXPERIENCE_ORB_PICKUP, tag = "slayer_fire_pits")
        }
        if (!attunementsAndPillars.value) {
            currentAttunement = null
            return
        }
        val attunementOrigin = scan.boss.tag.stand.position()
        val attunementRange = 2.5
        val attunement = scan.boss.nametag.attunement ?: scan.tags.asSequence().mapNotNull { tag ->
            val distance = tag.stand.distanceToSqr(attunementOrigin)
            if (distance > attunementRange * attunementRange) return@mapNotNull null
            tag.classification.attunement?.let { it to distance }
        }.minByOrNull { it.second }?.first
        currentAttunement = attunement
        attunement?.let(::announceAttunement)
        val pillars = scan.tags.mapNotNull { tag ->
            val pillar = tag.classification.firePillar ?: return@mapNotNull null
            if (tag.stand.distanceToSqr(origin) > MECHANIC_RANGE * MECHANIC_RANGE) return@mapNotNull null
            tag.stand to pillar
        }
        for ((stand, _) in pillars) scan.highlights[stand] = pillarHighlight
        val pillar = pillars.minByOrNull { (stand, _) -> stand.distanceToSqr(origin) }?.second
        if (pillar != null && pillar != lastPillar) {
            PopupManager.banner("Fire Pillar", "${pillar.seconds}s, ${pillar.hits} hits", accentColor = PILLAR_COLOR,
                durationMs = 1_200, tag = "slayer_fire_pillar")
        }
        lastPillar = pillar
    }

    override fun bossLost() {
        demons = emptyMap()
        demonsSinceMs = null
        currentAttunement = null
    }

    override fun fightCleared() {
        lastAttunement = null
        lastPillar = null
        demons = emptyMap()
        demonsSinceMs = null
        currentAttunement = null
        firePits.reset()
    }

    override fun bossHudLines(): List<HudLine> = buildList {
        currentAttunement?.let(::attunementLine)?.let(::add)
        demonLines()?.let(::addAll)
    }

    private fun scanDemons(origin: Vec3, tags: List<Tag>, now: Long) {
        demons = if (!demonHud.value) emptyMap() else tags.asSequence()
            .filter { it.stand.distanceToSqr(origin) <= MECHANIC_RANGE * MECHANIC_RANGE }
            .mapNotNull { it.classification.demon }
            .associateBy { it.demon }
        demonsSinceMs = if (demons.isEmpty()) null else demonsSinceMs ?: now
    }

    private fun announceAttunement(attunement: Attunement) {
        if (attunement == lastAttunement) return
        lastAttunement = attunement
        PopupManager.banner(attunement.name, "Inferno Demonlord attunement", accentColor = attunementColor(attunement),
            tag = "slayer_attunement")
    }

    private fun attunementColor(attunement: Attunement): Int = when (attunement) {
        Attunement.ASHEN -> ASHEN_COLOR
        Attunement.AURIC -> AURIC_COLOR
        Attunement.SPIRIT -> SPIRIT_COLOR
        Attunement.CRYSTAL -> CRYSTAL_COLOR
    }

    private fun attunementLine(attunement: Attunement): HudLine {
        if (!daggerHint.value) return attunementHudLine(attunement, null)
        val held = Minecraft.getInstance().player?.mainHandItem?.hoverName?.string?.let(SlayerBossLogic::heldDagger)
            ?: return attunementHudLine(attunement, null)
        return attunementHudLine(attunement, if (held == SlayerBossLogic.dagger(attunement)) DaggerHint.HELD else DaggerHint.WRONG)
    }

    enum class DaggerHint(val mark: String, val color: Int) { HELD(" ✔", HudText.GOOD), WRONG(" ✘", HudText.BAD) }

    fun attunementHudLine(attunement: Attunement, hint: DaggerHint?): HudLine = HudLine(buildList {
        add(HudSpan("attunement: ", HudText.LABEL))
        add(HudSpan(attunement.name.lowercase(Locale.ROOT), attunementColor(attunement)))
        add(HudSpan(", ${SlayerBossLogic.dagger(attunement).label}", HudText.VALUE))
        hint?.let { add(HudSpan(it.mark, it.color)) }
    })

    private fun demonLines(): List<HudLine>? {
        val since = demonsSinceMs ?: return null
        return buildList {
            add(HudText.line("demons", formatDuration(nowMs() - since)))
            for (demon in Demon.entries) {
                val tag = demons[demon] ?: continue
                add(HudLine(buildList {
                    add(HudSpan("${demon.label}:", HudText.LABEL))
                    tag.health?.let { add(HudSpan(" ${formatCoins(it.current.toDouble())} ❤", HEALTH_COLOR)) }
                }))
            }
        }
    }

    private fun applyShieldHighlights(
        entities: List<LivingEntity>, tags: List<Tag>, highlights: MutableMap<LivingEntity, Highlight>,
    ) {
        val tagged = tags.mapNotNull { tag -> SlayerHelpersLogic.shield(tag.name.string)?.let { tag.stand to it } }
        if (tagged.isEmpty()) return
        for (mob in entities) {
            if (mob !is Blaze && mob !is WitherSkeleton && mob !is ZombifiedPiglin) continue
            val box = mob.boundingBox.inflate(SlayerHelpersLogic.ATTUNEMENT_TAG_RANGE)
            val shield = tagged.asSequence()
                .filter { (stand, _) -> box.contains(stand.position()) }
                .minByOrNull { (stand, _) -> stand.distanceToSqr(mob) }
                ?.second ?: continue
            highlights[mob] = shieldHighlights.getValue(shield)
        }
    }
}
