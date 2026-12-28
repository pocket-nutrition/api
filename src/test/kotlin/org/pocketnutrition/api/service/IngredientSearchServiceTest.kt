package org.pocketnutrition.api.service

import co.elastic.clients.elasticsearch.ElasticsearchClient
import co.elastic.clients.elasticsearch._types.query_dsl.BoolQuery
import co.elastic.clients.elasticsearch.core.SearchRequest
import co.elastic.clients.elasticsearch.core.SearchResponse
import co.elastic.clients.elasticsearch.core.search.HitsMetadata
import co.elastic.clients.util.ObjectBuilder
import org.pocketnutrition.api.dto.IngredientSuggestion
import org.pocketnutrition.api.dto.LocalizedText
import org.pocketnutrition.api.dto.ReferenceNutritionResponse
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.Mock
import org.mockito.Mockito
import org.mockito.Mockito.doReturn
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.eq
import java.util.function.Function
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@ExtendWith(MockitoExtension::class)
class IngredientSearchServiceTest {

    @Mock
    private lateinit var esClient: ElasticsearchClient

    private lateinit var service: IngredientSearchService

    @BeforeEach
    fun setup() {
        service = Mockito.spy(IngredientSearchService(esClient))
    }

    private fun suggestion(id: String, label: String = id.replace("_", " ")) =
        IngredientSuggestion(ingredientId = id, label = label, lang = "fr")

    /** The catalogue names the segmentation finds among the phrases it asks about. */
    private fun stubCatalogue(vararg names: String) {
        doReturn(names.toSet()).`when`(service).catalogueNames(any())
    }

    private fun stubSearchSingle(vararg cases: Pair<String, List<IngredientSuggestion>>) {
        for ((q, results) in cases) {
            doReturn(results).`when`(service).searchSingle(eq(q), any(), any())
        }
    }

    @Test
    fun `single word returns matches in score order`() {
        stubSearchSingle("raisin" to listOf(suggestion("raisin"), suggestion("raisin_sec", "Raisin sec")))

        val result = service.search("raisin", "fr", 10)

        assertEquals(1, result.termCount)
        assertEquals(listOf("raisin", "raisin_sec"), result.results.map { it.ingredientId })
    }

    @Test
    fun `partial multi-word query tries full phrase first — raisin-s surfaces raisin-sec`() {
        // segment("raisin s") → ["raisin", "s"]
        // search() prepends full query → searchSingle called with "raisin s", then "raisin", then "s"
        stubSearchSingle(
            "raisin s" to listOf(suggestion("raisin_sec", "Raisin sec")),
            "raisin"   to listOf(suggestion("raisin")),
            "s"        to listOf(suggestion("sel", "Sel")),
        )

        val result = service.search("raisin s", "fr", 10)

        assertEquals("raisin_sec", result.results[0].ingredientId)
    }

    @Test
    fun `an exact product match for the full phrase is pinned ahead of unrelated per-word matches`() {
        // Regression: segment("pizza reine") -> ["pizza", "reine"], no curated ingredient/recipe
        // is named the whole phrase. The per-word fallback then fuzzy/prefix-matched "pâte à pizza"
        // for "pizza" and "reine-claude" (a plum variety) for "reine" — each some sub-search's own
        // top-1 result, which the old top-1-of-every-subsearch rule let reach the front of the list
        // ahead of the actual "Pizza Reine" OFF product, which is unambiguously what was typed.
        val pizzaReine = IngredientSuggestion(
            ingredientId = "off:pizza_reine",
            label = "Pizza Reine",
            lang = "fr",
            productType = "off_product",
        )
        stubSearchSingle(
            "pizza reine" to listOf(suggestion("pate_a_pizza", "Pâte à pizza"), pizzaReine),
            "pizza" to listOf(suggestion("pate_a_pizza", "Pâte à pizza")),
            "reine" to listOf(suggestion("reine_claude", "Reine-claude")),
        )

        val result = service.search("pizza reine", "fr", 10)

        assertEquals("off:pizza_reine", result.results[0].ingredientId)
    }

    @Test
    fun `a product whose label carries the phrase plus a suffix still counts as an exact phrase match`() {
        // "Pizza Reine 400g" or "Pizza Reine Well&Fit" — the OFF name is rarely just the bare dish
        // name. A word-boundary prefix ("pizza reine " + anything) is still unambiguous; a product
        // named e.g. "Pizza Reine-Marguerite" (no boundary) would not match, which is the point of
        // requiring the boundary rather than a bare `startsWith`.
        val pizzaReineWithSuffix = IngredientSuggestion(
            ingredientId = "off:pizza_reine_400g",
            label = "Pizza Reine 400g",
            lang = "fr",
            productType = "off_product",
        )
        stubSearchSingle(
            "pizza reine" to listOf(suggestion("pate_a_pizza", "Pâte à pizza"), pizzaReineWithSuffix),
            "pizza" to listOf(suggestion("pate_a_pizza", "Pâte à pizza")),
            "reine" to listOf(suggestion("reine_claude", "Reine-claude")),
        )

        val result = service.search("pizza reine", "fr", 10)

        assertEquals("off:pizza_reine_400g", result.results[0].ingredientId)
    }

