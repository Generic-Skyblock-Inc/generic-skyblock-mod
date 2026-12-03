package dev.gsm.features.general

import dev.gsm.GsmMod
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
import net.minecraft.client.renderer.entity.state.AvatarRenderState
import net.minecraft.client.renderer.entity.state.EntityRenderState
import net.minecraft.core.particles.ParticleTypes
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
    @JvmStatic
    fun active(): Boolean = enabled
}

@GsmFeature
internal object Viewmodel : Feature("viewmodel", "Viewmodel", "moves and scales your held item", Category.RENDER) {
    private val offsetX = slider("offset_x", "Offset X", 0.0, -1.0..1.0)
    private val offsetY = slider("offset_y", "Offset Y", 0.0, -1.0..1.0)
    private val offsetZ = slider("offset_z", "Offset Z", 0.0, -1.0..1.0)
    private val itemScale = slider("scale", "Scale", 1.0, 0.1..2.0)

    @JvmStatic
    fun active(): Boolean = enabled

    @JvmStatic
    fun offsetX(mainHand: Boolean): Float = offsetX.value.toFloat() * if (mainHand) 1f else -1f

    @JvmStatic
    fun offsetY(): Float = offsetY.value.toFloat()

    @JvmStatic
    fun offsetZ(): Float = offsetZ.value.toFloat()

    @JvmStatic
    fun scale(): Float = itemScale.value.toFloat()
}
