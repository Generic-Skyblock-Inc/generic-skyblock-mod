package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.SoundEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.features.dungeons.DungeonUtilityLogic.RagnarockTracker
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import net.minecraft.client.Minecraft
import net.minecraft.sounds.SoundEvents

@GsmFeature
internal object Ragnarock : Feature(
    "ragnarock", "Ragnarock", "cast timer and strength buff popup", Category.DUNGEONS, islands = emptySet(), defaultEnabled = true,
) {
    private val timer = toggle("ragnarock_timer", "Timer", true)
    private val buffPopup = toggle("ragnarock_popup", "Strength Buff Popup", true)
    private val cancelPopup = toggle("ragnarock_cancel_alert", "Cancelled Cast Popup")

    private const val ITEM_ID = "RAGNAROCK_AXE"
    private const val USE_WINDOW_TICKS = 20
    private val CANCELLED_MESSAGES = setOf(
        "Ragnarock was cancelled due to being hit!",
        "Ragnarock was cancelled due to taking damage!",
    )

    private data class PendingUse(val tick: Long, val slot: Int)

    private val tracker = RagnarockTracker()
    private val wolfDeathSounds = SoundEvents.WOLF_SOUNDS.values.map {
        it.adultSounds().deathSound().value().location()
    }.toSet()
    private var tick = 0L
    private var pendingUse: PendingUse? = null
    private var castingSlot: Int? = null
    private var lastHealth: Float? = null
    private var lastSkyBlockHealth: Int? = null
    private var lastHurtTime = 0

    init {
        listen<ClientTickEvent>(GsmMod.events, handler = ::onTick)
        listen<SoundEvent>(GsmMod.events, handler = ::onSound)
        listen<ChatMessageEvent>(GsmMod.events, handler = ::onChat)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        DungeonItemUse.onMainHandUse(::active) { player ->
            if (DungeonItemUse.heldId(player) == ITEM_ID && tracksCasts()) pendingUse = PendingUse(tick, player.inventory.selectedSlot)
        }
    }

    fun hudTimer(): RagnarockTracker.Timer? = if (enabled && timer.value) tracker.timer(tick) else null

    override fun onDisable() = clear()

    private fun active() = enabled && GsmMod.skyBlock.inSkyBlock

    private fun tracksCasts() = timer.value || buffPopup.value

    private fun onTick(event: ClientTickEvent) {
        val player = event.client.player
        if (!active() || player == null || event.client.level == null) {
            clear()
            return
        }
        tick++
        val held = DungeonItemUse.heldId(player)
        val health = player.health + player.absorptionAmount
        val skyBlockHealth = GsmMod.skyBlock.health
        val tookDamage = player.hurtTime > lastHurtTime || lastHealth?.let { health < it } == true ||
            (skyBlockHealth != null && lastSkyBlockHealth?.let { skyBlockHealth < it } == true)
        val slot = player.inventory.selectedSlot
        val use = pendingUse
        if (tookDamage || held != ITEM_ID || use?.slot != slot || (use != null && tick - use.tick > USE_WINDOW_TICKS)) {
            pendingUse = null
        }
        if (tookDamage || held != ITEM_ID || castingSlot != slot) cancelCast()
        if (!tracksCasts()) tracker.clear()
        lastHealth = health
        lastSkyBlockHealth = skyBlockHealth
        lastHurtTime = player.hurtTime
    }

    private fun cancelCast() {
        tracker.cancelCast()
        castingSlot = null
    }

    private fun onSound(event: SoundEvent) {
        if (!active() || !tracksCasts()) return
        val player = Minecraft.getInstance().player ?: return
        val sound = event.sound
        val distance = player.distanceToSqr(sound.x, sound.y, sound.z)
        if (distance > 9.0 || DungeonItemUse.heldId(player) != ITEM_ID) return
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
                if (buffPopup.value) PopupManager.toast("Ragnarock Active", "10.0s Strength Buff")
            }
        }
    }

    private fun onChat(event: ChatMessageEvent) {
        if (!active()) return
        val message = event.plain.trim()
        val cancelledInChat = !event.actionbar && message in CANCELLED_MESSAGES
        if (!tracksCasts() || !(cancelledInChat || (event.actionbar && castingSlot != null && "CANCELLED" in message))) return
        if (cancelPopup.value && cancelledInChat) PopupManager.toast("ragnarock cancelled", accentColor = HudText.RED)
        pendingUse = null
        cancelCast()
    }

    private fun clear() {
        tick = 0
        pendingUse = null
        castingSlot = null
        lastHealth = null
        lastSkyBlockHealth = null
        lastHurtTime = 0
        tracker.clear()
    }
}
