package dev.gsm.features.slayers

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatReceiveCheck
import dev.gsm.core.event.EntityRenderCheck
import dev.gsm.core.event.ParticleSpawnCheck
import dev.gsm.core.event.SoundPlayCheck
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.features.slayers.SlayerBossLogic.Family
import net.minecraft.world.entity.decoration.ArmorStand

@GsmFeature
internal object SlayerCleanup : Feature(
    "slayer_cleanup", "Slayer Cleanup", "hides slayer chat, particles and nametags and mutes mob sounds", Category.SLAYERS,
) {
    private val hideMinibossSpawnChat = group("Hide") { toggle("hide_miniboss_spawn_chat", "Hide Miniboss Spawn Messages") }
    private val hideAttunementSpam = group("Hide") { toggle("hide_attunement_spam", "Hide Attunement and Hellion Chat") }
    private val hideBossParticles = group("Hide") { toggle("hide_boss_particles", "Hide Particles During Your Boss") }
    private val hideSvenPups = group("Hide") { toggle("hide_sven_pup_names", "Hide Sven Pup Nametags") }
    private val mutedSounds = mapOf(
        Family.SVEN to group("Sounds") { toggle("mute_wolf_sounds", "Mute Wolf Sounds") },
        Family.TARANTULA to group("Sounds") { toggle("mute_spider_sounds", "Mute Spider Sounds") },
        Family.INFERNO to group("Sounds") { toggle("mute_blaze_sounds", "Mute Blaze Sounds") },
        Family.VOIDGLOOM to group("Sounds") { toggle("mute_enderman_sounds", "Mute Enderman Sounds") },
    )

    init {
        SlayerFight.follow(this)
        listen<ChatReceiveCheck>(GsmMod.events, handler = ::hideChat)
        listen<ParticleSpawnCheck>(GsmMod.events) { check ->
            if (hideBossParticles.value && GsmMod.skyBlock.inSkyBlock && SlayerFight.spawnedAtMs != null) check.cancel()
        }
        listen<EntityRenderCheck>(GsmMod.events, handler = ::hidePupName)
        listen<SoundPlayCheck>(GsmMod.events, handler = ::muteSound)
    }

    override fun onEnable() = SlayerFight.followerEnabled()

    override fun onDisable() = SlayerFight.followerDisabled()

    private fun hideChat(check: ChatReceiveCheck) {
        if (check.message.actionbar || !GsmMod.skyBlock.inSkyBlock) return
        val hidden = when (SlayerHelpersLogic.chatSpam(check.message.plain)) {
            SlayerHelpersLogic.ChatSpam.ATTUNEMENT -> hideAttunementSpam.value
            SlayerHelpersLogic.ChatSpam.MINIBOSS_SPAWN -> hideMinibossSpawnChat.value
            null -> false
        }
        if (hidden) check.hide()
    }

    private fun hidePupName(check: EntityRenderCheck) {
        if (!hideSvenPups.value || !GsmMod.skyBlock.inSkyBlock) return
        val stand = check.entity as? ArmorStand ?: return
        val name = stand.customName ?: return
        if (SlayerHelpersLogic.isSvenPupName(name.string)) check.hide()
    }

    private fun muteSound(check: SoundPlayCheck) {
        if (!GsmMod.skyBlock.inSkyBlock) return
        val family = SlayerHelpersLogic.soundFamily(check.sound.identifier.path) ?: return
        if (mutedSounds[family]?.value != true) return
        if (SlayerHelpersLogic.mutesOn(family, GsmMod.skyBlock.island, SlayerFight.questFamily)) check.cancel()
    }
}
