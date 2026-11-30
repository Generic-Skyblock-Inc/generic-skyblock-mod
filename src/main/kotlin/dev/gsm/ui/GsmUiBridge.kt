package dev.gsm.ui

import dev.gsm.core.feature.Feature

object GsmUiBridge {
    var mainMenu: () -> Unit = {}
    var clickGui: () -> Unit = {}
    var hudEditor: () -> Unit = {}
    var aliasEditor: () -> Unit = {}
    var launcher: () -> Unit = {}
    var feature: (Feature) -> Unit = {}

    fun openMain() = mainMenu()
    fun openClickGui() = clickGui()
    fun openHud() = hudEditor()
    fun openAliases() = aliasEditor()
    fun openLauncher() = launcher()
    fun openFeature(target: Feature) = feature(target)
}
