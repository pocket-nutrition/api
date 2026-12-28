package org.pocketnutrition.api.service

import org.pocketnutrition.api.model.CachedNutritionResult

/**
 * Maps an Open Food Facts product document to a per-100g nutrition record with
 * source="off_direct", cookingMethod="raw", confidence=1.0. OFF products carry only 7 macro
 * fields and alcohol today (see SearchDoc / index_search.py); every other field is intentionally null.
 * Shared by BarcodeService (GET /ingredients/barcode) and NutritionService (POST /nutrition,
 * GET /ingredients/search?quantity=...) so this list is defined exactly once.
 */
internal fun SearchDoc.toOffCachedResult(ingredientId: String, name: String): CachedNutritionResult =
    CachedNutritionResult(
        id = CachedNutritionResult.cacheKey(ingredientId, "raw", "raw"),
        name = name,
        cookingMethod = "raw",
        energyKcal = energyKcal.finite(),
        proteinG = proteinG.finite(),
        fatG = fatG.finite(),
        carbohydratesG = carbohydratesG.finite(),
        fiberG = fiberG.finite(),
        waterG = null,
        sugarsG = sugarsG.finite(),
        calciumMg = null,
        ironMg = null,
        magnesiumMg = null,
        sodiumMg = sodiumMg.finite(),
        vitaminCMg = null,
        saturatedFatG = null,
        monounsaturatedFatG = null,
        polyunsaturatedFatG = null,
        cholesterolMg = null,
        potassiumMg = null,
        phosphorusMg = null,
        zincMg = null,
        vitaminAUg = null,
        vitaminDUg = null,
        vitaminB6Mg = null,
        vitaminB12Ug = null,
        niacinMg = null,
        alcoholG = alcoholG.finite(),
        confidence = 1.0,
        source = "off_direct",
    )

/** A product can be shown as soon as one of its energy, protein, fat or carbohydrate is known. */
internal fun SearchDoc.hasCoreNutrition(): Boolean =
    listOf(energyKcal, proteinG, fatG, carbohydratesG).any { it.finite() != null }

internal fun Double?.finite(): Double? = if (this == null || !isFinite()) null else this
