package dev.gsm.features.render

import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.EntityRenderCheck
import dev.gsm.core.event.ParticleSpawnCheck
import dev.gsm.core.event.TooltipEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.util.stripFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.components.toasts.RecipeToast
import net.minecraft.client.gui.components.toasts.SystemToast
import net.minecraft.client.gui.components.toasts.Toast
import net.minecraft.client.gui.components.toasts.TutorialToast
import net.minecraft.client.player.LocalPlayer
import net.minecraft.client.renderer.entity.state.AvatarRenderState
import net.minecraft.client.renderer.entity.state.EntityRenderState
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.ExperienceOrb
import net.minecraft.world.entity.LightningBolt
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.item.FallingBlockEntity
import net.minecraft.world.entity.projectile.FireworkRocketEntity
import net.minecraft.world.entity.player.Player

@GsmFeature
internal object NoRender : Feature("no_render", "No Render", "hides visual clutter", Category.RENDER) {
    private val fireOverlay = group("Overlays") { toggle("fire_overlay", "Hide Fire Overlay") }
    private val lowFire = group("Overlays") { toggle("low_fire", "Low Fire Overlay") }
    private val statusEffects = group("Overlays") { toggle("status_effects", "Hide Status Effect Icons") }
    private val hurtCam = group("Overlays") { toggle("hurt_cam", "No Hurt Cam") }
    private val nausea = group("Overlays") { toggle("nausea", "Hide Nausea and Portal Wobble") }
    private val blindness = group("Overlays") { toggle("blindness", "Hide Blindness") }
    private val darkness = group("Overlays") { toggle("darkness", "Hide Darkness") }
    private val waterOverlay = group("Overlays") { toggle("water_overlay", "Hide Underwater Overlay") }
    private val instantWaterFog = group("Overlays") { toggle("instant_water_fog", "Instant Water Fog").describedAs("no underwater fog fade in") }
    private val netherFogDarkening = group("Overlays") { toggle("nether_fog_darkening", "No Nether Fog Darkening") }
    private val inWallOverlay = group("Overlays") { toggle("in_wall_overlay", "Hide in Wall Overlay") }
    private val heldItemName = group("Overlays") { toggle("held_item_name", "Hide Held Item Name") }
    private val ownArmor = group("Armor") { toggle("own_armor", "Hide Own Armor") }
    private val othersArmor = group("Armor") { toggle("others_armor", "Hide Other Players Armor") }
    private val stuckArrows = group("Armor") { toggle("stuck_arrows", "Hide Stuck Arrows and Stingers") }
    private val lightning = group("World") { toggle("lightning", "Hide Lightning") }
    private val explosions = group("World") { toggle("explosions", "Hide Explosions") }
    private val expOrbs = group("World") { toggle("exp_orbs", "Hide Exp Orbs") }
    private val fallingBlocks = group("World") { toggle("falling_blocks", "Hide Falling Blocks") }
    private val fireworks = group("World") { toggle("fireworks", "Hide Fireworks") }
    private val dyingMobs = group("World") { toggle("dying_mobs", "Hide Dying Mobs") }
    private val entityFire = group("World") { toggle("entity_fire", "Hide Fire on Entities") }
    private val fireParticles = group("Particles") { toggle("fire_particles", "Hide Flame and Smoke Particles") }
    private val portalParticles = group("Particles") { toggle("portal_particles", "Hide Portal Particles") }
    private val emptyTooltips = group("Menus") { toggle("empty_tooltips", "Hide Blank Tooltips").describedAs("menu filler like glass panes") }
    private val inventoryEffects = group("Menus") { toggle("inventory_effects", "Hide Effects in Inventory") }
    private val recipeBookButton = group("Menus") { toggle("recipe_book_button", "Hide Recipe Book Button") }
    private val tutorialToasts = group("Toasts") { toggle("tutorial_toasts", "Hide Tutorial and Recipe Toasts") }
    private val chatWarningToast = group("Toasts") { toggle("chat_warning_toast", "Hide Insecure Chat Toast") }
    private val explosionParticles = setOf(
        ParticleTypes.EXPLOSION, ParticleTypes.EXPLOSION_EMITTER, ParticleTypes.GUST, ParticleTypes.GUST_EMITTER_LARGE,
    )
    private val flameParticles = setOf(
        ParticleTypes.FLAME, ParticleTypes.SMALL_FLAME, ParticleTypes.SOUL_FIRE_FLAME, ParticleTypes.SMOKE, ParticleTypes.LARGE_SMOKE,
    )
    private val portalParticleTypes = setOf(ParticleTypes.PORTAL, ParticleTypes.REVERSE_PORTAL)
    private const val LOW_FIRE_DROP = 0.3f
    private const val TOOLTIP_PRIORITY = -1_000