    @Test
    fun `comma-separated query does not prepend full phrase — each ingredient searched independently`() {
        // Commas are explicit separators — "raisin, pomme" must not try "raisin, pomme" as a phrase.
        stubSearchSingle(
            "raisin" to listOf(suggestion("raisin")),
            "pomme"  to listOf(suggestion("pomme")),
        )
        stubCatalogue("raisin", "pomme")

        val result = service.search("raisin, pomme", "fr", 10)

        assertEquals(2, result.termCount)
        assertEquals("raisin", result.results[0].ingredientId)
        assertEquals("pomme", result.results[1].ingredientId)
    }

    // --- Several foods in one query -----------------------------------

    @Test
    fun `each catalogue name of a query gets its own row, in any word order`() {
        stubCatalogue("rice", "chicken", "broccoli")
        doReturn(emptyList<IngredientSuggestion>()).`when`(service).searchSingle(any(), any(), any())
        stubSearchSingle(
            "rice" to listOf(suggestion("rice_white")),
            "chicken" to listOf(suggestion("chicken")),
            "broccoli" to listOf(suggestion("broccoli")),
        )

        for (query in listOf("rice chicken broccoli", "chicken broccoli rice", "broccoli rice chicken")) {
            val result = service.search(query, "en", 10)

            assertEquals(3, result.termCount, query)
            assertEquals(setOf("rice_white", "chicken", "broccoli"), result.results.map { it.ingredientId }.toSet())
        }
    }

    @Test
    fun `a phrase that is one catalogue name is searched once`() {
        stubCatalogue("yaourt", "yaourt grec")
        stubSearchSingle("yaourt grec" to listOf(suggestion("greek_yogurt")))

        val result = service.search("yaourt grec", "fr", 10)

        assertEquals(1, result.termCount)
        assertEquals(listOf("greek_yogurt"), result.results.map { it.ingredientId })
        Mockito.verify(service, Mockito.times(1)).searchSingle(any(), any(), any())
    }

    @Test
    fun `the longest catalogue name wins, compared without accents or case`() {
        stubCatalogue("pomme", "pomme de terre", "pates")
        doReturn(emptyList<IngredientSuggestion>()).`when`(service).searchSingle(any(), any(), any())

        val result = service.search("Pomme de Terre pâtes", "fr", 10)

        assertEquals(2, result.termCount)
        Mockito.verify(service).searchSingle("Pomme de Terre", "fr", 10)
        Mockito.verify(service).searchSingle("pâtes", "fr", 10)
    }

    @Test
    fun `unknown words are searched but do not count as foods`() {
        stubCatalogue("rice")
        doReturn(emptyList<IngredientSuggestion>()).`when`(service).searchSingle(any(), any(), any())

        val result = service.search("rice zzz", "en", 10)

        assertEquals(1, result.termCount)
        Mockito.verify(service).searchSingle("rice zzz", "en", 10)
        Mockito.verify(service).searchSingle("rice", "en", 10)
        Mockito.verify(service).searchSingle("zzz", "en", 10)
    }

    @Test
    fun `one request asks the catalogue about every phrase, ingredients and recipes only`() {
        stubIndexWith("""{"labels":[{"lang":"en","text":"Rice"},{"lang":"en","text":"white rice"}]}""")

        val known = service.catalogueNames(setOf("chicken", "rice", "chicken rice"))

        assertEquals(setOf("rice"), known)
        val captor = argumentCaptor<Function<SearchRequest.Builder, ObjectBuilder<SearchRequest>>>()
        Mockito.verify(esClient, Mockito.times(1)).search(captor.capture(), eq(SearchDoc::class.java))
        val filters = captor.firstValue.apply(SearchRequest.Builder()).build().query()!!.bool().filter()
        assertEquals(
            listOf("ingredient", "recipe"),
            filters.single { it.isTerms }.terms().terms().value().map { it.stringValue() },
        )
        assertEquals(
            setOf("chicken", "rice", "chicken rice"),
            filters.single { it.isNested }.nested().query().terms().terms().value().map { it.stringValue() }.toSet(),
        )
    }

    @Test
    fun `an unreachable index knows no name`() {
        Mockito.doThrow(RuntimeException("down")).`when`(esClient)
            .search(any<Function<SearchRequest.Builder, ObjectBuilder<SearchRequest>>>(), eq(SearchDoc::class.java))

        assertEquals(emptySet(), service.catalogueNames(setOf("rice")))
    }

