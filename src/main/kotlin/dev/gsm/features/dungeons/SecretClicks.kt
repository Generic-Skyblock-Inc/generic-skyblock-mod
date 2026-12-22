package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.event.SoundEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.dungeons.DungeonUtilityLogic.SecretChimeTracker
import dev.gsm.features.dungeons.DungeonUtilityLogic.SecretChimeTracker.Kind
import dev.gsm.features.inventory.ContainerSearch
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ColorUtil
import dev.gsm.util.InputUtil
import dev.gsm.util.WorldRenderUtil
import net.fabricmc.fabric.api.event.player.UseBlockCallback
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.sounds.SoundEvents
import net.minecraft.util.ARGB
import net.minecraft.world.InteractionResult
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.ChestBlock
import net.minecraft.world.level.block.entity.SkullBlockEntity
import net.minecraft.world.level.block.state.properties.BlockStateProperties
import net.minecraft.world.level.block.state.properties.ChestType
import net.minecraft.world.phys.AABB

@GsmFeature
internal object SecretClicks : Feature(
    "secret_clicks", "Secret Clicks", "chime and boxes on clicked secrets", Category.DUNGEONS,
    islands = setOf(SkyBlockIsland.CATACOMBS), defaultEnabled = true,
) {
    private val secretChime = group("Secret Chime") { toggle("secret_chime", "Secret Chime", true) }
    private val secretPitch = group("Secret Chime") {
        slider("secret_pitch", "Chime Pitch", 1.35, 0.5..2.0, visibleWhen = { secretChime.value })
    }
    private val secretBoxes = group("Secret Boxes") { toggle("secret_boxes", "Highlight Clicked Secrets", true) }
    private val secretBoxColor = group("Secret Boxes") {
        color("secret_box_color", "Box Color", 0xFFFFAA00.toInt(), visibleWhen = { secretBoxes.value })
    }
    private val lockedBoxColor = group("Secret Boxes") {
        color("locked_box_color", "Locked Chest Color", 0xFFFF5555.toInt(), visibleWhen = { secretBoxes.value })
    }
    private val secretBoxSeconds = group("Secret Boxes") {
        slider("secret_box_seconds", "Seconds Shown", 7.0, 1.0..30.0, visibleWhen = { secretBoxes.value })
    }
    private val anyKeyClosesChest = group("Secret Chests") { toggle("any_key_closes_chest", "Any Key Closes Secret Chests") }

    private const val TICKS_PER_SECOND = 20
    private const val BAT_RANGE = 12.0
    private const val BOX_FILL_ALPHA = 0x40

    private val secrets = SecretChimeTracker()
    private val clickedSecrets = ClickedSecretBoxes()
    private var tick = 0L

    init {
        listen<ClientTickEvent>(GsmMod.events, handler = ::onTick)
        listen<SoundEvent>(GsmMod.events, handler = ::onSound)
        listen<ChatMessageEvent>(GsmMod.events, handler = ::onChat)
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        listen<KeyPressEvent>(GsmMod.events, priority = 20, handler = ::closeSecretChest)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        UseBlockCallback.EVENT.register { player, level, _, hit ->
            if (level is ClientLevel && player is LocalPlayer && active() && inCatacombs() && tracksSecrets()) {
                recordSecret(level, hit.blockPos)
            }
            InteractionResult.PASS
        }
    }

    override fun onDisable() = clear()

    private fun active() = enabled && GsmMod.skyBlock.inSkyBlock

    private fun inCatacombs() = GsmMod.skyBlock.island == SkyBlockIsland.CATACOMBS

    private fun tracksSecrets() = secretChime.value || secretBoxes.value

    private fun showsSecretBoxes() = inCatacombs() && secretBoxes.value && DungeonState.progress?.bossEntered != true

    private fun boxTicks() = (secretBoxSeconds.value * TICKS_PER_SECOND).toLong()

    private fun recordSecret(level: ClientLevel, position: BlockPos) {
        val state = level.getBlockState(position)
        val kind = when (state.block) {
            Blocks.CHEST, Blocks.TRAPPED_CHEST -> Kind.CHEST
            Blocks.LEVER -> Kind.LEVER
            Blocks.PLAYER_HEAD, Blocks.PLAYER_WALL_HEAD -> {
                val skull = level.getBlockEntity(position) as? SkullBlockEntity ?: return
                val ownerId = skull.ownerProfile?.partialProfile()?.id?.toString()
                if (SecretWaypointLogic.skullType(ownerId) != SecretWaypointLogic.SecretType.ESSENCE) return
                Kind.ESSENCE
            }
            else -> return
        }
        val target = if (kind == Kind.CHEST && state.getValue(BlockStateProperties.CHEST_TYPE) == ChestType.RIGHT) {
            position.relative(ChestBlock.getConnectedDirection(state))
        } else {
            position
        }
        if (showsSecretBoxes()) addSecretBox(level, target, chest = kind == Kind.CHEST)
        if (!secretChime.value) return
        if (secrets.observe(SecretChimeTracker.Secret(target.asLong(), kind), tick, 0L)) {
            repeat(secrets.drain(tick)) {
                ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP, volume = 0.8f, pitch = secretPitch.value.toFloat())
            }
        }
    }

    private fun addSecretBox(level: ClientLevel, position: BlockPos, chest: Boolean) {
        val shape = level.getBlockState(position).getShape(level, position)
        val area = if (shape.isEmpty) AABB(position) else shape.bounds().move(position)
        clickedSecrets.add(area, chest, tick, boxTicks())
    }

    private fun onTick(event: ClientTickEvent) {
        if (!active() || event.client.player == null || event.client.level == null) {
            clear()
            return
        }
        tick++
        clickedSecrets.expire(tick)
        if (!showsSecretBoxes()) clickedSecrets.clear()
        if (inCatacombs() && secretChime.value) {
            repeat(secrets.drain(tick)) {
                ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP, volume = 0.8f, pitch = secretPitch.value.toFloat())
            }
        } else {
            secrets.clear()
        }
    }

    private fun onSound(event: SoundEvent) {
        if (!active() || !tracksSecrets() || !inCatacombs()) return
        val player = Minecraft.getInstance().player ?: return
        val sound = event.sound
        if (sound.identifier != SoundEvents.BAT_DEATH.location()) return
        if (player.distanceToSqr(sound.x, sound.y, sound.z) > BAT_RANGE * BAT_RANGE) return
        val pos = BlockPos.containing(sound.x, sound.y, sound.z)
        if (secretChime.value) secrets.observe(SecretChimeTracker.Secret(pos.asLong(), Kind.BAT), tick)
        if (showsSecretBoxes()) clickedSecrets.add(AABB(pos), chest = false, tick, boxTicks())
    }

    private fun onChat(event: ChatMessageEvent) {
        if (!active() || event.actionbar || !inCatacombs() || event.plain.trim() != "That chest is locked!") return
        if (secretChime.value) {
            secrets.undoLockedChest()
            ClientFeedback.playSound(SoundEvents.VILLAGER_NO, volume = 0.8f, pitch = 1f)
        }
        if (secretBoxes.value) clickedSecrets.lockLastChest()
    }

    private fun closeSecretChest(event: KeyPressEvent) {
        if (!anyKeyClosesChest.value || !inCatacombs() || event.consumed || ContainerSearch.screenTakesText()) return
        val client = Minecraft.getInstance()
        val screen = client.gui.screen() as? AbstractContainerScreen<*> ?: return
        if (!SecretChestMenu.isSecretChest(screen.title.string)) return
        val player = client.player ?: return
        val options = client.options
        val input = InputUtil.input(event.key)
        val passThrough = options.keyUp.matches(input) ||
            options.keyDown.matches(input) ||
            options.keyLeft.matches(input) ||
            options.keyRight.matches(input) ||
            options.keyJump.matches(input) ||
            options.keyShift.matches(input) ||
            options.keySprint.matches(input) ||
            options.keyHotbarSlots.any { it.matches(input) }
        if (!passThrough) event.consume()
        player.closeContainer()
    }

    private fun render(event: WorldRenderEvent) {
        if (!active()) return
        val boxes = clickedSecrets.active
        if (boxes.isEmpty()) return
        WorldRenderUtil.drawGizmos(event.context) {
            for (box in boxes) {
                val color = ARGB.opaque(if (box.locked) lockedBoxColor.value else secretBoxColor.value)
                WorldRenderUtil.emitBox(this, box.area, color, ColorUtil.withAlpha(color, BOX_FILL_ALPHA))
            }
        }
    }

    private fun clear() {
        tick = 0
        secrets.clear()
        clickedSecrets.clear()
    }
}

internal class ClickedSecretBoxes {
    class Box(val area: AABB, val expiresAtTick: Long, val chest: Boolean) {
        var locked = false
            private set

        fun lock() {
            locked = true
        }
    }

    private val boxes = ArrayDeque<Box>()
    val active: List<Box> get() = boxes

    fun add(area: AABB, chest: Boolean, tick: Long, durationTicks: Long): Boolean {
        if (boxes.any { it.area.intersects(area) }) return false
        boxes.addLast(Box(area, tick + durationTicks, chest))
        return true
    }

    fun lockLastChest(): Boolean {
        val box = boxes.lastOrNull { it.chest } ?: return false
        box.lock()
        return true
    }

    fun expire(tick: Long) {
        boxes.removeAll { it.expiresAtTick <= tick }
    }

    fun clear() = boxes.clear()
}
