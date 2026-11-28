package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.SoundEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.dungeons.DungeonUtilityLogic.RagnarockTracker.Phase
import dev.gsm.features.dungeons.DungeonUtilityLogic.SecretChimeTracker
import dev.gsm.features.dungeons.DungeonUtilityLogic.SecretChimeTracker.Kind
import dev.gsm.ui.hud.HudContent
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.WorldRenderUtil
import net.fabricmc.fabric.api.event.player.UseBlockCallback
import net.fabricmc.fabric.api.event.player.UseItemCallback
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.sounds.SoundEvents
import net.minecraft.util.ARGB
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.ChestBlock
import net.minecraft.world.level.block.entity.SkullBlockEntity
import net.minecraft.world.level.block.state.properties.BlockStateProperties
import net.minecraft.world.level.block.state.properties.ChestType
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3

internal object DungeonUtility : Feature(
    "dungeon_utility", "Dungeon Combat & Secret Utils", "ability timers and a secret chime",
    Category.DUNGEONS, islands = emptySet(), defaultEnabled = true,
) {
    private val ragTimer = group("Ragnarock") { toggle("ragnarock_timer", "Ragnarock timer", true) }
    private val ragPopup = group("Ragnarock") { toggle("ragnarock_popup", "Strength buff popup", true) }
    private val gyroTimer = group("Gyrokinetic Wand") { toggle("gyro_timer", "Gyro cooldown", true) }
    private val gyroPreview = group("Gyrokinetic Wand") { toggle("gyro_preview", "Radius preview", true) }
    private val gyroReadyColor = group("Gyrokinetic Wand") { color("gyro_ready_color", "Ready color", 0x55FF55) }
    private val gyroCooldownColor = group("Gyrokinetic Wand") { color("gyro_cooldown_color", "Cooldown color", 0xFFAA33) }
    private val secretChime = group("Secret Chime") { toggle("secret_chime", "Secret chime", true) }
    private val secretPitch = group("Secret Chime") { slider("secret_pitch", "Chime pitch", 1.35, 0.5..2.0) }
    private val utilityHud = group("HUD") {
        hud("utility_hud", "Utility cooldowns", HudBounds(x = 6f, y = 102f, anchor = HudAnchor.TOP_CENTER))
    }

    private const val RAG_AXE = "RAGNAROCK_AXE"
    private const val GYRO_WAND = "GYROKINETIC_WAND"
    private const val ESSENCE_TEXTURE = "eyJ0ZXh0dXJlcyI6eyJTS0lOIjp7InVybCI6Imh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0L3RleHR1cmUvYzRkYjRhZGZhOWJmNDhmZjVkNDE3MDdhZTM0ZWE3OGJkMjM3MTY1OWZjZDhjZDg5MzQ3NDlhZjRjY2U5YiJ9fX0="
    private const val RING_SEGMENTS = 64
    private const val GYRO_RADIUS = 10.0

    private val ragnarock = DungeonUtilityLogic.RagnarockTracker()
    private val gyro = DungeonUtilityLogic.GyroTracker()
    private val secrets = SecretChimeTracker()
    private val wolfDeathSounds = SoundEvents.WOLF_SOUNDS.values.map {
        it.adultSounds().deathSound().value().location()
    }.toSet()
    private val hudPreview = HudContent(listOf(
        timerLine("Ragnarock", "Casting", 47, HudText.YELLOW),
        timerLine("Gyro", null, 365, HudText.YELLOW),
    ))

    private data class PendingUse(val tick: Long, val slot: Int)

    private var tick = 0L
    private var ragUse: PendingUse? = null
    private var gyroUse: PendingUse? = null
    private var castingSlot: Int? = null
    private var lastHealth: Float? = null
    private var lastSkyBlockHealth: Int? = null
    private var lastHurtTime = 0
    private var gyroCenter: Vec3? = null
    private var currentHud: HudContent? = null

    init {
        listen<ClientTickEvent>(GsmMod.events, handler = ::onTick)
        listen<SoundEvent>(GsmMod.events, handler = ::onSound)
        listen<ChatMessageEvent>(GsmMod.events, handler = ::onChat)
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        HudManager.registerCustomHud(this, utilityHud) { preview ->
            if (preview) hudPreview else currentHud?.takeIf { GsmMod.skyBlock.inSkyBlock }
        }

        UseItemCallback.EVENT.register { player, level, hand ->
            if (level is ClientLevel && player is LocalPlayer && hand == InteractionHand.MAIN_HAND && active()) {
                recordUse(player)
            }
            InteractionResult.PASS
        }
        UseBlockCallback.EVENT.register { player, level, hand, hit ->
            if (level is ClientLevel && player is LocalPlayer && active()) {
                if (hand == InteractionHand.MAIN_HAND) recordUse(player)
                if (inCatacombs() && secretChime.value) recordSecret(level, player, hit.blockPos)
            }
            InteractionResult.PASS
        }
    }

    override fun onDisable() = clear()

    private fun active() = enabled && GsmMod.skyBlock.inSkyBlock

    private fun inCatacombs() = GsmMod.skyBlock.island == SkyBlockIsland.CATACOMBS

    private fun trackRagnarock() = ragTimer.value || ragPopup.value

    private fun heldId(player: LocalPlayer) = SkyBlockItemUtil.metadata(player.mainHandItem).id

    private fun recordUse(player: LocalPlayer) {
        val use = PendingUse(tick, player.inventory.selectedSlot)
        when (heldId(player)) {
            RAG_AXE -> if (trackRagnarock()) ragUse = use
            GYRO_WAND -> if (gyroTimer.value || gyroPreview.value) gyroUse = use
        }
    }

    private fun recordSecret(level: ClientLevel, player: LocalPlayer, position: BlockPos) {
        val state = level.getBlockState(position)
        val kind = when (state.block) {
            Blocks.CHEST, Blocks.TRAPPED_CHEST -> Kind.CHEST
            Blocks.LEVER -> Kind.LEVER
            Blocks.PLAYER_HEAD, Blocks.PLAYER_WALL_HEAD -> {
                val skull = level.getBlockEntity(position) as? SkullBlockEntity ?: return
                val profile = skull.ownerProfile?.partialProfile() ?: return
                if (profile.properties.get("textures").none { it.value == ESSENCE_TEXTURE }) return
                Kind.ESSENCE
            }
            else -> return
        }
        val target = if (kind == Kind.CHEST && state.getValue(BlockStateProperties.CHEST_TYPE) == ChestType.RIGHT) {
            position.relative(ChestBlock.getConnectedDirection(state))
        } else {
            position
        }
        val latency = player.connection.getPlayerInfo(player.uuid)?.latency ?: 0
        val chestWait = 8L + (latency.coerceIn(0, 1_000) + 49) / 50
        secrets.observe(SecretChimeTracker.Secret(target.asLong(), kind), tick, chestWait)
    }

    private fun onTick(event: ClientTickEvent) {
        val player = event.client.player
        val level = event.client.level
        if (!active() || player == null || level == null) {
            clear()
            return
        }
        tick++
        val held = heldId(player)
        val health = player.health + player.absorptionAmount
        val skyBlockHealth = GsmMod.skyBlock.health
        val tookDamage = player.hurtTime > lastHurtTime || lastHealth?.let { health < it } == true ||
            (skyBlockHealth != null && lastSkyBlockHealth?.let { skyBlockHealth < it } == true)
        val slot = player.inventory.selectedSlot
        if (tookDamage || held != RAG_AXE || ragUse?.slot != slot || (ragUse?.let { tick - it.tick > 20 } == true)) {
            ragUse = null
        }
        if (tookDamage || held != RAG_AXE || castingSlot != slot) cancelCast()
        if (!trackRagnarock()) ragnarock.clear()
        lastHealth = health
        lastSkyBlockHealth = skyBlockHealth
        lastHurtTime = player.hurtTime

        gyroCenter = if (gyroPreview.value && held == GYRO_WAND) findRingCenter(player, level) else null
        updateHud()
        if (inCatacombs() && secretChime.value) {
            repeat(secrets.drain(tick)) {
                ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP, volume = 0.8f, pitch = secretPitch.value.toFloat())
            }
        } else {
            secrets.clear()
        }
    }

    private fun cancelCast() {
        ragnarock.cancelCast()
        castingSlot = null
    }

    private fun onSound(event: SoundEvent) {
        if (!active()) return
        val player = Minecraft.getInstance().player ?: return
        val sound = event.sound
        val distance = player.distanceToSqr(sound.x, sound.y, sound.z)
        val id = sound.identifier
        if (secretChime.value && inCatacombs() && id == SoundEvents.BAT_DEATH.location() && distance <= 12.0 * 12.0) {
            val pos = BlockPos.containing(sound.x, sound.y, sound.z)
            secrets.observe(SecretChimeTracker.Secret(pos.asLong(), Kind.BAT), tick)
        }
        if (!trackRagnarock() || distance > 9.0 || heldId(player) != RAG_AXE) return
        val slot = player.inventory.selectedSlot
        if (id == SoundEvents.LEVER_CLICK.location() && distance <= 4.0 &&
            DungeonUtilityLogic.isRagnarockStartSound(sound.pitch, sound.volume)) {
            val use = ragUse ?: return
            if (use.slot == slot && tick - use.tick <= 20 && ragnarock.startCast(tick)) {
                castingSlot = slot
                ragUse = null
            }
        } else if (id in wolfDeathSounds && castingSlot == slot && DungeonUtilityLogic.isRagnarockBuffSound(sound.pitch)) {
            if (ragnarock.confirmBuff(tick)) {
                castingSlot = null
                if (ragPopup.value) PopupManager.toast("Ragnarock Active", "10.0s Strength Buff")
            }
        }
    }

    private fun onChat(event: ChatMessageEvent) {
        if (!active()) return
        val message = event.plain.trim()
        if (trackRagnarock() && (message == "Ragnarock was cancelled due to being hit!" ||
                message == "Ragnarock was cancelled due to taking damage!" ||
                (event.actionbar && castingSlot != null && "CANCELLED" in message))) {
            ragUse = null
            cancelCast()
        }
        if (!event.actionbar && secretChime.value && inCatacombs() && message == "That chest is locked!") {
            secrets.undoLockedChest()
        }
        if (!event.actionbar || (!gyroTimer.value && !gyroPreview.value) || !DungeonUtilityLogic.isGravityStormCast(message)) return
        val use = gyroUse ?: return
        if (tick - use.tick > 30) return
        val player = Minecraft.getInstance().player ?: return
        val mage = if (inCatacombs()) {
            DungeonUtilityLogic.mageInParty(player.gameProfile.name, GsmMod.skyBlock.tabLines)
        } else {
            null
        }
        gyro.confirmCast(tick, mage)
        gyroUse = null
    }

    private fun findRingCenter(player: LocalPlayer, level: ClientLevel): Vec3? {
        val hit = player.pick(25.0, 1f, false) as? BlockHitResult ?: return null
        if (hit.type != HitResult.Type.BLOCK) return null
        val pos = hit.blockPos
        val state = level.getBlockState(pos)
        val surface = state.getCollisionShape(level, pos)
        val above = pos.above()
        if (surface.isEmpty || !level.getBlockState(above).getCollisionShape(level, above).isEmpty) return null
        return Vec3(pos.x + 0.5, pos.y + surface.max(Direction.Axis.Y) + 0.025, pos.z + 0.5)
    }

    private fun updateHud() {
        val rows = buildList {
            if (ragTimer.value) ragnarock.timer(tick)?.let { timer ->
                add(when (timer.phase) {
                    Phase.CAST -> timerLine("Ragnarock", "Casting", timer.remainingTicks, HudText.YELLOW)
                    Phase.BUFF -> timerLine("Ragnarock", "Strength", timer.remainingTicks, HudText.GREEN)
                })
            }
            val cooldown = gyro.remaining(tick)
            if (gyroTimer.value && cooldown > 0) add(timerLine("Gyro", null, cooldown, HudText.YELLOW))
        }
        currentHud = if (rows.isEmpty()) null else HudContent(rows)
    }

    private fun timerLine(label: String, phase: String?, ticks: Long, tint: Int): HudLine {
        val tenths = (ticks + 1) / 2
        val duration = "${tenths / 10}.${tenths % 10}s"
        val timer = if (phase == null) duration else "$phase $duration"
        return HudLine(listOf(HudSpan("$label: ", HudText.GRAY), HudSpan(timer, tint)))
    }

    private fun render(event: WorldRenderEvent) {
        if (!active() || !gyroPreview.value) return
        val center = gyroCenter ?: return
        val color = ARGB.opaque(if (gyro.remaining(tick) > 0) gyroCooldownColor.value else gyroReadyColor.value)
        WorldRenderUtil.drawGizmos(event.context, throughWalls = false) {
            WorldRenderUtil.emitCircle(this, center.x, center.y, center.z, GYRO_RADIUS, RING_SEGMENTS, color)
        }
    }

    private fun clear() {
        tick = 0
        ragUse = null
        gyroUse = null
        castingSlot = null
        lastHealth = null
        lastSkyBlockHealth = null
        lastHurtTime = 0
        ragnarock.clear()
        gyro.clear()
        secrets.clear()
        gyroCenter = null
        currentHud = null
    }
}