    init {
        GsmMod.events.subscribe<EntityRenderCheck>(enabledCheck = { enabled }) { check ->
            val entity = check.entity
            val hidden = when (entity) {
                is LightningBolt -> lightning.value
                is ExperienceOrb -> expOrbs.value
                is FallingBlockEntity -> fallingBlocks.value
                is FireworkRocketEntity -> fireworks.value
                is Player -> false
                is LivingEntity -> dyingMobs.value && entity.isDeadOrDying
                else -> false
            }
            if (hidden) check.hide()
        }
        GsmMod.events.subscribe<TooltipEvent>(priority = TOOLTIP_PRIORITY, enabledCheck = { enabled && emptyTooltips.value }) { event ->
            if (GsmMod.skyBlock.inSkyBlock && isBlankTooltip(event.lines.map { it.string })) event.lines.clear()
        }
        GsmMod.events.subscribe<ParticleSpawnCheck>(enabledCheck = { enabled }) { check ->
            val type = check.particle.type
            val hidden = (explosions.value && type in explosionParticles) ||
                (fireParticles.value && type in flameParticles) ||
                (portalParticles.value && type in portalParticleTypes)
            if (hidden) check.cancel()
        }
    }

    @JvmStatic
    fun hidesFireOverlay(): Boolean = enabled && fireOverlay.value

    @JvmStatic
    fun fireOverlayDrop(): Float = if (enabled && lowFire.value) LOW_FIRE_DROP else 0f

    @JvmStatic
    fun hidesStatusEffects(): Boolean = enabled && statusEffects.value

    @JvmStatic
    fun hidesHurtCam(): Boolean = enabled && hurtCam.value

    @JvmStatic
    fun hidesNausea(): Boolean = enabled && nausea.value

    @JvmStatic
    fun hidesBlindness(): Boolean = enabled && blindness.value

    @JvmStatic
    fun hidesDarkness(): Boolean = enabled && darkness.value

    @JvmStatic
    fun hidesWaterOverlay(): Boolean = enabled && waterOverlay.value

    @JvmStatic
    fun instantWaterFog(): Boolean = enabled && instantWaterFog.value

    @JvmStatic
    fun noNetherFogDarkening(): Boolean = enabled && netherFogDarkening.value

    @JvmStatic
    fun hidesInWallOverlay(): Boolean = enabled && inWallOverlay.value

    @JvmStatic
    fun hidesHeldItemName(): Boolean = enabled && heldItemName.value

    @JvmStatic
    fun hidesStuckArrows(): Boolean = enabled && stuckArrows.value

    @JvmStatic
    fun hidesEntityFire(): Boolean = enabled && entityFire.value

    @JvmStatic
    fun hidesInventoryEffects(): Boolean = enabled && inventoryEffects.value

    @JvmStatic
    fun hidesRecipeBookButton(): Boolean = enabled && recipeBookButton.value

    @JvmStatic
    fun hidesToast(toast: Toast): Boolean {
        if (!enabled) return false
        return when (toast) {
            is TutorialToast, is RecipeToast -> tutorialToasts.value
            is SystemToast -> chatWarningToast.value && toast.token == SystemToast.SystemToastId.UNSECURE_SERVER_WARNING
            else -> false
        }
    }

