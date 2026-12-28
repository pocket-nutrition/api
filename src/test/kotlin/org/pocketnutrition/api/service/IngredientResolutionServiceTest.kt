package org.pocketnutrition.api.service

import co.elastic.clients.elasticsearch.ElasticsearchClient
import co.elastic.clients.elasticsearch.core.SearchRequest
import co.elastic.clients.elasticsearch.core.SearchResponse
import co.elastic.clients.elasticsearch.core.search.Hit
import co.elastic.clients.elasticsearch.core.search.HitsMetadata
import co.elastic.clients.util.ObjectBuilder
import org.junit.jupiter.api.Test
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.mock
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.eq
import java.util.function.Function
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class IngredientResolutionServiceTest {

    private val esClient: ElasticsearchClient = mock(ElasticsearchClient::class.java)
    private val service = IngredientResolutionService(esClient)

    private val grape = doc("grape", LabelDoc("en", "grape", "name"), LabelDoc("fr", "raisin", "name"))
    private val driedRaisin = doc("dried_raisin", LabelDoc("en", "raisin", "name"), LabelDoc("fr", "raisin sec", "name"))

    private fun doc(id: String, vararg labels: LabelDoc) = SearchDoc(productId = id, labels = labels.toList())

    private fun response(docs: List<SearchDoc>): SearchResponse<SearchDoc> {
        val hits = docs.map { d -> Hit.of<SearchDoc> { it.index("product_search").id(d.productId).source(d) } }
        @Suppress("UNCHECKED_CAST")
        val metadata = mock(HitsMetadata::class.java) as HitsMetadata<SearchDoc>
        doReturn(hits).`when`(metadata).hits()
        @Suppress("UNCHECKED_CAST")
        val response = mock(SearchResponse::class.java) as SearchResponse<SearchDoc>
        doReturn(metadata).`when`(response).hits()
        return response
    }

    private fun stubHits(vararg docs: SearchDoc) {
        val response = response(docs.toList())
        doReturn(response).`when`(esClient)
            .search(any<Function<SearchRequest.Builder, ObjectBuilder<SearchRequest>>>(), eq(SearchDoc::class.java))
    }

    private fun capturedRequests(count: Int): List<SearchRequest> {
        val captor = argumentCaptor<Function<SearchRequest.Builder, ObjectBuilder<SearchRequest>>>()
        verify(esClient, times(count)).search(captor.capture(), eq(SearchDoc::class.java))
        return captor.allValues.map { it.apply(SearchRequest.Builder()).build() }
    }

    @Test
    fun `a name shared by two ingredients resolves in the language it was written in`() {
        stubHits(driedRaisin, grape)

        assertEquals("grape", service.resolve("raisin", "fr"))
        assertEquals("dried_raisin", service.resolve("raisin", "en"))
    }

    @Test
    fun `without a language the French name wins, whatever the order of the index`() {
        stubHits(driedRaisin, grape)
        assertEquals("grape", service.resolve("raisin"))

        val other = IngredientResolutionService(esClient)
        stubHits(grape, driedRaisin)
        assertEquals("grape", other.resolve("raisin", " "))
    }

    @Test
    fun `a language that does not have the name falls back to English before French`() {
        stubHits(grape, driedRaisin)

        assertEquals("dried_raisin", service.resolve("raisin", "de"))
    }

    @Test
    fun `a name known only in another language still resolves`() {
        stubHits(doc("grape", LabelDoc("de", "Traube", "name")))

        assertEquals("grape", service.resolve("traube", "fr"))
    }

    @Test
    fun `a plural or an alias resolves like the name`() {
        stubHits(doc("grape", LabelDoc("fr", "raisin", "name"), LabelDoc("fr", "raisins", "plural")))

        assertEquals("grape", service.resolve("Raisins", "fr"))
    }

    @Test
    fun `the name is compared in the form ingest indexes, without accents`() {
        stubHits(doc("pasta", LabelDoc("fr", "Pâtes", "name")))

        assertEquals("pasta", service.resolve("  PÂTES ", "fr"))

        val term = capturedRequests(1).single().query()!!.bool().filter().single { it.isNested }.nested().query().term()
        assertEquals("labels.normalized.keyword", term.field())
        assertEquals("pates", term.value().stringValue())
    }

    @Test
    fun `a name that equals none of the catalogue finds nothing, and no neighbour is looked for`() {
        stubHits()

        assertNull(service.resolve("chiken breast", "en"))
        assertNull(service.resolve("Chiken  Breast", "en"))

        // One exact lookup: no second, approximate one, and the miss is remembered.
        capturedRequests(1)
    }

    @Test
    fun `a failed call is reported, and not remembered as a missing ingredient`() {
        doThrow(RuntimeException("down")).`when`(esClient)
            .search(any<Function<SearchRequest.Builder, ObjectBuilder<SearchRequest>>>(), eq(SearchDoc::class.java))
        assertFailsWith<IngredientLookupException> { service.resolve("raisin", "fr") }

        stubHits(grape)
        assertEquals("grape", service.resolve("raisin", "fr"))
    }

    @Test
    fun `a name with no Latin letter finds nothing without asking`() {
        assertNull(service.resolve("葡萄", "fr"))

        verifyNoInteractions(esClient)
    }
}
