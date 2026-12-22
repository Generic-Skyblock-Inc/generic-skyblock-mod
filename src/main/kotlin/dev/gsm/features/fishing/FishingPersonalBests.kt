package dev.gsm.features.fishing

import com.mojang.brigadier.builder.LiteralArgumentBuilder
import dev.gsm.command.GsmCommand
import dev.gsm.command.literal
import dev.gsm.util.ClientFeedback
import dev.gsm.util.formatInteger
import dev.gsm.util.nowMs
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource
import net.minecraft.client.Minecraft
import net.minecraft.sounds.SoundEvents
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal object FishingPersonalBests {
    private val dates = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault())
    private val reels = ReelWatch()
    private val classifier = ReelClassifier()
    private val treasureStreaks = TreasureStreaks()
    private val doubleHookStreak = Streak()

    fun festivalEnded(sharks: Int, greatWhites: Int) {
        if (!FishingTrackers.tracksPersonalBests()) return
        offer(FishingRecord.FESTIVAL_SHARKS, sharks)
        offer(FishingRecord.FESTIVAL_GREAT_WHITES, greatWhites)
    }

    fun chat(plain: String) {
        FishingTrackerParsers.treasureTier(plain)?.let { classifier.treasure(it, nowMs()) }
    }

    fun tick(client: Minecraft) {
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

    fun caught(catch: FishingCatch) {
        if (catch.quantity > 1) doubleHookStreak.extend() else offer(FishingRecord.DOUBLE_HOOK_STREAK, doubleHookStreak.end())
    }

    private fun offer(record: FishingRecord, amount: Int) {
        val data = FishingProfiles.current() ?: return
        val improvement = PersonalBests.offer(data.records, record, amount, System.currentTimeMillis()) ?: return
        FishingProfiles.save()
        ClientFeedback.sendTitle("Personal best", "${record.label}: ${improvement.amount}", stay = 60)
        ClientFeedback.playSound(SoundEvents.PLAYER_LEVELUP)
        ClientFeedback.sendClientMessage("personal best ${record.label}: ${improvement.previous} -> ${improvement.amount}")
    }

    @GsmCommand
    internal fun command(): LiteralArgumentBuilder<FabricClientCommandSource> = literal("fishingpb", "lists your fishing personal bests").executes { context ->
        val data = FishingProfiles.current()
        if (data == null) {
            context.source.sendError(ClientFeedback.chatError("profile not known yet"))
            return@executes 0
        }
        context.source.sendFeedback(ClientFeedback.chatMessage("fishing personal bests"))
        for (record in FishingRecord.entries) {
            val best = data.records[record.key]
            val at = best?.at?.let { " (${dates.format(Instant.ofEpochMilli(it))})" }.orEmpty()
            context.source.sendFeedback(ClientFeedback.chatMessage("${record.label}: ${formatInteger(best?.amount ?: 0)}$at"))
        }
        1
    }

    fun clear() {
        reels.clear()
        classifier.clear()
        treasureStreaks.clear()
        doubleHookStreak.end()
    }
}
