package dev.gsm.features.general.profileviewer

import com.google.common.collect.ImmutableMultimap
import com.mojang.authlib.GameProfile
import com.mojang.authlib.properties.Property
import com.mojang.authlib.properties.PropertyMap
import dev.gsm.core.repo.NeuPetLeveling
import dev.gsm.core.repo.NeuPetNumbers
import dev.gsm.core.repo.NeuRepoIndex
import dev.gsm.core.repo.SkullTextures
import dev.gsm.core.skyblock.SkyBlockItemData
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.core.skyblock.SkyBlockRarity
import dev.gsm.features.economy.CraftCostCalculator
import dev.gsm.features.economy.ItemModifiers
import dev.gsm.features.economy.ItemPrices
import dev.gsm.features.economy.ItemValueEstimator
import dev.gsm.features.economy.ItemValueRules
import dev.gsm.features.economy.basePrice
import dev.gsm.features.inventory.EnchantRepo
import dev.gsm.features.inventory.itemlist.RepoItemStacks
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.formatCoins
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import net.minecraft.ChatFormatting
import net.minecraft.core.component.DataComponents
import net.minecraft.nbt.CompoundTag
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.MutableComponent
import net.minecraft.network.chat.Style
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.component.DyedItemColor
import net.minecraft.world.item.component.ItemLore
import net.minecraft.world.item.component.ResolvableProfile
import net.minecraft.world.item.component.TooltipDisplay
import java.util.Locale
import java.util.UUID
import kotlin.math.floor

internal object ProfileItemStacks {
    private const val TEXTURES = "textures"
    private val hiddenVanillaTooltip: TooltipDisplay by lazy {
        TooltipDisplay.DEFAULT
            .withHidden(DataComponents.ATTRIBUTE_MODIFIERS, true)
            .withHidden(DataComponents.DYED_COLOR, true)
            .withHidden(DataComponents.ENCHANTMENTS, true)
            .withHidden(DataComponents.STORED_ENCHANTMENTS, true)
            .withHidden(DataComponents.UNBREAKABLE, true)
            .withHidden(DataComponents.TRIM, true)
            .withHidden(DataComponents.CAN_BREAK, true)
            .withHidden(DataComponents.CAN_PLACE_ON, true)
    }