    @Test
    fun `duplicate results across search terms are deduplicated`() {
        // All three searchSingle calls return the same ingredient → appears only once.
        stubSearchSingle(
            "raisin s" to listOf(suggestion("raisin_sec", "Raisin sec")),
            "raisin"   to listOf(suggestion("raisin_sec", "Raisin sec")),
            "s"        to listOf(suggestion("raisin_sec", "Raisin sec")),
        )

        val result = service.search("raisin s", "fr", 10)

        assertEquals(1, result.results.size)
        assertEquals("raisin_sec", result.results[0].ingredientId)
    }

    @Test
    fun `es failure in searchSingle returns empty list without crashing`() {
        doReturn(emptyList<IngredientSuggestion>()).`when`(service).searchSingle(any(), any(), any())

        val result = service.search("raisin", "fr", 10)

        assertEquals(emptyList(), result.results)
    }

    // --- Elasticsearch query shape -------------------------------------------------------------
    // The tests above stub searchSingle, so the query handed to Elasticsearch was never asserted.
    // These run the real method against a mocked client and inspect the request that comes out.

    /**
     * Run the real searchSingle and return every SearchRequest it built.
     *
     * There are two now — one per source family — so order matters: curated first, products second,
     * matching the call order in searchSingle.
     */
    private fun captureRequests(q: String, lang: String?): List<SearchRequest> {
        @Suppress("UNCHECKED_CAST")
        val response = Mockito.mock(SearchResponse::class.java) as SearchResponse<SearchDoc>
        @Suppress("UNCHECKED_CAST")
        val hits = Mockito.mock(HitsMetadata::class.java) as HitsMetadata<SearchDoc>
        doReturn(hits).`when`(response).hits()

        val captor = argumentCaptor<Function<SearchRequest.Builder, ObjectBuilder<SearchRequest>>>()
        doReturn(response).`when`(esClient).search(captor.capture(), eq(SearchDoc::class.java))

        service.searchSingle(q, lang, 10)

        return captor.allValues.map { it.apply(SearchRequest.Builder()).build() }
    }

    /** The curated query — the first of the two. */
    private fun captureRequest(q: String, lang: String?): SearchRequest = captureRequests(q, lang).first()

    /**
     * The bool query nested under function_score → bool → must[0] → nested(labels).
     *
     * The extra `bool` is the product_type filter wrapper added when searchSingle split into one
     * query per source family; the textual block itself is unchanged.
     */
    private fun SearchRequest.labelsBool(): BoolQuery =
        query()!!.functionScore().query()!!.bool().must()[0].nested().query().bool()

    /** The `product_type` values this request is restricted to. */
    private fun SearchRequest.productTypeFilter(): List<String> =
        query()!!.functionScore().query()!!.bool().filter()
            .single { it.isTerms && it.terms().field() == "product_type" }
            .terms().terms().value().map { it.stringValue() }

    @Test
    fun `a textual clause must match — the language clause cannot match on its own`() {
        // Regression: labels.lang used to sit in the same should-list as the textual clauses with
        // minimum_should_match 1, so `?q=<anything>&lang=fr` matched every French-labelled document
        // and ranked the whole catalogue by the `boost` field alone — recipes (boost 1.5) first.
        val bool = captureRequest("concombre", "fr").labelsBool()

        // Matching is governed by the mandatory textual block, not by should clauses.
        assertNull(bool.minimumShouldMatch())
        assertEquals(1, bool.must().size)

        val textual = bool.must()[0].bool()
        assertEquals("1", textual.minimumShouldMatch())
        assertEquals(4, textual.should().size)
        assertTrue(
            textual.should().none { it.isTerm && it.term().field() == "labels.lang" },
            "labels.lang must not be one of the clauses that can satisfy the match",
        )

        // Language stays as a sibling should — score-only tie-breaker.
        assertEquals(1, bool.should().size)
        assertEquals("labels.lang", bool.should()[0].term().field())
        assertEquals("fr", bool.should()[0].term().value().stringValue())
    }

    @Test
    fun `the exact and prefix clauses compare with the form ingest indexes`() {
        // Ingest stores "pates" for "Pâtes", so the typed accents must go too.
        listOf("Pâtes", "pates", " PÂTES ").forEach { typed ->
            Mockito.reset(esClient)
            val textual = captureRequest(typed, "fr").labelsBool().must()[0].bool().should()

            assertEquals("pates", textual.single { it.isTerm }.term().value().stringValue())
            assertEquals("pates", textual.single { it.isPrefix }.prefix().value())
        }
    }

    @Test
    fun `a query with no Latin letter has neither an exact nor a prefix clause`() {
        // Its normalized form is empty, and an empty prefix matches every document.
        val textual = captureRequest("葡萄", "fr").labelsBool().must()[0].bool().should()

        assertEquals(2, textual.size)
        assertTrue(textual.all { it.isMultiMatch })
    }

