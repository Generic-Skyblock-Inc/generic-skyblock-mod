package dev.gsm.features.hud

import dev.gsm.core.config.HudBounds
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.core.skyblock.SkyBlockRarity
import dev.gsm.ui.hud.HudContent
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.ColorUtil
import net.minecraft.client.Minecraft
import net.minecraft.world.entity.EquipmentSlot

@GsmFeature
internal object ArmorHud : Feature(
    "armor_hud", "Armor HUD", "shows your armor and its stars", Category.HUD,
) {
    private val display = hud("hud", "Armor", HudBounds(x = 8f, y = 66f))
    private val showStars = toggle("show_stars", "Show Stars", true)
    private val showEmptySlots = toggle("show_empty_slots", "Show Empty Slots")
    private val compactNames = toggle("compact_names", "Compact Names")

    private enum class ArmorSlot(val slot: EquipmentSlot, val label: String) {
        HELMET(EquipmentSlot.HEAD, "Helmet"),
        CHESTPLATE(EquipmentSlot.CHEST, "Chestplate"),
        LEGGINGS(EquipmentSlot.LEGS, "Leggings"),
        BOOTS(EquipmentSlot.FEET, "Boots"),
    }

    private data class ArmorStyle(val showStars: Boolean, val showEmptySlots: Boolean, val compactNames: Boolean)

    private const val MAX_BASE_STARS = 5
    private const val MASTER_STARS = "➊➋➌➍➎"
    private val trailingStars = Regex("""(?:\s*[✪➊➋➌➍➎])+\s*$""")
    private val equipped = arrayOfNulls<SkyBlockItemUtil.Metadata>(ArmorSlot.entries.size)
    private var style = ArmorStyle(showStars.value, showEmptySlots.value, compactNames.value)
    private var wornHud: HudContent? = null
    private var previewHud: HudContent? = null

    init {
        HudManager.registerCustomHud(this, display, ::prepare)
    }

    private fun prepare(preview: Boolean): HudContent? {
        val stars = showStars.value
        val emptySlots = showEmptySlots.value
        val compact = compactNames.value
        if (style.showStars != stars || style.showEmptySlots != emptySlots || style.compactNames != compact) {
            style = ArmorStyle(stars, emptySlots, compact)
            wornHud = null
            previewHud = null
        }
        if (preview) {
            return previewHud ?: HudContent(ArmorSlot.entries.map {
                armorLine(it, "Necron's ${it.label}", "LEGENDARY", 5)
            }).also { previewHud = it }
        }
        val player = Minecraft.getInstance().player ?: return null
        var changed = wornHud == null
        val slots = ArmorSlot.entries
        for (index in slots.indices) {
            val stack = player.getItemBySlot(slots[index].slot)
            val item = if (stack.isEmpty) null else SkyBlockItemUtil.metadata(stack)
            if (item === equipped[index]) continue
            equipped[index] = item
            changed = true
        }
        if (changed) wornHud = HudContent(slots.mapNotNull { slot ->
            val item = equipped[slot.ordinal]
            when {
                item != null -> armorLine(slot, item.displayName, item.rarity, item.stars)
                emptySlots -> HudLine(listOf(HudSpan("${slot.label}: ", HudText.LABEL), HudSpan("Empty", HudText.MUTED)))
                else -> null
            }
        })
        return wornHud?.takeIf { it.lines.isNotEmpty() }
    }

    private fun armorLine(slot: ArmorSlot, itemName: String, rarity: String?, stars: Int): HudLine {
        val fullName = trailingStars.replace(itemName, "").trimEnd()
        val name = if (style.compactNames) fullName.removeSuffix(" ${slot.label}") else fullName
        val color = SkyBlockRarity.ofLabel(rarity)?.let { ColorUtil.withAlpha(it.color, 0xFF) } ?: HudText.VALUE
        return HudLine(buildList {
            if (style.compactNames) add(HudSpan("${slot.label.first()}: ", HudText.LABEL))
            add(HudSpan(name, color))
            if (style.showStars && stars > 0) {
                val base = stars.coerceAtMost(MAX_BASE_STARS)
                val master = (stars - MAX_BASE_STARS).coerceAtLeast(0)
                add(HudSpan(" " + "✪".repeat(base), HudText.GOLD))
                if (master > 0) {
                    val masterText = MASTER_STARS.getOrNull(master - 1)?.toString() ?: "✪".repeat(master)
                    add(HudSpan(masterText, HudText.BAD))
                }
            }
        })
    }
}
