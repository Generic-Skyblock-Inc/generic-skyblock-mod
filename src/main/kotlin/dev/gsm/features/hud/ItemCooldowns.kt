package dev.gsm.features.hud

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.HotbarSlotRenderEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.dungeons.BreakerCharges
import dev.gsm.features.dungeons.DungeonItemUse
import dev.gsm.features.dungeons.DungeonUtilityLogic
import dev.gsm.features.dungeons.DungeonUtilityLogic.RagnarockTracker
import dev.gsm.features.dungeons.GyroCooldown
import dev.gsm.features.dungeons.RagnarockCast
import dev.gsm.features.dungeons.TacticalInsertionTeleport
import dev.gsm.ui.hud.HudItems
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.ColorUtil
import dev.gsm.util.ShortTimeUnit
import dev.gsm.util.drawCenteredSlotLabel
import dev.gsm.util.formatSecondsTenths
import dev.gsm.util.formatShortDuration
import dev.gsm.util.nowMs
import dev.gsm.util.parseDurationMillis
import dev.gsm.util.slotScreenX
import dev.gsm.util.slotScreenY
import dev.gsm.util.stripFormatting
import net.fabricmc.fabric.api.event.player.UseItemCallback
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.player.LocalPlayer
import net.minecraft.world.InteractionResult
import net.minecraft.world.inventory.Slot
import net.minecraft.world.item.ItemStack
import java.util.WeakHashMap
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToLong

