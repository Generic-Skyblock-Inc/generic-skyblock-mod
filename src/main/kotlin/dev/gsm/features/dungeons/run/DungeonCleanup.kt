package dev.gsm.features.dungeons.run

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ChatReceiveCheck
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.EntityRenderCheck
import dev.gsm.core.event.ParticleSpawnCheck
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.dungeons.DungeonState
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.entity.player.Player

@GsmFeature
internal object DungeonCleanup : Feature(
    "dungeon_cleanup", "Dungeon Cleanup", "hides dungeon chat spam and clutter", Category.DUNGEONS,
    setOf(SkyBlockIsland.CATACOMBS),
) {
    private val hiddenMessages = multiSelect(
        "hidden_messages", "Hide Messages", DungeonChatSpam.entries.map(DungeonChatSpam::label),
        DungeonChatSpam.entries.mapTo(mutableSetOf(), DungeonChatSpam::label),
    )
    private val hiddenClutter = multiSelect(
        "hidden_clutter", "Hide Clutter", DungeonClutter.entries.map(DungeonClutter::label),
        DungeonClutter.entries.mapTo(mutableSetOf(), DungeonClutter::label),
    )
    private val cleanEnd = toggle("clean_end", "Clean End", true)
        .describedAs("hides mobs and particles after the boss dies")
    private val hideNonStarNametags = toggle("hide_non_star_nametags", "Hide Non-Star Mob Nametags")
        .describedAs("keeps starred mobs, blazes, minibosses, fels, keys and bosses visible")

    private const val CLUTTER_CACHE_TICKS = 20

    private val cleanEndState = CleanEndState()
    private val clutterById = mutableMapOf<Int, DungeonClutter?>()
    private var ticksUntilCacheReset = 0
    private var run = -1

    init {
        listen<ChatReceiveCheck>(GsmMod.events) { check ->
            if (check.message.actionbar) return@listen
            val spam = DungeonChatSpamRules.classify(check.message.plain) ?: return@listen
            if (spam.label in hiddenMessages.value) check.hide()
        }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (!event.actionbar) {
                syncRun()
                cleanEndState.observe(event.plain)
            }
        }
        listen<ClientTickEvent>(GsmMod.events) {
            syncRun()
            if (ticksUntilCacheReset-- > 0) return@listen
            ticksUntilCacheReset = CLUTTER_CACHE_TICKS
            clutterById.clear()
        }
        listen<EntityRenderCheck>(GsmMod.events) { check ->
            if (hides(check.entity)) check.hide()
        }
        listen<ParticleSpawnCheck>(GsmMod.events) { check ->
            if (cleanEndActive()) check.cancel()
        }
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
    }

    override fun onDisable() = clear()

    private fun clear() {
        cleanEndState.clear()
        clutterById.clear()
        ticksUntilCacheReset = 0
    }

    private fun syncRun() {
        if (run == DungeonState.run) return
        run = DungeonState.run
        clear()
    }

    private fun cleanEndActive() = cleanEnd.value && run == DungeonState.run && cleanEndState.bossDefeated

    private fun hides(entity: Entity): Boolean {
        if (entity is Player) return false
        syncRun()
        if (cleanEndActive() && !(entity is ArmorStand && !entity.hasCustomName())) return true
        if (hideNonStarNametags.value && entity is ArmorStand && entity.isInvisible && entity.hasCustomName() &&
            DungeonClutterRules.isHideableNonStarNametag(entity.customName?.string)
        ) return true
        val selected = hiddenClutter.value
        if (selected.isEmpty()) return false
        val clutter = clutterById.getOrPut(entity.id) { clutterOf(entity) } ?: return false
        return clutter.label in selected
    }

    private fun clutterOf(entity: Entity): DungeonClutter? = when (entity) {
        is ItemEntity -> DungeonClutterRules.forItem(entity.item.hoverName.string)
        is ArmorStand -> DungeonClutterRules.forArmorStand(
            entity.customName?.string,
            entity.getItemBySlot(EquipmentSlot.HEAD).takeUnless { it.isEmpty }?.hoverName?.string,
        )
        else -> null
    }
}
