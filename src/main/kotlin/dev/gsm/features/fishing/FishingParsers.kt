package dev.gsm.features.fishing

import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.cleanText

internal object FishingParsers {
    private val catchMessages = mapOf(
        "You have angered a legendary creature... Lord Jawbus has arrived." to "Lord Jawbus",
        "You hear a massive rumble as Thunder emerges." to "Thunder",
        "WOAH! A Plhlegblast appeared." to "Plhlegblast",
        "What is this creature!?" to "Yeti",
        "The sky darkens and the air thickens. The end times are upon us: Ragnarok is here." to "Ragnarok",
        "This can't be! The manifestation of death himself!" to "Grim Reaper",
        "Hide no longer, a Great White Shark has tracked your scent and thirsts for your blood!" to "Great White Shark",
        "The spirit of a long lost Phantom Fisher has come to haunt you." to "Phantom Fisher",
        "An Abyssal Miner breaks out of the water!" to "Abyssal Miner",
        "The Water Hydra has come to test your strength." to "Water Hydra",
        "Is this even a fish? It's the Carrot King!" to "Carrot King",
        "A Squid appeared." to "Squid",
        "Pitch darkness reveals a Night Squid." to "Night Squid",
        "You caught a Sea Walker." to "Sea Walker",
        "You stumbled upon a Sea Guardian." to "Sea Guardian",
        "It looks like you've disrupted the Sea Witch's brewing session. Watch out, she's furious!" to "Sea Witch",
        "You reeled in a Sea Archer." to "Sea Archer",
        "The Rider of the Deep has emerged." to "Rider of the Deep",
        "Huh? A Catfish!" to "Catfish",
        "Gross! A Sea Leech!" to "Sea Leech",
        "You've discovered a Guardian Defender of the sea." to "Guardian Defender",
        "You have awoken the Deep Sea Protector, prepare for a battle!" to "Deep Sea Protector",
        "Your Chumcap Bucket trembles, it's an Agarimoo." to "Agarimoo",
        "You get an inkling that you've caught... an Inkling!" to "Inkling",
        "A majestic creature rises from the water. It's a Manta Ray." to "Manta Ray",
        "Is it a frog? Is it a man? Well, yes, sorta, IT'S FROG MAN!!!!!!" to "Frog Man",
        "A Snapping Turtle is coming your way, and it's ANGRY!" to "Snapping Turtle",
        "A garish set of tentacles arise. It's a Blue Ringed Octopus!" to "Blue Ringed Octopus",
        "The water bubbles and froths. A massive form emerges- you have disturbed the Wiki Tiki! You shall pay the price." to "Wiki Tiki",
        "A tiny fin emerges from the water, you've caught a Nurse Shark." to "Nurse Shark",
        "You spot a fin as blue as the water it came from, it's a Blue Shark." to "Blue Shark",
        "A striped beast bounds from the depths, the wild Tiger Shark!" to "Tiger Shark",
        "A Reindrake forms from the depths." to "Reindrake",
        "You found a forgotten Nutcracker laying beneath the ice." to "Nutcracker",
        "Frozen Steve fell into the pond long ago, never to resurface...until now!" to "Frozen Steve",
        "It's a snowman! He looks harmless." to "Frosty",
        "The Grinch stole Jerry's Gifts...get them back!" to "Grinch",
        "Phew! It's only a Scarecrow." to "Scarecrow",
        "You hear trotting from beneath the waves, you caught a Nightmare." to "Nightmare",
        "It must be a full moon, a Werewolf appears." to "Werewolf",
        "Watch out! It's Jumpin' Jack." to "Jumpin' Jack",
        "Smells of burning. Must be a Fried Chicken." to "Fried Chicken",
        "Trouble's brewing, it's a Fireproof Witch!" to "Fireproof Witch",
        "From beneath the lava appears a Magma Slug." to "Magma Slug",
        "You hear a faint Moo from the lava... A Moogma appears." to "Moogma",
        "A small but fearsome Lava Leech emerges." to "Lava Leech",
        "You feel the heat radiating as a Pyroclastic Worm surfaces." to "Pyroclastic Worm",
        "A Lava Flame flies out from beneath the lava." to "Lava Flame",
        "A Fire Eel slithers out from the depths." to "Fire Eel",
        "Taurus and his steed emerge." to "Taurus",
        "You feel a burning sensation as you reel in a Volcanic Snail!" to "Volcanic Snail",
        "A Magma Pillar rises from the lava." to "Magma Pillar",
        "A Fiery Scuttler inconspicuously waddles up to you, friends in tow." to "Fiery Scuttler",
        "An Oasis Rabbit appears from the water." to "Oasis Rabbit",
        "An Oasis Sheep appears from the water." to "Oasis Sheep",
        "A Water Worm surfaces!" to "Water Worm",
        "A Poisoned Water Worm surfaces!" to "Poisoned Water Worm",
        "A Flaming Worm surfaces from the depths!" to "Flaming Worm",
        "A Lava Blaze has surfaced from the depths!" to "Lava Blaze",
        "A Lava Pigman arose from the depths!" to "Lava Pigman",
        "A leech of the mines surfaces... you've caught a Mithril Grubber." to "Small Mithril Grubber",
        "A leech of the mines surfaces... you've caught a Medium Mithril Grubber." to "Medium Mithril Grubber",
        "A leech of the mines surfaces... you've caught a Large Mithril Grubber." to "Large Mithril Grubber",
        "A leech of the mines surfaces... you've caught a Bloated Mithril Grubber." to "Bloated Mithril Grubber",
        "The Trash Gobbler is hungry for you!" to "Trash Gobbler",
        "A Dumpster Diver has emerged from the swamp!" to "Dumpster Diver",
        "The desolate wail of a Banshee breaks the silence." to "Banshee",
        "A swampy mass of slime emerges, the Bayou Sludge!" to "Bayou Sludge",
        "A long snout breaks the surface of the water. It's an Alligator!" to "Alligator",
        "A massive Titanoboa surfaces. Its body stretches as far as the eye can see." to "Titanoboa",
        "A massive Titanoboa surfaces. It's body stretches as far as the eye can see." to "Titanoboa",
        "You've caused a disturbance in the loch. Could it be... Nessie?" to "Nessie",
        "The Loch Emperor arises from the depths." to "The Loch Emperor",
        "A gang of Liltads!" to "Tadgang",
        "You've hooked an Ent, as ancient as the forest itself." to "Ent",
        "Look! A Wetwing emerges!" to "Wetwing",
        "You caught a Stridersurfer." to "Stridersurfer",
        "You've hooked a Bogged!" to "Bogged",
        "An inquisitive Atoll Croaker takes the bait!" to "Atoll Croaker",
        "A Lotus Guardian emerges, ready to protect the Atoll." to "Lotus Guardian",
        "A Drowned Captain takes hold of your bobber!" to "Drowned Captain",
        "What even is that?! A... gorF?" to "gorF",
        "A Puddle Jumper is preparing for liftoff—cast your rod into it and hold on tight!" to "Puddle Jumper",
        "Bow down before the Frog Prince... or pay the hefty price!" to "Frog Prince",
        "A Haggard stumbles to the shore, ready for a fight!" to "Haggard",
        "A Brineling interrupts you with a stream of bubbles!" to "Brineling",
        "A Sprawl emerges from the blue, and it's looking for you!" to "Sprawl",
        "The laughter of a Torrid echoes through the air." to "Torrid",
        "Something zips through the air - it's a Silkbreeze!" to "Silkbreeze",
        "A Giant Isopod was dredged up from the depths!" to "Giant Isopod",
    )
    val rareCreatures = setOf(
        "Lord Jawbus", "Thunder", "Plhlegblast", "Yeti", "Ragnarok", "Grim Reaper", "Great White Shark",
        "Phantom Fisher", "Abyssal Miner", "Reindrake", "Carrot King", "Water Hydra", "Alligator", "Titanoboa",
        "Fiery Scuttler", "Wiki Tiki", "Blue Ringed Octopus", "The Loch Emperor", "Nessie", "Puddle Jumper",
        "Frog Prince", "Silkbreeze", "Giant Isopod", "Magma Pillar", "Nutcracker",
    )
    private val singleHookCreatures = setOf("Puddle Jumper")
    private val creatureNames = catchMessages.values.associateBy { it.lowercase() } + mapOf(
        "sea emperor" to "The Loch Emperor",
        "the sea emperor" to "The Loch Emperor",
        "mithril grubber" to "Small Mithril Grubber",
    )
    val seaCreatures: List<String> = creatureNames.values.distinct().sorted()
    private const val DOUBLE_HOOK_PREFIX = "DOUBLE HOOK! "
    private val commonCatch = Regex("""You (?:caught|reeled in|stumbled upon) an? (.+)[.!]""")
    private val nameplate = Regex("""(?:\[Lv\.?\s*[\d,]+]\s*)?[^\p{L}]*?(\p{L}[\p{L}' -]*?)(?:\s+ᛤ)?(?:\s+([\d,.]+[kKmMbB]?)(?:/([\d,.]+[kKmMbB]?))?\s*[❤♥\p{Co}].*)?""")
    private const val CORRUPTED_PREFIX = "Corrupted "

