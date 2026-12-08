package dev.gsm.ui

import dev.gsm.core.feature.Feature

object GsmUiBridge {
    var mainMenu: () -> Unit = {}
    var hudEditor: () -> Unit = {}
    var aliasEditor: () -> Unit = {}
    var hotkeyEditor: () -> Unit = {}
    var chatTabsEditor: (String?) -> Unit = {}
    var configImport: () -> Unit = {}
    var waypointEditor: () -> Unit = {}
    var launcher: () -> Unit = {}
    var feature: (Feature, String) -> Unit = { _, _ -> }

    fun openMain() = mainMenu()
    fun openHud() = hudEditor()
    fun openAliases() = aliasEditor()
    fun openHotkeys() = hotkeyEditor()
    fun openChatTabs(tabId: String? = null) = chatTabsEditor(tabId)
    fun openConfigImport() = configImport()
    fun openWaypoints() = waypointEditor()
    fun openLauncher() = launcher()
    fun openFeature(target: Feature, query: String = "") = feature(target, query)
}
