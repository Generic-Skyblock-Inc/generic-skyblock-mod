package dev.gsm.features.hud

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.BlockInteractEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ItemUseEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.repo.SkullTextures
import dev.gsm.core.repo.SkyHanniRepo
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.fishing.FishingHelpersLogic
import dev.gsm.ui.hud.HudContent
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ShortTimeUnit
import dev.gsm.util.formatShortDuration
import dev.gsm.util.nowMs
import dev.gsm.util.stripFormatting
import net.minecraft.client.player.LocalPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.player.Player
import net.minecraft.world.phys.AABB
import java.util.Locale

@GsmFeature
internal object Deployables : Feature("deployables", "Deployable HUD", "power orb, flare, lantern, umberella, totem and black hole timers", Category.HUD) {
    private val showHud = toggle("show_hud", "Deployables HUD", true)
    private val showBuffs = toggle("show_buffs", "Show Buffs", false, visibleWhen = { showHud.value })
    private val expiryAlert = toggle("expiry_alert", "Expiry Alert", true)
        .describedAs("alerts when an active deployable has 10 seconds left or expires")
    private val orbWarning = toggle("orb_warning", "Duplicate Orb Warning")
        .describedAs("warns when another power orb already covers you")
    private val minSeconds = slider("min_seconds", "Warn Above Seconds", 10.0, 0.0..60.0, visibleWhen = { orbWarning.value })
        .describedAs("warns while the active orb has this much time left")
    private val display = hud("hud", "Deployables", HudBounds(x = -8f, y = 84f, anchor = HudAnchor.TOP_RIGHT), toggle = showHud)
    private val known = mutableMapOf<Int, DeployableKind>()
    private val warnedGroups = mutableSetOf<DeployableGroup>()
    private var nearby = emptyList<DeployableSighting>()
    private var active = emptyList<DeployableSighting>()
    private var lastOrbWarningAt: Long? = null
    private var ticks = 0

    private data class Label(val stand: ArmorStand, val name: String)

    init {
        listen<ClientTickEvent>(GsmMod.events) { event ->
            if (++ticks % SCAN_TICKS != 0) return@listen
            val player = event.client.player
            if (player == null || !GsmMod.skyBlock.inSkyBlock) clear() else scan(player)
        }
        listen<BlockInteractEvent>(GsmMod.events) { event -> warnAboutOrb(event.player, event.hand) }
        listen<ItemUseEvent>(GsmMod.events) { event -> warnAboutOrb(event.player, event.hand) }
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        HudManager.registerCustomHud(this, display) { preview ->
            val shown = if (preview) PREVIEW else active
            if (shown.isEmpty()) null else HudContent(shown.flatMap(::lines))
        }
    }

    override fun onDisable() = clear()

    private fun clear() {
        known.clear()
        warnedGroups.clear()
        nearby = emptyList()
        active = emptyList()
    }

    private fun warnAboutOrb(player: Player, hand: InteractionHand) {
        if (!orbWarning.value || !GsmMod.skyBlock.inSkyBlock || player.isShiftKeyDown) return
        val held = DeployablesLogic.orbForItem(SkyBlockItemUtil.metadata(player.getItemInHand(hand)).id) ?: return
        val covering = DeployablesLogic.coveringOrb(held, nearby, minSeconds.value.toInt()) ?: return
        val now = nowMs()
        if (lastOrbWarningAt?.let { now - it < ORB_WARNING_INTERVAL_MS } == true) return
        lastOrbWarningAt = now
        ClientFeedback.sendActionbar("${covering.kind.label.lowercase()} active for ${covering.secondsLeft}s")
        ClientFeedback.playSound(SoundEvents.NOTE_BLOCK_BASS.value(), volume = 0.35f, pitch = 0.9f)
    }

