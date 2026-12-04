package dev.gsm.features

import dev.gsm.core.config.ConfigMoves
import dev.gsm.features.crimson.crimsonMoves
import dev.gsm.features.dungeons.dungeonPuzzleMoves
import dev.gsm.features.dungeons.dungeonRunMoves
import dev.gsm.features.events.eventMoves
import dev.gsm.features.farming.farmingMoves
import dev.gsm.features.fishing.fishingMoves
import dev.gsm.features.foraging.foragingMoves
import dev.gsm.features.general.chatMoves
import dev.gsm.features.general.generalMoves
import dev.gsm.features.mining.miningMoves
import dev.gsm.features.rift.riftMoves
import dev.gsm.features.slayers.slayerMoves

internal val featureMoves = ConfigMoves.build {
    dungeonRunMoves()
    dungeonPuzzleMoves()
    slayerMoves()
    riftMoves()
    fishingMoves()
    crimsonMoves()
    farmingMoves()
    miningMoves()
    foragingMoves()
    generalMoves()
    chatMoves()
    eventMoves()
}
