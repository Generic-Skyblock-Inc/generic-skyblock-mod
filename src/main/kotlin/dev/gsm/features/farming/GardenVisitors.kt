package dev.gsm.features.farming

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ChatReceiveCheck
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.farming.GardenVisitorsLogic.Accepted
import dev.gsm.features.farming.GardenVisitorsLogic.Reward
import dev.gsm.mixin.AbstractContainerScreenAccess
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.chestSlots
import dev.gsm.util.formatCoins
import dev.gsm.util.nowMs
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.item.Items
import java.text.NumberFormat
import java.util.Locale

@GsmFeature
internal object GardenVisitors : Feature(
    "garden_visitors", "Visitor Stats", "visitor stats and alerts",
    Category.FARMING, setOf(SkyBlockIsland.GARDEN),
) {
    private val statsHud = hud("visitor_stats", "Visitor Stats", HudBounds(x = -8f, y = -8f, anchor = HudAnchor.BOTTOM_RIGHT), listOf(
        "Accepted: 120, denied: 4", "Copper: 12,345", "Farming XP: 1.2M", "Rarity: 60 uncommon, 40 rare, 12 legendary",
        "Overgrown Grass: 3", "Charmed here: Jerry",
    ))
    private val dropLines = slider("drop_lines", "Drops Shown", 6.0, 0.0..20.0)
    private val compactChat = toggle("compact_chat", "Compact Reward Chat")
    private val rarityAlert = multiSelect(
        "alert_rarities", "Arrival Alerts", VisitorRarity.entries.map { it.label },
        setOf(VisitorRarity.LEGENDARY.label, VisitorRarity.MYTHIC.label, VisitorRarity.SPECIAL.label),
    )
    private val charmedAlert = toggle("charmed_alert", "Charmed Visitor Alert", true)
    private val hideDialogue = toggle("hide_dialogue", "Hide Visitor Chat")

    private val numbers = NumberFormat.getIntegerInstance(Locale.US)
    private var session: Accepted? = null
    private val rewards = mutableListOf<Reward>()
    private var lastLineAt = 0L
    private var present: Set<String>? = null
    private val charmed = linkedSetOf<String>()

    init {
        action("reset_stats", "Reset Visitor Stats") { GardenProfileStore.update { it.copy(visitors = VisitorStats()) } }
        listen<ChatReceiveCheck>(GsmMod.events) { check ->
            if (check.message.actionbar) return@listen
            val plain = check.message.plain
            if (hideDialogue.value && isVisitorDialogue(plain)) {
                check.hide()
                return@listen
            }
            if (!compactChat.value) return@listen
            if (GardenVisitorsLogic.accepted(plain) != null ||
                session != null && (GardenVisitorsLogic.isRewardsHeader(plain) || GardenVisitorsLogic.reward(plain) != null)
            ) check.hide()
        }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar) return@listen
            onChat(event.plain)
            GardenProfileStore.observeChat(event.plain)
        }
        listen<TabListUpdateEvent>(GsmMod.events) { event ->
            GardenProfileStore.observeTab(event.lines)
            observeVisitors(event.lines)
        }
        listen<ClientTickEvent>(GsmMod.events) { tick(it.client) }
        GsmMod.events.subscribe<WorldChangeEvent> {
            finishSession()
            GardenProfileStore.worldChanged()
            present = null
            charmed.clear()
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (screen !is AbstractContainerScreen<*>) return@register
            ScreenMouseEvents.allowMouseClick(screen).register { _, click ->
                if (click.button() == InputConstants.MOUSE_BUTTON_LEFT && enabled &&
                    GsmMod.skyBlock.island == SkyBlockIsland.GARDEN && refuseHovered(screen)
                ) {
                    GardenProfileStore.update { it.copy(visitors = it.visitors.copy(denied = it.visitors.denied + 1)) }
                }
                true
            }
        }
        HudManager.registerLineHud(this, statsHud, preview = ::previewStatsLines, lines = ::statsLines)
    }

    override fun onDisable() = clear()

    private fun onChat(plain: String) {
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

    private fun tick(client: Minecraft) {
        if (session != null && nowMs() - lastLineAt > SESSION_QUIET_MS) finishSession()
        val screen = client.gui.screen() as? AbstractContainerScreen<*> ?: return
        val visitor = visitorName(screen) ?: return
        val marker = screen.chestSlots().getOrNull(GardenVisitorsLogic.CHARMED_SLOT)?.item ?: return
        if (marker.isEmpty || !GardenVisitorsLogic.isCharmed(marker.hoverName.string)) return
        if (charmed.add(visitor.lowercase()) && charmedAlert.value) {
            PopupManager.toast("charmed visitor", visitor, sound = SoundEvents.NOTE_BLOCK_PLING.value())
        }
    }

    private fun finishSession() {
        val visitor = session ?: return
        val collected = rewards.toList()
        session = null
        rewards.clear()
        GardenProfileStore.update { it.copy(visitors = GardenVisitorsLogic.record(it.visitors, visitor, collected)) }
        if (compactChat.value) ClientFeedback.sendClientMessage(GardenVisitorsLogic.compact(visitor, collected))
    }

    private fun observeVisitors(lines: List<String>) {
        val current = VisitorShoppingParsers.tabVisitors(lines) ?: return
        val rarities = GardenRepo.data?.visitorRarities
        for (name in GardenVisitorsLogic.newVisitors(present, current)) {
            val rarity = rarities?.get(name.lowercase()) ?: continue
            if (rarity.label !in rarityAlert.value) continue
            PopupManager.toast("${rarity.label} visitor", name, rarity.color,
                sound = SoundEvents.NOTE_BLOCK_PLING.value())
        }
        present = current.mapTo(HashSet()) { it.lowercase() }
        charmed.retainAll(present.orEmpty())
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

    private fun statsLines(): List<HudLine> {
        val stats = GardenProfileStore.current()?.visitors ?: return emptyList()
        if (stats.accepted == 0 && stats.denied == 0) return emptyList()
        return buildList {
            add(acceptedLine(numbers.format(stats.accepted), numbers.format(stats.denied)))
            add(copperLine(numbers.format(stats.copper)))
            if (stats.farmingXp > 0) add(farmingXpLine(formatCoins(stats.farmingXp)))
            if (stats.gardenXp > 0) add(HudText.line("Garden XP", numbers.format(stats.gardenXp), GARDEN_XP_COLOR))
            if (stats.bits > 0) add(HudText.line("Bits", numbers.format(stats.bits), BITS_COLOR))
            if (stats.mithrilPowder > 0) add(HudText.line("Mithril Powder", numbers.format(stats.mithrilPowder), MITHRIL_POWDER_COLOR))
            if (stats.gemstonePowder > 0) add(HudText.line("Gemstone Powder", numbers.format(stats.gemstonePowder), GEMSTONE_POWDER_COLOR))
            val rarities = VisitorRarity.entries.mapNotNull { rarity -> stats.rarities[rarity.label]?.let { rarity to it.toString() } }
            if (rarities.isNotEmpty()) add(rarityLine(rarities))
            stats.drops.entries.sortedByDescending { it.value }.take(dropLines.value.toInt()).forEach { (name, count) ->
                add(HudText.line(name, numbers.format(count)))
            }
            if (charmed.isNotEmpty()) add(charmedLine(charmed.joinToString { name -> name.replaceFirstChar(Char::uppercaseChar) }))
        }
    }

    private fun previewStatsLines(): List<HudLine> = listOf(
        acceptedLine("120", "4"),
        copperLine("12,345"),
        farmingXpLine("1.2M"),
        rarityLine(listOf(VisitorRarity.UNCOMMON to "60", VisitorRarity.RARE to "40", VisitorRarity.LEGENDARY to "12")),
        HudText.line("Overgrown Grass", "3"),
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

    private fun clear() {
        session = null
        rewards.clear()
        present = null
        charmed.clear()
    }

    private const val SESSION_QUIET_MS = 300L
    private const val COPPER_COLOR = 0xFFFF5555.toInt()
    private const val FARMING_XP_COLOR = 0xFF00AAAA.toInt()
    private const val GARDEN_XP_COLOR = 0xFF00AA00.toInt()
    private const val BITS_COLOR = 0xFF55FFFF.toInt()
    private const val MITHRIL_POWDER_COLOR = 0xFF00AA00.toInt()
    private const val GEMSTONE_POWDER_COLOR = 0xFFFF55FF.toInt()
    private const val CHARMED_COLOR = 0xFFFF55FF.toInt()
}
