package dev.gsm.features.general.configimport

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
internal sealed interface LocationSegment {
    @Serializable
    @SerialName("key")
    data class Key(val name: String) : LocationSegment

    @Serializable
    @SerialName("named")
    data class Named(val name: String, val key: String = "name") : LocationSegment

    @Serializable
    @SerialName("index")
    data class Index(val index: Int) : LocationSegment
}

internal sealed interface JsonNode {
    data class Obj(
        val entries: LinkedHashMap<String, JsonNode>,
        val duplicateKeys: Set<String>,
    ) : JsonNode {
        fun textAt(key: String): String? = if (key in duplicateKeys) null else (entries[key] as? Str)?.value
    }

    data class Arr(val items: ArrayList<JsonNode>) : JsonNode
    data class Bool(val value: Boolean, val offset: Int) : JsonNode
    data class Str(val value: String) : JsonNode
    data class Num(val value: Double) : JsonNode
    data object Null : JsonNode
}

internal class TrueLiteral(
    val offset: Int,
    val location: List<LocationSegment>,
    private val setter: (Boolean) -> Unit,
) {
    fun set(value: Boolean) = setter(value)
}

internal data class ParsedJsonTree(
    val root: JsonNode,
    val tree: Any?,
    val trueLiterals: List<TrueLiteral>,
)

internal object JsonPositionParser {
    private const val MAX_DEPTH = 128
    private val ENTRY_NAME_KEYS = listOf("name", "id")

    fun parse(text: String): JsonNode? = try {
        Parser(text).parseRoot()
    } catch (_: ParseFailure) {
        null
    }

    fun materialize(root: JsonNode): ParsedJsonTree {
        val literals = mutableListOf<TrueLiteral>()
        val path = ArrayList<LocationSegment>()
        val tree = buildTree(root, path, literals, allowCollect = true)
        return ParsedJsonTree(root, tree, literals)
    }

    fun resolve(root: JsonNode, location: List<LocationSegment>): Int? {
        var current: JsonNode = root
        for (segment in location) {
            current = when (segment) {
                is LocationSegment.Key -> {
                    val obj = current as? JsonNode.Obj ?: return null
                    if (segment.name in obj.duplicateKeys) return null
                    obj.entries[segment.name] ?: return null
                }
                is LocationSegment.Index -> {
                    val arr = current as? JsonNode.Arr ?: return null
                    arr.items.getOrNull(segment.index) ?: return null
                }
                is LocationSegment.Named -> {
                    val arr = current as? JsonNode.Arr ?: return null
                    var match: JsonNode? = null
                    for (item in arr.items) {
                        if ((item as? JsonNode.Obj)?.textAt(segment.key) != segment.name) continue
                        if (match != null) return null
                        match = item
                    }
                    match ?: return null
                }
            }
        }
        val bool = current as? JsonNode.Bool ?: return null
        return if (bool.value) bool.offset else null
    }

    fun replaceTrueLiterals(text: String, offsets: Collection<Int>): String {
        val sorted = offsets.distinct().sorted()
        if (sorted.isEmpty()) return text
        val out = StringBuilder(text.length + sorted.size)
        var cursor = 0
        for (offset in sorted) {
            require(offset >= cursor && offset + 4 <= text.length && text.regionMatches(offset, "true", 0, 4)) {
                "invalid true literal offset: $offset"
            }
            out.append(text, cursor, offset)
            out.append("false")
            cursor = offset + 4
        }
        out.append(text, cursor, text.length)
        return out.toString()
    }

    fun deepEquals(left: Any?, right: Any?): Boolean {
        if (left === right) return true
        if (left == null || right == null) return false
        return when {
            left is Map<*, *> && right is Map<*, *> -> {
                if (left.size != right.size) return false
                for ((k, v) in left) {
                    if (!right.containsKey(k)) return false
                    if (!deepEquals(v, right[k])) return false
                }
                true
            }
            left is List<*> && right is List<*> -> {
                if (left.size != right.size) return false
                for (i in left.indices) {
                    if (!deepEquals(left[i], right[i])) return false
                }
                true
            }
            left is Double && right is Double -> left == right
            else -> left == right
        }
    }

