package dev.gsm.features.dungeons.run

import dev.gsm.util.stripFormatting

internal enum class DungeonChatSpam(val label: String) {
    PREPARE("prep and start"),
    AMBIENCE("ambience"),
    PICKUP("pickups"),
    REMINDER("key reminders"),
    BLESSING("blessings and buffs"),
    NOT_POSSIBLE("cant do that"),
    DAMAGE("damage taken"),
    ABILITY("abilities"),
    PUZZLE("puzzle chatter"),
    END("essence rewards");

    companion object {
        fun fromLabel(label: String): DungeonChatSpam? = entries.firstOrNull { it.label == label }
    }
}

internal object DungeonChatSpamRules {
    private const val ORUO = "[STATUE] Oruo the Omniscient: "
    private fun regexes(vararg patterns: String) = patterns.map(::Regex)

    private val exact: Map<String, DungeonChatSpam> = buildMap {
        listOf(
            "[NPC] Mort: Here, I found this map when I first entered the dungeon.",
            "[NPC] Mort: You should find it useful if you get lost.",
            "[NPC] Mort: Good luck.",
            "[NPC] Mort: I wish you the best of luck.",
            "[NPC] Mort: Talk to me to change your class and ready up.",
            "You are not allowed to use Potion Effects while in Dungeon, therefore all active effects have been paused and stored. They will be restored when you leave Dungeon!",
            "You can no longer consume or splash any potions during the remainder of this Dungeon run!",
        ).forEach { put(it, DungeonChatSpam.PREPARE) }
        put("A shiver runs down your spine...", DungeonChatSpam.AMBIENCE)
        put("You found a Wither Essence! Everyone gains an extra essence!", DungeonChatSpam.PICKUP)
        listOf(
            "RIGHT CLICK on a WITHER door to open it. This key can only be used to open 1 door!",
            "RIGHT CLICK on the BLOOD DOOR to open it. This key can only be used to open 1 door!",
        ).forEach { put(it, DungeonChatSpam.REMINDER) }
        put("BUFF! You have gained Healing V!", DungeonChatSpam.BLESSING)
        listOf(
            "You cannot hit the silverfish while it's moving!",
            "You cannot move the silverfish in that direction!",
            "There are blocks in the way!",
            "This chest has already been searched!",
            "This lever has already been used.",
            "You cannot do that in this room!",
            "You do not have the key for this door!",
            "You have already opened a Dungeon chest for this run!",
            "You cannot use abilities in this room!",
            "A mystical force in this room prevents you from using that ability!",
        ).forEach { put(it, DungeonChatSpam.NOT_POSSIBLE) }
        put("Mute silenced you!", DungeonChatSpam.DAMAGE)
        listOf(
            "Guided Sheep is now available!",
            "Creeper Veil Activated!",
            "Creeper Veil De-activated!",
            "Creeper Veil De-activated! (Expired)",
        ).forEach { put(it, DungeonChatSpam.ABILITY) }
        listOf(
            "Though I sit stationary in this prison that is The Catacombs, my knowledge knows no bounds.",
            "Prove your knowledge by answering 3 questions and I shall reward you in ways that transcend time!",
            "Answer incorrectly, and your moment of ineptitude will live on for generations.",
            "2 questions left... Then you will have proven your worth to me!",
            "One more question!",
            "I bestow upon you all the power of a hundred years!",
            "You've already proven enough to me! No need to press more of my buttons!",
            "I've had enough of you and your party fiddling with my buttons. Scram!",
            "Enough! My buttons are not to be pressed with such lack of grace!",
        ).forEach { put("$ORUO$it", DungeonChatSpam.PUZZLE) }
    }

