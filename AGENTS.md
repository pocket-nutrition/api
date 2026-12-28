# AGENTS.md

## Pocket Nutrition API

Spring Boot 4 / Kotlin REST API. Receives nutritional queries, checks an Elasticsearch cache, and falls back to the [`ml`](https://github.com/pocket-nutrition/ml) prediction service.

## Tech Stack

| Layer | Technology |
|---|---|
| Language | Kotlin 2.x (JVM 21) |
| Framework | Spring Boot 4, Spring WebMVC |
| Cache | Spring Data Elasticsearch |
| ML client | Spring `RestClient` |
| Serialisation | Jackson 3 (`tools.jackson.*`) |
| Testing | JUnit 5, Mockito, `@WebMvcTest` |
| Packaging | Multi-stage Docker image |

## Package layout

```
org.pocketnutrition.api/
  controller/
    NutritionController.kt    # POST /nutrition
    IngredientController.kt   # GET /ingredients/search
    HealthController.kt       # GET /health
  dto/
    FoodItemRequest.kt
    NutritionalProfileResponse.kt
    IngredientSuggestion.kt   # {ingredientId, label, lang}
  client/dto/
    MlPredictionRequest.kt    # snake_case — matches Python FastAPI schema
    MlPredictionResponse.kt
  model/
    CachedNutritionResult.kt      # Elasticsearch @Document
    CiqualFoodEntity.kt, EfsaDrvValueEntity.kt, FeedbackReport.kt, *VoteTally.kt  # JPA entities
  repository/
    NutritionCacheRepository.kt
    CiqualFoodRepository.kt, EfsaDrvValueRepository.kt, FeedbackRepository.kt, *VoteTallyRepository.kt
  service/
    CacheService.kt               # interface
    ElasticsearchCacheService.kt  # implementation
    MlClientService.kt            # interface
    HttpMlClientService.kt        # implementation (RestClient → pocket-nutrition-ml)
    NutritionService.kt           # orchestrator: cache-or-predict
    RawProfileLookupService.kt    # raw profile + food_group from the product_search ES index
    IngredientResolutionService.kt # internal name→slug resolver (used by NutritionService)
    IngredientSearchService.kt     # search-as-you-type (used by IngredientController)
    ContributorService.kt          # who sends a report or a vote: asks the trusted Vault what the token proves
    ContributionQuotaService.kt    # reports and votes per account, sliding windows, one lock per code
    ContributorVoteService.kt      # one vote per account and link
    ContributionRetentionService.kt # daily deletion of reports older than 12 months
  config/
    MlClientConfig.kt             # RestClient bean wired to ml.service.url
    ContributionProperties.kt     # pn.contributions.*: trusted Vaults, quotas, retention
```

## Request / response contract

### POST /nutrition

```
POST /nutrition
[{
  "name": "chicken breast",
  "quantity": 150.0,
  "unit": "g",
  "cookingMethod": "grilled",
  "measuredState": "raw"
}]

→ [{
  "name": "chicken breast",
  "quantity": 150.0,
  "unit": "g",
  "cookingMethod": "grilled",
  "measuredState": "raw",
  "energyKcal": 165.0, "proteinG": 31.0, "fatG": 3.6,
  "carbohydratesG": 0.0, "fiberG": null,
  "confidence": 0.87, "source": "ml"
}]
```

| Field | Values | Notes |
|-------|--------|-------|
| `unit` | `"g"` \| `"ml"` \| `"item"` | ml is converted to g with the Knowledge density of the measured state (`density_g_ml` in `product_search`; raw also accepts `processed`); without one the item is `unavailable`, except an Open Food Facts product, whose label values are per 100 ml and apply to the volume directly; item is quantity × the ingredient's `portion_g` from `product_search` (without a known portion the item is `unavailable`), except an Open Food Facts product, where it is quantity × the `servingG` of its search and barcode answers: the manufacturer's serving, then the pack-derived portion, then 100 |
| `measuredState` | `"raw"` \| `"cooked"` | Weight measured before or after cooking |
| `cookingMethod` | `"raw"` \| `"boiled"` \| `"steamed"` \| `"grilled"` \| `"roasted"` \| `"fried"` \| `"cooked"` | |
| `name`, `lang` | text, two-letter code | Used only without `ingredientId`. The name must equal a name, plural or alias of the catalogue, accents and case aside; otherwise the item is `unavailable`, never a neighbour. `lang` decides between two foods sharing a name, then en, fr; without it, fr first |
| `alcoholG`, `alcoholVolPct` (response) | number \| null | Alcohol in grams for the portion, and in % vol whatever the quantity (also on search and barcode results). OFF's % vol is published; an ingredient's is derived in ingest from its grams and raw density. 0 = published as 0, null = unknown. Cooking leaves alcohol unchanged until Knowledge holds an `alcohol_g` retention |
| every nutrient (response) | number \| null | null = unknown, energy, protein, fat and carbohydrate included; 0 is always a real zero. An unavailable item answers null for all of them. An Open Food Facts product is `available` as soon as one of energy, protein, fat or carbohydrate is known |
| `source` (response) | `"cache"` \| `"ml"` \| `"unavailable"` | Origin of the result |

**`measuredState`** is forwarded to [`ml`](https://github.com/pocket-nutrition/ml) as part of the prediction request. The ML service uses `yield_factors` to adjust weight when the ingredient was measured post-cooking.

### GET /ingredients/search

Search-as-you-type endpoint for mobile autocomplete. Backed by the `product_search` Elasticsearch alias, rebuilt by [`ingest`](https://github.com/pocket-nutrition/ingest) (step `index_search`).

```
GET /ingredients/search?q=poulet&lang=fr&limit=10

→ [
    { "ingredientId": "chicken", "label": "poulet", "lang": "fr", "portionG": null, ... },
    { "ingredientId": "off:0000300000685", "label": "Poulet", "lang": "en", ... }
  ]
```

| Param | Required | Default | Notes |
|-------|----------|---------|-------|
| `q` | yes | — | Search query (blank → 400) |
| `lang` | no | — | Prefer labels in this language (two-letter code, e.g. `fr`, `en`, `de`) |
| `limit` | no | `10` | Max results, capped at 50 |
| `quantity` + `cooking_method` | no | — | Together, each suggestion but the recipes carries the `nutrition` that `POST /nutrition` answers for it: the controller calls `NutritionService.getNutrition`, and never weighs anything itself |
| `unit` | no | `g` | `g`, `ml` or `item`. An unsupported `unit` or `cooking_method` → 400, even without a quantity (`SUPPORTED_UNITS`, `SUPPORTED_COOKING_METHODS`, shared with `POST /nutrition`) |

**Search strategy:** `bool` query with a `phrase_prefix` (boost ×3, prefix-while-typing) + fuzzy `multi_match` (typo tolerance) over `labels.analyzed.*`, one field per language, each with its language's analyzer. A new language in Knowledge needs no change here. Results are deduplicated by `ingredient_id`; the lang-matched label is preferred when available.

**Several foods in one query:** without a comma, one request asks which runs of up to 8 words are catalogue names (ingredients and recipes, never Open Food Facts), and the longest match wins from left to right. A query that is one catalogue name is searched once; otherwise the whole phrase and each piece are searched and merged. `X-Segment-Count` is above 1 only when at least two pieces are catalogue names, also in a comma-separated query.

### Reports and votes

Sent with a Vault contributor token, `GET /feedback` for moderators only (README, "Reports and votes"). This service
must never accept an owner key, nor receive a username or an account id: it knows only the code the Vault answers.
Tokens made for another server are refused (`PN_TOKEN_AUDIENCES`).

## Nutrition flow

1. Open Food Facts products are answered from their own values (cooking method forced to `raw`), never sent to the model and never cached.
2. Other items: check the Elasticsearch cache (skipped if `NUTRITION_CACHE_ENABLED=false`).
3. Each remaining miss is sent to [`ml`](https://github.com/pocket-nutrition/ml) as **its own** `POST /predict` (`HttpMlClientService`, one request per item).
4. Results are stored in cache before returning (skipped if cache disabled).
5. Response preserves input order.

> The cache can be turned off with `NUTRITION_CACHE_ENABLED=false`.
> Re-enable by removing that env var or setting it to `true`.

## Cache configuration

| Property | Env var | Default | Notes |
|----------|---------|---------|-------|
| `nutrition.cache.enabled` | `NUTRITION_CACHE_ENABLED` | `true` | Set to `false` to use `NoOpCacheService` (no Elasticsearch reads/writes) |

## ML client DTOs

`client/dto/Ml*.kt` use **snake_case field names** (e.g. `weight_g`, `energy_kcal`) to match the Python FastAPI schema directly — no `@JsonProperty` annotations needed. Do not rename these fields.

## Build & test

```bash
./mvnw verify              # compile + all tests
./mvnw spring-boot:run     # local dev on :8080
./mvnw test -Dtest=NutritionServiceTest   # single test class
docker build -t pocket-nutrition-api:local .
```

## Testing strategy

| Test class | Scope | External deps |
|---|---|---|
| `ApiApplicationTests` | Full context | `@MockitoBean NutritionCacheRepository`, `IngredientResolutionService`, `IngredientSearchService` |
| `NutritionControllerTest` | `@WebMvcTest` | `@MockitoBean NutritionService` |
| `IngredientControllerTest` | `@WebMvcTest` | `@MockitoBean IngredientSearchService` |
| `NutritionServiceTest` | Unit (Mockito) | `@Mock CacheService`, `@Mock MlClientService` |

Spring Boot 4 uses `@MockitoBean` (from `org.springframework.test.context.bean.override.mockito`). Do **not** use the deprecated `@MockBean`.

## Configuration

| Property | Env var override | Default |
|---|---|---|
| `spring.elasticsearch.uris` | `SPRING_ELASTICSEARCH_URIS` | `http://elasticsearch:9200` |
| `ml.service.url` | `ML_SERVICE_URL` | `http://ml:8000` |

## API contract — read this before changing any DTO

`contract/openapi.json` is a committed snapshot of the document served at `/v3/api-docs`.
`OpenApiSnapshotTest` compares the two and fails the build when they diverge.

**Why it matters:** [`android`](https://github.com/pocket-nutrition/android) and [`ios`](https://github.com/pocket-nutrition/ios) generate their HTTP
layer from this snapshot and ship it inside binaries that **cannot be updated in lockstep with
the server**. Renaming a response field is a one-line PR that permanently breaks every installed
app. There is no path version prefix, so you cannot version your way out.

When you change the contract deliberately:

```bash
UPDATE_CONTRACT=1 ./mvnw test -Dtest=OpenApiSnapshotTest   # regenerate the snapshot
# review the diff in contract/openapi.json
# bump the version in all THREE places (minor = additive, major = breaking):
#   src/main/resources/application.properties   pn.contract.version
#   src/test/resources/application.properties   pn.contract.version
#   src/test/kotlin/.../contract/OpenApiSnapshotTest.kt   EXPECTED_CONTRACT_VERSION
# then re-run the test: the regenerating run asserts against the pre-regeneration snapshot and
# fails by design, so a green result always takes two runs.
```

Append-only rules for anything mobile clients consume:

One deliberate exception: contract 3.0.0 made `energyKcal`, `proteinG`, `fatG` and `carbohydratesG`
nullable. It was deployed only once the installed apps could read null.

| Rule | Reason |
|---|---|
| Never remove or rename a response field | Old binaries read it forever. Add the new field and keep populating the old one |
| Never change a field's type or unit | `weightG` stays grams permanently |
| New request fields are always optional with a server-side default | Old clients will not send them |
| New enum values are fine — clients are tolerant readers | But only because they ship that way from v1; never rely on a client rejecting an unknown value |
| `@Schema(allowableValues=...)` must match the controller's validation whitelist | A generated client cannot express a value its enum omits. `OpenApiSnapshotTest` asserts this for `cookingMethod` |

## CI/CD

`.github/workflows/ci.yml` runs `./mvnw verify -B` on every pull request and on pushes to `main`
(including `OpenApiSnapshotTest`). Pull requests also prove the Docker image builds. On every commit
that lands on `main` it reserves a CalVer tag (`vYYYY.M.N`, N restarting at 1 each month), pushes
`ghcr.io/pocket-nutrition/api:<version>` (plus `:latest` and `:<full-sha>`) and creates a GitHub
Release with the executable jar. It needs no secrets: it uses the workflow's own `GITHUB_TOKEN`.
`ci-success` is the single required status check.

## Kubernetes

No Kubernetes manifests are included in this repository (they live in a separate infra
repository). Health probe endpoint is `GET /health` (no Actuator dependency), suitable for a
liveness/readiness probe if you write your own manifests.

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md) for the build/test workflow, testing conventions, and the
PR process.

## Key constraints

- All code in English.
- `@MockitoBean` only — do **not** use deprecated `@MockBean`.
- ML client DTOs in `client/dto/` use snake_case field names to match the Python FastAPI schema — do not add `@JsonProperty` or rename those fields.
- **Cache key format**: `"${ingredientId.lowercase()}::${cookingMethod.lowercase()}"` where `ingredientId` is the resolved slug, not the raw user input. Do not change without updating both `ElasticsearchCacheService` and `CachedNutritionResult.cacheKey()`.
- `NutritionService` must preserve input order in its response list.
- `IngredientResolutionService` reads the `product_search` index (written by `ingest`). A name that matches nothing gives `null`, and `NutritionService` then tries `slugify(name)` as an ingredient id. A failed query throws `IngredientLookupException`: the item is unavailable and the failure is not cached.

## Resolution chain

```
name, lang → IngredientResolutionService.resolve()
              exact match of normalizeLabel(name) on labels.normalized.keyword (name, plural or alias)
              shared name: the label in `lang` wins, then en, fr, any other; without `lang`, fr first
              no match → null → slugify(name) as an id → unavailable when no such ingredient
```

There is no approximate match: a returned figure always belongs to the food that was asked.
`GET /ingredients/search` is the typo-tolerant way to find a name.

```
           → ingredient_id slug
           → cache lookup + ML call use this slug
```

Results are cached in-process via `ConcurrentHashMap` — invalidated only on pod restart.

## Allowed without approval

- Adding endpoints (new controller methods or controllers).
- Adding or modifying tests.
- Updating `application.properties` with non-secret config.
- Extending the CI workflow.

## Requires approval

- Modifying `pom.xml` (dependency changes).
- Modifying `Dockerfile`.
- Changing the `POST /nutrition` request/response schema — downstream consumers depend on it.
- Changing the `nutrition_cache` Elasticsearch index name or document structure.
- Changing the `product_search` field names queried in `IngredientResolutionService` — must stay in sync with `ingest/pipeline/index_search.py`.
- Changing the ML client contract (`client/dto/Ml*.kt`).
