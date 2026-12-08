package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.SoundEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.dungeons.DungeonUtilityLogic.RagnarockTracker
import net.minecraft.client.Minecraft
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.sounds.SoundEvents

internal abstract class ItemTimer(private val itemId: String) {
    private val consumers = mutableListOf<() -> Boolean>()
    protected var tick = 0L
        private set

    init {
        GsmMod.events.subscribe<ClientTickEvent> { event ->
            val player = event.client.player
            if (!tracking() || player == null || event.client.level == null) {
                reset()
            } else {
                tick++
                onTick(player)
            }
        }
        GsmMod.events.subscribe<WorldChangeEvent> { reset() }
        DungeonItemUse.onMainHandUse(::tracking) { player -> if (holding(player)) onUse(player) }
    }

    fun trackWhile(wanted: () -> Boolean) {
        consumers += wanted
    }

    fun holding(player: LocalPlayer): Boolean = DungeonItemUse.heldId(player) == itemId

    protected fun tracking(): Boolean = GsmMod.skyBlock.inSkyBlock && consumers.any { it() }

    protected abstract fun onUse(player: LocalPlayer)

    protected open fun onTick(player: LocalPlayer) = Unit

    protected abstract fun clear()

    private fun reset() {
        tick = 0
        clear()
    }
}

internal object GyroCooldown : ItemTimer("GYROKINETIC_WAND") {
    private const val CAST_WINDOW_TICKS = 30

    private val tracker = DungeonUtilityLogic.GyroTracker()
    private var useTick: Long? = null

    init {
        GsmMod.events.subscribe<ChatMessageEvent>(handler = ::onChat)
    }

    fun remainingTicks(): Long? = tracker.remaining(tick).takeIf { it > 0 }

    override fun onUse(player: LocalPlayer) {
        useTick = tick
    }

    private fun onChat(event: ChatMessageEvent) {
        if (!tracking() || !event.actionbar || !DungeonUtilityLogic.isGravityStormCast(event.plain.trim())) return
        val used = useTick ?: return
        if (tick - used > CAST_WINDOW_TICKS) return
        val player = Minecraft.getInstance().player ?: return
        val mage = if (GsmMod.skyBlock.island == SkyBlockIsland.CATACOMBS) {
            DungeonUtilityLogic.mageInParty(player.gameProfile.name, GsmMod.skyBlock.tabLines)
        } else {
            null
        }
        tracker.confirmCast(tick, mage)
        useTick = null
    }

    override fun clear() {
        useTick = null
        tracker.clear()
    }
}

internal object RagnarockCast : ItemTimer("RAGNAROCK_AXE") {
    private const val USE_WINDOW_TICKS = 20
    private val CANCELLED_MESSAGES = setOf(
        "Ragnarock was cancelled due to being hit!",
        "Ragnarock was cancelled due to taking damage!",
    )

    private data class PendingUse(val tick: Long, val slot: Int)

    private val tracker = RagnarockTracker()
    private val wolfDeathSounds by lazy {
        SoundEvents.WOLF_SOUNDS.values.map { it.adultSounds().deathSound().value().location() }.toSet()
    }
    private val buffListeners = mutableListOf<() -> Unit>()
    private var pendingUse: PendingUse? = null
    private var castingSlot: Int? = null
    private var lastHealth: Float? = null
    private var lastSkyBlockHealth: Int? = null
    private var lastHurtTime = 0

    init {
        GsmMod.events.subscribe<SoundEvent>(handler = ::onSound)
        GsmMod.events.subscribe<ChatMessageEvent>(handler = ::onChat)
    }

    fun timer(): RagnarockTracker.Timer? = tracker.timer(tick)

    fun onBuff(listener: () -> Unit) {
        buffListeners += listener
    }

    fun cancelledInChat(event: ChatMessageEvent): Boolean = !event.actionbar && event.plain.trim() in CANCELLED_MESSAGES

    override fun onUse(player: LocalPlayer) {
        pendingUse = PendingUse(tick, player.inventory.selectedSlot)
    }

    override fun onTick(player: LocalPlayer) {
        val holdingAxe = holding(player)
        val health = player.health + player.absorptionAmount
        val skyBlockHealth = GsmMod.skyBlock.health
        val tookDamage = player.hurtTime > lastHurtTime || lastHealth?.let { health < it } == true ||
            (skyBlockHealth != null && lastSkyBlockHealth?.let { skyBlockHealth < it } == true)
        val slot = player.inventory.selectedSlot
        val use = pendingUse
        if (tookDamage || !holdingAxe || use?.slot != slot || (use != null && tick - use.tick > USE_WINDOW_TICKS)) {
            pendingUse = null
        }
        if (tookDamage || !holdingAxe || castingSlot != slot) cancelCast()
        lastHealth = health
        lastSkyBlockHealth = skyBlockHealth
        lastHurtTime = player.hurtTime
    }

    private fun cancelCast() {
        tracker.cancelCast()
        castingSlot = null
    }

    private fun onSound(event: SoundEvent) {
        if (!tracking()) return
        val player = Minecraft.getInstance().player ?: return
        val sound = event.sound
        val distance = player.distanceToSqr(sound.x, sound.y, sound.z)
        if (distance > 9.0 || !holding(player)) return
        val id = sound.identifier
        val slot = player.inventory.selectedSlot
        if (id == SoundEvents.LEVER_CLICK.location() && distance <= 4.0 &&
            DungeonUtilityLogic.isRagnarockStartSound(sound.pitch, sound.volume)) {
            val use = pendingUse ?: return
            if (use.slot == slot && tick - use.tick <= USE_WINDOW_TICKS && tracker.startCast(tick)) {
                castingSlot = slot
                pendingUse = null
            }
        } else if (id in wolfDeathSounds && castingSlot == slot && DungeonUtilityLogic.isRagnarockBuffSound(sound.pitch)) {
            if (tracker.confirmBuff(tick)) {
                castingSlot = null
                buffListeners.forEach { it() }
            }
        }
    }

    private fun onChat(event: ChatMessageEvent) {
        if (!tracking()) return
        val cancelledInActionbar = event.actionbar && castingSlot != null && "CANCELLED" in event.plain
        if (!cancelledInChat(event) && !cancelledInActionbar) return
        pendingUse = null
        cancelCast()
    }

    override fun clear() {
        pendingUse = null
        castingSlot = null
        lastHealth = null
        lastSkyBlockHealth = null
        lastHurtTime = 0
        tracker.clear()
    }
}

internal object TacticalInsertionTeleport : ItemTimer("TACTICAL_INSERTION") {
    private const val SOUND_RANGE_SQ = 9.0

    private val tracker = DungeonUtilityLogic.TacticalInsertionTracker()
    private var startBlock: BlockPos? = null

    init {
        GsmMod.events.subscribe<SoundEvent>(handler = ::onSound)
    }

    fun remainingTicks(): Long? = tracker.remaining(tick)

    fun returnBlock(): BlockPos? = startBlock?.takeIf { remainingTicks() != null }

    override fun onUse(player: LocalPlayer) = tracker.used(tick)

    private fun onSound(event: SoundEvent) {
        if (!tracking()) return
        val player = Minecraft.getInstance().player ?: return
        val sound = event.sound
        if (sound.identifier != SoundEvents.FLINTANDSTEEL_USE.location()) return
        if (player.distanceToSqr(sound.x, sound.y, sound.z) > SOUND_RANGE_SQ) return
        if (tracker.soundPlayed(tick, sound.pitch)) startBlock = player.blockPosition()
    }

    override fun clear() {
        tracker.clear()
        startBlock = null
    }
}
