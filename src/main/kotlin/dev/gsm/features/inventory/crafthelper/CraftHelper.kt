package dev.gsm.features.inventory.crafthelper

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.repo.NeuRepo
import dev.gsm.core.repo.NeuRepoIndex
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.hud.Sacks
import dev.gsm.features.inventory.ContainerSearch
import dev.gsm.features.inventory.StorageOverlay
import dev.gsm.features.inventory.itemlist.RecipeLookup
import dev.gsm.features.inventory.itemlist.RepoItemStacks
import dev.gsm.mixin.AbstractContainerScreenAccess
import dev.gsm.ui.hud.HudContent
import dev.gsm.ui.hud.HudItems
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.ClientFeedback
import dev.gsm.util.formatCoins
import dev.gsm.util.formatInteger
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.world.item.ItemStack
import org.slf4j.LoggerFactory
import java.io.IOException
import kotlin.math.roundToInt

@GsmFeature
internal object CraftHelper : Feature(
    "craft_helper", "Craft Helper", "track missing craft materials", Category.INVENTORY,
    defaultEnabled = true,
) {
    private const val REFRESH_TICKS = 10

    private val display = group("HUD") { hud("hud", "Craft Helper", HudBounds(x = 8f, y = 8f)) }
    private val countSacks = group("Inventory Sources") { toggle("count_sacks", "Count Sacks", true).describedAs("requires sacks") }
    private val countStorage = group("Inventory Sources") {
        toggle("count_storage", "Count Storage", true).describedAs("requires storage overlay")
    }
    private val hideCompleted = group("Display") { toggle("hide_completed", "Hide Completed Materials") }
    private val showParentAmount = group("Display") { toggle("show_parent_amount", "Show Intermediate Craft Amounts", true) }
    private val maxRows = group("Display") { slider("max_rows", "Max Rows", 10.0, 1.0..30.0) }
    private val quickSet = group("Display") {
        toggle("quick_set", "Quick Set Hotkey", true).describedAs("press H over a craftable item in a menu to track it")
    }

    private val logger = LoggerFactory.getLogger(CraftHelper::class.java)
    private val store by lazy {
        CraftHelperStore { with(GsmPaths.default) { resolveFile(craftHelperFile) } }.also(::load)
    }
    private var storeWritable = true
    private var summary: CraftSummary? = null
    private val plans = HashMap<TrackedCraft, CraftSummary>()
    private var planIndex: NeuRepoIndex? = null
    var revision = 0L
        private set
    private var ticksSinceRefresh = REFRESH_TICKS

    val tracked: TrackedCraft? get() = store.tracked

    init {
        action("untrack", "Stop Tracking") { untrack() }
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (screen !is AbstractContainerScreen<*>) return@register
            ScreenKeyboardEvents.allowKeyPress(screen).register { _, key ->
                if (!enabled || !quickSet.value || !GsmMod.skyBlock.inSkyBlock) return@register true
                if (ContainerSearch.screenTakesText() || key.key() != InputConstants.KEY_H || key.hasControlDown() || key.hasAltDown()) return@register true
                val hovered = (screen as AbstractContainerScreenAccess).`gsm$getHoveredSlot`()?.item ?: return@register true
                if (hovered.isEmpty) return@register true
                val index = NeuRepo.index ?: return@register true
                val meta = SkyBlockItemUtil.metadata(hovered)
                val resolved = RecipeLookup.resolve(index, meta.marketId, meta.id) ?: return@register true
                if (!canTrack(index, resolved)) return@register true
                val amount = if (key.hasShiftDown()) 64L else 1L
                if (track(resolved, amount)) {
                    ClientFeedback.sendClientMessage("tracking ${RepoItemStacks.displayName(index, resolved)} x$amount")
                    return@register false
                }
                true
            }
        }
        listen<ClientTickEvent>(GsmMod.events) { refresh() }
        HudManager.registerCustomHud(this, display) { preview ->
            when {
                preview -> previewContent()
                !GsmMod.skyBlock.inSkyBlock -> null
                else -> summary?.let { current -> NeuRepo.index?.let { index -> hudContent(index, current) } }
            }
        }
    }

    override fun onDisable() {
        summary = null
        plans.clear()
        planIndex = null
        revision++
    }

    override fun onEnable() {
        ticksSinceRefresh = REFRESH_TICKS
    }

    fun canTrack(index: NeuRepoIndex, itemId: String): Boolean = index.recipesFor(itemId).any(CraftRecipes::expands)

    fun track(itemId: String, amount: Long): Boolean = save(TrackedCraft(itemId, amount.coerceIn(1, TrackedCraft.MAX_AMOUNT)))

    fun untrack() {
        if (tracked != null) save(null)
    }

    fun summarize(index: NeuRepoIndex, itemId: String, amount: Long): CraftSummary {
        if (planIndex !== index) {
            plans.clear()
            planIndex = index
        }
        return plans.getOrPut(TrackedCraft(itemId, amount)) {
            val snapshot = GsmMod.prices.currentSnapshot()
            val price = { id: String -> CraftMaterials.buyPrice(snapshot, id) }
            val root = CraftPlanner(CraftRecipes(index, price)).plan(itemId, amount, owned(index))
            CraftMaterials.summarize(root, price)
        }
    }

    private fun save(next: TrackedCraft?): Boolean {
        val target = store
        if (!storeWritable) return false
        try {
            target.save(next)
        } catch (error: IOException) {
            logger.warn("Could not save tracked craft", error)
            return false
        }
        summary = next?.let { craft -> NeuRepo.index?.let { summarize(it, craft.itemId, craft.amount) } }
        return true
    }

    private fun load(target: CraftHelperStore) {
        try {
            target.load()
        } catch (error: IOException) {
            storeWritable = false
            logger.warn("Could not read tracked craft, not saving it until it loads", error)
        } catch (error: IllegalArgumentException) {
            logger.warn("Tracked craft was corrupt, starting fresh", error)
        }
    }

    private fun refresh() {
        if (++ticksSinceRefresh < REFRESH_TICKS) return
        ticksSinceRefresh = 0
        revision++
        plans.clear()
        if (!GsmMod.skyBlock.inSkyBlock) {
            summary = null
            return
        }
        val target = tracked
        summary = target?.let { craft -> NeuRepo.index?.let { index -> summarize(index, craft.itemId, craft.amount) } }
    }

    private fun owned(index: NeuRepoIndex): Map<String, Long> {
        val inventory = Minecraft.getInstance().player?.inventory
        val stacks = buildList {
            if (inventory != null) for (slot in 0 until inventory.containerSize) add(inventory.getItem(slot))
            if (countStorage.value) addAll(StorageOverlay.cachedItems())
        }
        val stackEntries = stacks.asSequence().filterNot(ItemStack::isEmpty).mapNotNull { stack ->
            val metadata = SkyBlockItemUtil.metadata(stack)
            RecipeLookup.resolve(index, metadata.marketId, metadata.id)?.let { it to stack.count.toLong() }
        }
        val sackEntries = if (countSacks.value) OwnedItems.sackEntries(index, Sacks.storedItems()) else emptySequence()
        return OwnedItems.count(stackEntries + sackEntries)
    }

    private fun hudContent(index: NeuRepoIndex, summary: CraftSummary): HudContent {
        val root = summary.root
        val title = titleLine(RepoItemStacks.displayName(index, root.itemId), root.itemId, root.needed)
        val lines = buildList {
            add(title)
            if (summary.done) {
                add(HudLine(listOf(HudSpan("Done", HudText.GOOD))))
                return@buildList
            }
            val limit = maxRows.value.roundToInt()
            if (showParentAmount.value) {
                val parents = root.children.filter { it.recipe != null && (!hideCompleted.value || !it.have) }
                for (parent in parents.take(3)) {
                    add(HudLine(listOf(
                        HudSpan("Craft ", HudText.AQUA),
                        HudSpan("${RepoItemStacks.displayName(index, parent.itemId)} ", HudItems.color(parent.itemId)),
                        HudSpan("${formatInteger(parent.owned)}/${formatInteger(parent.needed)}", if (parent.have) HudText.GOOD else HudText.WARN),
                    ), HudItems.icon(parent.itemId)))
                }
            }
            val shownMaterials = if (hideCompleted.value) summary.materials.filter { it.missing > 0L } else summary.materials
            shownMaterials.take(limit).forEach { add(materialLine(RepoItemStacks.displayName(index, it.itemId), it)) }
            val hidden = shownMaterials.size - limit
            if (hidden > 0) add(HudLine(listOf(HudSpan("+$hidden more", HudText.MUTED))))
            add(totalLine(summary.total, summary.unpriced))
        }
        return HudContent(lines)
    }

    private fun titleLine(name: String, id: String, amount: Long): HudLine =
        HudLine(HudText.title("$name x${formatInteger(amount)}", HudItems.color(id, HudText.TITLE)).spans, HudItems.icon(id))

    private fun materialLine(name: String, material: Material): HudLine = HudLine(buildList {
        add(HudSpan("$name ", HudItems.color(material.itemId)))
        val complete = material.missing == 0L
        add(HudSpan("${formatInteger(material.owned)}/${formatInteger(material.needed)}", if (complete) HudText.GOOD else HudText.BAD))
        if (!complete) add(HudSpan(" ${material.cost?.let(::formatCoins) ?: "?"}", HudText.COINS))
    }, HudItems.icon(material.itemId))

    private fun totalLine(total: Double, unpriced: Int): HudLine {
        val suffix = if (unpriced > 0) " +$unpriced unpriced" else ""
        return HudLine(listOf(HudSpan("Total: ", HudText.LABEL), HudSpan(formatCoins(total) + suffix, HudText.COINS)))
    }

    private fun previewContent(): HudContent = HudContent(listOf(
        titleLine("Hyperion", "HYPERION", 1),
        materialLine("Wither Catalyst", Material("WITHER_CATALYST", 24, 3, 600_000.0)),
        materialLine("Necron's Handle", Material("NECRON_HANDLE", 1, 0, 300_000_000.0)),
        materialLine("Enchanted Iron", Material("ENCHANTED_IRON", 640, 640, 500.0)),
        totalLine(312_600_000.0, 0),
    ))
}
