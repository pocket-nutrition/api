package org.pocketnutrition.api.dto

import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "Predicted nutritional profile for one food item (values per portion). A nutrient is null " +
    "when its value is unknown; 0 is always a real zero.")
data class NutritionalProfileResponse(
    val name: String,
    @Schema(description = "Measured quantity") val quantity: Double,
    @Schema(description = "Unit of measure", allowableValues = ["g"]) val unit: String,
    @Schema(description = "Cooking method the values reflect. Always \"raw\" when source=\"off_direct\" " +
        "(the client-requested cooking method is ignored for Open Food Facts branded products).")
    val cookingMethod: String,
    @Schema(description = "Whether the quantity was measured before or after cooking",
            allowableValues = ["raw", "cooked"]) val measuredState: String,
    @Schema(description = "Energy (kcal)", nullable = true) val energyKcal: Double?,
    @Schema(description = "Protein (g)", nullable = true) val proteinG: Double?,
    @Schema(description = "Total fat (g)", nullable = true) val fatG: Double?,
    @Schema(description = "Carbohydrates (g)", nullable = true) val carbohydratesG: Double?,
    @Schema(description = "Dietary fibre (g)", nullable = true) val fiberG: Double?,
    @Schema(description = "Water (g)", nullable = true) val waterG: Double?,
    @Schema(description = "Sugars (g)", nullable = true) val sugarsG: Double?,
    @Schema(description = "Calcium (mg)", nullable = true) val calciumMg: Double?,
    @Schema(description = "Iron (mg)", nullable = true) val ironMg: Double?,
    @Schema(description = "Magnesium (mg)", nullable = true) val magnesiumMg: Double?,
    @Schema(description = "Sodium (mg)", nullable = true) val sodiumMg: Double?,
    @Schema(description = "Vitamin C (mg)", nullable = true) val vitaminCMg: Double?,
    @Schema(description = "Saturated fat (g)", nullable = true) val saturatedFatG: Double?,
    @Schema(description = "Monounsaturated fat (g)", nullable = true) val monounsaturatedFatG: Double?,
    @Schema(description = "Polyunsaturated fat (g)", nullable = true) val polyunsaturatedFatG: Double?,
    @Schema(description = "Cholesterol (mg)", nullable = true) val cholesterolMg: Double?,
    @Schema(description = "Potassium (mg)", nullable = true) val potassiumMg: Double?,
    @Schema(description = "Phosphorus (mg)", nullable = true) val phosphorusMg: Double?,
    @Schema(description = "Zinc (mg)", nullable = true) val zincMg: Double?,
    @Schema(description = "Vitamin A (µg)", nullable = true) val vitaminAUg: Double?,
    @Schema(description = "Vitamin D (µg)", nullable = true) val vitaminDUg: Double?,
    @Schema(description = "Vitamin B6 (mg)", nullable = true) val vitaminB6Mg: Double?,
    @Schema(description = "Vitamin B12 (µg)", nullable = true) val vitaminB12Ug: Double?,
    @Schema(description = "Niacin / Vitamin B3 (mg)", nullable = true) val niacinMg: Double?,
    @Schema(description = "Alcohol, as ethanol (g). 0 when the sources publish 0, null when it is unknown.", nullable = true)
    val alcoholG: Double? = null,
    @Schema(
        description = "Alcohol by volume (% vol), for display: as published for an Open Food Facts product, "
            + "derived from the alcohol per 100 g and the density for a knowledge-base ingredient. Does not "
            + "depend on the quantity or the cooking method. 0 when the sources publish 0, null when it is unknown.",
        nullable = true,
        example = "8.4",
    )
    val alcoholVolPct: Double? = null,
    @Schema(description = "Prediction confidence score (0.0–1.0)", example = "0.87") val confidence: Double,
    @Schema(description = "Origin of this result", allowableValues = ["cache", "ml", "off_direct", "unavailable"])
    val source: String,
    @Schema(description = "False when no nutritional data could be found for this item")
    val available: Boolean = true,
)
