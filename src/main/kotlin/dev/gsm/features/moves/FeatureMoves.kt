package dev.gsm.features.moves

import dev.gsm.core.config.ConfigMoves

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
    clientTweaksMoves()
}
