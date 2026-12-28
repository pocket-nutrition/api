package org.pocketnutrition.api.service

import java.text.Normalizer

private val NON_ASCII = Regex("[^\\p{ASCII}]")
private val NON_WORD = Regex("[^\\w]+")

// Every apostrophe reads as the straight one, so "d’orge" and "d'orge" give the same slug:
// the catalogue writes French with ’, the iPhone keyboard types ’ and most Android keyboards type '.
private val APOSTROPHES = Regex("[\u2019\u2018\u201B\u02BC\u2032]")

/**
 * Convert a food name to the same ASCII slug used as ingredient_id by ingest.
 *
 * Must produce identical output to pipeline/utils.py:slugify() for the same inputs.
 */
fun slugify(name: String): String {
    var s = name.lowercase()
        .replace("œ", "oe")
        .replace("æ", "ae")
        .replace(APOSTROPHES, "'")
    s = Normalizer.normalize(s, Normalizer.Form.NFKD)
    s = NON_ASCII.replace(s, "")
    s = NON_WORD.replace(s, "_").trim('_')
    return s
}

/** The form ingest gives `labels.normalized`: lowercase, without accents, words separated by one space. */
internal fun normalizeLabel(text: String): String = slugify(text).replace("_", " ")
