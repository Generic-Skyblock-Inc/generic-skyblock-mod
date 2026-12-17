package dev.gsm.features.events

import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.inventory.ProfileData
import dev.gsm.features.inventory.ProfileScoped
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.chestSlots
import dev.gsm.util.highlightSlot
import dev.gsm.util.nowMs
import dev.gsm.util.stripFormatting
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.file.Path
import java.util.UUID

@GsmFeature
internal object Cakes : Feature(
    "cakes", "Cakes", "century cake timers and new year cake reminders", Category.EVENTS,
    defaultEnabled = true,
) {
    private val cakesHud = hud(
        "cakes_hud", "Century Cakes", HudBounds(x = 8f, y = 152f), listOf("century cakes: 14", "next ends: 5h 2m (strength)"),
    )
    private val newYearCakeReminder = toggle("new_year_cake_reminder", "New Year Cake Reminder", true)
    private val newYearCakeHelper = toggle("new_year_cake_helper", "New Year Cake Auction Helper", true)
        .describedAs("green for years you dont own yet")
    private val centuryCakeAlert = toggle("century_cake_alert", "Century Cake Expired Alert", true)

    private val profiles = ProfileScoped.tracked("cakes") { uuid, profile -> ProfileCakes(CakeStore(cakesFile(GsmPaths.default, uuid, profile))) }
    private var lastCakeCheck = 0L
    private var nextNewYearReminder = 0L
    private var ticks = 0

    init {
        listen<ChatMessageEvent>(GsmMod.events, handler = ::onChat)
        listen<ClientTickEvent>(GsmMod.events, handler = ::onTick)
        listen<ContainerRenderEvent>(GsmMod.events, handler = ::onContainer)
        GsmMod.events.subscribe<ServerDisconnectEvent> {
            clearTimers()
        }
        HudManager.registerLineHud(this, cakesHud, preview = ::previewLines, lines = ::hudLines)
    }

    override fun onDisable() = clearTimers()

    internal class ProfileCakes(private val store: CakeStore) : ProfileData {
        private var dirty = false
        var data: CakeLogic.Data = store.load() ?: CakeLogic.Data()
            private set

        fun update(change: (CakeLogic.Data) -> CakeLogic.Data) {
            val next = change(data)
            if (next == data && !dirty) return
            data = next
            dirty = true
            flush()
        }

        override fun flush() {
            if (!dirty) return
            try {
                store.save(data)
                dirty = false
            } catch (error: IOException) {
                logger.warn("Could not save cake data", error)
            }
        }

        private companion object {
            val logger = LoggerFactory.getLogger("GSM Cakes")
        }
    }

    private fun cakes(): CakeLogic.Data? = profiles.current?.data

    private fun updateCakes(change: (CakeLogic.Data) -> CakeLogic.Data) {
        profiles.writable?.update(change)
    }

    private fun clearTimers() {
        lastCakeCheck = 0
        nextNewYearReminder = 0
    }

    private fun onChat(event: ChatMessageEvent) {
        if (event.actionbar || !GsmMod.skyBlock.inSkyBlock) return
        val plain = event.plain
        if (CakeLogic.isNewYearCakeClaim(plain)) {
            updateCakes { it.copy(newYearCakeClaimedYear = currentYear()) }
            return
        }
        CakeLogic.purchasedNewYearCake(plain)?.let { year ->
            updateCakes { it.copy(ownedNewYearCakes = it.ownedNewYearCakes + year) }
            return
        }
        val cake = CakeLogic.centuryCake(plain) ?: return
        val expiresAt = System.currentTimeMillis() + cake.durationMs
        updateCakes { it.copy(centuryCakes = it.centuryCakes + (cake.stat to expiresAt)) }
    }

    private fun onTick(event: ClientTickEvent) {
        if (!GsmMod.skyBlock.inSkyBlock) return
        if (++ticks % SLOW_TICKS != 0) return
        val now = nowMs()
        val wallNow = System.currentTimeMillis()
        tickCenturyCakes(wallNow)
        tickNewYearCake(now, wallNow)
        (event.client.gui.screen() as? AbstractContainerScreen<*>)?.let(::readCakeBag)
    }

    private fun tickCenturyCakes(wallNow: Long) {
        val previous = lastCakeCheck
        lastCakeCheck = wallNow
        val data = cakes() ?: return
        if (previous == 0L || !centuryCakeAlert.value) return
        val expired = CakeLogic.expired(data.centuryCakes, previous, wallNow)
        if (expired.isNotEmpty()) {
            PopupManager.toast("century cake expired", expired.joinToString(", ") { it.lowercase() }, tag = "century_cake_expired")
        }
    }

    private fun tickNewYearCake(now: Long, wallNow: Long) {
        if (!newYearCakeReminder.value || now < nextNewYearReminder || wallNow < SkyBlockCalendar.EPOCH_MS) return
        val newYear = SkyBlockCalendar.next(SkyBlockCalendar.Event.NEW_YEAR, wallNow)
        val data = cakes() ?: return
        if (!newYear.active(wallNow) || data.newYearCakeClaimedYear == currentYear()) return
        nextNewYearReminder = now + REMINDER_INTERVAL_MS
        PopupManager.toast("new year cake", "grab your free cake from the baker", tag = "new_year_cake")
    }

    private fun readCakeBag(screen: AbstractContainerScreen<*>) {
        val title = stripFormatting(screen.title.string).trim()
        if (title == BAKER_TITLE) {
            if (cakes()?.newYearCakeClaimedYear != currentYear()) updateCakes { it.copy(newYearCakeClaimedYear = currentYear()) }
            return
        }
        if (title != CAKE_BAG_TITLE) return
        val years = screen.chestSlots().mapNotNull { slot ->
            slot.takeIf { it.hasItem() }?.let { CakeLogic.newYearCakeYear(SkyBlockItemUtil.metadata(it.item).displayName) }
        }.toSet()
        val owned = cakes()?.ownedNewYearCakes ?: return
        if (!owned.containsAll(years)) updateCakes { it.copy(ownedNewYearCakes = it.ownedNewYearCakes + years) }
    }

    private fun onContainer(event: ContainerRenderEvent) {
        if (!newYearCakeHelper.value || !stripFormatting(event.screen.title.string).trim().startsWith(AUCTIONS_TITLE)) return
        val owned = cakes()?.ownedNewYearCakes?.takeIf { it.isNotEmpty() } ?: return
        for (slot in event.screen.chestSlots()) {
            if (!slot.isActive || !slot.hasItem()) continue
            val year = CakeLogic.newYearCakeYear(SkyBlockItemUtil.metadata(slot.item).displayName) ?: continue
            event.highlightSlot(slot, if (year in owned) RED else GREEN)
        }
    }

    private fun currentYear(): Long? {
        val now = System.currentTimeMillis()
        return if (now < SkyBlockCalendar.EPOCH_MS) null else SkyBlockCalendar.dateAt(now).year
    }

    private fun hudLines(): List<HudLine> {
        if (!GsmMod.skyBlock.inSkyBlock) return emptyList()
        return CakeLogic.centuryCakeLines(cakes()?.centuryCakes.orEmpty(), System.currentTimeMillis())
    }

    private fun previewLines(): List<HudLine> =
        listOf(CakeLogic.activeCakesLine(14), CakeLogic.nextCakeLine(PREVIEW_NEXT_CAKE_MS, "Strength"))

    private const val PREVIEW_NEXT_CAKE_MS = 302 * 60_000L
    private const val BAKER_TITLE = "Baker"
    private const val CAKE_BAG_TITLE = "New Year Cake Bag"
    private const val AUCTIONS_TITLE = "Auctions"
    private const val GREEN = 0x55FF55
    private const val RED = 0xFF5555
    private const val SLOW_TICKS = 20
    private const val REMINDER_INTERVAL_MS = 5 * 60_000L
}

internal fun cakesFile(paths: GsmPaths, uuid: UUID, profile: String): Path =
    paths.profileFile(uuid.toString(), profile, "cakes", "cakes", paths.resolveFile(paths.cakesFile))