    private val rareDrop = Regex("""(?:VERY |CRAZY )?RARE DROP!\s+(.+?)(?:\s+\(\+[\d,.]+%?\s*[✯\uE01A]?\s*Magic Find\))?""")
    private val book = Regex("""Enchanted Book \((Flash|Charm) (I|1)\)""", RegexOption.IGNORE_CASE)
    private val essence = Regex("""(.+) Essence""")
    private val shard = Regex("""(.+) Shard""")
    private val catchDrop = Regex("""You caught (?:an? )?(.+)!""")
    private val quantitySuffix = Regex("""(.+?)\s+x([\d,]+)""")
    private val quantityPrefix = Regex("""([\d,]+)x\s+(.+)""")
    private val coins = Regex("""([\d,]+) Coins""")
    private val rareItemIds = mapOf(
        "Radioactive Vial" to "RADIOACTIVE_VIAL", "Tiki Mask" to "TIKI_MASK", "Thunder Shard" to "THUNDER_SHARDS",
        "Thunder Shards" to "THUNDER_SHARDS", "Magma Lord Fragment" to "MAGMA_LORD_FRAGMENT",
        "Emperor's Skull" to "DIVER_FRAGMENT", "Yeti Rod" to "YETI_ROD", "Phantom Rod" to "PHANTOM_ROD",
        "Fish Affinity Talisman" to "FISH_AFFINITY_TALISMAN", "Water Hydra Head" to "WATER_HYDRA_HEAD",
        "Great White Shark Tooth" to "GREAT_WHITE_SHARK_TOOTH", "Deep Sea Orb" to "DEEP_SEA_ORB",
        "Titanoboa Shed" to "TITANOBOA_SHED", "Werewolf Skin" to "WEREWOLF_SKIN", "Ectoplasm" to "ECTOPLASM",
        "Pitchin' Koi" to "PITCHIN_KOI", "Puddle Jumper Hook" to "PUDDLE_JUMPER_HOOK",
    )
    private val treasureItemIds = mapOf(
        "Raw Cod" to "RAW_FISH", "Raw Salmon" to "RAW_FISH:1", "Tropical Fish" to "RAW_FISH:2",
        "Pufferfish" to "RAW_FISH:3", "Enchanted Raw Cod" to "ENCHANTED_RAW_FISH",
        "Enchanted Tropical Fish" to "ENCHANTED_CLOWNFISH", "Clay" to "CLAY_BALL",
        "Rusty Coin" to "RUSTY_COIN", "Lily Pad" to "WATER_LILY", "Ink Sac" to "INK_SACK",
        "Prismarine Shard" to "PRISMARINE_SHARD", "Enchanted Nether Quartz" to "ENCHANTED_QUARTZ",
        "Grand Experience Bottle" to "GRAND_EXP_BOTTLE", "Nether Star" to "CORRUPTED_NETHER_STAR",
        "Silver Lotus" to "LOTUS_SILVER", "Silver Magmafish" to "MAGMA_FISH_SILVER", "Sulphur" to "SULPHUR_ORE",
    )
    private val musicDiscIds = mapOf(
        "13" to "GOLD_RECORD", "Cat" to "GREEN_RECORD", "Blocks" to "RECORD_3", "Chirp" to "RECORD_4",
        "Far" to "RECORD_5", "Mall" to "RECORD_6", "Mellohi" to "RECORD_7", "Stal" to "RECORD_8",
        "Strad" to "RECORD_9", "Ward" to "RECORD_10", "11" to "RECORD_11", "Wait" to "RECORD_12",
    )
    private val musicDiscs = musicDiscIds.values.toSet()
    private val fishingPet = """(?:(COMMON|UNCOMMON|RARE|EPIC|LEGENDARY) )?(Baby Yeti|Squid|Flying Fish|Megalodon)"""
    private val petDrop = Regex("""PET DROP! $fishingPet(?: \(\+[\d,.]+[^)]*\))?""")
    private val petCatch = Regex("""\[Lvl 1] $fishingPet""")