    @JvmStatic
    fun hidesArmor(state: EntityRenderState): Boolean {
        if (!enabled || state !is AvatarRenderState || state.isInvisible) return false
        val client = Minecraft.getInstance()
        val ownId = client.player?.id
        if (state.id == ownId) return ownArmor.value
        if (!othersArmor.value) return false
        val entity = client.level?.getEntity(state.id) as? Player ?: return false
        return entity.uuid.version() == REAL_PLAYER_UUID_VERSION
    }

    private const val REAL_PLAYER_UUID_VERSION = 4
}

internal fun isBlankTooltip(lines: List<String>): Boolean = lines.all { stripFormatting(it).isBlank() }

@GsmFeature
internal object Fullbright : Feature("fullbright", "Fullbright", "lights up everything", Category.RENDER) {
    private val mode = dropdown("mode", "Mode", FullbrightMode.entries.map(FullbrightMode::label), FullbrightMode.AMBIENT.label)
    private var appliedNightVision: MobEffectInstance? = null

    const val GAMMA_BRIGHTNESS = 1600f

    init {
        GsmMod.events.subscribe<ClientTickEvent>(enabledCheck = { enabled }) { event -> syncNightVision(event.client.player) }
    }

    override fun onDisable() = removeNightVision(Minecraft.getInstance().player)

    @JvmStatic
    fun lightsAmbient(): Boolean = enabled && currentMode() == FullbrightMode.AMBIENT

    @JvmStatic
    fun boostsGamma(): Boolean = enabled && currentMode() == FullbrightMode.GAMMA

    private fun currentMode(): FullbrightMode = FullbrightMode.fromLabel(mode.value)

    private fun syncNightVision(player: LocalPlayer?) {
        if (player == null) return
        if (currentMode() != FullbrightMode.POTION) {
            removeNightVision(player)
            return
        }
        if (player.hasEffect(MobEffects.NIGHT_VISION)) return
        val effect = MobEffectInstance(MobEffects.NIGHT_VISION, MobEffectInstance.INFINITE_DURATION, 0, false, false, false)
        player.addEffect(effect)
        appliedNightVision = effect
    }

    private fun removeNightVision(player: LocalPlayer?) {
        val effect = appliedNightVision ?: return
        appliedNightVision = null
        if (player != null && player.getEffect(MobEffects.NIGHT_VISION) === effect) player.removeEffect(MobEffects.NIGHT_VISION)
    }
}

internal enum class FullbrightMode(val label: String) {
    AMBIENT("Ambient"),
    GAMMA("Gamma"),
    POTION("Potion");

    companion object {
        fun fromLabel(label: String): FullbrightMode = entries.first { it.label == label }
    }
}

@GsmFeature
internal object Viewmodel : Feature("viewmodel", "Viewmodel", "moves, scales and animates your held item", Category.RENDER) {
    private val offsetX = group("Transform") { slider("offset_x", "Offset X", 0.0, -1.0..1.0) }
    private val offsetY = group("Transform") { slider("offset_y", "Offset Y", 0.0, -1.0..1.0) }
    private val offsetZ = group("Transform") { slider("offset_z", "Offset Z", 0.0, -1.0..1.0) }
    private val rotateX = group("Transform") { slider("rotate_x", "Rotate X", 0.0, -180.0..180.0) }
    private val rotateY = group("Transform") { slider("rotate_y", "Rotate Y", 0.0, -180.0..180.0) }
    private val rotateZ = group("Transform") { slider("rotate_z", "Rotate Z", 0.0, -180.0..180.0) }
    private val itemScale = group("Transform") { slider("scale", "Scale", 1.0, 0.1..2.0) }
    private val swingSpeed = group("Animations") {
        stepper("swing_speed", "Swing Speed", 1.0, 0.25..2.5, 0.05) { "${Math.round(it * 100)}%" }
    }
    private val ignoreHaste = group("Animations") { toggle("ignore_haste", "Ignore Haste on Swing") }
    private val noHandSway = group("Animations") { toggle("no_hand_sway", "No Hand Sway") }
    private val swordBlock = group("Old Animations") {
        toggle("sword_block", "1.8 Sword Block").describedAs("hold use with a sword, visual only")
    }
    private val stopBreakingWhileBlocking = group("Old Animations") {
        toggle("stop_breaking_while_blocking", "Stop Breaking While Blocking", true, visibleWhen = { swordBlock.value })
    }
    private val fastCrouch = group("Old Animations") {
        toggle("fast_crouch", "Fast Crouch").describedAs("client side camera eye height snap only")
    }
    private val oldBowPosition = group("Old Animations") { toggle("old_bow_position", "Old Bow Position") }
    private val oldRodPosition = group("Old Animations") { toggle("old_rod_position", "Old Fishing Rod Position") }

