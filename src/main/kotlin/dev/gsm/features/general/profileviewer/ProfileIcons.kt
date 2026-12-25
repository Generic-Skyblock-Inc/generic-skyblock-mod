package dev.gsm.features.general.profileviewer

import com.google.common.collect.ImmutableMultimap
import com.mojang.authlib.GameProfile
import com.mojang.authlib.properties.Property
import com.mojang.authlib.properties.PropertyMap
import dev.gsm.core.repo.NeuRepoIndex
import dev.gsm.core.repo.SkullTextures
import dev.gsm.core.repo.SkyHanniRepo
import dev.gsm.features.inventory.itemlist.RepoItemStacks
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.resources.Identifier
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.component.ResolvableProfile
import java.util.Locale
import java.util.UUID

internal enum class StatIcon {
    SKYBLOCK_LEVEL,
    PURSE,
    BANK,
    NETWORTH,
    SKILL_AVERAGE,
    CATACOMBS,
    HOTM,
    MAGICAL_POWER,
    SLAYER_XP,
    SECRETS,
    FAIRY_SOULS,
    CRIMSON,
    POWDER,
    PETS,
    IRONMAN,
    STRANDED,
    BINGO,
}

internal object ProfileIcons {
    private const val TEXTURES = "textures"
    private var cachedRepo: NeuRepoIndex? = null
    private var cachedSkulls: SkullTextures? = null
    private val cache = HashMap<String, ItemStack>()

    fun page(page: ProfilePage, view: ProfileView?, repo: NeuRepoIndex?): ItemStack {
        if (page == ProfilePage.PETS) {
            view?.activePet?.stack?.takeIf { !it.isEmpty }?.let { return it }
            view?.petEntries?.firstOrNull()?.stack?.takeIf { !it.isEmpty }?.let { return it }
        }
        return when (page) {
            ProfilePage.OVERVIEW -> cached(repo, "page:overview", null, null, Items.NETHER_STAR)
            ProfilePage.SKILLS -> cached(repo, "page:skills", null, null, Items.DIAMOND_PICKAXE)
            ProfilePage.SLAYERS -> cached(repo, "page:slayers", listOf("REVENANT_HORROR_5_BOSS", "REVENANT_FLESH"), null, Items.GOLDEN_SWORD)
            ProfilePage.DUNGEONS -> cached(repo, "page:dungeons", listOf("GOLD_NECRON_HEAD", "DIAMOND_NECRON_HEAD"), "WITHER_ESSENCE", Items.SKELETON_SKULL)
            ProfilePage.COLLECTIONS -> cached(repo, "page:collections", null, null, Items.PAINTING)
            ProfilePage.INVENTORY -> cached(repo, "page:inventory", null, null, Items.CHEST)
            ProfilePage.PETS -> cached(repo, "page:pets", listOf("GOLDEN_DRAGON;4", "ENDER_DRAGON;4", "BEE;4"), null, Items.BONE)
            ProfilePage.NETWORTH -> cached(repo, "page:networth", null, "COIN_ITEM_STACK_2", Items.GOLD_INGOT)
            ProfilePage.LOADOUTS -> cached(repo, "page:loadouts", null, null, Items.ARMOR_STAND)
            ProfilePage.MINING -> cached(repo, "page:mining", null, null, Items.PRISMARINE_CRYSTALS)
            ProfilePage.GARDEN -> cached(repo, "page:garden", null, null, Items.SUNFLOWER)
            ProfilePage.RIFT -> cached(repo, "page:rift", listOf("SKYBLOCK_ENIGMA_SOUL"), null, Items.MYCELIUM)
            ProfilePage.RECENT -> cached(repo, "page:recent", null, null, Items.CLOCK)
        }
    }

