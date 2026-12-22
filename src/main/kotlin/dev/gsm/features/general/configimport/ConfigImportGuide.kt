package dev.gsm.features.general.configimport

internal data class GuideFile(
    val name: String,
    val folder: String,
    val carries: String,
    val needed: Boolean = false,
)

internal data class ModGuide(
    val files: List<GuideFile>,
    val folderPath: String? = null,
    val folderCarries: String? = null,
    val note: String? = null,
) {
    fun expectedLocation(): String {
        if (folderPath != null) return folderPath
        val primary = files.firstOrNull { it.needed } ?: files.first()
        val base = "${primary.folder}/${primary.name}"
        return if (files.size <= 1) base else "$base (+${files.size - 1} more)"
    }

    fun allLocations(): List<String> {
        if (folderPath != null) return listOf(folderPath)
        return files.map { "${it.folder}/${it.name}" }
    }

    fun carriesSummary(): String {
        if (folderCarries != null) return folderCarries
        return files.joinToString(", ") { it.carries }
    }
}

internal object ConfigImportGuide {
    val guides: Map<SourceId, ModGuide> = mapOf(
        SourceId.SKYHANNI to ModGuide(
            files = listOf(
                GuideFile("config.json", "config/skyhanni", "settings and hud positions", needed = true),
                GuideFile("legacy-custom-scoreboard.json", "config/skyhanni", "custom scoreboard"),
            ),
            note = "other files in config/skyhanni are trackers and caches",
        ),
        SourceId.SKYBLOCKER to ModGuide(
            files = listOf(
                GuideFile("skyblocker.json", "config", "settings", needed = true),
                GuideFile("hud_widgets.json", "config/skyblocker", "hud positions"),
                GuideFile("shortcuts.json", "config/skyblocker", "shortcuts and hotkeys"),
                GuideFile("waypoints.json", "config/skyblocker", "waypoints"),
                GuideFile("chat_rules.json", "config/skyblocker", "chat rules"),
                GuideFile("status_bars.json", "config/skyblocker", "status bars"),
            ),
            note = "only the first three chat rules of each kind carry over",
        ),
        SourceId.ODIN to ModGuide(
            files = listOf(GuideFile("odin-config.json", "config/odin", "settings, hud positions and command keybinds", needed = true)),
        ),
        SourceId.NOAMM to ModGuide(
            files = listOf(
                GuideFile("config.json", "config/NoammAddons", "settings and hud positions", needed = true),
                GuideFile("commandShortcuts.json", "config/NoammAddons", "command shortcuts"),
            ),
        ),
        SourceId.NOFRILLS to ModGuide(
            files = listOf(
                GuideFile("Configuration.json", "config/NoFrills", "settings, hud positions, shortcuts, hotkeys and inventory buttons", needed = true),
            ),
        ),
        SourceId.FIRMAMENT to ModGuide(
            files = emptyList(),
            folderPath = "config/firmament",
            folderCarries = "settings, hud positions, macros and inventory buttons",
            note = "firmament keeps each feature in its own file, drop the whole folder",
        ),
        SourceId.SKYOCEAN to ModGuide(
            files = listOf(
                GuideFile("config.jsonc", "config/skyocean", "settings, overlay positions and inventory buttons", needed = true),
                GuideFile("hotkeys.json", "config/skyocean/data", "hotkeys"),
            ),
            note = "hotkeys.json only exists if you made hotkeys in skyocean",
        ),
        SourceId.FEESH to ModGuide(
            files = listOf(
                GuideFile("config.jsonc", "config/feesh", "settings", needed = true),
                GuideFile("overlayCoordsData.json", "config/feesh", "hud positions"),
                GuideFile("data.json", "config/feesh", "how each tracker is shown"),
            ),
        ),
        SourceId.SBA to ModGuide(
            files = listOf(GuideFile("configurations.json", "config/skyblockaddons", "settings, colors and hud positions", needed = true)),
        ),
        SourceId.SBO to ModGuide(
            files = listOf(
                GuideFile("config.jsonc", "config/sbo", "settings", needed = true),
                GuideFile("overlayData.json", "config/sbo", "hud positions"),
            ),
        ),
        SourceId.BLACKADDONS to ModGuide(
            files = listOf(
                GuideFile("blackaddons.json", "config/blackaddons", "settings and hud positions", needed = true),
                GuideFile("inventory_buttons.json", "config/blackaddons", "inventory buttons"),
                GuideFile("default.json", "config/blackaddons/actions", "shortcuts, hotkeys, waypoints and chat alerts"),
            ),
            note = "only the action profile in use carries over, without actions that run several steps",
        ),
    )

    fun guideFor(id: SourceId): ModGuide = guides.getValue(id)
}
