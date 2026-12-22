package dev.gsm.features.inventory

import com.google.common.collect.ImmutableMultimap
import com.mojang.authlib.GameProfile
import com.mojang.authlib.properties.Property
import com.mojang.authlib.properties.PropertyMap
import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.core.skyblock.SkyBlockRarity
import dev.gsm.ui.screen.CAPTION_PADDING
import dev.gsm.ui.screen.drawCaption
import dev.gsm.ui.skija.RoundedBoxes
import dev.gsm.ui.skija.UiTheme
import dev.gsm.util.InputUtil
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.core.component.DataComponents
import net.minecraft.network.chat.Component
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.component.ResolvableProfile
import java.util.UUID
import kotlin.math.roundToInt

internal class PetWheelScreen(
    private val pets: List<PetWheelPet>,
    private val wheelKey: String,
    private val onPick: (PetWheelPet) -> Unit,
) : Screen(Component.literal("Pet Wheel")) {
    private val icons = pets.map(::icon)

    private val centerX: Int get() = width / 2
    private val centerY: Int get() = height / 2
    private val radius: Int get() = (minOf(width, height) * RADIUS_FRACTION).roundToInt().coerceIn(MIN_RADIUS, MAX_RADIUS)

    override fun extractRenderState(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, a: Float) {
        super.extractRenderState(graphics, mouseX, mouseY, a)
        val hovered = segment(mouseX.toDouble(), mouseY.toDouble())
        val pose = graphics.pose()
        for ((index, pet) in pets.withIndex()) {
            val center = PetWheelGeometry.segmentCenter(index, pets.size, radius.toDouble())
            val x = centerX + center.x.roundToInt() - TILE / 2
            val y = centerY + center.y.roundToInt() - TILE / 2
            val active = index == hovered
            RoundedBoxes.outlined(graphics, x, y, x + TILE, y + TILE, if (active) UiTheme.hover else UiTheme.panel, if (active) rarityColor(pet) else UiTheme.outline)
            pose.pushMatrix()
            try {
                pose.translate((x + (TILE - ICON) / 2).toFloat(), (y + (TILE - ICON) / 2).toFloat())
                pose.scale(ICON_SCALE, ICON_SCALE)
                graphics.item(icons[index], 0, 0)
            } finally {
                pose.popMatrix()
            }
        }
        val label = hovered?.let { pets[it].name } ?: "release over a pet"
        val color = hovered?.let { rarityColor(pets[it]) } ?: UiTheme.muted
        drawCaption(graphics, font, centerX, centerY - font.lineHeight / 2 - CAPTION_PADDING, label to color)
    }

    override fun keyReleased(event: KeyEvent): Boolean {
        if (!InputUtil.matchesKey(wheelKey, event)) return super.keyReleased(event)
        val window = minecraft.window
        pick(minecraft.mouseHandler.getScaledXPos(window), minecraft.mouseHandler.getScaledYPos(window))
        return true
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return super.mouseClicked(event, doubleClick)
        pick(event.x(), event.y())
        return true
    }

    override fun mouseReleased(event: MouseButtonEvent): Boolean =
        InputUtil.mouseKey(event.buttonInfo())?.let(::keyReleased) ?: super.mouseReleased(event)

    private fun segment(x: Double, y: Double) =
        PetWheelGeometry.atCursor(x, y, centerX, centerY, pets.size, DEADZONE)

    private fun pick(x: Double, y: Double) {
        val chosen = segment(x, y)?.let(pets::get)
        onClose()
        if (chosen != null) onPick(chosen)
    }

    override fun isPauseScreen() = false

    private fun rarityColor(pet: PetWheelPet): Int = UiTheme.readable((SkyBlockRarity.ofLabel(pet.rarity?.uppercase())?.takeIf { it <= SkyBlockRarity.VERY_SPECIAL }?.color ?: WHITE) or OPAQUE)

    private fun icon(pet: PetWheelPet): ItemStack {
        val texture = pet.texture ?: return ItemStack(Items.BONE)
        val stack = ItemStack(Items.PLAYER_HEAD)
        val properties = PropertyMap(ImmutableMultimap.of(TEXTURES, Property(TEXTURES, texture)))
        stack.set(DataComponents.PROFILE, ResolvableProfile.createResolved(GameProfile(UUID.nameUUIDFromBytes(texture.toByteArray()), "", properties)))
        return stack
    }

    private companion object {
        const val TILE = 40
        const val ICON = 32
        const val ICON_SCALE = 2f
        const val DEADZONE = 18.0
        const val RADIUS_FRACTION = 0.28
        const val MIN_RADIUS = 60
        const val MAX_RADIUS = 110
        const val TEXTURES = "textures"
        const val WHITE = 0xFFFFFF
        const val OPAQUE = 0xFF000000.toInt()
    }
}
