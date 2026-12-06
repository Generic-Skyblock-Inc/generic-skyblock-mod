package dev.gsm.features.fishing

import dev.gsm.GsmMod
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.general.SackParser
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudText
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.stripFormatting
import net.minecraft.client.Minecraft
import net.minecraft.core.component.DataComponents
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.monster.Enemy
import net.minecraft.world.entity.projectile.FishingHook
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3

@GsmFeature
internal object FishingExtras : Feature(
    "fishing_extras", "Fishing Extras", "bobber fix, bobbin time, frozen blaze, ink, lotus and shuriken", Category.FISHING,
) {
    private val fixBobber = toggle("fix_bobber", "Fix Lava Bobber", true)
        .describedAs("stops the fishing bobber from sinking in lava")
    private val bobbinHud = hud("bobbin_hud", "Bobbin' Time HUD", HudBounds(x = 8f, y = 266f), listOf("Bobbin' Time: 3/5 (+2.4%)"))
    private val frozenBlazeHud = hud("frozen_blaze_hud", "Frozen Blaze HUD", HudBounds(x = 8f, y = 284f), listOf("Frozen Blaze: 4 mobs"))
    private val inkHud = hud("ink_hud", "Ink and Rain HUD", HudBounds(x = 8f, y = 302f), listOf("Ink Sacs: 64", "Rain: active"))
    private val lotusHud = hud("lotus_hud", "Lotus Atoll HUD", HudBounds(x = 8f, y = 326f), listOf("Lily Pads: 42", "Frogcoins: 120"))
    private val shurikenHighlight = toggle("shuriken_highlight", "Highlight Shuriken Mobs", true)
        .describedAs("highlights visible sea creatures marked with a shuriken")
    private val shurikenColor = color("shuriken_color", "Shuriken Color", 0xFF55FF55.toInt(), visibleWhen = { shurikenHighlight.value })

    private var nearbyBobbers = 0
    private var bobbinTotalLevel = 0
    private var nearbyBlazeMobs = 0
    private var wearingFrozenBlaze = false
    private var raining = false
    private var sessionInk = 0
    private var sessionSquids = 0
    private var sessionLilyPads = 0
    private var sessionFrogcoins = 0
    private var shurikenTargets = emptyList<AABB>()
    private var ticks = 0

    @JvmStatic
    fun fixBobberEnabled(): Boolean = enabled && fixBobber.value && GsmMod.skyBlock.inSkyBlock

    init {
        FishingSessionState.ensureSubscribed()
        action("reset_session", "Reset Session Counters", ::resetCounters)
        listen<ClientTickEvent>(GsmMod.events) { tick(it.client) }
        listen<FishingCatch>(GsmMod.events) { catch ->
            if (catch.creature.equals("Squid", ignoreCase = true) || catch.creature.equals("Night Squid", ignoreCase = true)) {
                sessionSquids += catch.quantity
            }
        }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar) return@listen
            val plain = stripFormatting(event.plain)
            if (SackParser.isSackMessage(plain)) {
                val changes = SackParser.chatChanges(event.formatted)
                if (changes.isNotEmpty()) {
                    sessionInk += FishingExtrasLogic.inkGainFromSack(changes)
                    sessionLilyPads += FishingExtrasLogic.lilyPadGainFromSack(changes)
                    sessionFrogcoins += FishingExtrasLogic.frogcoinGainFromSack(changes)
                    return@listen
                }
            }
            FishingExtrasLogic.parseInkGain(plain)?.let { sessionInk += it }
            FishingExtrasLogic.parseLilyPadGain(plain)?.let { sessionLilyPads += it }
            FishingExtrasLogic.parseFrogcoinGain(plain)?.let { sessionFrogcoins += it }
        }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> {
            nearbyBobbers = 0
            nearbyBlazeMobs = 0
            shurikenTargets = emptyList()
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> { resetCounters() }
        HudManager.registerLineHud(this, bobbinHud, preview = { listOf(HudText.line("Bobbin' Time", "3/5 (+2.4%)", HudText.AQUA)) }, lines = ::bobbinLines)
        HudManager.registerLineHud(this, frozenBlazeHud, preview = { listOf(HudText.line("Frozen Blaze", "4 mobs", HudText.WARN)) }, lines = ::frozenBlazeLines)
        HudManager.registerLineHud(this, inkHud, preview = { listOf(HudText.line("Ink Sacs", "64", HudText.VALUE), HudText.line("Rain", "active", HudText.GOOD)) }, lines = ::inkLines)
        HudManager.registerLineHud(this, lotusHud, islands = setOf(SkyBlockIsland.LOTUS_ATOLL), preview = { listOf(HudText.line("Lily Pads", "42", HudText.GOOD), HudText.line("Frogcoins", "120", HudText.COINS)) }, lines = ::lotusLines)
    }

    override fun onDisable() = resetCounters()

    private fun tick(client: Minecraft) {
        if (++ticks % SCAN_TICKS != 0) return
        val level = client.level ?: return
        val player = client.player ?: return
        val pos = player.position()
        raining = level.isRaining || level.isThundering

        nearbyBobbers = if (FishingSessionState.isFishing()) {
            level.getEntitiesOfClass(FishingHook::class.java, AABB.ofSize(pos, BOBBIN_RANGE * 2.0, BOBBIN_RANGE * 2.0, BOBBIN_RANGE * 2.0)) {
                it.isAlive && it.position().distanceToSqr(pos) <= BOBBIN_RANGE * BOBBIN_RANGE
            }.size
        } else 0

        val armorIds = ARMOR_SLOTS.mapNotNull { SkyBlockItemUtil.metadata(player.getItemBySlot(it)).id }
        bobbinTotalLevel = ARMOR_SLOTS.sumOf { slot ->
            player.getItemBySlot(slot).get(DataComponents.CUSTOM_DATA)?.copyTag()
                ?.getCompound("enchantments")?.orElse(null)
                ?.getInt("bobbin_time")?.orElse(0) ?: 0
        }
        wearingFrozenBlaze = armorIds.count { it.startsWith("FROZEN_BLAZE_") } >= 3
        nearbyBlazeMobs = if (wearingFrozenBlaze) {
            level.getEntitiesOfClass(Mob::class.java, AABB.ofSize(pos, BLAZE_RANGE * 2.0, BLAZE_RANGE * 2.0, BLAZE_RANGE * 2.0)) {
                it.isAlive && it is Enemy && it.position().distanceToSqr(pos) <= BLAZE_RANGE * BLAZE_RANGE
            }.size
        } else 0

        shurikenTargets = if (shurikenHighlight.value) {
            level.getEntitiesOfClass(ArmorStand::class.java, AABB.ofSize(pos, SHURIKEN_RANGE * 2.0, SHURIKEN_RANGE * 2.0, SHURIKEN_RANGE * 2.0)) { stand ->
                stand.isAlive && stand.hasCustomName() && FishingExtrasLogic.isShurikenTag(stand.customName?.string.orEmpty()) && player.hasLineOfSight(stand)
            }.map { stand ->
                val center = stand.position()
                AABB(center.x - 0.6, center.y - 2.0, center.z - 0.6, center.x + 0.6, center.y, center.z + 0.6)
            }
        } else emptyList()
    }

    private fun render(event: WorldRenderEvent) {
        if (!shurikenHighlight.value || shurikenTargets.isEmpty()) return
        val color = shurikenColor.value
        WorldRenderUtil.drawGizmos(event.context) {
            for (box in shurikenTargets) {
                WorldRenderUtil.emitBox(this, box, color, lineWidth = 2.5f)
            }
        }
    }

    private fun bobbinLines(): List<HudLine> {
        if (!GsmMod.skyBlock.inSkyBlock || !FishingSessionState.isFishing() || bobbinTotalLevel <= 0) return emptyList()
        val capped = FishingExtrasLogic.cappedBobbers(nearbyBobbers)
        val pct = FishingExtrasLogic.bobbinBonusPercent(nearbyBobbers, bobbinTotalLevel)
        return listOf(HudText.line("Bobbin' Time", "$capped/5 (+${"%.1f".format(pct)}%)", if (capped > 0) HudText.AQUA else HudText.MUTED))
    }

    private fun frozenBlazeLines(): List<HudLine> {
        if (!GsmMod.skyBlock.inSkyBlock || !wearingFrozenBlaze) return emptyList()
        return listOf(HudText.line("Frozen Blaze", "$nearbyBlazeMobs mobs", if (nearbyBlazeMobs > 0) HudText.WARN else HudText.MUTED))
    }

    private fun inkLines(): List<HudLine> {
        if (!GsmMod.skyBlock.inSkyBlock) return emptyList()
        if (!FishingSessionState.isFishing() && sessionInk == 0 && sessionSquids == 0) return emptyList()
        return buildList {
            add(HudText.line("Ink Sacs", "$sessionInk", HudText.VALUE))
            if (sessionSquids > 0) add(HudText.line("Squids", "$sessionSquids", HudText.AQUA))
            add(HudText.line("Rain", if (raining) "active" else "none", if (raining) HudText.GOOD else HudText.MUTED))
        }
    }

    private fun lotusLines(): List<HudLine> {
        if (GsmMod.skyBlock.island != SkyBlockIsland.LOTUS_ATOLL) return emptyList()
        if (!FishingSessionState.isFishing() && sessionLilyPads == 0 && sessionFrogcoins == 0) return emptyList()
        return listOf(
            HudText.line("Lily Pads", "$sessionLilyPads", HudText.GOOD),
            HudText.line("Frogcoins", "$sessionFrogcoins", HudText.COINS),
        )
    }

    private fun resetCounters() {
        nearbyBobbers = 0
        bobbinTotalLevel = 0
        nearbyBlazeMobs = 0
        wearingFrozenBlaze = false
        sessionInk = 0
        sessionSquids = 0
        sessionLilyPads = 0
        sessionFrogcoins = 0
        shurikenTargets = emptyList()
    }

    private const val SCAN_TICKS = 5
    private const val BOBBIN_RANGE = 30.0
    private const val BLAZE_RANGE = 5.0
    private const val SHURIKEN_RANGE = 48.0
    private val ARMOR_SLOTS = listOf(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)
}