    private fun buildTree(
        node: JsonNode,
        path: ArrayList<LocationSegment>,
        literals: MutableList<TrueLiteral>,
        allowCollect: Boolean,
    ): Any? = when (node) {
        JsonNode.Null -> null
        is JsonNode.Bool -> node.value
        is JsonNode.Str -> node.value
        is JsonNode.Num -> node.value
        is JsonNode.Obj -> {
            val map = LinkedHashMap<String, Any?>(node.entries.size)
            for ((key, child) in node.entries) {
                val canCollectChild = allowCollect && key !in node.duplicateKeys
                path.add(LocationSegment.Key(key))
                val built = buildTree(child, path, literals, canCollectChild)
                map[key] = built
                if (canCollectChild && child is JsonNode.Bool && child.value) {
                    val loc = path.toList()
                    literals += TrueLiteral(child.offset, loc) { value -> map[key] = value }
                }
                path.removeAt(path.lastIndex)
            }
            map
        }
        is JsonNode.Arr -> {
            val nameCounts = ENTRY_NAME_KEYS.associateWith { key ->
                node.items.mapNotNull { (it as? JsonNode.Obj)?.textAt(key) }.groupingBy { it }.eachCount()
            }
            val list = ArrayList<Any?>(node.items.size)
            for (index in node.items.indices) {
                val child = node.items[index]
                val segment = arraySegment(child, index, nameCounts)
                path.add(segment)
                val built = buildTree(child, path, literals, allowCollect && !isAmbiguous(child, segment))
                list.add(built)
                if (allowCollect && child is JsonNode.Bool && child.value) {
                    val loc = path.toList()
                    literals += TrueLiteral(child.offset, loc) { value -> list[index] = value }
                }
                path.removeAt(path.lastIndex)
            }
            list
        }
    }

    private fun arraySegment(item: JsonNode, index: Int, nameCounts: Map<String, Map<String, Int>>): LocationSegment {
        val obj = item as? JsonNode.Obj ?: return LocationSegment.Index(index)
        if (obj.textAt("id")?.let { nameCounts.getValue("id").getValue(it) > 1 } == true) return LocationSegment.Index(index)
        return ENTRY_NAME_KEYS.firstNotNullOfOrNull { key ->
            obj.textAt(key)?.takeIf { nameCounts.getValue(key)[it] == 1 }?.let { LocationSegment.Named(it, key) }
        } ?: LocationSegment.Index(index)
    }

    private fun isAmbiguous(item: JsonNode, segment: LocationSegment): Boolean =
        segment is LocationSegment.Index && item is JsonNode.Obj && ENTRY_NAME_KEYS.any { item.textAt(it) != null }

    private class ParseFailure : RuntimeException()

    private class Parser(private val text: String) {
        private val length = text.length
        private var pos = if (length > 0 && text[0] == '\uFEFF') 1 else 0

        fun parseRoot(): JsonNode {
            skipTrivia()
            if (pos >= length) fail()
            val root = parseValue(0)
            skipTrivia()
            if (pos != length) fail()
            return root
        }

        private fun parseValue(depth: Int): JsonNode {
            if (depth > MAX_DEPTH) fail()
            skipTrivia()
            if (pos >= length) fail()
            return when (text[pos]) {
                '{' -> parseObject(depth + 1)
                '[' -> parseArray(depth + 1)
                '"', '\'' -> JsonNode.Str(parseString())
                't' -> parseTrue()
                'f' -> parseFalse()
                'n' -> parseNull()
                else -> parseNumber()
            }
        }

        private fun parseObject(depth: Int): JsonNode.Obj {
            pos++
            val entries = LinkedHashMap<String, JsonNode>()
            val duplicates = HashSet<String>()
            skipTrivia()
            if (pos < length && text[pos] == '}') {
                pos++
                return JsonNode.Obj(entries, duplicates)
            }
            while (true) {
                skipTrivia()
                val key = parseObjectKey()
                skipTrivia()
                if (pos >= length || text[pos] != ':') fail()
                pos++
                val value = parseValue(depth)
                if (key in entries) duplicates.add(key)
                entries[key] = value
                skipTrivia()
                if (pos >= length) fail()
                when (text[pos]) {
                    ',' -> {
                        pos++
                        skipTrivia()
                        if (pos < length && text[pos] == '}') {
                            pos++
                            return JsonNode.Obj(entries, duplicates)
                        }
                    }
                    '}' -> {
                        pos++
                        return JsonNode.Obj(entries, duplicates)
                    }
                    else -> fail()
                }
            }
        }

        private fun parseObjectKey(): String {
            if (pos >= length) fail()
            val c = text[pos]
            if (c == '"' || c == '\'') return parseString()
            if (!isIdentStart(c)) fail()
            val start = pos++
            while (pos < length && isIdentPart(text[pos])) pos++
            return text.substring(start, pos)
        }

        private fun parseArray(depth: Int): JsonNode.Arr {
            pos++
            val items = ArrayList<JsonNode>()
            skipTrivia()
            if (pos < length && text[pos] == ']') {
                pos++
                return JsonNode.Arr(items)
            }
            while (true) {
                items.add(parseValue(depth))
                skipTrivia()
                if (pos >= length) fail()
                when (text[pos]) {
                    ',' -> {
                        pos++
                        skipTrivia()
                        if (pos < length && text[pos] == ']') {
                            pos++
                            return JsonNode.Arr(items)
                        }
                    }
                    ']' -> {
                        pos++
                        return JsonNode.Arr(items)
                    }
                    else -> fail()
                }
            }
        }

