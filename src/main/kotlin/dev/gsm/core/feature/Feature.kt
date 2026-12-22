package dev.gsm.core.feature

import dev.gsm.core.config.ActionSetting
import dev.gsm.core.config.ChoiceSetting
import dev.gsm.core.config.ColorSetting
import dev.gsm.core.config.ConfigRevision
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
import java.util.Collections

enum class Category(val uiName: String, val searchAlias: String? = null) {
    GENERAL("General"),
    HUD("HUD"),
    INVENTORY("Inventory"),
    CHAT("Chat"),
    RENDER("Render"),
    ECONOMY("Economy"),
    DUNGEONS("Dungeons"),
    COMBAT("Combat", searchAlias = "slayers"),
    MINING("Mining"),
    FARMING("Farming"),
    FISHING("Fishing"),
    FORAGING("Foraging", searchAlias = "hunting"),
    CRIMSON("Crimson"),
    RIFT("Rift"),
    EVENTS("Events"),
    SETTINGS("Settings"),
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
    val settings: Collection<SettingEntry> = Collections.unmodifiableCollection(entries.values)
    private var settingGroup: String? = null
    private var started = false
    internal val configRevision = ConfigRevision()

    @Volatile
    @set:Synchronized
    var enabled: Boolean = defaultEnabled
        set(value) {
            if (!toggleable || field == value) return
            field = value
            configRevision.bump()
            if (started) {
                if (value) onEnable() else onDisable()
            }
        }

    protected open fun onEnable() {}
    protected open fun onDisable() {}

    @Synchronized
    internal fun start() {
        if (started) return
        started = true
        if (enabled) onEnable()
    }

    @Synchronized
    internal fun stop() {
        if (!started) return
        started = false
        if (enabled) onDisable()
    }

    protected inline fun <reified T : GsmEvent> listen(
        bus: EventBus, priority: Int = 0, noinline handler: (T) -> Unit,
    ): AutoCloseable = bus.subscribe(priority, islands, { enabled }, handler)

    protected fun toggle(id: String, name: String, default: Boolean = false, visibleWhen: () -> Boolean = { true }) =
        add(Setting(id, name, settingGroup, SettingKind.TOGGLE, default, Boolean.serializer(), visibleWhen = visibleWhen))

    protected fun slider(
        id: String, name: String, default: Double, range: ClosedFloatingPointRange<Double>, visibleWhen: () -> Boolean = { true },
    ) = add(SliderSetting(id, name, settingGroup, default, range, Double.serializer(), visibleWhen))

    protected fun stepper(
        id: String, name: String, default: Double, range: ClosedFloatingPointRange<Double>, step: Double,
        visibleWhen: () -> Boolean = { true }, format: ((Double) -> String)? = null,
    ) = add(SliderSetting(id, name, settingGroup, default, range, Double.serializer(), visibleWhen, step, format))

    protected fun dropdown(
        id: String, name: String, options: List<String>, default: String, visibleWhen: () -> Boolean = { true },
    ): ChoiceSetting<String> {
        val choices = options.distinct()
        require(default in choices)
        return add(ChoiceSetting(id, name, settingGroup, SettingKind.DROPDOWN, default, String.serializer(), choices, visibleWhen) {
            require(it in choices)
            it
        })
    }

    protected fun color(
        id: String, name: String, default: Int, visibleWhen: () -> Boolean = { true }, alpha: Boolean = default ushr 24 != 0,
    ) = add(ColorSetting(id, name, settingGroup, default, Int.serializer(), alpha, visibleWhen))

    protected fun keybind(id: String, name: String, default: String = "", visibleWhen: () -> Boolean = { true }) =
        add(KeybindSetting(id, name, settingGroup, default, visibleWhen))

    protected fun text(id: String, name: String, default: String = "", visibleWhen: () -> Boolean = { true }) =
        add(Setting(id, name, settingGroup, SettingKind.TEXT, default, String.serializer(), visibleWhen = visibleWhen))

    protected fun hiddenText(id: String, name: String, normalize: (String) -> String) =
        add(Setting(id, name, settingGroup, SettingKind.TEXT, "", String.serializer(), normalize, visibleWhen = { false }))

    protected fun multiSelect(
        id: String, name: String, options: List<String>, default: Set<String> = emptySet(),
        visibleWhen: () -> Boolean = { true },
    ): ChoiceSetting<Set<String>> {
        val choices = options.distinct()
        val allowed = choices.toSet()
        require(allowed.containsAll(default))
        return add(ChoiceSetting(id, name, settingGroup, SettingKind.MULTI_SELECT, default,
            SetSerializer(String.serializer()), choices, visibleWhen) { selected -> Collections.unmodifiableSet(selected.intersect(allowed)) })
    }

    protected fun hud(
        id: String, name: String, default: HudBounds = HudBounds(), previewLines: List<String> = emptyList(),
        visibleWhen: () -> Boolean = { true },
    ) = add(HudElementSetting(id, name, settingGroup, default, previewLines, visibleWhen))

    protected fun hud(
        id: String, name: String, default: HudBounds = HudBounds(), previewLines: List<String> = emptyList(),
        toggle: Setting<Boolean>,
        visibleWhen: () -> Boolean = { true },
    ) = add(HudElementSetting(id, name, settingGroup, default, previewLines, { toggle.value && visibleWhen() }) { toggle.value = it })

    protected fun hud(
        id: String, name: String, default: HudBounds = HudBounds(), previewLines: List<String> = emptyList(),
        option: Pair<ChoiceSetting<Set<String>>, String>,
        visibleWhen: () -> Boolean = { true },
    ) = add(HudElementSetting(id, name, settingGroup, default, previewLines, { option.second in option.first.value && visibleWhen() }) { on ->
        val (choice, label) = option
        choice.value = if (on) choice.value + label else choice.value - label
    })

    protected fun hud(
        id: String, name: String, default: HudBounds = HudBounds(), previewLines: List<String> = emptyList(),
        onToggle: (Boolean) -> Unit,
        visibleWhen: () -> Boolean,
    ) = add(HudElementSetting(id, name, settingGroup, default, previewLines, visibleWhen, onToggle))

    protected fun action(id: String, name: String, callback: () -> Unit) =
        add(ActionSetting(id, name, settingGroup, callback))

    protected fun action(id: String, name: String, visibleWhen: () -> Boolean, callback: () -> Unit) =
        add(ActionSetting(id, name, settingGroup, callback, visibleWhen))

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
        if (setting is Setting<*>) setting.configRevision = configRevision
        return setting
    }
}
