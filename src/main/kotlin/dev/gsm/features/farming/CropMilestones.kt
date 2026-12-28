package dev.gsm.features.farming

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.farming.FarmingStatsLogic.Milestone
import dev.gsm.features.farming.GardenSuiteLogic.Crop
import dev.gsm.ui.hud.HudContent
import dev.gsm.ui.hud.HudItems
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.chestSlots
import dev.gsm.util.formatDecimal
import dev.gsm.util.formatInteger
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen

@GsmFeature
internal object CropMilestones : Feature(
    "crop_milestones", "Crop Milestones", "crop milestone progress and time to the next tier",
    Category.FARMING, setOf(SkyBlockIsland.GARDEN),
) {
    private val showMilestoneHud = toggle("show_milestone_hud", "Crop Milestone HUD", true)
    private val milestoneHud = hud("crop_milestone", "Crop Milestone", HudBounds(x = 8f, y = 134f), listOf(
        "Wheat 34: 45.2%", "Progress: 22,600/50,000", "Next in: 1h 12m", "Speed: 520,000/h",
    ), toggle = showMilestoneHud)
    private val showBestCropsHud = toggle("show_best_crops_hud", "Next Crop Milestones HUD", true)
    private val bestCropsHud = hud("best_crops", "Next Crop Milestones", HudBounds(x = -8f, y = 94f, anchor = HudAnchor.TOP_RIGHT), listOf(
        "1. Wheat 34: 1h 12m", "2. Carrot 30: 2h 40m", "3. Potato 29: 5h 3m",
    ), toggle = showBestCropsHud)
    private val bestCropCount = slider("best_crop_count", "Crops Shown", 5.0, 1.0..13.0) { showBestCropsHud.value }

    private val speeds = FarmingStatsLogic.CropSpeeds()
    private val milestones = FarmingStatsLogic.MilestoneBook()
    private val heldTool = HeldToolSampler()
    private var lastCrop: Crop? = null
    private var readMenuState: Pair<AbstractContainerScreen<*>, Int>? = null
    private var profileName: String? = null

    init {
        listen<ClientTickEvent>(GsmMod.events) { tick(it.client) }
        listen<TabListUpdateEvent>(GsmMod.events) {
            GardenProfileStore.observeTab(it.lines)
            observeProfile()
            observeTab(it.lines)
        }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar) return@listen
            GardenProfileStore.observeChat(event.plain)
            observeProfile()
        }
        GsmMod.events.subscribe<WorldChangeEvent> {
            speeds.pause()
            clearTracking()
            GardenProfileStore.worldChanged()
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        HudManager.registerCustomHud(this, milestoneHud) { preview -> if (preview) milestonePreview() else milestoneContent() }
        HudManager.registerCustomHud(this, bestCropsHud) { preview -> if (preview) bestCropsPreview() else bestCropsContent() }
    }

    override fun onEnable() {
        if (GsmMod.skyBlock.island != SkyBlockIsland.GARDEN) return
        GardenProfileStore.observeTab(GsmMod.skyBlock.tabLines)
        observeProfile()
        observeTab(GsmMod.skyBlock.tabLines)
    }

    override fun onDisable() = clear()

    internal fun cropSpeed(crop: Crop): Double? = speeds.perHour(crop)

    private fun tick(client: Minecraft) {
        val tool = heldTool.sample(client) ?: return
        readMilestoneMenu(client.gui.screen() as? AbstractContainerScreen<*>)
        val crop = tool.crop
        if (crop != null) lastCrop = crop
        val gain = speeds.observe(tool, nowMs())
        if (crop != null && gain > 0) thresholds(crop)?.let { milestones.add(crop, gain, it) }
    }

    private fun observeProfile() {
        val profile = GardenProfileStore.profileName ?: return
        if (profileName != null && profileName != profile) clear()
        profileName = profile
    }

    private fun observeTab(lines: List<String>) {
        for (entry in FarmingStatsLogic.tabMilestones(lines)) {
            thresholds(entry.crop)?.let { milestones.observeTab(entry, it) }
        }
    }

    private fun readMilestoneMenu(screen: AbstractContainerScreen<*>?) {
        if (screen == null || screen.title.string != MILESTONE_MENU) {
            readMenuState = null
            return
        }
        val state = screen to screen.menu.stateId
        if (state == readMenuState) return
        readMenuState = state
        for (slot in screen.chestSlots()) {
            if (slot.item.isEmpty) continue
            val entry = FarmingStatsLogic.menuMilestone(SkyBlockItemUtil.metadata(slot.item).lore) ?: continue
            thresholds(entry.crop)?.let { milestones.observeTotal(entry.crop, entry.total, it) }
        }
    }

    private fun thresholds(crop: Crop): List<Long>? = GardenRepo.data?.milestones?.get(crop)

    private fun milestoneContent(): HudContent? {
        if (!showMilestoneHud.value) return null
        val crop = heldTool.crop ?: lastCrop ?: return null
        val milestone = milestones[crop]
        val speed = speeds.perHour(crop)
        val lines = buildList {
            if (milestone == null) {
                add(HudText.line(crop.displayName, "open crop milestones", HudText.WARN))
            } else {
                add(tierLine("${crop.displayName} ${milestone.tier}", progressText(milestone), milestone.fraction == null))
                milestone.needed?.let { add(progressLine(formatInteger(milestone.progress), formatInteger(it))) }
                timeToNext(milestone, speed)?.let { add(nextInLine(it)) }
            }
            speed?.let { add(speedLine(formatInteger(it))) }
        }
        return HudContent(lines)
    }

    private fun milestonePreview(): HudContent = HudContent(listOf(
        tierLine("Wheat 34", "45.2%", maxed = false),
        progressLine("22,600", "50,000"),
        nextInLine("1h 12m"),
        speedLine("520,000"),
    ))

    private fun tierLine(cropTier: String, progress: String, maxed: Boolean): HudLine =
        HudText.line(cropTier, progress, if (maxed) HudText.GOOD else HudText.WARN)

    private fun progressLine(progress: String, needed: String): HudLine = HudLine(listOf(
        HudSpan("Progress: ", HudText.LABEL),
        HudSpan(progress, HudText.WARN),
        HudSpan("/$needed", HudText.VALUE),
    ))

    private fun nextInLine(time: String): HudLine = HudText.line("Next in", time, HudText.AQUA)

    private fun speedLine(perHour: String): HudLine = HudLine(listOf(
        HudSpan("Speed: ", HudText.LABEL),
        HudSpan(perHour, HudText.VALUE),
        HudSpan("/h", HudText.MUTED),
    ))

    private fun progressText(milestone: Milestone): String =
        milestone.fraction?.let { "${formatDecimal(it * 100, 2, 2)}%" } ?: "max"

    private fun timeToNext(milestone: Milestone, perHour: Double?): String? {
        val remaining = milestone.remaining ?: return null
        val speed = perHour?.takeIf { it > 0 } ?: return null
        return FarmingStatsLogic.span((remaining / speed * 3_600_000).toLong())
    }

    private fun bestCropsContent(): HudContent? {
        if (!showBestCropsHud.value) return null
        val ranked = FarmingStatsLogic.rankByTimeToNext(milestones.all, speeds.all())
            .take(bestCropCount.value.toInt())
        if (ranked.isEmpty()) return null
        val lines = ranked.mapIndexed { index, entry ->
            val tier = milestones[entry.crop]?.tier
            bestCropLine(index + 1, entry.crop, tier, FarmingStatsLogic.span(entry.millisToNext), entry.crop == heldTool.crop)
        }
        return HudContent(listOf(HudText.title(BEST_CROPS_TITLE)) + lines)
    }

    private fun bestCropsPreview(): HudContent = HudContent(listOf(
        HudText.title(BEST_CROPS_TITLE),
        bestCropLine(1, Crop.WHEAT, 34, "1h 12m", held = true),
        bestCropLine(2, Crop.CARROT, 30, "2h 40m", held = false),
        bestCropLine(3, Crop.POTATO, 29, "5h 3m", held = false),
    ))

    private fun bestCropLine(rank: Int, crop: Crop, tier: Int?, time: String, held: Boolean): HudLine = HudLine(listOf(
        HudSpan("$rank. ", HudText.MUTED),
        HudSpan("${crop.displayName} $tier: ", if (held) HudText.VALUE else HudText.LABEL),
        HudSpan(time, HudText.AQUA),
    ), HudItems.icon(crop.marketId))

    private fun clearTracking() {
        heldTool.clear()
        lastCrop = null
        readMenuState = null
    }

    private fun clear() {
        milestones.reset()
        clearTracking()
        speeds.reset()
        profileName = null
    }

    private const val MILESTONE_MENU = "Crop Milestones"
    private const val BEST_CROPS_TITLE = "Best crops"
}