    fun skill(skill: Skill, repo: NeuRepoIndex?): ItemStack = when (skill) {
        Skill.FARMING -> cached(repo, "skill:farming", null, null, Items.GOLDEN_HOE)
        Skill.MINING -> cached(repo, "skill:mining", null, null, Items.DIAMOND_PICKAXE)
        Skill.COMBAT -> cached(repo, "skill:combat", null, null, Items.DIAMOND_SWORD)
        Skill.FORAGING -> cached(repo, "skill:foraging", null, null, Items.JUNGLE_SAPLING)
        Skill.FISHING -> cached(repo, "skill:fishing", null, null, Items.FISHING_ROD)
        Skill.ENCHANTING -> cached(repo, "skill:enchanting", null, null, Items.ENCHANTING_TABLE)
        Skill.ALCHEMY -> cached(repo, "skill:alchemy", null, null, Items.BREWING_STAND)
        Skill.TAMING -> cached(repo, "skill:taming", null, null, Items.WOLF_SPAWN_EGG)
        Skill.CARPENTRY -> cached(repo, "skill:carpentry", null, null, Items.CRAFTING_TABLE)
        Skill.HUNTING -> cached(repo, "skill:hunting", null, null, Items.CROSSBOW)
        Skill.RUNECRAFTING -> cached(repo, "skill:runecrafting", null, null, Items.MAGMA_CREAM)
        Skill.SOCIAL -> cached(repo, "skill:social", null, null, Items.EMERALD)
    }

    fun slayer(slayer: Slayer, repo: NeuRepoIndex?): ItemStack = when (slayer) {
        Slayer.ZOMBIE -> cached(repo, "slayer:zombie", listOf("REVENANT_HORROR_5_BOSS", "REVENANT_HORROR_4_BOSS", "REVENANT_FLESH"), null, Items.ROTTEN_FLESH)
        Slayer.SPIDER -> cached(repo, "slayer:spider", listOf("TARANTULA_BROODFATHER_4_BOSS", "TARANTULA_HELMET", "TARANTULA_WEB"), null, Items.COBWEB)
        Slayer.WOLF -> cached(repo, "slayer:wolf", listOf("SVEN_PACKMASTER_4_BOSS", "WOLF_TOOTH"), null, Items.BONE)
        Slayer.ENDERMAN -> cached(repo, "slayer:enderman", listOf("VOIDGLOOM_SERAPH_4_BOSS", "NULL_SPHERE"), null, Items.ENDER_PEARL)
        Slayer.BLAZE -> cached(repo, "slayer:blaze", listOf("INFERNO_DEMONLORD_4_BOSS", "DERELICT_ASHE"), null, Items.BLAZE_POWDER)
        Slayer.VAMPIRE -> cached(repo, "slayer:vampire", listOf("RIFTSTALKER_BLOODFIEND_5_BOSS", "VAMPIRE_MASK", "COVEN_SEAL"), null, Items.REDSTONE)
    }

    fun catacombs(repo: NeuRepoIndex?): ItemStack =
        cached(repo, "dungeon:cata", listOf("GOLD_NECRON_HEAD", "DIAMOND_NECRON_HEAD"), "WITHER_ESSENCE", Items.SKELETON_SKULL)

    fun dungeonClass(dungeonClass: DungeonClass): ItemStack = when (dungeonClass) {
        DungeonClass.HEALER -> cached(null, "class:healer", null, null, Items.GLISTERING_MELON_SLICE)
        DungeonClass.MAGE -> cached(null, "class:mage", null, null, Items.BLAZE_ROD)
        DungeonClass.BERSERK -> cached(null, "class:berserk", null, null, Items.IRON_SWORD)
        DungeonClass.ARCHER -> cached(null, "class:archer", null, null, Items.BOW)
        DungeonClass.TANK -> cached(null, "class:tank", null, null, Items.SHIELD)
    }

    fun floor(floor: FloorStats, repo: NeuRepoIndex?): ItemStack {
        val tier = if (floor.master) "DIAMOND" else "GOLD"
        val key = "floor:${if (floor.master) "m" else "f"}${floor.floor}"
        return when (floor.floor) {
            0 -> cached(repo, key, null, null, Items.MOSSY_COBBLESTONE)
            1 -> cached(repo, key, listOf("${tier}_BONZO_HEAD", "BONZO_MASK"), null, Items.CLAY_BALL)
            2 -> cached(repo, key, listOf("${tier}_SCARF_HEAD", "SCARF_STUDIES"), null, Items.WRITABLE_BOOK)
            3 -> cached(repo, key, listOf("${tier}_PROFESSOR_HEAD", "ADAPTIVE_HELMET"), null, Items.PRISMARINE_SHARD)
            4 -> cached(repo, key, listOf("${tier}_THORN_HEAD", "SPIRIT_BOW"), null, Items.GHAST_TEAR)
            5 -> cached(repo, key, listOf("${tier}_LIVID_HEAD", "SHADOW_ASSASSIN_HELMET"), null, Items.ENDER_EYE)
            6 -> cached(repo, key, listOf("${tier}_SADAN_HEAD", "NECROMANCER_LORD_HELMET"), null, Items.IRON_BLOCK)
            7 -> cached(repo, key, listOf("${tier}_NECRON_HEAD", "NECRON_HANDLE"), null, Items.NETHER_STAR)
            else -> cached(repo, "floor:other", null, null, Items.SKELETON_SKULL)
        }
    }

