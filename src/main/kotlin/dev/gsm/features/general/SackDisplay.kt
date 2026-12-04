package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.overlay.StorageProfileSelector
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.chestSlots
import dev.gsm.util.formatCoins
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import org.slf4j.LoggerFactory
import java.io.IOException
import java.text.NumberFormat
import java.util.Locale

@GsmFeature
internal object SackDisplay : Feature(
    "sack_display", "Sack Display", "shows chosen sack items and their value", Category.GENERAL,
) {
    private const val SAVE_INTERVAL_MS = 5_000L

    private val display = hud("hud", "Sack Display", HudBounds(x = 8f, y = 114f),
        listOf("Enchanted Coal: 1,280 (2.9K)", "Hard Stone: 52,331 (1.1K)", "Total: 4K"))
    private val chosenItems = text("items", "Items (comma separated)")
        .describedAs("blank shows the most valuable")
    private val maxItems = slider("max_items", "Max Items Shown", 10.0, 1.0..30.0)
    private val showValue = toggle("show_value", "Show Value", true)

    private val logger = LoggerFactory.getLogger(SackDisplay::class.java)
    private val profiles = StorageProfileSelector()
    private val amounts = NumberFormat.getIntegerInstance(Locale.US)
    private var profile: String? = null
    private var loadedKey: String? = null
    private var unreadableKey: String? = null
    private var store: SackStore? = null
    private var contents = SackContents()
    private var dirty = false
    private var lastSaveAt = 0L

    init {
        action("clear", "Clear Sack Data") { clearProfile() }.describedAs("for the current profile")
        GsmMod.events.subscribe<ChatMessageEvent>(enabledCheck = { enabled }) { event ->
            if (!event.actionbar && GsmMod.skyBlock.onHypixel) profiles.chat(event.plain)?.let(::changeProfile)
        }
        listen<TabListUpdateEvent>(GsmMod.events) { event -> profiles.tab(event.lines)?.let(::changeProfile) }
        listen<ChatMessageEvent>(GsmMod.events, handler = ::onChat)
        listen<ClientTickEvent>(GsmMod.events) { event -> tick(event.client) }
        GsmMod.events.subscribe<WorldChangeEvent> {
            profiles.worldChanged()
            flush()
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> { reset() }
        HudManager.registerLineHud(this, display, title = "Sacks", preview = ::previewLines, lines = ::hudLines)
    }

    override fun onDisable() = flush()

    fun storedItems(): Map<String, SackItem> = if (enabled && ensureLoaded()) contents.items else emptyMap()

    private fun onChat(event: ChatMessageEvent) {
        if (event.actionbar || !SackParser.isSackMessage(event.plain) || !ensureLoaded()) return
        for (change in SackParser.chatChanges(event.formatted)) {
            if (contents.apply(change)) dirty = true
        }
    }

    private fun tick(client: Minecraft) {
        val screen = client.gui.screen() as? AbstractContainerScreen<*>
        if (screen != null && SackParser.isSackMenu(screen.title.string) && ensureLoaded()) readMenu(screen)
        if (dirty && nowMs() - lastSaveAt >= SAVE_INTERVAL_MS) flush()
    }

    private fun readMenu(screen: AbstractContainerScreen<*>) {
        for (slot in screen.chestSlots()) {
            if (!slot.hasItem()) continue
            val metadata = SkyBlockItemUtil.metadata(slot.item)
            val stored = SackParser.menuContents(metadata.displayName, metadata.lore)
            val id = metadata.marketId.takeIf { stored.size == 1 }
            for (entry in stored) {
                if (contents.store(entry, id)) dirty = true
            }
        }
    }

    private fun hudLines(): List<HudLine> {
        if (!GsmMod.skyBlock.inSkyBlock || loadedKey == null) return emptyList()
        val snapshot = GsmMod.prices.currentSnapshot()
        val rows = SackValues.rows(contents.items, SackValues.chosenNames(chosenItems.value), maxItems.value.toInt(),
            snapshot::unitPrice)
        if (rows.isEmpty()) return emptyList()
        return buildList {
            for (row in rows) {
                add(rowLine(row.name, amounts.format(row.amount), row.value?.takeIf { showValue.value }?.let(::formatCoins)))
            }
            if (showValue.value) {
                val total = rows.sumOf { it.value ?: 0.0 }
                if (total > 0 && total.isFinite()) add(totalLine(formatCoins(total)))
            }
        }
    }

    private fun previewLines(): List<HudLine> = listOf(
        rowLine("Enchanted Coal", "1,280", "2.9K"),
        rowLine("Hard Stone", "52,331", "1.1K"),
        totalLine("4K"),
    )

    private fun rowLine(name: String, amount: String, value: String?): HudLine {
        val line = HudText.line(name, amount)
        return if (value == null) line else HudLine(line.spans + HudSpan(" ($value)", HudText.COINS))
    }

    private fun totalLine(total: String): HudLine = HudText.line("total", total, HudText.COINS)

    private fun changeProfile(name: String) {
        if (profile == name) return
        flush()
        profile = name
        loadedKey = null
        unreadableKey = null
        store = null
        contents = SackContents()
    }

    private fun ensureLoaded(): Boolean {
        val name = profile ?: return false
        val uuid = Minecraft.getInstance().player?.uuid ?: return false
        val key = "$uuid/$name"
        if (loadedKey == key) return true
        if (unreadableKey == key) return false
        val (next, loaded) = try {
            val target = SackStore(GsmPaths.default, uuid, name)
            target to target.load()
        } catch (error: Exception) {
            if (error !is IOException && error !is IllegalArgumentException) throw error
            logger.warn("Could not read sack data for profile {}", name, error)
            unreadableKey = key
            return false
        }
        contents = SackContents(loaded)
        store = next
        loadedKey = key
        dirty = false
        return true
    }

    private fun flush() {
        if (!dirty) return
        val target = store ?: return
        lastSaveAt = nowMs()
        try {
            target.save(contents.items)
            dirty = false
        } catch (error: IOException) {
            logger.warn("Could not save sack data", error)
        }
    }

    private fun clearProfile() {
        if (loadedKey == null) return
        contents = SackContents()
        dirty = true
        flush()
    }

    private fun reset() {
        flush()
        profile = null
        loadedKey = null
        unreadableKey = null
        store = null
        contents = SackContents()
        dirty = false
    }
}
