# Implementation notes

Technical rules and pitfalls that the code does not make obvious, grouped by OpenSpec
capability after the general ones. The behavior itself is in the specs of the `plantaludum` store. Update or remove
a note when the code it describes changes.

## General

- `mvn -pl server spring-boot:run` loads the other modules from the jars in `~/.m2`: run `mvn -DskipTests install` first, otherwise the server silently runs old module code.
- An incremental Maven build can pass with empty `target/classes` folders and 0 tests because of a stale Kotlin cache (`target/kotlin-ic`). Only `mvn clean test` is a reliable full check.
- List endpoints use the shared `PageQuery` and `PagedResult`, never the Spring `Page`. Each declares a concrete, named page DTO, because Springdoc cannot resolve a generic type through `ResponseEntity<*>` and the SDK would lose the item type.
- Each list endpoint whitelists its sort fields with its own enum and always adds the id as last sort key, so that pages stay stable.
- SDK generation copies the URL of the running API into `servers[0].url` of `sdk/specs/api-docs.json` and into `ApiClient.BASE_URL`. When generating from another port than 8080, restore both to `http://localhost:8080`.
- `sdk/scripts/release.sh` blocks on `git tag` when `tag.gpgsign` is true, because git opens an editor without a terminal. Create the tag with `-m`, or with `git -c tag.gpgsign=false`.
- `gbif-api-kotlin-sdk`: add the occurrence fields missing from the published GBIF description in `scripts/fix_specs.py`, never in `specs/occurrence.json`, so that a refresh does not lose them.

## quiz-feed

- The feed is a read-through of quiz search, so quiz enrichment such as author name, taxon or preview must be added in the search use case only and relayed by the feed.
- The visibility rule is written three times in the quiz module (Criteria search path, native SQL search path, single-quiz read rule), and all three must change together.
- The `feed` and `feed-api` tests set ArchUnit's `resolveMissingDependenciesFromClassPath` to false, because resolving the deep contract graph overflows the stack on recent JDKs.

## quiz-search

- Quiz search has two query paths (Criteria, and native SQL for a term, the liked filter or aggregate sorts): any new filter or visibility rule must be added to both sqlFilter and buildCriteria/authorizationCriteria.
- Author matches must stay ORed inside the full-text clause only, which is ANDed with the authorization group; moving the OR outside would widen visibility.
- The definition of popularity lives only in QuizPopularityMetric: change that component, not the query, the contract or the app.

## species-search

- The species search writes the folded term and the languages as escaped SQL literals on purpose: with bind parameters PostgreSQL soon uses a generic plan that takes seconds on the full referential for short terms (TaxonPersistenceAdapter.searchMatching).
- The scientific and vernacular name sources of the species search are matched separately and joined with UNION ALL, because an OR across the two tables prevents the use of both indexes.
- The grouped previews read checks the fill queue before the image cache: in the reverse order, a fill ending between the two reads would be reported UNAVAILABLE for good instead of PENDING.
- A search asks for image fills even when no taxon of its page needs one (an empty page included), because that call is what drops the waiting fills of the same user's previous search.
- The SDK generates the preview status as one enumeration per model on purpose: sharing it with `enumAsRef` would rename `QuizDetailSpeciesDtoOut.ObservationsStatus`, which the app references.

## vernacular-names

- Parse each Accept-Language element alone and keep only its first range, because the JDK appends IANA aliases (nn also gives no-nyn), and look up the equivalence table before the JDK conversion, which cannot convert codes such as cmn or zsm.
- The language field of the read queries defaults to English, so a new endpoint that forgets to pass the parsed header compiles and silently serves English names; it must also declare the header and call varyByLanguage().

## taxonomic-reference

- An import deletes and rewrites the vernacular names of every taxon it imports, so an archive without VernacularName.tsv erases their names without any warning.
- `--dry-run` ignores `--root` beyond checking the id format: it neither counts usages outside the root nor detects a root absent from the archive.
- A rank longer than 64 characters is not skipped like other invalid lines: it overflows the staging column and fails the whole ColDP import.
- A PostgreSQL connection carries one COPY at a time and the driver blocks forever on a second one, so the ColDP loader must end the current stream before writing to another.
- Some Catalogue of Life ids contain only digits, so a numeric id alone does not prove that a key comes from the GBIF backbone; always send the checklist key with a taxon key.
- Never add an update of the whole taxon aggregate: it loads only part of the vernacular names, so saving it would erase the other languages. Only the registration insert and the bulk import may write taxa.

## observation-ingestion

- ./ingest gbif from-zip overwrites the fields of an existing observation with the archive values, even empty ones, whereas the ./enrich refresh keeps a stored value that GBIF no longer gives.
- ./ingest gbif from-zip --dry-run skips the taxonomy guard and the taxon and licence checks, so a successful dry run does not prove that the archive will be accepted.

## observation-enrichment