    fun inventory(kind: InventoryKind, repo: NeuRepoIndex?): ItemStack = when (kind) {
        InventoryKind.INVENTORY -> cached(repo, "inv:inventory", null, null, Items.CHEST)
        InventoryKind.ARMOR -> cached(repo, "inv:armor", null, null, Items.DIAMOND_CHESTPLATE)
        InventoryKind.EQUIPMENT -> cached(repo, "inv:equipment", null, null, Items.AMETHYST_SHARD)
        InventoryKind.WARDROBE -> cached(repo, "inv:wardrobe", null, null, Items.ARMOR_STAND)
        InventoryKind.ENDER_CHEST -> cached(repo, "inv:ender_chest", null, null, Items.ENDER_CHEST)
        InventoryKind.BACKPACKS -> cached(repo, "inv:backpacks", listOf("JUMBO_BACKPACK", "GREATER_BACKPACK"), null, Items.SHULKER_BOX)
        InventoryKind.ACCESSORIES -> cached(repo, "inv:accessories", listOf("HEGEMONY_ARTIFACT"), null, Items.GOLD_NUGGET)
        InventoryKind.VAULT -> cached(repo, "inv:vault", null, null, Items.BARREL)
        InventoryKind.EQUIPMENT_SETS -> cached(repo, "inv:equipment_sets", null, null, Items.AMETHYST_SHARD)
        InventoryKind.BAGS -> cached(repo, "inv:bags", null, "SB_MENU_SACK_OF_SACKS", Items.BUNDLE)
        InventoryKind.MUSEUM -> cached(repo, "inv:museum", null, null, Items.PAINTING)
        InventoryKind.RIFT -> cached(repo, "inv:rift", null, null, Items.MYCELIUM)
    }

    fun collectionCategory(name: String): ItemStack = when (name.lowercase(Locale.ROOT)) {
        "farming" -> cached(null, "colcat:farming", null, null, Items.GOLDEN_HOE)
        "mining" -> cached(null, "colcat:mining", null, null, Items.DIAMOND_PICKAXE)
        "combat" -> cached(null, "colcat:combat", null, null, Items.DIAMOND_SWORD)
        "foraging" -> cached(null, "colcat:foraging", null, null, Items.OAK_SAPLING)
        "fishing" -> cached(null, "colcat:fishing", null, null, Items.FISHING_ROD)
        "rift" -> cached(null, "colcat:rift", null, null, Items.AMETHYST_CLUSTER)
        "boss" -> cached(null, "colcat:boss", null, null, Items.SKELETON_SKULL)
        else -> cached(null, "colcat:other", null, null, Items.PAINTING)
    }

    fun collectionItem(id: String, repo: NeuRepoIndex?): ItemStack {
        syncSources(repo)
        return cache.getOrPut("col:$id") {
            val mappedRepo = collectionRepoOverrides[id] ?: id
            if (repo != null && repo.item(mappedRepo) != null) {
                RepoItemStacks.stack(repo, mappedRepo)
            } else {
                ItemStack(collectionFallbackItem(id))
            }
        }
    }

    fun item(id: String, repo: NeuRepoIndex?): ItemStack =
        if (repo?.item(id) != null) RepoItemStacks.stack(repo, id) else ItemStack(collectionFallbackItem(id))

