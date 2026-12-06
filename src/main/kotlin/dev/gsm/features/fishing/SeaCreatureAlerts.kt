package dev.gsm.features.fishing

import dev.gsm.GsmMod
import dev.gsm.core.audio.GsmAudio
import dev.gsm.core.config.GsmPaths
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
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.ClientFeedback
import dev.gsm.util.formatCoins
import dev.gsm.util.formatDuration
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.resources.Identifier
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.phys.AABB
import java.nio.file.Files

@GsmFeature
internal object SeaCreatureAlerts : Feature(
    "sea_creature_alert", "Sea Creature Alerts", "alerts for chosen catches and double hooks", Category.FISHING,
) {
    val defaultAlertCreatures = FishingParsers.rareCreatures + "Bloated Mithril Grubber"
    private val rare = toggle("rare", "Creature Alerts", true)
    private val creatures = multiSelect("creatures", "Alert For", FishingParsers.seaCreatures, defaultAlertCreatures)
    private val double = toggle("double_hook", "Double Hook Alerts", true)
    private val party = toggle("party_chat", "Prefill Party Message")
    private val shareCoordinates = toggle("share_rare_sc_coords", "Share Rare Catch Coordinates")
        .describedAs("sends your coordinates in party chat")
    private val sound = toggle("sound", "Alert Sound", true)
    private val customSounds = group("Custom Sounds") { toggle("custom_sounds", "Custom Catch and Drop Sounds") }
    private val customSoundRules = group("Custom Sounds") {
        text("custom_sound_rules", "Sound Rules", "Lord Jawbus=minecraft:entity.ender_dragon.growl, Thunder=minecraft:entity.lightning_bolt.thunder")
            .describedAs("creature or drop=sound id or file in config/gsm/sounds, comma separated")
    }
    private val customSoundVolume = group("Custom Sounds") {
        slider("custom_sound_volume", "Custom Volume", 1.0, 0.0..2.0, visibleWhen = { customSounds.value })
    }
    private val othersRare = toggle("others_rare", "Nearby Rare Creatures from Others")
    private val catchChat = group("Chat") {
        dropdown("catch_chat", "Catch Message", CatchChat.entries.map { it.label }, CatchChat.NORMAL.label)
    }

    private val killTime = group("Own Rare Creatures") { toggle("kill_time", "Kill Time in Chat", true) }
    private val healthHud = group("Own Rare Creatures") {
        hud("own_health", "Own Sea Creature HP", HudBounds(x = 0f, y = 42f, anchor = HudAnchor.TOP_CENTER), listOf("Lord Jawbus: 69M/100M, 00:42"))
    }
    private val healthRows = group("Own Rare Creatures") { slider("health_rows", "Creatures Shown", 5.0, 1.0..20.0) }

    private enum class CatchChat(val label: String) { NORMAL("normal"), SHORT("short"), HIDDEN("hidden") }

    private val own = OwnSeaCreatures()
    private val others = OtherRareCreatures()
    private var ticks = 0

    fun alertsFor(catch: FishingCatch): Boolean =
        enabled && (wantsAlert(catch.creature) || (catch.quantity > 1 && double.value))

    fun wantsAlert(creature: String): Boolean = rare.value && creature in creatures.value

    fun sharesCoordinates(catch: FishingCatch): Boolean = shareCoordinates.value && catch.rare && wantsAlert(catch.creature)

    init {
        group("Custom Sounds") {
            action("open_sounds_folder", "Open Custom Sounds Folder") {
                val dir = GsmPaths.default.root.resolve("sounds")
                runCatching { Files.createDirectories(dir) }
                dev.gsm.util.FolderOpener.open(dir)
            }
        }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (!event.actionbar && customSounds.value) {
                FishingTrackerParsers.rareDropItem(event.plain)?.let { item ->
                    CustomCatchSounds.play(item, customSoundRules.value, customSoundVolume.value.toFloat())
                }
            }
        }
        listen<ChatReceiveCheck>(GsmMod.events) { check ->
            if (catchChatMode() == CatchChat.NORMAL || check.message.actionbar) return@listen
            val plain = check.message.plain
            if (FishingParsers.doubleHook(plain) || FishingParsers.caughtCreature(plain) != null) check.hide()
        }
        listen<FishingCatch>(GsmMod.events) { catch ->
            if (catch.rare) repeat(catch.quantity) { own.caught(catch.creature, catch.time) }
            if (catchChatMode() == CatchChat.SHORT) ClientFeedback.sendClientMessage(FishingParsers.shortCatch(catch.creature, catch.quantity))
            val playedCustom = customSounds.value && CustomCatchSounds.play(catch.creature, customSoundRules.value, customSoundVolume.value.toFloat())
            if (!alertsFor(catch)) return@listen
            val doubled = catch.quantity > 1 && double.value
            ClientFeedback.sendTitle(catch.creature, if (doubled) "double hook" else "")
            if (sound.value && !playedCustom) ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP)
            if (wantsAlert(catch.creature) && party.value) {
                val player = Minecraft.getInstance().player ?: return@listen
                val pos = player.blockPosition()
                val share = "[GSM] ${catch.creature} at ${ClientFeedback.formatCoords(pos.x, pos.y, pos.z)}"
                ClientFeedback.prefillChat("${catch.creature.lowercase()}, click to share coords", "/pc $share")
            }
        }
        listen<FishingCatch>(GsmMod.events, handler = ::sendCoordinates)
        listen<ClientTickEvent>(GsmMod.events) { if (++ticks % OWN_SCAN_TICKS == 0) trackOwn(it.client) }
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        HudManager.registerLineHud(
            this, healthHud,
            preview = { listOf(healthLine("Lord Jawbus", 69_000_000.0, 100_000_000.0, 42_000L)) },
            lines = ::healthLines,
        )
    }

    override fun onDisable() = clear()

    private fun clear() {
        own.clear()
        others.clear()
    }

    private fun sendCoordinates(catch: FishingCatch) {
        if (!GsmMod.skyBlock.inSkyBlock || !sharesCoordinates(catch)) return
        val position = Minecraft.getInstance().player?.blockPosition() ?: return
        ClientFeedback.sendPartyChat(ClientFeedback.formatCoords(position.x, position.y, position.z, "${catch.creature}!"))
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

    private fun healthLines(): List<HudLine> {
        val now = nowMs()
        return own.visible.take(healthRows.value.toInt()).map { creature ->
            healthLine(creature.creature, creature.health, creature.maxHealth, now - creature.spawnedAt)
        }
    }

    private fun healthLine(creature: String, health: Double?, maxHealth: Double?, aliveMs: Long): HudLine = HudLine(listOf(
        HudSpan("$creature: ", HudText.LABEL),
        HudSpan(health?.let(::formatCoins) ?: "?", healthColor(health, maxHealth)),
        HudSpan(maxHealth?.let { "/${formatCoins(it)}" }.orEmpty(), HudText.VALUE),
        HudSpan(", ${formatDuration(aliveMs)}", HudText.MUTED),
    ))

    private fun healthColor(health: Double?, maxHealth: Double?): Int {
        if (health == null) return HudText.MUTED
        if (maxHealth == null || maxHealth <= 0.0) return HudText.VALUE
        val fraction = health / maxHealth
        return when {
            fraction > HIGH_HEALTH -> HudText.GOOD
            fraction > LOW_HEALTH -> HudText.WARN
            else -> HudText.BAD
        }
    }

    private const val OWN_SCAN_TICKS = 5
    private const val HIGH_HEALTH = 0.5
    private const val LOW_HEALTH = 0.25
    private const val OWN_SCAN_SIZE = 64.0
}

