package dev.gsm.features.render

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.GsmMod
import dev.gsm.core.event.KeyClaims
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.skyblock.SkyBlockItemUtil.Metadata
import dev.gsm.util.InputUtil
import dev.gsm.util.stripFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.components.events.GuiEventListener
import net.minecraft.client.input.KeyEvent

internal class SearchFocus {
    private var owner: ContainerSearchState? = null

    val hasOwner get() = owner != null

    fun heldByOther(state: ContainerSearchState): Boolean = owner != null && owner !== state

    fun claim(state: ContainerSearchState) {
        val previous = owner
        owner = state
        if (previous !== state) previous?.setFocused(false)
    }

    fun clear() {
        owner?.setFocused(false)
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
    private val readClipboard: () -> String,
    private val writeClipboard: (String) -> Unit,
    private val onTextInputFocusChange: (GuiEventListener, Boolean) -> Unit = { _, _ -> },
) : GuiEventListener {
    constructor(focus: SearchFocus = SearchFocus(), onTextInputFocusChange: (GuiEventListener, Boolean) -> Unit = { _, _ -> }) :
        this(focus, { client()?.keyboardHandler?.clipboard.orEmpty() }, { client()?.keyboardHandler?.clipboard = it }, onTextInputFocusChange)

    var active = false
        private set
    var query = ""
        private set
    var lastQuery = ""
        private set

    private var alternatives = emptyList<List<Term>>()
    private val slots = mutableMapOf<Int, SearchableItem>()
    var caret = 0
        private set
    private var anchor = 0
    val selectionStart get() = minOf(anchor, caret)
    val selectionEnd get() = maxOf(anchor, caret)
    private var focusVersion = 0

    fun reset(keepQuery: Boolean) {
        if (active) toggleFocus()
        if (!keepQuery && query.isNotEmpty()) clear()
        slots.clear()
    }

    fun handleKey(event: KeyPressEvent, focusBinding: String, takeFocus: Boolean = false, claims: KeyClaims = GsmMod.keyClaims) {
        if (event.consumed) return
        val key = event.key
        if (key.hasControlDown() && InputUtil.matchesKey(focusBinding, key) && (takeFocus || !focus.heldByOther(this))) {
            toggleFocus()
            event.consumeWithText()
            return
        }
        if (!active) return
        when {
            key.isEscape || key.isConfirmation -> setFocused(false)
            key.isSelectAll -> {
                anchor = 0
                caret = query.length
            }
            key.isCopy || key.isCut -> if (selectionStart != selectionEnd) {
                writeClipboard(query.substring(selectionStart, selectionEnd))
                if (key.isCut) replaceSelection("")
            }
            key.isPaste -> appendText(readClipboard().replace(lineBreakOrTab, " ").filterNot(Char::isISOControl))
            editKey(key) -> {
                val version = focusVersion
                claims.repeatWhileHeld(key) { if (active && focusVersion == version) editKey(it) }
            }
        }
        if (key.isSelectAll || key.isCopy || key.isCut || key.isPaste) event.consumeWithText() else event.consume()
    }

    private fun editKey(key: KeyEvent): Boolean {
        val shift = key.hasShiftDown()
        val selected = anchor != caret
        when (key.key()) {
            InputConstants.KEY_LEFT -> move(if (selected && !shift) selectionStart else previous(), shift)
            InputConstants.KEY_RIGHT -> move(if (selected && !shift) selectionEnd else next(), shift)
            InputConstants.KEY_HOME -> move(0, shift)
            InputConstants.KEY_END -> move(query.length, shift)
            InputConstants.KEY_BACKSPACE -> {
                if (!selected && key.hasControlDown()) anchor = previousWord()
                backspace()
            }
            InputConstants.KEY_DELETE -> {
                if (!selected) anchor = next()
                replaceSelection("")
            }
            else -> return false
        }
        return true
    }

    private fun previous() = if (caret == 0) 0 else query.offsetByCodePoints(caret, -1)
    private fun next() = if (caret == query.length) caret else query.offsetByCodePoints(caret, 1)

    private fun previousWord(): Int {
        var at = caret
        while (at > 0 && query[at - 1].isWhitespace()) at--
        while (at > 0 && !query[at - 1].isWhitespace()) at--
        return at
    }

    private fun move(position: Int, extend: Boolean = false) {
        caret = position
        if (!extend) anchor = position
    }

    private fun replaceSelection(text: String) {
        val start = selectionStart
        if (start == selectionEnd && text.isEmpty()) return
        updateQuery(query.replaceRange(start, selectionEnd, text))
        move(start + text.length)
    }

    fun appendText(text: String) {
        if (text.isNotEmpty()) replaceSelection(text)
    }

    fun backspace() {
        if (anchor == caret) anchor = previous()
        replaceSelection("")
    }

    fun clear() {
        rememberQuery()
        updateQuery("")
        move(0)
    }

    override fun isFocused() = active

    override fun setFocused(focused: Boolean) {
        if (active == focused) return
        if (focused) focus.claim(this)
        active = focused
        focusVersion++
        if (!active) {
            anchor = caret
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
        fun client(): Minecraft? = Minecraft.getInstance()
        val lineBreakOrTab = Regex("""\R|\t""")
        val tokens = Regex("""(?<negated>!)?(?<rarity>@)?(?:"(?<phrase>[^"]*)"?|(?<word>[^\s|"!@][^\s|"]*))|\|""")
    }
}