    fun stat(icon: StatIcon, repo: NeuRepoIndex?): ItemStack = when (icon) {
        StatIcon.SKYBLOCK_LEVEL -> cached(repo, "stat:sblevel", null, null, Items.EXPERIENCE_BOTTLE)
        StatIcon.PURSE -> cached(repo, "stat:purse", null, "COIN_ITEM_STACK_2", Items.GOLD_INGOT)
        StatIcon.BANK -> cached(repo, "stat:bank", null, "COIN_ITEM_STACK_1", Items.GOLD_BLOCK)
        StatIcon.NETWORTH -> cached(repo, "stat:networth", null, "COIN_ITEM_STACK_2", Items.EMERALD)
        StatIcon.SKILL_AVERAGE -> cached(repo, "stat:skill_avg", null, null, Items.DIAMOND_SWORD)
        StatIcon.CATACOMBS -> catacombs(repo)
        StatIcon.HOTM -> cached(repo, "stat:hotm", null, null, Items.HEART_OF_THE_SEA)
        StatIcon.MAGICAL_POWER -> cached(repo, "stat:mp", listOf("HEGEMONY_ARTIFACT"), null, Items.NETHER_STAR)
        StatIcon.SLAYER_XP -> cached(repo, "stat:slayer", listOf("REVENANT_HORROR_5_BOSS"), null, Items.GOLDEN_SWORD)
        StatIcon.SECRETS -> cached(repo, "stat:secrets", null, null, Items.ENDER_CHEST)
        StatIcon.FAIRY_SOULS -> cached(repo, "stat:fairy", null, null, Items.SOUL_LANTERN)
        StatIcon.CRIMSON -> cached(repo, "stat:crimson", listOf("KUUDRAS_HEART"), null, Items.CRIMSON_FUNGUS)
        StatIcon.POWDER -> cached(repo, "stat:powder", null, null, Items.PRISMARINE_CRYSTALS)
        StatIcon.PETS -> cached(repo, "stat:pets", listOf("GOLDEN_DRAGON;4", "ENDER_DRAGON;4"), null, Items.BONE)
        StatIcon.IRONMAN -> cached(repo, "stat:ironman", null, null, Items.IRON_CHESTPLATE)
        StatIcon.STRANDED -> cached(repo, "stat:stranded", null, null, Items.OAK_SAPLING)
        StatIcon.BINGO -> cached(repo, "stat:bingo", null, null, Items.CLOCK)
    }

    fun gameMode(mode: String?, repo: NeuRepoIndex?): ItemStack? = when (mode?.lowercase(Locale.ROOT)) {
        "ironman" -> stat(StatIcon.IRONMAN, repo)
        "island", "stranded" -> stat(StatIcon.STRANDED, repo)
        "bingo" -> stat(StatIcon.BINGO, repo)
        else -> null
    }

    fun networthLine(label: String, repo: NeuRepoIndex?): ItemStack = when (label.lowercase(Locale.ROOT)) {
        "purse" -> stat(StatIcon.PURSE, repo)
        "bank" -> stat(StatIcon.BANK, repo)
        "inventory" -> inventory(InventoryKind.INVENTORY, repo)
        "armor" -> inventory(InventoryKind.ARMOR, repo)
        "equipment" -> inventory(InventoryKind.EQUIPMENT, repo)
        "wardrobe" -> inventory(InventoryKind.WARDROBE, repo)
        "ender chest" -> inventory(InventoryKind.ENDER_CHEST, repo)
        "backpacks" -> inventory(InventoryKind.BACKPACKS, repo)
        "accessories" -> inventory(InventoryKind.ACCESSORIES, repo)
        "vault" -> inventory(InventoryKind.VAULT, repo)
        "pets" -> stat(StatIcon.PETS, repo)
        "sacks" -> cached(repo, "nw:sacks", null, "SB_MENU_SACK_OF_SACKS", Items.BUNDLE)
        "personal bank" -> stat(StatIcon.BANK, repo)
        "equipment sets" -> inventory(InventoryKind.EQUIPMENT_SETS, repo)
        "bags" -> inventory(InventoryKind.BAGS, repo)
        "museum" -> inventory(InventoryKind.MUSEUM, repo)
        "essence" -> cached(repo, "nw:essence", listOf("ESSENCE_WITHER"), "WITHER_ESSENCE", Items.NETHER_STAR)
        "hunting box" -> skill(Skill.HUNTING, repo)
        "forge" -> cached(repo, "nw:forge", null, null, Items.ANVIL)
        else -> stat(StatIcon.NETWORTH, repo)
    }

    internal fun collectionFallbackItem(id: String): Item {
        collectionVanillaOverrides[id]?.let { return it }
        val normalized = id.lowercase(Locale.ROOT).substringBefore(':')
        val direct = Identifier.tryParse(normalized)?.let { BuiltInRegistries.ITEM.getOptional(it).orElse(null) }
        if (direct != null && direct != Items.AIR) return direct
        return Items.CHEST
    }

