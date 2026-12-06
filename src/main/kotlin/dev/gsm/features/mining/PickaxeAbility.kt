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
import dev.gsm.ui.skija.RoundedBoxes
import dev.gsm.ui.skija.roundedFill
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.formatCoins
import dev.gsm.util.formatDuration
import dev.gsm.util.nowMs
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
    private val alert = toggle("ready_alert", "Ready Alert", true)
    private val display = hud("cooldown", "Pickaxe Cooldown", HudBounds(x = -8f, y = 98f, anchor = HudAnchor.TOP_RIGHT))
    private val fuelDisplay = hud("drill_fuel", "Drill Fuel", HudBounds(x = -8f, y = 112f, anchor = HudAnchor.TOP_RIGHT))
    private val pickobulusPreview = toggle("pickobulus_preview", "Pickobulus Range Preview")
    private val precisionMining = toggle("precision_mining", "Highlight Precision Mining Spot")
    private val crosshairCooldown = toggle("crosshair_cooldown", "Cooldown Bar Under Crosshair")
    private val crosshairColor = color("crosshair_color", "Crosshair Bar Color", 0xFFBB362C.toInt())
    private val fuelBar = toggle("fuel_bar", "Drill Fuel as Durability Bar", true)
    private val cooldowns = PickaxeCooldowns()
    private var inventoryMetadata: SkyBlockItemUtil.Metadata? = null
    private var fuel: MiningParsers.Fuel? = null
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
                ClientFeedback.sendTitle("Pickaxe ability ready", MiningParsers.readyAbility(event.plain).orEmpty())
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
        val progress = cooldowns.heldProgress(nowMs()) ?: return
        val left = graphics.guiWidth() / 2 - CROSSHAIR_BAR_WIDTH / 2
        val top = graphics.guiHeight() / 2 + CROSSHAIR_BAR_OFFSET
        val filled = (CROSSHAIR_BAR_WIDTH * progress).toInt()
        graphics.roundedFill(
            left - 1, top - 1, left + CROSSHAIR_BAR_WIDTH + 1, top + CROSSHAIR_BAR_HEIGHT + 1, CROSSHAIR_BAR_BACKGROUND, RoundedBoxes.CONTROL_RADIUS,
        )
        graphics.roundedFill(left, top, left + filled, top + CROSSHAIR_BAR_HEIGHT, crosshairColor.value, RoundedBoxes.CONTROL_RADIUS)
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
        cooldowns.held(metadata?.lore?.let(MiningParsers::heldAbility))
        fuel = metadata?.lore?.let(MiningParsers::drillFuel)
    }

    private fun renderPickobulus(event: WorldRenderEvent) {
        if (!pickobulusPreview.value || cooldowns.selected != PICKOBULUS) return
        val timer = cooldowns.timer(PICKOBULUS)
        if (timer != null && timer.until?.let { it <= nowMs() } != true) return
        val player = Minecraft.getInstance().player ?: return
        val hit = player.pick(PICKOBULUS_REACH, event.tickDelta, false) as? BlockHitResult ?: return
        if (hit.type != HitResult.Type.BLOCK) return
        val center = hit.blockPos
        val box = AABB(
            center.x - PICKOBULUS_RADIUS, center.y - PICKOBULUS_RADIUS, center.z - PICKOBULUS_RADIUS,
            center.x + PICKOBULUS_RADIUS, center.y + PICKOBULUS_RADIUS, center.z + PICKOBULUS_RADIUS,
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
        cooldowns.held(null)
    }

    private const val PICKOBULUS = "Pickobulus"
    private const val PICKOBULUS_REACH = 20.0
    private const val PICKOBULUS_RADIUS = 3.0
    private const val PRECISION_SIZE = 0.24
    private const val PRECISION_SHOWN_MS = 250L
    private const val LOW_FUEL = 0.2
    private const val HALF_FUEL = 0.5
    private const val CROSSHAIR_BAR_WIDTH = 24
    private const val CROSSHAIR_BAR_HEIGHT = 2
    private const val CROSSHAIR_BAR_OFFSET = 9
    private const val CROSSHAIR_BAR_BACKGROUND = 0x90000000.toInt()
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

    fun heldProgress(now: Long): Double? {
        val timer = timers[selected ?: return null] ?: return null
        val until = timer.until?.takeIf { it > now } ?: return null
        return ((now - timer.started).toDouble() / (until - timer.started)).coerceIn(0.0, 1.0)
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