@GsmFeature
internal object ItemCooldowns : Feature(
    "item_cooldowns", "Item Cooldowns", "cooldowns and timers for your items", Category.HUD, defaultEnabled = true,
) {
    private val slotOverlay = group("Display") { toggle("slot_overlay", "Show on Item Slots", true) }
    private val slotStyle = group("Display") {
        dropdown("slot_style", "Slot Style", SlotCooldownStyle.entries.map { it.label }, SlotCooldownStyle.VANILLA.label) {
            slotOverlay.value
        }
    }
    private val separateHuds = group("Display") {
        toggle("separate_huds", "Separate HUDs").describedAs("give each cooldown its own hud position")
    }
    private val abilityTimers = group("Items") {
        toggle("ability_timers", "Item Ability Timers", true).describedAs("general item ability cooldowns on the hud")
    }
    private val minCooldownSeconds = group("Items") {
        slider("min_cooldown_seconds", "Min Cooldown (s)", 0.0, 0.0..15.0) { abilityTimers.value }
    }
    private val gyroCooldown = group("Items") { toggle("gyro_timer", "Gyrokinetic Wand Cooldown", true) }
    private val ragnarockTimer = group("Items") {
        toggle("ragnarock_timer", "Ragnarock Timer", true).describedAs("cast and strength buff time")
    }
    private val tacticalInsertionTimer = group("Items") {
        toggle("tac_timer", "Tactical Insertion Timer", true).describedAs("time until you teleport back")
    }
    private val breakerCharges = group("Items") { toggle("breaker_charges", "Dungeonbreaker Charges", true) }
    private val display = hud(
        "hud", "Item Cooldowns", HudBounds(x = -8f, y = 140f, anchor = HudAnchor.TOP_RIGHT),
        listOf("Instant Transmission: 2.4s"),
        onToggle = { on ->
            if (separateHuds.value) {
                abilityTimers.value = on
            } else {
                abilityTimers.value = on
                ragnarockTimer.value = on
                gyroCooldown.value = on
                tacticalInsertionTimer.value = on
                breakerCharges.value = on
            }
        },
    ) { if (separateHuds.value) abilityTimers.value else anyHudTimerEnabled() }
    private val ragnarockHud = group("Items") {
        hud("ragnarock_hud", "Ragnarock Timer", HudBounds(x = -8f, y = 160f, anchor = HudAnchor.TOP_RIGHT),
            listOf("Ragnarock: casting 2.4s"), toggle = ragnarockTimer, visibleWhen = { separateHuds.value })
    }
    private val gyroHud = group("Items") {
        hud("gyro_hud", "Gyrokinetic Wand", HudBounds(x = -8f, y = 176f, anchor = HudAnchor.TOP_RIGHT),
            listOf("Gyro: 18.3s"), toggle = gyroCooldown, visibleWhen = { separateHuds.value })
    }
    private val tacHud = group("Items") {
        hud("tac_hud", "Tactical Insertion", HudBounds(x = -8f, y = 192f, anchor = HudAnchor.TOP_RIGHT),
            listOf("Tac: 2.1s"), toggle = tacticalInsertionTimer, visibleWhen = { separateHuds.value })
    }
    private val breakerHud = group("Items") {
        hud("breaker_hud", "Dungeonbreaker", HudBounds(x = -8f, y = 208f, anchor = HudAnchor.TOP_RIGHT),
            listOf("Breaker: 14/20 full in 3s"), toggle = breakerCharges, visibleWhen = { separateHuds.value })
    }
    private val tracker = AbilityCooldownTracker()
    private val parsedAbilities = WeakHashMap<ItemStack, ParsedAbilities>()
    private var breaker: BreakerCharges? = null
    private var holdingBreaker = false
    private var breakerScanTick = 0L

    init {
        GyroCooldown.trackWhile { enabled && (gyroCooldown.value || slotOverlay.value) }
        RagnarockCast.trackWhile { enabled && ragnarockTimer.value }
        TacticalInsertionTeleport.trackWhile { enabled && tacticalInsertionTimer.value }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            val player = Minecraft.getInstance().player ?: return@listen
            val now = nowMs()
            if (event.actionbar) {
                val ability = AbilityParser.manaAbility(event.plain)?.let { abilityByName(player, it) } ?: return@listen
                tracker.cast(ability, now, cooldownMs(ability, player))
            } else {
                val remaining = AbilityParser.cooldownRemaining(event.plain) ?: return@listen
                val ability = heldAbility(player) ?: return@listen
                tracker.correct(ability, remaining, now, cooldownMs(ability, player))
            }
        }
        UseItemCallback.EVENT.register { player, _, hand ->
            val self = Minecraft.getInstance().player
            if (enabled && GsmMod.skyBlock.inSkyBlock && self != null && player === self) {
                val ability = abilities(self.getItemInHand(hand)).firstOrNull { it.triggeredBy(self.isShiftKeyDown) && !it.usesMana }
                if (ability != null) tracker.cast(ability, nowMs(), cooldownMs(ability, self))
            }
            InteractionResult.PASS
        }
        listen<ClientTickEvent>(GsmMod.events) { event -> updateBreaker(event.client.player) }
        listen<HotbarSlotRenderEvent.Before>(GsmMod.events) { event ->
            if (shownStyle() != SlotCooldownStyle.RED_AND_GREEN) return@listen
            val cooldown = slotCooldown(event.stack, nowMs()) ?: return@listen
            drawBackground(event.graphics, event.x, event.y, cooldown)
        }
        listen<HotbarSlotRenderEvent.After>(GsmMod.events) { event ->
            val style = shownStyle() ?: return@listen
            val cooldown = slotCooldown(event.stack, nowMs()) as? SlotCooldown.Active ?: return@listen
            drawOverItem(event.graphics, event.x, event.y, style, cooldown)
        }
        listen<ContainerRenderEvent.BeforeSlots>(GsmMod.events) { event ->
            if (shownStyle() != SlotCooldownStyle.RED_AND_GREEN) return@listen
            val now = nowMs()
            for (slot in event.screen.menu.slots) {
                if (!slot.isActive || !slot.hasItem()) continue
                val cooldown = slotCooldown(slot.item, now) ?: continue
                drawBackground(event.graphics, slot.x, slot.y, cooldown)
            }
        }
        listen<ContainerRenderEvent>(GsmMod.events) { event ->
            val style = shownStyle() ?: return@listen
            forEachSlotOnCooldown(event.screen) { slot, cooldown ->
                drawOverItem(event.graphics, slotScreenX(event.screen, slot), slotScreenY(event.screen, slot), style, cooldown)
            }
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> { tracker.reset() }
        GsmMod.events.subscribe<WorldChangeEvent> { clearBreaker() }
        HudManager.registerLineHud(this, display, everyFrame = true, preview = ::previewLines, lines = ::lines)
        HudManager.registerLineHud(this, ragnarockHud, everyFrame = true,
            preview = { listOf(ragnarockLine(RagnarockTracker.Phase.CAST, 48)) },
            lines = { if (separateHuds.value && ragnarockTimer.value) listOfNotNull(ragnarockCurrentLine()) else emptyList() })
        HudManager.registerLineHud(this, gyroHud, everyFrame = true,
            preview = { listOf(cooldownLine(GYRO_LABEL, 18_300, GYRO_ID)) },
            lines = { if (separateHuds.value && gyroCooldown.value) listOfNotNull(gyroCurrentLine()) else emptyList() })
        HudManager.registerLineHud(this, tacHud, everyFrame = true,
            preview = { listOf(cooldownLine(TACTICAL_INSERTION_LABEL, 2_100, TACTICAL_INSERTION_ID)) },
            lines = { if (separateHuds.value && tacticalInsertionTimer.value) listOfNotNull(tacCurrentLine()) else emptyList() })
        HudManager.registerLineHud(this, breakerHud, everyFrame = true,
            preview = { listOf(breakerLine(BreakerCharges(14, 20))) },
            lines = { if (separateHuds.value && breakerCharges.value) listOfNotNull(breakerCurrentLine()) else emptyList() })
    }

    override fun onDisable() {
        tracker.reset()
        parsedAbilities.clear()
        clearBreaker()
    }

    private fun anyHudTimerEnabled(): Boolean =
        abilityTimers.value || ragnarockTimer.value || gyroCooldown.value || tacticalInsertionTimer.value || breakerCharges.value

    private fun ragnarockCurrentLine(): HudLine? = RagnarockCast.timer()?.let { ragnarockLine(it.phase, it.remainingTicks) }

    private fun gyroCurrentLine(): HudLine? = GyroCooldown.remainingTicks()?.let { cooldownLine(GYRO_LABEL, it * MS_PER_TICK, GYRO_ID) }

    private fun tacCurrentLine(): HudLine? = TacticalInsertionTeleport.remainingTicks()?.let { cooldownLine(TACTICAL_INSERTION_LABEL, it * MS_PER_TICK, TACTICAL_INSERTION_ID) }

    private fun breakerCurrentLine(): HudLine? = breaker?.takeIf { !it.full || holdingBreaker }?.let(::breakerLine)

    private fun lines(): List<HudLine> = buildList {
        if (!separateHuds.value) {
            if (ragnarockTimer.value) ragnarockCurrentLine()?.let(::add)
            if (gyroCooldown.value) gyroCurrentLine()?.let(::add)
            if (tacticalInsertionTimer.value) tacCurrentLine()?.let(::add)
        }
        if (abilityTimers.value) {
            val minMs = (minCooldownSeconds.value * 1_000.0).roundToLong()
            tracker.active(nowMs()).forEach { (ability, remaining) ->
                if (ability.cooldownMs >= minMs) add(cooldownLine(ability.name, remaining))
            }
        }
        if (!separateHuds.value && breakerCharges.value) breakerCurrentLine()?.let(::add)
    }

    private fun previewLines(): List<HudLine> = buildList {
        if (!separateHuds.value) {
            if (ragnarockTimer.value) add(ragnarockLine(RagnarockTracker.Phase.CAST, 48))
            if (gyroCooldown.value) add(cooldownLine(GYRO_LABEL, 18_300, GYRO_ID))
            if (tacticalInsertionTimer.value) add(cooldownLine(TACTICAL_INSERTION_LABEL, 2_100, TACTICAL_INSERTION_ID))
        }
        if (abilityTimers.value) add(cooldownLine("Instant Transmission", 2_400))
        if (!separateHuds.value && breakerCharges.value) add(breakerLine(BreakerCharges(14, 20)))
    }

    private fun cooldownLine(label: String, remainingMs: Long, id: String? = null): HudLine {
        val text = if (remainingMs >= MINUTE_MS) {
            formatShortDuration((remainingMs + 999) / 1000, ShortTimeUnit.MINUTES)
        } else {
            formatSecondsTenths(remainingMs)
        }
        return HudItems.line(label, text, HudText.WARN, id = id)
    }

    private fun ragnarockLine(phase: RagnarockTracker.Phase, remainingTicks: Long): HudLine {
        val remaining = formatSecondsTenths(remainingTicks * MS_PER_TICK)
        return when (phase) {
            RagnarockTracker.Phase.CAST -> HudItems.line(RAGNAROCK_LABEL, "casting $remaining", HudText.WARN, id = RAGNAROCK_ID)
            RagnarockTracker.Phase.BUFF -> HudItems.line(RAGNAROCK_LABEL, "strength $remaining", HudText.GOOD, id = RAGNAROCK_ID)
        }
    }

    private fun breakerLine(charges: BreakerCharges): HudLine {
        val count = HudItems.line("Breaker", "${charges.current}/${charges.max}", if (charges.full) HudText.GOOD else HudText.WARN, id = BREAKER_ID)
        return if (charges.full) count else count + HudSpan(" full in ${charges.secondsToFull}s", HudText.MUTED)
    }

    private fun updateBreaker(player: LocalPlayer?) {
        if (player == null || !breakerCharges.value || GsmMod.skyBlock.island != SkyBlockIsland.CATACOMBS) {
            clearBreaker()
            return
        }
        holdingBreaker = DungeonItemUse.heldId(player) == BreakerCharges.ITEM_ID
        if (breakerScanTick++ % BREAKER_SCAN_INTERVAL != 0L) return
        breaker = (0 until player.inventory.containerSize).asSequence()
            .map(player.inventory::getItem)
            .map(SkyBlockItemUtil::metadata)
            .firstOrNull { it.id == BreakerCharges.ITEM_ID }
            ?.let { BreakerCharges.parse(it.lore) }
    }

    private fun clearBreaker() {
        breaker = null
        holdingBreaker = false
        breakerScanTick = 0
    }

    private fun abilities(
        stack: ItemStack, metadata: SkyBlockItemUtil.Metadata = SkyBlockItemUtil.metadata(stack),
    ): List<AbilityParser.Ability> {
        if (stack.isEmpty || metadata.id == GyroCooldown.itemId) return emptyList()
        parsedAbilities[stack]?.takeIf { it.lore === metadata.lore }?.let { return it.abilities }
        val abilities = AbilityParser.abilities(metadata.lore.map(::stripFormatting))
        parsedAbilities[stack] = ParsedAbilities(metadata.lore, abilities)
        return abilities
    }

    private fun abilityByName(player: LocalPlayer, name: String): AbilityParser.Ability? {
        val inventory = player.inventory
        for (index in 0 until inventory.containerSize) {
            abilities(inventory.getItem(index)).firstOrNull { it.name == name }?.let { return it }
        }
        return null
    }

    private fun heldAbility(player: LocalPlayer): AbilityParser.Ability? =
        abilities(player.mainHandItem).firstOrNull { it.triggeredBy(player.isShiftKeyDown) }

    private fun cooldownMs(ability: AbilityParser.Ability, player: LocalPlayer): Long =
        (ability.cooldownMs * DungeonUtilityLogic.mageCooldownMultiplier(DungeonItemUse.mage(player))).roundToLong()

    private fun shownStyle(): SlotCooldownStyle? = if (slotOverlay.value) SlotCooldownStyle.fromLabel(slotStyle.value) else null

    private fun slotCooldown(stack: ItemStack, now: Long): SlotCooldown? {
        if (stack.isEmpty) return null
        val metadata = SkyBlockItemUtil.metadata(stack)
        if (metadata.id == GyroCooldown.itemId) return gyroSlotCooldown()
        val abilities = abilities(stack, metadata)
        if (abilities.isEmpty()) return null
        return abilities.mapNotNull { tracker.remaining(it, now) }.maxByOrNull { it.remainingMs } ?: SlotCooldown.Ready
    }

    private fun gyroSlotCooldown(): SlotCooldown? {
        val remainingTicks = GyroCooldown.remainingTicks() ?: return SlotCooldown.Ready
        return SlotCooldown.Active(remainingTicks * MS_PER_TICK, GyroCooldown.remainingFraction())
    }

    private fun anyOnCooldown(now: Long): Boolean =
        tracker.anyActive(now) || GyroCooldown.remainingTicks() != null

    private inline fun forEachSlotOnCooldown(screen: AbstractContainerScreen<*>, draw: (Slot, SlotCooldown.Active) -> Unit) {
        val now = nowMs()
        if (!anyOnCooldown(now)) return
        for (slot in screen.menu.slots) {
            if (!slot.isActive || !slot.hasItem()) continue
            val cooldown = slotCooldown(slot.item, now) as? SlotCooldown.Active ?: continue
            draw(slot, cooldown)
        }
    }

    private fun drawBackground(graphics: GuiGraphicsExtractor, x: Int, y: Int, cooldown: SlotCooldown) {
        val color = when (cooldown) {
            is SlotCooldown.Active -> ON_COOLDOWN_COLOR
            SlotCooldown.Ready -> READY_COLOR
        }
        graphics.fill(x, y, x + SLOT_SIZE, y + SLOT_SIZE, color)
    }

    private fun drawOverItem(graphics: GuiGraphicsExtractor, x: Int, y: Int, style: SlotCooldownStyle, cooldown: SlotCooldown.Active) {
        when (style) {
            SlotCooldownStyle.VANILLA -> {
                val top = y + floor(SLOT_SIZE * (1f - cooldown.fraction)).toInt()
                graphics.fill(x, top, x + SLOT_SIZE, top + ceil(SLOT_SIZE * cooldown.fraction).toInt(), VANILLA_SWEEP_COLOR)
            }
            SlotCooldownStyle.SECONDS -> {
                graphics.fill(x, y, x + SLOT_SIZE, y + SLOT_SIZE, SECONDS_DIM_COLOR)
                drawCenteredSlotLabel(graphics, x, y, SlotCooldown.seconds(cooldown.remainingMs), SECONDS_TEXT_COLOR)
            }
            SlotCooldownStyle.RED_AND_GREEN -> Unit
        }
    }

    private class ParsedAbilities(val lore: List<String>, val abilities: List<AbilityParser.Ability>)

    private const val SLOT_SIZE = 16
    private const val VANILLA_SWEEP_COLOR = Int.MAX_VALUE
    private const val SECONDS_DIM_COLOR = 0x80000000.toInt()
    private const val SECONDS_TEXT_COLOR = -1
    private val ON_COOLDOWN_COLOR = ColorUtil.withAlpha(0xFF5555, 0xB0)
    private val READY_COLOR = ColorUtil.withAlpha(0x55FF55, 0xB0)
    private const val MS_PER_TICK = 50L
    private const val MINUTE_MS = 60_000L
    private const val BREAKER_SCAN_INTERVAL = 10L
    private const val RAGNAROCK_LABEL = "Ragnarock"
    private const val GYRO_LABEL = "Gyro"
    private const val TACTICAL_INSERTION_LABEL = "Tac"
    private const val RAGNAROCK_ID = "RAGNAROCK_AXE"
    private const val GYRO_ID = "GYROKINETIC_WAND"
    private const val TACTICAL_INSERTION_ID = "TACTICAL_INSERTION"
    private const val BREAKER_ID = "DUNGEONBREAKER"
}

