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
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.chestSlots
import dev.gsm.util.highlightSlot
import dev.gsm.util.nowMs
import dev.gsm.util.stripFormatting
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.sounds.SoundEvents
import org.slf4j.LoggerFactory
import java.io.IOException

@GsmFeature
internal object SeasonalEvents : Feature(
    "seasonal_events", "Seasonal Events", "spooky, winter, cake and raffle helpers", Category.EVENTS,
    defaultEnabled = true,
) {
    private val spookyHud = group("Spooky") {
        hud("spooky_hud", "Primal Fear", HudBounds(x = 8f, y = 152f), listOf("primal fear: 2m 10s"))
    }
    private val primalFearAlert = group("Spooky") { toggle("primal_fear_alert", "Primal Fear Ready Alert", true) }
    private val mathSolver = group("Spooky") {
        toggle("math_solver", "Quick Maths Solver", true).describedAs("click the answer to put it in chat")
    }
    private val spookyChestAlert = group("Spooky") { toggle("spooky_chest_alert", "Spooky Chest Alert", true) }
    private val spookyChestSound = group("Spooky") { toggle("spooky_chest_sound", "Spooky Chest Sound", true) }
    private val winterHud = group("Winter") {
        hud("winter_hud", "Winter", HudBounds(x = 8f, y = 152f), listOf("jyrre: 42m 10s", "frozen treasures: 120", "ice: 35.2K, 12K/h"))
    }
    private val jyrreTimer = group("Winter") { toggle("jyrre_timer", "Jyrre Timer", true) }
    private val jyrreExpiredAlert = group("Winter") { toggle("jyrre_expired_alert", "Jyrre Expired Alert", true) }
    private val frozenTreasure = group("Winter") { toggle("frozen_treasure", "Frozen Treasure Tracker", true) }
    private val cakesHud = group("Cakes") {
        hud("cakes_hud", "Century Cakes", HudBounds(x = 8f, y = 152f), listOf("century cakes: 14", "next ends: 5h 2m (strength)"))
    }
    private val newYearCakeReminder = group("Cakes") { toggle("new_year_cake_reminder", "New Year Cake Reminder", true) }
    private val newYearCakeHelper = group("Cakes") {
        toggle("new_year_cake_helper", "New Year Cake Auction Helper", true).describedAs("green for years you dont own yet")
    }
    private val centuryCakeAlert = group("Cakes") { toggle("century_cake_alert", "Century Cake Expired Alert", true) }
    private val raffleReminder = group("Century Raffle") { toggle("raffle_reminder", "Century Raffle Reminder", true) }
    private val raffleTasks = group("Century Raffle") { toggle("raffle_tasks", "Highlight Raffle Tasks", true) }

    private val logger = LoggerFactory.getLogger("GSM Seasonal Events")
    private val cakeStore by lazy { CakeStore(GsmPaths.default.run { resolveFile(cakesFile) }) }
    private var cakes: CakeLogic.Data? = null
    private var cakesLoaded = false
    private var cakesLoadTried = false
    private val treasures = WinterLogic.TreasureTracker()
    private var primalFearAt: Long? = null
    private var primalFearNotified = false
    private var jyrreEndsAt: Long? = null
    private var jyrreExpiredNotified = false
    private var lastCakeCheck = 0L
    private var nextNewYearReminder = 0L
    private var nextRaffleReminder = 0L
    private var ticks = 0

    init {
        group("Winter") { action("reset_frozen_treasure", "Reset Frozen Treasure Tracker") { treasures.reset() } }
        listen<ChatMessageEvent>(GsmMod.events, handler = ::onChat)
        listen<ClientTickEvent>(GsmMod.events, handler = ::onTick)
        listen<ContainerRenderEvent>(GsmMod.events, handler = ::onContainer)
        GsmMod.events.subscribe<ServerDisconnectEvent> {
            clearTimers()
        }
        HudManager.registerTextHud(this, spookyHud, ::spookyLines)
        HudManager.registerTextHud(this, winterHud, ::winterLines)
        HudManager.registerTextHud(this, cakesHud, ::cakeLines)
    }

    override fun onDisable() = clearTimers()

    private fun clearTimers() {
        primalFearAt = null
        primalFearNotified = false
        jyrreEndsAt = null
        jyrreExpiredNotified = false
        lastCakeCheck = 0
        nextNewYearReminder = 0
        nextRaffleReminder = 0
    }

    private fun onChat(event: ChatMessageEvent) {
        if (event.actionbar || !GsmMod.skyBlock.inSkyBlock) return
        val plain = event.plain
        val now = nowMs()
        if (SpookyLogic.isPrimalFearSpawn(plain)) {
            primalFearAt = now
            primalFearNotified = false
            return
        }
        SpookyLogic.mathQuestion(plain)?.let { question ->
            if (mathSolver.value) showMathAnswer(question)
            return
        }
        SpookyLogic.chest(plain)?.let { chest ->
            if (spookyChestAlert.value) {
                ClientFeedback.sendTitle(chest.title, stay = 30)
                if (spookyChestSound.value) ClientFeedback.playSound(SoundEvents.NOTE_BLOCK_PLING.value(), volume = 1f, pitch = 1.5f)
            }
            return
        }
        WinterLogic.jyrreDurationMs(plain)?.let { duration ->
            if (jyrreTimer.value) {
                jyrreEndsAt = now + duration
                jyrreExpiredNotified = false
            }
            return
        }
        if (frozenTreasure.value && GsmMod.skyBlock.island == SkyBlockIsland.JERRYS_WORKSHOP && treasures.chat(plain, now)) return
        if (CakeLogic.isNewYearCakeClaim(plain)) {
            updateCakes { it.copy(newYearCakeClaimedYear = currentYear()) }
            return
        }
        CakeLogic.purchasedNewYearCake(plain)?.let { year ->
            updateCakes { it.copy(ownedNewYearCakes = it.ownedNewYearCakes + year) }
            return
        }
        CakeLogic.centuryCake(plain)?.let { cake ->
            val expiresAt = System.currentTimeMillis() + cake.durationMs
            updateCakes { it.copy(centuryCakes = it.centuryCakes + (cake.stat to expiresAt)) }
        }
    }

    private fun showMathAnswer(question: String) {
        val answer = SpookyLogic.solve(question) ?: return
        ClientFeedback.prefillChat("quick maths: $answer (click to put it in chat)", answer.toString())
    }

    private fun onTick(event: ClientTickEvent) {
        if (!GsmMod.skyBlock.inSkyBlock) return
        val now = nowMs()
        val wallNow = System.currentTimeMillis()
        tickPrimalFear(now)
        tickJyrre(now)
        if (++ticks % SLOW_TICKS != 0) return
        loadCakes()
        tickCenturyCakes(wallNow)
        tickNewYearCake(now, wallNow)
        tickRaffle(now)
        (event.client.gui.screen() as? AbstractContainerScreen<*>)?.let(::readCakeBag)
    }

    private fun tickJyrre(now: Long) {
        val endsAt = jyrreEndsAt ?: return
        if (now > endsAt + EXPIRED_SHOWN_MS || !jyrreTimer.value) {
            jyrreEndsAt = null
            return
        }
        if (now < endsAt || jyrreExpiredNotified) return
        jyrreExpiredNotified = true
        if (jyrreExpiredAlert.value) PopupManager.toast("jyrre expired", "drink another bottle", tag = "winter_jyrre")
    }

    private fun tickPrimalFear(now: Long) {
        val spawnedAt = primalFearAt ?: return
        val readyAt = SpookyLogic.primalFearReadyAt(spawnedAt, SpookyLogic.fear(GsmMod.skyBlock.tabLines))
        if (now - readyAt > PRIMAL_FEAR_FORGET_MS) {
            primalFearAt = null
            return
        }
        if (now < readyAt || primalFearNotified) return
        primalFearNotified = true
        if (primalFearAlert.value) PopupManager.toast("primal fear ready", "", sound = SoundEvents.NOTE_BLOCK_PLING.value(), tag = "spooky_primal_fear")
    }

    private fun tickCenturyCakes(wallNow: Long) {
        val previous = lastCakeCheck
        lastCakeCheck = wallNow
        val data = cakes ?: return
        if (previous == 0L || !centuryCakeAlert.value) return
        val expired = CakeLogic.expired(data.centuryCakes, previous, wallNow)
        if (expired.isNotEmpty()) {
            PopupManager.toast("century cake expired", expired.joinToString(", ") { it.lowercase() }, tag = "century_cake_expired")
        }
    }

    private fun tickNewYearCake(now: Long, wallNow: Long) {
        if (!newYearCakeReminder.value || now < nextNewYearReminder || wallNow < SkyBlockCalendar.EPOCH_MS) return
        val newYear = SkyBlockCalendar.next(SkyBlockCalendar.Event.NEW_YEAR, wallNow)
        if (!newYear.active(wallNow) || !cakesLoaded || cakes?.newYearCakeClaimedYear == currentYear()) return
        nextNewYearReminder = now + REMINDER_INTERVAL_MS
        PopupManager.toast("new year cake", "grab your free cake from the baker", tag = "new_year_cake")
    }

    private fun tickRaffle(now: Long) {
        if (!raffleReminder.value || now < nextRaffleReminder || !CakeLogic.raffleActive(GsmMod.skyBlock.scoreboardLines)) return
        nextRaffleReminder = now + RAFFLE_REMINDER_INTERVAL_MS
        PopupManager.toast("century raffle", "do your raffle tasks", tag = "century_raffle")
    }

    private fun readCakeBag(screen: AbstractContainerScreen<*>) {
        val title = stripFormatting(screen.title.string).trim()
        if (title == BAKER_TITLE) {
            if (cakes?.newYearCakeClaimedYear != currentYear()) updateCakes { it.copy(newYearCakeClaimedYear = currentYear()) }
            return
        }
        if (title != CAKE_BAG_TITLE) return
        val years = screen.chestSlots().mapNotNull { slot ->
            slot.takeIf { it.hasItem() }?.let { CakeLogic.newYearCakeYear(SkyBlockItemUtil.metadata(it.item).displayName) }
        }.toSet()
        val owned = cakes?.ownedNewYearCakes ?: return
        if (!owned.containsAll(years)) updateCakes { it.copy(ownedNewYearCakes = it.ownedNewYearCakes + years) }
    }

    private fun onContainer(event: ContainerRenderEvent) {
        val title = stripFormatting(event.screen.title.string).trim()
        when {
            raffleTasks.value && title == RAFFLE_TASKS_TITLE -> highlightRaffleTasks(event)
            newYearCakeHelper.value && title.startsWith(AUCTIONS_TITLE) -> highlightCakes(event)
        }
    }

    private fun highlightRaffleTasks(event: ContainerRenderEvent) {
        for (slot in event.screen.chestSlots()) {
            if (!slot.isActive || !slot.hasItem()) continue
            val complete = CakeLogic.raffleTaskState(SkyBlockItemUtil.metadata(slot.item).lore) ?: continue
            event.highlightSlot(slot, if (complete) GREEN else RED)
        }
    }

    private fun highlightCakes(event: ContainerRenderEvent) {
        val owned = cakes?.ownedNewYearCakes?.takeIf { it.isNotEmpty() } ?: return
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

    private fun loadCakes() {
        if (cakesLoadTried) return
        cakesLoadTried = true
        cakesLoaded = try {
            cakes = cakeStore.load() ?: CakeLogic.Data()
            true
        } catch (error: Exception) {
            if (error !is IOException && error !is IllegalArgumentException) throw error
            logger.warn("Could not read cake data", error)
            false
        }
    }

    private fun updateCakes(change: (CakeLogic.Data) -> CakeLogic.Data) {
        loadCakes()
        val current = cakes ?: return
        val next = change(current)
        if (next == current) return
        cakes = next
        try {
            cakeStore.save(next)
        } catch (error: IOException) {
            logger.warn("Could not save cake data", error)
        }
    }

    private fun spookyLines(): List<String> {
        if (!GsmMod.skyBlock.inSkyBlock) return emptyList()
        val spawnedAt = primalFearAt ?: return emptyList()
        val left = SpookyLogic.primalFearReadyAt(spawnedAt, SpookyLogic.fear(GsmMod.skyBlock.tabLines)) - nowMs()
        return listOf("primal fear: ${if (left > 0) formatRemaining(left) else "ready"}")
    }

    private fun winterLines(): List<String> {
        if (!GsmMod.skyBlock.inSkyBlock) return emptyList()
        val now = nowMs()
        return buildList {
            if (jyrreTimer.value) jyrreEndsAt?.let { add("jyrre: ${if (it > now) formatRemaining(it - now) else "expired"}") }
            if (frozenTreasure.value && GsmMod.skyBlock.island == SkyBlockIsland.JERRYS_WORKSHOP) addAll(treasures.lines(now))
        }
    }

    private fun cakeLines(): List<String> {
        if (!GsmMod.skyBlock.inSkyBlock) return emptyList()
        return CakeLogic.centuryCakeLines(cakes?.centuryCakes.orEmpty(), System.currentTimeMillis())
    }

    private const val BAKER_TITLE = "Baker"
    private const val CAKE_BAG_TITLE = "New Year Cake Bag"
    private const val RAFFLE_TASKS_TITLE = "Raffle Tasks"
    private const val AUCTIONS_TITLE = "Auctions"
    private const val GREEN = 0x55FF55
    private const val RED = 0xFF5555
    private const val SLOW_TICKS = 20
    private const val EXPIRED_SHOWN_MS = 60_000L
    private const val PRIMAL_FEAR_FORGET_MS = 20 * 60_000L
    private const val REMINDER_INTERVAL_MS = 5 * 60_000L
    private const val RAFFLE_REMINDER_INTERVAL_MS = 2 * 3_600_000L
}
