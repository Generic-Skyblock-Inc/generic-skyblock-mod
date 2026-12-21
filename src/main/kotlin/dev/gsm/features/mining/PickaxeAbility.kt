package dev.gsm.features.mining

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.HudRenderEvent
import dev.gsm.core.event.ParticlePacketTap
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.ui.skija.RoundedBoxes
import dev.gsm.ui.skija.roundedFill
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.formatCoins
import dev.gsm.util.formatDuration
import dev.gsm.util.nowMs
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.item.ItemStack
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import org.slf4j.LoggerFactory

@GsmFeature
internal object PickaxeAbility : Feature(
    "pickaxe_ability", "Pickaxe Ability", "pickaxe cooldown and drill fuel", Category.MINING,
    glaciteIslands + setOf(
        SkyBlockIsland.GOLD_MINE, SkyBlockIsland.DEEP_CAVERNS, SkyBlockIsland.THE_END, SkyBlockIsland.CRIMSON_ISLE, SkyBlockIsland.SPIDERS_DEN,
    ),
) {
    private val alert = group(ALERTS) { toggle("ready_alert", "Ready Alert", true) }
    private val cooldownHud = group(HUD) { toggle("cooldown_hud", "Cooldown HUD", false) }
    private val display = group(HUD) {
        hud("cooldown", "Pickaxe Cooldown", HudBounds(x = -8f, y = 98f, anchor = HudAnchor.TOP_RIGHT), toggle = cooldownHud)
    }
    private val fuelHud = group(HUD) { toggle("drill_fuel_hud", "Drill Fuel HUD", false) }
    private val fuelDisplay = group(HUD) {
        hud("drill_fuel", "Drill Fuel", HudBounds(x = -8f, y = 112f, anchor = HudAnchor.TOP_RIGHT), toggle = fuelHud)
    }
    private val crosshairCooldown = group(HUD) { toggle("crosshair_cooldown", "Cooldown Bar Under Crosshair") }
    private val crosshairColor = group(HUD) {
        color("crosshair_color", "Crosshair Bar Color", 0xFFBB362C.toInt(), visibleWhen = { crosshairCooldown.value })
    }
    private val fuelBar = group(TOOLS) { toggle("fuel_bar", "Drill Fuel as Durability Bar", true) }
    private val pickobulusPreview = group(TOOLS) {
        toggle("pickobulus_preview", "Pickobulus Range Preview").describedAs("boxes the blast radius when pickobulus is ready")
    }
    private val precisionMining = group(TOOLS) {
        toggle("precision_mining", "Highlight Precision Mining Spot")
            .describedAs("highlights the particle target on the block youre mining")
    }
    private val cooldowns = PickaxeCooldowns()
    private var inventoryMetadata: SkyBlockItemUtil.Metadata? = null
    private var fuel: MiningParsers.Fuel? = null
    private var holdingPickaxe = false
    private var lowFuelWarned = false
    private var lastIsland: SkyBlockIsland? = null
    private val particleTap = ParticlePacketTap(LoggerFactory.getLogger("GSM Precision Mining"), "precision mining")

    private data class PrecisionSpot(val box: AABB, val lookedAt: Boolean, val until: Long)

    @Volatile
    private var precisionSpot: PrecisionSpot? = null

    init {
        GsmMod.events.subscribe<ServerDisconnectEvent> { reset() }
        GsmMod.events.subscribe<WorldChangeEvent> {
            stopParticleTap()
            clearHeldItem()
            lastIsland = null
        }
        GsmMod.events.subscribe<ClientTickEvent>(enabledCheck = { enabled }) { tick(it.client) }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar) return@listen
            tick(Minecraft.getInstance())
            if (cooldowns.chat(event.plain, nowMs()) && alert.value) {
                val ability = MiningParsers.readyAbility(event.plain).orEmpty()
                ClientFeedback.sendTitle(ability.ifEmpty { "Pickaxe Ability" }, "ready", ChatFormatting.GREEN)
                ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP)
            }
        }
        listen<WorldRenderEvent>(GsmMod.events) { event ->
            renderPickobulus(event)
            renderPrecision(event)
        }
        listen<HudRenderEvent>(GsmMod.events) { event -> if (crosshairCooldown.value) renderCrosshairCooldown(event.graphics) }
        HudManager.registerCustomHud(this, fuelDisplay) { preview ->
            val shown = (if (preview) MiningParsers.Fuel(2_850, 3_000) else fuel) ?: return@registerCustomHud null
            val ratio = shown.current.toDouble() / shown.capacity
            val tint = when {
                ratio <= LOW_FUEL -> HudText.BAD
                ratio <= HALF_FUEL -> HudText.WARN
                else -> HudText.GOOD
            }
            HudText.value("fuel", "${formatCoins(shown.current.toDouble())}/${formatCoins(shown.capacity.toDouble())}", tint)
        }
        HudManager.registerCustomHud(this, display) { preview ->
            if (preview) return@registerCustomHud HudText.value("Mining Speed Boost", "~00:45", HudText.WARN)
            val now = nowMs()
            val (name, timer) = cooldowns.display(now) ?: return@registerCustomHud null
            timer
                ?: return@registerCustomHud HudText.value(name, "Ready", HudText.GOOD)
            val activeLeft = timer.activeUntil?.minus(now)?.takeIf { it > 0 }
            if (activeLeft != null) {
                return@registerCustomHud HudText.value(name, "active ${(activeLeft + 999) / 1_000}s", HudText.AQUA)
            }
            val left = timer.until?.minus(now)
            val status = when {
                left == null -> formatDuration(now - timer.started) + " elapsed"
                left <= 0 -> "Ready"
                else -> (if (timer.reported) "" else "~") + formatDuration(left + 999)
            }
            val tint = if (left != null && left <= 0) HudText.GOOD else HudText.WARN
            HudText.value(name, status, tint)
        }
    }

    override fun onDisable() = reset()

    @JvmStatic
    fun drillFuelBar(stack: ItemStack): MiningParsers.FuelBar? {
        if (!enabled || !fuelBar.value || stack.isEmpty || !GsmMod.skyBlock.inSkyBlock) return null
        val metadata = SkyBlockItemUtil.metadata(stack)
        if (!MiningParsers.isDrill(metadata.id)) return null
        return MiningParsers.drillFuel(metadata.lore)?.let(MiningParsers::fuelBar)
    }

    private fun renderCrosshairCooldown(graphics: GuiGraphicsExtractor) {
        val bar = cooldowns.heldBar(nowMs()) ?: return
        val left = graphics.guiWidth() / 2 - CROSSHAIR_BAR_WIDTH / 2
        val top = graphics.guiHeight() / 2 + CROSSHAIR_BAR_OFFSET
        val filled = (CROSSHAIR_BAR_WIDTH * bar.progress).toInt()
        val fillColor = if (bar.active) HudText.AQUA else crosshairColor.value
        graphics.roundedFill(
            left - 1, top - 1, left + CROSSHAIR_BAR_WIDTH + 1, top + CROSSHAIR_BAR_HEIGHT + 1, CROSSHAIR_BAR_BACKGROUND, RoundedBoxes.CONTROL_RADIUS,
        )
        graphics.roundedFill(left, top, left + filled, top + CROSSHAIR_BAR_HEIGHT, fillColor, RoundedBoxes.CONTROL_RADIUS)
    }

    private fun tick(client: Minecraft) {
        val island = GsmMod.skyBlock.island
        if (!GsmMod.skyBlock.inSkyBlock || island !in islands) {
            stopParticleTap()
            clearHeldItem()
            lastIsland = null
            return
        }
        val level = client.level
        if (precisionMining.value && level != null) startParticleTap(client, level) else stopParticleTap()
        if (island == SkyBlockIsland.MINESHAFT && lastIsland != island) cooldowns.clearTimers()
        lastIsland = island
        val metadata = client.player?.mainHandItem?.let(SkyBlockItemUtil::metadata)
        if (metadata === inventoryMetadata) return
        inventoryMetadata = metadata
        val ability = metadata?.lore?.let(MiningParsers::heldAbility)
        holdingPickaxe = ability != null
        if (ability != null) cooldowns.held(ability)
        val parsedFuel = metadata?.lore?.let(MiningParsers::drillFuel)
        if (parsedFuel != null) {
            fuel = parsedFuel
            checkLowFuel(parsedFuel)
        }
    }

    private fun checkLowFuel(current: MiningParsers.Fuel) {
        val ratio = current.current.toDouble() / current.capacity
        if (ratio < LOW_FUEL_ALERT) {
            if (!lowFuelWarned) {
                lowFuelWarned = true
                val detail = "${formatCoins(current.current.toDouble())}/${formatCoins(current.capacity.toDouble())}"
                PopupManager.toast("low drill fuel", detail, HudText.BAD, sound = SoundEvents.NOTE_BLOCK_PLING.value(), tag = LOW_FUEL_TAG)
                ClientFeedback.sendTitle("low drill fuel", detail, ChatFormatting.RED)
            }
        } else if (ratio > LOW_FUEL_RESET) {
            lowFuelWarned = false
        }
    }

    private fun renderPickobulus(event: WorldRenderEvent) {
        if (!pickobulusPreview.value || !holdingPickaxe || cooldowns.selected != PICKOBULUS) return
        val timer = cooldowns.timer(PICKOBULUS)
        if (timer != null && timer.until?.let { it <= nowMs() } != true) return
        val player = Minecraft.getInstance().player ?: return
        val hit = player.pick(PICKOBULUS_REACH, event.tickDelta, false) as? BlockHitResult ?: return
        if (hit.type != HitResult.Type.BLOCK) return
        val center = hit.blockPos
        val box = AABB(
            center.x - PICKOBULUS_RADIUS, center.y - PICKOBULUS_RADIUS, center.z - PICKOBULUS_RADIUS,
            center.x + PICKOBULUS_RADIUS + 1.0, center.y + PICKOBULUS_RADIUS + 1.0, center.z + PICKOBULUS_RADIUS + 1.0,
        )
        WorldRenderUtil.drawGizmos(event.context) {
            WorldRenderUtil.emitBox(this, box, HudText.AQUA, ColorUtil.withAlpha(HudText.AQUA, 0x18))
        }
    }

    private fun startParticleTap(client: Minecraft, level: ClientLevel) {
        particleTap.attach(client) { packet, isCurrent ->
            val type = packet.particle.type
            if (type == ParticleTypes.CRIT || type == ParticleTypes.HAPPY_VILLAGER) {
                val position = Vec3(packet.x, packet.y, packet.z)
                val lookedAt = type == ParticleTypes.HAPPY_VILLAGER
                client.execute {
                    if (client.level === level && isCurrent()) onPrecisionParticle(client, position, lookedAt)
                }
            }
        }
    }

    private fun stopParticleTap() {
        particleTap.detach()
        precisionSpot = null
    }

    private fun onPrecisionParticle(client: Minecraft, position: Vec3, lookedAt: Boolean) {
        if (!client.options.keyAttack.isDown) return
        val hit = client.hitResult as? BlockHitResult ?: return
        if (hit.type != HitResult.Type.BLOCK) return
        val particle = AABB.ofSize(position, PRECISION_SIZE, PRECISION_SIZE, PRECISION_SIZE)
        if (!AABB(hit.blockPos).intersects(particle)) return
        precisionSpot = PrecisionSpot(particle, lookedAt, nowMs() + PRECISION_SHOWN_MS)
    }

    private fun renderPrecision(event: WorldRenderEvent) {
        val spot = precisionSpot ?: return
        if (!precisionMining.value || spot.until < nowMs()) return
        val color = if (spot.lookedAt) HudText.GREEN else HudText.AQUA
        WorldRenderUtil.drawGizmos(event.context) {
            WorldRenderUtil.emitBox(this, spot.box, color, ColorUtil.withAlpha(color, 0x80))
        }
    }

    private fun reset() {
        stopParticleTap()
        cooldowns.reset()
        clearHeldItem()
        lastIsland = null
    }

    private fun clearHeldItem() {
        inventoryMetadata = null
        fuel = null
        holdingPickaxe = false
        lowFuelWarned = false
        cooldowns.held(null)
    }

    private const val ALERTS = "Alerts"
    private const val HUD = "HUD"
    private const val TOOLS = "Tools"
    private const val PICKOBULUS = "Pickobulus"
    private const val PICKOBULUS_REACH = 20.0
    private const val PICKOBULUS_RADIUS = 3.0
    private const val PRECISION_SIZE = 0.24
    private const val PRECISION_SHOWN_MS = 250L
    private const val LOW_FUEL = 0.2
    private const val HALF_FUEL = 0.5
    private const val LOW_FUEL_ALERT = 0.10
    private const val LOW_FUEL_RESET = 0.15
    private const val LOW_FUEL_TAG = "pickaxe:low_fuel"
    private const val CROSSHAIR_BAR_WIDTH = 24
    private const val CROSSHAIR_BAR_HEIGHT = 2
    private const val CROSSHAIR_BAR_OFFSET = 9
    private const val CROSSHAIR_BAR_BACKGROUND = 0x90000000.toInt()
}

