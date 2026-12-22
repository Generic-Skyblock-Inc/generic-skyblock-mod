package dev.gsm.features.farming

import dev.gsm.GsmMod
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.ScoreboardUpdateEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.farming.CropMoneyLogic.PriceSource
import dev.gsm.features.farming.GardenSuiteLogic.Crop
import dev.gsm.features.farming.GardenSuiteLogic.JacobContest
import dev.gsm.features.hud.SackParser
import dev.gsm.ui.hud.HudContent
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.ClientFeedback
import dev.gsm.util.formatCoins
import dev.gsm.util.formatDecimal
import dev.gsm.util.formatDuration
import dev.gsm.util.nowMs
import net.fabricmc.fabric.api.event.client.player.ClientPlayerBlockBreakEvents
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.sounds.SoundEvents
import java.util.EnumSet

internal enum class GardenHudLine(val label: String, val shownByDefault: Boolean) {
    VISITORS("Visitors", true),
    NEXT_VISITOR("Next Visitor", true),
    COMPOSTER("Composter", true),
    COMPOSTER_LEVELS("Composter Levels", false),
    SPRAY("Spray", true),
    JACOB_CONTEST("Jacob Contest", true),
    FARMING_FORTUNE("Farming Fortune", true),
    CROP_FORTUNE("Crop Fortune", false),
    CROPS_PER_HOUR("Crops per Hour", true),
    COINS_PER_HOUR("Coins per Hour", true),
    BLOCKS_PER_SECOND("Blocks per Second", true),
    FARMING_SPEED("Farming Speed", true),
    CROP_MONEY("Money per Crop", false),
    GARDEN_LEVEL("Garden Level", false),
    FARMING_WEIGHT("Farming Weight", false),
}

