package dev.gsm.features.dungeons

import dev.gsm.util.stripFormatting

internal enum class GoldorTaskKind(val label: String) {
    TERMINAL("Terminals"), DEVICE("Device"), LEVER("Levers"),
}

internal data class GoldorTask(val player: String, val kind: GoldorTaskKind, val completed: Int, val total: Int)

internal object GoldorTaskChat {
    const val STORM_DEFEATED = "[BOSS] Storm: I should have known that I stood no chance."
    private val task = Regex("""(\w{1,16}) (activated a terminal|completed a device|activated a lever)! \((\d)/([78])\)""")

    fun parse(raw: String): GoldorTask? {
        val match = task.matchEntire(stripFormatting(raw).trim()) ?: return null
        val (player, action, count, size) = match.destructured
        val kind = when (action) {
            "activated a terminal" -> GoldorTaskKind.TERMINAL
            "completed a device" -> GoldorTaskKind.DEVICE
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

    fun start() {
        if (active || finished) return
        sections = newSections()
        index = 0
        active = true
    }

    fun observe(task: GoldorTask) {
        if (!active) return
        var section = sections[index]
        if (task.completed <= section.completed) {
            if (task.completed == section.completed || index == sections.lastIndex) return
            section = sections[++index]
        }
        section.record(task)
        if (section.completed == section.total && index < sections.lastIndex) index++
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
    fun lines(section: GoldorSectionProgress): List<String> = buildList {
        add("Section ${section.number}/${GoldorSectionProgress.SECTION_COUNT} · ${section.completed}/${section.total}")
        for (kind in GoldorTaskKind.entries) {
            val players = section.done(kind)
            val expected = section.expected.getValue(kind)
            val names = if (players.isEmpty()) "" else ": ${players.joinToString(", ")}"
            add("${kind.label} ${minOf(players.size, expected)}/$expected$names")
        }
        if (section.hasGate) add("Gate: ${if (section.gateOpen) "open" else "closed"}")
    }
}