internal enum class SlotCooldownStyle(val label: String) {
    VANILLA("Vanilla"),
    SECONDS("Seconds"),
    RED_AND_GREEN("Red and Green");

    companion object {
        fun fromLabel(label: String): SlotCooldownStyle = entries.firstOrNull { it.label == label } ?: VANILLA
    }
}

internal sealed interface SlotCooldown {
    data class Active(val remainingMs: Long, val fraction: Float) : SlotCooldown

    data object Ready : SlotCooldown

    companion object {
        private const val WHOLE_SECONDS_FROM_TENTHS = 100L

        fun seconds(remainingMs: Long): String {
            val tenths = ceil(remainingMs / 100.0).toLong()
            return if (tenths < WHOLE_SECONDS_FROM_TENTHS) "${tenths / 10}.${tenths % 10}" else ceil(remainingMs / 1000.0).toLong().toString()
        }
    }
}

internal object AbilityParser {
    data class Ability(val name: String, val trigger: String, val cooldownMs: Long, val usesMana: Boolean) {
        fun triggeredBy(sneaking: Boolean): Boolean {
            if (!trigger.endsWith(RIGHT_CLICK)) return false
            return trigger.startsWith(SNEAK) == sneaking
        }
    }

    private const val RIGHT_CLICK = "RIGHT CLICK"
    private const val SNEAK = "SNEAK"
    private val header = Regex("""^(?:Item )?Ability: (.+?)\s+((?:SNEAK )?(?:RIGHT|LEFT) CLICK|SNEAK)$""")
    private val cooldownLine = Regex("""^Cooldown:\s*(.+?)\.?$""")
    private val manaCostLine = Regex("""^Mana Cost: [\d,]+""")
    private val manaUse = Regex("""-[\d,]+ Mana \(([^()]+)\)""")
    private val chatCooldown = Regex("""^This ability is on cooldown for (.+?)\.?$""")