- Writers of observations must take their locks in this order to avoid deadlocks: batch coordinator advisory lock 661000, batch row, species rows by id, occurrence-id advisory locks (256 sorted buckets), then observation rows.
- The GBIF SDK enum for occurrenceStatus only knows PRESENT and ABSENT while GBIF returns DETECTED: read the raw JSON status when it matters, since the SDK model cannot represent it.
- GBIF echoes the OCCURRENCE_STATUS PRESENT of a download predicate as DETECTED and adds default fields, so predicates must be normalized before comparing them with the account's download history.
- The predicate JSON of a batch is fingerprinted when the batch is frozen: changing the predicate makes batches in flight unverifiable unless the previous form is still recognized during reconciliation.
- The 350 ms GBIF pace, the on-demand fetch queue and its circuit breaker live in the memory of one server, while the fast lane pace is shared through the database: running several replicas multiplies the on-demand rate.
- The server test configuration turns `observation.enrichment.search.enabled` off so that no test calls the real GBIF. A test that needs the fetches must stub GBIF and turn it on itself.
- A GBIF download predicate of type `in` takes a `values` array of strings. The Catalogue of Life `checklistKey` must be set both in the `TAXON_KEY` predicate and at the root of the request.
- The GBIF download client follows no redirect by itself. Only the archive link may redirect, at most 3 times, to a trusted host and without the account credentials.
- Before setting `TAXON_OBSERVATIONS_ENRICHMENT_ENABLED=true`, validate the request, the account history and the archive link against the real GBIF with one species: no such check is recorded.

## media-licensing

- The reuse rule exists in several forms that must change together: License.allowsReuse, REUSABLE_MEDIA_PREDICATE, the accepted licences of ImportDwcaUseCase and the SQL of EnrichmentTargets.
- The OpenAPI examples of MediaDtoOut (`© Jane Doe (CC BY 4.0)`, `CC_BY_4_0`) do not match the served values, which look like `Jane Doe — CC_BY` and `CC_BY`.
- ./ingest replaces the stored media of an occurrence with those of the archive, including a missing credit, whereas the on-demand refresh and the enrichment archive keep a credit that is already known.

## user-profiles

- Author names must be resolved with one batched UserProfileApi.getUsernames call per page, through user-api only, never through the user_profile table and never with a call to Keycloak.
- Keycloak 26.0.1 accepts only a day (yyyy-MM-dd) as dateFrom on the events endpoints, so the catch-up queries from the previous UTC day and filters on the exact event time itself.
- Keycloak events are only hints: always re-read the account state before writing, and advance the cursor only after every changed user was handled.
- The JWT converter casts the email, preferred_username, given_name and family_name claims to non-null strings, so the Keycloak client must always put all four in the access token.
- An author lookup failure is handled differently on purpose: it fails a search by name, but only leaves authorName null when names are attached to results.

## user-session

- The API converter reads email, email_verified, preferred_username, given_name and family_name as mandatory claims: a valid token that lacks one fails the request instead of giving an anonymous or partial user, so every Keycloak client used with the API needs the profile and email scopes.
- A permitAll rule does not make a bad token harmless: a request with an expired or invalid bearer token gets 401 even on the public feed, search and detail, so a client must omit the header to browse anonymously.
- Roles have no hierarchy: ADMIN does not imply USER, so an administrator account also needs the USER realm role to like, play or create quizzes.

## user-relationships

- Two simultaneous friend requests for the same pair, or two simultaneous identical blocks, can both pass the existence check; the unique constraint then rejects the second write, and from reading the error mapping this surfaces as a 500, not a 409 (not tested).
- BlockApi has no consumer outside the user module: a block has no effect on friendships or quiz visibility until a feature calls it explicitly.
- Re-opening a declined friend request reuses its row and id because of the unique pair constraint, so persisting a sent request must handle both insert and update.
- Friend request and block targets are only checked for format, never against the profile mirror, so rows can reference ids without an account.

## quiz-play-records

- Recording a game does not apply the quiz read rule: any existing quiz id is accepted, so POST /api/v1/quiz-games answers 201 for another user's PRIVATE quiz and 404 for an unknown id, which reveals that the quiz exists, unlike the like and detail endpoints.
- The game and the progression are written in two separate steps without a shared transaction: if the progression update fails, the request fails but the game stays in the history, and a client retry records a second game.
- The progression update reads, computes, then writes without a lock: concurrent completed games of one user on one quiz can lose an increment or hit the (user_id, quiz_id) unique constraint.
- POST /api/v1/quiz-games has no idempotency key: each call creates a new game and increments the progression if completed, so a future offline queue in the app needs deduplication.
- lastPlayedAt takes the client-supplied finishedAt of the last recorded completed game, not the latest date, so a game sent late can move it backward.
- The score is computed by the client and only checked to be non-negative. Add an upper bound or a server check before building any ranking on it.

## data-seeding

- `./seed` builds the server jar only when none exists in server/target: after a code change, repackage the server module or the command runs the old seeders.
- The production guard covers `up` and `replay` of DEV seeders but not `down`: `./seed down` in production mode still reverts DEV seeders recorded as applied.
- A seeder that writes through a use case based on withContextIO writes on another connection, outside the runner transaction: run its cleanup through withContextIO too, otherwise it can deadlock, and make `up` clean its own data first because nothing rolls back.
- Seeders insert quizzes directly and must never publish the quiz creation event, so seeded quizzes do not trigger the observation enrichment.
- Inject Faker through ObjectProvider in DEV seeders: every seeder is instantiated at API startup, and a direct injection would load the Faker dictionaries there.
- `./seed` runs under a `cli` Spring profile that disables `SecurityConfig`, so seeding never needs Keycloak.
- Picocli subcommands are prototype-scoped beans, because singletons would leak option values such as `--only` between executions in one Spring context.

## quiz-creation

- `POST /api/v1/quizzes` has no idempotency key and quiz names are not unique, so a retry after a timeout can create a duplicate. This was accepted for the MVP.
- In `QuizPersistenceAdapter`, a failure while saving the quiz and its outbox row must leave the transaction block as an exception and become an `Either` outside it. A `Left` returned inside `TransactionTemplate` commits instead of rolling back.