        private fun parseString(): String {
            val quote = text[pos++]
            val sb = StringBuilder()
            while (pos < length) {
                val c = text[pos++]
                when (c) {
                    quote -> return sb.toString()
                    '\\' -> {
                        if (pos >= length) fail()
                        when (val esc = text[pos++]) {
                            '"' -> sb.append('"')
                            '\'' -> sb.append('\'')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'v' -> sb.append('\u000B')
                            '0' -> sb.append('\u0000')
                            '\n' -> Unit
                            '\r' -> if (pos < length && text[pos] == '\n') pos++
                            'u' -> {
                                if (pos + 4 > length) fail()
                                var code = 0
                                for (i in 0 until 4) {
                                    val digit = hexDigit(text[pos++])
                                    if (digit < 0) fail()
                                    code = (code shl 4) or digit
                                }
                                sb.append(code.toChar())
                            }
                            else -> fail()
                        }
                    }
                    else -> {
                        if (c < ' ') fail()
                        sb.append(c)
                    }
                }
            }
            fail()
        }

        private fun parseTrue(): JsonNode.Bool {
            val start = pos
            if (!text.regionMatches(pos, "true", 0, 4)) fail()
            pos += 4
            if (pos < length && isIdentPart(text[pos])) fail()
            return JsonNode.Bool(true, start)
        }

        private fun parseFalse(): JsonNode.Bool {
            val start = pos
            if (!text.regionMatches(pos, "false", 0, 5)) fail()
            pos += 5
            if (pos < length && isIdentPart(text[pos])) fail()
            return JsonNode.Bool(false, start)
        }

        private fun parseNull(): JsonNode.Null {
            if (!text.regionMatches(pos, "null", 0, 4)) fail()
            pos += 4
            if (pos < length && isIdentPart(text[pos])) fail()
            return JsonNode.Null
        }

        private fun parseNumber(): JsonNode.Num {
            val start = pos
            if (pos < length && (text[pos] == '-' || text[pos] == '+')) pos++
            if (pos >= length) fail()
            if (text[pos] == '0' && pos + 1 < length && (text[pos + 1] == 'x' || text[pos + 1] == 'X')) {
                val sign = if (text[start] == '-') -1.0 else 1.0
                pos += 2
                val hexStart = pos
                while (pos < length && hexDigit(text[pos]) >= 0) pos++
                if (pos == hexStart) fail()
                val parsed = text.substring(hexStart, pos).toLongOrNull(16)?.toDouble() ?: fail()
                return JsonNode.Num(sign * parsed)
            }
            var hasDigits = false
            while (pos < length && text[pos] in '0'..'9') {
                hasDigits = true
                pos++
            }
            if (pos < length && text[pos] == '.') {
                pos++
                while (pos < length && text[pos] in '0'..'9') {
                    hasDigits = true
                    pos++
                }
            }
            if (!hasDigits) fail()
            if (pos < length && (text[pos] == 'e' || text[pos] == 'E')) {
                pos++
                if (pos < length && (text[pos] == '+' || text[pos] == '-')) pos++
                val expStart = pos
                while (pos < length && text[pos] in '0'..'9') pos++
                if (pos == expStart) fail()
            }
            val parsed = text.substring(start, pos).toDoubleOrNull() ?: fail()
            if (!parsed.isFinite()) fail()
            return JsonNode.Num(parsed)
        }

        private fun skipTrivia() {
            while (pos < length) {
                val c = text[pos]
                when {
                    c.isWhitespace() -> pos++
                    c == '/' && pos + 1 < length && text[pos + 1] == '/' -> {
                        pos += 2
                        while (pos < length && text[pos] != '\n') pos++
                    }
                    c == '/' && pos + 1 < length && text[pos + 1] == '*' -> {
                        val end = text.indexOf("*/", pos + 2)
                        pos = if (end < 0) length else end + 2
                    }
                    else -> return
                }
            }
        }

        private fun hexDigit(c: Char): Int = when (c) {
            in '0'..'9' -> c - '0'
            in 'a'..'f' -> c - 'a' + 10
            in 'A'..'F' -> c - 'A' + 10
            else -> -1
        }

        private fun isIdentStart(c: Char): Boolean = c == '_' || c == '$' || c.isLetter()
        private fun isIdentPart(c: Char): Boolean = isIdentStart(c) || c.isDigit()

        private fun fail(): Nothing = throw ParseFailure()
    }
}