    fun stack(item: LegacyItem, index: NeuRepoIndex?): ItemStack {
        val repoId = repoId(item)
        val stack = when {
            index != null && repoId != null && index.item(repoId) != null -> RepoItemStacks.stack(index, repoId).copyWithCount(item.count)
            item.skullTexture != null -> ItemStack(Items.PLAYER_HEAD, item.count)
            item.legacyItemId != null -> ItemStack(legacyVanillaItem(item.legacyItemId), item.count)
            else -> ItemStack(Items.BARRIER, item.count)
        }
        if (item.name.isNotEmpty() || item.lore.isNotEmpty()) {
            val loreLines = if (item.lore.isNotEmpty()) item.lore else synthesizedLore(item.extra)
            stack.set(DataComponents.CUSTOM_NAME, plain(item.name))
            stack.set(DataComponents.LORE, ItemLore(loreLines.map(::plain)))
        }
        SkyBlockItemData.write(stack, item.extra)
        stack.set(DataComponents.TOOLTIP_DISPLAY, hiddenVanillaTooltip)
        if (item.skullTexture != null && stack.`is`(Items.PLAYER_HEAD)) stack.set(DataComponents.PROFILE, profile(item.skullTexture))
        if (item.color != null) stack.set(DataComponents.DYED_COLOR, DyedItemColor(item.color))
        if (item.glint) stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true)
        return stack
    }

    fun pet(pet: PetStats, level: LevelProgress?, index: NeuRepoIndex?): ItemStack {
        val repoId = petRepoId(pet, index)
        val basePetId = basePetRepoId(pet, index)
        val stack = if (index != null && repoId != null) RepoItemStacks.stack(index, repoId).copy()
        else ItemStack(Items.BONE)
        val baseNeu = if (index != null && basePetId != null) index.item(basePetId) else null
        val tier = pet.shownTier
        val rarityLabel = tier.uppercase(Locale.ROOT).replace('_', ' ')
        val rarityColor = ProfileText.rarityColor(tier)
        val levelText = level?.let { "§7[Lvl ${it.level}] " }.orEmpty()
        val displayName = pet.type.split('_').filter(String::isNotEmpty)
            .joinToString(" ") { it.lowercase(Locale.ROOT).replaceFirstChar(Char::titlecase) }
        stack.set(DataComponents.CUSTOM_NAME, plain("$levelText$rarityColor$displayName"))
        stack.set(DataComponents.TOOLTIP_DISPLAY, hiddenVanillaTooltip)

        val petExtra = CompoundTag().apply {
            putString("id", "PET")
            val heldJson = pet.heldItem?.let { ""","heldItem":"$it"""" }.orEmpty()
            putString("petInfo", """{"type":"${pet.type}","tier":"${pet.tier}","exp":${pet.xp}$heldJson}""")
        }
        SkyBlockItemData.write(stack, petExtra)

        val lore = buildList {
            baseNeu?.lore?.firstOrNull()?.takeIf { it.isNotBlank() }?.let(::add)
            val numbers = index?.petNumbers?.get(pet.type.uppercase(Locale.ROOT))?.let { tiers ->
                tiers[tier.uppercase(Locale.ROOT)] ?: tiers.values.firstOrNull()
            }
            val body = baseNeu?.lore?.let { resolvePetLore(it, numbers, level?.level ?: 1) }.orEmpty()
            if (body.isNotEmpty()) {
                add("")
                addAll(body)
            }
            pet.heldItem?.let { heldId ->
                add("")
                val heldName = index?.item(heldId)?.displayName ?: "§a${ProfileText.titleCase(heldId.removePrefix("PET_ITEM_"))}"
                add("§6Held Item: $heldName")
            }
            pet.skin?.let { skinId ->
                val fullId = if (skinId.startsWith("PET_SKIN_")) skinId else "PET_SKIN_$skinId"
                val skinName = index?.item(fullId)?.displayName ?: "§d${ProfileText.titleCase(skinId)}"
                add("§7Skin: $skinName")
            }
            add("")
            if (level != null && level.maxed) {
                add("§bMAX LEVEL")
                add("§8Total XP: ${formatCoins(pet.xp)}")
            } else if (level != null) {
                add("§7Progress to Level ${level.level + 1}: §e${ProfileText.percent(level.progress)}")
                val filled = (level.progress * 20).toInt().coerceIn(0, 20)
                add("§2${"━".repeat(filled)}§f${"━".repeat(20 - filled)} §e${formatCoins(pet.xp)} §7(${formatCoins(level.xpToNext ?: 0.0)} left)")
            } else {
                add("§7XP: §f${formatCoins(pet.xp)}")
            }
            if (pet.active) add("§aCurrently Active")
            add("")
            add("$rarityColor§l$rarityLabel PET")
        }
        stack.set(DataComponents.LORE, ItemLore(lore.map(::plain)))
        if (pet.active) stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true)
        return stack
    }

    private fun basePetRepoId(pet: PetStats, index: NeuRepoIndex?): String? {
        if (index == null) return null
        val exact = SkyBlockItemUtil.petMarketId(pet.type, pet.shownTier)
        if (exact != null && index.item(exact) != null) return exact
        val type = pet.type.uppercase(Locale.ROOT)
        for (tier in fallbackPetTiers) {
            val candidate = "$type;$tier"
            if (index.item(candidate) != null) return candidate
        }
        return null
    }

    internal fun resolvePetLore(neuLore: List<String>, numbers: NeuPetNumbers?, level: Int): List<String> {
        val out = ArrayList<String>()
        for (raw in neuLore.drop(1)) {
            val trimmed = raw.trim()
            if (trimmed.startsWith("§eRight-click") || trimmed.startsWith("§8Can be upgraded") || trimmed.endsWith("PET")) break
            if (trimmed.isEmpty()) {
                if (out.isNotEmpty() && out.last().isNotEmpty()) out += ""
                continue
            }
            val line = numbers?.fill(raw, level) ?: raw
            if ('{' in line && '}' in line) continue
            out += line
        }
        while (out.isNotEmpty() && out.last().isEmpty()) out.removeLast()
        return out
    }

    internal fun synthesizedLore(extra: CompoundTag): List<String> {
        val enchants = extra.getCompound("enchantments").orElse(null) ?: return emptyList()
        if (enchants.isEmpty) return emptyList()
        val entries = enchants.keySet().mapNotNull { key ->
            val lvl = enchants.getInt(key).orElse(0)
            if (lvl <= 0) null else key to lvl
        }.sortedWith(compareByDescending<Pair<String, Int>> { it.first.startsWith("ultimate_") }.thenBy { it.first })
        val catalog = EnchantRepo.catalog.value
        return entries.chunked(3).map { chunk ->
            chunk.joinToString("§9, ") { (key, lvl) ->
                val ultimate = key.startsWith("ultimate_")
                val clean = catalog?.displayName(key) ?: run {
                    val base = if (key == "ultimate_wise" || key == "ultimate_jerry") key else key.removePrefix("ultimate_")
                    base.split('_').filter(String::isNotEmpty)
                        .joinToString(" ") { it.replaceFirstChar(Char::titlecase) }
                }
                val prefix = if (ultimate) "§d§l" else "§9"
                "$prefix$clean ${SkyBlockNumbers.romanLevel(lvl)}"
            }
        }
    }

    internal fun petRepoId(pet: PetStats, index: NeuRepoIndex?): String? {
        if (index == null) return null
        val skin = pet.skin?.uppercase(Locale.ROOT)
        if (!skin.isNullOrBlank()) {
            val skinId = if (skin.startsWith("PET_SKIN_")) skin else "PET_SKIN_$skin"
            if (index.item(skinId) != null) return skinId
            if (index.item(skin) != null) return skin
        }
        val exact = SkyBlockItemUtil.petMarketId(pet.type, pet.shownTier)
        if (exact != null && index.item(exact) != null) return exact
        val type = pet.type.uppercase(Locale.ROOT)
        for (tier in fallbackPetTiers) {
            val candidate = "$type;$tier"
            if (index.item(candidate) != null) return candidate
        }
        return null
    }

    private val fallbackPetTiers = intArrayOf(4, 5, 3, 2, 1, 0)

    fun petLevel(pet: PetStats, leveling: NeuPetLeveling?): LevelProgress? =
        leveling?.takeIf { it.levels.isNotEmpty() }?.let { ProfileLeveling.pet(pet.type, pet.shownTier, pet.xp, it) }

    internal fun petInfo(extra: CompoundTag): JsonObject? = SkyBlockItemData.petInfo(extra)?.let { info ->
        try {
            Json.parseToJsonElement(info) as? JsonObject
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    internal fun repoId(item: LegacyItem): String? {
        val id = item.skyBlockId ?: return null
        if (id != "PET") return id
        val json = petInfo(item.extra) ?: return id
        val type = (json["type"] as? JsonPrimitive)?.contentOrNull ?: return id
        val tier = (json["tier"] as? JsonPrimitive)?.contentOrNull ?: return id
        return SkyBlockItemUtil.petMarketId(type, tier) ?: id
    }

    internal fun legacyComponent(text: String): MutableComponent {
        if (text.isEmpty()) return Component.empty()
        val root = Component.empty()
        val buffer = StringBuilder()
        var style = Style.EMPTY.withItalic(false)
        var i = 0
        fun flush() {
            if (buffer.isEmpty()) return
            root.append(Component.literal(buffer.toString()).withStyle(style))
            buffer.setLength(0)
        }
        while (i < text.length) {
            if (text[i] == '§' && i + 1 < text.length) {
                val fmt = ChatFormatting.getByCode(text[i + 1])
                if (fmt != null) {
                    flush()
                    style = when (fmt) {
                        ChatFormatting.RESET -> Style.EMPTY.withItalic(false)
                        ChatFormatting.BOLD -> style.withBold(true)
                        ChatFormatting.ITALIC -> style.withItalic(true)
                        ChatFormatting.UNDERLINE -> style.withUnderlined(true)
                        ChatFormatting.STRIKETHROUGH -> style.withStrikethrough(true)
                        ChatFormatting.OBFUSCATED -> style.withObfuscated(true)
                        else -> Style.EMPTY.withItalic(false).withColor(fmt)
                    }
                    i += 2
                    continue
                }
            }
            buffer.append(text[i++])
        }
        flush()
        return root
    }

    private fun plain(text: String): Component = legacyComponent(text)

    internal fun legacyVanillaItem(id: Int): net.minecraft.world.item.Item = when (id) {
        46 -> Items.TNT
        256 -> Items.IRON_SHOVEL
        257 -> Items.IRON_PICKAXE
        258 -> Items.IRON_AXE
        261 -> Items.BOW
        262 -> Items.ARROW
        267 -> Items.IRON_SWORD
        268 -> Items.WOODEN_SWORD
        272 -> Items.STONE_SWORD
        276 -> Items.DIAMOND_SWORD
        277 -> Items.DIAMOND_SHOVEL
        278 -> Items.DIAMOND_PICKAXE
        279 -> Items.DIAMOND_AXE
        280 -> Items.STICK
        283 -> Items.GOLDEN_SWORD
        284 -> Items.GOLDEN_SHOVEL
        285 -> Items.GOLDEN_PICKAXE
        286 -> Items.GOLDEN_AXE
        290 -> Items.WOODEN_HOE
        291 -> Items.STONE_HOE
        292 -> Items.IRON_HOE
        293 -> Items.DIAMOND_HOE
        294 -> Items.GOLDEN_HOE
        298 -> Items.LEATHER_HELMET
        299 -> Items.LEATHER_CHESTPLATE
        300 -> Items.LEATHER_LEGGINGS
        301 -> Items.LEATHER_BOOTS
        302 -> Items.CHAINMAIL_HELMET
        303 -> Items.CHAINMAIL_CHESTPLATE
        304 -> Items.CHAINMAIL_LEGGINGS
        305 -> Items.CHAINMAIL_BOOTS
        306 -> Items.IRON_HELMET
        307 -> Items.IRON_CHESTPLATE
        308 -> Items.IRON_LEGGINGS
        309 -> Items.IRON_BOOTS
        310 -> Items.DIAMOND_HELMET
        311 -> Items.DIAMOND_CHESTPLATE
        312 -> Items.DIAMOND_LEGGINGS
        313 -> Items.DIAMOND_BOOTS
        314 -> Items.GOLDEN_HELMET
        315 -> Items.GOLDEN_CHESTPLATE
        316 -> Items.GOLDEN_LEGGINGS
        317 -> Items.GOLDEN_BOOTS
        340 -> Items.BOOK
        346 -> Items.FISHING_ROD
        368 -> Items.ENDER_PEARL
        369 -> Items.BLAZE_ROD
        373 -> Items.POTION
        377 -> Items.BLAZE_POWDER
        381 -> Items.ENDER_EYE
        397 -> Items.PLAYER_HEAD
        399 -> Items.NETHER_STAR
        403 -> Items.ENCHANTED_BOOK
        409 -> Items.PRISMARINE_SHARD
        else -> Items.BARRIER
    }

    private fun profile(texture: String): ResolvableProfile {
        val normalized = SkullTextures.normalizeBase64(texture)
        val properties = PropertyMap(ImmutableMultimap.of(TEXTURES, Property(TEXTURES, normalized)))
        return ResolvableProfile.createResolved(GameProfile(UUID.nameUUIDFromBytes(normalized.toByteArray()), "", properties))
    }
}

internal data class NetworthLine(val label: String, val coins: Double, val soulboundCoins: Double = 0.0)

internal data class ValuedItem(val stack: ItemStack, val source: String, val coins: Double, val soulbound: Boolean = false)

internal data class Networth(val lines: List<NetworthLine>, val topItems: List<ValuedItem> = emptyList()) {
    val total: Double get() = lines.sumOf { it.coins }
    val soulbound: Double get() = lines.sumOf { it.soulboundCoins }
    val unsoulbound: Double get() = total - soulbound
}

internal class ProfileNetworth(
    private val prices: ItemPrices,
    private val repo: NeuRepoIndex?,
    rules: ItemValueRules,
    catalog: NetworthCatalog? = null,
) {
    private val craftCosts = repo?.let { CraftCostCalculator(it, prices) }
    private val estimator = ItemValueEstimator(prices, repo, rules) { craftCosts?.craftCost(it) }
    private val valuer = catalog?.let { NetworthValuer(it, repo) }

    fun itemValue(stack: ItemStack): Double {
        if (stack.isEmpty) return 0.0
        val metadata = SkyBlockItemUtil.metadata(stack)
        val id = metadata.id ?: return 0.0
        val priceId = metadata.priceId ?: id
        val custom = SkyBlockItemData.tag(stack)
        val modifiers = custom?.let { ItemModifiers.read(it, priceId, metadata.rarity, metadata.lore) }
        val unit = modifiers?.let { estimator.estimate(it).total } ?: prices.basePrice(priceId) ?: 0.0
        return unit * stack.count
    }

    fun isSoulbound(stack: ItemStack): Boolean {
        if (stack.isEmpty) return false
        if (SkyBlockItemData.tag(stack)?.getBooleanOr("donated_museum", false) == true) return true
        return SkyBlockItemUtil.metadata(stack).lore.any { soulboundLore.matches(it.trim()) }
    }

    fun isSoulbound(pet: PetStats): Boolean = pet.type in soulboundPets

    fun value(stack: ItemStack): Valuation {
        val soulbound = isSoulbound(stack)
        if (valuer == null) return itemValue(stack).let { Valuation(it, if (soulbound) it else 0.0) }
        val extra = SkyBlockItemData.tag(stack) ?: return Valuation.NONE
        ProfileItemStacks.petInfo(extra)?.let(ProfileParser::pet)?.let { return valuer.pet(it, isSoulbound(it)) }
        return valuer.item(extra, stack.count, SkyBlockItemUtil.metadata(stack).lore, soulbound)
    }

    fun petValue(pet: PetStats): Double {
        if (valuer != null) return valuer.pet(pet, isSoulbound(pet)).coins
        val level = ProfileItemStacks.petLevel(pet, repo?.petLeveling)?.level ?: 1
        val base = SkyBlockItemUtil.petMarketId(pet.type, pet.tier)
            ?.let { prices.basePrice(SkyBlockItemUtil.petPriceId(it, level)) } ?: 0.0
        val held = pet.heldItem?.let(prices::price) ?: 0.0
        return base + held
    }

    fun sacksValue(sacks: Map<String, Long>): Double = sacks.entries.sumOf { (id, count) -> commodity(id) * count }

    private fun commodity(id: String): Double = if (valuer != null) valuer.commodity(id) else prices.price(id) ?: 0.0

    fun summarize(
        purse: Double?,
        bank: Double?,
        inventories: Map<InventoryKind, List<ItemStack>>,
        pets: List<PetStats>,
        sacks: Map<String, Long>,
        petStacks: List<ItemStack> = emptyList(),
        personalBank: Double? = null,
        essence: Map<String, Long> = emptyMap(),
        shards: Map<String, Long> = emptyMap(),
        forging: List<String> = emptyList(),
    ): Networth {
        val valued = ArrayList<ValuedItem>()
        val lines = buildList {
            purse?.let { add(NetworthLine("Purse", it)) }
            bank?.let { add(NetworthLine("Bank", it)) }
            personalBank?.let { add(NetworthLine("Personal Bank", it)) }
            for ((kind, stacks) in inventories) {
                var sum = 0.0
                var soulboundSum = 0.0
                for (stack in stacks) {
                    val value = value(stack)
                    if (value.coins <= 0.0) continue
                    sum += value.coins
                    soulboundSum += value.soulboundCoins
                    valued += ValuedItem(stack, kind.label, value.coins, value.soulboundCoins >= value.coins)
                }
                add(NetworthLine(kind.label, sum, soulboundSum))
            }
            if (pets.isNotEmpty()) {
                var sum = 0.0
                var soulboundSum = 0.0
                pets.forEachIndexed { index, pet ->
                    val value = petValue(pet)
                    val soulbound = isSoulbound(pet)
                    sum += value
                    if (soulbound) soulboundSum += value
                    val stack = petStacks.getOrNull(index)
                    if (value > 0.0 && stack != null && !stack.isEmpty) valued += ValuedItem(stack, "Pets", value, soulbound)
                }
                add(NetworthLine("Pets", sum, soulboundSum))
            }
            if (sacks.isNotEmpty()) add(NetworthLine("Sacks", sacksValue(sacks)))
            if (essence.isNotEmpty()) add(NetworthLine("Essence", sacksValue(essence.mapKeys { "ESSENCE_${it.key}" })))
            if (shards.isNotEmpty()) add(NetworthLine("Hunting Box", shards.entries.sumOf { (type, count) -> (prices.sellPrice("SHARD_$type") ?: 0.0) * count }))
            if (forging.isNotEmpty()) add(NetworthLine("Forge", forging.sumOf(::commodity)))
        }
        val top = valued.sortedByDescending { it.coins }.take(12)
        return Networth(lines, top)
    }

    private companion object {
        val soulboundLore = Regex("""\* (?:Co-op )?Soulbound \*""")
        val soulboundPets = setOf("GRANDMA_WOLF", "KUUDRA", "BINGO")
    }
}

internal object ProfileText {
    fun rarityColor(tier: String): String =
        SkyBlockRarity.ofName(tier.uppercase())?.takeIf { it <= SkyBlockRarity.VERY_SPECIAL }?.let { "§${it.colorCode}" } ?: "§f"

    fun titleCase(id: String): String =
        id.split('_').filter(String::isNotEmpty).joinToString(" ") { it.lowercase(Locale.ROOT).replaceFirstChar(Char::titlecase) }

    fun percent(fraction: Double): String = String.format(Locale.ROOT, "%.1f%%", cut(fraction * 100, 10))

    fun level(value: Double): String = String.format(Locale.ROOT, "%.2f", cut(value, 100)).trimEnd('0').trimEnd('.')

    private fun cut(value: Double, steps: Int): Double = floor(value * steps + 1e-6) / steps

    fun level(progress: LevelProgress): String = if (progress.maxed) progress.level.toString() else level(progress.fractional)
}
