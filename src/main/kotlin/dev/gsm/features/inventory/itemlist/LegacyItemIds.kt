package dev.gsm.features.inventory.itemlist

internal object LegacyItemIds {
    private const val NAMESPACE = "minecraft:"

    private val colors = listOf(
        "white", "orange", "magenta", "light_blue", "yellow", "lime", "pink", "gray",
        "light_gray", "cyan", "purple", "blue", "brown", "green", "red", "black",
    )
    private val dyes = listOf(
        "ink_sac", "red_dye", "green_dye", "cocoa_beans", "lapis_lazuli", "purple_dye", "cyan_dye", "light_gray_dye",
        "gray_dye", "pink_dye", "lime_dye", "yellow_dye", "light_blue_dye", "magenta_dye", "orange_dye", "bone_meal",
    )
    private val woods = listOf("oak", "spruce", "birch", "jungle", "acacia", "dark_oak")

    private val variants: Map<String, List<String>> = mapOf(
        "skull" to listOf("skeleton_skull", "wither_skeleton_skull", "zombie_head", "player_head", "creeper_head", "dragon_head"),
        "dye" to dyes,
        "fish" to listOf("cod", "salmon", "tropical_fish", "pufferfish"),
        "cooked_fish" to listOf("cooked_cod", "cooked_salmon"),
        "log" to woods.take(4).map { "${it}_log" },
        "log2" to woods.drop(4).map { "${it}_log" },
        "leaves" to woods.take(4).map { "${it}_leaves" },
        "leaves2" to woods.drop(4).map { "${it}_leaves" },
        "planks" to woods.map { "${it}_planks" },
        "sapling" to woods.map { "${it}_sapling" },
        "wooden_slab" to woods.map { "${it}_slab" },
        "stone" to listOf("stone", "granite", "polished_granite", "diorite", "polished_diorite", "andesite", "polished_andesite"),
        "stonebrick" to listOf("stone_bricks", "mossy_stone_bricks", "cracked_stone_bricks", "chiseled_stone_bricks"),
        "stone_slab" to listOf(
            "smooth_stone_slab", "sandstone_slab", "petrified_oak_slab", "cobblestone_slab",
            "brick_slab", "stone_brick_slab", "nether_brick_slab", "quartz_slab",
        ),
        "stone_slab2" to listOf("red_sandstone_slab"),
        "sandstone" to listOf("sandstone", "chiseled_sandstone", "cut_sandstone"),
        "red_sandstone" to listOf("red_sandstone", "chiseled_red_sandstone", "cut_red_sandstone"),
        "prismarine" to listOf("prismarine", "prismarine_bricks", "dark_prismarine"),
        "quartz_block" to listOf("quartz_block", "chiseled_quartz_block", "quartz_pillar"),
        "sand" to listOf("sand", "red_sand"),
        "dirt" to listOf("dirt", "coarse_dirt", "podzol"),
        "sponge" to listOf("sponge", "wet_sponge"),
        "coal" to listOf("coal", "charcoal"),
        "cobblestone_wall" to listOf("cobblestone_wall", "mossy_cobblestone_wall"),
        "golden_apple" to listOf("golden_apple", "enchanted_golden_apple"),
        "tallgrass" to listOf("dead_bush", "short_grass", "fern"),
        "red_flower" to listOf(
            "poppy", "blue_orchid", "allium", "azure_bluet", "red_tulip", "orange_tulip", "white_tulip", "pink_tulip", "oxeye_daisy",
        ),
        "double_plant" to listOf("sunflower", "lilac", "tall_grass", "large_fern", "rose_bush", "peony"),
        "wool" to colors.map { "${it}_wool" },
        "carpet" to colors.map { "${it}_carpet" },
        "stained_glass" to colors.map { "${it}_stained_glass" },
        "stained_glass_pane" to colors.map { "${it}_stained_glass_pane" },
        "stained_hardened_clay" to colors.map { "${it}_terracotta" },
        "banner" to colors.reversed().map { "${it}_banner" },
    )

    private val renamed = mapOf(
        "bed" to "red_bed",
        "boat" to "oak_boat",
        "brick_block" to "bricks",
        "chorus_fruit_popped" to "popped_chorus_fruit",
        "deadbush" to "dead_bush",
        "fence" to "oak_fence",
        "fence_gate" to "oak_fence_gate",
        "firework_charge" to "firework_star",
        "fireworks" to "firework_rocket",
        "golden_rail" to "powered_rail",
        "grass" to "grass_block",
        "hardened_clay" to "terracotta",
        "lit_pumpkin" to "jack_o_lantern",
        "melon" to "melon_slice",
        "melon_block" to "melon",
        "mob_spawner" to "spawner",
        "monster_egg" to "infested_stone",
        "nether_brick" to "nether_bricks",
        "netherbrick" to "nether_brick",
        "noteblock" to "note_block",
        "quartz_ore" to "nether_quartz_ore",
        "reeds" to "sugar_cane",
        "sign" to "oak_sign",
        "slime" to "slime_block",
        "snow" to "snow_block",
        "snow_layer" to "snow",
        "speckled_melon" to "glistering_melon_slice",
        "trapdoor" to "oak_trapdoor",
        "waterlily" to "lily_pad",
        "web" to "cobweb",
        "wooden_button" to "oak_button",
        "wooden_door" to "oak_door",
        "wooden_pressure_plate" to "oak_pressure_plate",
        "yellow_flower" to "dandelion",
    )

    private val spawnEggs = mapOf(
        50 to "creeper", 51 to "skeleton", 52 to "spider", 54 to "zombie", 55 to "slime", 56 to "ghast",
        57 to "zombified_piglin", 58 to "enderman", 59 to "cave_spider", 60 to "silverfish", 61 to "blaze",
        62 to "magma_cube", 65 to "bat", 66 to "witch", 67 to "endermite", 68 to "guardian", 90 to "pig",
        91 to "sheep", 92 to "cow", 93 to "chicken", 94 to "squid", 95 to "wolf", 96 to "mooshroom",
        98 to "ocelot", 100 to "horse", 101 to "rabbit", 120 to "villager",
    )

    fun modernPath(legacyId: String, damage: Int): String {
        val path = legacyId.trim().lowercase().removePrefix(NAMESPACE)
        variants[path]?.let { names -> return names.getOrElse(damage) { names.first() } }
        if (path.startsWith("record_")) return "music_disc_" + path.removePrefix("record_")
        if (path == "spawn_egg") return "${spawnEggs[damage] ?: "pig"}_spawn_egg"
        return renamed[path] ?: path
    }
}
