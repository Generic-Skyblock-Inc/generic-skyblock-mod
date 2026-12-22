package dev.gsm.features.render

import dev.gsm.GsmMod
import dev.gsm.core.event.EntityRenderCheck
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
import net.minecraft.core.particles.ParticleType
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.resources.Identifier
import net.minecraft.world.entity.ExperienceOrb
import net.minecraft.world.entity.LightningBolt
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.item.FallingBlockEntity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.entity.projectile.FireworkRocketEntity

@GsmFeature
internal object NoRender : Feature("no_render", "No Render", "hides visual clutter", Category.RENDER) {
    private val overlays = multiSelect("overlays", "Overlays", NoRenderOverlay.entries.map(NoRenderOverlay::label))
    private val players = multiSelect("players", "Players", NoRenderPlayer.entries.map(NoRenderPlayer::label))
    private val world = multiSelect("world", "World", NoRenderWorld.entries.map(NoRenderWorld::label))
    private val particles = multiSelect("particles", "Particles", NoRenderParticle.entries.map(NoRenderParticle::label))
    private val pickParticles = action("pick_particles", "Pick Particles", ::openParticlePicker).describedAs("hide any particle by type")
    private val pickedParticles = text("particle_types", "Picked Particles", visibleWhen = { false })
    private val menus = multiSelect("menus", "Menus", NoRenderMenu.entries.map(NoRenderMenu::label))
    private var compiledGroups: Set<String>? = null
    private var compiledPicks: String? = null
    private var hiddenParticleTypes: Set<ParticleType<*>> = emptySet()
    private const val LOW_FIRE_DROP = 0.3f
    private const val TOOLTIP_PRIORITY = -1_000

    init {
        GsmMod.events.subscribe<EntityRenderCheck>(enabledCheck = { enabled }) { check ->
            val entity = check.entity
            val hidden = when (entity) {
                is LightningBolt -> hides(NoRenderWorld.LIGHTNING)
                is ExperienceOrb -> hides(NoRenderWorld.EXP_ORBS)
                is FallingBlockEntity -> hides(NoRenderWorld.FALLING_BLOCKS)
                is FireworkRocketEntity -> hides(NoRenderWorld.FIREWORKS)
                is Player -> false
                is LivingEntity -> hides(NoRenderWorld.DYING_MOBS) && entity.isDeadOrDying
                else -> false
            }
            if (hidden) check.hide()
        }
        GsmMod.events.subscribe<TooltipEvent>(priority = TOOLTIP_PRIORITY, enabledCheck = { hides(NoRenderMenu.BLANK_TOOLTIPS) }) { event ->
            if (GsmMod.skyBlock.inSkyBlock && isBlankTooltip(event.lines.map { it.string })) event.lines.clear()
        }
    }

    var hiddenParticles: HiddenParticles
        get() = HiddenParticles(particles.value, NoRenderParticles.parse(pickedParticles.value))
        set(next) {
            particles.value = next.groups
            pickedParticles.value = NoRenderParticles.format(next.picked)
        }

    private fun openParticlePicker() {
        val client = Minecraft.getInstance()
        client.schedule { client.gui.setScreen(ParticlePickerScreen(client.gui.screen())) }
    }

    private fun hiddenTypes(): Set<ParticleType<*>> {
        val groups = particles.value
        val picks = pickedParticles.value
        if (groups !== compiledGroups || picks !== compiledPicks) {
            hiddenParticleTypes = hiddenParticles.ids.mapNotNullTo(HashSet()) { id ->
                Identifier.tryParse(id)?.let(BuiltInRegistries.PARTICLE_TYPE::getValue)
            }
            compiledGroups = groups
            compiledPicks = picks
        }
        return hiddenParticleTypes
    }

    @JvmStatic
    fun hidesParticle(type: ParticleType<*>): Boolean = enabled && type in hiddenTypes()

    @JvmStatic
    fun hidesBlockParticles(): Boolean = hidesParticle(ParticleTypes.BLOCK)

    private fun hides(option: NoRenderOverlay): Boolean = enabled && option.label in overlays.value

    private fun hides(option: NoRenderPlayer): Boolean = enabled && option.label in players.value

    private fun hides(option: NoRenderWorld): Boolean = enabled && option.label in world.value

    private fun hides(option: NoRenderMenu): Boolean = enabled && option.label in menus.value

    @JvmStatic
    fun hidesFireOverlay(): Boolean = hides(NoRenderOverlay.FIRE)

    @JvmStatic
    fun fireOverlayDrop(): Float = if (hides(NoRenderOverlay.LOWER_FIRE)) LOW_FIRE_DROP else 0f

    @JvmStatic
    fun hidesStatusEffects(): Boolean = hides(NoRenderOverlay.STATUS_EFFECTS)

