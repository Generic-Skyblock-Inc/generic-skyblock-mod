package dev.gsm.features.farming

import dev.gsm.core.config.Setting
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.farming.GardenVisitorsLogic.Accepted
import dev.gsm.features.farming.GardenVisitorsLogic.Reward
import dev.gsm.mixin.AbstractContainerScreenAccess
import dev.gsm.ui.hud.HudItems
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.chestSlots
import dev.gsm.util.formatCoins
import dev.gsm.util.formatInteger
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.item.Items

internal class VisitorTracker(
    private val showStats: Setting<Boolean>,
    private val dropLines: Setting<Double>,
    private val alertRarities: Setting<Set<String>>,
    private val charmedAlert: Setting<Boolean>,
    private val compactChat: Setting<Boolean>,
    private val hideDialogue: Setting<Boolean>,
) {
    private var session: Accepted? = null
    private val rewards = mutableListOf<Reward>()
    private var lastLineAt = 0L
    private var present: Set<String>? = null
    private val charmed = linkedSetOf<String>()

    fun hidesChat(plain: String): Boolean {
        if (hideDialogue.value && isVisitorDialogue(plain)) return true
        if (!compactChat.value) return false
        return GardenVisitorsLogic.accepted(plain) != null ||
            session != null && (GardenVisitorsLogic.isRewardsHeader(plain) || GardenVisitorsLogic.reward(plain) != null)
    }

    fun observeChat(plain: String) {
        if (!showStats.value && !compactChat.value) {
            session = null
            rewards.clear()
            return
        }
        GardenVisitorsLogic.accepted(plain)?.let { visitor ->
            finishSession()
            session = visitor
            lastLineAt = nowMs()
            return
        }
        if (session == null) return
        if (GardenVisitorsLogic.isRewardsHeader(plain)) {
            lastLineAt = nowMs()
            return
        }
        val reward = GardenVisitorsLogic.reward(plain)
        if (reward == null) {
            finishSession()
            return
        }
        rewards.add(reward)
        lastLineAt = nowMs()
    }

    fun tick(client: Minecraft) {
        if (session != null && nowMs() - lastLineAt > SESSION_QUIET_MS) finishSession()
        val screen = client.gui.screen() as? AbstractContainerScreen<*> ?: return
        val visitor = visitorName(screen) ?: return
        val marker = screen.chestSlots().getOrNull(GardenVisitorsLogic.CHARMED_SLOT)?.item ?: return
        if (marker.isEmpty || !GardenVisitorsLogic.isCharmed(marker.hoverName.string)) return
        if (charmed.add(visitor.lowercase()) && charmedAlert.value) {
            PopupManager.toast("Charmed visitor", visitor, sound = SoundEvents.NOTE_BLOCK_PLING.value())
        }
    }

    fun observeTab(lines: List<String>) {
        val current = VisitorShoppingParsers.tabVisitors(lines) ?: return
        val rarities = GardenRepo.data?.visitorRarities
        for (name in GardenVisitorsLogic.newVisitors(present, current)) {
            val rarity = rarities?.get(name.lowercase()) ?: continue
            if (rarity.label !in alertRarities.value) continue
            PopupManager.toast("${rarity.label.replaceFirstChar(Char::uppercaseChar)} visitor", name, rarity.color,
                sound = SoundEvents.NOTE_BLOCK_PLING.value())
        }
        present = current.mapTo(HashSet()) { it.lowercase() }
        charmed.retainAll(present.orEmpty())
    }

    fun countRefusal(screen: AbstractContainerScreen<*>) {
        if (!showStats.value || !refuseHovered(screen)) return
        GardenProfileStore.update { it.copy(visitors = it.visitors.copy(denied = it.visitors.denied + 1)) }
    }

    fun worldChanged() {
        finishSession()
        present = null
        charmed.clear()
    }

    fun clear() {
        session = null
        rewards.clear()
        present = null
        charmed.clear()
    }

    private fun finishSession() {
        val visitor = session ?: return
        val collected = rewards.toList()
        session = null
        rewards.clear()
        if (showStats.value) {
            GardenProfileStore.update { it.copy(visitors = GardenVisitorsLogic.record(it.visitors, visitor, collected)) }
        }
        if (compactChat.value) ClientFeedback.sendClientMessage(GardenVisitorsLogic.compact(visitor, collected))
    }

    private fun isVisitorDialogue(plain: String): Boolean {
        val speaker = GardenVisitorsLogic.npcSpeaker(plain) ?: return false
        return GardenRepo.data?.visitorRarities?.containsKey(speaker.lowercase()) == true
    }

    private fun visitorName(screen: AbstractContainerScreen<*>): String? {
        val slots = screen.chestSlots()
        val head = slots.getOrNull(GardenSuiteLogic.VISITOR_HEAD_SLOT)?.item ?: return null
        val accept = slots.getOrNull(GardenSuiteLogic.ACCEPT_OFFER_SLOT)?.item ?: return null
        if (!head.`is`(Items.PLAYER_HEAD) || accept.isEmpty) return null
        val headData = SkyBlockItemUtil.metadata(head)
        if (!GardenSuiteLogic.visitorGui(headData.lore, SkyBlockItemUtil.metadata(accept).displayName)) return null
        return VisitorShoppingParsers.visitorName(headData.displayName).takeIf(String::isNotEmpty)
    }

    private fun refuseHovered(screen: AbstractContainerScreen<*>): Boolean {
        val slot = (screen as AbstractContainerScreenAccess).`gsm$getHoveredSlot`() ?: return false
        if (slot.item.isEmpty || slot.item.hoverName.string.trim() != GardenVisitorsLogic.REFUSE_OFFER) return false
        return visitorName(screen) != null
    }

    fun statsLines(): List<HudLine> {
        if (!showStats.value) return emptyList()
        val stats = GardenProfileStore.current()?.visitors ?: return emptyList()
        if (stats.accepted == 0 && stats.denied == 0) return emptyList()
        return buildList {
            add(acceptedLine(formatInteger(stats.accepted), formatInteger(stats.denied)))
            add(copperLine(formatInteger(stats.copper)))
            if (stats.farmingXp > 0) add(farmingXpLine(formatCoins(stats.farmingXp)))
            if (stats.gardenXp > 0) add(HudText.line("Garden XP", formatInteger(stats.gardenXp), GARDEN_XP_COLOR))
            if (stats.bits > 0) add(HudText.line("Bits", formatInteger(stats.bits), BITS_COLOR))
            if (stats.mithrilPowder > 0) add(HudText.line("Mithril Powder", formatInteger(stats.mithrilPowder), MITHRIL_POWDER_COLOR))
            if (stats.gemstonePowder > 0) add(HudText.line("Gemstone Powder", formatInteger(stats.gemstonePowder), GEMSTONE_POWDER_COLOR))
            val rarities = VisitorRarity.entries.mapNotNull { rarity -> stats.rarities[rarity.label]?.let { rarity to it.toString() } }
            if (rarities.isNotEmpty()) add(rarityLine(rarities))
            stats.drops.entries.sortedByDescending { it.value }.take(dropLines.value.toInt()).forEach { (name, count) ->
                add(HudItems.line(name, formatInteger(count)))
            }
            if (charmed.isNotEmpty()) add(charmedLine(charmed.joinToString { name -> name.replaceFirstChar(Char::uppercaseChar) }))
        }
    }

    fun previewStatsLines(): List<HudLine> = listOf(
        acceptedLine("120", "4"),
        copperLine("12,345"),
        farmingXpLine("1.2M"),
        rarityLine(listOf(VisitorRarity.UNCOMMON to "60", VisitorRarity.RARE to "40", VisitorRarity.LEGENDARY to "12")),
        HudItems.line("Overgrown Grass", "3"),
        charmedLine("Jerry"),
    )

    private fun acceptedLine(accepted: String, denied: String): HudLine = HudLine(listOf(
        HudSpan("Accepted: ", HudText.LABEL),
        HudSpan(accepted, HudText.GOOD),
        HudSpan(", denied: ", HudText.LABEL),
        HudSpan(denied, HudText.BAD),
    ))

    private fun copperLine(copper: String): HudLine = HudText.line("Copper", copper, COPPER_COLOR)

    private fun farmingXpLine(xp: String): HudLine = HudText.line("Farming XP", xp, FARMING_XP_COLOR)

    private fun rarityLine(counts: List<Pair<VisitorRarity, String>>): HudLine = HudLine(buildList {
        add(HudSpan("Rarity: ", HudText.LABEL))
        counts.forEachIndexed { index, (rarity, count) ->
            if (index > 0) add(HudSpan(", ", HudText.LABEL))
            add(HudSpan("$count ${rarity.label}", rarity.color))
        }
    })

    private fun charmedLine(visitors: String): HudLine = HudText.line("Charmed here", visitors, CHARMED_COLOR)

    private companion object {
        const val SESSION_QUIET_MS = 300L
        const val COPPER_COLOR = 0xFFFF5555.toInt()
        const val FARMING_XP_COLOR = 0xFF00AAAA.toInt()
        const val GARDEN_XP_COLOR = 0xFF00AA00.toInt()
        const val BITS_COLOR = 0xFF55FFFF.toInt()
        const val MITHRIL_POWDER_COLOR = 0xFF00AA00.toInt()
        const val GEMSTONE_POWDER_COLOR = 0xFFFF55FF.toInt()
        const val CHARMED_COLOR = 0xFFFF55FF.toInt()
    }
}
