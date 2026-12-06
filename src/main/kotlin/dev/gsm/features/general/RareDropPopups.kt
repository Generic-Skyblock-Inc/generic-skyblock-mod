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
import dev.gsm.util.formatCoins
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.Style
import net.minecraft.network.chat.TextColor
import net.minecraft.sounds.SoundEvents
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import net.minecraft.world.item.ItemStack
import java.util.Optional

@GsmFeature
internal object RareDropPopups : Feature(
    "rare_drop_popup", "Rare Drop Popups", "shows rare drops and their value", Category.CHAT, defaultEnabled = true,
) {
    private const val RETIRED_Y_OFFSET = "y_offset"
    private const val DEFAULT_TOP = 80f
    private const val COINS_PER_MILLION = 1_000_000.0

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
    private val announceInParty = group("Party") { toggle("announce_in_party", "Announce in Party") }
    private val minAnnounceValue = group("Party") {
        slider("min_announce_value", "Minimum Announce Value", 10_000_000.0, 0.0..1_000_000_000.0)
    }

    init {
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar) return@listen
            val drop = RareDropParser.parse(legacyText(event.formatted), Minecraft.getInstance().player?.gameProfile?.name()) ?: return@listen
            onDrop(drop)
        }
        listen<HudRenderEvent>(GsmMod.events) { event -> RareDropCards.render(event.graphics, position.bounds) }
        listen<WorldChangeEvent>(GsmMod.events) { RareDropCards.clear() }
        PopupHud.register(this, position, RareDropCards.SLOT, RareDropCards::drawPreview)
    }

    internal val retiredYOffset = ConfigManager.RetiredMigration(this) { retired ->
        val offset = (retired[RETIRED_Y_OFFSET] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
        if (offset != null && offset.isFinite() && position.bounds == position.defaultValue) {
            position.bounds = position.defaultValue.copy(y = offset.toFloat() * PopupHud.REFERENCE_GUI_PER_UNIT)
        }
        setOf(RETIRED_Y_OFFSET)
    }

    override fun onDisable() = RareDropCards.clear()

    private fun onDrop(drop: Drop) {
        val index = NeuRepo.index
        val ids = RareDropParser.marketIds(drop, index?.itemsNamed(drop.item)?.map { it.id }.orEmpty())
        val value = RareDropParser.estimateValue(drop, ids, GsmMod.prices.currentSnapshot())
        val filter = RareDropParser.Filter(RareDropParser.MinimumTier.parse(minTier.value), minValue.value * COINS_PER_MILLION)
        if (filter.shows(drop, value)) {
            val icon = index?.let { repo -> ids.firstOrNull { repo.item(it) != null }?.let { RepoItemStacks.stack(repo, it) } }
            RareDropCards.show(drop, value, icon?.takeUnless(ItemStack::isEmpty), (duration.value * 1_000).toLong())
            if (playSound.value) GsmAudio.playUi(sound(drop.tier), volume = 0.8f, pitch = 1f)
            AutoScreenshot.onRareDrop(drop.displayItem)
        }
        val price = value?.let { "${formatCoins(it)} coins" }
        if (price != null && showChatValue.value) ClientFeedback.sendClientMessage("${drop.displayItem}: $price")
        if (announceInParty.value && (drop.tier.rank >= Tier.CRAZY_RARE.rank || (value != null && value >= minAnnounceValue.value))) {
            ClientFeedback.sendPartyChat("[GSM] ${drop.tier.label.lowercase()}: ${drop.displayItem}${price?.let { " ($it)" }.orEmpty()}")
        }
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
