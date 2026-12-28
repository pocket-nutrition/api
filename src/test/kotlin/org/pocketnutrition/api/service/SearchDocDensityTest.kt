package org.pocketnutrition.api.service

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SearchDocDensityTest {

    private fun doc(vararg states: Pair<String, Double?>) = SearchDoc(
        densityGMl = 0.85,
        states = states.toMap().mapValues { (_, d) -> StateMetaDoc(densityGMl = d) },
    )

    @Test
    fun `the measured state's own density is used`() {
        val rice = doc("raw" to 0.85, "cooked" to 0.67)
        assertEquals(0.85, rice.densityFor("raw"))
        assertEquals(0.67, rice.densityFor("cooked"))
    }

    @Test
    fun `cooked never borrows the raw density`() {
        assertNull(doc("raw" to 0.85, "cooked" to null).densityFor("cooked"))
    }

    @Test
    fun `raw falls back to the processed state, the food as sold`() {
        assertEquals(0.55, doc("processed" to 0.55).densityFor("raw"))
        assertNull(doc("processed" to 0.55).densityFor("cooked"))
    }

    @Test
    fun `a document without states keeps its own density`() {
        assertEquals(1.02, SearchDoc(densityGMl = 1.02).densityFor("raw"))
        assertNull(SearchDoc().densityFor("raw"))
    }
}
