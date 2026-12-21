package dev.gsm.features.fishing

import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.EntityRenderCheck
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.SoundPlayCheck
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.client.resources.sounds.SoundInstance
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.player.Player
import net.minecraft.world.entity.projectile.FishingHook
import net.minecraft.world.phys.AABB

@GsmFeature
internal object FishingCleanup : Feature(
    "fishing_cleanup", "Fishing Cleanup", "hides other players fishing clutter and mutes loud sounds", Category.FISHING,
) {
    private val hideOthersBobbers = group("Hide") { toggle("hide_others_bobbers", "Hide Other Players Bobbers") }
    private val hideNearbyPlayers = group("Hide") { toggle("hide_nearby_players", "Hide Nearby Players While Fishing") }
    private val hidePlayerRadius = group("Hide") {
        slider("hide_player_radius", "Hide Player Radius", 8.0, 2.0..24.0, visibleWhen = { hideNearbyPlayers.value })
    }
    private val hideChumBuckets = group("Hide") { toggle("hide_chum_buckets", "Hide Other Players Chum Buckets") }
    private val hideTadgang = group("Hide") { toggle("hide_tadgang_nametags", "Hide Tadgang Nametags") }
    private val muteBanshee = group("Mute") { toggle("mute_banshee", "Mute Banshee Screams") }
    private val muteJadeDragon = group("Mute") { toggle("mute_jade_dragon", "Mute Jade Dragon") }
    private val muteReindrakeGifts = group("Mute") { toggle("mute_reindrake_gifts", "Mute Reindrake Gifts") }

    private var chumStands = emptySet<Int>()
    private var ticks = 0

    init {
        listen<ClientTickEvent>(GsmMod.events) { tick(it.client) }
        listen<EntityRenderCheck>(GsmMod.events, handler = ::hideEntity)
        listen<SoundPlayCheck>(GsmMod.events) { check -> if (muted(check.sound)) check.cancel() }
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
    }

    override fun onDisable() = clear()

    private fun tick(client: Minecraft) {
        val level = client.level ?: return
        val player = client.player ?: return
        if (++ticks % CHUM_SCAN_TICKS == 0) scanChumBuckets(level, player)
    }

    private fun scanChumBuckets(level: ClientLevel, player: LocalPlayer) {
        if (!hideChumBuckets.value || !GsmMod.skyBlock.inSkyBlock) {
            chumStands = emptySet()
            return
        }
        val stands = level.getEntitiesOfClass(ArmorStand::class.java, AABB.ofSize(player.position(), CHUM_SCAN_SIZE,
            CHUM_SCAN_SIZE, CHUM_SCAN_SIZE)).map { stand ->
            ChumBuckets.Stand(stand.id, stand.customName?.string, stand.x, stand.z,
                ChumBuckets.isBucket(stand.getItemBySlot(EquipmentSlot.HEAD).hoverName.string))
        }
        chumStands = ChumBuckets.hidden(stands, player.gameProfile.name())
    }

    private fun hideEntity(check: EntityRenderCheck) {
        when (val entity = check.entity) {
            is ArmorStand -> if (entity.id in chumStands || hidesTadgang(entity)) check.hide()
            is FishingHook -> if (hideOthersBobbers.value && GsmMod.skyBlock.inSkyBlock &&
                entity.playerOwner !== Minecraft.getInstance().player) check.hide()
            is Player -> if (hideNearbyPlayers.value && GsmMod.skyBlock.inSkyBlock && FishingSessionState.isFishing()) {
                val self = Minecraft.getInstance().player ?: return
                val radius = hidePlayerRadius.value
                if (entity !== self && entity.uuid.version() == 4 && entity.distanceToSqr(self) <= radius * radius) {
                    check.hide()
                }
            }
        }
    }

    private fun muted(sound: SoundInstance): Boolean = when (GsmMod.skyBlock.island) {
        SkyBlockIsland.BACKWATER_BAYOU -> muteBanshee.value && sound.identifier == BANSHEE_SOUND && resolved(sound).pitch < BANSHEE_MAX_PITCH
        SkyBlockIsland.GALATEA -> muteJadeDragon.value && FishingMutes.isJadeDragonSound(sound.identifier, GsmMod.skyBlock.area)
        SkyBlockIsland.JERRYS_WORKSHOP -> muteReindrakeGifts.value && FishingMutes.isGiftSound(sound.identifier) &&
            FishingMutes.isGiftVolume(resolved(sound).volume)
        else -> false
    }

    private fun resolved(sound: SoundInstance): SoundInstance {
        if (sound.sound == null) {
            //? if >=26.3 {
            /*sound.getOrResolve(Minecraft.getInstance().soundManager)
            *///?} else {
            sound.resolve(Minecraft.getInstance().soundManager)
            //?}
        }
        return sound
    }

    private fun hidesTadgang(stand: ArmorStand): Boolean =
        hideTadgang.value && GsmMod.skyBlock.island == SkyBlockIsland.GALATEA &&
            stand.customName?.string?.let(FishingMutes::isTadgangNametag) == true

    private fun clear() {
        chumStands = emptySet()
        ticks = 0
    }

    private const val CHUM_SCAN_TICKS = 10
    private const val CHUM_SCAN_SIZE = 48.0
    private const val BANSHEE_MAX_PITCH = 0.5f
    private val BANSHEE_SOUND = SoundEvents.GHAST_AMBIENT.location()
}
