package dev.gsm.features.fishing

import com.mojang.brigadier.builder.LiteralArgumentBuilder
import dev.gsm.GsmMod
import dev.gsm.command.GsmCommand
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.util.ClientFeedback
import dev.gsm.util.nowMs
import net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource
import net.minecraft.client.Minecraft
import net.minecraft.sounds.SoundEvents
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@GsmFeature
internal object FishingPersonalBests : Feature(
    "fishing_personal_bests", "Fishing Personal Bests", "streak and festival records, see them with /gsm fishingpb", Category.FISHING,
) {
    private val numbers = NumberFormat.getIntegerInstance(Locale.US)
    private val dates = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault())
    private val reels = ReelWatch()
    private val classifier = ReelClassifier()
    private val treasureStreaks = TreasureStreaks()
    private val doubleHookStreak = Streak()

    init {
        listen<ClientTickEvent>(GsmMod.events) { tick(it.client) }
        listen<FishingCatch>(GsmMod.events, handler = ::caught)
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (!event.actionbar) FishingTrackerParsers.treasureTier(event.plain)?.let { classifier.treasure(it, nowMs()) }
        }
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
    }

    override fun onDisable() = clear()

    internal fun festivalEnded(sharks: Int, greatWhites: Int) {
        if (!enabled) return
        offer(FishingRecord.FESTIVAL_SHARKS, sharks)
        offer(FishingRecord.FESTIVAL_GREAT_WHITES, greatWhites)
    }

    private fun tick(client: Minecraft) {
        val player = client.player ?: return
        val level = client.level ?: return
        val now = nowMs()
        val hook = player.fishing?.takeIf { it.isAlive }
        val bite = hook != null && OwnBobber.cue(level, player, hook) == BobberCue.Bite
        if (reels.update(hook?.id, bite, now)) classifier.reeled(now)
        for (result in classifier.resolve(now)) {
            treasureStreaks.reel(result).forEach { (record, amount) -> offer(record, amount) }
        }
    }

    private fun caught(catch: FishingCatch) {
        if (catch.quantity > 1) doubleHookStreak.extend() else offer(FishingRecord.DOUBLE_HOOK_STREAK, doubleHookStreak.end())
    }

    private fun offer(record: FishingRecord, amount: Int) {
        val data = FishingProfiles.current() ?: return
        val improvement = PersonalBests.offer(data.records, record, amount, System.currentTimeMillis()) ?: return
        FishingProfiles.save()
        ClientFeedback.sendTitle("personal best", "${record.label}: ${improvement.amount}", stay = 60)
        ClientFeedback.playSound(SoundEvents.PLAYER_LEVELUP)
        ClientFeedback.sendClientMessage("personal best ${record.label}: ${improvement.previous} -> ${improvement.amount}")
    }

    @GsmCommand
    internal fun command(): LiteralArgumentBuilder<FabricClientCommandSource> = literal("fishingpb").executes { context ->
        val data = FishingProfiles.current()
        if (data == null) {
            context.source.sendError(ClientFeedback.chatError("profile not known yet"))
            return@executes 0
        }
        context.source.sendFeedback(ClientFeedback.chatMessage("fishing personal bests"))
        for (record in FishingRecord.entries) {
            val best = data.records[record.key]
            val at = best?.at?.let { " (${dates.format(Instant.ofEpochMilli(it))})" }.orEmpty()
            context.source.sendFeedback(ClientFeedback.chatMessage("${record.label}: ${numbers.format(best?.amount ?: 0)}$at"))
        }
        1
    }

    private fun clear() {
        reels.clear()
        classifier.clear()
        treasureStreaks.clear()
        doubleHookStreak.end()
    }
}
