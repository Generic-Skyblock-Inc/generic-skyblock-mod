package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.HudRenderEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudText
import dev.gsm.util.nowMs
import dev.gsm.util.slotScreenX
import dev.gsm.util.slotScreenY
import dev.gsm.util.stripFormatting
import net.fabricmc.fabric.api.event.player.UseItemCallback
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.world.InteractionResult
import net.minecraft.world.item.ItemStack
import java.util.Locale

@GsmFeature
internal object ItemCooldowns : Feature("item_cooldowns", "Item Cooldowns", "ability cooldowns on your items", Category.GENERAL) {
    private val slotOverlay = group("Display") { toggle("slot_overlay", "Show on Item Slots", true) }
    private val display = hud("hud", "Item Cooldowns", HudBounds(x = 0f, y = -64f, anchor = HudAnchor.BOTTOM_CENTER),
        listOf("instant transmission: 2.4s"))
    private val tracker = AbilityCooldownTracker()

    init {
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            val now = nowMs()
            if (event.actionbar) {
                AbilityParser.manaAbility(event.plain)?.let { name -> abilityByName(name)?.let { tracker.cast(it, now) } }
            } else {
                AbilityParser.cooldownRemaining(event.plain)?.let { remaining -> heldAbility()?.let { tracker.correct(it, remaining, now) } }
            }
        }
        UseItemCallback.EVENT.register { player, _, hand ->
            if (enabled && GsmMod.skyBlock.inSkyBlock && player === Minecraft.getInstance().player) {
                val ability = AbilityParser.abilities(lore(player.getItemInHand(hand)))
                    .firstOrNull { it.triggeredBy(player.isShiftKeyDown) && !it.usesMana }
                if (ability != null) tracker.cast(ability, nowMs())
            }
            InteractionResult.PASS
        }
        listen<HudRenderEvent>(GsmMod.events) { event -> if (slotOverlay.value) drawHotbar(event.graphics) }
        listen<ContainerRenderEvent>(GsmMod.events) { event ->
            val now = nowMs()
            if (!slotOverlay.value || !tracker.anyActive(now)) return@listen
            for (slot in event.screen.menu.slots) {
                if (!slot.isActive || !slot.hasItem()) continue
                val fraction = remainingFraction(slot.item, now) ?: continue
                drawCooldown(event.graphics, slotScreenX(event.screen, slot), slotScreenY(event.screen, slot), fraction)
            }
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> { tracker.reset() }
        HudManager.registerLineHud(this, display, everyFrame = true, preview = { listOf(cooldownLine("instant transmission", 2_400)) }) {
            val now = nowMs()
            tracker.active(now).map { (ability, remaining) -> cooldownLine(ability.name.lowercase(Locale.ROOT), remaining) }
        }
    }

    private fun cooldownLine(ability: String, remainingMs: Long): HudLine =
        HudText.line(ability, String.format(Locale.ROOT, "%.1fs", remainingMs / 1000.0), HudText.WARN)

    override fun onDisable() = tracker.reset()

    private fun lore(stack: ItemStack): List<String> = SkyBlockItemUtil.metadata(stack).lore.map(::stripFormatting)

    private fun abilityByName(name: String): AbilityParser.Ability? {
        val player = Minecraft.getInstance().player ?: return null
        val inventory = player.inventory
        for (index in 0 until inventory.containerSize) {
            AbilityParser.abilities(lore(inventory.getItem(index))).firstOrNull { it.name == name }?.let { return it }
        }
        return null
    }

    private fun heldAbility(): AbilityParser.Ability? {
        val player = Minecraft.getInstance().player ?: return null
        return AbilityParser.abilities(lore(player.mainHandItem)).firstOrNull { it.triggeredBy(player.isShiftKeyDown) }
    }

    private fun remainingFraction(stack: ItemStack, now: Long): Float? =
        AbilityParser.abilities(lore(stack)).mapNotNull { tracker.fraction(it, now) }.maxOrNull()

    private fun drawHotbar(graphics: GuiGraphicsExtractor) {
        val player = Minecraft.getInstance().player ?: return
        val now = nowMs()
        if (!tracker.anyActive(now)) return
        val center = graphics.guiWidth() / 2
        val y = graphics.guiHeight() - HOTBAR_BOTTOM_OFFSET
        for (index in 0 until HOTBAR_SLOTS) {
            val fraction = remainingFraction(player.inventory.getItem(index), now) ?: continue
            drawCooldown(graphics, center - HOTBAR_HALF_WIDTH + index * HOTBAR_SLOT_STEP + 2, y, fraction)
        }
    }

    private fun drawCooldown(graphics: GuiGraphicsExtractor, x: Int, y: Int, fraction: Float) {
        val height = (SLOT_SIZE * fraction).toInt().coerceIn(1, SLOT_SIZE)
        graphics.fill(x, y + SLOT_SIZE - height, x + SLOT_SIZE, y + SLOT_SIZE, OVERLAY_COLOR)
    }

    private const val HOTBAR_SLOTS = 9
    private const val HOTBAR_HALF_WIDTH = 90
    private const val HOTBAR_SLOT_STEP = 20
    private const val HOTBAR_BOTTOM_OFFSET = 19
    private const val SLOT_SIZE = 16
    private const val OVERLAY_COLOR = 0x80FFFFFF.toInt()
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
    private val cooldownLine = Regex("""^Cooldown: ([\d.]+)s$""")
    private val manaCostLine = Regex("""^Mana Cost: [\d,]+""")
    private val manaUse = Regex("""-[\d,]+ Mana \(([^()]+)\)""")
    private val chatCooldown = Regex("""This ability is on cooldown for ([\d.]+)s\.?""")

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
                cooldown = match.groupValues[1].toDoubleOrNull()?.let { (it * 1000).toLong() }
            }
        }
        flush()
        return found
    }

    fun manaAbility(actionbar: String): String? = manaUse.find(stripFormatting(actionbar))?.groupValues?.get(1)

    fun cooldownRemaining(line: String): Long? =
        chatCooldown.matchEntire(stripFormatting(line).trim())?.groupValues?.get(1)?.toDoubleOrNull()?.let { (it * 1000).toLong() }
}

internal class AbilityCooldownTracker {
    private class Cast(val ability: AbilityParser.Ability, val startedAt: Long, val endsAt: Long)

    private val casts = mutableMapOf<String, Cast>()

    fun cast(ability: AbilityParser.Ability, now: Long) {
        val existing = casts[ability.name]
        if (existing != null && existing.endsAt > now) return
        casts[ability.name] = Cast(ability, now, now + ability.cooldownMs)
    }

    fun correct(ability: AbilityParser.Ability, remainingMs: Long, now: Long) {
        val existing = casts[ability.name]
        val startedAt = existing?.startedAt ?: (now + remainingMs - ability.cooldownMs)
        casts[ability.name] = Cast(ability, startedAt, now + remainingMs)
    }

    fun fraction(ability: AbilityParser.Ability, now: Long): Float? {
        val cast = casts[ability.name] ?: return null
        val remaining = cast.endsAt - now
        if (remaining <= 0) return null
        val total = (cast.endsAt - cast.startedAt).coerceAtLeast(1)
        return (remaining.toFloat() / total).coerceIn(0f, 1f)
    }

    fun anyActive(now: Long): Boolean = casts.values.any { it.endsAt > now }

    fun active(now: Long): List<Pair<AbilityParser.Ability, Long>> =
        casts.values.filter { it.endsAt > now }.sortedBy(Cast::endsAt).map { it.ability to it.endsAt - now }

    fun reset() = casts.clear()
}