    private fun scan(player: LocalPlayer) {
        val level = player.level()
        val island = GsmMod.skyBlock.island
        val scanSize = if (island == SkyBlockIsland.MINESHAFT) SHAFT_SCAN_SIZE else SCAN_SIZE
        val stands = level.getEntitiesOfClass(ArmorStand::class.java,
            AABB.ofSize(player.position(), scanSize, scanSize, scanSize)) { it.isAlive }
        known.keys.retainAll(stands.mapTo(HashSet()) { it.id })
        val labels = stands.mapNotNull { stand -> stand.customName?.string?.let { Label(stand, stripFormatting(it)) } }
        val skulls = SkyHanniRepo.skulls.value
        val playerName = player.gameProfile.name()
        val sightings = stands.mapNotNull { stand ->
            val name = stand.customName?.string?.let(::stripFormatting)
            val kind = known[stand.id] ?: identify(stand, name, labels, skulls, playerName)
                ?.also { known[stand.id] = it }
                ?: return@mapNotNull null
            val seconds = remainingSeconds(kind, stand, name, labels) ?: return@mapNotNull null
            DeployableSighting(kind, seconds, stand.position().distanceTo(player.position()))
        }
        nearby = sightings
        val previous = active
        val next = DeployablesLogic.active(sightings, island)
        if (expiryAlert.value) {
            val nextGroups = next.associateBy { it.kind.group }
            for (sighting in next) {
                val group = sighting.kind.group
                if (sighting.secondsLeft > 15) {
                    warnedGroups.remove(group)
                } else if (sighting.secondsLeft <= 10 && warnedGroups.add(group)) {
                    PopupManager.toast("${sighting.kind.label} expiring", "${sighting.secondsLeft}s left",
                        accentColor = sighting.kind.color, sound = SoundEvents.NOTE_BLOCK_PLING.value(), tag = "deployable_${group.name}")
                }
            }
            for (prev in previous) {
                if (prev.kind.group !in nextGroups && prev.secondsLeft <= 12) {
                    PopupManager.toast("${prev.kind.label} expired", "",
                        accentColor = prev.kind.color, tag = "deployable_${prev.kind.group.name}")
                    warnedGroups.remove(prev.kind.group)
                }
            }
        }
        active = next
    }

    private fun identify(
        stand: ArmorStand, name: String?, labels: List<Label>, skulls: SkullTextures?, playerName: String,
    ): DeployableKind? {
        if (name == null) return skulls?.let { DeployablesLogic.flareKind(it, SkullTextures.headTextureHash(stand)) }
        if (FishingHelpersLogic.isTotem(name)) {
            val owner = labelsNear(stand, labels).firstNotNullOfOrNull { FishingHelpersLogic.totemOwner(it.name) }
            return DeployableKind.TOTEM_OF_CORRUPTION.takeIf { owner.equals(playerName, ignoreCase = true) }
        }
        val kind = DeployablesLogic.timedName(name)?.kind ?: return null
        if (kind != DeployableKind.BLACK_HOLE) return kind
        return kind.takeIf { labelsNear(stand, labels).any { playerName in it.name } }
    }

    private fun remainingSeconds(kind: DeployableKind, stand: ArmorStand, name: String?, labels: List<Label>): Int? = when (kind.group) {
        DeployableGroup.FLARE -> DeployablesLogic.flareRemainingSeconds(stand.tickCount)
        DeployableGroup.TOTEM -> labelsNear(stand, labels).firstNotNullOfOrNull { FishingHelpersLogic.totemRemainingMillis(it.name) }
            ?.let { (it / 1_000).toInt() }
        else -> name?.let(DeployablesLogic::timedName)?.takeIf { it.kind == kind }?.seconds
    }

    private fun labelsNear(stand: ArmorStand, labels: List<Label>): List<Label> =
        labels.filter { it.stand !== stand && it.stand.distanceTo(stand) <= FishingHelpersLogic.TOTEM_LABEL_RANGE }

