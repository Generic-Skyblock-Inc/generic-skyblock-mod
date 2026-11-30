package dev.gsm.features.foraging

import dev.gsm.GsmMod
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.TooltipEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.overlay.StorageProfileSelector
import dev.gsm.ui.hud.HudManager
import dev.gsm.util.chestSlots
import dev.gsm.util.nowMs
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.network.chat.Component
import net.minecraft.world.item.ItemStack
import org.slf4j.LoggerFactory
import java.io.IOException

internal object HuntingTracker : Feature(
    "hunting_tracker", "Hunting Tracker", "shard tracker, safari checklist and attribute info", Category.FARMING,
    defaultEnabled = true,
) {
    private val shardTracker = group("Shard Tracker") { toggle("shard_tracker", "Shard tracker", true) }
    private val shardRows = group("Shard Tracker") { slider("shard_rows", "Shown shards", 5.0, 1.0..20.0) }
    private val shardHud = group("Shard Tracker") {
        hud("shard_hud", "shard tracker", HudBounds(x = 8f, y = 280f), listOf(
            "Bluebird: 14 (42K)", "Parakeet: 6 (31K)", "shards: 20 (96/hr)", "profit: 73K (350K/hr)",
        ))
    }
    private val safariChecklist = group("Safari") { toggle("safari_checklist", "Safari shard checklist", true) }
    private val safariHud = group("Safari") {
        hud("safari_hud", "safari shards", HudBounds(x = 8f, y = 340f), listOf(
            "Cavern: 7/9", "  Rockmite: 4/10 (18 to max)", "  Gemzie: ?", "Forest: 9/9",
        ))
    }
    private val attributeTooltip = group("Tooltips") { toggle("attribute_tooltip", "Attribute info in tooltips", true) }

    private val logger = LoggerFactory.getLogger("GSM Hunting Tracker")
    private val store by lazy { ShardProgressStore(FabricLoader.getInstance().configDir.resolve("gsm/shard-progress.json")) }
    private val profiles = StorageProfileSelector()
    private val session = ShardSession()
    private val progress = mutableMapOf<String, ShardProgress>()
    private var stored: MutableMap<String, Map<String, ShardProgress>>? = null
    private var profile: String? = null
    private var activeKey: String? = null
    private var dirty = false
    private var ticks = 0

    init {
        group("Shard Tracker") { action("reset_shards", "Reset shard tracker") { session.reset() } }
        GsmMod.events.subscribe<ChatMessageEvent>(enabledCheck = { enabled }) { event ->
            if (!event.actionbar && GsmMod.skyBlock.onHypixel) profiles.chat(event.plain)?.let { profile = it }
        }
        GsmMod.events.subscribe<TabListUpdateEvent>(enabledCheck = { enabled }) { event ->
            profiles.tab(event.lines)?.let { profile = it }
        }
        listen<ChatMessageEvent>(GsmMod.events) { event -> if (!event.actionbar) onChat(event.plain) }
        listen<ClientTickEvent>(GsmMod.events) { if (++ticks % MENU_SCAN_TICKS == 0) tick(it.client) }
        listen<TooltipEvent>(GsmMod.events, handler = ::tooltip)
        GsmMod.events.subscribe<WorldChangeEvent> {
            flush()
            profiles.worldChanged()
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> {
            flush()
            profile = null
            activeKey = null
            progress.clear()
        }
        HudManager.registerTextHud(this, shardHud, "shard tracker") {
            if (shardTracker.value) session.hudLines(shardRows.value.toInt(), ::sellPrice) else emptyList()
        }
        HudManager.registerTextHud(this, safariHud, "safari shards") {
            if (safariChecklist.value && GsmMod.skyBlock.island == SkyBlockIsland.CRITTER_SAFARI) {
                activeProgress()?.let(SafariChecklist::lines).orEmpty()
            } else emptyList()
        }
    }

    override fun onDisable() = flush()

    private fun onChat(line: String) {
        ShardChat.gain(line)?.let { gain ->
            session.record(gain, nowMs())
            if (gain.source.addsToBox) addOwned(gain.name, gain.amount)
            return
        }
        ShardChat.syphon(line)?.let(::syphoned)
    }

    private fun addOwned(shard: String, amount: Int) {
        val active = activeProgress() ?: return
        val current = active[shard] ?: return
        val owned = current.owned ?: return
        active[shard] = current.copy(owned = owned + amount)
        dirty = true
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
        if (screen != null) readMenu(screen)
        if (dirty && ticks % SAVE_TICKS == 0) flush()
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
        val key = activeKey ?: return
        val profilesOnDisk = stored ?: return
        profilesOnDisk[key] = progress.toMap()
        dirty = false
        try {
            store.save(profilesOnDisk)
        } catch (error: IOException) {
            logger.warn("Could not save shard progress", error)
        }
    }

    private const val MENU_SCAN_TICKS = 10
    private const val SAVE_TICKS = 100
}
