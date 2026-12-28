package org.pocketnutrition.api.service

import co.elastic.clients.elasticsearch.ElasticsearchClient
import co.elastic.clients.elasticsearch._types.FieldValue
import co.elastic.clients.elasticsearch._types.query_dsl.ChildScoreMode
import co.elastic.clients.elasticsearch._types.query_dsl.FieldValueFactorModifier
import co.elastic.clients.elasticsearch._types.query_dsl.FunctionBoostMode
import co.elastic.clients.elasticsearch._types.query_dsl.TextQueryType
import com.fasterxml.jackson.annotation.JsonProperty
import org.pocketnutrition.api.client.dto.MlRawProfile
import org.pocketnutrition.api.dto.IngredientDetailResponse
import org.pocketnutrition.api.dto.IngredientSuggestion
import org.pocketnutrition.api.dto.LocalizedText
import org.pocketnutrition.api.dto.RecipeComponent
import org.pocketnutrition.api.dto.ReferenceNutritionResponse
import org.pocketnutrition.api.dto.ServingUnit
import org.pocketnutrition.api.dto.StateMeta
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service

internal data class LabelDoc(
    @JsonProperty("lang") val lang: String? = null,
    @JsonProperty("text") val text: String? = null,
    /** "name", "plural" or "alias". */
    @JsonProperty("kind") val kind: String? = null,
)

/**
 * Picks the label matching [lang], falling back to English, then French, then whichever label comes
 * first. English comes before French because an app shows English for the texts it has no translation
 * for, and food names must follow the same rule. A call that names no language keeps the French
 * preference it always had. The one place this resolution rule is defined — [BarcodeService] uses the
 * exact same function rather than a second copy of the chain.
 */
internal fun List<LabelDoc>?.pickPreferred(lang: String?): LabelDoc? =
    preferredLanguages(lang).firstNotNullOfOrNull { code -> this?.firstOrNull { it.lang == code } }
        ?: this?.firstOrNull()

/** The languages to look at first, in order; [IngredientResolutionService] ranks a shared name with it too. */
internal fun preferredLanguages(lang: String?): List<String> =
    if (lang.isNullOrBlank()) listOf("fr") else listOf(lang, "en", "fr")

/** Converts a raw ES label list to the public [LocalizedText] shape, dropping any entry with no lang or text. */
internal fun List<LabelDoc>?.toLocalizedTexts(): List<LocalizedText> =
    this.orEmpty().mapNotNull { d -> d.lang?.let { lang -> d.text?.let { text -> LocalizedText(lang, text) } } }

internal data class StateMetaDoc(
    @JsonProperty("portion_g") val portionG: Double? = null,
    @JsonProperty("density_g_ml") val densityGMl: Double? = null,
)

/**
 * The density of the state a quantity was measured in. Raw rice and cooked rice differ, so a state
 * never borrows another's density; only "raw" also accepts "processed", the uncooked food as sold
 * (flour, oil). Documents without per-state metadata (Open Food Facts) keep their own density.
 */
internal fun SearchDoc.densityFor(measuredState: String?): Double? {
    if (states.isNullOrEmpty()) return densityGMl
    val state = if (measuredState == "cooked") "cooked" else "raw"
    return states[state]?.densityGMl
        ?: if (state == "raw") states["processed"]?.densityGMl else null
}

internal data class RecipeComponentDoc(
    @JsonProperty("ingredient_id")  val ingredientId: String? = null,
    @JsonProperty("weight_g")       val weightG: Double? = null,
    @JsonProperty("cooking_method") val cookingMethod: String? = null,
)