    fun abilities(lore: List<String>): List<Ability> {
        if (lore.isEmpty()) return emptyList()
        val found = mutableListOf<Ability>()
        var name: String? = null
        var trigger = ""
        var cooldown: Long? = null
        var mana = false
        fun flush() {
            val current = name
            val millis = cooldown
            if (current != null && millis != null && millis > 0) found += Ability(current, trigger, millis, mana)
        }
        for (raw in lore) {
            val line = raw.trim()
            val start = header.matchEntire(line)
            if (start != null) {
                flush()
                name = start.groupValues[1]
                trigger = start.groupValues[2]
                cooldown = null
                mana = false
                continue
            }
            if (name == null) continue
            if (manaCostLine.containsMatchIn(line)) mana = true
            cooldownLine.matchEntire(line)?.let { match ->
                parseDurationMillis(match.groupValues[1])?.let { cooldown = it }
            }
        }
        flush()
        return found
    }

    fun manaAbility(actionbar: String): String? = manaUse.find(stripFormatting(actionbar))?.groupValues?.get(1)

    fun cooldownRemaining(line: String): Long? =
        chatCooldown.matchEntire(stripFormatting(line).trim())?.groupValues?.get(1)?.let(::parseDurationMillis)
}

internal class AbilityCooldownTracker {
    private class Cast(val ability: AbilityParser.Ability, val startedAt: Long, val endsAt: Long)

