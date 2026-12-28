package org.pocketnutrition.api.service

import co.elastic.clients.elasticsearch.ElasticsearchClient
import co.elastic.clients.elasticsearch._types.FieldValue
import co.elastic.clients.elasticsearch._types.SortOrder
import org.springframework.stereotype.Service
import java.util.concurrent.ConcurrentHashMap

/** The index could not be read, which does not say that no ingredient has this name. */
class IngredientLookupException(name: String, cause: Throwable) :
    RuntimeException("Ingredient lookup failed for '$name'", cause)

/**
 * Finds the ingredient a name means. Only a name, plural or alias of the catalogue resolves: a figure
 * must always belong to the food that was asked, so a close name is never used instead.
 */
@Service
class IngredientResolutionService(
    private val esClient: ElasticsearchClient
) {

    private data class Key(val lang: String?, val label: String)

    /** Known answers, [NO_INGREDIENT] for a name the catalogue does not hold. */
    private val cache = ConcurrentHashMap<Key, String>()

    /**
     * The ingredient named [name], accents and case aside, or null. When several share the name, the
     * one that has it in [lang] wins, then in English, then in French, then in any other language;
     * without [lang], French comes first.
     *
     * @throws IngredientLookupException when the index could not be read; the failure is not remembered.
     */
    fun resolve(name: String, lang: String? = null): String? {
        val key = Key(lang?.trim()?.lowercase()?.ifEmpty { null }, normalizeLabel(name))
        if (key.label.isEmpty()) return null
        val known = cache[key] ?: try {
            (exactMatch(key) ?: NO_INGREDIENT).also { cache[key] = it }
        } catch (e: Exception) {
            throw IngredientLookupException(name, e)
        }
        return known.ifEmpty { null }
    }

    private fun exactMatch(key: Key): String? {
        val response = esClient.search({ s ->
            s.index(INDEX_NAME)
             .query { q ->
                 q.bool { b ->
                     b.filter { f -> f.term { t -> t.field("product_type").value(FieldValue.of("ingredient")) } }
                     b.filter { f ->
                         f.nested { n ->
                             n.path("labels").query { lq ->
                                 lq.term { t -> t.field("labels.normalized.keyword").value(FieldValue.of(key.label)) }
                             }
                         }
                     }
                 }
             }
             .source { src -> src.filter { f -> f.includes("product_id", "labels") } }
             // The id last, so that the answer never depends on the order of the index.
             .sort { sort -> sort.field { f -> f.field("boost").order(SortOrder.Desc) } }
             .sort { sort -> sort.field { f -> f.field("product_id").order(SortOrder.Asc) } }
             .size(MAX_SHARED_NAME)
        }, SearchDoc::class.java)
        val languages = preferredLanguages(key.lang)
        return response.hits().hits().mapNotNull { it.source() }
            .minByOrNull { it.languageRank(key.label, languages) }
            ?.productId
    }

    /** The position in [languages] of the best language in which this ingredient is called [label]. */
    private fun SearchDoc.languageRank(label: String, languages: List<String>): Int =
        labels.orEmpty()
            .filter { it.text != null && normalizeLabel(it.text) == label }
            .minOfOrNull { own -> languages.indexOf(own.lang).takeIf { it >= 0 } ?: languages.size }
            ?: languages.size

    companion object {
        private const val INDEX_NAME = "product_search"
        private const val NO_INGREDIENT = ""

        /** A name belongs to one ingredient per language, so this only bounds the answer. */
        private const val MAX_SHARED_NAME = 50
    }
}
