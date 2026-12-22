package dev.gsm.features.general

import dev.gsm.command.ShortcutRegistry

internal enum class DraftProblem { BAD_NAME, NO_COMMAND, DUPLICATE }

internal class AliasDraft(var name: String, var command: String, var enabled: Boolean = true) {
    data class Saved(val name: String, val command: String, val enabled: Boolean = true)

    var saved: Saved? = null
        internal set
}

internal class AliasDrafts(private val store: ShortcutRegistry) {
    private val rows = mutableListOf<AliasDraft>()
    val drafts: List<AliasDraft> get() = rows

    fun load() {
        rows.clear()
        for ((name, alias) in store.savedAliases()) {
            rows += AliasDraft(name, alias.command, alias.enabled).apply { saved = AliasDraft.Saved(name, alias.command, alias.enabled) }
        }
    }

    fun add(): AliasDraft = AliasDraft("", "").also(rows::add)

    fun problem(draft: AliasDraft): DraftProblem? {
        if (draft.saved == null && draft.name.isBlank() && draft.command.isBlank()) return null
        when (ShortcutRegistry.problem(draft.name, draft.command)) {
            ShortcutRegistry.AliasProblem.BAD_NAME -> return DraftProblem.BAD_NAME
            ShortcutRegistry.AliasProblem.NO_COMMAND -> return DraftProblem.NO_COMMAND
            null -> Unit
        }
        val key = ShortcutRegistry.normalizeName(draft.name)
        val owner = rows.firstOrNull { it.saved?.name == key } ?: rows.first { ShortcutRegistry.normalizeName(it.name) == key }
        return if (owner === draft) null else DraftProblem.DUPLICATE
    }

    fun overridesDefault(draft: AliasDraft): Boolean =
        draft.enabled && problem(draft) == null && ShortcutRegistry.normalizeName(draft.name) in ShortcutRegistry.builtIns

    fun commit(draft: AliasDraft): Boolean {
        if (problem(draft) != null || (draft.saved == null && draft.name.isBlank() && draft.command.isBlank())) return false
        val next = AliasDraft.Saved(
            ShortcutRegistry.normalizeName(draft.name), checkNotNull(ShortcutRegistry.sanitizeCommand(draft.command)), draft.enabled,
        )
        if (draft.saved != next) {
            store.replaceAlias(draft.saved?.name, next.name, next.command, next.enabled)
            draft.saved = next
        }
        draft.name = next.name
        draft.command = next.command
        return true
    }

    fun delete(draft: AliasDraft) {
        draft.saved?.let { store.removeAlias(it.name) }
        rows.remove(draft)
    }
}