    const val SWORD_BLOCK_ARM_PITCH = -0.7853982f
    const val SWORD_BLOCK_ARM_YAW = 0.5235988f

    @JvmStatic
    fun active(): Boolean = enabled

    @JvmStatic
    fun offsetX(mainHand: Boolean): Float = offsetX.value.toFloat() * if (mainHand) 1f else -1f

    @JvmStatic
    fun offsetY(): Float = offsetY.value.toFloat()

    @JvmStatic
    fun offsetZ(): Float = offsetZ.value.toFloat()

    @JvmStatic
    fun rotateX(): Float = rotateX.value.toFloat()

    @JvmStatic
    fun rotateY(mainHand: Boolean): Float = rotateY.value.toFloat() * if (mainHand) 1f else -1f

    @JvmStatic
    fun rotateZ(mainHand: Boolean): Float = rotateZ.value.toFloat() * if (mainHand) 1f else -1f

    @JvmStatic
    fun scale(): Float = itemScale.value.toFloat()

    @JvmStatic
    fun disablesHandSway(): Boolean = enabled && noHandSway.value

    @JvmStatic
    fun usesFastCrouch(): Boolean = enabled && fastCrouch.value

    @JvmStatic
    fun usesOldBow(): Boolean = enabled && oldBowPosition.value

    @JvmStatic
    fun usesOldRod(): Boolean = enabled && oldRodPosition.value

    @JvmStatic
    fun isSwordBlocking(hand: net.minecraft.world.InteractionHand, stack: net.minecraft.world.item.ItemStack): Boolean {
        if (!enabled || !swordBlock.value || hand != net.minecraft.world.InteractionHand.MAIN_HAND) return false
        if (!stack.`is`(net.minecraft.tags.ItemTags.SWORDS)) return false
        val client: net.minecraft.client.Minecraft? = net.minecraft.client.Minecraft.getInstance()
        return client != null && client.gui.screen() == null && client.options.keyUse.isDown
    }

    @JvmStatic
    fun blocksMiningWhileSwordBlocking(): Boolean {
        if (!enabled || !swordBlock.value || !stopBreakingWhileBlocking.value) return false
        val client: net.minecraft.client.Minecraft? = net.minecraft.client.Minecraft.getInstance()
        val player = client?.player ?: return false
        return isSwordBlocking(net.minecraft.world.InteractionHand.MAIN_HAND, player.mainHandItem)
    }

    @JvmStatic
    fun swingDuration(vanillaDuration: Int): Int {
        if (!enabled) return vanillaDuration
        val base = if (ignoreHaste.value) 6 else vanillaDuration
        return ViewmodelLogic.swingDuration(base, swingSpeed.value)
    }
}

internal object ViewmodelLogic {
    fun swingDuration(baseTicks: Int, speedMultiplier: Double): Int {
        val safeSpeed = speedMultiplier.coerceIn(0.25, 2.5)
        return Math.round(baseTicks / safeSpeed).toInt().coerceAtLeast(1)
    }
}