    private fun lines(sighting: DeployableSighting): List<HudLine> = buildList {
        val kind = sighting.kind
        add(HudLine(listOf(
            HudSpan("${kind.label.lowercase(Locale.ROOT)}: ", kind.color),
            HudSpan(DeployablesLogic.formatSeconds(sighting.secondsLeft), HudText.AQUA),
        )))
        if (showBuffs.value) add(HudLine(listOf(HudSpan(" ${kind.buffs}", HudText.MUTED))))
    }

    private val PREVIEW = listOf(DeployableSighting(DeployableKind.PLASMAFLUX, 34, 4.0), DeployableSighting(DeployableKind.SOS_FLARE, 152, 12.0))
    private const val ORB_WARNING_INTERVAL_MS = 1_000L
    private const val SCAN_TICKS = 10
    private const val SCAN_SIZE = 90.0
    private const val SHAFT_SCAN_SIZE = 256.0
}

internal enum class DeployableGroup { POWER_ORB, FLARE, LANTERN, UMBERELLA, TOTEM, BLACK_HOLE }

internal enum class DeployableKind(
    val label: String, val group: DeployableGroup, val tier: Int, val range: Double, val color: Int, val buffs: String,
    private val buffsWholeShaft: Boolean = false,
) {
    RADIANT("Radiant", DeployableGroup.POWER_ORB, 1, 18.0, GREEN, "+25 health regen"),
    MANA_FLUX("Mana Flux", DeployableGroup.POWER_ORB, 2, 18.0, BLUE, "+50 health regen, +50% mana regen, +10 strength"),
    OVERFLUX("Overflux", DeployableGroup.POWER_ORB, 3, 18.0, PURPLE, "+100 health regen, +100% mana regen, +25 strength"),
    PLASMAFLUX("Plasmaflux", DeployableGroup.POWER_ORB, 4, 20.0, PINK, "+125 health regen, +125% mana regen, +35 strength"),
    WARNING_FLARE("Warning Flare", DeployableGroup.FLARE, 1, 40.0, GREEN, "+10 vitality, +10 true defense"),
    ALERT_FLARE("Alert Flare", DeployableGroup.FLARE, 2, 40.0, BLUE, "+50% mana regen, +15 vitality, +20 true defense, +10 ferocity"),
    SOS_FLARE("SOS Flare", DeployableGroup.FLARE, 3, 40.0, PURPLE,
        "+125% mana regen, +25 vitality, +30 true defense, +10 ferocity, +5 attack speed"),
    DWARVEN_LANTERN("Dwarven Lantern", DeployableGroup.LANTERN, 1, 30.0, WHITE, "+20 mining speed"),
    MITHRIL_LANTERN("Mithril Lantern", DeployableGroup.LANTERN, 2, 30.0, GREEN, "+40 mining speed, +10 mining fortune"),
    TITANIUM_LANTERN("Titanium Lantern", DeployableGroup.LANTERN, 3, 30.0, BLUE,
        "+60 mining speed, +15 mining fortune, +5 heat resistance"),
    GLACITE_LANTERN("Glacite Lantern", DeployableGroup.LANTERN, 4, 30.0, PURPLE,
        "+80 mining speed, +20 mining fortune, +10 heat resistance, +5 cold resistance", buffsWholeShaft = true),
    UMBERELLA("Umberella", DeployableGroup.UMBERELLA, 1, 30.0, BLUE, "+5 trophy chance, doubled in rain"),
    TOTEM_OF_CORRUPTION("Totem of Corruption", DeployableGroup.TOTEM, 1, 30.0, PURPLE, "sea creatures are corrupted"),
    BLACK_HOLE("Black Hole", DeployableGroup.BLACK_HOLE, 1, 20.0, PURPLE, "pulls low hp mobs in"),
    ;

    fun coversWholeShaft(island: SkyBlockIsland): Boolean = buffsWholeShaft && island == SkyBlockIsland.MINESHAFT

    fun reaches(distance: Double, island: SkyBlockIsland): Boolean = coversWholeShaft(island) || distance <= range
}

