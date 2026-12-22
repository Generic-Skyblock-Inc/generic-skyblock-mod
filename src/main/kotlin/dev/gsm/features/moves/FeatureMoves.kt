package dev.gsm.features.moves

import dev.gsm.core.config.ConfigMoves

internal val featureMoves = ConfigMoves.build {
    stage {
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
    stage {
        dungeonRunMovesFrom0119()
        dungeonPuzzleMovesFrom0119()
        slayerMovesFrom0119()
        fishingMovesFrom0119()
        farmingMovesFrom0119()
        foragingMovesFrom0119()
        generalMovesFrom0119()
        chatMovesFrom0119()
        eventMovesFrom0119()
        clientTweaksMovesFrom0119()
    }
    stage {
        generalMovesFrom0127()
    }
    defaultChanges()
}
