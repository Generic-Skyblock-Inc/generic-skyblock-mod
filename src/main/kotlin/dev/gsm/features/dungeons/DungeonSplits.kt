package dev.gsm.features.dungeons

internal enum class DungeonSplit(val label: String) {
    BLOOD_OPEN("Blood open"), BLOOD_CLEARED("Blood cleared"), BOSS_ENTRY("Boss entry"),
    MAXOR("Maxor"), STORM("Storm"), GOLDOR("Goldor"), NECRON("Necron"),
}

internal class DungeonSplits {
    private val times = mutableMapOf<DungeonSplit, Int>()

    operator fun get(split: DungeonSplit): Int? = times[split]

    fun observe(floor: DungeonFloor, line: String, seconds: Int) {
        val message = DungeonBossParser.parse(line)
        if (message == DungeonBossMessage.RunStarting) {
            clear()
            return
        }
        val split = matchSplit(floor, line) ?: return
        times.putIfAbsent(split, seconds.coerceAtLeast(0))
    }

    fun clear() = times.clear()

    companion object {
        fun matchSplit(floor: DungeonFloor, line: String): DungeonSplit? {
            val message = DungeonBossParser.parse(line)
            return when {
                message == DungeonBossMessage.BloodReady -> DungeonSplit.BLOOD_CLEARED
                message is DungeonBossMessage.DoorOpened && message.key == DungeonKey.BLOOD || line in watcherGreetings -> DungeonSplit.BLOOD_OPEN
                line == bossEntry[floor.name.last()] -> DungeonSplit.BOSS_ENTRY
                floor == DungeonFloor.F7 || floor == DungeonFloor.M7 -> witherPhases[line]
                else -> null
            }
        }
        val watcherGreetings = setOf(
            "Congratulations, you made it through the Entrance.",
            "Ah, you've finally arrived.",
            "Ah, we meet again...",
            "So you made it this far... interesting.",
            "You've managed to scratch and claw your way here, eh?",
            "I'm starting to get tired of seeing you around here...",
            "Oh.. hello?",
            "Things feel a little more roomy now, eh?",
        ).mapTo(mutableSetOf()) { "[BOSS] The Watcher: $it" }
        val bossEntry = mapOf(
            '1' to "[BOSS] Bonzo: Gratz for making it this far, but I'm basically unbeatable.",
            '2' to "[BOSS] Scarf: This is where the journey ends for you, Adventurers.",
            '3' to "[BOSS] The Professor: I was burdened with terrible news recently...",
            '4' to "[BOSS] Thorn: Welcome Adventurers! I am Thorn, the Spirit! And host of the Vegan Trials!",
            '5' to "[BOSS] Livid: Welcome, you've arrived right on time. I am Livid, the Master of Shadows.",
            '6' to "[BOSS] Sadan: So you made it all the way here... Now you wish to defy me? Sadan?!",
            '7' to "[BOSS] Maxor: WELL! WELL! WELL! LOOK WHO'S HERE!",
        )
        val witherPhases = mapOf(
            "[BOSS] Storm: Pathetic Maxor, just like expected." to DungeonSplit.MAXOR,
            "[BOSS] Goldor: Who dares trespass into my domain?" to DungeonSplit.STORM,
            "[BOSS] Necron: You went further than any human before, congratulations." to DungeonSplit.GOLDOR,
            "[BOSS] Necron: All this, for nothing..." to DungeonSplit.NECRON,
        )
    }
}