internal object FishingExtrasLogic {
    private val inkGain = Regex("""\+(\d[\d,]*)\s+(?:Enchanted\s+)?Ink Sacs?""", RegexOption.IGNORE_CASE)
    private val lilyPadGain = Regex("""\+(\d[\d,]*)\s+(?:Enchanted\s+)?Lily Pads?""", RegexOption.IGNORE_CASE)
    private val frogcoinGain = Regex("""\+(\d[\d,]*)\s+Frogcoins?""", RegexOption.IGNORE_CASE)

    fun cappedBobbers(count: Int): Int = count.coerceIn(0, 5)

    fun bobbinBonusPercent(count: Int, level: Int = 5): Double = cappedBobbers(count) * (level * 0.16)

    fun isShurikenTag(name: String): Boolean = name.contains('\u0D60')

    fun parseInkGain(plain: String): Int? = inkGain.find(plain)?.groupValues?.get(1)?.let(SkyBlockNumbers::parseGroupedInt)

    fun parseLilyPadGain(plain: String): Int? = lilyPadGain.find(plain)?.groupValues?.get(1)?.let(SkyBlockNumbers::parseGroupedInt)

    fun parseFrogcoinGain(plain: String): Int? = frogcoinGain.find(plain)?.groupValues?.get(1)?.let(SkyBlockNumbers::parseGroupedInt)

    fun inkGainFromSack(changes: List<SackParser.Change>): Int = changes.sumOf { change ->
        if (change.delta <= 0L) 0 else when (change.name.lowercase()) {
            "ink sac", "ink sacs" -> change.delta.toInt()
            "enchanted ink sac", "enchanted ink sacs" -> (change.delta * 80L).toInt()
            else -> 0
        }
    }

    fun lilyPadGainFromSack(changes: List<SackParser.Change>): Int = changes.sumOf { change ->
        if (change.delta <= 0L) 0 else when (change.name.lowercase()) {
            "lily pad", "lily pads" -> change.delta.toInt()
            "enchanted lily pad", "enchanted lily pads" -> (change.delta * 160L).toInt()
            else -> 0
        }
    }

    fun frogcoinGainFromSack(changes: List<SackParser.Change>): Int = changes.sumOf { change ->
        if (change.delta <= 0L) 0 else if (change.name.equals("Frogcoin", ignoreCase = true) || change.name.equals("Frogcoins", ignoreCase = true)) {
            change.delta.toInt()
        } else 0
    }
}