    @Test
    fun `labels are searched with the analyzer of their own language`() {
        // One analysed field per language, so a German name is read with German rules.
        val textual = captureRequest("Äpfel", "de").labelsBool().must()[0].bool()

        val fields = textual.should().filter { it.isMultiMatch }.map { it.multiMatch().fields() }

        assertEquals(listOf(listOf("labels.analyzed.*"), listOf("labels.analyzed.*^2", "labels.normalized^3")), fields)
    }

    @Test
    fun `an ingredient without energy is never offered`() {
        // A curated ingredient whose rows give no energy stays in the index so that
        // its name still resolves (to "unavailable"), but a search must not suggest it.
        captureRequests("chlorella", "en").forEach { request ->
            val excluded = request.query()!!.functionScore().query()!!.bool().mustNot().single().bool()

            val type = excluded.filter().single().term()
            assertEquals("product_type", type.field())
            assertEquals("ingredient", type.value().stringValue())
            assertEquals("energy_kcal", excluded.mustNot().single().exists().field())
        }
    }

    @Test
    fun `without lang the query keeps the same mandatory textual block and no should clause`() {
        val bool = captureRequest("concombre", null).labelsBool()

        assertEquals(1, bool.must().size)
        assertEquals(4, bool.must()[0].bool().should().size)
        assertEquals("1", bool.must()[0].bool().minimumShouldMatch())
        assertTrue(bool.should().isEmpty())
    }

    @Test
    fun `one query per source family, each filtered to its own product types`() {
        // Curated and products are queried separately because a single ranked query cannot work:
        // the term/prefix boosts reward labels equal to the query, French curated names put the head
        // noun last ("blanc de poulet"), and OFF is full of products named the bare food word. The
        // live index returned 1 curated ingredient and 29 identically-labelled products for
        // `?q=poulet` while the knowledge base holds 67 distinct chicken ingredients.
        val requests = captureRequests("poulet", "fr")

        assertEquals(2, requests.size, "expected one query for curated and one for products")
        assertEquals(listOf("ingredient", "recipe"), requests[0].productTypeFilter())
        assertEquals(listOf("off_product"), requests[1].productTypeFilter())
    }

    @Test
    fun `the product type constraint is a filter, so it cannot influence the score`() {
        val root = captureRequest("poulet", "fr").query()!!.functionScore().query()!!.bool()

        assertEquals(1, root.filter().size)
        assertEquals("product_type", root.filter()[0].terms().field())
        // A `must` here would let the constraint contribute to relevance ranking.
        assertTrue(root.must().none { it.isTerms })
    }

    // --- Window composition --------------------------------------------------------------------
    // composeWindow is the quota rule that keeps products from taking the whole result list. It is
    // pure, so it is asserted directly rather than through a mocked client.

    @Test
    fun `products are capped at a fifth of the window so curated results lead`() {
        val curated = (1..30).map { "i$it" }
        val products = (1..30).map { "p$it" }

        val window = service.composeWindow(curated, products, 30)

        assertEquals(30, window.size)
        assertEquals(24, window.count { it.startsWith("i") })
        assertEquals(6, window.count { it.startsWith("p") })
        // Curated first — a person logging a meal usually means the food, not a packaged product.
        assertEquals("i1", window.first())
        assertEquals(24, window.indexOfFirst { it.startsWith("p") })
    }

    @Test
    fun `a query matching only products fills the whole window with them`() {
        // "coca", "nutella" — the curated catalogue has nothing, and the searcher should not be
        // punished with a two-row list.
        val window = service.composeWindow(emptyList(), (1..30).map { "p$it" }, 30)

        assertEquals(30, window.size)
    }

    @Test
    fun `a query matching only curated entries fills the whole window with them`() {
        val window = service.composeWindow((1..30).map { "i$it" }, emptyList(), 30)

        assertEquals(30, window.size)
    }

    @Test
    fun `products absorb the slack when curated matches are few`() {
        // Two curated matches must not leave 28 slots empty.
        val window = service.composeWindow(listOf("i1", "i2"), (1..30).map { "p$it" }, 30)

        assertEquals(30, window.size)
        assertEquals(listOf("i1", "i2"), window.take(2))
    }

    @Test
    fun `the reserved product slice never drops below the floor at small limits`() {
        // limit/5 would give 1 at limit 5 and 0 at limit 4; the floor keeps products reachable.
        val curated = (1..10).map { "i$it" }
        val products = (1..10).map { "p$it" }

        assertEquals(2, service.composeWindow(curated, products, 5).count { it.startsWith("p") })
        assertEquals(2, service.composeWindow(curated, products, 4).count { it.startsWith("p") })
        assertEquals(2, service.composeWindow(curated, products, 2).count { it.startsWith("p") })
    }