@GsmFeature
internal object GardenHud : Feature(
    "garden_info_hud", "Garden HUD", "one hud with the garden lines you pick",
    Category.FARMING, setOf(SkyBlockIsland.GARDEN), defaultEnabled = true,
) {
    private val gardenHud = hud(
        "garden_hud", "Garden HUD", HudBounds(x = 8f, y = 8f),
        listOf(
            "Visitors: 4/5", "Next Visitor: 01:20", "Composter: 03:50 left", "Jacob: Carrot, 15:14",
            "Medal: Gold, 18,000 target", "Farming Fortune: 810", "Crops/hr: 580,000", "Coins/hr: 5.3M",
            "Blocks/s: 19.8", "Speed: 150, optimal 155",
        ),
    )
    private val lines = multiSelect(
        "lines", "Lines", GardenHudLine.entries.map { it.label },
        GardenHudLine.entries.filter { it.shownByDefault }.mapTo(mutableSetOf()) { it.label },
    )
    private val priceSource = group("Money per Crop") {
        dropdown("price_source", "Price", PriceSource.entries.map { it.label }, PriceSource.SELL_OFFER.label) {
            shows(GardenHudLine.CROP_MONEY)
        }
    }
    private val cropMoneyRows = group("Money per Crop") {
        slider("rows", "Crops Shown", 5.0, 1.0..13.0) { shows(GardenHudLine.CROP_MONEY) }
    }
    private val customSpeeds = group("Farming Speed") {
        text("custom_speeds", "Custom Speeds") { shows(GardenHudLine.FARMING_SPEED) }
            .describedAs("crop and speed for your farm, like melon 400, cactus 464")
    }
    private val speedWarning = group("Farming Speed") {
        toggle("speed_warning", "Wrong Speed Warning") { shows(GardenHudLine.FARMING_SPEED) }.describedAs("only while farming")
    }

    private val farming = GardenSuiteLogic.FarmingSession()
    private val sackCrops = GardenSackCrops()
    private val heldTool = HeldToolSampler()
    private val composterUpgrades = ComposterUpgradeReader()
    private val cropMoney = CropMoneyRanking(
        priceSource = { PriceSource.entries.firstOrNull { it.label == priceSource.value } ?: PriceSource.SELL_OFFER },
        rowsShown = { cropMoneyRows.value.toInt() },
    )
    private val gardenLevel = GardenLevelTracker()
    private val farmingWeight = FarmingWeightTracker()
    private val blocks = BlocksPerSecond()
    private val wrongSpeed = SpeedWarning()
    private var parsedSpeeds = "" to emptyMap<Crop, Int>()
    private var pendingSackHarvest = false
    private var gardenActive = false
    private var tab: GardenSuiteLogic.GardenTab? = null
    private var sidebarSeen = false
    private var contest: JacobContest? = null
    private var sidebarFortune: Double? = null

    init {
        group("Money per Crop") {
            action("reset", "Reset Crop Speeds", { shows(GardenHudLine.CROP_MONEY) }) { cropMoney.forgetSpeeds() }
        }
        group("Farming Weight") {
            action("refresh", "Refresh Weight", { shows(GardenHudLine.FARMING_WEIGHT) }) { farmingWeight.refresh() }
        }
        listen<ScoreboardUpdateEvent>(GsmMod.events) { observeSidebar(it.lines) }
        listen<TabListUpdateEvent>(GsmMod.events) {
            GardenProfileStore.observeTab(it.lines)
            tab = GardenSuiteLogic.tab(it.lines)
        }
        listen<ChatMessageEvent>(GsmMod.events) { event -> if (!event.actionbar) observeChat(event) }
        listen<ContainerRenderEvent>(GsmMod.events) { event ->
            if (shows(GardenHudLine.COMPOSTER_LEVELS)) composterUpgrades.capture(event)
        }
        GsmMod.events.subscribe<ClientTickEvent>(enabledCheck = { enabled }) { tick(it.client) }
        GsmMod.events.subscribe<WorldChangeEvent> {
            cropMoney.saveSpeeds()
            clear()
            GardenProfileStore.worldChanged()
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> {
            cropMoney.saveSpeeds()
            clear()
        }
        ClientPlayerBlockBreakEvents.AFTER.register { level, _, _, state ->
            if (!gardenActive) return@register
            CropBreaks.crop(state, FarmingStatsLogic.isNight(level.overworldClockTime))?.let { blocks.record(nowMs(), it) }
        }
        HudManager.registerCustomHud(this, gardenHud, ::hudContent)
    }

    override fun onEnable() {
        if (!GsmMod.skyBlock.inSkyBlock || GsmMod.skyBlock.island !in islands) return
        val tabLines = GsmMod.skyBlock.tabLines
        GardenProfileStore.observeTab(tabLines)
        tab = GardenSuiteLogic.tab(tabLines)
        observeSidebar(GsmMod.skyBlock.scoreboardLines)
    }

    override fun onDisable() {
        cropMoney.saveSpeeds()
        clear()
    }

    private fun shows(line: GardenHudLine): Boolean = line.label in lines.value

    private fun shownLines(): Set<GardenHudLine> {
        val selected = lines.value
        return GardenHudLine.entries.filterTo(EnumSet.noneOf(GardenHudLine::class.java)) { it.label in selected }
    }

    private fun tick(client: Minecraft) {
        if (!enabled || !GsmMod.skyBlock.inSkyBlock || GsmMod.skyBlock.island !in islands) {
            if (gardenActive) clear()
            return
        }
        if (!gardenActive) {
            gardenActive = true
            if (tab == null) tab = GardenSuiteLogic.tab(GsmMod.skyBlock.tabLines)
            if (!sidebarSeen) observeSidebar(GsmMod.skyBlock.scoreboardLines)
        }
        val shown = shownLines()
        observeHeldTool(client, shown)
        if (GardenHudLine.GARDEN_LEVEL in shown) gardenLevel.readMenu(client) else gardenLevel.clear()
        observeInventory(client)
        if (GardenHudLine.FARMING_SPEED in shown && speedWarning.value) checkSpeed(client)
    }

    private fun checkSpeed(client: Minecraft) {
        val player = client.player ?: return
        val crop = heldTool.current
        val now = nowMs()
        val current = FarmingSpeed.walkSpeed(player)
        val optimal = crop?.let(::optimalSpeed)
        if (!wrongSpeed.check(crop, current, optimal, blocks.farming(now, crop), now)) return
        ClientFeedback.sendTitle("Wrong speed", "$current (optimal $optimal)", ChatFormatting.RED)
        ClientFeedback.playSound(SoundEvents.NOTE_BLOCK_BASS.value())
    }

    private fun optimalSpeed(crop: Crop): Int {
        val text = customSpeeds.value
        if (parsedSpeeds.first != text) parsedSpeeds = text to FarmingSpeed.customSpeeds(text)
        return FarmingSpeed.optimal(crop, parsedSpeeds.second)
    }

    private fun observeHeldTool(client: Minecraft, shown: Set<GardenHudLine>) {
        val tracksMoney = GardenHudLine.CROP_MONEY in shown
        val tracksWeight = GardenHudLine.FARMING_WEIGHT in shown
        if (!tracksMoney) {
            cropMoney.saveSpeeds()
            cropMoney.clear()
        }
        if (!tracksWeight) farmingWeight.clear()
        if (!tracksMoney && !tracksWeight && GardenHudLine.CROP_FORTUNE !in shown && GardenHudLine.FARMING_SPEED !in shown) {
            heldTool.clear()
            return
        }
        val tool = heldTool.sample(client) ?: return
        val now = nowMs()
        if (tracksMoney) cropMoney.observeTool(tool, now)
        if (tracksWeight) client.player?.let { farmingWeight.observeTool(it, tool, now) }
    }

    private fun observeInventory(client: Minecraft) {
        val player = client.player
        val screen = client.gui.screen() as? AbstractContainerScreen<*>
        val now = nowMs()
        val sackReport = pendingSackHarvest
        pendingSackHarvest = false
        if (player == null || screen != null) {
            farming.observeInventory(null, now)
            return
        }
        val counts = buildMap<Crop, Long> {
            for (stack in player.inventory.nonEquipmentItems) {
                if (stack.isEmpty) continue
                val id = SkyBlockItemUtil.metadata(stack).id ?: continue
                val product = GardenSuiteLogic.cropProduct(id) ?: continue
                put(product.crop, (get(product.crop) ?: 0) + stack.count.toLong() * product.units)
            }
        }
        farming.observeInventory(sackCrops.combinedWith(counts), now, sackReport)
    }

    private fun observeSidebar(lines: List<String>) {
        val current = GardenSuiteLogic.jacobContest(lines)
        contest = current
        sidebarFortune = GardenSuiteLogic.farmingFortune(lines)
        sidebarSeen = true
        farming.observeContest(current, nowMs())
    }

    private fun observeChat(event: ChatMessageEvent) {
        GardenProfileStore.observeChat(event.plain)
        if (SackParser.isInventoryTransfer(event.plain)) farming.externalTransfer(nowMs())
        if (SackParser.isSackMessage(event.plain) && sackCrops.observe(SackParser.chatChanges(event.formatted))) {
            pendingSackHarvest = true
        }
        if (shows(GardenHudLine.GARDEN_LEVEL)) gardenLevel.observeChat(event.plain)
        if (shows(GardenHudLine.CROP_MONEY)) cropMoney.observeChat(event.plain)
    }

    private fun hudContent(preview: Boolean): HudContent? {
        val shown = shownLines()
        val content = if (preview) shown.flatMap(::previewLines) else liveLines(shown)
        return content.takeIf { it.isNotEmpty() }?.let(::HudContent)
    }

    private fun liveLines(shown: Set<GardenHudLine>): List<HudLine> {
        val currentTab = tab
        val composter = currentTab?.composter
        val rates by lazy {
            val bazaar = GsmMod.prices.currentSnapshot().bazaar
            farming.rates { bazaar[it]?.sellPrice }
        }
        return shown.flatMap { line ->
            when (line) {
                GardenHudLine.VISITORS -> listOfNotNull(currentTab?.visitors?.let(::visitorsLine))
                GardenHudLine.NEXT_VISITOR -> listOfNotNull(currentTab?.nextVisitor?.let(::nextVisitorLine))
                GardenHudLine.COMPOSTER -> listOfNotNull(composter?.let(ComposterHudLines::status))
                GardenHudLine.COMPOSTER_LEVELS -> composter?.let { ComposterHudLines.levels(it, composterUpgrades.levels()) }.orEmpty()
                GardenHudLine.SPRAY -> listOfNotNull(
                    currentTab?.spray?.takeUnless { Pests.showsSprays }?.let { sprayLine(it.name, formatDuration(it.timeLeftMillis)) },
                )
                GardenHudLine.JACOB_CONTEST -> contest?.let(::contestLines).orEmpty()
                GardenHudLine.FARMING_FORTUNE -> listOfNotNull(farmingFortune()?.let { fortuneLine("Farming Fortune", formatDecimal(it, 2)) })
                GardenHudLine.CROP_FORTUNE -> cropFortuneLines()
                GardenHudLine.CROPS_PER_HOUR -> listOfNotNull(rates?.let { cropsPerHourLine(formatDecimal(it.cropsPerHour, 2)) })
                GardenHudLine.COINS_PER_HOUR -> listOfNotNull(rates?.coinsPerHour?.let { coinsPerHourLine(formatCoins(it)) })
                GardenHudLine.BLOCKS_PER_SECOND -> listOfNotNull(blocks.rate(nowMs())?.let { blocksLine(formatDecimal(it, 1)) })
                GardenHudLine.FARMING_SPEED -> listOfNotNull(farmingSpeedLine())
                GardenHudLine.CROP_MONEY -> cropMoney.lines()
                GardenHudLine.GARDEN_LEVEL -> gardenLevel.lines()
                GardenHudLine.FARMING_WEIGHT -> farmingWeight.lines(heldTool.crop)
            }
        }
    }

    private fun previewLines(line: GardenHudLine): List<HudLine> = when (line) {
        GardenHudLine.VISITORS -> listOf(visitorsLine(4))
        GardenHudLine.NEXT_VISITOR -> listOf(nextVisitorLine("01:20"))
        GardenHudLine.COMPOSTER -> listOf(ComposterHudLines.previewStatus())
        GardenHudLine.COMPOSTER_LEVELS -> ComposterHudLines.previewLevels()
        GardenHudLine.SPRAY -> listOf(sprayLine("Plant Matter", "22:40"))
        GardenHudLine.JACOB_CONTEST -> listOf(jacobLine("Carrot", "15:14"), medalLine(GardenSuiteLogic.JacobMedal("Gold", null, 18_000, null)))
        GardenHudLine.FARMING_FORTUNE -> listOf(fortuneLine("Farming Fortune", "810"))
        GardenHudLine.CROP_FORTUNE -> listOf(fortuneLine("Wheat Fortune", "210"), totalFortuneLine("1,020"))
        GardenHudLine.CROPS_PER_HOUR -> listOf(cropsPerHourLine("580,000"))
        GardenHudLine.COINS_PER_HOUR -> listOf(coinsPerHourLine("5.3M"))
        GardenHudLine.BLOCKS_PER_SECOND -> listOf(blocksLine("19.8"))
        GardenHudLine.FARMING_SPEED -> listOf(speedLine(150, 155))
        GardenHudLine.CROP_MONEY -> cropMoney.previewLines()
        GardenHudLine.GARDEN_LEVEL -> gardenLevel.previewLines()
        GardenHudLine.FARMING_WEIGHT -> farmingWeight.previewLines()
    }

    private fun farmingFortune(): Double? = tab?.farmingFortune ?: sidebarFortune

    private fun cropFortuneLines(): List<HudLine> {
        val crop = heldTool.crop ?: return emptyList()
        val cropFortune = FarmingStatsLogic.cropFortune(GsmMod.skyBlock.tabLines, crop) ?: return emptyList()
        return listOfNotNull(
            fortuneLine("${crop.displayName} Fortune", formatDecimal(cropFortune, 2)),
            farmingFortune()?.let { totalFortuneLine(formatDecimal(it + cropFortune, 2)) },
        )
    }

    private fun contestLines(current: JacobContest): List<HudLine> = buildList {
        add(jacobLine(current.crop.displayName, current.timeLeftMillis?.let(::formatDuration)))
        current.collected?.let { add(HudText.line("Collected", formatDecimal(it, 2))) }
        current.medal?.let { add(medalLine(it)) }
        current.nextMedal?.let { add(nextMedalLine(it)) }
    }

    private fun visitorsLine(visitors: Int): HudLine =
        HudText.line("Visitors", "$visitors/${GardenSuiteLogic.VISITOR_CAPACITY}", HudText.progressColor(visitors, GardenSuiteLogic.VISITOR_CAPACITY))

    private fun nextVisitorLine(time: String): HudLine = HudText.line("Next Visitor", time, HudText.AQUA)

    private fun sprayLine(name: String, time: String): HudLine = HudLine(listOf(
        HudSpan("Spray: ", HudText.LABEL),
        HudSpan(name, HudText.GOOD),
        HudSpan(", ", HudText.LABEL),
        HudSpan(time, HudText.AQUA),
    ))

    private fun jacobLine(crop: String, time: String?): HudLine = HudLine(buildList {
        add(HudSpan("Jacob: ", HudText.LABEL))
        add(HudSpan(crop, JACOB_COLOR))
        time?.let {
            add(HudSpan(", ", HudText.LABEL))
            add(HudSpan(it, HudText.AQUA))
        }
    })

    private fun medalLine(medal: GardenSuiteLogic.JacobMedal): HudLine = HudLine(buildList {
        add(HudSpan("Medal: ", HudText.LABEL))
        add(HudSpan(medal.name, MEDAL_COLORS[medal.name.lowercase()] ?: HudText.MUTED))
        medal.percentile?.let { add(HudSpan(", top ${formatDecimal(it, 2)}%", HudText.VALUE)) }
        medal.target?.let { add(HudSpan(", ${formatDecimal(it, 2)} target", HudText.MUTED)) }
        medal.delta?.let {
            add(HudSpan(", ", HudText.LABEL))
            add(HudSpan("${if (it > 0) "+" else ""}${formatDecimal(it, 2)}", if (it >= 0) HudText.GOOD else HudText.BAD))
        }
    })

    private fun nextMedalLine(medal: GardenSuiteLogic.JacobMedal): HudLine = HudLine(buildList {
        add(HudSpan("Next Medal: ", HudText.LABEL))
        add(HudSpan(medal.name, MEDAL_COLORS[medal.name.lowercase()] ?: HudText.MUTED))
        medal.delta?.let {
            add(HudSpan(", ", HudText.LABEL))
            add(HudSpan("+${formatDecimal(it, 2)}", HudText.VALUE))
        }
    })

    private fun fortuneLine(label: String, fortune: String): HudLine = HudText.line(label, fortune, FORTUNE_COLOR)

    private fun totalFortuneLine(fortune: String): HudLine = HudText.line("Total Fortune", fortune, HudText.GOOD)

    private fun cropsPerHourLine(crops: String): HudLine = HudText.line("Crops/hr", crops)

    private fun coinsPerHourLine(coins: String): HudLine = HudText.line("Coins/hr", coins, HudText.COINS)

    private fun blocksLine(rate: String): HudLine = HudText.line("Blocks/s", rate, HudText.AQUA)

    private fun farmingSpeedLine(): HudLine? {
        val crop = heldTool.crop ?: return null
        val player = Minecraft.getInstance().player ?: return null
        return speedLine(FarmingSpeed.walkSpeed(player), optimalSpeed(crop))
    }

    private fun speedLine(current: Int, optimal: Int): HudLine = HudLine(listOf(
        HudSpan("Speed: ", HudText.LABEL),
        HudSpan(current.toString(), if (current == optimal) HudText.GOOD else HudText.BAD),
        HudSpan(", optimal $optimal", HudText.MUTED),
    ))

    private fun clear() {
        gardenActive = false
        tab = null
        sidebarSeen = false
        contest = null
        sidebarFortune = null
        farming.reset()
        sackCrops.clear()
        pendingSackHarvest = false
        heldTool.clear()
        composterUpgrades.clear()
        cropMoney.clear()
        gardenLevel.clear()
        farmingWeight.clear()
        blocks.clear()
        wrongSpeed.clear()
    }

    private const val JACOB_COLOR = 0xFFFFFF55.toInt()
    private const val FORTUNE_COLOR = 0xFFFFAA00.toInt()
    private val MEDAL_COLORS = mapOf(
        "bronze" to 0xFFFF5555.toInt(),
        "silver" to 0xFFFFFFFF.toInt(),
        "gold" to 0xFFFFAA00.toInt(),
        "platinum" to 0xFF00AAAA.toInt(),
        "diamond" to 0xFF55FFFF.toInt(),
    )
}

internal class GardenSackCrops {
    private val cropChanges = mutableMapOf<Crop, Long>()

    fun observe(changes: List<SackParser.Change>): Boolean {
        var hasCropGain = false
        for ((name, delta) in changes) {
            val product = GardenSuiteLogic.cropProduct(GardenSuiteLogic.bazaarId(name)) ?: continue
            val units = product.units.toLong()
            if (delta < Long.MIN_VALUE / units || delta > Long.MAX_VALUE / units) continue
            val change = delta * units
            val previous = cropChanges[product.crop] ?: 0L
            if (change > 0 && previous > Long.MAX_VALUE - change) continue
            if (change < 0 && previous < Long.MIN_VALUE - change) continue
            cropChanges[product.crop] = previous + change
            if (change > 0) hasCropGain = true
        }
        return hasCropGain
    }

    fun combinedWith(inventory: Map<Crop, Long>): Map<Crop, Long> {
        if (cropChanges.isEmpty()) return inventory
        return inventory.toMutableMap().apply {
            for ((crop, change) in cropChanges) {
                val count = get(crop) ?: 0L
                put(crop, change.coerceAtMost(Long.MAX_VALUE - count) + count)
            }
        }
    }

    fun clear() = cropChanges.clear()
}
