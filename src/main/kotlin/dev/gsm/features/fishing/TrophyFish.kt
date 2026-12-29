package dev.gsm.features.fishing

import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.config.HudAnchor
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
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.crimson.CrimsonIsleParser
import dev.gsm.features.crimson.CrimsonIsleParser.ChatNotice
import dev.gsm.features.crimson.CrimsonIsleParser.Tier
import dev.gsm.features.inventory.StorageProfileSelector
import dev.gsm.ui.hud.HudContent
import dev.gsm.ui.hud.HudItems
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.ui.skija.settingOptionLabel
import dev.gsm.util.ClientFeedback
import dev.gsm.util.formatInteger
import dev.gsm.util.stripFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.network.chat.Component
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.entity.player.Inventory
import org.slf4j.LoggerFactory
import java.io.IOException

@GsmFeature
internal object TrophyFish : Feature(
    "trophy_fish_tracker", "Trophy Fish", "trophy fish counts, alerts and session tracker", Category.FISHING,
    defaultEnabled = true,
) {
    private val profileCounts = group("Counts") {
        toggle("profile_counts", "Track Counts", true).describedAs("saved per profile")
    }
    private val discoveryAlert = group("Counts") {
        toggle("discovery_alert", "Discovery Alert", true) { profileCounts.value }
            .describedAs("open odgers trophy fish menu to sync counts")
    }
    private val frogDiscoveryAlert = group("Counts") {
        toggle("frog_discovery_alert", "Trophy Frog Discovery Alert", true)
    }
    private val shareFishDiscovery = group("Counts") {
        toggle("share_fish_discovery", "Prefill Party on Fish Discovery")
    }
    private val shareFrogDiscovery = group("Counts") {
        toggle("share_frog_discovery", "Prefill Party on Frog Discovery")
    }
    private val compactChat = group("Counts") { toggle("compact_chat", "Compact Chat") { profileCounts.value } }
    private val rarityAlerts = group("Counts") {
        multiSelect("rarity_alerts", "Catch Alert", TrophyRarity.entries.map { it.label }, setOf(TrophyRarity.DIAMOND.label))
    }
    private val hideRepeats = group("Counts") {
        multiSelect("hide_repeats", "Hide Repeat Catches", TrophyRarity.entries.map { it.label }) { profileCounts.value }
    }
    private val tooltipCounts = group("Counts") { toggle("tooltip_counts", "Caught Counts in Tooltip", true) { profileCounts.value } }
    private val showUncaught = group("Counts") { toggle("show_uncaught", "Show Uncaught Fish") { profileCounts.value } }
    private val showCountsHud = group("Counts") { toggle("show_counts_hud", "Counts HUD", true) { profileCounts.value } }
    private val display = group("Counts") {
        hud("tracker", "Trophy Fish", HudBounds(x = 8f, y = 8f), listOf(
            "Blobfish 120 41 6 1", "Gusher 98 30 2 0", "Golden Fish 3 1 0 0",
        ), toggle = showCountsHud) { profileCounts.value }
    }

    private val sessionTracker = group("Session") { toggle("session_tracker", "Session Tracker", true) }
    private val sessionHud = group("Session") {
        hud("trophy_hud", "Trophy Fish Session", HudBounds(x = 8f, y = 148f), listOf(
            "Session total: 9", "Diamond: 1   Gold: 1", "Silver: 3   Bronze: 4",
            "Last catch: Blobfish (Diamond)", "Unique species: 5", "Since Golden Fish / Diamond: 0",
        ), toggle = sessionTracker)
    }
    private val hideEmptySession = group("Session") { toggle("hide_empty_trophy_hud", "Hide When Empty", true) { sessionTracker.value } }
    private val onlyWhenFishing = group("Session") { toggle("only_when_fishing", "Only Show While Fishing", true) }
    private val showRecentCatches = group("Session") { toggle("show_recent_catches", "Show Recent Catches", true) { sessionTracker.value } }
    private val showDiamondPity = group("Counts") { toggle("show_diamond_pity", "Show Diamond Pity (X/600)", true) { profileCounts.value } }
    private val showSackHud = group("Sack") { toggle("show_sack_hud", "Trophy Fish Sack HUD", true) }
    private val sackHud = group("Sack") {
        hud("sack_hud", "Trophy Fish Sack", HudBounds(x = -8f, y = 148f, anchor = HudAnchor.TOP_RIGHT), listOf(
            "Trophy Sack: 42 fish", "Bronze: 28  Silver: 10  Gold: 3  Diamond: 1", "Magmafish: 1,840",
        ), toggle = showSackHud)
    }
    private val sessionAlerts = group("Session") { toggle("trophy_fish_popups", "Gold and Diamond Alerts", true) { sessionTracker.value } }

    private val logger = LoggerFactory.getLogger("GSM Trophy Fish")
    private val store by lazy { TrophyFishStore(GsmPaths.default.run { resolveFile(trophyFishFile) }) }
    private val profiles = StorageProfileSelector()
    private val counts = TrophyFishCounts()
    private val recentCatches = ArrayDeque<ChatNotice.TrophyCatch>()
    private val sackCounts = mutableMapOf<TrophyFishType, Map<TrophyRarity, Int>>()
    private var stored: MutableMap<String, Map<String, Map<String, Int>>>? = null
    private var loadFailed = false
    private var profile: String? = null
    private var activeKey: String? = null
    private var ticks = 0
    private val session = CrimsonIsleParser()

    init {
        FishingSessionState.ensureSubscribed()
        GsmMod.events.subscribe<ChatMessageEvent> { event ->
            if (!event.actionbar && GsmMod.skyBlock.onHypixel) profiles.chat(event.plain)?.let { profile = it }
        }
        GsmMod.events.subscribe<TabListUpdateEvent> { event ->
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
            if (event.actionbar) return@listen
            val alerted = TrophyFishLogic.catch(event.plain)?.let(::caught) == true
            TrophyFishLogic.discovery(event.plain, GsmMod.skyBlock.island)?.let(::onDiscovery)
            sessionChat(event, alerted)
        }
        listen<ClientTickEvent>(GsmMod.events) {
            if (++ticks % ODGER_SCAN_TICKS == 0) {
                syncFromOdger(it.client)
                syncFromSack(it.client)
            }
        }
        GsmMod.events.subscribe<WorldChangeEvent> { profiles.worldChanged() }
        GsmMod.events.subscribe<ServerDisconnectEvent> {
            profiles.worldChanged()
            profile = null
            loadFailed = false
            activeKey = null
            counts.clear()
            recentCatches.clear()
            sackCounts.clear()
            session.reset()
        }
        val trophyIslands = setOf(SkyBlockIsland.CRIMSON_ISLE, SkyBlockIsland.LOTUS_ATOLL)
        HudManager.registerCustomHud(this, display, islands = trophyIslands, renderer = ::hud)
        HudManager.registerLineHud(
            this, sessionHud, "Trophy catches", islands = trophyIslands,
            preview = ::sessionPreviewLines, lines = ::sessionLines,
        )
        HudManager.registerLineHud(
            this, sackHud, "Trophy Sack", islands = trophyIslands,
            preview = ::sackPreviewLines, lines = ::sackHudLines,
        )
    }

    override fun onDisable() {
        session.reset()
        recentCatches.clear()
        sackCounts.clear()
    }

    private fun onTrophyIsland() =
        GsmMod.skyBlock.island == SkyBlockIsland.CRIMSON_ISLE || GsmMod.skyBlock.island == SkyBlockIsland.LOTUS_ATOLL

    private fun sessionChat(event: ChatMessageEvent, alreadyAlerted: Boolean) {
        if (!onTrophyIsland()) return
        val notice = session.observeTrophyCatch(stripFormatting(event.plain).trim(), sessionTracker.value) ?: return
        if (sessionTracker.value) {
            recentCatches.addFirst(notice)
            while (recentCatches.size > 5) recentCatches.removeLast()
        }
        if (alreadyAlerted) return
        if (notice.isFrog && rarityAlert(notice.name, TrophyRarity.valueOf(notice.tier.name))) return
        if (sessionTracker.value && sessionAlerts.value && (notice.tier == Tier.GOLD || notice.tier == Tier.DIAMOND)) {
            val tier = notice.tier.label.lowercase()
            val subtitle = if (notice.isNew) "$tier, first catch" else tier
            val color = if (notice.tier == Tier.DIAMOND) HudText.AQUA else GOLD_POPUP_COLOR
            PopupManager.toast(notice.name, subtitle, color)
        }
    }

    private fun sessionLines(): List<HudLine> {
        if (!sessionTracker.value || !onTrophyIsland()) return emptyList()
        if (onlyWhenFishing.value && !FishingSessionState.isFishing()) return emptyList()
        val total = session.totalCatches
        if (total == 0 && hideEmptySession.value) return emptyList()
        return sessionLines(
            total, session::catches, session.lastCatch?.let { it.name to it.tier },
            session.uniqueFish.size, session.catchesSinceGoldenFishOrDiamond,
        ) + if (showRecentCatches.value && recentCatches.isNotEmpty()) {
            listOf(HudText.line("Recent", recentCatches.joinToString(", ") { "${it.name} (${it.tier.label.first()})" }, HudText.MUTED))
        } else emptyList()
    }

    private fun sessionPreviewLines(): List<HudLine> {
        val sample = mapOf(Tier.DIAMOND to 1, Tier.GOLD to 1, Tier.SILVER to 3, Tier.BRONZE to 4)
        return sessionLines(9, { sample.getValue(it) }, "Blobfish" to Tier.DIAMOND, 5, 0)
    }

    private fun sessionLines(
        total: Int, catches: (Tier) -> Int, lastCatch: Pair<String, Tier>?, uniqueFish: Int, sinceGoldenOrDiamond: Int,
    ): List<HudLine> = listOf(
        HudText.line("Session total", "$total", HudText.AQUA),
        tierPairLine(Tier.DIAMOND, Tier.GOLD, catches),
        tierPairLine(Tier.SILVER, Tier.BRONZE, catches),
        lastCatchLine(lastCatch),
        HudText.line("Unique species", "$uniqueFish"),
        HudText.line("Since Golden Fish / Diamond", "$sinceGoldenOrDiamond"),
    )

    private fun tierPairLine(first: Tier, second: Tier, catches: (Tier) -> Int): HudLine =
        HudLine(tierCount(first, catches(first)).spans + HudSpan(TIER_GAP, HudText.LABEL) + tierCount(second, catches(second)).spans)

    private fun tierCount(tier: Tier, amount: Int): HudLine =
        HudText.line(settingOptionLabel(tier.label), "$amount", if (amount == 0) HudText.MUTED else tierColor(tier))

    private fun lastCatchLine(lastCatch: Pair<String, Tier>?): HudLine {
        val (name, tier) = lastCatch ?: return HudText.line("Last catch", "-", HudText.MUTED)
        return HudLine(listOf(HudSpan("Last catch: ", HudText.LABEL), HudSpan(name, tierColor(tier)), HudSpan(" (${settingOptionLabel(tier.label)})", HudText.MUTED)))
    }

    private fun tierColor(tier: Tier): Int = when (tier) {
        Tier.BRONZE -> TrophyRarity.BRONZE.color
        Tier.SILVER -> TrophyRarity.SILVER.color
        Tier.GOLD -> TrophyRarity.GOLD.color
        Tier.DIAMOND -> TrophyRarity.DIAMOND.color
    }

    private fun onDiscovery(discovery: TrophyDiscovery) {
        when (discovery.kind) {
            TrophyDiscoveryKind.FROG -> {
                if (frogDiscoveryAlert.value) PopupManager.toast(discovery.details, "frog discovered", HudText.AQUA)
                if (shareFrogDiscovery.value) {
                    ClientFeedback.prefillChat("new trophy frog, click to share", "/pc FROG DISCOVERED! ${discovery.details}")
                }
            }
            TrophyDiscoveryKind.FISH -> {
                if (shareFishDiscovery.value) {
                    ClientFeedback.prefillChat("new trophy fish, click to share", "/pc TROPHY FISH DISCOVERED! ${discovery.details}")
                }
            }
        }
    }

    private fun rarityAlert(name: String, rarity: TrophyRarity): Boolean {
        if (rarity.label !in rarityAlerts.value) return false
        val color = if (rarity == TrophyRarity.DIAMOND) HudText.AQUA else GOLD_POPUP_COLOR
        PopupManager.toast("${rarity.label} $name", accentColor = color, sound = SoundEvents.EXPERIENCE_ORB_PICKUP)
        return true
    }

    private fun caught(catch: TrophyCatch): Boolean {
        val name = "${catch.rarity.label} ${catch.fish.displayName}"
        val active = activeCounts()
        val amount = active?.record(catch)?.also { save() }
        val alerted = if (discoveryAlert.value && amount == 1) {
            PopupManager.toast("New trophy fish", name, GOLD_POPUP_COLOR, sound = SoundEvents.PLAYER_LEVELUP)
            true
        } else rarityAlert(catch.fish.displayName, catch.rarity)
        if (active != null && amount != null && compactChat.value) {
            val total = active.total(catch.fish)
            val message = if (amount == 1) "first $name" else "${TrophyFishLogic.ordinal(amount)} $name"
            ClientFeedback.sendClientMessage("trophy fish: $message ($total total)")
        }
        return alerted
    }

    private fun tooltip(event: TooltipEvent) {
        if (!tooltipCounts.value) return
        val id = SkyBlockItemUtil.metadata(event.stack).id ?: return
        val (fish, _) = TrophyFishLogic.item(id) ?: return
        val active = activeCounts() ?: return
        val line = Component.literal("Caught:").withColor(HudText.GRAY and 0xFFFFFF)
        for (rarity in TrophyRarity.entries) {
            line.append(Component.literal(" ${active.count(fish, rarity)}").withColor(rarity.color and 0xFFFFFF))
        }
        line.append(Component.literal(" (${active.total(fish)} total)").withColor(HudText.GRAY and 0xFFFFFF))
        if (showDiamondPity.value) {
            active.diamondPity(fish)?.let { pity ->
                line.append(Component.literal(" pity $pity/${TrophyFishLogic.DIAMOND_PITY_CAP}").withColor(TrophyRarity.DIAMOND.color and 0xFFFFFF))
            }
        }
        event.lines.add(line)
    }

    private fun syncFromSack(client: Minecraft) {
        val screen = client.gui.screen() as? AbstractContainerScreen<*> ?: return
        if (screen.title.string.trim() != TrophyFishLogic.SACK_MENU) return
        val next = mutableMapOf<TrophyFishType, Map<TrophyRarity, Int>>()
        for (slot in screen.menu.slots) {
            if (slot.container is Inventory || !slot.hasItem()) continue
            val meta = SkyBlockItemUtil.metadata(slot.item)
            val fish = TrophyFishType.fromName(meta.displayName) ?: continue
            val parsed = TrophyFishLogic.parseSackSlot(meta.displayName, meta.lore) ?: continue
            next[fish] = parsed
        }
        if (next.isNotEmpty()) {
            sackCounts.clear()
            sackCounts.putAll(next)
        }
    }

    private fun sackHudLines(): List<HudLine> {
        if (!showSackHud.value || !onTrophyIsland() || sackCounts.isEmpty()) return emptyList()
        if (onlyWhenFishing.value && !FishingSessionState.isFishing()) return emptyList()
        val totals = TrophyRarity.entries.associateWith { rarity -> sackCounts.values.sumOf { it[rarity] ?: 0 } }
        val totalFish = totals.values.sum()
        if (totalFish == 0) return emptyList()
        var magmafish = 0L
        for ((fish, byRarity) in sackCounts) {
            for ((rarity, amount) in byRarity) magmafish += amount.toLong() * TrophyFishLogic.magmafishValue(fish, rarity)
        }
        return listOf(
            HudText.line("Trophy Sack", "$totalFish fish", HudText.AQUA),
            HudLine(TrophyRarity.entries.flatMapIndexed { i, r ->
                val prefix = if (i == 0) "" else "  "
                listOf(HudSpan("$prefix${settingOptionLabel(r.label)}: ", HudText.LABEL), HudSpan("${totals[r] ?: 0}", r.color))
            }),
            HudText.line("Magmafish", formatInteger(magmafish), HudText.COINS),
        )
    }

    private fun sackPreviewLines(): List<HudLine> = listOf(
        HudText.line("Trophy Sack", "42 fish", HudText.AQUA),
        HudLine(listOf(
            HudSpan("Bronze: ", HudText.LABEL), HudSpan("28", TrophyRarity.BRONZE.color),
            HudSpan("  Silver: ", HudText.LABEL), HudSpan("10", TrophyRarity.SILVER.color),
            HudSpan("  Gold: ", HudText.LABEL), HudSpan("3", TrophyRarity.GOLD.color),
            HudSpan("  Diamond: ", HudText.LABEL), HudSpan("1", TrophyRarity.DIAMOND.color),
        )),
        HudText.line("Magmafish", "1,840", HudText.COINS),
    )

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
        if (!profileCounts.value) return null
        val name = profile ?: profiles.tab(GsmMod.skyBlock.tabLines)?.also { profile = it } ?: return null
        val player = Minecraft.getInstance().player ?: return null
        val key = "${player.uuid}/$name"
        if (key == activeKey) return counts
        val profilesOnDisk = loadStored() ?: return null
        activeKey = key
        counts.replace(profilesOnDisk[key].orEmpty())
        sackCounts.clear()
        recentCatches.clear()
        return counts
    }

    private fun loadStored(): MutableMap<String, Map<String, Map<String, Int>>>? {
        stored?.let { return it }
        if (loadFailed) return null
        return try {
            store.load().toMutableMap().also { stored = it }
        } catch (error: Exception) {
            if (error !is IOException && error !is IllegalArgumentException) throw error
            loadFailed = true
            logger.warn("Could not read trophy fish counts", error)
            null
        }
    }

    private fun save() {
        val key = activeKey ?: return
        val profilesOnDisk = stored ?: return
        val next = counts.encode()
        if (next.isEmpty()) profilesOnDisk.remove(key) else profilesOnDisk[key] = next
        try {
            store.save(profilesOnDisk)
        } catch (error: IOException) {
            logger.warn("Could not save trophy fish counts", error)
        }
    }

    private fun hud(preview: Boolean): HudContent? {
        if (preview) return countsContent(previewCounts.map { (fish, amounts) -> countsRow(fish, amounts) })
        if (!showCountsHud.value || !onTrophyIsland()) return null
        if (onlyWhenFishing.value && !FishingSessionState.isFishing()) return null
        val active = activeCounts() ?: return null
        val rows = TrophyFishType.entries.filter { showUncaught.value || active.total(it) > 0 }
        if (rows.isEmpty()) return null
        return countsContent(rows.map { fish ->
            countsRow(
                fish, TrophyRarity.entries.map { active.count(fish, it) },
                if (showDiamondPity.value) active.diamondPity(fish) else null,
            )
        })
    }

    private fun countsContent(rows: List<HudLine>): HudContent = HudContent(listOf(HudText.title("Trophy Fish")) + rows)

    private fun countsRow(fish: TrophyFishType, amounts: List<Int>, diamondPity: Int? = null): HudLine {
        val id = "${fish.itemId}_BRONZE"
        return HudLine(
            listOfNotNull(HudSpan(fish.displayName, HudItems.color(id, HudText.VALUE)), diamondPity?.let { HudSpan(" ($it/600)", HudText.MUTED) }) +
                TrophyRarity.entries.zip(amounts) { rarity, amount -> HudSpan(" $amount", if (amount == 0) HudText.MUTED else rarity.color) },
            HudItems.icon(id),
        )
    }

    private val previewCounts = listOf(
        TrophyFishType.BLOBFISH to listOf(120, 41, 6, 1),
        TrophyFishType.GUSHER to listOf(98, 30, 2, 0),
        TrophyFishType.GOLDEN_FISH to listOf(3, 1, 0, 0),
    )

    private const val ODGER_SCAN_TICKS = 10
    private const val TIER_GAP = "   "
    private const val GOLD_POPUP_COLOR = 0xFFFFAA00.toInt()
}
