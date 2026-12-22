package dev.gsm.features.foraging

import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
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
import dev.gsm.features.inventory.StorageProfileSelector
import dev.gsm.ui.hud.HudManager
import dev.gsm.util.chestSlots
import dev.gsm.util.nowMs
import dev.gsm.util.slotStack
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.network.chat.Component
import net.minecraft.world.item.ItemStack
import org.slf4j.LoggerFactory
import java.io.IOException

@GsmFeature
internal object HuntingTracker : Feature(
    "hunting_tracker", "Hunting Tracker", "shard tracker, safari checklist and attribute info", Category.FORAGING,
    defaultEnabled = true,
) {
    private val shardTracker = group("Shard Tracker") { toggle("shard_tracker", "Track Shard Drops", true) }
    private val shardRows = group("Shard Tracker") { slider("shard_rows", "Shard Rows", 5.0, 0.0..20.0) { shardTracker.value } }
    private val shardHud = group("Shard Tracker") {
        hud("shard_hud", "Shard Tracker", HudBounds(x = -8f, y = 12f, anchor = HudAnchor.TOP_RIGHT), listOf(
            "Bluebird: 14 (42K)", "Parakeet: 6 (31K)", "Shards: 20 (96/hr)", "Profit: 73K (350K/hr)",
        ), toggle = shardTracker)
    }
    private val safariChecklist = group("Safari") { toggle("safari_checklist", "Safari Shard Checklist", true) }
    private val safariHud = group("Safari") {
        hud("safari_hud", "Safari Shards", HudBounds(x = 8f, y = 134f), listOf(
            "Cavern: 7/9", "  Rockmite: 4/10 (18 to max)", "  Gemzie: ?", "Forest: 9/9",
        ), toggle = safariChecklist)
    }
    private val attributeTooltip = group("Tooltips") { toggle("attribute_tooltip", "Attribute Tooltips", true) }

    private val logger = LoggerFactory.getLogger("GSM Hunting Tracker")
    private val store by lazy { ShardProgressStore(GsmPaths.default.run { resolveFile(shardProgressFile) }) }
    private val profiles = StorageProfileSelector()
    private val session = ShardSession()
    private val progress = mutableMapOf<String, ShardProgress>()
    private var stored: MutableMap<String, Map<String, ShardProgress>>? = null
    private var profile: String? = null
    private var activeKey: String? = null
    private var dirty = false
    private var ticks = 0
    private var pendingFusion: ShardFusion? = null

    init {
        group("Shard Tracker") { action("reset_shards", "Reset Shard Tracker", { shardTracker.value }) { session.reset() } }
        GsmMod.events.subscribe<ChatMessageEvent>(enabledCheck = { enabled }) { event ->
            if (!event.actionbar && GsmMod.skyBlock.onHypixel) profiles.chat(event.plain)?.let(::changeProfile)
        }
        GsmMod.events.subscribe<TabListUpdateEvent>(enabledCheck = { enabled }) { event ->
            profiles.tab(event.lines)?.let(::changeProfile)
        }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (!event.actionbar && GsmMod.skyBlock.inSkyBlock) onChat(event.plain)
        }
        listen<ClientTickEvent>(GsmMod.events) { tick(it.client) }
        listen<TooltipEvent>(GsmMod.events, handler = ::tooltip)
        GsmMod.events.subscribe<WorldChangeEvent> {
            flush()
            profiles.worldChanged()
            session.pause(nowMs())
            pendingFusion = null
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> {
            flush()
            profiles.worldChanged()
            session.reset()
            profile = null
            activeKey = null
            progress.clear()
            pendingFusion = null
        }
        HudManager.registerLineHud(this, shardHud, "Shard Tracker", preview = { ShardSession.previewLines() }) {
            if (shardTracker.value && GsmMod.skyBlock.inSkyBlock && session.recentlyActive(nowMs())) {
                session.hudLines(shardRows.value.toInt(), ::sellPrice)
            } else emptyList()
        }
        HudManager.registerLineHud(
            this, safariHud, "Safari Shards", islands = setOf(SkyBlockIsland.CRITTER_SAFARI), preview = SafariChecklist::previewLines,
        ) {
            if (safariChecklist.value && GsmMod.skyBlock.island == SkyBlockIsland.CRITTER_SAFARI) {
                activeProgress()?.let(SafariChecklist::lines).orEmpty()
            } else emptyList()
        }
    }

    override fun onDisable() {
        session.pause(nowMs())
        pendingFusion = null
        flush()
    }

    private fun onChat(line: String) {
        ShardChat.gain(line)?.let { gain ->
            if (shardTracker.value) session.record(gain, nowMs())
            val fusion = pendingFusion.takeIf { gain.source == ShardSource.FUSION }
            if (gain.source == ShardSource.FUSION) pendingFusion = null
            if (gain.source.addsToBox && activeProgress()?.applyShardBoxGain(gain, fusion) == true) dirty = true
            return
        }
        ShardChat.syphon(line)?.let(::syphoned)
    }

    private fun syphoned(syphon: ShardSyphon) {
        val active = activeProgress() ?: return
        val (shard, current) = active.entries.firstOrNull { it.value.ability == syphon.ability } ?: return
        active[shard] = current.copy(
            level = syphon.level.coerceIn(0, ShardMath.MAX_LEVEL),
            toNext = syphon.toNext,
            owned = current.owned?.let { (it - syphon.amount).coerceAtLeast(0) },
        )
        dirty = true
    }

    private fun tick(client: Minecraft) {
        val screen = client.gui.screen() as? AbstractContainerScreen<*>
        if (GsmMod.skyBlock.inSkyBlock && screen != null && screen.title.string == HuntingLogic.CONFIRM_FUSION_TITLE) {
            pendingFusion = readFusion(screen)
        }
        if (++ticks % MENU_SCAN_TICKS != 0) return
        if (GsmMod.skyBlock.inSkyBlock) {
            if (shardTracker.value) session.tick(nowMs()) else session.pause(nowMs())
            if (screen != null) readMenu(screen)
        } else session.pause(nowMs())
        if (dirty && ticks % SAVE_TICKS == 0) flush()
    }

    private fun readFusion(screen: AbstractContainerScreen<*>): ShardFusion? {
        val first = SkyBlockItemUtil.metadata(screen.slotStack(FUSION_FIRST_INPUT))
        val second = SkyBlockItemUtil.metadata(screen.slotStack(FUSION_SECOND_INPUT))
        val output = screen.slotStack(FUSION_OUTPUT)
        if (output.isEmpty) return null
        return ShardFusion(
            ShardParser.shardNameOf(SkyBlockItemUtil.metadata(output).displayName) ?: return null,
            ShardParser.fusionInput(first.displayName, first.lore) ?: return null,
            ShardParser.fusionInput(second.displayName, second.lore) ?: return null,
        )
    }

    private fun readMenu(screen: AbstractContainerScreen<*>) {
        val title = screen.title.string
        val parse: (String, List<String>) -> ShardInfo? = when {
            HuntingLogic.huntingBoxTitle.matches(title) -> ShardParser::huntingBox
            HuntingLogic.attributeMenuTitle.matches(title) -> ShardParser::attributeMenu
            else -> return
        }
        val active = activeProgress() ?: return
        for (slot in screen.chestSlots()) {
            if (!slot.hasItem()) continue
            val item = SkyBlockItemUtil.metadata(slot.item)
            val info = parse(item.displayName, item.lore) ?: continue
            val updated = active[info.name]?.updatedWith(info.progress) ?: info.progress
            if (active.put(info.name, updated) != updated) dirty = true
        }
    }

    private fun tooltip(event: TooltipEvent) {
        if (!attributeTooltip.value || !GsmMod.skyBlock.inSkyBlock) return
        val lines = attributeLines(event.stack) ?: return
        event.lines.add(Component.empty())
        lines.forEach { event.lines.add(Component.literal(it).withStyle(ChatFormatting.GRAY)) }
    }

    private fun attributeLines(stack: ItemStack): List<String>? {
        val item = SkyBlockItemUtil.metadata(stack)
        val screenTitle = (Minecraft.getInstance().gui.screen() as? AbstractContainerScreen<*>)?.title?.string
        val fromMenu = when {
            screenTitle == null -> null
            HuntingLogic.huntingBoxTitle.matches(screenTitle) -> ShardParser.huntingBox(item.displayName, item.lore)
            HuntingLogic.attributeMenuTitle.matches(screenTitle) -> ShardParser.attributeMenu(item.displayName, item.lore)
            else -> null
        }
        if (fromMenu != null) {
            val known = activeProgress()?.get(fromMenu.name)
            val merged = known?.updatedWith(fromMenu.progress) ?: fromMenu.progress
            val rarity = merged.rarity ?: return null
            return AttributeTooltip.lines(merged, rarity, buyPrice(fromMenu.name))
        }
        val shard = ShardParser.item(item.displayName, item.lore) ?: return null
        val known = activeProgress()?.get(shard.name) ?: return null
        return AttributeTooltip.lines(known, known.rarity ?: shard.rarity, buyPrice(shard.name))
    }

    private fun sellPrice(shard: String): Double? = GsmMod.prices.currentSnapshot().unitPrice(ShardMarket.bazaarId(shard))

    private fun buyPrice(shard: String): Double? =
        GsmMod.prices.bazaarPrice(ShardMarket.bazaarId(shard))?.buyPrice?.takeIf { it > 0.0 && it.isFinite() }

    private fun changeProfile(name: String) {
        val previous = profile
        if (name == previous) return
        flush()
        profile = name
        pendingFusion = null
        if (previous != null) session.reset()
    }

    private fun activeProgress(): MutableMap<String, ShardProgress>? {
        val name = profile ?: return null
        val player = Minecraft.getInstance().player ?: return null
        val key = "${player.uuid}/$name"
        if (key == activeKey) return progress
        flush()
        val profilesOnDisk = loadStored() ?: return null
        activeKey = key
        progress.clear()
        progress.putAll(profilesOnDisk[key].orEmpty())
        return progress
    }

    private fun loadStored(): MutableMap<String, Map<String, ShardProgress>>? {
        stored?.let { return it }
        return try {
            store.load().toMutableMap().also { stored = it }
        } catch (error: Exception) {
            if (error !is IOException && error !is IllegalArgumentException) throw error
            logger.warn("Could not read shard progress", error)
            null
        }
    }

    private fun flush() {
        if (!dirty) return
        val profilesOnDisk = stored ?: return
        activeKey?.let { key ->
            if (progress.isEmpty()) profilesOnDisk.remove(key) else profilesOnDisk[key] = progress.toMap()
        }
        try {
            store.save(profilesOnDisk)
            dirty = false
        } catch (error: IOException) {
            logger.warn("Could not save shard progress", error)
        }
    }

    private const val MENU_SCAN_TICKS = 10
    private const val SAVE_TICKS = 100
    private const val FUSION_FIRST_INPUT = 12
    private const val FUSION_SECOND_INPUT = 14
    private const val FUSION_OUTPUT = 31
}