private const val WHITE = 0xFFFFFFFF.toInt()
private const val GREEN = 0xFF55FF55.toInt()
private const val BLUE = 0xFF7F8CFF.toInt()
private const val PURPLE = 0xFFC060F0.toInt()
private const val PINK = 0xFFFF55FF.toInt()

internal data class DeployableSighting(val kind: DeployableKind, val secondsLeft: Int, val distance: Double)

internal data class TimedDeployable(val kind: DeployableKind, val seconds: Int)

internal object DeployablesLogic {
    const val FLARE_LIFETIME_SECONDS = 180
    private const val TICKS_PER_SECOND = 20
    private val timedName = Regex("""^(.+?)\s+(\d+)s$""")
    private val timedKinds = listOf(
        DeployableKind.RADIANT, DeployableKind.MANA_FLUX, DeployableKind.OVERFLUX, DeployableKind.PLASMAFLUX,
        DeployableKind.DWARVEN_LANTERN, DeployableKind.MITHRIL_LANTERN, DeployableKind.TITANIUM_LANTERN, DeployableKind.GLACITE_LANTERN,
        DeployableKind.UMBERELLA, DeployableKind.BLACK_HOLE,
    )
    private val flareTextures = listOf(
        "FLARE_WARNING" to DeployableKind.WARNING_FLARE,
        "FLARE_ALERT" to DeployableKind.ALERT_FLARE,
        "FLARE_SOS" to DeployableKind.SOS_FLARE,
    )
    private val orbItems = mapOf(
        "RADIANT_POWER_ORB" to DeployableKind.RADIANT,
        "MANA_FLUX_POWER_ORB" to DeployableKind.MANA_FLUX,
        "OVERFLUX_POWER_ORB" to DeployableKind.OVERFLUX,
        "PLASMAFLUX_POWER_ORB" to DeployableKind.PLASMAFLUX,
    )

    fun orbForItem(id: String?): DeployableKind? = id?.let(orbItems::get)

    fun coveringOrb(held: DeployableKind, nearby: List<DeployableSighting>, minSeconds: Int): DeployableSighting? = nearby
        .filter { it.kind.group == DeployableGroup.POWER_ORB && it.kind.tier >= held.tier }
        .filter { it.secondsLeft >= minSeconds && it.distance <= it.kind.range }
        .maxByOrNull { it.secondsLeft }

    fun timedName(name: String): TimedDeployable? {
        val (label, seconds) = timedName.matchEntire(stripFormatting(name).trim())?.destructured ?: return null
        val kind = timedKinds.firstOrNull { it.label == label } ?: return null
        return seconds.toIntOrNull()?.takeIf { it > 0 }?.let { TimedDeployable(kind, it) }
    }

    fun flareKind(skulls: SkullTextures, textureHash: String?): DeployableKind? =
        flareTextures.firstOrNull { (key, _) -> skulls.matches(key, textureHash) }?.second

    fun flareRemainingSeconds(tickCount: Int): Int? =
        (FLARE_LIFETIME_SECONDS - tickCount / TICKS_PER_SECOND).takeIf { it > 0 }

    fun active(sightings: List<DeployableSighting>, island: SkyBlockIsland): List<DeployableSighting> = sightings
        .filter { it.secondsLeft > 0 && it.kind.reaches(it.distance, island) }
        .groupBy { it.kind.group }
        .values
        .map { group -> group.maxWith(compareBy<DeployableSighting>({ it.kind.tier }, { it.secondsLeft })) }
        .sortedBy { it.kind.group.ordinal }

    fun formatSeconds(seconds: Int): String {
        return formatShortDuration(seconds.coerceAtLeast(0).toLong(), largest = ShortTimeUnit.MINUTES)
    }
}
