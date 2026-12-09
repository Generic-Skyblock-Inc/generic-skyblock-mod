package dev.gsm.core.repo

import dev.gsm.util.JsonFiles
import kotlinx.serialization.Serializable

class WikiCategory internal constructor(val titles: Set<String>) {
    internal fun toCache(): String = JsonFiles.compactJson.encodeToString(titles.sorted())

    @Serializable
    private data class ResponseJson(val query: QueryJson? = null)

    @Serializable
    private data class QueryJson(val categorymembers: List<MemberJson> = emptyList())

    @Serializable
    private data class MemberJson(val title: String = "")

    companion object {
        fun parse(content: String): WikiCategory {
            val query = requireNotNull(JsonFiles.compactJson.decodeFromString<ResponseJson>(content).query) { "Wiki response has no query" }
            return WikiCategory(query.categorymembers.map { it.title.trim() }.filter(String::isNotEmpty).toSet())
        }

        internal fun fromCache(content: String): WikiCategory =
            WikiCategory(JsonFiles.compactJson.decodeFromString<List<String>>(content).filter(String::isNotBlank).toSet())
    }
}