    @Test
    fun `a non-positive limit yields nothing rather than throwing`() {
        assertEquals(emptyList(), service.composeWindow(listOf("i1"), listOf("p1"), 0))
        assertEquals(emptyList(), service.composeWindow(listOf("i1"), listOf("p1"), -1))
    }

    // --- computeServingUnits ---------------------------------------------------------------------
    // The "package" unit is the whole-product shortcut (a yogurt pot, a soda bottle); "serving" is
    // the manufacturer's declared per-serving weight (a pizza slice, a tart wedge) — distinct
    // concepts, both derived from OFF fields the ingest pipeline parses independently.

    @Test
    fun `volume units use the density of the state the portion is measured in`() {
        val doc = SearchDoc(
            servingUnitTypes = listOf("cup"),
            servingUnitVolumesMl = mapOf("cup" to 240.0),
            portionMeasuredState = "cooked",
            states = mapOf(
                "raw" to StateMetaDoc(densityGMl = 0.85),
                "cooked" to StateMetaDoc(densityGMl = 0.7),
            ),
        )

        val cup = service.computeServingUnits(doc).single { it.unit == "cup" }

        assertEquals(Math.round(cup.volumeMl * 0.7 * 100.0) / 100.0, cup.grams)
    }

    @Test
    fun `a handful of leaves is a 250 ml unit labelled in both languages`() {
        val doc = SearchDoc(
            servingUnitTypes = listOf("leaf_handful"),
            servingUnitVolumesMl = mapOf("leaf_handful" to 250.0),
            states = mapOf("raw" to StateMetaDoc(densityGMl = 0.12)),
        )

        val unit = service.computeServingUnits(doc).single { it.unit == "leaf_handful" }

        assertEquals(250.0, unit.volumeMl)
        assertEquals(30.0, unit.grams)
        assertEquals(
            listOf("poignée de feuilles", "handful of leaves"),
            unit.labels.map { it.text },
        )
    }

    @Test
    fun `the volume of a unit is the one of the index, in the order of the ingredient's units`() {
        val doc = SearchDoc(
            servingUnitTypes = listOf("tablespoon", "cup"),
            // Not the usual volumes: the answer must follow the index, not a constant.
            servingUnitVolumesMl = mapOf("cup" to 250.0, "tablespoon" to 20.0),
            densityGMl = 0.5,
        )

        val units = service.computeServingUnits(doc)

        assertEquals(listOf("tablespoon", "cup"), units.map { it.unit })
        assertEquals(listOf(20.0, 250.0), units.map { it.volumeMl })
        assertEquals(listOf(10.0, 125.0), units.map { it.grams })
    }

    @Test
    fun `a unit without a volume in the index is not offered`() {
        val doc = SearchDoc(
            servingUnitTypes = listOf("cup", "tablespoon"),
            servingUnitVolumesMl = mapOf("cup" to 240.0),
            densityGMl = 1.0,
        )

        assertEquals(listOf("cup"), service.computeServingUnits(doc).map { it.unit })
        assertTrue(service.computeServingUnits(doc.copy(servingUnitVolumesMl = null)).isEmpty())
    }

    @Test
    fun `no volume unit when the measured state has no density`() {
        val doc = SearchDoc(
            servingUnitTypes = listOf("cup"),
            servingUnitVolumesMl = mapOf("cup" to 240.0),
            portionMeasuredState = "cooked",
            states = mapOf("raw" to StateMetaDoc(densityGMl = 0.85)),
        )

        assertTrue(service.computeServingUnits(doc).none { it.unit == "cup" })
    }

    @Test
    fun `a gram-quantified product gets a package unit — not gated on packageMl`() {
        // Regression: this used to be gated on packageSizeMl alone, so a solid product (the common
        // case — package_size_ml is null for every one of them) never got a package unit at all,
        // even once package_size_g held the right value.
        val doc = SearchDoc(packageSizeG = 125.0)

        val units = service.computeServingUnits(doc)

        val pkg = units.single { it.unit == "package" }
        assertEquals(125.0, pkg.grams)
        assertEquals(0.0, pkg.volumeMl)
        assertEquals("unité", pkg.labels.first { it.lang == "fr" }.text)
    }

    @Test
    fun `a millilitre-quantified product gets a package unit sized from packageMl`() {
        val doc = SearchDoc(packageSizeMl = 500.0)

        val pkg = service.computeServingUnits(doc).single { it.unit == "package" }

        assertEquals(500.0, pkg.volumeMl)
        assertEquals(500.0, pkg.grams)
    }

    @Test
    fun `no package unit when neither package size is known`() {
        val units = service.computeServingUnits(SearchDoc())

        assertTrue(units.none { it.unit == "package" })
    }