internal class PickaxeCooldowns {
    data class Timer(val started: Long, val until: Long?, val reported: Boolean = false, val activeUntil: Long? = null)
    data class Display(val ability: String, val timer: Timer?)
    data class Bar(val progress: Double, val active: Boolean)

    private val timers = mutableMapOf<String, Timer>()
    private val loreCooldowns = mutableMapOf<String, Long>()
    private val loreActiveDurations = mutableMapOf<String, Long>()
    private val measured = mutableMapOf<String, Long>()
    private val lastReadyAt = mutableMapOf<String, Long>()
    var selected: String? = null
        private set

    fun timer(name: String): Timer? = timers[name]

    fun display(now: Long): Display? {
        selected?.let { return Display(it, timers[it]) }
        val active = timers.entries.filter { it.value.until?.let { end -> end > now } != false }
            .maxByOrNull { it.value.started } ?: return null
        return Display(active.key, active.value)
    }

    fun heldProgress(now: Long): Double? {
        val timer = timers[selected ?: return null] ?: return null
        val until = timer.until?.takeIf { it > now } ?: return null
        return ((now - timer.started).toDouble() / (until - timer.started)).coerceIn(0.0, 1.0)
    }

    fun heldBar(now: Long): Bar? {
        val timer = timers[selected ?: return null] ?: return null
        val activeUntil = timer.activeUntil?.takeIf { it > now && it > timer.started }
        if (activeUntil != null) {
            return Bar(((activeUntil - now).toDouble() / (activeUntil - timer.started)).coerceIn(0.0, 1.0), active = true)
        }
        val until = timer.until?.takeIf { it > now } ?: return null
        return Bar(((now - timer.started).toDouble() / (until - timer.started)).coerceIn(0.0, 1.0), active = false)
    }

