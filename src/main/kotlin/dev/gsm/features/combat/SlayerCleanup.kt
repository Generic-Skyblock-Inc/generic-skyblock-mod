package dev.gsm.features.combat

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatReceiveCheck
import dev.gsm.core.event.EntityRenderCheck
import dev.gsm.core.event.ParticleSpawnCheck
import dev.gsm.core.event.SoundPlayCheck
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.features.combat.SlayerBossLogic.Family
import net.minecraft.world.entity.decoration.ArmorStand

@GsmFeature
internal object SlayerCleanup : Feature(
    "slayer_cleanup", "Slayer Cleanup", "hides slayer chat, particles and nametags and mutes mob sounds", Category.COMBAT,
) {
    enum class Hidden(val label: String) {
        MINIBOSS_SPAWN_CHAT("Miniboss Spawn Messages"), ATTUNEMENT_CHAT("Attunement and Hellion Chat"),
        BOSS_PARTICLES("Particles During Your Boss"), SVEN_PUP_NAMES("Sven Pup Nametags"),
    }
    enum class Muted(val label: String, val family: Family) {
        WOLF("Wolf", Family.SVEN), SPIDER("Spider", Family.TARANTULA), BLAZE("Blaze", Family.INFERNO),
        ENDERMAN("Enderman", Family.VOIDGLOOM),
    }

    private val hidden = multiSelect("hidden", "Hide", Hidden.entries.map(Hidden::label))
    private val muted = multiSelect("muted", "Mute Sounds", Muted.entries.map(Muted::label))

    init {
        SlayerFight.follow(this)
        listen<ChatReceiveCheck>(GsmMod.events, handler = ::hideChat)
        listen<ParticleSpawnCheck>(GsmMod.events) { check ->
            if (Hidden.BOSS_PARTICLES.label in hidden.value && GsmMod.skyBlock.inSkyBlock && SlayerFight.spawnedAtMs != null) {
                check.cancel()
            }
        }
        listen<EntityRenderCheck>(GsmMod.events, handler = ::hidePupName)
        listen<SoundPlayCheck>(GsmMod.events, handler = ::muteSound)
    }

    override fun onEnable() = SlayerFight.followerEnabled()

    override fun onDisable() = SlayerFight.followerDisabled()

    private fun hideChat(check: ChatReceiveCheck) {
        if (check.message.actionbar || !GsmMod.skyBlock.inSkyBlock) return
        val spam = when (SlayerHelpersLogic.chatSpam(check.message.plain)) {
            SlayerHelpersLogic.ChatSpam.ATTUNEMENT -> Hidden.ATTUNEMENT_CHAT
            SlayerHelpersLogic.ChatSpam.MINIBOSS_SPAWN -> Hidden.MINIBOSS_SPAWN_CHAT
            null -> return
        }
        if (spam.label in hidden.value) check.hide()
    }

    private fun hidePupName(check: EntityRenderCheck) {
        if (Hidden.SVEN_PUP_NAMES.label !in hidden.value || !GsmMod.skyBlock.inSkyBlock) return
        val stand = check.entity as? ArmorStand ?: return
        val name = stand.customName ?: return
        if (SlayerHelpersLogic.isSvenPupName(name.string)) check.hide()
    }

    private fun muteSound(check: SoundPlayCheck) {
        if (!GsmMod.skyBlock.inSkyBlock) return
        val family = SlayerHelpersLogic.soundFamily(check.sound.identifier.path) ?: return
        if (Muted.entries.none { it.family == family && it.label in muted.value }) return
        if (SlayerHelpersLogic.mutesOn(family, GsmMod.skyBlock.island, SlayerFight.questFamily)) check.cancel()
    }
}
