package dev.gsm.features.economy

import dev.gsm.GsmMod
import dev.gsm.core.audio.GsmAudio
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.repo.NeuRepo
import dev.gsm.core.repo.NeuRepoIndex
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.economy.AccessoryHelperLogic.Owned
import dev.gsm.features.inventory.ProfileScoped
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ContainerPanelBounds
import dev.gsm.util.captureOverlayLeftClick
import dev.gsm.util.chestSlots
import dev.gsm.util.drawSideButton
import dev.gsm.util.drawSidePanel
import dev.gsm.util.formatCoins
import dev.gsm.util.formatInteger
import dev.gsm.util.highlightSlot
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.network.chat.Component
import net.minecraft.sounds.SoundEvents

@GsmFeature
internal object AccessoryHelper : Feature(
    "accessory_helper", "Accessories", "magical power and cheapest missing accessories", Category.ECONOMY,
) {
    private const val DUPLICATE_COLOR = 0xFF5555
    private const val SUPERSEDED_COLOR = 0xFFAA00
    private const val RECOMB_COLOR = 0x55FFFF
    private const val RECOMBOBULATOR = "RECOMBOBULATOR_3000"
    private const val SHOW_MISSING = "Missing Accessories"
    private const val SHOW_RECOMBS = "Missing Recombs"

    private val show = dropdown("show", "Show", listOf(SHOW_MISSING, SHOW_RECOMBS), SHOW_MISSING)
    private val maxSuggestions = slider("max_suggestions", "Suggestions", 10.0, 1.0..25.0)

    private class AccessoryData(
        val accessories: List<AccessoryHelperLogic.Accessory>,
        val families: Map<String, String>,
        val ranks: Map<String, Int>,
    )

    private val profiles = ProfileScoped.tracked("accessories") { uuid, profile ->
        val path = GsmPaths.default.run { profileFile(uuid.toString(), profile, "accessories", "accessories", resolveFile(accessoriesFile)) }
        EconomyValue(path, MapSerializer(Int.serializer(), ListSerializer(Owned.serializer())), emptyMap())
    }
    private var accessoryCache: Pair<NeuRepoIndex, AccessoryData>? = null
    private var bagPages: Pair<EconomyValue<*>, Int>? = null
    private var summaryKey: Any? = null
    private var panel: List<Component> = emptyList()
    private var slotIssues: Map<Owned, AccessoryHelperLogic.SlotIssue> = emptyMap()
    private var missingRecombs: Set<Owned> = emptySet()
    private var showButton: ContainerPanelBounds? = null

    init {
        listen<ClientTickEvent>(GsmMod.events) { event ->
            update(event.client.gui.screen() as? AbstractContainerScreen<*>)
        }
        listen<ContainerRenderEvent>(GsmMod.events, handler = ::render)
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (screen is AbstractContainerScreen<*> && AccessoryHelperLogic.bagPage(screen.title.string) != null) {
                captureOverlayLeftClick(screen) { x, y -> switchList(screen, x, y) }
            }
        }
        action("clear", "Clear Saved Accessories") {
            val saved = profiles.writable ?: return@action ClientFeedback.sendClientMessage("profile not detected yet")
            saved.update(emptyMap())
            summaryKey = null
        }
    }

    override fun onDisable() {
        clearPanel()
    }

    private fun switchList(screen: AbstractContainerScreen<*>, x: Int, y: Int): Boolean {
        if (showButton?.contains(x, y) != true) return false
        show.value = if (show.value == SHOW_RECOMBS) SHOW_MISSING else SHOW_RECOMBS
        GsmAudio.playUi(SoundEvents.UI_BUTTON_CLICK.value(), 0.25f, 1f)
        update(screen)
        return true
    }

    private fun clearPanel() {
        panel = emptyList()
        showButton = null
        slotIssues = emptyMap()
        missingRecombs = emptySet()
        summaryKey = null
    }

    private fun owned(item: SkyBlockItemUtil.Metadata): Owned? {
        val id = item.id ?: return null
        return AccessoryHelperLogic.accessoryRarity(item.lore)?.let { Owned(id, it, item.recombobulated) }
    }

    private fun update(screen: AbstractContainerScreen<*>?) {
        val page = screen?.let { AccessoryHelperLogic.bagPage(it.title.string) }
        val saved = profiles.current
        if (screen == null || page == null || saved == null) {
            clearPanel()
            return
        }
        val slots = screen.chestSlots()
        if (slots.takeLast(9).none { it.hasItem() }) return
        val metadata = slots.filter { it.isActive && it.hasItem() }.map { SkyBlockItemUtil.metadata(it.item) }
        if (metadata.none { AccessoryHelperLogic.isActiveSearch(it.displayName, it.lore) }) {
            val items = metadata.mapNotNull(::owned)
            profiles.writable?.let { it.update(it.current.filterKeys { number -> number <= page.pages } + (page.page to items)) }
            bagPages = saved to page.pages
        }
        val totalPages = bagPages?.takeIf { it.first === saved }?.second
        val shownPower = metadata.firstNotNullOfOrNull { AccessoryHelperLogic.shownPower(it.lore) }
        val index = NeuRepo.index ?: return
        val snapshot = GsmMod.prices.currentSnapshot()
        val pages = saved.current
        val itemMeta = NeuRepo.hypixelItemMeta.value
        val key = listOf(index, itemMeta, snapshot.snapshotVersion, pages, show.value, maxSuggestions.value, totalPages, shownPower)
        if (key == summaryKey) return
        summaryKey = key
        val data = accessories(index)
        val owned = pages.values.flatten()
        val summary = AccessoryHelperLogic.summary(data.accessories, owned, data.families,
            { id -> EconomyPrices.buyCost(snapshot, id) }, maxSuggestions.value.toInt())
        slotIssues = AccessoryHelperLogic.slotIssues(owned, data.families, data.ranks)
        val magicalPower = shownPower ?: summary.magicalPower
        if (show.value == SHOW_RECOMBS) {
            val recombs = AccessoryHelperLogic.missingRecombs(pages, data.families, data.ranks) { itemMeta?.canRecombobulate(it) ?: true }
            missingRecombs = recombs.mapTo(HashSet()) { it.owned }
            val savedPages = pages.filterValues { items -> items.none { it.recombobulated == null } }.keys
            panel = panelLines(magicalPower, savedPages, totalPages, "recombs") {
                addRecombs(recombs, EconomyPrices.buyCost(snapshot, RECOMBOBULATOR)) { index.item(it)?.plainName ?: it }
            }
        } else {
            missingRecombs = emptySet()
            panel = panelLines(magicalPower, pages.keys, totalPages, "missing") { addMissing(summary) }
        }
    }

    private fun accessories(index: NeuRepoIndex): AccessoryData {
        accessoryCache?.takeIf { it.first === index }?.let { return it.second }
        val accessories = AccessoryHelperLogic.accessories(index.items.values, index.misc.ignoredTalismans)
        val upgrades = AccessoryHelperLogic.upgrades(index.misc.talismanUpgrades, index.recipes, accessories)
        val value = AccessoryData(accessories, AccessoryHelperLogic.families(upgrades), AccessoryHelperLogic.tierRanks(upgrades))
        accessoryCache = index to value
        return value
    }

    private fun panelLines(
        magicalPower: Int, savedPages: Set<Int>, totalPages: Int?, content: String, addContent: MutableList<Component>.() -> Unit,
    ): List<Component> = buildList {
        add(Component.literal("Magical Power ").withStyle(ChatFormatting.GRAY)
            .append(Component.literal(formatInteger(magicalPower)).withStyle(ChatFormatting.LIGHT_PURPLE)))
        if (totalPages == null) {
            add(Component.literal("Clear the search to see $content").withStyle(ChatFormatting.GRAY))
            return@buildList
        }
        val scannedPages = savedPages.count { it in 1..totalPages }
        if (scannedPages < totalPages) {
            add(Component.literal("Scanned $scannedPages/$totalPages pages").withStyle(ChatFormatting.YELLOW))
            add(Component.literal("Open every page to see $content").withStyle(ChatFormatting.GRAY))
            return@buildList
        }
        addContent()
    }

    private fun MutableList<Component>.addRecombs(
        recombs: List<AccessoryHelperLogic.MissingRecomb>, recombPrice: Double?, name: (String) -> String,
    ) {
        add(Component.literal("Missing Recombs ${recombs.size}").withStyle(ChatFormatting.GRAY))
        if (recombs.isEmpty()) return
        val total = Component.literal("Recomb All").withStyle(ChatFormatting.YELLOW)
            .append(Component.literal(" +${recombs.sumOf { it.gain }}").withStyle(ChatFormatting.LIGHT_PURPLE))
        if (recombPrice != null) {
            total.append(Component.literal(" ${formatCoins(recombPrice * recombs.size)}").withStyle(ChatFormatting.GOLD))
        }
        add(total)
        for (recomb in recombs.take(maxSuggestions.value.toInt())) {
            add(Component.literal(name(recomb.owned.id)).withStyle(ChatFormatting.WHITE)
                .append(Component.literal(" +${recomb.gain}").withStyle(ChatFormatting.LIGHT_PURPLE))
                .append(Component.literal(" page ${recomb.page}").withStyle(ChatFormatting.DARK_GRAY)))
        }
    }

    private fun MutableList<Component>.addMissing(summary: AccessoryHelperLogic.Summary) {
        add(Component.literal("Missing ${summary.missingFamilies}").withStyle(ChatFormatting.GRAY))
        if (summary.candidates.isNotEmpty()) add(Component.literal("Cheapest MP").withStyle(ChatFormatting.YELLOW))
        for (candidate in summary.candidates) {
            add(Component.literal(candidate.accessory.name).withStyle(ChatFormatting.WHITE)
                .append(Component.literal(" +${candidate.gain}").withStyle(ChatFormatting.LIGHT_PURPLE))
                .append(Component.literal(" ${formatCoins(candidate.price)}").withStyle(ChatFormatting.GOLD))
                .append(Component.literal(" ${formatCoins(candidate.coinsPerPower)}/mp").withStyle(ChatFormatting.DARK_GRAY)))
        }
    }

    private fun render(event: ContainerRenderEvent) {
        if (Minecraft.getInstance().gui.screen() !== event.screen || AccessoryHelperLogic.bagPage(event.screen.title.string) == null) return
        if (slotIssues.isNotEmpty() || missingRecombs.isNotEmpty()) {
            for (slot in event.screen.chestSlots()) {
                if (!slot.isActive || !slot.hasItem()) continue
                val owned = owned(SkyBlockItemUtil.metadata(slot.item)) ?: continue
                val color = when (slotIssues[owned]) {
                    AccessoryHelperLogic.SlotIssue.DUPLICATE -> DUPLICATE_COLOR
                    AccessoryHelperLogic.SlotIssue.SUPERSEDED -> SUPERSEDED_COLOR
                    null -> if (owned in missingRecombs) RECOMB_COLOR else continue
                }
                event.highlightSlot(slot, color)
            }
        }
        showButton = if (panel.isEmpty()) null
        else event.drawSideButton(if (show.value == SHOW_RECOMBS) "Show Missing" else "Show Recombs")
        event.drawSidePanel(panel)
    }
}