    private val petSources = mapOf(
        "Baby Yeti" to setOf("Yeti"),
        "Flying Fish" to setOf("The Loch Emperor"),
        "Megalodon" to setOf("Tiger Shark", "Great White Shark"),
        "Squid" to setOf("Squid", "Night Squid"),
    )

    private val dropSources = buildMap {
        put("RADIOACTIVE_VIAL", setOf("Lord Jawbus"))
        put("MAGMA_LORD_FRAGMENT", setOf("Lord Jawbus"))
        put("ENCHANTMENT_ULTIMATE_FLASH_1", setOf("Thunder"))
        put("THUNDER_SHARDS", setOf("Thunder"))
        put("TIKI_MASK", setOf("Wiki Tiki"))
        put("DIVER_FRAGMENT", setOf("The Loch Emperor"))
        put("YETI_ROD", setOf("Yeti"))
        put("PHANTOM_ROD", setOf("Phantom Fisher"))
        put("FISH_AFFINITY_TALISMAN", setOf("Water Hydra"))
        put("WATER_HYDRA_HEAD", setOf("Water Hydra"))
        put("GREAT_WHITE_SHARK_TOOTH", setOf("Great White Shark"))
        put("DEEP_SEA_ORB", setOf("Werewolf", "Phantom Fisher", "Grim Reaper"))
        put("TITANOBOA_SHED", setOf("Titanoboa"))
        put("WEREWOLF_SKIN", setOf("Werewolf"))
        put("ECTOPLASM", setOf("Scarecrow", "Nightmare", "Werewolf", "Phantom Fisher", "Grim Reaper"))
        put("PITCHIN_KOI", setOf("Lava Leech"))
        put("PUDDLE_JUMPER_HOOK", setOf("Puddle Jumper"))
        put("ENCHANTMENT_CHARM_1", setOf("Pyroclastic Worm"))
    }

