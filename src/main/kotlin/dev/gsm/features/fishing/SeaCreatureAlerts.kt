package dev.gsm.features.fishing

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ChatReceiveCheck
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.crimson.VanquisherAlert
import dev.gsm.ui.hud.HudManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.formatCoins
import dev.gsm.util.formatDuration
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.core.BlockPos
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.phys.AABB

@GsmFeature
internal object SeaCreatureAlerts : Feature(
    "sea_creature_alert", "Sea Creature Alerts", "alerts for chosen catches and double hooks", Category.FISHING,
) {
    val defaultAlertCreatures = FishingParsers.rareCreatures + "Bloated Mithril Grubber"
    private val rare = toggle("rare", "creature alerts", true)
    private val creatures = multiSelect("creatures", "alert for", FishingParsers.seaCreatures, defaultAlertCreatures)
    private val double = toggle("double_hook", "double hook alerts", true)
    private val party = toggle("party_chat", "prefill party message")
    private val sound = toggle("sound", "alert sound", true)
    private val othersRare = toggle("others_rare", "nearby rare creatures from others")
    private val catchChat = group("Chat") {
        dropdown("catch_chat", "catch message", CatchChat.entries.map { it.label }, CatchChat.NORMAL.label)
    }

    private val vanquisher = toggle("vanquisher", "vanquisher alert")

    private val killTime = group("Own rare creatures") { toggle("kill_time", "kill time in chat", true) }
    private val healthHud = group("Own rare creatures") {
        hud("own_health", "own sea creature hp", HudBounds(x = 0f, y = 42f, anchor = HudAnchor.TOP_CENTER), listOf("Lord Jawbus: 69M/100M, 00:42"))
    }
    private val healthRows = group("Own rare creatures") { slider("health_rows", "creatures shown", 5.0, 1.0..20.0) }

    private enum class CatchChat(val label: String) { NORMAL("normal"), SHORT("short"), HIDDEN("hidden") }

    private val own = OwnSeaCreatures()
    private val others = OtherRareCreatures()
    private var ticks = 0

    fun alertsFor(catch: FishingCatch): Boolean =
        enabled && (wantsAlert(catch.creature) || (catch.quantity > 1 && double.value))

    fun wantsAlert(creature: String): Boolean = rare.value && creature in creatures.value

    init {
        listen<ChatReceiveCheck>(GsmMod.events) { check ->
            if (catchChatMode() == CatchChat.NORMAL || check.message.actionbar) return@listen
            val plain = check.message.plain
            if (FishingParsers.doubleHook(plain) || FishingParsers.caughtCreature(plain) != null) check.hide()
        }
        listen<FishingCatch>(GsmMod.events) { catch ->
            if (catch.rare) repeat(catch.quantity) { own.caught(catch.creature, catch.time) }
            if (catchChatMode() == CatchChat.SHORT) ClientFeedback.sendClientMessage(FishingParsers.shortCatch(catch.creature, catch.quantity))
            if (!alertsFor(catch)) return@listen
            val doubled = catch.quantity > 1 && double.value
            ClientFeedback.sendTitle(catch.creature, if (doubled) "double hook" else "")
            if (sound.value) ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP)
            if (wantsAlert(catch.creature) && party.value) {
                val player = Minecraft.getInstance().player ?: return@listen
                val pos = player.blockPosition()
                val share = "[GSM] ${catch.creature} at ${ClientFeedback.formatCoords(pos.x, pos.y, pos.z)}"
                ClientFeedback.prefillChat("${catch.creature.lowercase()}, click to share coords", "/pc $share")
            }
        }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (!event.actionbar && vanquisher.value && GsmMod.skyBlock.island == SkyBlockIsland.CRIMSON_ISLE &&
                FishingParsers.isVanquisher(event.plain) && !VanquisherAlert.active
            ) {
                ClientFeedback.sendTitle("Vanquisher", "Crimson Isle")
                ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP)
            }
        }
        listen<ClientTickEvent>(GsmMod.events) { if (++ticks % OWN_SCAN_TICKS == 0) trackOwn(it.client) }
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        HudManager.registerTextHud(this, healthHud, ::healthLines)
    }

    override fun onDisable() = clear()

    private fun clear() {
        own.clear()
        others.clear()
    }

    private fun catchChatMode(): CatchChat = CatchChat.entries.firstOrNull { it.label == catchChat.value } ?: CatchChat.NORMAL

    private fun trackOwn(client: Minecraft) {
        if (!GsmMod.skyBlock.inSkyBlock) return
        val level = client.level ?: return
        val player = client.player ?: return
        val stands = level.getEntitiesOfClass(ArmorStand::class.java,
            AABB.ofSize(player.position(), OWN_SCAN_SIZE, OWN_SCAN_SIZE, OWN_SCAN_SIZE)) { it.isAlive && it.hasCustomName() }
        val sightings = stands.mapNotNull { stand ->
            val plate = stand.customName?.string?.let(FishingParsers::nameplate) ?: return@mapNotNull null
            if (plate.health == null) return@mapNotNull null
            OwnSeaCreatures.Sighting(stand.id, plate.creature, plate.health, plate.maxHealth, stand.position(),
                player.hasLineOfSight(stand))
        }
        val now = nowMs()
        val kills = own.observe(sightings, player.position(), now) { position ->
            val pos = BlockPos.containing(position)
            level.hasChunk(pos.x shr 4, pos.z shr 4)
        }
        for (kill in kills) {
            if (killTime.value) ClientFeedback.sendClientMessage("${kill.creature} died in ${OwnSeaCreatures.formatKillTime(kill.millis)}")
        }
        val spotted = others.observe(sightings, own, now)
        if (!othersRare.value) return
        for (creature in spotted) {
            ClientFeedback.sendTitle(creature, "nearby")
            if (sound.value) ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP)
        }
    }

    private fun healthLines(): List<String> {
        val now = nowMs()
        return own.visible.take(healthRows.value.toInt()).map { creature ->
            val health = creature.health?.let(::formatCoins) ?: "?"
            val max = creature.maxHealth?.let { "/${formatCoins(it)}" }.orEmpty()
            "${creature.creature}: $health$max, ${formatDuration(now - creature.spawnedAt)}"
        }
    }

    private const val OWN_SCAN_TICKS = 5
    private const val OWN_SCAN_SIZE = 64.0
}
