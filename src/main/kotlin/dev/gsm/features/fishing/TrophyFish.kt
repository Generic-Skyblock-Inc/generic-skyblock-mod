package dev.gsm.features.fishing

import dev.gsm.GsmMod
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ChatReceiveCheck
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.TooltipEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.overlay.StorageProfileSelector
import dev.gsm.ui.hud.HudContent
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.ClientFeedback
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.network.chat.Component
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.entity.player.Inventory
import org.slf4j.LoggerFactory
import java.io.IOException

internal object TrophyFish : Feature(
    "trophy_fish", "Trophy Fish", "trophy fish counts and alerts", Category.FISHING,
) {
    private val discoveryAlert = toggle("discovery_alert", "discovery alert", true)
        .describedAs("open the trophy fish menu at odger once to sync counts")
    private val compactChat = toggle("compact_chat", "compact chat")
    private val rarityAlerts = multiSelect("rarity_alerts", "catch alert", TrophyRarity.entries.map { it.label },
        setOf(TrophyRarity.DIAMOND.label))
    private val hideRepeats = multiSelect("hide_repeats", "hide repeat catches", TrophyRarity.entries.map { it.label })
        .describedAs("hides chat for rarities you already have")
    private val tooltipCounts = toggle("tooltip_counts", "caught counts in tooltip", true)
    private val showUncaught = toggle("show_uncaught", "show uncaught fish")
    private val display = hud("tracker", "trophy fish", HudBounds(x = 8f, y = 240f), listOf(
        "Blobfish 120 41 6 1", "Gusher 98 30 2 0", "Golden Fish 3 1 0 0",
    ))

    private val logger = LoggerFactory.getLogger("GSM Trophy Fish")
    private val store by lazy { TrophyFishStore(FabricLoader.getInstance().configDir.resolve("gsm/trophy-fish.json")) }
    private val profiles = StorageProfileSelector()
    private val counts = TrophyFishCounts()
    private var stored: MutableMap<String, Map<String, Map<String, Int>>>? = null
    private var profile: String? = null
    private var activeKey: String? = null
    private var ticks = 0

    init {
        GsmMod.events.subscribe<ChatMessageEvent>(enabledCheck = { enabled }) { event ->
            if (!event.actionbar && GsmMod.skyBlock.onHypixel) profiles.chat(event.plain)?.let { profile = it }
        }
        GsmMod.events.subscribe<TabListUpdateEvent>(enabledCheck = { enabled }) { event ->
            profiles.tab(event.lines)?.let { profile = it }
        }
        listen<ChatReceiveCheck>(GsmMod.events) { check ->
            if (check.message.actionbar) return@listen
            val catch = TrophyFishLogic.catch(check.message.plain) ?: return@listen
            val active = activeCounts() ?: return@listen
            val repeat = catch.rarity.label in hideRepeats.value && active.count(catch.fish, catch.rarity) > 0
            if (compactChat.value || repeat) check.hide()
        }
        listen<TooltipEvent>(GsmMod.events, handler = ::tooltip)
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (!event.actionbar) TrophyFishLogic.catch(event.plain)?.let(::caught)
        }
        listen<ClientTickEvent>(GsmMod.events) { if (++ticks % ODGER_SCAN_TICKS == 0) syncFromOdger(it.client) }
        GsmMod.events.subscribe<WorldChangeEvent> { profiles.worldChanged() }
        GsmMod.events.subscribe<ServerDisconnectEvent> {
            profile = null
            activeKey = null
            counts.clear()
        }
        HudManager.registerCustomHud(this, display, ::hud)
    }

    private fun caught(catch: TrophyCatch) {
        val active = activeCounts() ?: return
        val amount = active.record(catch)
        save()
        val name = "${catch.rarity.label} ${catch.fish.displayName}"
        if (discoveryAlert.value && amount == 1) {
            ClientFeedback.sendTitle("new trophy fish", name)
            ClientFeedback.playSound(SoundEvents.PLAYER_LEVELUP)
        } else if (catch.rarity.label in rarityAlerts.value) {
            ClientFeedback.sendTitle(name)
            ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP)
        }
        if (!compactChat.value) return
        val total = active.total(catch.fish)
        val message = if (amount == 1) "first $name" else "${TrophyFishLogic.ordinal(amount)} $name"
        ClientFeedback.sendClientMessage("trophy fish: $message ($total total)")
    }

    private fun tooltip(event: TooltipEvent) {
        if (!tooltipCounts.value) return
        val id = SkyBlockItemUtil.metadata(event.stack).id ?: return
        val (fish, _) = TrophyFishLogic.item(id) ?: return
        val active = activeCounts() ?: return
        val line = Component.literal("caught:").withColor(HudText.GRAY and 0xFFFFFF)
        for (rarity in TrophyRarity.entries) {
            line.append(Component.literal(" ${active.count(fish, rarity)}").withColor(rarity.color and 0xFFFFFF))
        }
        line.append(Component.literal(" (${active.total(fish)} total)").withColor(HudText.GRAY and 0xFFFFFF))
        event.lines.add(line)
    }

    private fun syncFromOdger(client: Minecraft) {
        val screen = client.gui.screen() as? AbstractContainerScreen<*> ?: return
        if (screen.title.string.trim() != TrophyFishLogic.ODGER_MENU) return
        val active = activeCounts() ?: return
        val synced = screen.menu.slots.asSequence()
            .filter { it.container !is Inventory && it.hasItem() }
            .mapNotNull { slot -> SkyBlockItemUtil.metadata(slot.item).let { TrophyFishLogic.odgerCounts(it.displayName, it.lore) } }
            .count { (fish, fishCounts) -> active.sync(fish, fishCounts) }
        if (synced == 0) return
        save()
        ClientFeedback.sendClientMessage("synced $synced trophy fish from odger")
    }

    private fun activeCounts(): TrophyFishCounts? {
        val name = profile ?: return null
        val player = Minecraft.getInstance().player ?: return null
        val key = "${player.uuid}/$name"
        if (key == activeKey) return counts
        val profilesOnDisk = loadStored() ?: return null
        activeKey = key
        counts.replace(profilesOnDisk[key].orEmpty())
        return counts
    }

    private fun loadStored(): MutableMap<String, Map<String, Map<String, Int>>>? {
        stored?.let { return it }
        return try {
            store.load().toMutableMap().also { stored = it }
        } catch (error: Exception) {
            if (error !is IOException && error !is IllegalArgumentException) throw error
            logger.warn("Could not read trophy fish counts", error)
            null
        }
    }

    private fun save() {
        val key = activeKey ?: return
        val profilesOnDisk = stored ?: return
        profilesOnDisk[key] = counts.encode()
        try {
            store.save(profilesOnDisk)
        } catch (error: IOException) {
            logger.warn("Could not save trophy fish counts", error)
        }
    }

    private fun hud(preview: Boolean): HudContent? {
        if (preview) return HudText.lines(display.previewLines, "Trophy Fish")
        if (GsmMod.skyBlock.island != SkyBlockIsland.CRIMSON_ISLE) return null
        val active = activeCounts() ?: return null
        val rows = TrophyFishType.entries.filter { showUncaught.value || active.total(it) > 0 }
        if (rows.isEmpty()) return null
        return HudContent(HudText.lines(emptyList(), "Trophy Fish").lines + rows.map { fish ->
            HudLine(listOf(HudSpan(fish.displayName, HudText.WHITE)) + TrophyRarity.entries.map { rarity ->
                val amount = active.count(fish, rarity)
                HudSpan(" $amount", if (amount == 0) HudText.GRAY else rarity.color)
            })
        })
    }

    private const val ODGER_SCAN_TICKS = 10
}
