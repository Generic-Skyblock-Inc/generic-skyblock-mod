package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.audio.GsmAudio
import dev.gsm.core.config.ConfigManager
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.HudRenderEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.repo.NeuRepo
import dev.gsm.features.general.RareDropParser.Drop
import dev.gsm.features.general.RareDropParser.Tier
import dev.gsm.features.general.itemlist.RepoItemStacks
import dev.gsm.ui.popup.PopupHud
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ColorUtil
import dev.gsm.util.formatCoins
import dev.gsm.util.nowMs
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.Style
import net.minecraft.network.chat.TextColor
import net.minecraft.sounds.SoundEvents
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import net.minecraft.world.item.ItemStack
import java.util.Optional
import kotlin.math.roundToInt

@GsmFeature
internal object RareDropPopups : Feature(
    "rare_drop_popup", "Rare Drop Popups", "shows rare drops and their value", Category.CHAT, defaultEnabled = true,
) {
    private const val RETIRED_Y_OFFSET = "y_offset"
    private const val DEFAULT_TOP = 80f
    private const val COINS_PER_MILLION = 1_000_000.0
    private const val ANIMATION_NAME_MS = 2_000L
    private const val ANIMATION_FADE_MS = 400L

    private val minTier = group("Filter") {
        dropdown("min_tier", "Minimum Tier", RareDropParser.MinimumTier.entries.map { it.label }, RareDropParser.Filter.DEFAULT.minimumTier.label)
            .describedAs("hides lower drops")
    }
    internal val minValue = group("Filter") {
        slider("min_value", "Minimum Value", RareDropParser.Filter.DEFAULT.minimumValue / COINS_PER_MILLION, 0.0..100.0)
            .describedAs("in millions, hides cheaper priced drops")
    }
    private val duration = group("Display") { slider("duration_sec", "Duration in Seconds", 6.0, 2.0..15.0) }
    internal val position = group("Display") {
        hud("card_position", "Card Position", HudBounds(y = DEFAULT_TOP * PopupHud.REFERENCE_GUI_PER_UNIT, anchor = HudAnchor.TOP_CENTER))
    }
    private val playSound = group("Display") { toggle("sound", "Sound", true) }
    private val showChatValue = group("Display") { toggle("show_chat_value", "Show Value in Chat") }
    private val itemAnimationKinds = group("Drop Animation") {
        multiSelect(
            "item_animation_kinds",
            "Item Animation Drops",
            RareDropAnimation.Kind.entries.map { it.label },
            emptySet(),
        ).describedAs("floating item animation for matching drops")
    }
    private val itemAnimationName = group("Drop Animation") {
        toggle("item_animation_name", "Show Item Name on Animation", true)
    }
    private val announceInParty = group("Party") { toggle("announce_in_party", "Announce in Party") }
    private val minAnnounceValue = group("Party") {
        slider("min_announce_value", "Minimum Announce Value", 10_000_000.0, 0.0..1_000_000_000.0)
    }

    private var animationName: String? = null
    private var animationColor: Int = -1
    private var animationExpiresAt: Long = 0L

    init {
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar) return@listen
            val drop = RareDropParser.parse(legacyText(event.formatted), Minecraft.getInstance().player?.gameProfile?.name())
            if (drop != null) {
                onDrop(drop)
            } else if (itemAnimationKinds.value.isNotEmpty()) {
                val extra = RareDropAnimation.parseExtra(event.plain) ?: return@listen
                if (extra.kind.label in itemAnimationKinds.value) triggerAnimation(extra, alreadyPlayedSound = false)
            }
        }
        listen<HudRenderEvent>(GsmMod.events) { event ->
            RareDropCards.render(event.graphics, position.bounds)
            renderAnimationName(event.graphics)
        }
        listen<WorldChangeEvent>(GsmMod.events) {
            RareDropCards.clear()
            clearAnimation()
        }
        PopupHud.register(this, position, RareDropCards.SLOT, RareDropCards::drawPreview)
    }

    internal val retiredYOffset = ConfigManager.RetiredMigration(this) { retired ->
        val offset = (retired[RETIRED_Y_OFFSET] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
        if (offset != null && offset.isFinite() && position.bounds == position.defaultValue) {
            position.bounds = position.defaultValue.copy(y = offset.toFloat() * PopupHud.REFERENCE_GUI_PER_UNIT)
        }
        setOf(RETIRED_Y_OFFSET)
    }

    override fun onDisable() {
        RareDropCards.clear()
        clearAnimation()
    }

    private fun clearAnimation() {
        animationName = null
        animationExpiresAt = 0L
    }

    private fun onDrop(drop: Drop) {
        val index = NeuRepo.index
        val repoIds = index?.itemsNamed(drop.item)?.map { it.id }.orEmpty()
        val ids = RareDropParser.marketIds(drop, repoIds)
        val value = RareDropParser.estimateValue(drop, ids, GsmMod.prices.currentSnapshot())
        val filter = RareDropParser.Filter(RareDropParser.MinimumTier.parse(minTier.value), minValue.value * COINS_PER_MILLION)
        val icon = index?.let { repo -> ids.firstOrNull { repo.item(it) != null }?.let { RepoItemStacks.stack(repo, it) } }
            ?.takeUnless(ItemStack::isEmpty)
        var soundPlayed = false
        if (filter.shows(drop, value)) {
            RareDropCards.show(drop, value, icon, (duration.value * 1_000).toLong())
            if (playSound.value) {
                GsmAudio.playUi(sound(drop.tier), volume = 0.8f, pitch = 1f)
                soundPlayed = true
            }
            AutoScreenshot.onRareDrop(drop.displayItem)
        }
        if (itemAnimationKinds.value.isNotEmpty()) {
            val effect = RareDropAnimation.classifyDrop(drop, repoIds)
            if (effect != null && effect.kind.label in itemAnimationKinds.value) {
                triggerAnimation(effect, alreadyPlayedSound = soundPlayed, fallbackIcon = icon)
            }
        }
        val price = value?.let { "${formatCoins(it)} coins" }
        if (price != null && showChatValue.value) ClientFeedback.sendClientMessage("${drop.displayItem}: $price")
        if (announceInParty.value && (drop.tier.rank >= Tier.CRAZY_RARE.rank || (value != null && value >= minAnnounceValue.value))) {
            ClientFeedback.sendPartyChat("[GSM] ${drop.tier.label.lowercase()}: ${drop.displayItem}${price?.let { " ($it)" }.orEmpty()}")
        }
    }

    private fun triggerAnimation(effect: RareDropAnimation.Effect, alreadyPlayedSound: Boolean, fallbackIcon: ItemStack? = null) {
        val client = Minecraft.getInstance()
        val player = client.player ?: return
        val repo = NeuRepo.index
        val stack = repo?.let { index ->
            effect.itemIds.firstNotNullOfOrNull { id -> index.item(id)?.let { RepoItemStacks.stack(index, id) } }
        }?.takeUnless(ItemStack::isEmpty) ?: fallbackIcon ?: return
        //? if >=26.3 {
        /*player.displayItemActivation(stack)
        *///?} else {
        client.gameRenderer.displayItemActivation(stack)
        //?}
        val particle = when (effect.kind) {
            RareDropAnimation.Kind.RNG_DROPS -> ParticleTypes.SCRAPE
            RareDropAnimation.Kind.DYES -> ParticleTypes.TRIAL_SPAWNER_DETECTED_PLAYER
            RareDropAnimation.Kind.DUNGEON_DROPS, RareDropAnimation.Kind.TROPHY_FISH -> ParticleTypes.PORTAL
        }
        client.particleEngine.createTrackingEmitter(player, particle, 30)
        if (playSound.value && !alreadyPlayedSound) {
            GsmAudio.playUi(SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, volume = 0.8f, pitch = 1f)
        }
        if (itemAnimationName.value) {
            animationName = effect.displayName
            animationColor = effect.colorArgb
            animationExpiresAt = nowMs() + ANIMATION_NAME_MS
        }
    }

    private fun renderAnimationName(graphics: GuiGraphicsExtractor) {
        val text = animationName ?: return
        val remaining = animationExpiresAt - nowMs()
        if (remaining <= 0L) {
            clearAnimation()
            return
        }
        val alpha = if (remaining < ANIMATION_FADE_MS) (remaining.toDouble() / ANIMATION_FADE_MS * 255).roundToInt().coerceIn(8, 255) else 255
        val client = Minecraft.getInstance()
        graphics.centeredText(
            client.font,
            text,
            client.window.guiScaledWidth / 2,
            client.window.guiScaledHeight / 2 + 44,
            ColorUtil.withAlpha(animationColor, alpha),
        )
    }

    private fun sound(tier: Tier) = when {
        tier.rank >= Tier.INSANE.rank -> SoundEvents.UI_TOAST_CHALLENGE_COMPLETE
        tier.rank >= Tier.CRAZY_RARE.rank -> SoundEvents.PLAYER_LEVELUP
        else -> SoundEvents.EXPERIENCE_ORB_PICKUP
    }

    private val legacyCodes: Map<Int, Char> = "0123456789abcdef".mapNotNull { code ->
        ChatFormatting.getByCode(code)?.let(TextColor::fromLegacyFormat)?.let { it.value to code }
    }.toMap()

    private fun legacyText(component: Component): String = buildString {
        component.visit<Unit>({ style, text ->
            append('§').append(style.color?.value?.let(legacyCodes::get) ?: 'r')
            if (style.isBold) append("§l")
            append(text)
            Optional.empty()
        }, Style.EMPTY)
    }
}
