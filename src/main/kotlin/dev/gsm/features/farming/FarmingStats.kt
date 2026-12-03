package dev.gsm.features.farming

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
import dev.gsm.features.farming.FarmingStatsLogic.Milestone
import dev.gsm.features.farming.GardenSuiteLogic.Crop
import dev.gsm.ui.hud.HudContent
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.chestSlots
import dev.gsm.util.formatCoins
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs

@GsmFeature
internal object FarmingStats : Feature(
    "farming_stats", "Farming Stats", "crop milestones, fortune and angles",
    Category.FARMING, setOf(SkyBlockIsland.GARDEN),
) {
    private val milestoneHud = hud("crop_milestone", "Crop Milestone", HudBounds(x = 8f, y = 134f), listOf(
        "Wheat 34: 45.2%", "Progress: 22,600/50,000", "Next in: 1h 12m", "Speed: 520,000/h",
    ))
    private val bestCropsHud = hud("best_crops", "Next Crop Milestones", HudBounds(x = -8f, y = 94f, anchor = HudAnchor.TOP_RIGHT), listOf(
        "1. Wheat 34: 1h 12m", "2. Carrot 30: 2h 40m", "3. Potato 29: 5h 3m",
    ))
    private val bestCropCount = slider("best_crop_count", "Crops Shown", 5.0, 1.0..13.0)
    private val fortuneHud = hud("farming_fortune", "Farming Fortune", HudBounds(x = -8f, y = 56f, anchor = HudAnchor.TOP_RIGHT), listOf(
        "Farming Fortune: 1,250", "Wheat Fortune: 210", "Total: 1,460",
    ))
    private val anglesHud = hud("yaw_pitch", "Yaw and Pitch", HudBounds(x = 0f, y = 24f, anchor = HudAnchor.CENTER), listOf(
        "Yaw: 90.00", "Pitch: 0.00", "Wheat angle: 90 / 0",
    ))
    private val angleHints = toggle("angle_hints", "Crop Angle Hints", true)
    private val rareCropsHud = group("Rare Crops") {
        hud("rare_crops", "Rare Crops", HudBounds(x = -8f, y = 142f, anchor = HudAnchor.TOP_RIGHT), listOf("Cropie: 12, 380k", "Squash: 3, 420k", "Total: 800k"))
    }
    private val hideRareCropChat = group("Rare Crops") { toggle("hide_rare_crop_chat", "Hide Rare Crop Chat") }

    private val numbers = NumberFormat.getIntegerInstance(Locale.US)
    private val decimals = NumberFormat.getNumberInstance(Locale.US).apply {
        minimumFractionDigits = 2
        maximumFractionDigits = 2
    }
    private val speeds = FarmingStatsLogic.CropSpeeds()
    private val milestones = FarmingStatsLogic.MilestoneBook()
    private var heldCrop: Crop? = null
    private var lastCrop: Crop? = null
    private var readMenuState: Pair<AbstractContainerScreen<*>, Int>? = null
    private var profileName: String? = null
    private var ticks = 0
    private val rareCrops = linkedMapOf<String, Int>()

    init {
        listen<ClientTickEvent>(GsmMod.events) { tick(it.client) }
        listen<TabListUpdateEvent>(GsmMod.events) {
            GardenProfileStore.observeTab(it.lines)
            observeProfile()
            observeTab(it.lines)
        }
        listen<ChatReceiveCheck>(GsmMod.events) { check ->
            if (hideRareCropChat.value && !check.message.actionbar && FarmingStatsLogic.rareCrop(check.message.plain) != null) check.hide()
        }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar) return@listen
            GardenProfileStore.observeChat(event.plain)
            observeProfile()
            FarmingStatsLogic.rareCrop(event.plain)?.let { rareCrops[it] = (rareCrops[it] ?: 0) + 1 }
        }
        action("reset_rare_crops", "Reset Rare Crops", rareCrops::clear)
        HudManager.registerTextHud(this, rareCropsHud, "Rare crops", ::rareCropLines)
        GsmMod.events.subscribe<WorldChangeEvent> {
            speeds.pause()
            clearTracking()
            GardenProfileStore.worldChanged()
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        HudManager.registerCustomHud(this, milestoneHud) { preview -> if (preview) HudText.lines(milestoneHud.previewLines) else milestoneContent() }
        HudManager.registerCustomHud(this, bestCropsHud) { preview ->
            if (preview) HudText.lines(bestCropsHud.previewLines, "Best crops") else bestCropsContent()
        }
        HudManager.registerCustomHud(this, fortuneHud) { preview -> if (preview) HudText.lines(fortuneHud.previewLines) else fortuneContent() }
        HudManager.registerCustomHud(this, anglesHud, everyFrame = true) { preview -> if (preview) HudText.lines(anglesHud.previewLines) else anglesContent() }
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
        if (ticks++ % SCAN_TICKS != 0) return
        val player = client.player ?: return
        val level = client.level ?: return
        readMilestoneMenu(client.gui.screen() as? AbstractContainerScreen<*>)
        val tool = FarmingTool.read(player.mainHandItem, level.overworldClockTime)
        val crop = tool.crop
        heldCrop = crop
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
        val crop = heldCrop ?: lastCrop ?: return null
        val milestone = milestones[crop]
        val speed = speeds.perHour(crop)
        val lines = buildList {
            if (milestone == null) {
                add(HudText.labelled("${crop.displayName}: open crop milestones"))
            } else {
                add(HudText.labelled("${crop.displayName} ${milestone.tier}: ${progressText(milestone)}"))
                milestone.needed?.let { add(HudText.labelled("Progress: ${numbers.format(milestone.progress)}/${numbers.format(it)}")) }
                timeToNext(milestone, speed)?.let { add(HudText.labelled("Next in: $it")) }
            }
            speed?.let { add(HudText.labelled("Speed: ${numbers.format(it)}/h")) }
        }
        return HudContent(lines)
    }

    private fun rareCropLines(): List<String> {
        if (rareCrops.isEmpty()) return emptyList()
        val prices = GsmMod.prices.snapshot
        var total = 0.0
        return buildList {
            for ((name, count) in rareCrops.entries.sortedByDescending { it.value }) {
                val value = prices.unitPrice(GardenSuiteLogic.bazaarId(name))?.times(count)
                if (value != null) total += value
                add("$name: ${numbers.format(count)}${value?.let { ", ${formatCoins(it)}" }.orEmpty()}")
            }
            if (total > 0) add("Total: ${formatCoins(total)}")
        }
    }

    private fun progressText(milestone: Milestone): String =
        milestone.fraction?.let { "${decimals.format(it * 100)}%" } ?: "max"

    private fun timeToNext(milestone: Milestone, perHour: Double?): String? {
        val remaining = milestone.remaining ?: return null
        val speed = perHour?.takeIf { it > 0 } ?: return null
        return FarmingStatsLogic.span((remaining / speed * 3_600_000).toLong())
    }

    private fun bestCropsContent(): HudContent? {
        val ranked = FarmingStatsLogic.rankByTimeToNext(milestones.all, speeds.all())
            .take(bestCropCount.value.toInt())
        if (ranked.isEmpty()) return null
        val lines = ranked.mapIndexed { index, entry ->
            val tier = milestones[entry.crop]?.tier
            val color = if (entry.crop == heldCrop) HudText.YELLOW else HudText.WHITE
            HudLine(listOf(
                HudSpan("${index + 1}. ${entry.crop.displayName} $tier: ", color),
                HudSpan(FarmingStatsLogic.span(entry.millisToNext), HudText.AQUA),
            ))
        }
        return HudContent(HudText.lines(emptyList(), "Best crops").lines + lines)
    }

    private fun fortuneContent(): HudContent? {
        val tab = GsmMod.skyBlock.tabLines
        val base = GardenSuiteLogic.farmingFortune(tab) ?: GardenSuiteLogic.farmingFortune(GsmMod.skyBlock.scoreboardLines)
        val crop = heldCrop
        val cropFortune = crop?.let { FarmingStatsLogic.cropFortune(tab, it) }
        if (base == null && cropFortune == null) return null
        val lines = buildList {
            base?.let { add(HudText.labelled("Farming Fortune: ${numbers.format(it)}")) }
            if (crop != null && cropFortune != null) {
                add(HudText.labelled("${crop.displayName} Fortune: ${numbers.format(cropFortune)}"))
                if (base != null) add(HudText.labelled("total: ${numbers.format(base + cropFortune)}"))
            }
        }
        return HudContent(lines)
    }

    private fun anglesContent(): HudContent? {
        val crop = heldCrop ?: return null
        val player = Minecraft.getInstance().player ?: return null
        val yaw = FarmingStatsLogic.wrapDegrees(player.yRot)
        val pitch = player.xRot
        val lines = buildList {
            if (!angleHints.value) {
                add(HudText.labelled("Yaw: ${decimals.format(yaw)}"))
                add(HudText.labelled("Pitch: ${decimals.format(pitch)}"))
                return@buildList
            }
            val target = FarmingStatsLogic.optimalAngles(crop)
            val yawOff = FarmingStatsLogic.yawOffset(yaw, target.yaw)
            val pitchOff = pitch - target.pitch
            add(angleLine("Yaw", yaw, yawOff))
            add(angleLine("Pitch", pitch, pitchOff))
            add(HudText.labelled("${crop.displayName} angle: ${angle(target.yaw)} / ${angle(target.pitch)}"))
        }
        return HudContent(lines)
    }

    private fun angleLine(label: String, value: Float, offset: Float): HudLine {
        val color = if (abs(offset) <= ANGLE_TOLERANCE) HudText.GREEN else HudText.RED
        val sign = if (offset > 0) "+" else ""
        return HudLine(listOf(
            HudSpan("$label: ", HudText.GRAY),
            HudSpan(decimals.format(value), HudText.WHITE),
            HudSpan(" ($sign${decimals.format(offset)})", color),
        ))
    }

    private fun angle(value: Float): String = if (value % 1f == 0f) value.toInt().toString() else value.toString()

    private fun clearTracking() {
        milestones.reset()
        heldCrop = null
        lastCrop = null
        readMenuState = null
        ticks = 0
    }

    private fun clear() {
        clearTracking()
        speeds.reset()
        profileName = null
        rareCrops.clear()
    }

    private const val SCAN_TICKS = 5
    private const val ANGLE_TOLERANCE = 0.5f
    private const val MILESTONE_MENU = "Crop Milestones"
}
