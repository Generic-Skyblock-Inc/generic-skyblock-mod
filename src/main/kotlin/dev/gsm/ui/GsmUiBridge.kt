package dev.gsm.ui

object GsmUiBridge {
    var mainMenu: () -> Unit = {}
    var clickGui: () -> Unit = {}
    var hudEditor: () -> Unit = {}

    fun openMain() = mainMenu()
    fun openClickGui() = clickGui()
    fun openHud() = hudEditor()
}
