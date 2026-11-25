package dev.gsm.core.feature

import dev.gsm.core.config.ActionSetting
import dev.gsm.core.config.ChoiceSetting
import dev.gsm.core.config.HudBounds
import dev.gsm.core.config.HudElementSetting
import dev.gsm.core.config.KeybindSetting
import dev.gsm.core.config.Setting
import dev.gsm.core.config.SettingEntry
import dev.gsm.core.config.SettingKind
import dev.gsm.core.config.SliderSetting
import dev.gsm.core.event.EventBus
import dev.gsm.core.event.GsmEvent
import dev.gsm.core.skyblock.SkyBlockIsland
import kotlinx.serialization.builtins.SetSerializer
import kotlinx.serialization.builtins.serializer

enum class Category(val uiName: String) {
    GENERAL("General"),
    DUNGEONS("Dungeons"),
    FISHING("Fishing"),
    MINING("Mining"),
    FARMING("Farming"),
    SLAYERS("Slayers"),
    ECONOMY("Economy"),
    RENDER("Render"),
    CHAT("Chat"),
    CRIMSON("Crimson"),
    EVENTS("Events"),
}

abstract class Feature(
    val id: String,
    val name: String,
    val description: String,
    val category: Category,
    islands: Set<SkyBlockIsland> = emptySet(),
    val defaultEnabled: Boolean = false,
    val toggleable: Boolean = true,
) {
    init {
        require(id.matches(Regex("[a-z][a-z0-9_-]*"))) { "Invalid feature id: $id" }
        require(name.isNotBlank())
    }

    val islands = islands.toSet()
    private val entries = linkedMapOf<String, SettingEntry>()
    val settings: Collection<SettingEntry> = java.util.Collections.unmodifiableCollection(entries.values)
    private var settingGroup: String? = null
    private var started = false

    var enabled: Boolean = defaultEnabled
        set(value) {
            if (!toggleable || field == value) return
            field = value
            if (started) {
                if (value) onEnable() else onDisable()
            }
        }

    protected open fun onEnable() {}
    protected open fun onDisable() {}

    internal fun start() {
        if (started) return
        started = true
        if (enabled) onEnable()
    }

    protected inline fun <reified T : GsmEvent> listen(
        bus: EventBus, priority: Int = 0, noinline handler: (T) -> Unit,
    ): AutoCloseable = bus.subscribe(priority, islands, { enabled }, handler)

    protected fun toggle(id: String, name: String, default: Boolean = false) =
        add(Setting(id, name, settingGroup, SettingKind.TOGGLE, default, Boolean.serializer()))

    protected fun slider(id: String, name: String, default: Double, range: ClosedFloatingPointRange<Double>) =
        add(SliderSetting(id, name, settingGroup, default, range, Double.serializer()))

    protected fun dropdown(id: String, name: String, options: List<String>, default: String): ChoiceSetting<String> {
        val choices = options.distinct()
        require(default in choices)
        return add(ChoiceSetting(id, name, settingGroup, SettingKind.DROPDOWN, default, String.serializer(), choices) {
            require(it in choices)
            it
        })
    }

    protected fun color(id: String, name: String, default: Int) =
        add(Setting(id, name, settingGroup, SettingKind.COLOR, default, Int.serializer()))

    protected fun keybind(id: String, name: String, default: String = "") =
        add(KeybindSetting(id, name, settingGroup, default))

    protected fun text(id: String, name: String, default: String = "") =
        add(Setting(id, name, settingGroup, SettingKind.TEXT, default, String.serializer()))

    protected fun multiSelect(
        id: String, name: String, options: List<String>, default: Set<String> = emptySet(),
    ): ChoiceSetting<Set<String>> {
        val choices = options.distinct()
        val allowed = choices.toSet()
        require(allowed.containsAll(default))
        return add(ChoiceSetting(id, name, settingGroup, SettingKind.MULTI_SELECT, default,
            SetSerializer(String.serializer()), choices) { selected -> selected.intersect(allowed) })
    }

    protected fun hud(id: String, name: String, default: HudBounds = HudBounds(), previewLines: List<String> = emptyList()) =
        add(HudElementSetting(id, name, settingGroup, default, previewLines))

    protected fun action(id: String, name: String, callback: () -> Unit) =
        add(ActionSetting(id, name, settingGroup, callback))

    protected fun <T : SettingEntry> T.describedAs(text: String): T = apply { description = text }

    protected fun <T> group(name: String, configure: () -> T): T {
        require(name.isNotBlank())
        val parent = settingGroup
        settingGroup = if (parent == null) name else "$parent / $name"
        try {
            return configure()
        } finally {
            settingGroup = parent
        }
    }

    private fun <T : SettingEntry> add(setting: T): T {
        check(entries.putIfAbsent(setting.id, setting) == null) { "Duplicate setting $id.${setting.id}" }
        return setting
    }
}
