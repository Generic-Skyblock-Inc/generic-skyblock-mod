package dev.gsm.features.general.crafthelper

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
import dev.gsm.features.general.SackDisplay
import dev.gsm.features.general.itemlist.RecipeLookup
import dev.gsm.features.general.itemlist.RepoItemStacks
import dev.gsm.features.overlay.StorageOverlay
import dev.gsm.ui.hud.HudContent
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.formatCoins
import net.minecraft.client.Minecraft
import net.minecraft.world.item.ItemStack
import org.slf4j.LoggerFactory
import java.io.IOException
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.roundToInt

@GsmFeature
internal object CraftHelper : Feature(
    "craft_helper", "Craft Helper", "track missing craft materials", Category.GENERAL,
    defaultEnabled = true,
) {
    private const val REFRESH_TICKS = 10
    private const val BOLD = "§l"

    private val display = hud("hud", "craft helper", HudBounds(x = 8f, y = 8f))
    private val countSacks = toggle("count_sacks", "count sacks", true).describedAs("requires sack display")
    private val countStorage = toggle("count_storage", "count storage", true).describedAs("requires storage overlay")
    private val maxRows = slider("max_rows", "max rows", 10.0, 1.0..30.0)

    private val logger = LoggerFactory.getLogger(CraftHelper::class.java)
    private val amounts = NumberFormat.getIntegerInstance(Locale.US)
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
        action("untrack", "stop tracking") { untrack() }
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
        val sackEntries = if (countSacks.value) OwnedItems.sackEntries(index, SackDisplay.storedItems()) else emptySequence()
        return OwnedItems.count(stackEntries + sackEntries)
    }

    private fun hudContent(index: NeuRepoIndex, summary: CraftSummary): HudContent {
        val root = summary.root
        val title = "${RepoItemStacks.displayName(index, root.itemId)} x${amounts.format(root.needed)}"
        val lines = buildList {
            add(HudLine(listOf(HudSpan(BOLD + title, HudText.AQUA))))
            if (summary.done) {
                add(HudLine(listOf(HudSpan("done", HudText.GREEN))))
                return@buildList
            }
            val limit = maxRows.value.roundToInt()
            summary.materials.take(limit).forEach { add(materialLine(RepoItemStacks.displayName(index, it.itemId), it)) }
            val hidden = summary.materials.size - limit
            if (hidden > 0) add(HudLine(listOf(HudSpan("+$hidden more", HudText.GRAY))))
            add(totalLine(summary.total, summary.unpriced))
        }
        return HudContent(lines)
    }

    private fun materialLine(name: String, material: Material): HudLine = HudLine(buildList {
        add(HudSpan("$name ", HudText.GRAY))
        val complete = material.missing == 0L
        add(HudSpan("${amounts.format(material.owned)}/${amounts.format(material.needed)}", if (complete) HudText.GREEN else HudText.RED))
        if (!complete) add(HudSpan(" ${material.cost?.let(::formatCoins) ?: "?"}", HudText.YELLOW))
    })

    private fun totalLine(total: Double, unpriced: Int): HudLine {
        val suffix = if (unpriced > 0) " +$unpriced unpriced" else ""
        return HudLine(listOf(HudSpan("total: ", HudText.GRAY), HudSpan(formatCoins(total) + suffix, HudText.YELLOW)))
    }

    private fun previewContent(): HudContent = HudContent(listOf(
        HudLine(listOf(HudSpan(BOLD + "Hyperion x1", HudText.AQUA))),
        materialLine("Wither Catalyst", Material("WITHER_CATALYST", 24, 3, 600_000.0)),
        materialLine("Necron's Handle", Material("NECRON_HANDLE", 1, 0, 300_000_000.0)),
        materialLine("Enchanted Iron", Material("ENCHANTED_IRON", 640, 640, 500.0)),
        totalLine(312_600_000.0, 0),
    ))
}