    @Test
    fun `a product with a declared serving size gets a serving unit`() {
        // The pizza-slice / tart-wedge case: the manufacturer's own per-serving weight, not derived
        // from the package total.
        val doc = SearchDoc(servingSizeG = 100.0)

        val serving = service.computeServingUnits(doc).single { it.unit == "serving" }

        assertEquals(100.0, serving.grams)
        assertEquals(0.0, serving.volumeMl)
        assertEquals("part", serving.labels.first { it.lang == "fr" }.text)
    }

    @Test
    fun `package and serving units coexist when both are known`() {
        // A 400g frozen pizza cut into 4 parts: the whole-box weight and the one-slice weight are
        // both useful and neither should suppress the other.
        val doc = SearchDoc(packageSizeG = 400.0, servingSizeG = 100.0)

        val units = service.computeServingUnits(doc)

        assertEquals(400.0, units.single { it.unit == "package" }.grams)
        assertEquals(100.0, units.single { it.unit == "serving" }.grams)
    }

    @Test
    fun `non-positive package or serving sizes are ignored`() {
        val units = service.computeServingUnits(SearchDoc(packageSizeG = 0.0, servingSizeG = -5.0))

        assertTrue(units.none { it.unit == "package" || it.unit == "serving" })
    }

    // --- toDetail ---------------------------------------------------------------------------------

    @Test
    fun `toDetail splits the first label per language from its aliases`() {
        val doc = SearchDoc(
            productId = "poulet_filet",
            foodGroup = "meat",
            labels = listOf(
                LabelDoc(lang = "fr", text = "Poulet, filet"),
                LabelDoc(lang = "fr", text = "blanc de poulet"),
                LabelDoc(lang = "en", text = "Chicken breast"),
            ),
        )

        val detail = service.toDetail("poulet_filet", doc)

        assertEquals(
            listOf(LocalizedText("fr", "Poulet, filet"), LocalizedText("en", "Chicken breast")),
            detail.names,
        )
        assertEquals(listOf(LocalizedText("fr", "blanc de poulet")), detail.aliases)
        assertEquals("meat", detail.foodGroup)
    }

    @Test
    fun `toDetail leaves plurals out, they are only there to be searched`() {
        val doc = SearchDoc(
            labels = listOf(
                LabelDoc(lang = "de", text = "Apfel", kind = "name"),
                LabelDoc(lang = "de", text = "Äpfel", kind = "plural"),
                LabelDoc(lang = "de", text = "Tafelapfel", kind = "alias"),
            ),
        )

        val detail = service.toDetail("apple", doc)

        assertEquals(listOf(LocalizedText("de", "Apfel")), detail.names)
        assertEquals(listOf(LocalizedText("de", "Tafelapfel")), detail.aliases)
    }

    @Test
    fun `toDetail falls back to the requested id when the document carries no product_id`() {
        val detail = service.toDetail("some_id", SearchDoc())

        assertEquals("some_id", detail.ingredientId)
        assertTrue(detail.names.isEmpty())
        assertTrue(detail.aliases.isEmpty())
    }

    @Test
    fun `toDetail carries the reference nutrition profile when energy or protein is present`() {
        val doc = SearchDoc(energyKcal = 165.0, proteinG = 31.0, fatG = 3.6, carbohydratesG = 0.0, fiberG = null)

        val nutrition = service.toDetail("id", doc).referenceNutrition

        assertEquals(165.0, nutrition?.energyKcal)
        assertEquals(31.0, nutrition?.proteinG)
        assertEquals(3.6, nutrition?.fatG)
        assertEquals(0.0, nutrition?.carbohydratesG)
        assertNull(nutrition?.fiberG)
    }

    @Test
    fun `toDetail carries the reference nutrition profile as soon as one of its values is known`() {
        // The other values are null, which says "unknown", never 0.
        val onlyOneKnown = mapOf(
            SearchDoc(energyKcal = 2.0) to ReferenceNutritionResponse(energyKcal = 2.0),
            SearchDoc(proteinG = 2.0) to ReferenceNutritionResponse(proteinG = 2.0),
            SearchDoc(fatG = 2.0) to ReferenceNutritionResponse(fatG = 2.0),
            SearchDoc(carbohydratesG = 2.0) to ReferenceNutritionResponse(carbohydratesG = 2.0),
            SearchDoc(fiberG = 2.0) to ReferenceNutritionResponse(fiberG = 2.0),
        )

        onlyOneKnown.forEach { (doc, expected) ->
            assertEquals(expected, service.toDetail("id", doc).referenceNutrition)
        }
    }

    @Test
    fun `toDetail omits the reference nutrition profile when none of its values is known`() {
        // "No nutrient data at all" (e.g. a recipe): a client should not render an empty block.
        assertNull(service.toDetail("id", SearchDoc()).referenceNutrition)
    }

