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
    private const val UPDATE_INTERVAL = 10

    private val maxSuggestions = slider("max_suggestions", "Suggestions", 10.0, 1.0..25.0)

    private val profiles = ProfileScoped.tracked("accessories") { uuid, profile ->
        val path = GsmPaths.default.run { profileFile(uuid.toString(), profile, "accessories", "accessories", resolveFile(accessoriesFile)) }
        EconomyValue(path, MapSerializer(Int.serializer(), ListSerializer(Owned.serializer())), emptyMap())
    }
    private var accessoryCache: Pair<NeuRepoIndex, Pair<List<AccessoryHelperLogic.Accessory>, Map<String, String>>>? = null
    private var summaryKey: Any? = null
    private var panel: List<Component> = emptyList()
    private var ticks = 0

    init {
        listen<ClientTickEvent>(GsmMod.events) { event ->
            if (++ticks % UPDATE_INTERVAL == 0) update(event.client.gui.screen() as? AbstractContainerScreen<*>)
        }
        listen<ContainerRenderEvent>(GsmMod.events, handler = ::render)
        action("clear", "Clear Saved Accessories") {
            val saved = profiles.writable ?: return@action ClientFeedback.sendClientMessage("profile not detected yet")
            saved.update(emptyMap())
            summaryKey = null
        }
    }

    private fun update(screen: AbstractContainerScreen<*>?) {
        val page = screen?.let { AccessoryHelperLogic.bagPage(it.title.string) }
        val saved = profiles.current
        if (screen == null || page == null || saved == null) {
            panel = emptyList()
            summaryKey = null
            return
        }
        val slots = screen.chestSlots()
        if (slots.any { it.hasItem() }) {
            val items = slots.filter { it.isActive && it.hasItem() }.mapNotNull { slot ->
                val metadata = SkyBlockItemUtil.metadata(slot.item)
                val id = metadata.id ?: return@mapNotNull null
                AccessoryHelperLogic.accessoryRarity(metadata.lore)?.let { Owned(id, it) }
            }
            profiles.writable?.let { it.update(it.current.filterKeys { number -> number <= page.pages } + (page.page to items)) }
        }
        val index = NeuRepo.index ?: return
        val snapshot = GsmMod.prices.currentSnapshot()
        val pages = saved.current
        val key = Triple(index, snapshot.snapshotVersion, pages) to maxSuggestions.value
        if (key == summaryKey) return
        summaryKey = key
        val (accessories, families) = accessories(index)
        val summary = AccessoryHelperLogic.summary(accessories, pages.values.flatten(), families,
            { id -> EconomyPrices.buyCost(snapshot, id) }, maxSuggestions.value.toInt())
        panel = panelLines(summary)
    }

    private fun accessories(index: NeuRepoIndex): Pair<List<AccessoryHelperLogic.Accessory>, Map<String, String>> {
        accessoryCache?.takeIf { it.first === index }?.let { return it.second }
        val value = AccessoryHelperLogic.accessories(index.items.values, index.misc.ignoredTalismans) to
            AccessoryHelperLogic.families(index.misc.talismanUpgrades)
        accessoryCache = index to value
        return value
    }

    private fun panelLines(summary: AccessoryHelperLogic.Summary): List<Component> = buildList {
        add(Component.literal("magical power ").withStyle(ChatFormatting.GRAY)
            .append(Component.literal(formatInteger(summary.magicalPower)).withStyle(ChatFormatting.LIGHT_PURPLE)))
        add(Component.literal("missing ${summary.missingFamilies}").withStyle(ChatFormatting.GRAY))
        if (summary.candidates.isNotEmpty()) add(Component.literal("cheapest mp").withStyle(ChatFormatting.YELLOW))
        for (candidate in summary.candidates) {
            add(Component.literal(candidate.accessory.name).withStyle(ChatFormatting.WHITE)
                .append(Component.literal(" +${candidate.gain}").withStyle(ChatFormatting.LIGHT_PURPLE))
                .append(Component.literal(" ${formatCoins(candidate.price)}").withStyle(ChatFormatting.GOLD))
                .append(Component.literal(" ${formatCoins(candidate.coinsPerPower)}/mp").withStyle(ChatFormatting.DARK_GRAY)))
        }
    }

    private fun render(event: ContainerRenderEvent) {
        if (Minecraft.getInstance().gui.screen() === event.screen) event.drawSidePanel(panel)
    }
}
