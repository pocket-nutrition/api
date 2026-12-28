package org.pocketnutrition.api.dto

import io.swagger.v3.oas.annotations.media.Schema

/** Units a quantity can be given in, here and in GET /ingredients/search. */
val SUPPORTED_UNITS = setOf("g", "ml", "item")

/** Cooking methods the API answers for, here and in GET /ingredients/search. */
val SUPPORTED_COOKING_METHODS = setOf("raw", "boiled", "steamed", "grilled", "roasted", "fried", "cooked")

@Schema(description = "A food item to include in the nutritional prediction")
data class FoodItemRequest(
    @Schema(
        description = "Ingredient name; optional when ingredientId is provided. It must equal a name, plural or " +
            "alias of the catalogue, accents and case aside: any other name, a misspelled one included, is " +
            "answered as unavailable. Use /ingredients/search, which tolerates typos, to find the right name.",
        example = "chicken breast",
    )
    val name: String? = null,
    @Schema(description = "Measured quantity", example = "150.0")
    val quantity: Double,
    @Schema(description = "Unit of measure", example = "g", allowableValues = ["g", "ml", "item"])
    val unit: String,
    @Schema(
        description = "Cooking method applied to the ingredient. Ignored when the resolved " +
            "ingredient is an Open Food Facts branded product — the response is always the " +
            "product's own values with cookingMethod=\"raw\" and source=\"off_direct\".",
        example = "grilled",
        // An annotation cannot read SUPPORTED_COOKING_METHODS; OpenApiSnapshotTest checks they agree.
        allowableValues = ["raw", "boiled", "steamed", "grilled", "roasted", "fried", "cooked"]
    )
    val cookingMethod: String,
    @Schema(
        description = "Whether the quantity was measured before or after cooking",
        example = "raw",
        allowableValues = ["raw", "cooked"]
    )
    val measuredState: String,
    @Schema(description = "Pre-resolved canonical ingredient slug from /ingredients/search; bypasses name resolution when provided", example = "poulet_filet")
    val ingredientId: String? = null,
    @Schema(
        description = "Language `name` is written in (two-letter code). It decides between two ingredients that " +
            "share a name: \"raisin\" is grapes in French and raisins in English. Omitted, the French name wins.",
        nullable = true,
        example = "en",
    )
    val lang: String? = null,
)
