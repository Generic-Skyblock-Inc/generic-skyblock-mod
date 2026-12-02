package dev.gsm.ui

import dev.gsm.core.feature.Feature

object GsmUiBridge {
    var mainMenu: () -> Unit = {}
    var hudEditor: () -> Unit = {}
    var aliasEditor: () -> Unit = {}
    var hotkeyEditor: () -> Unit = {}
    var launcher: () -> Unit = {}
    var feature: (Feature, String) -> Unit = { _, _ -> }

    fun openMain() = mainMenu()
    fun openHud() = hudEditor()
    fun openAliases() = aliasEditor()
    fun openHotkeys() = hotkeyEditor()
    fun openLauncher() = launcher()
    fun openFeature(target: Feature, query: String = "") = feature(target, query)
}
