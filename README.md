# Pocket Nutrition API

Spring Boot 4 / Kotlin REST API for **Pocket Nutrition** (also available on GitHub: [github.com/pocket-nutrition](https://github.com/pocket-nutrition)). Receives `POST /nutrition`, resolves ingredient names to canonical slugs via Elasticsearch, checks a nutrition cache, and calls `ml` on cache miss.

## Prerequisites

- JDK 21
- No local Maven install needed — this repo includes the Maven Wrapper (`./mvnw`), which downloads
  the correct Maven version on first use.
- For the app to fully start: Elasticsearch, PostgreSQL, and a reachable `ml` instance.
  The test suite does **not** need any of these — external dependencies are mocked.

## Quick start

```bash
git clone https://github.com/pocket-nutrition/api.git
cd api
cp .env.example .env      # then edit .env with your local values
./mvnw verify              # compile + all tests — no external services required
set -a && source .env && set +a && ./mvnw spring-boot:run   # local dev on :8080
```

Requires Elasticsearch at `SPRING_ELASTICSEARCH_URIS` and `ml` at `ML_SERVICE_URL`.
Spring Boot does not read `.env` files automatically — the snippet above exports its values into the
shell before starting the app. In Docker/Kubernetes, pass them as real environment variables instead.


## Endpoints

```
POST /nutrition
[{ "name": "chicken breast", "weightG": 150, "cookingMethod": "grilled" }]

→ [{ "name": "chicken breast", "weightG": 150, "cookingMethod": "grilled",
     "energyKcal": 165.0, "proteinG": 31.0, "fatG": 3.6,
     "carbohydratesG": 0.0, "fiberG": null,
     "confidence": 0.87, "source": "ml" }]

GET /health  →  200 OK
```

`source` values: `"cache"` | `"ml"` | `"unavailable"`

A nutrient is `null` when its value is unknown, energy, protein, fat and carbohydrate included; `0` is
always a real zero.

## Reports and votes

Sent with a Vault account; reports are read by moderators only, and deleted after 12 months.

```
POST /feedback
Authorization: Bearer pnc_…                      a contributor token, never an owner key
X-Vault-Url: https://vault.pocketnutrition.org   the Vault that issued it
{ "name": "poivre noir",
  "corrections": [
    { "category": "measures", "code": "reference_weight", "value": "5", "unit": "g" },
    { "category": "measures", "code": "serving_unit", "value": "pinch" }
  ],
  "comment": "optionnel",
  "cookingMethod": "raw", "measuredState": "raw", "source": "ml",
  "sourceSurface": "android", "ingredientId": "black_pepper" }

→ 201 { "status": "received" }     (400 if no corrections AND no comment, or unknown category/code)

GET /feedback?ingredientId=black_pepper&offset=0&limit=5     (same two headers; ingredientId is optional)
→ 200 { "reports": [...], "total": 3 }   (moderators only; no IP hash, user agent or status in the answer)

POST /mappings/vote        GET /mappings/votes        up/down votes on an ingredient↔source mapping
POST /relationships/vote   GET /relationships/votes   up/down votes on a raw→cooked relationship
```

**The sender.** The person's device asks its Vault for a contributor token for this server
(`POST /v1/contributor-tokens`, see `docs/PROTOCOL.md` in the vault repository). This API asks that Vault what the token proves
(`GET /v1/contributor`): a code that is always the same for one account, a role (`contributor`, `moderator` or
`blocked`), whether the account is less than a week old and the server the token was made for. It never receives the username, the account id, an
owner key or the passphrase. Only the Vaults in `PN_TRUSTED_VAULTS` are ever called.

A token made for a server that is not in `PN_TOKEN_AUDIENCES` is refused: a stranger's server that receives a
report cannot vote here, or read the reports, in the sender's name. The refusal is logged with the name asked for.

**Refusals** carry `{"error": "<code>", "message": "<sentence>"}`:

| Status | `error` | When |
|---|---|---|
| 401 | `account_required` | No token |
| 401 | `invalid_token` | Expired, unknown, not a contributor token, or made for a server not in `PN_TOKEN_AUDIENCES` |
| 403 | `vault_not_trusted` | The Vault is not in `PN_TRUSTED_VAULTS` |
| 403 | `account_blocked` | The operator of the Vault blocked the account |
| 403 | `moderator_required` | `GET /feedback` without the moderator role |
| 429 | `quota_exceeded` | Above the quota; `Retry-After` gives the wait in seconds |
| 503 | `vault_unavailable` | The Vault cannot answer; try again |

**Quotas**, per account over sliding windows: 20 reports per hour and 50 per day, 5 reports per day during the
first week of the account, 120 votes per hour and 300 per day.

**Reports.** `sourceSurface` says which client sent the report (`sandbox`, `calculator`, `community`, `ios`,
`android`); a report without it is stored as `unknown`, a value no client may send. The report is stored on
`ingredientId`, the food on screen. Without it, the report goes to the ingredient whose name, plural or alias
equals `name`, or to none. A report carries one or more structured `corrections` (category + specific code +
proposed value) and/or a free-text `comment`. Categories: `nutrition` · `identity` · `measures` · `cooking` ·
`other` (codes validated against an allowlist in `FeedbackController`).

A maintainer turns a valid report into a change in the knowledge repository by hand. Nothing marks a report as
handled: the `status` column exists but nothing writes it.

**Votes.** One vote counts per account and per link: voting again replaces the previous vote. Totals are public,
who voted never is. They keep the votes cast before accounts were required.

**Deletion.** `ContributionRetentionService` runs every day and deletes each report, corrections included, 12
months after it was sent. Votes are kept.

**Storage.** `feedback_report`, `mapping_vote_tally`, `relationship_vote_tally`, `contributor_vote` (the current vote
of each code on each link) and `contribution_event` (what the quotas count, kept one day), created by the Flyway
migrations in `db/migration`; Hibernate never manages schema (`ddl-auto=none`). They are side-channel tables, never
written back to the knowledge pipeline (Redis / the YAML files of the knowledge repository / raw source tables).

| Setting | Default | |
|---|---|---|
| `PN_TRUSTED_VAULTS` | `vault.pocketnutrition.org` | Hosts, comma-separated, with the port when it is not the default one. A Vault decides its own codes and roles: list only servers you trust |
| `PN_TOKEN_AUDIENCES` | `api.pocketnutrition.org,community.pocketnutrition.org` | Names under which people reach this API: its own host and the Food Dataset site's, with the port when it is not the default one. Set it when you host your own |
| `PN_REQUIRE_ACCOUNT_FOR_REPORTS`, `PN_REQUIRE_ACCOUNT_FOR_VOTES` | `true` | `false` also accepts them without an account, for clients that cannot send one yet |
| `PN_REPORTS_PER_HOUR`, `PN_REPORTS_PER_DAY`, `PN_NEW_ACCOUNT_REPORTS_PER_DAY` | 20, 50, 5 | |
| `PN_VOTES_PER_HOUR`, `PN_VOTES_PER_DAY` | 120, 300 | |
| `PN_REPORT_RETENTION_MONTHS`, `PN_RETENTION_CRON` | 12, `0 40 3 * * *` (UTC) | |
| `FEEDBACK_IP_HASH_SALT` | empty | Set, a salted hash of the sender's IP address is stored with a report sent without an account; never next to a code |

`ContributionDatabaseTest` checks the migrations, the quota lock, vote replacement and the deletion on a real
PostgreSQL. CI has none: run it with `PN_TEST_DATABASE_URL` set to an empty database.

## Request flow

```
POST /nutrition { name: "chicken breast", cookingMethod: "grilled" }
  │
  ├─ IngredientResolutionService
  │    exact name, plural or alias in the product_search index, accents and case aside
  │    "chicken breast" → ingredient_id: "chicken_breast"
  │    (no match → "unavailable", unless the name is itself an ingredient id)
  │
  ├─ ElasticsearchCacheService
  │    Cache key: "chicken_breast::grilled"  ← language-neutral
  │    Hit  → return cached result (source: "cache")
  │    Miss → continue
  │
  └─ HttpMlClientService
       POST ml/predict { ingredient_id: "chicken_breast", weight_g: 150 }
       → store in cache, return result (source: "ml")
```

## Environment variables

| Property | Env var override | Default |
|----------|-----------------|---------|
| `spring.elasticsearch.uris` | `SPRING_ELASTICSEARCH_URIS` | `http://elasticsearch:9200` |
| `ml.service.url` | `ML_SERVICE_URL` | `http://ml:8000` |

## Package layout

```
org.pocketnutrition.api/
  controller/          # NutritionController, HealthController
  dto/                 # FoodItemRequest, NutritionalProfileResponse
  client/dto/          # MlPredictionRequest, MlPredictionResponse (snake_case)
  model/               # CachedNutritionResult (@Document nutrition_cache)
  repository/          # NutritionCacheRepository
  service/
    NutritionService              # orchestrator: resolve → cache → ML
    IngredientResolutionService   # exact name lookup in the product_search index
    ResolvedFoodItem              # (request, ingredientId) pair
    ElasticsearchCacheService     # cache keyed by ingredientId::cookingMethod
    HttpMlClientService           # REST client → ml
    Slugify.kt                    # ASCII slug (mirrors pipeline/utils.py:slugify)
  config/              # MlClientConfig (RestClient bean)
```

## Elasticsearch indices

| Index | Purpose |
|-------|---------|
| `nutrition_cache` | Caches ML results, key: `${ingredientId}::${cookingMethod}`. Deleted by [`ingest`](https://github.com/pocket-nutrition/ingest) after each model retrain — recreated automatically on next write. |
| `product_search` | Ingredients, recipes and Open Food Facts products, with their names in each language — written by [`ingest`](https://github.com/pocket-nutrition/ingest), read-only here |

## Kubernetes

No Kubernetes manifests are included: see [AGENTS.md](AGENTS.md#kubernetes) for the health probe to use if you
write your own.

## License

[GNU Affero General Public License v3.0](LICENSE) (AGPL-3.0).

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md) for build instructions, testing conventions, the OpenAPI
contract snapshot rule, and the PR process.
