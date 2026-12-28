package org.pocketnutrition.api.service

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

/** Same cases as the ingest pipeline's tests/test_loaders.py: the two slugify functions must agree. */
class SlugifyTest {

    @Test
    fun `accents and ligatures fold to ASCII`() {
        assertEquals("poulet_filet", slugify("Poulet, filet"))
        assertEquals("boeuf_hache", slugify("bœuf, haché"))
    }

    // Straight, right and left single quotes, reversed quote, modifier letter apostrophe, prime.
    @ParameterizedTest
    @ValueSource(strings = ["'", "\u2019", "\u2018", "\u201B", "\u02BC", "\u2032"])
    fun `every apostrophe gives the same slug`(apostrophe: String) {
        assertEquals("farine_de_malt_d_orge", slugify("farine de malt d${apostrophe}orge"))
    }
}
