package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.audio.GsmAudio
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.HudRenderEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.repo.NeuRepo
import dev.gsm.features.economy.EconomyPrices
import dev.gsm.features.general.RareDropParser.Drop
import dev.gsm.features.general.RareDropParser.Tier
import dev.gsm.features.general.itemlist.RepoItemStacks
import dev.gsm.ui.hud.HudText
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
import net.minecraft.world.item.ItemStack
import java.util.Optional
import kotlin.math.roundToInt

@GsmFeature
internal object RareDropPopups : Feature(
    "rare_drop_popup", "Rare Drops", "item animation with name and value", Category.CHAT, defaultEnabled = true,
) {
    private const val COINS_PER_MILLION = 1_000_000.0
    private const val ANIMATION_MS = 2_000L
    private const val ANIMATION_FADE_MS = 400L
    private const val LINE_OFFSET_Y = 44
    private const val PARTICLE_TICKS = 30
    private const val RGB_MASK = 0xFFFFFF
    private const val WHITE = -1

    internal val minValue = group("Filter") {
        slider("min_value", "Minimum Value", RareDropParser.Filter.DEFAULT.minimumValue / COINS_PER_MILLION, 0.0..100.0)
            .describedAs("in millions, hides cheaper priced drops")
    }
    private val playSound = group("Display") { toggle("sound", "Sound", true) }
    private val showLine = group("Display") { toggle("item_animation_name", "Show Name and Value", true) }
    private val showChatValue = group("Display") { toggle("show_chat_value", "Show Value in Chat") }
    private val announceInParty = group("Party") { toggle("announce_in_party", "Announce in Party") }
    private val minAnnounceValue = group("Party") {
        slider("min_announce_value", "Minimum Announce Value", 10_000_000.0, 0.0..1_000_000_000.0)
    }

    private data class PlayingAnimation(
        val priority: RareDropAnimation.Priority,
        val endsAt: Long,
        val name: String,
        val line: Component,
    )

    private var playingAnimation: PlayingAnimation? = null

    internal val playingName: String? get() = playingAnimation?.takeIf { it.endsAt > nowMs() }?.name

    init {
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar) return@listen
            val drop = RareDropParser.parse(legacyText(event.formatted), Minecraft.getInstance().player?.gameProfile?.name())
            if (drop != null) {
                onDrop(drop)
            } else {
                val extra = RareDropAnimation.parseExtra(event.plain) ?: return@listen
                play(extra, extra.itemIds.firstNotNullOfOrNull(sellValues()))
            }
        }
        listen<HudRenderEvent>(GsmMod.events) { event -> renderLine(event.graphics) }
        listen<WorldChangeEvent>(GsmMod.events) { clear() }
    }

    override fun onDisable() {
        clear()
    }

    internal fun clear() {
        playingAnimation = null
    }

    private fun onDrop(drop: Drop) {
        val repoIds = NeuRepo.index?.itemsNamed(drop.item)?.map { it.id }.orEmpty()
        val value = RareDropParser.estimateValue(drop, RareDropParser.marketIds(drop, repoIds), sellValues())
        if (play(RareDropAnimation.classifyDrop(drop, repoIds), value)) AutoScreenshot.onRareDrop(drop.displayItem)
        val price = value?.let { "${formatCoins(it)} coins" }
        if (price != null && showChatValue.value) ClientFeedback.sendClientMessage("${drop.displayItem}: $price")
        if (announceInParty.value && (drop.tier.rank >= Tier.CRAZY_RARE.rank || (value != null && value >= minAnnounceValue.value))) {
            ClientFeedback.sendPartyChat("[GSM] ${drop.tier.label.lowercase()}: ${drop.displayItem}${price?.let { " ($it)" }.orEmpty()}")
        }
    }

    private fun sellValues(): (String) -> Double? {
        val snapshot = GsmMod.prices.currentSnapshot()
        val npc = NeuRepo.npcSellPrices.value
        return { id -> EconomyPrices.sellValue(snapshot, id, npc?.price(id)) }
    }

    private fun play(effect: RareDropAnimation.Effect, value: Double?): Boolean {
        if (!RareDropParser.Filter(minValue.value * COINS_PER_MILLION).shows(value)) return false
        val client = Minecraft.getInstance()
        val player = client.player ?: return false
        val now = nowMs()
        val priority = RareDropAnimation.priority(effect, value)
        val playing = playingAnimation?.takeIf { it.endsAt > now }
        if (playing != null && priority <= playing.priority) return false
        val stack = NeuRepo.index?.let { index ->
            effect.itemIds.firstNotNullOfOrNull { id -> index.item(id)?.let { RepoItemStacks.stack(index, id) } }
        }?.takeUnless(ItemStack::isEmpty)
        if (stack != null) {
            //? if >=26.3 {
            /*player.displayItemActivation(stack)
            *///?} else {
            client.gameRenderer.displayItemActivation(stack)
            //?}
        }
        client.particleEngine.createTrackingEmitter(player, particle(effect.kind), PARTICLE_TICKS)
        if (playSound.value) GsmAudio.playUi(sound(effect.tierRank), volume = 0.8f, pitch = 1f)
        playingAnimation = PlayingAnimation(priority, now + ANIMATION_MS, effect.displayName, line(effect, value))
        return true
    }

    private fun line(effect: RareDropAnimation.Effect, value: Double?): Component {
        val name = Component.literal(effect.displayName).withColor(effect.colorArgb and RGB_MASK)
        if (value == null) return name
        return name.append(Component.literal(" ${formatCoins(value)}").withColor(HudText.COINS and RGB_MASK))
    }

    private fun renderLine(graphics: GuiGraphicsExtractor) {
        val playing = playingAnimation ?: return
        val remaining = playing.endsAt - nowMs()
        if (remaining <= 0L) {
            clear()
            return
        }
        if (!showLine.value) return
        val alpha = if (remaining < ANIMATION_FADE_MS) (remaining.toDouble() / ANIMATION_FADE_MS * 255).roundToInt().coerceIn(8, 255) else 255
        val client = Minecraft.getInstance()
        graphics.centeredText(
            client.font,
            playing.line,
            client.window.guiScaledWidth / 2,
            client.window.guiScaledHeight / 2 + LINE_OFFSET_Y,
            ColorUtil.withAlpha(WHITE, alpha),
        )
    }

    private fun particle(kind: RareDropAnimation.Kind) = when (kind) {
        RareDropAnimation.Kind.RNG_DROPS -> ParticleTypes.SCRAPE
        RareDropAnimation.Kind.DYES -> ParticleTypes.TRIAL_SPAWNER_DETECTED_PLAYER
        RareDropAnimation.Kind.DUNGEON_DROPS, RareDropAnimation.Kind.TROPHY_FISH -> ParticleTypes.PORTAL
    }

    private fun sound(tierRank: Int) = when {
        tierRank >= Tier.INSANE.rank -> SoundEvents.UI_TOAST_CHALLENGE_COMPLETE
        tierRank >= Tier.CRAZY_RARE.rank -> SoundEvents.PLAYER_LEVELUP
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