internal data class SearchDoc(
    @JsonProperty("product_id")          val productId: String? = null,
    @JsonProperty("product_type")        val productType: String? = null,
    @JsonProperty("components")          val components: List<RecipeComponentDoc>? = null,
    @JsonProperty("food_group")          val foodGroup: String? = null,
    @JsonProperty("labels")              val labels: List<LabelDoc>? = null,
    @JsonProperty("density_g_ml")        val densityGMl: Double? = null,
    @JsonProperty("portion_g")           val portionG: Double? = null,
    @JsonProperty("serving_unit_types")  val servingUnitTypes: List<String>? = null,
    @JsonProperty("serving_unit_volumes_ml") val servingUnitVolumesMl: Map<String, Double>? = null,
    @JsonProperty("display_unit")        val displayUnit: String? = null,
    @JsonProperty("serving_mode")        val servingMode: String? = null,
    @JsonProperty("unit_labels")         val unitLabels: List<LabelDoc>? = null,
    @JsonProperty("typical_state")           val typicalState: String? = null,
    @JsonProperty("portion_measured_state") val portionMeasuredState: String? = null,
    @JsonProperty("can_eat_raw")         val canEatRaw: Boolean? = null,
    @JsonProperty("can_eat_cooked")      val canEatCooked: Boolean? = null,
    @JsonProperty("yield_factors")       val yieldFactors: Map<String, Double>? = null,
    @JsonProperty("states")              val states: Map<String, StateMetaDoc>? = null,
    @JsonProperty("image_url")           val imageUrl: String? = null,
    @JsonProperty("brand")               val brand: String? = null,
    @JsonProperty("package_size_ml")     val packageSizeMl: Double? = null,
    @JsonProperty("package_size_g")      val packageSizeG: Double? = null,
    @JsonProperty("serving_size_g")      val servingSizeG: Double? = null,
    // nutrients — present for canonical ingredients (all 25) and OFF products (7 macros and alcohol)
    @JsonProperty("energy_kcal")         val energyKcal: Double? = null,
    @JsonProperty("water_g")             val waterG: Double? = null,
    @JsonProperty("protein_g")           val proteinG: Double? = null,
    @JsonProperty("fat_g")               val fatG: Double? = null,
    @JsonProperty("carbohydrates_g")     val carbohydratesG: Double? = null,
    @JsonProperty("sugars_g")            val sugarsG: Double? = null,
    @JsonProperty("fiber_g")             val fiberG: Double? = null,
    @JsonProperty("calcium_mg")          val calciumMg: Double? = null,
    @JsonProperty("iron_mg")             val ironMg: Double? = null,
    @JsonProperty("magnesium_mg")        val magnesiumMg: Double? = null,
    @JsonProperty("sodium_mg")           val sodiumMg: Double? = null,
    @JsonProperty("vitamin_c_mg")        val vitaminCMg: Double? = null,
    @JsonProperty("saturated_fat_g")     val saturatedFatG: Double? = null,
    @JsonProperty("monounsaturated_fat_g") val monounsaturatedFatG: Double? = null,
    @JsonProperty("polyunsaturated_fat_g") val polyunsaturatedFatG: Double? = null,
    @JsonProperty("cholesterol_mg")      val cholesterolMg: Double? = null,
    @JsonProperty("potassium_mg")        val potassiumMg: Double? = null,
    @JsonProperty("phosphorus_mg")       val phosphorusMg: Double? = null,
    @JsonProperty("zinc_mg")             val zincMg: Double? = null,
    @JsonProperty("vitamin_a_ug")        val vitaminAUg: Double? = null,
    @JsonProperty("vitamin_d_ug")        val vitaminDUg: Double? = null,
    @JsonProperty("vitamin_b6_mg")       val vitaminB6Mg: Double? = null,
    @JsonProperty("vitamin_b12_ug")      val vitaminB12Ug: Double? = null,
    @JsonProperty("niacin_mg")           val niacinMg: Double? = null,
    @JsonProperty("alcohol_g")           val alcoholG: Double? = null,
    @JsonProperty("alcohol_vol_pct")     val alcoholVolPct: Double? = null,
)