    @Test
    fun `toDetail carries reference weight, display unit, serving units and eating state through`() {
        val doc = SearchDoc(
            portionG = 150.0,
            displayUnit = "g",
            canEatRaw = false,
            canEatCooked = true,
            typicalState = "cooked",
            servingUnitTypes = listOf("tablespoon"),
            servingUnitVolumesMl = mapOf("tablespoon" to 15.0),
            densityGMl = 1.0,
        )

        val detail = service.toDetail("id", doc)

        assertEquals(150.0, detail.referenceWeightG)
        assertEquals("g", detail.displayUnit)
        assertEquals(false, detail.canEatRaw)
        assertEquals(true, detail.canEatCooked)
        assertEquals("cooked", detail.typicalState)
        assertTrue(detail.servingUnits.any { it.unit == "tablespoon" })
    }

    @Test
    fun `the profile sent to ML names the food group as the index gives it, without a plant flag`() {
        stubIndexWith("""{"product_id":"lentil","food_group":"legume","energy_kcal":350.0}""")

        val sent = com.fasterxml.jackson.databind.ObjectMapper()
            .convertValue(service.lookupProfile("lentil"), Map::class.java)

        assertEquals("legume", sent["food_group"])
        assertEquals(350.0, sent["energy_kcal"])
        assertTrue(sent.keys.none { "plant" in it.toString() }, sent.keys.toString())
    }

    // --- Alcohol ---

    @Test
    fun `alcohol is read from the index, sent to ML in grams and shown in the search as a percentage`() {
        val doc = stubIndexWith("""{"product_id":"beer","alcohol_g":3.9,"alcohol_vol_pct":5.03}""")

        assertEquals(3.9, service.lookupProfile("beer")?.alcohol_g)
        assertEquals(5.03, service.toSuggestion(doc, "en")?.toResponse(null)?.alcoholVolPct)
    }

    /** Makes the index answer every search with the one document [json] describes. */
    private fun stubIndexWith(json: String): SearchDoc {
        val doc = com.fasterxml.jackson.databind.ObjectMapper()
            .readValue(json, SearchDoc::class.java)
        val hit = Mockito.mock(co.elastic.clients.elasticsearch.core.search.Hit::class.java)
        doReturn(doc).`when`(hit).source()
        val hits = Mockito.mock(HitsMetadata::class.java)
        doReturn(listOf(hit)).`when`(hits).hits()
        val response = Mockito.mock(SearchResponse::class.java)
        doReturn(hits).`when`(response).hits()
        doReturn(response).`when`(esClient)
            .search(any<Function<SearchRequest.Builder, ObjectBuilder<SearchRequest>>>(), eq(SearchDoc::class.java))
        return doc
    }

    // ── Name fallback between languages ────────────────────────

    private val frenchThenEnglish = listOf(LabelDoc("fr", "carotte", "name"), LabelDoc("en", "carrot", "name"))

    @Test
    fun `a food without a name in the requested language comes back in English`() {
        val doc = SearchDoc(productId = "carrot", labels = frenchThenEnglish)

        val suggestion = assertNotNull(service.toSuggestion(doc, "de"))

        assertEquals("carrot", suggestion.label)
        assertEquals("en", suggestion.lang)
    }

    @Test
    fun `the requested language wins, then English, then French, then the first label`() {
        val german = LabelDoc("de", "Karotte", "name")
        assertEquals("Karotte", (frenchThenEnglish + german).pickPreferred("de")?.text)
        assertEquals("carotte", frenchThenEnglish.pickPreferred("fr")?.text)
        assertEquals("carotte", listOf(german, LabelDoc("fr", "carotte", "name")).pickPreferred("es")?.text)
        assertEquals("Karotte", listOf(german, LabelDoc("it", "carota", "name")).pickPreferred("es")?.text)
        assertEquals(null, emptyList<LabelDoc>().pickPreferred("de"))
    }

    @Test
    fun `a call without a language keeps the French preference`() {
        val englishFirst = frenchThenEnglish.reversed()
        assertEquals("carotte", englishFirst.pickPreferred(null)?.text)
        assertEquals("carotte", englishFirst.pickPreferred("")?.text)
    }

    // ── Exact match ────────────────────────────────────────────

    private val rice = SearchDoc(
        productId = "rice_white",
        productType = "ingredient",
        labels = listOf(
            LabelDoc("fr", "riz blanc", "name"), LabelDoc("fr", "riz", "alias"),
            LabelDoc("en", "white rice", "name"),
        ),
    )

    @Test
    fun `a name, a plural and an alias are exact, whatever the case and accents`() {
        val apple = SearchDoc(
            labels = listOf(LabelDoc("fr", "pomme", "name"), LabelDoc("fr", "pommes", "plural")),
        )
        with(service) {
            assertTrue(rice.isNamed("riz", "fr"))
            assertTrue(rice.isNamed(" Riz Blanc", "fr"))
            assertTrue(apple.isNamed("Pommes", "fr"))
            assertTrue(SearchDoc(labels = listOf(LabelDoc("fr", "pâtes", "name"))).isNamed("pates", "fr"))
            assertFalse(rice.isNamed("riz basmati", "fr"))
            assertFalse(rice.isNamed("ri", "fr"))
            assertFalse(rice.isNamed("?", "fr"))
        }
    }

