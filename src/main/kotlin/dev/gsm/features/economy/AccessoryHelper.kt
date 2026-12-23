package dev.gsm.features.economy

import dev.gsm.GsmMod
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
import dev.gsm.util.chestSlots
import dev.gsm.util.drawSidePanel
import dev.gsm.util.formatCoins
import dev.gsm.util.formatInteger
import dev.gsm.util.highlightSlot
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.network.chat.Component

@GsmFeature
internal object AccessoryHelper : Feature(
    "accessory_helper", "Accessories", "magical power and cheapest missing accessories", Category.ECONOMY,
) {
    private const val DUPLICATE_COLOR = 0xFF5555
    private const val SUPERSEDED_COLOR = 0xFFAA00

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
    private var summaryKey: Any? = null
    private var panel: List<Component> = emptyList()
    private var slotIssues: Map<Owned, AccessoryHelperLogic.SlotIssue> = emptyMap()

    init {
        listen<ClientTickEvent>(GsmMod.events) { event ->
            update(event.client.gui.screen() as? AbstractContainerScreen<*>)
        }
        listen<ContainerRenderEvent>(GsmMod.events, handler = ::render)
        action("clear", "Clear Saved Accessories") {
            val saved = profiles.writable ?: return@action ClientFeedback.sendClientMessage("profile not detected yet")
            saved.update(emptyMap())
            summaryKey = null
        }
    }

    override fun onDisable() {
        panel = emptyList()
        slotIssues = emptyMap()
        summaryKey = null
    }

    private fun update(screen: AbstractContainerScreen<*>?) {
        val page = screen?.let { AccessoryHelperLogic.bagPage(it.title.string) }
        val saved = profiles.current
        if (screen == null || page == null || saved == null) {
            panel = emptyList()
            slotIssues = emptyMap()
            summaryKey = null
            return
        }
        val slots = screen.chestSlots()
        if (slots.none { it.hasItem() }) return
        val metadata = slots.filter { it.isActive && it.hasItem() }.map { SkyBlockItemUtil.metadata(it.item) }
        val items = metadata.mapNotNull { item ->
            val id = item.id ?: return@mapNotNull null
            AccessoryHelperLogic.accessoryRarity(item.lore)?.let { Owned(id, it) }
        }
        profiles.writable?.let { it.update(it.current.filterKeys { number -> number <= page.pages } + (page.page to items)) }
        val shownPower = metadata.firstNotNullOfOrNull { AccessoryHelperLogic.shownPower(it.lore) }
        val index = NeuRepo.index ?: return
        val snapshot = GsmMod.prices.currentSnapshot()
        val pages = saved.current
        val key = Triple(index, snapshot.snapshotVersion, pages) to Triple(maxSuggestions.value, page.pages, shownPower)
        if (key == summaryKey) return
        summaryKey = key
        val data = accessories(index)
        val owned = pages.values.flatten()
        val summary = AccessoryHelperLogic.summary(data.accessories, owned, data.families,
            { id -> EconomyPrices.buyCost(snapshot, id) }, maxSuggestions.value.toInt())
        slotIssues = AccessoryHelperLogic.slotIssues(owned, data.families, data.ranks)
        val scannedPages = pages.keys.count { it in 1..page.pages }
        panel = panelLines(summary, shownPower ?: summary.magicalPower, scannedPages, page.pages)
    }

    private fun accessories(index: NeuRepoIndex): AccessoryData {
        accessoryCache?.takeIf { it.first === index }?.let { return it.second }
        val value = AccessoryData(
            AccessoryHelperLogic.accessories(index.items.values, index.misc.ignoredTalismans),
            AccessoryHelperLogic.families(index.misc.talismanUpgrades),
            AccessoryHelperLogic.tierRanks(index.misc.talismanUpgrades),
        )
        accessoryCache = index to value
        return value
    }

    private fun panelLines(
        summary: AccessoryHelperLogic.Summary, magicalPower: Int, scannedPages: Int, totalPages: Int,
    ): List<Component> = buildList {
        add(Component.literal("Magical Power ").withStyle(ChatFormatting.GRAY)
            .append(Component.literal(formatInteger(magicalPower)).withStyle(ChatFormatting.LIGHT_PURPLE)))
        if (scannedPages < totalPages) {
            add(Component.literal("Scanned $scannedPages/$totalPages pages").withStyle(ChatFormatting.YELLOW))
        }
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
        if (slotIssues.isNotEmpty()) {
            for (slot in event.screen.chestSlots()) {
                if (!slot.isActive || !slot.hasItem()) continue
                val metadata = SkyBlockItemUtil.metadata(slot.item)
                val id = metadata.id ?: continue
                val rarity = AccessoryHelperLogic.accessoryRarity(metadata.lore) ?: continue
                val issue = slotIssues[Owned(id, rarity)] ?: continue
                val color = when (issue) {
                    AccessoryHelperLogic.SlotIssue.DUPLICATE -> DUPLICATE_COLOR
                    AccessoryHelperLogic.SlotIssue.SUPERSEDED -> SUPERSEDED_COLOR
                }
                event.highlightSlot(slot, color)
            }
        }
        event.drawSidePanel(panel)
    }
}