    data class Drop(val id: String?, val count: Int = 1)

    fun doubleHook(raw: String): Boolean = when (val text = cleanFishingText(raw)) {
        "It's a Double Hook!", "It's a Double Hook! Woot woot!" -> true
        else -> text.startsWith(DOUBLE_HOOK_PREFIX) && caughtCreature(text) != null
    }

    fun isRareCreature(creature: String): Boolean = creature in rareCreatures

    fun isRare(creature: String): Boolean = isRareCreature(creature)

    fun canBeDoubleHooked(creature: String): Boolean = creature !in singleHookCreatures

    fun shortCatch(creature: String, quantity: Int): String =
        if (quantity > 1) "double hook: $creature x$quantity" else "caught $creature"

    fun isVanquisher(raw: String): Boolean = cleanFishingText(raw) == "A Vanquisher is spawning nearby!"

    fun caughtCreature(raw: String): String? {
        val text = cleanFishingText(raw)
        return catchMessages[text] ?: commonCatch.matchEntire(text.removePrefix(DOUBLE_HOOK_PREFIX))
            ?.groupValues?.get(1)?.let { creatureNames[it.lowercase()] }
    }

    fun isTreasureCatch(raw: String): Boolean = FishingTrackerParsers.treasureTier(raw) != null

    fun petName(raw: String): String? {
        val text = cleanFishingText(raw)
        val match = petDrop.matchEntire(text) ?: treasureDrop(text)?.let(petCatch::matchEntire)
        return match?.groupValues?.get(2)
    }

