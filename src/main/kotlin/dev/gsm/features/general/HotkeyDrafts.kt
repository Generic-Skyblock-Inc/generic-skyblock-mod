package dev.gsm.features.general

internal class HotkeyDraft(
    var key: String = "", var command: String = "", var islands: Set<String> = emptySet(), var enabled: Boolean = true,
) {
    var saved: Hotkey? = null
        internal set
}

internal class HotkeyDrafts {
    private val rows = mutableListOf<HotkeyDraft>()
    val drafts: List<HotkeyDraft> get() = rows

    fun load(hotkeys: List<Hotkey>) {
        rows.clear()
        hotkeys.mapTo(rows) { HotkeyDraft(it.key, it.command, it.islands, it.enabled).apply { saved = it } }
    }

    fun add(): HotkeyDraft = HotkeyDraft().also(rows::add)

    fun delete(draft: HotkeyDraft) {
        rows.remove(draft)
    }

    fun isBlank(draft: HotkeyDraft): Boolean = draft.key.isEmpty() && draft.command.isBlank() && draft.islands.isEmpty()

    fun problem(draft: HotkeyDraft): HotkeyProblem? = if (isBlank(draft)) null else HotkeyCodec.problem(draft.command)

    fun hotkeys(): List<Hotkey> = rows.mapNotNull(::current)

    fun markSaved() {
        rows.forEach { it.saved = current(it) }
    }

    private fun current(draft: HotkeyDraft): Hotkey? =
        HotkeyCodec.clean(draft.key, draft.command, draft.islands, draft.enabled) ?: draft.saved?.copy(enabled = draft.enabled)
}
