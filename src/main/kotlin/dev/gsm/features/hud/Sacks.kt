package dev.gsm.features.hud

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
import dev.gsm.core.repo.NeuRepo
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.economy.EconomyPrices
import dev.gsm.features.inventory.StorageProfileSelector
import dev.gsm.ui.hud.HudItems
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.ClientFeedback
import dev.gsm.util.JsonFiles
import dev.gsm.util.chestSlots
import dev.gsm.util.formatCoins
import dev.gsm.util.formatInteger
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.file.Path
import java.util.UUID

@GsmFeature
internal object Sacks : Feature(
    "sacks", "Sacks", "sack items display and a chat line for sack changes", Category.HUD,
) {
    private const val SAVE_INTERVAL_MS = 5_000L

    private val chosenItems = text("items", "Items (comma separated)")
        .describedAs("for the display and the chat line, blank displays the most valuable")
    private val showDisplay = group("Display") { toggle("display", "Show Display", true) }
    private val display = group("Display") {
        hud("hud", "Sack Display", HudBounds(x = 8f, y = 114f),
            listOf("Enchanted Coal: 1,280 (2.9K)", "Hard Stone: 52,331 (1.1K)", "Total: 4K"), visibleWhen = { showDisplay.value })
    }
    private val maxItems = group("Display") {
        slider("max_items", "Max Items Shown", 10.0, 1.0..30.0, visibleWhen = { showDisplay.value })
    }
    private val showValue = group("Display") { toggle("show_value", "Show Value", true, visibleWhen = { showDisplay.value }) }
    private val chatItems = group("Chat Line") {
        toggle("chat_items", "Chosen Items").describedAs("names chosen items that went into your sacks")
    }
    private val chatValue = group("Chat Line") { toggle("chat_value", "Coin Value").describedAs("coin value of sack changes") }
    private val minimumValue = group("Chat Line") {
        slider("minimum_value", "Hide Value Below (coins)", 0.0, 0.0..1_000_000.0, visibleWhen = { chatValue.value })
    }

    private val logger = LoggerFactory.getLogger(Sacks::class.java)
    private val profiles = StorageProfileSelector()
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

    override fun onEnable() {
        if (GsmMod.skyBlock.inSkyBlock) {
            profiles.tab(GsmMod.skyBlock.tabLines)?.let(::changeProfile)
            ensureLoaded()
        }
    }

    override fun onDisable() = flush()

    fun storedItems(): Map<String, SackItem> = if (enabled && ensureLoaded()) contents.items else emptyMap()

    private fun onChat(event: ChatMessageEvent) {
        if (event.actionbar || !SackParser.isSackMessage(event.plain)) return
        val changes = SackParser.chatChanges(event.formatted)
        if (changes.isEmpty()) return
        if (ensureLoaded()) {
            for (change in changes) {
                if (contents.apply(change)) dirty = true
            }
        }
        chatLine(changes)?.let { ClientFeedback.sendClientMessage(it) }
    }

    private fun chatLine(changes: List<SackParser.Change>): String? {
        val gainedItems = if (chatItems.value) {
            SackChatLine.gainedItems(changes, SackValues.chosenNames(chosenItems.value))
        } else {
            null
        }
        val coins = if (chatValue.value) SackChatLine.coins(changeValue(changes), minimumValue.value) else null
        return SackChatLine.text(gainedItems, coins)
    }

    private fun changeValue(changes: List<SackParser.Change>): SackChatLine.Value {
        val snapshot = GsmMod.prices.currentSnapshot()
        val npc = NeuRepo.npcSellPrices.value
        return SackChatLine.value(changes) { name ->
            SackParser.marketIds(name).firstNotNullOfOrNull { id -> EconomyPrices.sellValue(snapshot, id, npc?.price(id)) }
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
        if (!showDisplay.value || !GsmMod.skyBlock.inSkyBlock || loadedKey == null) return emptyList()
        val snapshot = GsmMod.prices.currentSnapshot()
        val rows = SackValues.rows(contents.items, SackValues.chosenNames(chosenItems.value), maxItems.value.toInt(),
            snapshot::unitPrice)
        if (rows.isEmpty()) return emptyList()
        return buildList {
            for (row in rows) {
                add(rowLine(row.name, formatInteger(row.amount), row.value?.takeIf { showValue.value }?.let(::formatCoins)))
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
        val line = HudItems.line(name, amount)
        return if (value == null) line else line + HudSpan(" ($value)", HudText.COINS)
    }

    private fun totalLine(total: String): HudLine = HudText.line("Total", total, HudText.COINS)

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

internal class SackStore(private val path: Path) {
    constructor(paths: GsmPaths, uuid: UUID, profile: String) :
        this(paths.profileFile(uuid.toString(), profile, "sacks", "sacks"))

    private var writable = true

    fun load(): Map<String, SackItem> {
        writable = false
        val items = JsonFiles.readRecoverable(path) { content, _ ->
            val stored = JsonFiles.prettyJson.decodeFromString<Map<String, SackItem>>(content)
            require(stored.keys.none(String::isBlank)) { "Blank sack item name" }
            stored
        }.orEmpty()
        writable = true
        return items
    }

    fun save(items: Map<String, SackItem>) {
        if (!writable) throw IOException("reload sacks before saving")
        val content = if (items.isEmpty()) null else JsonFiles.prettyJson.encodeToString<Map<String, SackItem>>(items.toSortedMap())
        JsonFiles.writeOrDelete(path, "gsm-sacks-", content)
    }
}
