package dev.gsm.features.inventory

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.GsmMod
import dev.gsm.core.event.KeyClaims
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.skyblock.SkyBlockItemUtil.Metadata
import dev.gsm.core.skyblock.SkyBlockRarity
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

internal enum class SearchTermKind { ANY, RARITY, LORE, STAT, TYPE }

internal enum class SearchMatchScope(val label: String) {
    ALL("all"),
    NAME("name"),
    STATS("stats"),
    LORE("lore"),
}

internal data class SearchTerm(
    val value: String,
    val valueLower: String,
    val kind: SearchTermKind,
    val negated: Boolean,
)

internal data class DirectStatHit(val exact: Boolean, val value: Double)

internal class ItemLoreIndex private constructor(
    val directStats: Map<String, Double>,
    private val searchableLower: String,
    val proseLower: String,
    val itemTypeLower: String,
    val typeTags: Set<String>,
) {
    fun containsText(needleLower: String): Boolean = needleLower.isEmpty() || needleLower in searchableLower

    fun matchesType(needleLower: String): Boolean {
        if (needleLower.isBlank()) return false
        if (itemTypeLower.isNotEmpty() && needleLower in itemTypeLower) return true
        return typeTags.any { it == needleLower || it.startsWith(needleLower) }
    }

    fun directStat(needleLower: String): DirectStatHit? {
        if (needleLower.isBlank()) return null
        directStats[needleLower]?.let { return DirectStatHit(true, it) }
        var best = Double.NEGATIVE_INFINITY
        for ((name, value) in directStats) {
            if (needleLower in name && value > best) best = value
        }
        return if (best.isFinite()) DirectStatHit(false, best) else null
    }

    fun proseStat(needleLower: String, allowPartial: Boolean = false): Double? {
        if (needleLower.isBlank() || needleLower !in proseLower) return null
        var best = Double.NEGATIVE_INFINITY
        var foundUnquantified = false
        var from = 0
        while (true) {
            val idx = proseLower.indexOf(needleLower, from)
            if (idx < 0) break
            from = idx + needleLower.length
            if (idx > 0 && proseLower[idx - 1].isLetterOrDigit()) continue
            val end = idx + needleLower.length
            if (!allowPartial && end < proseLower.length && proseLower[end].isLetterOrDigit()) continue
            var afterWord = end
            while (afterWord < proseLower.length && proseLower[afterWord].isLetterOrDigit()) afterWord++
            var afterSpace = afterWord
            while (afterSpace < proseLower.length && proseLower[afterSpace] == ' ') afterSpace++
            if (afterSpace < proseLower.length && proseLower[afterSpace] == ':') continue
            val value = scanGrantBefore(proseLower, idx)
            if (value != null) {
                if (value > 0.0) {
                    if (value > best) best = value
                } else {
                    foundUnquantified = true
                }
            }
        }
        return when {
            best.isFinite() -> best
            foundUnquantified -> 0.0
            else -> null
        }
    }

    fun grantsStat(needleLower: String): Boolean =
        directStat(needleLower) != null || proseStat(needleLower, allowPartial = true) != null

    companion object {
        val EMPTY = ItemLoreIndex(emptyMap(), "", "", "", emptySet())

        private val directStatLine = Regex("""^([A-Za-z][A-Za-z '-]{1,30}):\s*\+(\d[\d,]*(?:\.\d+)?)%?(?:\s*\([^)]*\))*$""")
        private val petStatLine = Regex("""^([A-Za-z][A-Za-z '-]{1,30}):\s*\+\{([A-Z0-9_]+)\}%?$""")
        private val anyStatLine = Regex("""^[A-Za-z][A-Za-z '-]{1,30}:\s*[+-]?(?:\d|\{)""")
        private val rarityTypeLine = Regex(
            """^(?:a )?(?:${SkyBlockRarity.LABEL_PATTERN})\b(.*)$""",
        )
        private val notRarityLine = Regex("""^RARE CROPS?$""")
        private val trailingIdSuffix = Regex("""\s*\(ID [^)]+\)\s*$""")
        private val trailingObfuscated = Regex("""(?:\s+a)+$""")
        private val badGrantPrefixes = setOf(
            "per", "every", "require", "requires", "cost", "costs", "need", "needs",
            "above", "below", "under", "over", "than", "within", "lose", "loses",
            "reduce", "reduces", "minus", "max", "up", "reach", "level", "lvl", "skill",
        )
        private val grantVerbs = setOf("grant", "grants", "gain", "gains", "give", "gives", "add", "adds")

        fun fromStripped(
            lines: List<String>,
            petStats: Map<String, Double> = emptyMap(),
            petOther: List<Double> = emptyList(),
            reforgeStats: Map<String, Double> = emptyMap(),
            displayName: String = "",
            minecraftId: String = "",
        ): ItemLoreIndex {
            if (lines.isEmpty() && reforgeStats.isEmpty() && displayName.isEmpty() && minecraftId.isEmpty()) return EMPTY
            val direct = LinkedHashMap<String, Double>()
            val paragraphs = ArrayList<String>()
            val current = StringBuilder()
            val resolvedLines = ArrayList<String>(lines.size)
            for (raw in lines) {
                val resolved = resolvePlaceholders(raw.trim(), petOther)
                resolvedLines.add(resolved)
                val directMatch = directStatLine.matchEntire(resolved)
                if (directMatch != null) {
                    val name = directMatch.groupValues[1].trim().lowercase()
                    val value = directMatch.groupValues[2].replace(",", "").toDoubleOrNull()
                    if (value != null && value.isFinite() && value > 0.0) {
                        direct[name] = maxOf(direct[name] ?: 0.0, value)
                    }
                } else {
                    val petMatch = petStatLine.matchEntire(resolved)
                    if (petMatch != null) {
                        val name = petMatch.groupValues[1].trim().lowercase()
                        val placeholder = petMatch.groupValues[2].lowercase().replace('_', ' ')
                        val value = petStats[placeholder] ?: petStats[name] ?: 0.0
                        if (value.isFinite() && value >= 0.0) {
                            direct[name] = maxOf(direct[name] ?: -1.0, value)
                        }
                    }
                }
                if (resolved.isEmpty() || anyStatLine.containsMatchIn(resolved)) {
                    if (current.isNotEmpty()) {
                        paragraphs.add(current.toString())
                        current.setLength(0)
                    }
                } else {
                    if (current.isNotEmpty()) current.append(' ')
                    current.append(resolved)
                }
            }
            if (current.isNotEmpty()) paragraphs.add(current.toString())
            for ((name, value) in reforgeStats) {
                if (value.isFinite() && value > 0.0) direct[name] = maxOf(direct[name] ?: 0.0, value)
            }
            val proseLower = paragraphs.joinToString("\n").lowercase()
            val searchable = buildString {
                for (line in resolvedLines) {
                    if (isNotEmpty()) append('\n')
                    append(line)
                }
                if (proseLower.isNotEmpty()) {
                    if (isNotEmpty()) append('\n')
                    append(proseLower)
                }
                for (statName in reforgeStats.keys) {
                    if (isNotEmpty()) append('\n')
                    append(statName)
                }
            }.lowercase()
            val itemTypeLower = extractItemType(resolvedLines, displayName, minecraftId)
            val tags = buildTypeTags(itemTypeLower)
            return ItemLoreIndex(direct, searchable, proseLower, itemTypeLower, tags)
        }

        private fun extractItemType(lines: List<String>, displayName: String, minecraftId: String): String {
            for (i in lines.lastIndex downTo 0) {
                val text = lines[i]
                if (text.isEmpty() || notRarityLine.matches(text)) continue
                val match = rarityTypeLine.matchEntire(text) ?: continue
                var rest = trailingIdSuffix.replace(match.groupValues[1], "").trim()
                rest = trailingObfuscated.replace(rest, "").trim()
                if (rest == "a") rest = ""
                if (rest.isNotEmpty()) return rest.lowercase()
                break
            }
            if ("{LVL}" in displayName || lines.take(3).any { it.endsWith("Pet") }) return "pet"
            if (minecraftId.substringAfter(':') == "enchanted_book") return "enchanted book"
            return ""
        }

        private fun buildTypeTags(type: String): Set<String> {
            if (type.isEmpty()) return emptySet()
            return buildSet {
                add(type)
                for (word in type.split(' ')) {
                    if (word.isNotEmpty()) add(word)
                }
                if ("sword" in type || "bow" in type || "wand" in type || "longsword" in type || "fishing weapon" in type) {
                    add("weapon")
                    add("weapons")
                }
                if ("helmet" in type || "chestplate" in type || "leggings" in type || "boots" in type) {
                    add("armor")
                }
                if ("necklace" in type || "cloak" in type || "belt" in type || "gloves" in type || "bracelet" in type) {
                    add("equipment")
                }
                if (
                    "axe" in type || "pickaxe" in type || "drill" in type || "gauntlet" in type || "hoe" in type ||
                    "farming tool" in type || "fishing rod" in type || "rod part" in type || "shears" in type ||
                    "vacuum" in type || "watering can" in type || "chisel" in type || "shovel" in type
                ) {
                    add("tool")
                    add("tools")
                }
                if ("accessory" in type || "hatcessory" in type) {
                    add("accessory")
                    add("accessories")
                    add("talisman")
                }
                if (type == "pet" || "pet item" in type) {
                    add("pet")
                    add("pets")
                }
                if ("enchanted book" in type) {
                    add("enchant")
                    add("enchants")
                    add("book")
                }
                if ("shard" in type) {
                    add("shard")
                    add("shards")
                }
                if ("reforge stone" in type || "power stone" in type || "booster" in type) {
                    add("upgrade")
                    add("upgrades")
                    add("reforge")
                    add("reforges")
                }
                if ("cosmetic" in type || type == "dye") {
                    add("cosmetic")
                    add("cosmetics")
                }
            }
        }

        private fun resolvePlaceholders(line: String, values: List<Double>): String {
            if (values.isEmpty() || '{' !in line) return line
            var result = line
            for (i in values.indices) {
                val token = "{$i}"
                if (token in result) result = result.replace(token, formatNumber(values[i]))
            }
            return result
        }

        private fun formatNumber(value: Double): String {
            val whole = value.toLong()
            return if (value == whole.toDouble()) whole.toString() else value.toString()
        }

        private fun isStatSymbol(c: Char): Boolean =
            !c.isWhitespace() && !c.isLetterOrDigit() && c !in ".,:;!?()[]{}/\\\"'+-"

        private fun scanGrantBefore(text: String, statIndex: Int): Double? {
            var pos = statIndex - 1
            while (pos >= 0 && text[pos] == ' ') pos--
            var symbols = 0
            while (pos >= 0 && symbols < 3 && isStatSymbol(text[pos])) {
                pos--
                symbols++
            }
            while (pos >= 0 && text[pos] == ' ') pos--
            if (pos < 0) return null
            if (text[pos] == '%') pos--
            val numEnd = pos + 1
            while (pos >= 0 && (text[pos].isDigit() || text[pos] == ',' || text[pos] == '.')) pos--
            if (pos + 1 < numEnd) {
                val rawNum = text.substring(pos + 1, numEnd)
                if (pos >= 0 && text[pos] == '-') return null
                if (pos >= 0 && text[pos] == '+') pos--
                if (pos >= 0 && !text[pos].isWhitespace() && text[pos] != '(') return null
                val previousWord = previousWord(text, pos)
                if (previousWord != null && previousWord in badGrantPrefixes) return null
                val parsed = rawNum.replace(",", "").toDoubleOrNull()
                return parsed?.takeIf { it.isFinite() && it > 0.0 }
            }
            val word = previousWord(text, pos)
            return if (word != null && word in grantVerbs) 0.0 else null
        }

        private fun previousWord(text: String, fromIndex: Int): String? {
            var end = fromIndex
            while (end >= 0 && text[end].isWhitespace()) end--
            if (end < 0) return null
            var start = end
            while (start >= 0 && text[start].isLetter()) start--
            return if (start < end) text.substring(start + 1, end + 1) else null
        }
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

    private var alternatives = emptyList<List<SearchTerm>>()
    val clauses: List<List<SearchTerm>> get() = alternatives
    private var needsLore = false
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
        if (!active || InputUtil.isMouse(key)) return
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
        val strippedName = stripFormatting(name)
        val loreIndex = if ((searchLore || needsLore) && lore.isNotEmpty()) {
            ItemLoreIndex.fromStripped(lore.map(::stripFormatting), displayName = strippedName)
        } else {
            ItemLoreIndex.EMPTY
        }
        return matchesPrepared(strippedName, loreIndex, rarity, searchLore)
    }

    fun matchesSlot(slot: Int, metadata: Metadata, searchLore: Boolean): Boolean {
        if (alternatives.isEmpty()) return true
        val current = slots[slot]?.takeIf { it.metadata === metadata }
            ?: SearchableItem(metadata).also { slots[slot] = it }
        val loreIndex = if (searchLore || needsLore) current.loreIndex else ItemLoreIndex.EMPTY
        return matchesPrepared(current.name, loreIndex, metadata.rarity, searchLore)
    }

    fun matchesPrepared(displayName: String, searchableLore: List<String>, rarity: String?): Boolean {
        if (alternatives.isEmpty()) return true
        val loreIndex = if (searchableLore.isNotEmpty()) ItemLoreIndex.fromStripped(searchableLore, displayName = displayName) else ItemLoreIndex.EMPTY
        return matchesPrepared(displayName, loreIndex, rarity, searchLore = searchableLore.isNotEmpty())
    }

    fun matchesPrepared(
        displayName: String,
        loreIndex: ItemLoreIndex,
        rarity: String?,
        searchLore: Boolean,
        scope: SearchMatchScope = SearchMatchScope.ALL,
    ): Boolean {
        if (alternatives.isEmpty()) return true
        return alternatives.any { terms -> matchesClause(terms, displayName, loreIndex, rarity, searchLore, scope) }
    }

    fun matchesClause(
        terms: List<SearchTerm>,
        displayName: String,
        loreIndex: ItemLoreIndex,
        rarity: String?,
        searchLore: Boolean,
        scope: SearchMatchScope = SearchMatchScope.ALL,
    ): Boolean = terms.all { term ->
        val matches = when (term.kind) {
            SearchTermKind.RARITY -> term.value.equals(rarity, ignoreCase = true)
            SearchTermKind.LORE -> loreIndex.containsText(term.valueLower)
            SearchTermKind.STAT -> loreIndex.grantsStat(term.valueLower)
            SearchTermKind.TYPE -> loreIndex.matchesType(term.valueLower)
            SearchTermKind.ANY -> when (scope) {
                SearchMatchScope.NAME -> displayName.contains(term.value, ignoreCase = true)
                SearchMatchScope.STATS -> loreIndex.grantsStat(term.valueLower)
                SearchMatchScope.LORE -> loreIndex.containsText(term.valueLower)
                SearchMatchScope.ALL ->
                    displayName.contains(term.value, ignoreCase = true) ||
                        (searchLore && (loreIndex.containsText(term.valueLower) || loreIndex.directStat(term.valueLower) != null || loreIndex.matchesType(term.valueLower)))
            }
        }
        matches != term.negated
    }

    private fun rememberQuery() {
        if (query.isNotBlank()) lastQuery = query
    }

    private fun updateQuery(value: String) {
        query = value
        val parsed = mutableListOf<List<SearchTerm>>()
        var terms = mutableListOf<SearchTerm>()
        var loreRequired = false
        for (token in tokens.findAll(stripFormatting(value))) {
            if (token.value == "|") {
                if (terms.isNotEmpty()) parsed.add(terms)
                terms = mutableListOf()
                continue
            }
            val kind = when {
                token.groups["rarity"] != null -> SearchTermKind.RARITY
                token.groups["lore"] != null -> SearchTermKind.LORE
                token.groups["stat"] != null -> SearchTermKind.STAT
                token.groups["type"] != null -> SearchTermKind.TYPE
                else -> SearchTermKind.ANY
            }
            val raw = when (kind) {
                SearchTermKind.ANY -> (token.groups["phrase"] ?: token.groups["word"])?.value.orEmpty()
                else -> (token.groups["prefixedPhrase"] ?: token.groups["prefixedWord"])?.value.orEmpty()
            }
            if (raw.isBlank()) continue
            val normalized = when (kind) {
                SearchTermKind.RARITY, SearchTermKind.STAT, SearchTermKind.TYPE -> raw.replace('_', ' ').trim()
                else -> raw
            }
            if (normalized.isBlank()) continue
            val negated = token.groups["negated"] != null || token.groups["plainNegated"] != null
            if (kind == SearchTermKind.LORE || kind == SearchTermKind.STAT || kind == SearchTermKind.TYPE) loreRequired = true
            terms.add(SearchTerm(normalized, normalized.lowercase(), kind, negated))
        }
        if (terms.isNotEmpty()) parsed.add(terms)
        alternatives = parsed
        needsLore = loreRequired
    }

    private class SearchableItem(val metadata: Metadata) {
        val name = stripFormatting(metadata.displayName)
        val loreIndex by lazy(LazyThreadSafetyMode.NONE) {
            ItemLoreIndex.fromStripped(metadata.lore.map(::stripFormatting), displayName = name)
        }
    }

    private companion object {
        fun client(): Minecraft? = Minecraft.getInstance()
        val lineBreakOrTab = Regex("""\R|\t""")
        val tokens = Regex(
            """\|""" +
                """|(?<negated>!)?(?:(?<rarity>@)|(?<lore>#)|(?<stat>stat:)|(?<type>type:))(?:"(?<prefixedPhrase>[^"]*)"?|(?<prefixedWord>[^\s|"]*))""" +
                """|(?<plainNegated>!)?(?:"(?<phrase>[^"]*)"?|(?<word>[^\s|"!@#][^\s|"]*))""",
            RegexOption.IGNORE_CASE,
        )
    }
}
