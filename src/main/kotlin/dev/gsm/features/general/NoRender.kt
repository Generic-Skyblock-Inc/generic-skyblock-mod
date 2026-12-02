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
    private val fireOverlay = group("overlays") { toggle("fire_overlay", "hide fire overlay") }
    private val lowFire = group("overlays") { toggle("low_fire", "low fire overlay") }
    private val statusEffects = group("overlays") { toggle("status_effects", "hide status effect icons") }
    private val hurtCam = group("overlays") { toggle("hurt_cam", "no hurt cam") }
    private val nausea = group("overlays") { toggle("nausea", "hide nausea and portal wobble") }
    private val blindness = group("overlays") { toggle("blindness", "hide blindness") }
    private val darkness = group("overlays") { toggle("darkness", "hide darkness") }
    private val waterOverlay = group("overlays") { toggle("water_overlay", "hide underwater overlay") }
    private val instantWaterFog = group("overlays") { toggle("instant_water_fog", "instant water fog").describedAs("no underwater fog fade in") }
    private val inWallOverlay = group("overlays") { toggle("in_wall_overlay", "hide in wall overlay") }
    private val heldItemName = group("overlays") { toggle("held_item_name", "hide held item name") }
    private val ownArmor = group("armor") { toggle("own_armor", "hide own armor") }
    private val othersArmor = group("armor") { toggle("others_armor", "hide other players armor") }
    private val stuckArrows = group("armor") { toggle("stuck_arrows", "hide stuck arrows and stingers") }
    private val lightning = group("world") { toggle("lightning", "hide lightning") }
    private val explosions = group("world") { toggle("explosions", "hide explosions") }
    private val expOrbs = group("world") { toggle("exp_orbs", "hide exp orbs") }
    private val fallingBlocks = group("world") { toggle("falling_blocks", "hide falling blocks") }
    private val fireworks = group("world") { toggle("fireworks", "hide fireworks") }
    private val dyingMobs = group("world") { toggle("dying_mobs", "hide dying mobs") }
    private val entityFire = group("world") { toggle("entity_fire", "hide fire on entities") }
    private val fireParticles = group("particles") { toggle("fire_particles", "hide flame and smoke particles") }
    private val portalParticles = group("particles") { toggle("portal_particles", "hide portal particles") }
    private val emptyTooltips = group("menus") { toggle("empty_tooltips", "hide blank tooltips").describedAs("menu filler like glass panes") }
    private val inventoryEffects = group("menus") { toggle("inventory_effects", "hide effects in inventory") }
    private val recipeBookButton = group("menus") { toggle("recipe_book_button", "hide recipe book button") }
    private val tutorialToasts = group("toasts") { toggle("tutorial_toasts", "hide tutorial and recipe toasts") }
    private val chatWarningToast = group("toasts") { toggle("chat_warning_toast", "hide insecure chat toast") }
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
    private val offsetX = slider("offset_x", "offset x", 0.0, -1.0..1.0)
    private val offsetY = slider("offset_y", "offset y", 0.0, -1.0..1.0)
    private val offsetZ = slider("offset_z", "offset z", 0.0, -1.0..1.0)
    private val itemScale = slider("scale", "scale", 1.0, 0.1..2.0)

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