    fun held(ability: MiningParsers.Ability?) {
        selected = ability?.name
        if (ability == null) return
        ability.cooldown?.takeIf { it > 0 }?.let { loreCooldowns[ability.name] = it }
        ability.activeDuration?.takeIf { it > 0 }?.let { loreActiveDurations[ability.name] = it }
    }

    fun chat(line: String, now: Long): Boolean {
        MiningParsers.selectedAbility(line)?.let {
            if (selected != null) selected = it
            return false
        }
        MiningParsers.usedAbility(line)?.let { name ->
            if (selected != null) selected = name
            lastReadyAt.remove(name)
            val until = duration(name)?.let { now + it }
            val activeUntil = activeDuration(name)?.let { dur -> (now + dur).let { end -> if (until != null) minOf(end, until) else end } }
            timers[name] = Timer(now, until, activeUntil = activeUntil)
            return false
        }
        MiningParsers.remainingCooldown(line)?.let { remaining ->
            val name = display(now)?.ability ?: return false
            val duration = duration(name)
            val old = timers[name]
            val start = old?.started ?: duration?.let { now - (it - remaining).coerceAtLeast(0) } ?: now
            val until = now + remaining
            val activeUntil = old?.activeUntil?.takeIf { it > now }?.coerceAtMost(until)
            timers[name] = Timer(start, until, reported = true, activeUntil = activeUntil)
            lastReadyAt.remove(name)
            return false
        }
        val name = MiningParsers.readyAbility(line) ?: return false
        val timer = timers.remove(name)
        if (timer == null && name != selected && name !in MiningParsers.baseCooldownSeconds) return false
        if (timer != null && !timer.reported) {
            val elapsed = now - timer.started
            if (elapsed in 1_000..((MiningParsers.baseCooldownSeconds[name] ?: 180) * 1000L + 5_000)) measured[name] = elapsed
        }
        val last = lastReadyAt[name]
        if (last != null && now - last < READY_DEBOUNCE_MS) return false
        lastReadyAt[name] = now
        return true
    }

    private fun duration(name: String): Long? =
        loreCooldowns[name] ?: measured[name] ?: MiningParsers.baseCooldownSeconds[name]?.times(1000L)

    private fun activeDuration(name: String): Long? =
        loreActiveDurations[name] ?: MiningParsers.baseActiveDurationSeconds[name]?.times(1000L)

    fun clearTimers() {
        timers.clear()
        lastReadyAt.clear()
    }

    fun reset() {
        clearTimers()
        loreCooldowns.clear()
        loreActiveDurations.clear()
        measured.clear()
        selected = null
    }

    private companion object {
        const val READY_DEBOUNCE_MS = 2_000L
    }
}
