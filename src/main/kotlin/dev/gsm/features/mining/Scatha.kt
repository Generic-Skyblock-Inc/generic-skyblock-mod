package dev.gsm.features.mining

import dev.gsm.GsmMod
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatDecorateEvent
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.mining.ScathaLogic.WormKind
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.ClientFeedback
import dev.gsm.util.formatDuration
import dev.gsm.util.nowMs
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.player.LocalPlayer
import net.minecraft.network.chat.Component
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.entity.decoration.ArmorStand

@GsmFeature
internal object Scatha : Feature(
    "scatha", "Scatha", "worm alerts and kill tracker", Category.MINING, setOf(SkyBlockIsland.CRYSTAL_HOLLOWS),
) {
    private val showHud = group(HUD) { toggle("show_hud", "Scatha HUD", true) }
    private val display = group(HUD) {
        hud("scatha_hud", "Scatha HUD", HudBounds(x = 8f, y = 144f), listOf(
            "cooldown: 00:12",
            "worms: 12 (10 killed)",
            "scathas: 2 (2 killed)",
            "since scatha: 4",
            "scatha pets: 1",
        ), toggle = showHud)
    }
    private val spawnAlert = group(ALERTS) { toggle("spawn_alert", "Worm Spawn Alert", true) }
    private val cooldownAlert = group(ALERTS) {
        toggle("cooldown_alert", "Cooldown Over Alert", true).describedAs("notifies when the worm spawn cooldown ends")
    }
    private val petDropAlert = group(ALERTS) { toggle("pet_drop_alert", "Pet Drop Alert", true) }
    private val replacePetMessage = group(CHAT) {
        toggle("replace_pet_message", "Replace Pet Drop Message")
            .describedAs("replaces the pet drop line with rarity and scatha kills")
    }
    private val tracker = ScathaLogic.Tracker()
    private val lastSeen = mutableMapOf<Int, Pair<Double, Double>>()
    private var ticks = 0

    init {
        group(HUD) { action("reset", "Reset Scatha Tracker") { tracker.reset() } }
        listen<ChatDecorateEvent>(GsmMod.events) { event ->
            if (!replacePetMessage.value || !ScathaLogic.isScathaPetDrop(event.clean)) return@listen
            val rarity = ScathaLogic.petRarity(event.component)
            val formatting = rarity?.formatting ?: ChatFormatting.GOLD
            val badge = rarity?.label?.uppercase() ?: "SCATHA"
            val mf = ScathaLogic.magicFindSuffix(event.clean)
            val replacement = Component.literal("SCATHA PET! ").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                .append(Component.literal("[$badge] ").withStyle(formatting, ChatFormatting.BOLD))
                .append(Component.literal("(${tracker.killed(WormKind.SCATHA)} scathas killed)").withStyle(ChatFormatting.GRAY))
            if (mf != null) replacement.append(Component.literal(" $mf").withStyle(ChatFormatting.AQUA))
            event.component = replacement
        }
        listen<ChatMessageEvent>(GsmMod.events) { event -> if (!event.actionbar) onChat(event) }
        listen<ClientTickEvent>(GsmMod.events) { onTick(it.client) }
        GsmMod.events.subscribe<WorldChangeEvent> { leaveWorld() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { tracker.reset() }
        HudManager.registerLineHud(this, display, "Scatha", preview = ::previewLines, lines = ::hudLines)
    }

    override fun onDisable() {
        leaveWorld()
        tracker.reset()
    }

    private fun onChat(event: ChatMessageEvent) {
        val raw = event.plain
        if (ScathaLogic.isSpawnMessage(raw)) {
            tracker.heard(nowMs())
            if (spawnAlert.value) {
                ClientFeedback.sendTitle("Worm spawning", "", ChatFormatting.YELLOW)
                ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP)
            }
        }
        if (ScathaLogic.isScathaPetDrop(raw)) {
            tracker.petDropped()
            if (petDropAlert.value) {
                val rarity = ScathaLogic.petRarity(event.formatted)
                val title = rarity?.let { Component.literal("${it.label.lowercase()} scatha pet").withStyle(it.formatting) }
                    ?: Component.literal("Scatha pet").withStyle(ChatFormatting.GOLD)
                ClientFeedback.sendTitle(title, Component.literal("pet drop").withStyle(ChatFormatting.GRAY))
                ClientFeedback.playSound(SoundEvents.PLAYER_LEVELUP, pitch = 1f)
            }
        }
    }

    private fun onTick(client: Minecraft) {
        val now = nowMs()
        tracker.tick(now)
        if (tracker.cooldownEnded(now) && cooldownAlert.value) {
            ClientFeedback.sendTitle("Worm cooldown over", "", ChatFormatting.GREEN)
            ClientFeedback.playSound(SoundEvents.NOTE_BLOCK_PLING.value())
        }
        val player = client.player ?: return
        if (tracker.identifying) identify(player)
        if (++ticks % GONE_CHECK_INTERVAL == 0) checkGone(player)
    }

    private fun identify(player: LocalPlayer) {
        val stands = player.level().getEntitiesOfClass(ArmorStand::class.java, player.boundingBox.inflate(SPOT_RADIUS)) {
            it.hasCustomName()
        }
        for (stand in stands) {
            val kind = ScathaLogic.wormKind(stand.customName?.string ?: continue) ?: continue
            if (!tracker.spotted(stand.id, kind)) continue
            lastSeen[stand.id] = stand.x to stand.z
            if (kind == WormKind.SCATHA && spawnAlert.value) {
                ClientFeedback.sendTitle("Scatha", "pray to rngesus", ChatFormatting.GOLD)
                ClientFeedback.playSound(SoundEvents.NOTE_BLOCK_PLING.value(), pitch = 2f)
            }
            return
        }
    }

    private fun checkGone(player: LocalPlayer) {
        val level = player.level()
        for (id in tracker.trackedIds.toList()) {
            val stand = level.getEntity(id)
            if (stand != null && !stand.isRemoved) {
                lastSeen[id] = stand.x to stand.z
                continue
            }
            val (x, z) = lastSeen.remove(id) ?: continue
            val dx = player.x - x
            val dz = player.z - z
            tracker.gone(id, byPlayer = dx * dx + dz * dz <= KILL_RANGE * KILL_RANGE)
        }
    }

    private fun hudLines(): List<HudLine> {
        if (!tracker.hasActivity) return emptyList()
        val cooldown = tracker.cooldownLeft(nowMs())
        return buildList {
            add(cooldownLine(cooldown?.takeIf { it > 0 }?.let { formatDuration(it + 999) }))
            for (kind in WormKind.entries) add(wormLine(kind, tracker.spawned(kind), tracker.killed(kind)))
            add(HudText.line("since scatha", tracker.sinceScatha.toString()))
            if (tracker.pets > 0) add(petsLine(tracker.pets))
        }
    }

    private fun previewLines(): List<HudLine> = listOf(
        cooldownLine("00:12"),
        wormLine(WormKind.WORM, 12, 10),
        wormLine(WormKind.SCATHA, 2, 2),
        HudText.line("since scatha", "4"),
        petsLine(1),
    )

    private fun cooldownLine(remaining: String?): HudLine =
        if (remaining == null) HudText.line("cooldown", "ready", HudText.GOOD) else HudText.line("cooldown", remaining, HudText.WARN)

    private fun wormLine(kind: WormKind, spawned: Number, killed: Number): HudLine =
        HudLine(HudText.line("${kind.label}s", spawned.toString()).spans + HudSpan(" ($killed killed)", HudText.MUTED))

    private fun petsLine(pets: Number): HudLine = HudText.line("scatha pets", pets.toString(), HudText.GOOD)

    private fun leaveWorld() {
        tracker.leaveWorld()
        lastSeen.clear()
        ticks = 0
    }

    private const val HUD = "HUD"
    private const val ALERTS = "Alerts"
    private const val CHAT = "Chat"
    private const val SPOT_RADIUS = 12.0
    private const val KILL_RANGE = 16.0
    private const val GONE_CHECK_INTERVAL = 5
}