    @Test
    fun `another language's name is not exact when the food has names in the requested one`() {
        val driedPlum = SearchDoc(
            labels = listOf(LabelDoc("en", "prune", "name"), LabelDoc("fr", "pruneau", "name")),
        )
        with(service) {
            assertFalse(driedPlum.isNamed("prune", "fr"))
            assertTrue(driedPlum.isNamed("prune", "en"))
            assertTrue(driedPlum.isNamed("prune", null))
            // No German name at all: the fallback names count.
            assertTrue(driedPlum.isNamed("prune", "de"))
        }
    }

    @Test
    fun `a search says for each result whether the query is its name`() {
        stubIndexWith("""{"product_id":"rice_white","product_type":"ingredient",
            "labels":[{"lang":"fr","text":"riz blanc","kind":"name"},{"lang":"fr","text":"riz","kind":"alias"}]}""")

        assertEquals(true, service.searchSingle("riz", "fr", 5).first().toResponse(null).exactMatch)
        assertEquals(false, service.searchSingle("riz com", "fr", 5).first().toResponse(null).exactMatch)
    }

    @Test
    fun `one word of the query matching is not an exact match`() {
        stubCatalogue("riz")
        stubSearchSingle(
            "riz basmati" to listOf(suggestion("rice_basmati").copy(exactMatch = true)),
            "riz" to listOf(suggestion("rice_white").copy(exactMatch = true), suggestion("rice_basmati")),
            "basmati" to listOf(suggestion("rice_basmati")),
        )

        val byId = service.search("riz basmati", "fr", 10).results.associate { it.ingredientId to it.exactMatch }

        assertEquals(mapOf("rice_basmati" to true, "rice_white" to false), byId)
    }

    @Test
    fun `foods listed with commas are not an exact match of the list`() {
        stubCatalogue("riz", "tofu")
        stubSearchSingle(
            "riz" to listOf(suggestion("rice_white").copy(exactMatch = true)),
            "tofu" to listOf(suggestion("tofu").copy(exactMatch = true)),
        )

        assertTrue(service.search("riz, tofu", "fr", 10).results.none { it.exactMatch == true })
    }

    // ── A food by its id, as the search gives it ───────────────

    @Test
    fun `the detail carries what a search result carries`() {
        val doc = SearchDoc(
            productId = "rice_white", productType = "ingredient", portionG = 225.0,
            portionMeasuredState = "cooked", yieldFactors = mapOf("boiled" to 2.7), typicalState = "boiled",
            servingMode = "item", unitLabels = listOf(LabelDoc("fr", "bol")), brand = "b", imageUrl = "u",
        )

        val detail = service.toDetail("rice_white", doc)
        val searched = assertNotNull(service.toSuggestion(doc, "fr")).toResponse(null)

        assertEquals(searched.servingG, detail.servingG)
        assertEquals("cooked", detail.portionMeasuredState)
        assertEquals(mapOf("boiled" to 2.7), detail.yieldFactors)
        assertEquals("item", detail.servingMode)
        assertEquals(listOf(LocalizedText("fr", "bol")), detail.unitLabels)
        assertEquals("b", detail.brand)
        assertEquals("ingredient", detail.productType)
        assertEquals("u", detail.imageUrl)
        assertNull(detail.recipeComponents)
    }

    @Test
    fun `a product's detail has the search's portion defaults and leaves the older fields unknown`() {
        val doc = SearchDoc(productId = "off:1", productType = "off_product", portionG = 0.0)

        val detail = service.toDetail("off:1", doc)

        assertEquals(100.0, detail.servingG)
        assertEquals("cooked", detail.portionMeasuredState)
        assertEquals(0.0, detail.referenceWeightG)
        assertNull(detail.typicalState)
    }

    @Test
    fun `a recipe's detail carries its components, named in the requested language`() {
        val recipe = SearchDoc(
            productId = "couscous", productType = "recipe",
            components = listOf(RecipeComponentDoc("rice_white", 75.0, "boiled")),
        )
        doReturn(recipe).`when`(service).fetchDocument("couscous")
        stubIndexWith("""{"product_id":"rice_white","product_type":"ingredient",
            "labels":[{"lang":"fr","text":"riz blanc"},{"lang":"en","text":"white rice"}]}""")

        val component = assertNotNull(service.detail("couscous", "en")?.recipeComponents).single()

        assertEquals("white rice", component.ingredient.label)
        assertEquals(75.0, component.weightG)
        assertEquals("boiled", component.cookingMethod)
    }
}