    data class Nameplate(val creature: String, val health: Double?, val maxHealth: Double?)

    fun nameplate(raw: String): Nameplate? {
        val match = nameplate.matchEntire(cleanFishingText(raw)) ?: return null
        val name = match.groupValues[1].trim().removePrefix(CORRUPTED_PREFIX).lowercase()
        val creature = creatureNames[name] ?: return null
        return Nameplate(creature, SkyBlockNumbers.parseCompactNumber(match.groupValues[2]),
            SkyBlockNumbers.parseCompactNumber(match.groupValues[3]))
    }

    fun creatureName(raw: String, requireHealth: Boolean): String? {
        val plate = nameplate(raw) ?: return null
        if (plate.health == 0.0 || requireHealth && plate.health == null) return null
        return plate.creature
    }

    fun attributedDrop(raw: String, petRarity: String? = null, hasCatch: (Set<String>) -> Boolean): Drop? {
        val drop = drop(raw, petRarity) ?: return null
        if (isTreasureCatch(raw)) return drop
        val pet = petName(raw)
        val sources = if (pet != null) petSources[pet] else dropSources[drop.id]
        return drop.takeIf { sources != null && hasCatch(sources) }
    }

    fun drop(raw: String, petRarity: String? = null): Drop? {
        val text = cleanFishingText(raw)
        petDrop.matchEntire(text)?.let { return pet(it, petRarity) }
        rareDrop.matchEntire(text)?.let {
            val (name, count) = itemCount(it.groupValues[1])
            val id = rareItemIds[name] ?: book.matchEntire(name)?.let { match ->
                if (match.groupValues[1].equals("Flash", true)) "ENCHANTMENT_ULTIMATE_FLASH_1"
                else "ENCHANTMENT_CHARM_1"
            }
            return id?.let { Drop(it, count) }
        }
        val caught = treasureDrop(text) ?: return null
        coins.matchEntire(caught)?.groupValues?.get(1)?.let { return count(it)?.let { amount -> Drop("COINS", amount) } }
        petCatch.matchEntire(caught)?.let { return pet(it, petRarity) }
        val (name, amount) = itemCount(caught)
        val id = rareItemIds[name] ?: treasureItemIds[name]
            ?: name.takeIf { it.startsWith("Music Disc - ") }?.removePrefix("Music Disc - ")?.let(musicDiscIds::get)
            ?: essence.matchEntire(name)?.let { "ESSENCE_${SkyBlockNumbers.normalizeItemId(it.groupValues[1])}" }
            ?: shard.matchEntire(name)?.let { SkyBlockItemUtil.shardBazaarId(it.groupValues[1]) }
            ?: SkyBlockNumbers.normalizeItemId(name)
        return id.takeIf(String::isNotEmpty)?.let { Drop(it, amount) }
    }

    fun knownItemId(name: String): String? = rareItemIds[name] ?: treasureItemIds[name]

    fun npcSellPrice(id: String): Double? = when {
        id == "RUSTY_COIN" -> 1_000.0
        id in musicDiscs -> 20.0
        else -> null
    }

    private fun treasureDrop(text: String): String? =
        FishingTrackerParsers.treasureBody(text)?.let(catchDrop::matchEntire)?.groupValues?.get(1)

    private fun pet(match: MatchResult, fallbackRarity: String?): Drop {
        val rarity = match.groupValues[1].ifBlank { fallbackRarity.orEmpty() }
        val type = SkyBlockNumbers.normalizeItemId(match.groupValues[2])
        return Drop(SkyBlockItemUtil.petMarketId(type, rarity))
    }

    private fun itemCount(item: String): Pair<String, Int> {
        quantitySuffix.matchEntire(item)?.let { return it.groupValues[1] to (count(it.groupValues[2]) ?: 1) }
        quantityPrefix.matchEntire(item)?.let { return it.groupValues[2] to (count(it.groupValues[1]) ?: 1) }
        return item to 1
    }

    private fun count(raw: String) = SkyBlockNumbers.parseGroupedInt(raw)?.takeIf { it > 0 }
}

internal fun cleanFishingText(raw: String): String = cleanText(raw).replace('’', '\'')