    private val casts = mutableMapOf<String, Cast>()

    fun cast(ability: AbilityParser.Ability, now: Long, cooldownMs: Long = ability.cooldownMs) {
        val existing = casts[ability.name]
        if (existing != null && existing.endsAt > now) return
        casts[ability.name] = Cast(ability, now, now + cooldownMs)
    }

    fun correct(ability: AbilityParser.Ability, remainingMs: Long, now: Long, cooldownMs: Long = ability.cooldownMs) {
        val existing = casts[ability.name]
        val startedAt = existing?.startedAt ?: (now + remainingMs - cooldownMs)
        casts[ability.name] = Cast(ability, startedAt, now + remainingMs)
    }

    fun remaining(ability: AbilityParser.Ability, now: Long): SlotCooldown.Active? {
        val cast = casts[ability.name] ?: return null
        val remaining = cast.endsAt - now
        if (remaining <= 0) return null
        val total = (cast.endsAt - cast.startedAt).coerceAtLeast(1)
        return SlotCooldown.Active(remaining, (remaining.toFloat() / total).coerceIn(0f, 1f))
    }

    fun anyActive(now: Long): Boolean = casts.values.any { it.endsAt > now }

    fun active(now: Long): List<Pair<AbilityParser.Ability, Long>> =
        casts.values.filter { it.endsAt > now }.sortedBy(Cast::endsAt).map { it.ability to it.endsAt - now }

    fun reset() = casts.clear()
}