    private val patterns: Map<DungeonChatSpam, List<Regex>> = mapOf(
        DungeonChatSpam.PREPARE to regexes(
            """.+ has started the dungeon countdown\. The dungeon will begin in 1 minute\.""",
            """.+ is now ready!""",
            """(?:Dungeon starts|Starting) in \d+ seconds?\.""",
            """\[(?:Archer|Berserk|Mage|Healer|Tank)] .+ -> .+""",
        ),
        DungeonChatSpam.PICKUP to regexes(
            """.+ has obtained (?:Superboom TNT(?: x\d+)?|Revive Stone|Premium Flesh|Beating Heart)!""",
            """ESSENCE! \w+ found (?:x\d+|some) \w+ Essence!""",
            """.+ found a Wither Essence! Everyone gains an extra essence!""",
            """.+ the Fairy: (?:You killed me!.+|Have a great life!)""",
            """.+ picked up your .+ Orb!""",
            """.+ You picked up a .+ Orb from .+ healing you for .+""",
            """RARE DROP! (?:Hunk of Blue Ice|Beating Heart).*""",
        ),
        DungeonChatSpam.BLESSING to regexes(
            """DUNGEON BUFF! .*Blessing of .+""",
            """A Blessing of .+ was picked up!""",
            """.+ has obtained Blessing of .+!""",
            """(?:Grant(?:s|ed)|Also granted) you .+""",
        ),
        DungeonChatSpam.DAMAGE to regexes(
            """.+ struck you for [\d,.]+(?: true)? damage[.!]""",
            """.+ hit you for [\d,.]+(?: true)? damage[.!]""",
            """.+ exploded, hitting you for [\d,.]+ damage\.""",
            """.+ hit you with .+ for [\d,.]+ damage!""",
            """.+ used .+ on you!""",
            """The Mage's Magma burnt you for [\d,.]+ true damage\.""",
        ),
        DungeonChatSpam.ABILITY to regexes(
            """Your .+ hit [\d,]+ enem(?:y|ies) for [\d,.]+ damage\.""",
            """BUFF! You were splashed by .+ with Healing VIII!""",
            """You were healed for .+ health by .+!""",
            """You gained .+ HP worth of absorption for 3s from .+!""",
            """This ability is on cooldown for \d+s\.""",
            """.+ healed you for .+ health!""",
            """Your bone plating reduced the damage you took by .+!""",
            """.+ formed a tether with you!""",
            """You formed a tether with \w+!""",
            """Your tether with .+ healed you for .+ health\.""",
            """Your Spirit Pet (?:healed|hit) .+""",
            """You need at least \d+ mana to activate this!""",
            """.+ granted you .+ strength for 20 seconds!""",
            """Your fairy healed .+ for .+ health!""",
            """.+ fairy healed you for .+ health!""",
            """.+ is ready to use! Press DROP to activate it!""",
        ),
        DungeonChatSpam.PUZZLE to regexes(
            """PUZZLE SOLVED! .+ (?:wasn't fooled by .+|tied Tic Tac Toe)! Good job!""",
            """\[STATUE] Oruo the Omniscient: .+ thinks the answer is .+! Lock in your party's answer in my Chamber!""",
        ),
        DungeonChatSpam.END to regexes(
            """.+ unlocked .+ Essence x\d+!""",
            """.+ Essence x\d+""",
        ),
    )

    fun classify(raw: String): DungeonChatSpam? {
        val line = stripFormatting(raw).trim()
        if (line.isEmpty()) return null
        exact[line]?.let { return it }
        return patterns.entries.firstOrNull { (_, regexes) -> regexes.any { it.matches(line) } }?.key
    }
}

internal enum class DungeonClutter(val label: String) {
    REVIVE_STONE("revive stones"),
    BLESSING("blessings"),
    HEALER_ORB("healer orbs"),
    SUPERBOOM("superboom tnt"),
    PREMIUM_FLESH("premium flesh"),
    JOURNAL("journal entries"),
}

internal object DungeonClutterRules {
    private val orbLabels = listOf("DAMAGE ", "ABILITY DAMAGE ", "DEFENSE ")

    fun forItem(itemName: String): DungeonClutter? = when (stripFormatting(itemName).trim()) {
        "Revive Stone" -> DungeonClutter.REVIVE_STONE
        "Journal Entry" -> DungeonClutter.JOURNAL
        "Premium Flesh" -> DungeonClutter.PREMIUM_FLESH
        else -> null
    }

    fun forArmorStand(customName: String?, helmetName: String?): DungeonClutter? {
        val name = customName?.let(::stripFormatting)?.trim().orEmpty()
        val helmet = helmetName?.let(::stripFormatting)?.trim().orEmpty()
        return when {
            name.startsWith("Blessing of ") -> DungeonClutter.BLESSING
            name == "Revive Stone" || helmet == "Revive Stone" -> DungeonClutter.REVIVE_STONE
            name == "Premium Flesh" || helmet == "Premium Flesh" -> DungeonClutter.PREMIUM_FLESH
            name.startsWith("Superboom TNT") || helmet == "Superboom TNT" -> DungeonClutter.SUPERBOOM
            orbLabels.any(name::startsWith) -> DungeonClutter.HEALER_ORB
            else -> null
        }
    }

    private val preservedMobKeywords = listOf(
        "✯", "Blaze", "Lost Adventurer", "Angry Archaeologist", "Shadow Assassin",
        "King Midas", "Frozen Adventurer", "Fels", "Wither Key", "Blood Key",
        "The Watcher", "Mimic", "Livid", "Bonzo", "Scarf", "Professor", "Thorn",
        "Sadan", "Maxor", "Storm", "Goldor", "Necron", "Wither King", "Giant",
        "Spirit Bear", "Guardian",
    )

    fun isHideableNonStarNametag(customName: String?): Boolean {
        val clean = customName?.let(::stripFormatting)?.trim().orEmpty()
        if (clean.isEmpty() || '❤' !in clean) return false
        return preservedMobKeywords.none { clean.contains(it, ignoreCase = true) }
    }
}

internal class CleanEndState {
    var bossDefeated = false
        private set

    fun observe(raw: String) {
        if (bossDefeated) return
        bossDefeated = defeated.matches(stripFormatting(raw).trim())
    }

    fun clear() {
        bossDefeated = false
    }

    private companion object {
        val defeated = Regex("""☠ Defeated .+ in [\dhms ]+(?:\s*\(NEW RECORD!\))?""")
    }
}
