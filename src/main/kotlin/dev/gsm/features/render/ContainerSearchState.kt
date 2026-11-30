package dev.gsm.features.render

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.skyblock.SkyBlockItemUtil.Metadata
import dev.gsm.util.InputUtil
import dev.gsm.util.stripFormatting
import net.minecraft.client.gui.components.events.GuiEventListener

internal class SearchFocus {
    private var owner: ContainerSearchState? = null

    fun heldByOther(state: ContainerSearchState): Boolean = owner != null && owner !== state

    fun claim(state: ContainerSearchState) {
        val previous = owner
        owner = state
        if (previous !== state) previous?.setFocused(false)
    }

    fun release(state: ContainerSearchState) {
        if (owner === state) owner = null
    }

    companion object {
        val containers = SearchFocus()
    }
}

internal class ContainerSearchState(
    private val focus: SearchFocus = SearchFocus(),
    private val onTextInputFocusChange: (GuiEventListener, Boolean) -> Unit = { _, _ -> },
) : GuiEventListener {
    var active = false
        private set
    var query = ""
        private set
    var lastQuery = ""
        private set

    private var alternatives = emptyList<List<Term>>()
    private val slots = mutableMapOf<Int, SearchableItem>()
    private var escapeClearsQuery = false

    fun reset(keepQuery: Boolean) {
        if (active) toggleFocus()
        if (!keepQuery) clear()
        escapeClearsQuery = false
        slots.clear()
    }

    fun handleKey(event: KeyPressEvent, focusBinding: String) {
        if (event.consumed || focus.heldByOther(this)) return
        val key = event.key
        val control = key.hasControlDown()
        when {
            control && InputUtil.matchesKey(focusBinding, key) -> toggleFocus()
            key.key() == InputConstants.KEY_ESCAPE -> {
                when {
                    active -> {
                        toggleFocus()
                        escapeClearsQuery = query.isNotBlank()
                    }
                    escapeClearsQuery -> {
                        clear()
                        escapeClearsQuery = false
                    }
                    else -> return
                }
                event.consume()
                return
            }
            !active -> {
                escapeClearsQuery = false
                return
            }
            key.key() == InputConstants.KEY_RETURN || key.key() == InputConstants.KEY_NUMPADENTER -> toggleFocus()
            key.key() == InputConstants.KEY_BACKSPACE -> if (control) clear() else backspace()
            key.key() == InputConstants.KEY_A && control -> clear()
        }
        escapeClearsQuery = false
        event.consume()
    }

    fun appendText(text: String) {
        if (text.isNotEmpty()) updateQuery(query + text)
    }

    fun backspace() {
        if (query.isNotEmpty()) updateQuery(query.substring(0, query.offsetByCodePoints(query.length, -1)))
    }

    fun clear() {
        rememberQuery()
        updateQuery("")
    }

    override fun isFocused() = active

    override fun setFocused(focused: Boolean) {
        if (active == focused) return
        if (focused) focus.claim(this)
        active = focused
        if (!active) {
            rememberQuery()
            focus.release(this)
        }
        onTextInputFocusChange(this, active)
    }

    fun toggleFocus() = setFocused(!active)

    fun matches(name: String, lore: List<String> = emptyList(), rarity: String? = null, searchLore: Boolean = true): Boolean {
        if (alternatives.isEmpty()) return true
        return matchesPrepared(stripFormatting(name), if (searchLore) lore.map(::stripFormatting) else emptyList(), rarity)
    }

    fun matchesSlot(slot: Int, metadata: Metadata, searchLore: Boolean): Boolean {
        if (alternatives.isEmpty()) return true
        val current = slots[slot]?.takeIf { it.metadata === metadata }
            ?: SearchableItem(metadata).also { slots[slot] = it }
        return matchesPrepared(current.name, if (searchLore) current.lore else emptyList(), metadata.rarity)
    }

    fun matchesPrepared(displayName: String, searchableLore: List<String>, rarity: String?): Boolean {
        if (alternatives.isEmpty()) return true
        return alternatives.any { terms ->
            terms.all { term ->
                val matches = if (term.rarity) {
                    term.value.equals(rarity, ignoreCase = true)
                } else {
                    displayName.contains(term.value, ignoreCase = true) ||
                        searchableLore.any { it.contains(term.value, ignoreCase = true) }
                }
                matches != term.negated
            }
        }
    }

    private fun rememberQuery() {
        if (query.isNotBlank()) lastQuery = query
    }

    private fun updateQuery(value: String) {
        query = value
        val clauses = mutableListOf<List<Term>>()
        var terms = mutableListOf<Term>()
        for (token in tokens.findAll(stripFormatting(value))) {
            if (token.value == "|") {
                if (terms.isNotEmpty()) clauses.add(terms)
                terms = mutableListOf()
                continue
            }
            val text = (token.groups["phrase"] ?: token.groups["word"])?.value.orEmpty()
            if (text.isBlank()) continue
            val rarity = token.groups["rarity"] != null
            terms.add(Term(if (rarity) text.replace('_', ' ') else text, rarity, token.groups["negated"] != null))
        }
        if (terms.isNotEmpty()) clauses.add(terms)
        alternatives = clauses
    }

    private data class Term(val value: String, val rarity: Boolean, val negated: Boolean)

    private class SearchableItem(val metadata: Metadata) {
        val name = stripFormatting(metadata.displayName)
        val lore by lazy(LazyThreadSafetyMode.NONE) { metadata.lore.map(::stripFormatting) }
    }

    private companion object {
        val tokens = Regex("""(?<negated>!)?(?<rarity>@)?(?:"(?<phrase>[^"]*)"?|(?<word>[^\s|"!@][^\s|"]*))|\|""")
    }
}
