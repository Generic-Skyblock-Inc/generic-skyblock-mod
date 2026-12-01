package dev.gsm.features.fishing

import com.mojang.brigadier.builder.LiteralArgumentBuilder
import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.ui.hud.HudManager
import dev.gsm.util.ActiveClock
import dev.gsm.util.ClientFeedback
import dev.gsm.util.nowMs
import dev.gsm.util.perHour
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback
import net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.Component
import net.minecraft.sounds.SoundEvents
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal object FishingStats : Feature(
    "fishing_stats", "Fishing Stats", "fishing rates, festival sharks and personal bests", Category.FISHING,
) {
    private val efficiency = group("efficiency") { toggle("efficiency", "efficiency tracker", true) }
    private val efficiencyHud = group("efficiency") {
        hud("efficiency_hud", "fishing efficiency", HudBounds(x = 8f, y = 124f), listOf(
            "catches: 500/h (1,000)", "sea creatures: 600/h (1,200)", "double hook: 12.5%", "time: 2h 0m",
        ))
    }
    private val festival = group("festival") { toggle("festival", "festival shark tracker", true) }
    private val festivalSummary = group("festival") { toggle("festival_summary", "summary when it ends", true) }
    private val festivalHud = group("festival") {
        hud("festival_hud", "festival sharks", HudBounds(x = 0f, y = 28f, anchor = HudAnchor.TOP_CENTER), listOf("sharks: 500 (50 100 150 200)"))
    }
    private val records = group("personal bests") {
        toggle("personal_bests", "track personal bests", true).describedAs("see them with /gsm fishingpb")
    }

    private val numbers = NumberFormat.getIntegerInstance(Locale.US)
    private val dates = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault())
    private val counts = EfficiencyCounts()
    private val clock = ActiveClock(PAUSE_AFTER_MS)
    private val sharks = FestivalSharks()
    private val reels = ReelWatch()
    private val classifier = ReelClassifier()
    private val treasureStreaks = TreasureStreaks()
    private val doubleHookStreak = Streak()
    private var fishedAt: Long? = null

    init {
        action("reset_efficiency", "reset efficiency", ::resetEfficiency)
        listen<ClientTickEvent>(GsmMod.events) { tick(it.client) }
        listen<FishingCatch>(GsmMod.events, handler = ::caught)
        listen<ChatMessageEvent>(GsmMod.events) { event -> if (!event.actionbar) chat(event.plain) }
        GsmMod.events.subscribe<WorldChangeEvent> { leaveWorld() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { resetSession() }
        HudManager.registerTextHud(this, efficiencyHud, "efficiency", ::efficiencyLines)
        HudManager.registerTextHud(this, festivalHud, ::festivalLines)
        ClientCommandRegistrationCallback.EVENT.register { dispatcher, _ -> dispatcher.register(literal("gsm").then(command())) }
    }

    override fun onDisable() = resetSession()

    private fun tick(client: Minecraft) {
        val player = client.player ?: return
        val level = client.level ?: return
        val now = nowMs()
        val hook = player.fishing?.takeIf { it.isAlive }
        val inLiquid = OwnBobber.inLiquid(hook)
        if (inLiquid) {
            fishedAt = now
            if (efficiency.value) clock.activity(now)
        }
        clock.tick(now)
        val bite = hook != null && OwnBobber.cue(level, player, hook) == BobberCue.Bite
        if (reels.update(hook?.id, bite, now)) {
            if (efficiency.value) counts.reeled()
            classifier.reeled(now)
        }
        for (result in classifier.resolve(now)) {
            if (records.value) treasureStreaks.reel(result).forEach { (record, amount) -> offer(record, amount) }
        }
    }

    private fun caught(catch: FishingCatch) {
        if (efficiency.value && clock.running) counts.seaCreature(catch.quantity)
        if (festival.value) sharks.caught(catch.creature, catch.quantity, catch.time)
        if (!records.value) return
        if (catch.quantity > 1) doubleHookStreak.extend() else offer(FishingRecord.DOUBLE_HOOK_STREAK, doubleHookStreak.end())
    }

    private fun chat(plain: String) {
        FishingTrackerParsers.treasureTier(plain)?.let { classifier.treasure(it, nowMs()) }
        if (!FestivalSharks.ended(plain)) return
        sharks.expire(nowMs())
        val total = sharks.total
        if (total > 0 && festival.value && festivalSummary.value) {
            ClientFeedback.sendTitle("festival ended", "$total sharks")
            ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP)
            ClientFeedback.sendClientMessage("you caught $total sharks this festival (${sharkBreakdown()})")
        }
        if (records.value) {
            offer(FishingRecord.FESTIVAL_SHARKS, total)
            offer(FishingRecord.FESTIVAL_GREAT_WHITES, sharks.count(FestivalSharks.GREAT_WHITE))
        }
        sharks.reset()
    }

    private fun offer(record: FishingRecord, amount: Int) {
        val data = FishingProfiles.current() ?: return
        val improvement = PersonalBests.offer(data.records, record, amount, System.currentTimeMillis()) ?: return
        FishingProfiles.save()
        ClientFeedback.sendTitle("personal best", "${record.label}: ${improvement.amount}", stay = 60)
        ClientFeedback.playSound(SoundEvents.PLAYER_LEVELUP)
        ClientFeedback.sendClientMessage("personal best ${record.label}: ${improvement.previous} -> ${improvement.amount}")
    }

    private fun efficiencyLines(): List<String> {
        val now = nowMs()
        if (!GsmMod.skyBlock.inSkyBlock || !efficiency.value || !fishedRecently(now) || counts.catches == 0 && counts.seaCreatures == 0) return emptyList()
        val elapsed = clock.elapsed
        fun rate(amount: Int) = perHour(amount, elapsed)?.let { "${numbers.format(it)}/h " }.orEmpty()
        return buildList {
            add("catches: ${rate(counts.catches)}(${numbers.format(counts.catches)})")
            add("sea creatures: ${rate(counts.seaCreatures)}(${numbers.format(counts.seaCreatures)})")
            counts.doubleHookPercent?.let { add("double hook: ${String.format(Locale.US, "%.1f", it)}%") }
            add("time: ${formatAgo(elapsed)}${if (clock.running) "" else " (paused)"}")
        }
    }

    private fun festivalLines(): List<String> {
        if (!GsmMod.skyBlock.inSkyBlock || !festival.value || !fishedRecently(nowMs())) return emptyList()
        sharks.expire(nowMs())
        val total = sharks.total
        if (total == 0) return emptyList()
        return listOf("sharks: ${numbers.format(total)} (${sharkBreakdown()})")
    }

    private fun sharkBreakdown(): String = FestivalSharks.SHARKS.joinToString(" ") { numbers.format(sharks.count(it)) }

    private fun command(): LiteralArgumentBuilder<FabricClientCommandSource> = literal("fishingpb").executes { context ->
        val data = FishingProfiles.current()
        if (data == null) {
            context.source.sendError(Component.literal("profile not known yet"))
            return@executes 0
        }
        context.source.sendFeedback(Component.literal("fishing personal bests"))
        for (record in FishingRecord.entries) {
            val best = data.records[record.key]
            val at = best?.at?.let { " (${dates.format(Instant.ofEpochMilli(it))})" }.orEmpty()
            context.source.sendFeedback(Component.literal("${record.label}: ${numbers.format(best?.amount ?: 0)}$at"))
        }
        1
    }

    private fun fishedRecently(now: Long): Boolean = fishedAt?.let { now - it <= VISIBLE_AFTER_FISHING_MS } == true

    private fun resetEfficiency() {
        counts.reset()
        clock.reset()
    }

    private fun resetSession() {
        leaveWorld()
        resetEfficiency()
        sharks.reset()
    }

    private fun leaveWorld() {
        fishedAt = null
        clock.pause()
        reels.clear()
        classifier.clear()
        treasureStreaks.clear()
        doubleHookStreak.end()
    }

    private const val PAUSE_AFTER_MS = 30_000L
    private const val VISIBLE_AFTER_FISHING_MS = 300_000L
}