internal object CustomCatchSounds {
    fun parseRules(raw: String): Map<String, String> = buildMap {
        for (entry in raw.split(',')) {
            val eq = entry.indexOf('=')
            if (eq <= 0) continue
            val key = entry.substring(0, eq).trim().lowercase()
            val target = entry.substring(eq + 1).trim()
            if (key.isNotEmpty() && target.isNotEmpty()) put(key, target)
        }
    }

    fun resolveTarget(key: String, rawRules: String): String? = parseRules(rawRules)[key.trim().lowercase()]

    fun play(key: String, rawRules: String, volume: Float): Boolean {
        val target = resolveTarget(key, rawRules) ?: return false
        val safeName = target.substringAfterLast('/').substringAfterLast('\\')
        if (target.endsWith(".ogg", ignoreCase = true) || target.endsWith(".wav", ignoreCase = true)) {
            val file = GsmPaths.default.root.resolve("sounds").resolve(safeName)
            if (!Files.isRegularFile(file)) return false
            GsmAudio.playFile(file, volume = volume.coerceIn(0f, 2f))
            return true
        }
        val id = Identifier.tryParse(target) ?: return false
        val sound = BuiltInRegistries.SOUND_EVENT.getOptional(id).orElse(null) ?: return false
        ClientFeedback.playSound(sound, volume = volume.coerceIn(0f, 2f), pitch = 1f)
        return true
    }
}
