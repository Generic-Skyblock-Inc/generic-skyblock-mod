package dev.gsm.features.dungeons

import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.stripFormatting

internal enum class GoldorTaskKind(val label: String) {
    TERMINAL("Terminals"), DEVICE("Device"), LEVER("Levers"),
}

internal data class GoldorTask(val player: String, val kind: GoldorTaskKind, val completed: Int, val total: Int)

internal object GoldorTaskChat {
    const val STORM_DEFEATED = "[BOSS] Storm: I should have known that I stood no chance."
    private val task = Regex("""(\w{1,16}) (?:activated|completed) a (terminal|device|lever)! \((\d)/([78])\)""")

    fun parse(raw: String): GoldorTask? {
        val match = task.matchEntire(stripFormatting(raw).trim()) ?: return null
        val (player, type, count, size) = match.destructured
        val kind = when (type) {
            "terminal" -> GoldorTaskKind.TERMINAL
            "device" -> GoldorTaskKind.DEVICE
            else -> GoldorTaskKind.LEVER
        }
        val completed = count.toInt()
        val total = size.toInt()
        return GoldorTask(player, kind, completed, total).takeIf { completed in 1..total }
    }
}

internal class GoldorSectionProgress(val number: Int, val expected: Map<GoldorTaskKind, Int>) {
    var total = expected.values.sum()
        private set
    var completed = 0
        private set
    var gateOpen = false
        private set
    val hasGate: Boolean get() = number < SECTION_COUNT
    private val players = GoldorTaskKind.entries.associateWith { mutableListOf<String>() }

    fun done(kind: GoldorTaskKind): List<String> = players.getValue(kind)

    fun openGate() {
        gateOpen = true
    }

    fun record(task: GoldorTask) {
        completed = task.completed
        total = task.total
        players.getValue(task.kind) += task.player
    }

    companion object {
        const val SECTION_COUNT = 4
    }
}

internal class GoldorTaskTracker {
    var active = false
        private set
    val current: GoldorSectionProgress? get() = if (active) sections.getOrNull(index) else null

    private var finished = false
    private var sections = newSections()
    private var index = 0
    private var lastTask: GoldorTask? = null

    fun start() {
        if (active || finished) return
        sections = newSections()
        index = 0
        active = true
    }

    fun observe(task: GoldorTask) {
        observeCompletion(task)
    }

    fun observeCompletion(task: GoldorTask): Int? {
        if (!active || task == lastTask || task.completed !in 1..task.total) return null
        var section = sections[index]
        if (task.total != section.total || task.completed < section.completed) {
            val next = sections.getOrNull(index + 1) ?: return null
            if (task.total != next.total || task.completed >= section.completed) return null
            if (section.total == next.total && (!section.gateOpen || task.completed != 1)) return null
            section = sections[++index]
        }
        if (task.completed <= section.completed) return null
        lastTask = task
        section.record(task)
        if (section.completed == section.total && index < sections.lastIndex) index++
        return section.number
    }

    fun gateDestroyed() {
        if (!active) return
        sections.take(index + 1).firstOrNull { it.hasGate && !it.gateOpen }?.openGate()
    }

    fun coreOpened() {
        if (!active) return
        active = false
        finished = true
    }

    fun clear() {
        active = false
        finished = false
        sections = newSections()
        index = 0
        lastTask = null
    }

    private companion object {
        val terminalsPerSection = listOf(4, 5, 4, 4)

        fun newSections(): List<GoldorSectionProgress> = terminalsPerSection.mapIndexed { index, terminals ->
            GoldorSectionProgress(
                index + 1,
                mapOf(GoldorTaskKind.TERMINAL to terminals, GoldorTaskKind.DEVICE to 1, GoldorTaskKind.LEVER to 2),
            )
        }
    }
}

internal object TerminalProgressFormat {
    fun lines(section: GoldorSectionProgress): List<HudLine> = buildList {
        add(sectionLine(section.number, section.completed, section.total))
        for (kind in GoldorTaskKind.entries) {
            val players = section.done(kind)
            val expected = section.expected.getValue(kind)
            add(taskLine(kind, minOf(players.size, expected), expected, players))
        }
        if (section.hasGate) add(gateLine(section.gateOpen))
    }

    fun sectionLine(number: Int, completed: Int, total: Int): HudLine = HudLine(listOf(
        HudSpan("Section ", HudText.LABEL),
        HudSpan("$number/${GoldorSectionProgress.SECTION_COUNT}", HudText.AQUA),
        HudSpan(", ", HudText.LABEL),
        HudSpan("$completed/$total", HudText.progressColor(completed, total)),
    ))

    fun taskLine(kind: GoldorTaskKind, done: Int, expected: Int, players: List<String>): HudLine = HudLine(buildList {
        add(HudSpan("${kind.label} ", HudText.LABEL))
        add(HudSpan("$done/$expected", HudText.progressColor(done, expected)))
        if (players.isNotEmpty()) {
            add(HudSpan(": ", HudText.LABEL))
            players.forEachIndexed { index, player ->
                if (index > 0) add(HudSpan(", ", HudText.LABEL))
                add(HudSpan(player, DungeonState.classColor(player, HudText.MUTED)))
            }
        }
    })

    fun gateLine(open: Boolean): HudLine =
        if (open) HudText.line("Gate", "Open", HudText.GOOD) else HudText.line("Gate", "Closed", HudText.BAD)
}

internal data class TerminalTitle(val player: String, val action: String, val kind: String, val current: Int, val total: Int)

internal object TerminalTitles {
    const val DEFAULT_FORMAT = "&6{name} &8[&c{current}&8/&a{total}&8]"
    val kinds = listOf("terminal", "lever", "device")
    private val pattern = Regex("""^([A-Za-z0-9_]{1,16}) (activated|completed) a (terminal|lever|device)! \((\d)/(\d)\)$""")
    private val colorCode = Regex("&([0-9a-fk-orA-FK-OR])")

    fun parse(text: String): TerminalTitle? {
        val (player, action, kind, current, total) = pattern.matchEntire(stripFormatting(text).trim())?.destructured ?: return null
        val completed = current.toInt()
        val size = total.toInt()
        return TerminalTitle(player, action, kind, completed, size).takeIf { completed in 1..size }
    }

    fun format(template: String, title: TerminalTitle): String =
        template.replace("{name}", title.player)
            .replace("{action}", title.action)
            .replace("{type}", title.kind)
            .replace("{current}", title.current.toString())
            .replace("{total}", title.total.toString())
            .replace(colorCode, "§$1")
}