    @JvmStatic
    fun hidesHurtCam(): Boolean = hides(NoRenderOverlay.HURT_CAM)

    @JvmStatic
    fun hidesNausea(): Boolean = hides(NoRenderOverlay.NAUSEA)

    @JvmStatic
    fun hidesBlindness(): Boolean = hides(NoRenderOverlay.BLINDNESS)

    @JvmStatic
    fun hidesDarkness(): Boolean = hides(NoRenderOverlay.DARKNESS)

    @JvmStatic
    fun hidesWaterOverlay(): Boolean = hides(NoRenderOverlay.UNDERWATER)

    @JvmStatic
    fun instantWaterFog(): Boolean = hides(NoRenderOverlay.WATER_FOG_FADE)

    @JvmStatic
    fun noNetherFogDarkening(): Boolean = hides(NoRenderOverlay.NETHER_FOG_DARKENING)

    @JvmStatic
    fun hidesInWallOverlay(): Boolean = hides(NoRenderOverlay.IN_WALL)

    @JvmStatic
    fun hidesHeldItemName(): Boolean = hides(NoRenderOverlay.HELD_ITEM_NAME)

    @JvmStatic
    fun hidesNightVision(): Boolean = hides(NoRenderOverlay.NIGHT_VISION)

    @JvmStatic
    fun hidesStuckArrows(): Boolean = hides(NoRenderPlayer.STUCK_ARROWS)

    @JvmStatic
    fun hidesEntityFire(): Boolean = hides(NoRenderWorld.ENTITY_FIRE)

    @JvmStatic
    fun hidesInventoryEffects(): Boolean = hides(NoRenderMenu.INVENTORY_EFFECTS)

    @JvmStatic
    fun hidesRecipeBookButton(): Boolean = hides(NoRenderMenu.RECIPE_BOOK_BUTTON)

    @JvmStatic
    fun hidesToast(toast: Toast): Boolean = when (toast) {
        is TutorialToast, is RecipeToast -> hides(NoRenderMenu.TUTORIAL_TOASTS)
        is SystemToast -> hides(NoRenderMenu.INSECURE_CHAT_TOAST) && toast.token == SystemToast.SystemToastId.UNSECURE_SERVER_WARNING
        else -> false
    }

    @JvmStatic
    fun hidesArmor(state: EntityRenderState): Boolean {
        if (!enabled || state !is AvatarRenderState || state.isInvisible) return false
        val client = Minecraft.getInstance()
        val ownId = client.player?.id
        if (state.id == ownId) return hides(NoRenderPlayer.OWN_ARMOR)
        if (!hides(NoRenderPlayer.OTHERS_ARMOR)) return false
        val entity = client.level?.getEntity(state.id) as? Player ?: return false
        return entity.uuid.version() == REAL_PLAYER_UUID_VERSION
    }

    private const val REAL_PLAYER_UUID_VERSION = 4
}

internal enum class NoRenderOverlay(val label: String) {
    FIRE("Fire"),
    LOWER_FIRE("Lower Fire"),
    STATUS_EFFECTS("Status Effect Icons"),
    HURT_CAM("Hurt Cam"),
    NAUSEA("Nausea and Portal Wobble"),
    BLINDNESS("Blindness"),
    DARKNESS("Darkness"),
    UNDERWATER("Underwater"),
    WATER_FOG_FADE("Water Fog Fade"),
    NETHER_FOG_DARKENING("Nether Fog Darkening"),
    IN_WALL("In Wall"),
    HELD_ITEM_NAME("Held Item Name"),
    NIGHT_VISION("Night Vision"),
}

internal enum class NoRenderPlayer(val label: String) {
    OWN_ARMOR("Own Armor"),
    OTHERS_ARMOR("Other Players Armor"),
    STUCK_ARROWS("Stuck Arrows and Stingers"),
}

internal enum class NoRenderWorld(val label: String) {
    LIGHTNING("Lightning"),
    EXP_ORBS("Exp Orbs"),
    FALLING_BLOCKS("Falling Blocks"),
    FIREWORKS("Fireworks"),
    DYING_MOBS("Dying Mobs"),
    ENTITY_FIRE("Fire on Entities"),
}

internal enum class NoRenderMenu(val label: String) {
    BLANK_TOOLTIPS("Blank Tooltips"),
    INVENTORY_EFFECTS("Effects in Inventory"),
    RECIPE_BOOK_BUTTON("Recipe Book Button"),
    TUTORIAL_TOASTS("Tutorial and Recipe Toasts"),
    INSECURE_CHAT_TOAST("Insecure Chat Toast"),
}

internal fun isBlankTooltip(lines: List<String>): Boolean = lines.all { stripFormatting(it).isBlank() }