@Service
class IngredientSearchService(
    private val esClient: ElasticsearchClient,
) {

    private val log = LoggerFactory.getLogger(IngredientSearchService::class.java)

    /** [termCount] is the number of foods recognised in the query, 1 unless at least two are catalogue names. */
    data class SearchResult(val termCount: Int, val results: List<IngredientSuggestion>)

    fun search(q: String, lang: String?, limit: Int): SearchResult {
        val query = q.trim()
        if (query.isEmpty()) return SearchResult(0, emptyList())

        val (terms, termCount) = segment(query)
        if (terms.size == 1) return SearchResult(1, searchSingle(terms[0], lang, limit))

        val hasExplicitSeparator = query.contains(Regex("[,;]"))
        val searchTerms = if (!hasExplicitSeparator) listOf(query) + terms else terms
        // Only a match with the whole query is exact: "riz" is not what "riz basmati" asks for.
        val perTermResults = searchTerms.mapIndexed { i, term ->
            val isWholeQuery = i == 0 && !hasExplicitSeparator
            searchSingle(term, lang, limit).map { if (isWholeQuery) it else it.copy(exactMatch = false) }
        }
        val exactIds = perTermResults[0].filter { it.exactMatch == true }.map { it.ingredientId }.toSet()
        val seen = mutableSetOf<String>()
        val merged = mutableListOf<IngredientSuggestion>()

        // A product literally named the whole typed phrase — an Open Food Facts "Pizza Reine" for
        // `q=pizza reine` — is pinned first, ahead of the per-term interleaving below. Without this,
        // a bare word from the phrase ("reine") can prefix- or fuzzy-match an unrelated curated
        // ingredient (reine-claude, a plum variety) purely because it is that sub-search's own top
        // result, and that unrelated match reached the front of the list ahead of the one document
        // that is unambiguously what was typed. Looked for only among `perTermResults[0]` — the
        // results already fetched for the undecomposed phrase — so this costs no extra request.
        exactPhraseProductMatch(query, perTermResults.getOrNull(0).orEmpty())?.let {
            if (seen.add(it.ingredientId)) merged.add(it)
        }

        for (results in perTermResults) {
            results.firstOrNull()?.let { if (seen.add(it.ingredientId)) merged.add(it) }
        }
        for (results in perTermResults) {
            for (result in results.drop(1)) {
                if (seen.add(result.ingredientId)) merged.add(result)
                if (merged.size >= limit) return SearchResult(termCount, merged.markExact(exactIds, limit))
            }
        }
        return SearchResult(termCount, merged.markExact(exactIds, limit))
    }

    /** The window, a result found first through one word of the query keeping the whole query's exact match. */
    private fun List<IngredientSuggestion>.markExact(exactIds: Set<String>, limit: Int): List<IngredientSuggestion> =
        take(limit).map { if (it.ingredientId in exactIds) it.copy(exactMatch = true) else it }

    /**
     * A product from the full-phrase results whose label is the typed query itself — an exact
     * normalized match, or the query plus a word-boundary suffix ("Pizza Reine 400g" for
     * `q=pizza reine`) — not a fuzzy or prefix-of-a-single-token hit. Restricted to `off_product`:
     * a curated ingredient matching this strictly would already rank correctly through
     * `composeWindow`'s curated-first quota, and this check exists only to rescue an exact product
     * match from behind the per-word noise a multi-word query can introduce.
     */
    private fun exactPhraseProductMatch(
        query: String,
        phraseResults: List<IngredientSuggestion>,
    ): IngredientSuggestion? {
        val normalizedQuery = normalizeLabel(query)
        return phraseResults.firstOrNull { suggestion ->
            if (suggestion.productType != "off_product") return@firstOrNull false
            val normalizedLabel = normalizeLabel(suggestion.label)
            normalizedLabel == normalizedQuery || normalizedLabel.startsWith("$normalizedQuery ")
        }
    }

    /**
     * Search one term, composing the result from two independent queries — curated first.
     *
     * One ranked query over the whole index cannot work here, and the reason is structural rather
     * than a tuning problem. The high-boost clauses below all reward a label that *equals* or
     * *begins with* the query: `labels.normalized.keyword` term (×10) and prefix (×4). French
     * culinary names put the head noun last — "blanc de poulet", "aile de poulet", "bouillon de
     * poulet" — so a one-word query for the head noun reaches curated ingredients only through the
     * low-boosted fuzzy `multiMatch`. Open Food Facts, meanwhile, is full of products whose
     * `product_name` is the bare food word, so `?q=poulet` matched hundreds of documents literally
     * named "Poulet" at ×10 and they took the entire window.
     *
     * Measured against the live index before this change: `?q=poulet&limit=30` returned **1**
     * curated ingredient and 29 products, every product carrying the identical label "Poulet", while
     * the knowledge base holds **67 distinctly-named chicken ingredients**. The `boost` field
     * (products 0.5, ingredients 1.0, recipes 1.5) cannot fix that — a ×10 term match on 0.5 still
     * beats a fuzzy match on 1.0.
     *
     * So each source family gets its own query and a guaranteed share of the window. Products keep a
     * reserved slice ([MIN_PRODUCT_SLOTS], or a fifth of the window, whichever is larger) because
     * some searches genuinely want a packaged product — "coca", "nutella" — and the curated
     * catalogue has nothing to offer them. When one family returns nothing the other takes the whole
     * window, so a query with no curated match is not punished with a short list.
     *
     * Two round trips rather than one. Deliberate: the alternative is over-fetching a mixed ranking
     * and hoping curated documents appear in it, which is exactly what fails today.
     */
    internal open fun searchSingle(q: String, lang: String?, limit: Int): List<IngredientSuggestion> {
        val curated = queryDocs(q, lang, CURATED_TYPES, limit)
        val products = queryDocs(q, lang, PRODUCT_TYPES, limit)
        val window = composeWindow(curated, products, limit)
        val exactIds = window.filter { it.isNamed(q, lang) }.mapNotNull { it.productId }.toSet()
        return attachRecipeComponents(window, lang).map { it.copy(exactMatch = it.ingredientId in exactIds) }
    }

    /**
     * Whether [query] is exactly a name, plural or alias of this document. With a [lang], only that
     * language's labels count when there are any: English "prune" is not French "prune".
     */
    internal fun SearchDoc.isNamed(query: String, lang: String?): Boolean {
        val wanted = normalizeLabel(query)
        if (wanted.isEmpty()) return false
        val own = labels.orEmpty().filter { it.lang == lang }
        return own.ifEmpty { labels.orEmpty() }.any { it.text != null && normalizeLabel(it.text) == wanted }
    }

    /**
     * Interleave the two source families into one window of at most [limit] entries, curated first.
     *
     * Kept pure and generic so the quota rule can be asserted without a mocked Elasticsearch — the
     * rule is the behaviour worth pinning, not the query that feeds it.
     *
     * Products get [MIN_PRODUCT_SLOTS] slots or a [PRODUCT_SLOT_DIVISOR]-th of the window, whichever
     * is larger, but only when there is something in the other family to protect. Either list being
     * empty hands the whole window to the other, so a search that only matches packaged products
     * ("coca") is not truncated to a couple of rows.
     */
    internal fun <T> composeWindow(curated: List<T>, products: List<T>, limit: Int): List<T> {
        if (limit <= 0) return emptyList()
        if (curated.isEmpty()) return products.take(limit)
        if (products.isEmpty()) return curated.take(limit)

        val productSlots = (limit / PRODUCT_SLOT_DIVISOR).coerceAtLeast(MIN_PRODUCT_SLOTS)
        val head = curated.take((limit - productSlots).coerceAtLeast(0))
        // Products absorb whatever curated left unused, so a thin curated match still fills the window.
        return head + products.take(limit - head.size)
    }

    /** Run the label query restricted to one family of `product_type` values. */
    private fun queryDocs(
        q: String,
        lang: String?,
        types: List<String>,
        size: Int,
    ): List<SearchDoc> {
        // Empty for a query with no Latin letter: the exact and prefix clauses are then left out,
        // because an empty prefix matches every document.
        val normalized = normalizeLabel(q)
        val response = try {
            esClient.search({ s ->
                s.index(INDEX_NAME)
                 .query { outer ->
                     outer.functionScore { fs ->
                         fs.query { fq ->
                           fq.bool { root ->
                             // Filter, not must: the source family is a hard constraint and must not
                             // contribute to the score.
                             root.filter { f ->
                                 f.terms { t ->
                                     t.field("product_type")
                                      .terms { v -> v.value(types.map { FieldValue.of(it) }) }
                                 }
                             }
                             // A curated ingredient without energy has nothing to answer with.
                             // It stays in the index so that its name resolves to
                             // "unavailable" and not to a fuzzy neighbour, but it is not offered.
                             root.mustNot { excluded ->
                                 excluded.bool { b ->
                                     b.filter { f ->
                                         f.term { t -> t.field("product_type").value(FieldValue.of("ingredient")) }
                                     }
                                     b.mustNot { e -> e.exists { x -> x.field("energy_kcal") } }
                                 }
                             }
                             root.must { rootMust ->
                             rootMust.nested { n ->
                                 n.path("labels")
                                  .query { lq ->
                                      lq.bool { outerBool ->
                                          // A textual clause MUST match. The language clause below is a
                                          // sibling `should`, so it only breaks ties between documents that
                                          // already matched the text. Leaving it in the same should-list as
                                          // the textual clauses (with minimum_should_match: 1) made every
                                          // document owning a label in that language a hit, which turned
                                          // `?q=<anything>&lang=fr` into a full-catalogue scan ranked by the
                                          // `boost` field alone — recipes (boost 1.5) first.
                                          outerBool.must { mq ->
                                              mq.bool { b ->
                                                  b.should { sh ->
                                                      sh.multiMatch { m ->
                                                          m.query(q)
                                                           .type(TextQueryType.PhrasePrefix)
                                                           .fields(ANALYZED_LABELS)
                                                           .boost(3.0f)
                                                      }
                                                  }
                                                  b.should { sh ->
                                                      sh.multiMatch { m ->
                                                          m.query(q)
                                                           .fields("$ANALYZED_LABELS^2", "labels.normalized^3")
                                                           .fuzziness("AUTO")
                                                      }
                                                  }
                                                  if (normalized.isNotEmpty()) {
                                                      b.should { sh ->
                                                          sh.term { t ->
                                                              t.field("labels.normalized.keyword")
                                                               .value(FieldValue.of(normalized))
                                                               .boost(10.0f)
                                                          }
                                                      }
                                                      b.should { sh ->
                                                          sh.prefix { p ->
                                                              p.field("labels.normalized.keyword")
                                                               .value(normalized)
                                                               .boost(4.0f)
                                                          }
                                                      }
                                                  }
                                                  b.minimumShouldMatch("1")
                                              }
                                          }
                                          if (lang != null) {
                                              outerBool.should { sh ->
                                                  sh.term { t ->
                                                      t.field("labels.lang").value(FieldValue.of(lang)).boost(1.5f)
                                                  }
                                              }
                                          }
                                          outerBool
                                      }
                                  }
                                  .scoreMode(ChildScoreMode.Max)
                             }
                             }
                             root
                           }
                         }
                         fs.functions { fn ->
                             fn.fieldValueFactor { fvf ->
                                 fvf.field("boost")
                                    .factor(1.0)
                                    .modifier(FieldValueFactorModifier.None)
                                    .missing(1.0)
                             }
                         }
                         fs.boostMode(FunctionBoostMode.Multiply)
                     }
                 }
                 .size(size)
            }, SearchDoc::class.java)
        } catch (e: Exception) {
            log.warn("Ingredient search for '{}' failed on types {}: {}", q, types, e.message)
            return emptyList()
        }

        return response.hits().hits().mapNotNull { it.source() }
    }

    /** Maps one index document to a suggestion; shared with [BarcodeService] so a scan reads like a search hit. */
    internal fun toSuggestion(doc: SearchDoc, lang: String?): IngredientSuggestion? {
        val id = doc.productId ?: return null
        val preferred = doc.labels.pickPreferred(lang)
        return IngredientSuggestion(
            ingredientId = id,
            label = preferred?.text ?: id.replace("_", " "),
            lang = preferred?.lang ?: "und",
            portionG = doc.portionG,
            servingUnits = computeServingUnits(doc),
            displayUnit = doc.displayUnit,
            typicalState = doc.typicalState,
            portionMeasuredState = doc.portionMeasuredState,
            canEatRaw = doc.canEatRaw,
            canEatCooked = doc.canEatCooked,
            yieldFactors = doc.yieldFactors,
            productType = doc.productType,
            imageUrl = doc.imageUrl,
            brand = doc.brand,
            foodGroup = doc.foodGroup,
            alcoholVolPct = doc.alcoholVolPct.finite(),
            servingMode = doc.servingMode,
            unitLabels = doc.unitLabels.toLocalizedTexts(),
            states = doc.states?.mapValues { (_, v) -> StateMeta(portionG = v.portionG, densityGMl = v.densityGMl) },
        )
    }

    /**
     * Map search docs to suggestions; recipe docs additionally carry fully-populated
     * component suggestions, resolved in a single terms query on product_id. A recipe
     * whose components cannot all be resolved is dropped — the frontend could not
     * unpack it.
     */
    private fun attachRecipeComponents(
        docs: List<SearchDoc>,
        lang: String?,
    ): List<IngredientSuggestion> {
        val componentIds = docs
            .filter { it.productType == "recipe" }
            .flatMap { it.components.orEmpty() }
            .mapNotNull { it.ingredientId }
            .distinct()
        val componentDocs = findByProductIds(componentIds)

        return docs.mapNotNull { doc ->
            val suggestion = toSuggestion(doc, lang) ?: return@mapNotNull null
            if (doc.productType != "recipe") return@mapNotNull suggestion
            val components = doc.components.orEmpty().map { c ->
                val ingredientDoc = componentDocs[c.ingredientId] ?: run {
                    log.warn("Recipe '{}' component '{}' not found in index — dropping recipe",
                        suggestion.ingredientId, c.ingredientId)
                    return@mapNotNull null
                }
                RecipeComponent(
                    weightG = c.weightG ?: return@mapNotNull null,
                    cookingMethod = c.cookingMethod ?: return@mapNotNull null,
                    ingredient = toSuggestion(ingredientDoc, lang) ?: return@mapNotNull null,
                )
            }
            if (components.isEmpty()) null else suggestion.copy(recipeComponents = components)
        }
    }

    private fun findByProductIds(productIds: List<String>): Map<String, SearchDoc> {
        if (productIds.isEmpty()) return emptyMap()
        return try {
            val response = esClient.search({ s ->
                s.index(INDEX_NAME)
                 .query { q ->
                     q.terms { t ->
                         t.field("product_id")
                          .terms { v -> v.value(productIds.map { FieldValue.of(it) }) }
                     }
                 }
                 .size(productIds.size)
            }, SearchDoc::class.java)
            response.hits().hits()
                .mapNotNull { it.source() }
                .filter { it.productType == "ingredient" }
                .associateBy { it.productId ?: "" }
        } catch (e: Exception) {
            log.warn("findByProductIds failed for {} ids: {}", productIds.size, e.message)
            emptyMap()
        }
    }

    /**
     * Look up a product by product_id and return its nutrient profile.
     * Returns null if the product is not found or has no nutrient data.
     */
    fun lookupProfile(productId: String): MlRawProfile? {
        val doc = findByProductId(productId) ?: return null
        return MlRawProfile(
            energy_kcal          = doc.energyKcal,
            water_g              = doc.waterG,
            protein_g            = doc.proteinG,
            fat_g                = doc.fatG,
            carbohydrates_g      = doc.carbohydratesG,
            sugars_g             = doc.sugarsG,
            fiber_g              = doc.fiberG,
            calcium_mg           = doc.calciumMg,
            iron_mg              = doc.ironMg,
            magnesium_mg         = doc.magnesiumMg,
            sodium_mg            = doc.sodiumMg,
            vitamin_c_mg         = doc.vitaminCMg,
            saturated_fat_g      = doc.saturatedFatG,
            monounsaturated_fat_g = doc.monounsaturatedFatG,
            polyunsaturated_fat_g = doc.polyunsaturatedFatG,
            cholesterol_mg       = doc.cholesterolMg,
            potassium_mg         = doc.potassiumMg,
            phosphorus_mg        = doc.phosphorusMg,
            zinc_mg              = doc.zincMg,
            vitamin_a_ug         = doc.vitaminAUg,
            vitamin_d_ug         = doc.vitaminDUg,
            vitamin_b6_mg        = doc.vitaminB6Mg,
            vitamin_b12_ug       = doc.vitaminB12Ug,
            niacin_mg            = doc.niacinMg,
            alcohol_g            = doc.alcoholG,
            food_group           = doc.foodGroup ?: "other",
        )
    }

    /** Look up a product document by product_id (for BarcodeService and direct lookups). */
    internal fun lookupDocument(productId: String): SearchDoc? = findByProductId(productId)

    /**
     * The same document, but an Elasticsearch failure is thrown instead of read as "no such
     * product": a caller that weighs a food must tell the two apart.
     */
    internal fun fetchDocument(productId: String): SearchDoc? {
        val response = esClient.search({ s ->
            s.index(INDEX_NAME)
             .query { q -> q.term { t -> t.field("product_id").value(FieldValue.of(productId)) } }
             .size(1)
        }, SearchDoc::class.java)
        return response.hits().hits().firstOrNull()?.source()
    }

    /**
     * Density (g/ml) of [ingredientId] in the state its quantity was measured in, from Knowledge.
     * Null when the knowledge base gives none: callers must not invent one.
     */
    fun densityFor(ingredientId: String, measuredState: String?): Double? =
        lookupDocument(ingredientId)?.densityFor(measuredState)

    /**
     * Full reference detail for one ingredient — the current known values a client shows
     * alongside a correction form. Null when [id] is not in the index.
     */
    fun detail(id: String, lang: String? = null): IngredientDetailResponse? = findByProductId(id)?.let { doc ->
        // A recipe that lost a component has no suggestion: its detail is still served, without components.
        toDetail(id, doc, attachRecipeComponents(listOf(doc), lang).firstOrNull())
    }

    /**
     * Maps one search document to its detail response. Pulled apart from [detail] so the mapping
     * — the part worth pinning — is testable without an Elasticsearch client, the same split
     * [computeServingUnits] already uses.
     */
    internal fun toDetail(
        id: String,
        doc: SearchDoc,
        suggestion: IngredientSuggestion? = null,
    ): IngredientDetailResponse {
        // Through the search's own mapping, so a food reads the same by id as in a search.
        val asSearched = (suggestion ?: toSuggestion(doc.copy(productId = doc.productId ?: id), null))?.toResponse(null)
        // Grouped by whatever lang values are actually present — not an fr/en allowlist — so a
        // third language surfaces here the day the knowledge base has one, with no code change.
        // Plurals are indexed to be searched, not shown.
        val labelsByLang = doc.labels.orEmpty().filter { it.lang != null && it.kind != "plural" }.groupBy { it.lang!! }
        val names = labelsByLang.mapNotNull { (lang, entries) ->
            entries.firstOrNull()?.text?.let { LocalizedText(lang, it) }
        }
        val aliases = labelsByLang.flatMap { (lang, entries) ->
            entries.drop(1).mapNotNull { it.text }.map { LocalizedText(lang, it) }
        }
        val hasNutrition =
            listOf(doc.energyKcal, doc.proteinG, doc.fatG, doc.carbohydratesG, doc.fiberG).any { it != null }
        return IngredientDetailResponse(
            ingredientId = doc.productId ?: id,
            names = names,
            aliases = aliases,
            foodGroup = doc.foodGroup,
            referenceWeightG = doc.portionG,
            displayUnit = doc.displayUnit,
            servingUnits = computeServingUnits(doc),
            canEatRaw = doc.canEatRaw,
            canEatCooked = doc.canEatCooked,
            typicalState = doc.typicalState,
            referenceNutrition = if (hasNutrition) {
                ReferenceNutritionResponse(
                    energyKcal = doc.energyKcal,
                    proteinG = doc.proteinG,
                    fatG = doc.fatG,
                    carbohydratesG = doc.carbohydratesG,
                    fiberG = doc.fiberG,
                )
            } else {
                null
            },
            servingG = asSearched?.servingG,
            portionMeasuredState = asSearched?.portionMeasuredState,
            yieldFactors = asSearched?.yieldFactors,
            servingMode = asSearched?.servingMode,
            unitLabels = asSearched?.unitLabels.orEmpty(),
            brand = asSearched?.brand,
            productType = asSearched?.productType,
            imageUrl = asSearched?.imageUrl,
            recipeComponents = asSearched?.recipeComponents,
        )
    }

    private fun findByProductId(productId: String): SearchDoc? {
        return try {
            fetchDocument(productId)
        } catch (e: Exception) {
            log.warn("findByProductId failed for '{}': {}", productId, e.message)
            null
        }
    }

    /** The pieces of a query to search, and how many foods the query names. */
    private data class Segmentation(val terms: List<String>, val termCount: Int)

    /**
     * Split a free-text query into individual ingredient phrases.
     *
     * Commas and semicolons are explicit separators. A space may separate two foods or belong to
     * one name, and only the catalogue can tell: from left to right, the longest run of words that
     * is a catalogue name is one piece, and a word that starts none is a piece of its own.
     */
    private fun segment(query: String): Segmentation {
        val isSeparated = query.contains(SEPARATORS)
        val words = if (isSeparated) {
            query.split(SEPARATORS).map { it.trim() }.filter { it.isNotEmpty() }
        } else {
            query.split(WHITESPACE)
        }
        if (words.size <= 1) return Segmentation(words.ifEmpty { listOf(query) }, 1)

        val longestRun = if (isSeparated) 1 else MAX_NAME_WORDS
        val phrases = words.indices.flatMap { start -> words.runsFrom(start, longestRun) }
        val names = catalogueNames(phrases.map(::normalizeLabel).filter { it.isNotEmpty() }.toSet())

        val terms = mutableListOf<String>()
        var knownCount = 0
        var i = 0
        while (i < words.size) {
            val name = words.runsFrom(i, longestRun).lastOrNull { normalizeLabel(it) in names }
            if (name != null) knownCount++
            val term = name ?: words[i]
            terms += term
            i += if (isSeparated) 1 else term.split(" ").size
        }
        return Segmentation(terms, if (knownCount >= 2) terms.size else 1)
    }

    /** The phrases of 1 to [longest] words that start at [start], shortest first. */
    private fun List<String>.runsFrom(start: Int, longest: Int): List<String> =
        (start + 1..minOf(start + longest, size)).map { end -> subList(start, end).joinToString(" ") }

    /**
     * Which of these normalized [phrases] are the name, plural or alias of an ingredient or a
     * recipe, in any language. Open Food Facts names do not count: a product called "Chicken Rice"
     * must not turn two foods into one.
     */
    internal fun catalogueNames(phrases: Set<String>): Set<String> {
        if (phrases.isEmpty()) return emptySet()
        return try {
            val response = esClient.search({ s ->
                s.index(INDEX_NAME)
                 .query { q ->
                     q.bool { b ->
                         b.filter { f -> f.terms { t -> t.field("product_type").terms { v -> v.value(CURATED_TYPES.map(FieldValue::of)) } } }
                         b.filter { f ->
                             f.nested { n ->
                                 n.path("labels").query { lq ->
                                     lq.terms { t ->
                                         t.field("labels.normalized.keyword").terms { v -> v.value(phrases.map(FieldValue::of)) }
                                     }
                                 }
                             }
                         }
                     }
                 }
                 .source { src -> src.filter { f -> f.includes("labels") } }
                 .size(MAX_NAMED_DOCUMENTS)
            }, SearchDoc::class.java)
            response.hits().hits()
                .flatMap { it.source()?.labels.orEmpty() }
                .mapNotNull { label -> label.text?.let(::normalizeLabel) }
                .filterTo(mutableSetOf()) { it in phrases }
        } catch (e: Exception) {
            log.warn("Catalogue name lookup failed for {} phrases: {}", phrases.size, e.message)
            emptySet()
        }
    }

    internal fun computeServingUnits(doc: SearchDoc): List<ServingUnit> {
        val units = mutableListOf<ServingUnit>()
        val unitLabels = doc.unitLabels.toLocalizedTexts()
        if (doc.servingMode == "item" && unitLabels.isNotEmpty() && doc.portionG != null) {
            units += ServingUnit(unit = "item", labels = unitLabels, volumeMl = 0.0, grams = doc.portionG)
        }
        // A cup weighs what the food weighs in the state its portion is measured in.
        val density = doc.densityFor(doc.portionMeasuredState)
        if (density != null && !doc.servingUnitTypes.isNullOrEmpty()) {
            doc.servingUnitTypes.forEach { unit ->
                val volume = doc.servingUnitVolumesMl?.get(unit) ?: return@forEach
                units += ServingUnit(
                    unit = unit,
                    labels = UNIT_LABELS[unit] ?: listOf(LocalizedText("und", unit)),
                    volumeMl = volume,
                    grams = Math.round(volume * density * 100.0) / 100.0,
                )
            }
        }
        val packageMl = doc.packageSizeMl
        val packageG = doc.packageSizeG
        // Gating on packageMl alone used to mean a solid product's whole-package weight never
        // surfaced, even once package_size_g held the right value: the vast majority of OFF
        // products are grams-quantified and packageMl is null for every one of them.
        if ((packageMl != null && packageMl > 0) || (packageG != null && packageG > 0)) {
            units += ServingUnit(
                unit     = "package",
                labels   = unitLabels.ifEmpty { DEFAULT_PACKAGE_LABELS },
                volumeMl = packageMl ?: 0.0,
                grams    = packageG ?: packageMl ?: 0.0,
            )
        }
        // The manufacturer's declared per-serving weight — what gives a multi-slice product like a
        // pizza or a tart a real "1 part" shortcut, distinct from the whole-package one above.
        val servingG = doc.servingSizeG
        if (servingG != null && servingG > 0) {
            units += ServingUnit(
                unit     = "serving",
                labels   = unitLabels.ifEmpty { DEFAULT_SERVING_LABELS },
                volumeMl = 0.0,
                grams    = servingG,
            )
        }
        return units
    }

    companion object {
        private const val INDEX_NAME = "product_search"

        /** Every language's analysed copy of the labels, each searched with its own analyzer. */
        private const val ANALYZED_LABELS = "labels.analyzed.*"

        private val SEPARATORS = Regex("[,;]+")
        private val WHITESPACE = Regex("\\s+")

        /** Longest run of words looked up as one name; the longest catalogue name has 8. */
        private const val MAX_NAME_WORDS = 8

        /** A label names one food, so this only bounds the answer to a very long query. */
        private const val MAX_NAMED_DOCUMENTS = 200

        /**
         * The two source families [searchSingle] queries separately. Values are the `product_type`
         * keyword emitted by `pocket-nutrition-ingest/pipeline/index_search.py`; the vocabulary is
         * closed and holds exactly these three. Recipes ride with ingredients because both are
         * curated knowledge and both are what someone logging a meal usually means.
         */
        private val CURATED_TYPES = listOf("ingredient", "recipe")
        private val PRODUCT_TYPES = listOf("off_product")

        /**
         * Window slice reserved for branded products: a fifth of the requested limit, never fewer
         * than [MIN_PRODUCT_SLOTS]. Small enough that a generic search reads as a list of foods
         * rather than a supermarket shelf, large enough that scanning for a specific packaged item
         * still works.
         */
        private const val PRODUCT_SLOT_DIVISOR = 5
        private const val MIN_PRODUCT_SLOTS = 2

        private val UNIT_LABELS: Map<String, List<LocalizedText>> = mapOf(
            "pinch"         to listOf(LocalizedText("fr", "pincée"), LocalizedText("en", "pinch")),
            "teaspoon"      to listOf(LocalizedText("fr", "c.à.c."), LocalizedText("en", "tsp")),
            "tablespoon"    to listOf(LocalizedText("fr", "c.à.s."), LocalizedText("en", "tbsp")),
            "cup"           to listOf(LocalizedText("fr", "tasse"), LocalizedText("en", "cup")),
            "handful"       to listOf(LocalizedText("fr", "poignée"), LocalizedText("en", "handful")),
            "small_handful" to listOf(LocalizedText("fr", "petite poignée"), LocalizedText("en", "small handful")),
            "leaf_handful"  to listOf(LocalizedText("fr", "poignée de feuilles"), LocalizedText("en", "handful of leaves")),
            "glass"         to listOf(LocalizedText("fr", "verre"), LocalizedText("en", "glass")),
            "shot"          to listOf(LocalizedText("fr", "dose"), LocalizedText("en", "shot")),
            "bowl"          to listOf(LocalizedText("fr", "bol"), LocalizedText("en", "bowl")),
            "scoop"         to listOf(LocalizedText("fr", "mesurette"), LocalizedText("en", "scoop")),
        )

        /** Fallback when a package has no knowledge-base unit label at all. */
        private val DEFAULT_PACKAGE_LABELS = listOf(LocalizedText("fr", "unité"), LocalizedText("en", "unit"))

        /** Fallback when a manufacturer serving has no knowledge-base unit label at all. */
        private val DEFAULT_SERVING_LABELS = listOf(LocalizedText("fr", "part"), LocalizedText("en", "serving"))
    }
}
