package dev.gsm.features.mining

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudText
import dev.gsm.util.ClientFeedback
import dev.gsm.util.formatDuration
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.sounds.SoundEvents

internal object PickaxeAbility : Feature(
    "pickaxe_ability", "Pickaxe Ability", "shows the ability cooldown", Category.MINING,
    glaciteIslands + setOf(SkyBlockIsland.GOLD_MINE, SkyBlockIsland.DEEP_CAVERNS),
) {
    private val alert = toggle("ready_alert", "Ready alert", true)
    private val display = hud("cooldown", "Pickaxe cooldown", HudBounds(x = -8f, y = 84f, anchor = HudAnchor.TOP_RIGHT))
    private val cooldowns = PickaxeCooldowns()
    private var inventoryMetadata: SkyBlockItemUtil.Metadata? = null
    private var lastIsland: SkyBlockIsland? = null

    init {
        GsmMod.events.subscribe<ServerDisconnectEvent> { reset() }
        listen<ClientTickEvent>(GsmMod.events) { tick(it.client) }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar) return@listen
            tick(Minecraft.getInstance())
            if (cooldowns.chat(event.plain, nowMs()) && alert.value) {
                ClientFeedback.sendTitle("Pickaxe ability ready", MiningParsers.readyAbility(event.plain).orEmpty())
                ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP)
            }
        }
        HudManager.registerCustomHud(this, display) { preview ->
            if (preview) return@registerCustomHud HudText.value("Mining Speed Boost", "~00:45", HudText.YELLOW)
            val now = nowMs()
            val (name, timer) = cooldowns.display(now) ?: return@registerCustomHud null
            timer
                ?: return@registerCustomHud HudText.value(name, "Ready", HudText.GREEN)
            val left = timer.until?.minus(now)
            val status = when {
                left == null -> formatDuration(now - timer.started) + " elapsed"
                left <= 0 -> "Ready"
                else -> (if (timer.reported) "" else "~") + formatDuration(left + 999)
            }
            val tint = if (left != null && left <= 0) HudText.GREEN else HudText.YELLOW
            HudText.value(name, status, tint)
        }
    }

    override fun onDisable() = reset()

    private fun tick(client: Minecraft) {
        val island = GsmMod.skyBlock.island
        if (island == SkyBlockIsland.MINESHAFT && lastIsland != island) cooldowns.clearTimers()
        lastIsland = island
        val metadata = client.player?.mainHandItem?.let(SkyBlockItemUtil::metadata)
        if (metadata === inventoryMetadata) return
        inventoryMetadata = metadata
        cooldowns.held(metadata?.lore?.let(MiningParsers::heldAbility))
    }

    private fun reset() {
        cooldowns.reset()
        inventoryMetadata = null
        lastIsland = null
    }
}

internal class PickaxeCooldowns {
    data class Timer(val started: Long, val until: Long?, val reported: Boolean = false)
    data class Display(val ability: String, val timer: Timer?)

    private val timers = mutableMapOf<String, Timer>()
    private val loreCooldowns = mutableMapOf<String, Long>()
    private val measured = mutableMapOf<String, Long>()
    private val ready = mutableSetOf<String>()
    var selected: String? = null
        private set

    fun timer(name: String): Timer? = timers[name]

    fun display(now: Long): Display? {
        selected?.let { return Display(it, timers[it]) }
        val active = timers.entries.filter { it.value.until?.let { end -> end > now } != false }
            .maxByOrNull { it.value.started } ?: return null
        return Display(active.key, active.value)
    }

    fun held(ability: MiningParsers.Ability?) {
        selected = ability?.name
        if (ability == null) return
        ability.cooldown?.takeIf { it > 0 }?.let { loreCooldowns[ability.name] = it }
    }

    fun chat(line: String, now: Long): Boolean {
        MiningParsers.selectedAbility(line)?.let {
            if (selected != null) selected = it
            return false
        }
        MiningParsers.usedAbility(line)?.let { name ->
            if (selected != null) selected = name
            ready.remove(name)
            timers[name] = Timer(now, duration(name)?.let { now + it })
            return false
        }
        MiningParsers.remainingCooldown(line)?.let { remaining ->
            val name = display(now)?.ability ?: return false
            val duration = duration(name)
            val old = timers[name]
            val start = old?.started ?: duration?.let { now - (it - remaining).coerceAtLeast(0) } ?: now
            timers[name] = Timer(start, now + remaining, reported = true)
            ready.remove(name)
            return false
        }
        val name = MiningParsers.readyAbility(line) ?: return false
        val timer = timers.remove(name)
        if (timer == null && name != selected && name !in MiningParsers.baseCooldownSeconds) return false
        if (timer != null && !timer.reported) {
            val elapsed = now - timer.started
            if (elapsed in 1_000..((MiningParsers.baseCooldownSeconds[name] ?: 180) * 1000L + 5_000)) measured[name] = elapsed
        }
        return ready.add(name)
    }

    private fun duration(name: String): Long? =
        loreCooldowns[name] ?: measured[name] ?: MiningParsers.baseCooldownSeconds[name]?.times(1000L)

    fun clearTimers() {
        timers.clear()
        ready.clear()
    }

    fun reset() {
        clearTimers()
        loreCooldowns.clear()
        measured.clear()
        selected = null
    }
}