    private fun cached(
        repo: NeuRepoIndex?,
        key: String,
        repoIds: List<String>?,
        skyHanniSkull: String?,
        fallback: Item,
    ): ItemStack {
        syncSources(repo)
        return cache.getOrPut(key) {
            if (repo != null && repoIds != null) {
                for (id in repoIds) {
                    if (repo.item(id) != null) return@getOrPut RepoItemStacks.stack(repo, id)
                }
            }
            val skullBase64 = skyHanniSkull?.let { SkyHanniRepo.skulls.value?.texture(it) }
            if (skullBase64 != null) return@getOrPut skullStack(skullBase64)
            ItemStack(fallback)
        }
    }

    private fun skullStack(base64: String): ItemStack {
        val stack = ItemStack(Items.PLAYER_HEAD)
        val normalized = SkullTextures.normalizeBase64(base64)
        val properties = PropertyMap(ImmutableMultimap.of(TEXTURES, Property(TEXTURES, normalized)))
        stack.set(DataComponents.PROFILE, ResolvableProfile.createResolved(GameProfile(UUID.nameUUIDFromBytes(normalized.toByteArray()), "", properties)))
        return stack
    }

    private fun syncSources(repo: NeuRepoIndex?) {
        val skulls = SkyHanniRepo.skulls.value
        if ((repo != null && repo !== cachedRepo) || (skulls != null && skulls !== cachedSkulls)) {
            if (repo != null) cachedRepo = repo
            if (skulls != null) cachedSkulls = skulls
            cache.clear()
        }
    }

    private val collectionRepoOverrides = mapOf(
        "MUSHROOM_COLLECTION" to "RED_MUSHROOM",
        "GEMSTONE_COLLECTION" to "ROUGH_RUBY_GEM",
        "MITHRIL_ORE" to "MITHRIL_ORE",
        "GLACITE" to "GLACITE",
        "UMBER" to "UMBER",
        "TUNGSTEN" to "TUNGSTEN",
        "CHILI_PEPPER" to "CHILI_PEPPER",
    )

    private val collectionVanillaOverrides = mapOf(
        "CARROT_ITEM" to Items.CARROT,
        "POTATO_ITEM" to Items.POTATO,
        "MELON" to Items.MELON_SLICE,
        "SEEDS" to Items.WHEAT_SEEDS,
        "MUSHROOM_COLLECTION" to Items.RED_MUSHROOM,
        "INK_SACK:3" to Items.COCOA_BEANS,
        "INK_SACK:4" to Items.LAPIS_LAZULI,
        "INK_SACK" to Items.INK_SAC,
        "RAW_CHICKEN" to Items.CHICKEN,
        "PORK" to Items.PORKCHOP,
        "NETHER_STALK" to Items.NETHER_WART,
        "ENDER_STONE" to Items.END_STONE,
        "SULPHUR_ORE" to Items.GLOWSTONE_DUST,
        "HARD_STONE" to Items.STONE,
        "MYCEL" to Items.MYCELIUM,
        "SAND:1" to Items.RED_SAND,
        "GEMSTONE_COLLECTION" to Items.AMETHYST_SHARD,
        "MITHRIL_ORE" to Items.PRISMARINE_CRYSTALS,
        "GLACITE" to Items.PACKED_ICE,
        "UMBER" to Items.TERRACOTTA,
        "TUNGSTEN" to Items.COBBLESTONE,
        "QUARTZ" to Items.QUARTZ,
        "SULPHUR" to Items.GUNPOWDER,
        "LOG" to Items.OAK_LOG,
        "LOG:1" to Items.SPRUCE_LOG,
        "LOG:2" to Items.BIRCH_LOG,
        "LOG:3" to Items.JUNGLE_LOG,
        "LOG_2" to Items.ACACIA_LOG,
        "LOG_2:1" to Items.DARK_OAK_LOG,
        "RAW_FISH" to Items.COD,
        "RAW_FISH:1" to Items.SALMON,
        "RAW_FISH:2" to Items.TROPICAL_FISH,
        "RAW_FISH:3" to Items.PUFFERFISH,
        "WATER_LILY" to Items.LILY_PAD,
        "MAGMA_FISH" to Items.MAGMA_CREAM,
        "CHILI_PEPPER" to Items.BLAZE_POWDER,
        "HEMOVIBE" to Items.REDSTONE,
        "TIMITE" to Items.CLOCK,
        "CADUCOUS_STEM" to Items.AMETHYST_SHARD,
        "AGARICUS_CAP" to Items.RED_MUSHROOM,
        "HALF_EATEN_CARROT" to Items.CARROT,
        "METAL_HEART" to Items.IRON_INGOT,
        "WILTED_BERBERIS" to Items.DEAD_BUSH,
    )
}
