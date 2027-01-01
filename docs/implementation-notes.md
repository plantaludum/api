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
- `gbif-api-kotlin-sdk`: add the occurrence fields missing from the published GBIF description in `scripts/fix_specs.py`, never in `specs/occurrence.json`, so that a refresh does not lose them.

## api-releases

- git-cliff computes the next version from the releases it keeps. `skip_tags` on the starting tag `v0.21.0` therefore makes it answer `0.1.0`. The starting release is hidden by a condition in the body template of `cliff.toml` instead.
- git-cliff adds one line break after the header, after each rendered body and after the footer, and applies the `postprocessors` to each of these parts on its own, never across two of them. The empty lines between two sections come from the end of the body template. `scripts/changelog-test.sh` compares whole files, so a template change that moves a line break fails there.
- git-cliff dates a release without a tag with the clock, and a tagged release with its tag. The template prints the committer date of the newest commit instead, so `--tag vX.Y.Z` before the tag exists and a later generation give the same bytes. `scripts/check-changelog.sh` depends on it.
- The entry point of the git-cliff image is a shell script that splits the arguments on spaces and changes user according to the owner of the working directory. `scripts/git-cliff.sh` starts `git-cliff` directly, as the calling user.
- In a linked worktree, `.git` is a file that names a directory of the main clone. A container that mounts the worktree alone sees no history: mount the common git directory at the same path too.
- `git commit-tree` gives the same commit for the same tree, message, parent and second. In the script tests, two fixture commits meant to differ need a different message or tree.
- A tag or a release created with the token of a workflow run starts no other workflow. `release.yml` calls `sdk-publish.yml` itself for that reason.
- GitHub drops a waiting run of a concurrency group when a later run of the same group arrives, even with `cancel-in-progress: false`. The group of `release.yml` holds the commit, so the publication of a release is never dropped.
- `docker buildx imagetools create --tag <new> <existing>` with one source keeps the digest: the version tag and the commit tag name the same image.

## api-observability

- The use and the conventions are in `docs/observability.md`. The notes below are the pitfalls.
- A `withContext(MDCContext(...))` block leaves its MDC on the thread it ends on when the caller runs on the unconfined dispatcher, which every `suspend` controller does. `withMdc` in `common.logging` restores the MDC of the caller after the block; go through `withLogContext`, `observedJob` or the module API proxy instead of writing such a block.
- In a coroutine context, the MDC element comes before the observation element. The tracing bridge writes the trace identifiers into the MDC when the observation scope opens, so an MDC element applied after it erases them.
- `user.id` reaches the body of a `suspend` controller through a `Slf4jThreadLocalAccessor` registered with the Micrometer `ContextRegistry` in `ObservabilityConfig`. `CallerIdentityFilter` also runs on asynchronous dispatches for the same reason.
- The Prometheus label of a job is `job.name` in code (`job_name` in queries). A metric label named `job` is replaced by the `job` label Prometheus sets from the service name, which merges all jobs into one series.
- Spring uses the text given to `RestClient.uri(...)` as the `uri` label. A URL built by string interpolation puts identifiers and page offsets into metric labels; `KeycloakAdminDirectory` passes them as template variables for that reason.
- `logback-spring.xml` chooses the export appender with a `<condition class="...PropertyEqualityCondition">` element. The `condition="..."` attribute of `<if>` needs Janino, which is not on the classpath, and fails the start-up only when the switch is on.
- Server tests have a `logback-test.xml` that hides `logback-spring.xml`. A test of the export sets `logging.config=classpath:logback-spring.xml`.
- The test `application.yml` of `server` replaces the main one, so it repeats the mapping of the export switch, with the switch off. A test of the shipped configuration sets `spring.config.location=file:src/main/resources/` (`CliProfileExportTest`).
- `management.tracing.export.enabled=false` also removes the trace column from console lines (Spring Boot ties its log correlation to that property). The `cli` profile uses it; the main configuration turns only `management.tracing.export.otlp.enabled` off, to keep the column.
- While the collector is down, `ExportErrorThrottle` lets one failure line of each exporter through per interval (`plantaludum.observability.export.error-log-interval-seconds`, 300 by default). The exporters' own limits still printed several stack traces a minute.
- The label names of an observation are Kotlin constants, which the compiler copies into the classes that use them. After changing one, an incremental build keeps tests that assert the old value: run `mvn clean test`.
- `spring-boot:repackage` does not rebuild `server/target/server-*.jar` when only another module changed. Delete the jar or run `mvn clean package` before a manual check with `java -jar`, `./seed` or `./enrich`.
- The observability containers are in the Compose profile `observability`. `docker compose down -v` also deletes the Postgres and Keycloak volumes: to reset only the observability data, remove the four containers and the volumes `plantaludum_prometheus_data` and `plantaludum_loki_data`.

## connection-status

- `StatusController` lives in `server` (`org.plantaludum.base.server.status`) because the route belongs to no bounded context. `PlantaludumApplication` scans `org.plantaludum.base.server`, so the controller is in the parent context and needs no module configuration.
- `DatabaseStatus` is the only dependency of the controller and must stay so. The database is read because no other route works without it. A dependency on a module API, on a health indicator or on a service that only some routes need, such as the authentication server, would turn the answer into `503` while most of the API still works.
- `DatabaseStatus` runs `SELECT 1` and answers within 2 seconds. The read runs on its own thread and the caller waits for it with a timeout, because the timeout of the statement bounds neither the wait for a pooled connection nor a socket that stays silent. A thread that is stuck is abandoned and holds its connection until the driver gives up.
- The result is reused for 2 seconds, so the public route costs the database at most one read every 2 seconds whatever the request rate. This replaces a rate limit. Callers that arrive during a read wait for it and share its result. The lifetime is per server instance.
- The answer is `204` without a body, or `503` with the error body and the code `SERVICE_UNAVAILABLE`. The route is not `/actuator/health`: the actuator is outside the OpenAPI document and the SDK, and its content depends on its configuration. A later need, such as a version, can become a field of a `200` without breaking a caller that reads only the class of the status code.
- `StatusWithoutDatabaseTest` starts its own PostgreSQL container, because every `BaseWebTest` class shares one container and the test pauses and stops its own. A paused container keeps its connections open and silent, which is the case that the 2 seconds exist for.

## quiz-feed

- The feed is a read-through of quiz search, so quiz enrichment such as author name, taxon or preview must be added in the search use case only and relayed by the feed.
- The visibility rule is written three times in the quiz module (Criteria search path, native SQL search path, single-quiz read rule), and all three must change together.
- The feed order is the language rank (requested languages, then English, then every other quiz), then `created_at DESC`, then `id ASC`. The rank is computed by the quiz search (`languageRank` in `QuizPersistenceAdapter`), never in the `feed` module: ranking a page after the read would break pagination.
- `GetFeedUseCase` passes `languageRanking` as a list, even an empty one: an empty list ranks English first, and `null` would turn the ranking off and return the feed newest first.
- The feed always takes the native SQL search path because of the rank. No index serves a computed rank: the cost is a sort of the visible quizzes, to measure again if the feed slows down.
- The `feed` and `feed-api` tests set ArchUnit's `resolveMissingDependenciesFromClassPath` to false, because resolving the deep contract graph overflows the stack on recent JDKs.

## quiz-search

- Quiz search has two query paths (Criteria, and native SQL for a term, the liked filter or aggregate sorts): any new filter or visibility rule must be added to both sqlFilter and buildCriteria/authorizationCriteria.
- Author matches must stay ORed inside the full-text clause only, which is ANDed with the authorization group; moving the OR outside would widen visibility.
- The definition of popularity lives only in QuizPopularityMetric: change that component, not the query, the contract or the app.
- `SearchQuizzesQuery.languageRanking` orders by language rank ahead of the sort. Only the feed sets it: `QuizController.search` must never set it, so that `Accept-Language` changes neither the results nor the order of `GET /api/v1/quizzes/search`. It is not a `QuizSortField` value, because that enum is the public `sort` parameter.
- The language rank needs no clause in `sqlFilter` or `buildCriteria`: it removes no quiz, and its bind parameter belongs to the page query only, not to the count.

## species-search

- The species search writes the folded term and the languages as escaped SQL literals on purpose: with bind parameters PostgreSQL soon uses a generic plan that takes seconds on the full referential for short terms (TaxonPersistenceAdapter.searchMatching).
- The scientific and vernacular name sources of the species search are matched separately and joined with UNION ALL, because an OR across the two tables prevents the use of both indexes.
- The grouped previews read checks the fill queue before the image cache: in the reverse order, a fill ending between the two reads would be reported UNAVAILABLE for good instead of PENDING.
- A search asks for image fills even when no taxon of its page needs one (an empty page included), because that call is what drops the waiting fills of the same user's previous search.
- The SDK generates the preview status as one enumeration per model on purpose: sharing it with `enumAsRef` would rename `QuizDetailSpeciesDtoOut.ObservationsStatus`, which the app references.

## vernacular-names

- Parse each Accept-Language element alone and keep only its first range, because the JDK appends IANA aliases (nn also gives no-nyn), and look up the equivalence table before the JDK conversion, which cannot convert codes such as cmn or zsm.
- The language field of the read queries defaults to English, so a new endpoint that forgets to pass the parsed header compiles and silently serves English names; it must also declare the header and call varyByLanguage().
- `LanguagePreference.languages` always holds English, as the fallback of the names. `LanguagePreference.requested` holds English only when the header names it: use `requested` wherever the question is what the reader asked for (the language of a created quiz, the first rank of the feed), never `languages`.
- An equivalent code counts in the limit of 3 languages, in `languages` and in `requested` alike: `nb, fr, de` keeps `nob`, `nor` and `fra`, and drops German.
- `GET /api/v1/taxons/{id}/vernacular-names` reads the names with `FindTaxonPort.findVernacularNames`, a query on `taxon_vernacular_name` alone. It must not go through the taxon aggregate, which holds the names of the languages of one reader only. The names alone cannot tell a taxon without a name from an unknown id, so `GetTaxonVernacularNamesUseCase` reads the taxon first to answer `TAXON_NOT_FOUND`.
- The order of that read is a domain rule (`groupedFor` in `VernacularNameGroup.kt`), not a SQL `ORDER BY`: the groups follow `LanguagePreference.languages`, which already ends with English when the reader did not rank it, and the other groups follow the served code, not the stored one (`fry` is served `fy` and sorts after `fr`). The names of a group reuse the comparator of the single displayed name, so the first name of a group is the one the other reads serve.
- The served language code comes from the JDK: `readerLanguageCode` maps each ISO 639-3 code to the two-letter code that `java.util.Locale` gives, and leaves a code without one as stored. The JDK also lists withdrawn two-letter codes (`iw`, `in`, `ji`); the map keeps the current code of each language. A JVM started with `java.locale.useOldISOCodes=true` would serve the withdrawn ones.
- The read is public and has its own ClientAddressRateLimitFilter (`plantaludum.rate-limit.taxon-vernacular-names`, 60 per minute), on the servlet mapping `/api/v1/taxons/*` like the taxon read and the descriptions. The test `application.yml` lifts the limit.
- `TaxonReadRateLimitTest` and `TaxonVernacularNamesRateLimitTest` run with a period of one hour, not one minute: a bucket gives one request back every `period / requests`, so with the shipped period a test slower than a second sees its 61st request accepted. `ApplicationYamlTest` checks the shipped period and the defaults of the two properties classes.

## taxonomic-reference

- An import deletes and rewrites the vernacular names of every taxon it imports, so an archive without VernacularName.tsv erases their names without any warning.
- `--dry-run` ignores `--root` beyond checking the id format: it neither counts usages outside the root nor detects a root absent from the archive.
- A rank longer than 64 characters is not skipped like other invalid lines: it overflows the staging column and fails the whole ColDP import.
- A PostgreSQL connection carries one COPY at a time and the driver blocks forever on a second one, so the ColDP loader must end the current stream before writing to another.
- Some Catalogue of Life ids contain only digits, so a numeric id alone does not prove that a key comes from the GBIF backbone; always send the checklist key with a taxon key.
- Never add an update of the whole taxon aggregate: it loads only part of the vernacular names, so saving it would erase the other languages. Only the bulk import and the insert of a confirmed subspecies (`ensureColSubspecies`) may write taxa. No endpoint adds or changes a taxon: `POST /api/v1/taxons` was removed, with its use case, its insert and its request types.
- `GET /api/v1/taxons/{id}` is public. Its `permitAll` pattern `/api/v1/taxons/*` also matches `/api/v1/taxons/search`, which reads the caller, so `SecurityConfig` holds `GET /api/v1/taxons/search` → `authenticated()` before it. Removing that rule, or moving it after the public one, lets an anonymous request reach the search instead of getting `401`; `TaxonSearchTest` "an anonymous caller gets 401" guards it.
- The taxon read has its own ClientAddressRateLimitFilter (`plantaludum.rate-limit.taxon-read`, 60 per minute), registered on the servlet mapping `/api/v1/taxons/*` like the one of the descriptions. Its path pattern is `/api/v1/taxons/{id:(?!search$).+}`: without the lookahead, every search would use the allowance of the taxon read. `TaxonReadRateLimitTest` proves that searches are not counted. The test `application.yml` lifts the limit.
- `TaxonDtoOut.scientificName` is the full name, with its authorship, and `TaxonDtoOut.canonicalName` is the stored name without it (`taxon.scientific_name_canonical`, the column that the search and the lookup by canonical name match on). It is never computed by cutting the full name. The search serves the canonical name under another field name, `TaxonSearchDtoOut.scientificName`.
- `TaxonDtoOut.canonicalName` is nullable in the contract and never null from the taxon module, whose column is not null. Another producer of `TaxonDtoOut` may leave it null.

## observation-ingestion

- ./ingest gbif from-zip overwrites the fields of an existing observation with the archive values, even empty ones, whereas the ./enrich refresh keeps a stored value that GBIF no longer gives.
- ./ingest gbif from-zip --dry-run skips the taxonomy guard and the taxon and licence checks, so a successful dry run does not prove that the archive will be accepted.

## observation-enrichment

- Writers of observations must take their locks in this order to avoid deadlocks: batch coordinator advisory lock 661000, batch row, species rows by id, occurrence-id advisory locks (256 sorted buckets), then observation rows.
- The GBIF SDK enum for occurrenceStatus only knows PRESENT and ABSENT while GBIF returns DETECTED: read the raw JSON status when it matters, since the SDK model cannot represent it.
- GBIF echoes the OCCURRENCE_STATUS PRESENT of a download predicate as DETECTED and adds default fields, so predicates must be normalized before comparing them with the account's download history.
- The predicate JSON of a batch is fingerprinted when the batch is frozen: changing the predicate makes batches in flight unverifiable unless the previous form is still recognized during reconciliation.
- The 350 ms GBIF pace, the on-demand fetch queue and its circuit breaker live in the memory of one server, while the fast lane pace is shared through the database: running several replicas multiplies the on-demand rate.
- The server test configuration turns `observation.enrichment.search.enabled` and `observation.enrichment.photos.enabled` off so that no test calls the real GBIF. A test that needs the fetches must stub GBIF and turn the one it needs on itself.
- `GET /api/v1/observations/taxa/{taxonId}/photos` (`GetTaxonPhotosUseCase`) is public and can queue a GBIF fetch, so every condition of the queueing is a guard against an anonymous caller: first page only, registered species only (`TaxonResolutionPort.speciesOf` maps the id to itself), fewer than `top-up-below` photos, anti-retry guard read before the request. Do not relax one without the others.
- The photos read asks the scheduler with `FillLane.Photos`, which shares the queue, the bound and the fetch settings of `FillLane.Detail` and has its own switch (`MediaFillScheduler.Settings.photosEnabled`). The detail switch is off as shipped: a photos request sent with `FillLane.Detail` would be skipped.
- The photos read waits only when the species has no displayable observation and its ticket is not completed. `pending` is read before the last storage read, as in `GetTaxaPreviewsUseCase`, so that a fetch that ends in between is found by the next read.
- `GET /api/v1/observations/taxa/{taxonId}/images` still calls GBIF inside the request without a guard and needs a token. It must stay closed to anonymous callers; the public read is `/photos`.
- The tests of the wait of the photos read run on virtual time (`kotlinx-coroutines-test`, `runTest`): the fake ticket is completed by the test, never by a real delay.
- A GBIF download predicate of type `in` takes a `values` array of strings. The Catalogue of Life `checklistKey` must be set both in the `TAXON_KEY` predicate and at the root of the request.
- The GBIF download client follows no redirect by itself. Only the archive link may redirect, at most 3 times, to a trusted host and without the account credentials.
- `quiz_taxons_observations_enrichment_outbox` holds one row per request, not per quiz: one for the creation and one for each edit that adds species. Lease, acknowledge and retry by `id`, never by `quiz_id`. An edit row holds the added species only.
- The source id of an edit is `<quizId>:<UUID>` with the trigger `QUIZ_EDITED`. The quiz id alone cannot be reused: `taxon_observations_enrichment_request` keeps a permanent receipt per `(trigger_type, source_id)`, so the receipt of the first edit would swallow every later one without an error.
- No code reads `source_id` as a quiz id. Its readers in the `observation` module are `TaxonObservationsEnrichmentRequestStoreAdapter` (receipt), `TaxonObservationsEnrichmentBatchStoreAdapter` (joins on the full key) and `AcceptTaxonObservationsEnrichmentUseCase` (returned as received); the same three are the only ones to use `trigger_type`. The `./enrich` commands read neither. A new reader that needs the quiz takes the part before the colon.
- Before setting `TAXON_OBSERVATIONS_ENRICHMENT_ENABLED=true`, validate the request, the account history and the archive link against the real GBIF with one species: no such check is recorded.

## media-licensing

- The reuse rule exists in several forms that must change together: License.allowsReuse, REUSABLE_MEDIA_PREDICATE (also used by the draw of the photos of a game, for the seen photos too, and by the random photos of `GET /api/v1/observations/random-images`), the accepted licences of ImportDwcaUseCase and the SQL of EnrichmentTargets. All of them refuse ALL_RIGHTS_RESERVED, NO_DERIVATIVES and UNKNOWN.
- UNKNOWN stays in LicenseType although it is never stored or served: the GBIF adapter needs it for "nothing declared", and RefreshTaxonMediaUseCase reads it to keep the known licence of a stored photo. The photos still UNKNOWN after the merge are dropped by the refresh and by the persistence adapter (Observation.withoutUnknownLicences) before a write.
- The changeset observation-12-delete-unknown-licence-media deleted the UNKNOWN rows stored before this rule, without a possible rollback. Their observations stay, so some observations have no displayable photo: `./enrich status` counts them in observations_without_displayable_media.
- The random photos come from RandomPhotoPool, an in-memory pool of about 200 candidates per server instance, rebuilt at most once an hour from a `TABLESAMPLE SYSTEM` sample of `observation` (RandomPhotosPersistenceAdapter). The sample size comes from `pg_class.reltuples`, so a table never analyzed (reltuples -1) or under 50,000 rows is drawn with a full `ORDER BY random()`. A photo refused or reclassified stays in a pool for at most one hour.
- The rate limits of `GET /api/v1/observations/random-images` and `GET /api/v1/observations/photo-sources` are two instances of ClientAddressRateLimitFilter, each with its own path, its own buckets and its own properties (`plantaludum.rate-limit.random-images` and `plantaludum.rate-limit.photo-sources`, 30 requests per minute by default). The two description reads have theirs too (see species-descriptions). They are registered by RateLimitConfig, run before Spring Security and key their buckets on `request.remoteAddr`. Each limit is per server instance: several instances each apply their own limit. Behind a reverse proxy, `server.forward-headers-strategy` must be set (it is not yet), or every client shares the proxy address and one bucket.
- The OpenAPI examples of MediaDtoOut (`© Jane Doe (CC BY 4.0)`, `CC_BY_4_0`) do not match the served values, which look like `Jane Doe — CC_BY` and `CC_BY`.
- ./ingest replaces the stored media of an occurrence with those of the archive, including a missing credit, whereas the on-demand refresh and the enrichment archive keep a credit that is already known.
- Dataset information for credits. `gbif_observation_dataset` holds, next to `dataset_key`, the `title`, `doi`, `publisher_name`, `license` (the text GBIF gives, usually the address of a Creative Commons deed), `citation`, `metadata_read_at` (last complete reading), `metadata_next_read_at` (null for a dataset never read) and `has_displayable_photo` of each dataset (changeset observation-13-dataset-information). The importers and the enrichment still write `dataset_key` alone and never call GBIF for a dataset.
- The job `gbif-dataset-metadata` (GbifDatasetMetadataScheduler, RefreshDatasetInformationUseCase, `observation.dataset-metadata.*`) starts when the application is ready and runs a pass every 30 minutes, in its own coroutine. A pass recomputes `has_displayable_photo`, then reads from GBIF at most `batch-size` (50) datasets whose `metadata_next_read_at` is null or past. A complete reading replaces every field and sets the next reading 30 days later. A failed reading only moves the next reading one hour later. A dataset read without the name of its publisher gets its other fields replaced, keeps the publisher name it had, and is read again one hour later; `metadata_read_at` moves only on a complete reading. The publisher names are remembered for the length of a pass, a failed one included. The job is off unless `observation.dataset-metadata.enabled` is true: the shipped `application.yml` turns it on (`DATASET_METADATA_ENABLED`, true by default), the test one turns it off, and it never runs under the `cli` profile.
- GbifDatasetRegistryAdapter reads `/dataset/{key}` and `/organization/{key}` through the methods of the GBIF client, but parses the JSON itself. The client model declares `license` as an enumeration (`CC_BY_4_0`...), whereas GBIF answers with the address of the deed, so the model would read every licence as missing. The registry needs no GBIF account.
- `GET /api/v1/observations/photo-sources` (GetPhotoSourcesUseCase, DatasetInformationPersistenceAdapter.findPhotoSources) reads `gbif_observation_dataset` only, filtered on `has_displayable_photo`, ordered by `title IS NULL, lower(title), dataset_key`. The licence is served as a photo licence code through `LicenseType.parse`, and only for CC0, CC_BY, CC_BY_NC, CC_BY_SA and CC_BY_NC_SA. PhotoSourceDtoOut leaves a null field out of the JSON (`@JsonInclude(NON_NULL)`), unlike the other DTOs of the module, which write `null`.
- The citation text of GBIF holds the date of its reading ("accessed via GBIF.org on ..."). It is served as stored, so the date can be up to 30 days old.
- `gbif_observation_dataset.has_displayable_photo` is recomputed by one statement (DatasetInformationPersistenceAdapter.refreshDisplayablePhotoFlags): a join of `observation` and `observation_media` filtered by REUSABLE_MEDIA_PREDICATE, then an update of the rows whose mark changes. `observation.dataset_id` has no index on purpose, so the statement reads both tables once and not once per dataset. Measured on the dev database on 2026-12-25 (2.6 million observations, 3.2 million media, 17 datasets of which 9 have a displayable photo): 3.2 to 5.1 s while the machine ran other builds, 1.3 s for the same join alone on an idle machine.

## user-profiles

- Author names must be resolved with one batched UserProfileApi.getUsernames call per page, through user-api only, never through the user_profile table and never with a call to Keycloak.
- Keycloak 26.0.1 accepts only a day (yyyy-MM-dd) as dateFrom on the events endpoints, so the catch-up queries from the previous UTC day and filters on the exact event time itself.
- Keycloak events are only hints: always re-read the account state before writing, and advance the cursor only after every changed user was handled.
- The JWT converter casts the email, preferred_username, given_name and family_name claims to non-null strings, so the Keycloak client must always put all four in the access token.
- An author lookup failure is handled differently on purpose: it fails a search by name, but only leaves authorName null when names are attached to results.
- A row of user_profile has two dates. created_at is the time of the first write of the row, from a token or from Keycloak, and no later write changes it. registered_at is the createdTimestamp of the Keycloak account: only the catch-up and the reconciliation write it, the token path and the seeders never do. The member-since date is registered_at, or created_at while registered_at is null.
- registered_at is written by its own UPDATE after the conditional upsert, because the upsert is skipped when the username is unchanged or when the stored value is fresher, and the date must be written in both cases. A write without a date never erases a stored one.
- GET /api/v1/user-profiles/me and GET /api/v1/user-profiles/{id} go through the GetOwnUserProfile and GetUserProfile ports of the user module, not through UserProfileApi: no other module needs a profile with its dates.
- GET /api/v1/user-profiles/{id} is public and answers UserProfileDtoOut, a type of its own although it has the fields of OwnUserProfileDtoOut: a field added to the own profile must not become public.
- An id that is not a valid account id (the UserId rule) answers 404 USER_PROFILE_NOT_FOUND without a query, like an unknown id: a 400 would tell the caller nothing more. The message does not quote the id.
- The literal path /user-profiles/me wins over the /{id} template in Spring MVC, and SecurityConfig lists the /me rule before the public /* rule. "me" is shorter than a valid account id, so /{id} can never serve it.
- The token is recorded before the controller runs, so the first request of a new user already finds its row. memberSince is null only when that recording failed.
- Avatars are drawn by the plantaludum-avatar program of avatar-generator/, which the API runs as a child process (docs/avatar-generator.md). A deployment sets plantaludum.user.avatar.generator-path (AVATAR_GENERATOR_PATH), and may set plantaludum.user.avatar.enabled to false to run without the program.
- With enabled true, the user module runs `style-version` while its context starts and refuses to start when the program does not answer. This is a failure and not a warning, unlike the Keycloak catch-up, because a missing binary is a packaging mistake that would otherwise show only as accounts without avatars. application-cli.yml and the test configuration of server set enabled to false, so ./seed and the tests need no binary.
- The avatars live in user_avatar, a table of its own and not columns of user_profile: the username queries never load the image, and a later photo can be stored next to the generated avatar. Its foreign key to user_profile has ON DELETE CASCADE, so the catch-up and the reconciliation remove an avatar with its profile without knowing the table. A SEED profile is never deleted by them, so its avatar stays.
- The seed of an avatar is the id of its account, so two first reads at the same time generate the same image. The insert is ON CONFLICT DO NOTHING followed by a read: the loser of the race answers the row of the winner. The seed and the style version are stored with the image; a stored image is never generated again, so a new style version changes only the accounts without an avatar.
- An avatar is generated by the first read of the profile or of the image (EnsureUserAvatar), never in RecordSeenUserUseCase, which runs inside the JWT conversion and must stay fast and free of failure, and never by the seeders or the reconciliation: the first read covers demo profiles and accounts that never called the API. Nothing is generated for an id without a profile row, because the foreign key needs the row.
- An avatar that cannot be had never fails a profile read: avatarUrl is null. Only GET /api/v1/user-profiles/{id}/avatar fails, with USER_AVATAR_GENERATION_FAILED when no avatar can be generated or kept, and USER_PROFILE_LOOKUP_FAILED when the profile or the avatar cannot be read.
- avatarUrl is relative to the root of the API and built from the path constant, because the API does not know its public address behind a proxy. It ends with ?v={revision}. The image answers Cache-Control: public, max-age=31536000, immutable only when v is the stored revision, so whatever changes the image must also change the revision.
- The generator writes the references of the DiceBear output as xlink:href, because the SVG renderer of Skia does not follow a plain href and would draw the background alone. The stored avatars therefore differ from the DiceBear CLI output by that attribute and the xlink namespace only.
- The generator output is trusted only when the status is 0, the text starts with <svg and is at most 256 KB. The standard error of the program is discarded and never logged, because it can quote its input. The image is written as bytes with the content type image/svg+xml, without a charset parameter.
- The tests that need the real binary (ProcessAvatarGeneratorTest, UserAvatarConfigTest, UserAvatarTest in server) find it through AVATAR_GENERATOR_PATH or avatar-generator/target/release, and skip themselves when it is absent: Maven does not run Cargo. Run avatar-generator/build.sh first and check that the test report shows no skipped test.

## user-session

- The API converter reads email, email_verified, preferred_username, given_name and family_name as mandatory claims: a valid token that lacks one fails the request instead of giving an anonymous or partial user, so every Keycloak client used with the API needs the profile and email scopes.
- A permitAll rule does not make a bad token harmless: a request with an expired or invalid bearer token gets 401 even on the public feed, search and detail, so a client must omit the header to browse anonymously.
- GET /api/v1/user-profiles/{id} and GET /api/v1/quiz-statistics/{userId} are public and answer the same content to every caller: unlike the quiz routes, a token extends nothing. Their patterns in SecurityConfig are one segment wide (`/*`), so GET /api/v1/quiz-statistics keeps its role, and GET /api/v1/user-profiles/me is kept authenticated by a rule listed before the public one.
- GET /api/v1/user-profiles/{id}/avatar is public too, with a rule of its own (`/user-profiles/*/avatar`), because the public profile rule is one segment wide. It answers the same image to every caller. GET /api/v1/user-profiles/me/avatar reaches the operation with the id "me", which is not a valid account id, and answers 404.
- Roles have no hierarchy: ADMIN does not imply USER, so an administrator account also needs the USER realm role to like, play or create quizzes.

## user-relationships

- Two simultaneous friend requests for the same pair, or two simultaneous identical blocks, can both pass the existence check; the unique constraint then rejects the second write, and from reading the error mapping this surfaces as a 500, not a 409 (not tested).
- BlockApi has no consumer outside the user module: a block has no effect on friendships or quiz visibility until a feature calls it explicitly.
- Re-opening a declined friend request reuses its row and id because of the unique pair constraint, so persisting a sent request must handle both insert and update.
- Friend request and block targets are only checked for format, never against the profile mirror, so rows can reference ids without an account.

## quiz-play-records

- Recording a game does not apply the quiz read rule: any existing quiz id is accepted, so POST /api/v1/quiz-games answers 201 for another user's PRIVATE quiz and 404 for an unknown id, which reveals that the quiz exists, unlike the like and detail endpoints. The history does apply the read rule: such a game is listed with neither the name nor a photo of the quiz.
- The game, its mistakes and the progression are written in one transaction with plain SQL (`UserQuizGamePersistenceAdapter.record`), not through a Spring Data aggregate: the insert uses `ON CONFLICT (id) DO NOTHING` so that two simultaneous sendings of one game neither fail nor count twice, and the progression is one upsert that increments in the database.
- The game id comes from the client. A second sending by the same user answers 200 with the game first recorded, whatever the new body holds; the content is still validated first, so an invalid second sending is refused with 400. An id recorded by another user answers 409 `GAME_ID_CONFLICT`.
- lastPlayedAt is the latest finishedAt of the completed games (`GREATEST`), so a game sent late counts without moving it backward. finishedAt is supplied by the client and is not compared with the server clock.
- A game whose `startedAt` is before `quiz.species_changed_at` was played on species the server no longer knows. `RecordUserQuizGameUseCase` then skips the check of its mistakes against the species of the quiz and accepts up to `MAX_SPECIES` plants. The column is set only when the set of species changes: `updated_at` also moves on a rename or a new order, which would turn the checks off for no reason, and it is a local time without zone, while `startedAt` is an instant.
- `species_changed_at` is written by its own statement and is read-only in `QuizEntity`: the quiz DTO does not carry it, so saving the entity would erase it at the next rename.
- `startedAt` comes from the clock of the device. A device that runs ahead can send a game started before the edit with a later `startedAt`: the game is refused with 400 as if the edit had come first. A client can also back-date it to skip the check, on an edited quiz only.
- The numbers of a game are supplied by the client and only checked for consistency (counts against the settings and the mistakes, mistakes against the species of the quiz). Add a server check before building any ranking on them.
- Instants are truncated to microseconds before they are stored, so the answer to the first sending equals the game read back later.
- `errors` may be omitted from the body: `@JsonSetter(nulls = AS_EMPTY)` on the DTO makes this work, because the HTTP converter does not apply the Kotlin default value.
- The week of GET /api/v1/quiz-statistics is built in Kotlin (`PlayWeek`), not in SQL: the bounds of the week are converted to instants, the query reads the finished_at of the completed games of the user between them, and the games are grouped by local date in Kotlin. finished_at is a TIMESTAMP without zone, so an `AT TIME ZONE` in SQL would have to be applied twice and is easy to get wrong.
- A day of the week is a calendar date, not 24 hours: the week of a clock change lasts 167 or 169 hours and still has seven dates.
- completedGameCount is a COUNT on quiz_game. It is not the sum of quiz_progression.times_played, which would be a second source for the same number.
- The current week follows the clock of the server, and the day of a game follows the finishedAt sent by the client: a game sent with a wrong end time counts on a wrong day.
- The message of INVALID_TIME_ZONE does not quote the value received, because it is free text from the request.
- The statistics go through the GetUserQuizStatistics port of the quiz module, not through quiz-api: no other module reads them.
- GET /api/v1/quiz-statistics/{userId} is public and goes through the GetPublicUserQuizStatistics port, which first asks UserProfileApi.getUsernames for the id and answers 404 USER_PROFILE_NOT_FOUND when it is absent. This check is what keeps the games of a deleted account unreadable: quiz_game rows outlive the account, so without it the route would answer for any string. An id that is not a valid account id has no profile and gets the same 404.
- The public statistics are a path of their own, not a userId parameter on GET /api/v1/quiz-statistics: that route requires the USER role, and a route that is public or not depending on a parameter cannot be written in SecurityConfig, so the rule would move into the controller. The public operation is in PublicUserQuizStatisticsController because UserQuizStatisticsController carries the role on the whole class.
- USER_PROFILE_NOT_FOUND is declared twice, in user and in quiz, with the same code, so that a caller handles one code for a missing account. The profile check and the statistics read are two reads without a transaction: an account deleted between them is answered once with its figures.
- The profile is checked before the time zone, so an unknown user with an unknown timeZone answers 404, not 400.
- GET /api/v1/quiz-games accepts an optional `status` parameter, `COMPLETED` or `ABANDONED`, typed with `GameStatusDto`. Any other value fails the binding of the parameter and answers 400 before the use case runs, so the body is the default error of the framework, not an `ApplicationError`. `IN_PROGRESS` is refused the same way: a game in progress is never recorded.
- The status is one more condition (`AND status = :status`) on the page query and on the count query of `UserQuizGamePersistenceAdapter.findPage`, so the totals count the games of that status only. `idx_quiz_game_history (user_id, finished_at DESC, id)` still serves the read: the status is filtered on the rows of one user, already in order. The index does not hold the status, so do not expect an index-only scan.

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
- The language of a quiz is the first code of `LanguagePreference.requested` for the `Accept-Language` header of the creation request, so `nb` gives `nob` and `no` gives `nor`. Without a usable header the quiz has no language: the English fallback of the names is not used, because it would label as English every quiz created without a header. The language is never read from the body and never changes afterwards.
- The stored language is the language the author reads, not a language detected in the name: an author whose header says English and who writes a French name is ranked as English.
- In `QuizPersistenceAdapter`, a failure while saving the quiz and its outbox row must leave the transaction block as an exception and become an `Either` outside it. A `Left` returned inside `TransactionTemplate` commits instead of rolling back.

## quiz-management

- `LoadOwnQuizStep` serves the edit and the deletion, and its order matters: an unknown or unreadable quiz answers 404, then a readable quiz of someone else 403, then the body is validated (400). Answering 403 first would reveal that a private quiz exists. An official quiz has no owner, not even its editor.
- `LoadOwnQuizStep` is generic, and the workflow library finds the input type of a step by reflection: a generic step must receive its `inputClass`, otherwise it compiles and every run answers 500.
- `PUT` replaces the species as sent: a client that does not send the pinned observations back removes them.
- There is no version check: when an author edits on two devices, the last save wins and nothing warns.
- The edit and the deletion lock the quiz row first (`SELECT ... FOR UPDATE`). A quiz deleted between the read and the write throws `QuizMissing` out of the transaction, which rolls it back, and answers 404.
- An edit deletes and inserts the rows of `quiz_species` again. PostgreSQL may write them in freed space, so a read without an order can shuffle them: `QuizPersistenceAdapter` sorts them by their generated id, which follows the order sent.
- A deletion is final and has no trace. `quiz_like` and `quiz_progression` hold the quiz id without a foreign key, so the adapter deletes them itself: a new table that refers to a quiz must be added there. The likes of other users disappear without a notice.
- The games stay in `quiz_game` after a deletion: the history lists them without a name and without a photo, and the statistics still count them. A game played on a deleted quiz but not sent yet answers 404, like any unknown quiz.

## quiz-play

- `POST /api/v1/quizzes/{id}/game-photos` shuffles the observation ids of a species before it checks their images (`ObservationPersistenceAdapter.drawDisplayCandidates`): checking every image first costs about four times more on a species with thousands of observations. `OFFSET 0` in the shuffled subquery keeps the planner from moving the checks below the sort; do not remove it.
- One statement draws for every species of the quiz, and the drawn observations and their media are read in two queries (`loadByIds`), where the repository would read the media of each observation in its own query. The seen ids are sent as two parallel arrays (taxon, id) and compared per species: an id listed for another species is not excluded.
- The shuffle lists every observation id of a species, so it must be answered by the `(species_taxon_id, id)` and `(taxon_id, id)` indexes alone. This holds only where the visibility map of `observation` is set (see `observation-11` in the Liquibase notes). In `EXPLAIN (ANALYZE)`, a `Bitmap Heap Scan on observation` or a large `Heap Fetches` under the two index scans means the table needs a `VACUUM`.
- Measured on the local database (PostgreSQL 17, 2.6 million observations), 6 photos per species, once warm. On a quiz of 9 species (700 to 7,700 observations each): about 0.07 s per request in 14 queries, the same with 500 seen ids per species; before the single statement and the vacuum, 0.36 s in about 75 queries, and about 3 s for a first game on species not read yet. On a quiz of the 10 species with the most observations (8,100 to 15,600 each): 0.14 to 0.18 s per request, the same with 500 seen ids per species, and 0.50 s for the first request after the API starts; the request took 0.67 to 0.80 s before. The limit of the spec is 300 ms once warm. If the species grow much larger, limit the shuffle to a random range of ids.
- The draw has no GBIF port and no write port. A species whose photos are not stored yet has an empty list, and the quiz detail is what fills it.
- The photos pinned by the author of a quiz have no priority in a game, unlike in the detail.
- The id of a photo is the id of its observation: a draw gives one image per observation, the first displayable one by media id, as in the detail.

## usage-analytics

- An account without a row in `usage_statistics_consent` has not answered: the table never holds a "not answered" row, and `GET /api/v1/usage-statistics-consent` answers `200 NOT_ANSWERED` for it, not `404`.
- The table has no foreign key to `user_profile`: an answer can be recorded before the profile of the account is, and a token whose profile was never stored can still record one.
- The answer is removed where the profile is, in `SyncUserProfilesUseCase.removeAccountData`: when the directory no longer knows an account touched by an event, and for each profile row that a full reconciliation deletes. The catch-up removes the answer even when no profile row exists. A full reconciliation starts from the profile rows, so it does not find an answer whose account has no profile row.
- A token of a deleted account that is still valid reads `NOT_ANSWERED` after the removal. Only a new `PUT` stores an answer again. The same request also brings the profile row back through the token path, so the next full reconciliation removes both.
- `PUT` reads its body as a raw JSON object and checks that `accepted` is a JSON boolean. Binding the body to `RecordUsageStatisticsConsentDtoIn` would turn `"true"`, `1` or a missing property into a boolean. The DTO stays only to describe the body in the OpenAPI document.
- `answered_at` is set from the server clock at each write and returned as PostgreSQL stores it, in microseconds, so that the answer of a `PUT` equals the answer of the next `GET`.
- The endpoints, the port and the workflows live in `user`, not in `user-api`: no other module reads the answer.
- The new code logs nothing. The answer is never a log field, and the error returned for a storage failure names the error class only, because the text of a database error can quote stored values.

## app-feedback

- `feedback` is a module without a `feedback-api`: no other module sends or reads a feedback. Its incoming port `FeedbackApi` is public only so that the public controller can receive it. `FeedbackApiConfig` registers it with `ModuleApiRegistry.register` and exposes the proxy the registry hands out as the bean, so a submission is measured as the use case `submit` without an `adapter.out.module` class.
- The controller passes the email of the token to the use case and nothing else of the caller. The command has no account id, so neither the use case nor the store can keep or log it, and `DependencyRuleTests` refuses any use of `user-api` outside the web adapter. The email is kept only with `contactAllowed: true`, and a true answer without a token keeps no identity instead of answering `400`. The email of the token can be stale: it is the one the authentication server stated when the token was issued.
- `SubmitFeedbackCommand.toString()` is overridden: the generated one would hold the message and the email.
- The controller reads its body as a raw JSON object, as the usage statistics consent does. Binding to `SubmitFeedbackDtoIn` would turn `"true"` or `1` into a boolean and a number into a text, and a missing field would be refused alone by the framework instead of being named with the other refused fields. The DTO only describes the body in the OpenAPI document. A body that is missing or is not a JSON object keeps the `400` of the framework.
- Lengths are counted with `String.length` (UTF-16 code units) after `trim()`. A client that counts another way disagrees with the API on a message close to a limit.
- `FeedbackRateLimitFilter` is added to the security chain after `BearerTokenAuthenticationFilter`, as `CallerIdentityFilter` is. `ClientAddressRateLimitFilter` runs before the chain and cannot know the account. It is built inside `securityFilterChain` and is not a bean: Spring Boot would register a filter bean a second time, outside the chain, where every caller is anonymous. A request with an invalid token never reaches it.
- The bucket uses `refillIntervally`, not `refillGreedy`: a greedy refill gives one request back every 12 minutes and lets a 6th through within the hour. `idle-expiry` (`PT2H`) must stay longer than `period`, or an idle caller is forgotten and gets a full bucket early.
- The limit is per server instance and is lost at a restart. The client address is `request.remoteAddr`: behind a reverse proxy, every anonymous caller shares the address of the proxy, so 5 anonymous feedbacks per hour for everyone, until `server.forward-headers-strategy` is set. That is a deployment decision.
- The test `application.yml` raises the limit, because every test client has the address 127.0.0.1. `FeedbackRateLimitTest` sets the shipped values and gets its own context.
- The table `feedback` is the record and the outbox. A row is `pending`, `forwarded` or `rejected`. The claim, the 60 second lease and the ownership check on every write copy `QuizTaxonsObservationsEnrichmentOutboxAdapter`; leases are timed by the clock of the database. One call to Linear lasts at most 20 seconds (5 to connect, 15 to read), under the lease, so the forwarding has no heartbeat.
- A `forwarded` row keeps its type, its dates and the issue identifier only: the message, the device information and the email are set to null in the statement that records the issue, and a check constraint refuses anything else. Linear is the record from then on.
- Forwarding is at least once. When the API stops after Linear created the issue and before the row is marked, the lease expires and the feedback is forwarded again: a duplicate issue appears in Triage. Linear offers no idempotency key.
- A retry waits `min(3600, 30 × 2^min(attempts, 7))` seconds, or the `Retry-After` of Linear when it is longer (bounded to one day). There is no attempt limit. A `WARN` is logged once, at the fifth failure of a feedback.
- How an answer of Linear is sorted (`LinearIssueTracker`):

  | Answer | Sorted as |
  |---|---|
  | `data.issueCreate.success` true with `issue.identifier` | created |
  | no answer, timeout, connection error | tried again |
  | HTTP `401`, or an error with `extensions.code` `AUTHENTICATION_ERROR` or `extensions.type` `authentication error` | tried again, and the token is dropped |
  | HTTP `429` or `extensions.code` `RATELIMITED` | tried again, after `Retry-After` |
  | HTTP 5xx, `INTERNAL_SERVER_ERROR`, `FORBIDDEN`, the types `forbidden`, `internal error`, `network error`, `lock timeout`, `usage limit exceeded`, `feature not accessible`, `bootstrap error`, `unknown`, `other` | tried again |
  | `extensions.code` `INPUT_ERROR` or `BAD_USER_INPUT`, `extensions.type` `invalid input` or `user error` | refused: the feedback is set aside |
  | any other error, `graphql error` included, and an answer without an issue | tried again |
  | the token endpoint fails, whatever the reason | tried again |

  The Linear documentation names only `RATELIMITED` (with HTTP `429` and `Retry-After`) and the `401` of a revoked token. The other codes and types are the error types of the Linear TypeScript SDK and were not observed on a real answer. An unknown error is tried again, never dropped.
- A wrong identifier in the configuration (team, project, state or label) is an input error for Linear, so each feedback forwarded meanwhile is set aside as `rejected`, with an `ERROR` record that holds its id. A `rejected` row is kept whole. After fixing the configuration, `UPDATE feedback SET status = 'pending', next_attempt_at = now() WHERE status = 'rejected'` queues them again.
- The scope of the token is `read,issues:create`. A token request with other scopes replaces the tokens of the application in the workspace, so every process that uses the application must ask for the same scopes.
- An issue created without a state takes a default state of the team, so `stateId` is always sent.
- Nothing of a feedback is logged: a record names it by `feedback.id`. The reason of a failure is a code or a class name, never a text of Linear, which can quote the title of the issue. `FeedbackLinearProperties.toString()` masks the client secret.
- Without one of the nine `LINEAR_FEEDBACK_*` values, the scheduler bean does not exist (`LinearConfigured` condition), a `WARN` at the start names the missing properties, and the endpoint still stores. The stored feedbacks are forwarded by the first start that has the nine values. The command line tools (`cli` profile) never forward.
- `plantaludum.feedback.linear.base-url` exists for the tests, which point it at a local server. The shipped value is `https://api.linear.app`.
- `FeedbackForwardingIntegrationTest` closes its context after the class and runs late: every `BaseWebTest` class shares one database, and a forwarding left running would erase the rows another class is checking.

## species-descriptions

- `species-description-api` holds only `SpeciesDescriptionImportApi`, which `./ingest` drives from `server`. The two reads go through `SpeciesDescriptionReadApi`, a public port of the implementation module, because only its own controller calls them. Both are registered with `ModuleApiRegistry.register` in `SpeciesDescriptionApiConfig`, and the beans are the proxies the registry hands out, as in `feedback`.
- `taxon_description_value.taxon_id` has no foreign key to `taxon`: the module does not read the tables of `taxon`. The existence of a taxon is asked through `TaxonApi.getTaxaWithIds`, which leaves out an id that is unknown or cannot be a taxon id, where the read of one taxon answers an error for the second case.
- The texts (`description_label`) are keyed by path and are not tied to a schema version, so a translation outlives a schema load. A load replaces the rows of origin `BOTASCOPIA` only. The label of a list item is stored at the path of its list followed by `[]`.
- The schema is held in memory by `CurrentDescriptionSchema` and reloaded when `SchemaRevision` changes: the id of the current version, the number of labels and the latest `updated_at` of a label. The trigger `description_label_touch` sets `updated_at` to `clock_timestamp()` on every insert and update, so a label changed by hand in SQL is seen without a restart. The count is there for a deleted label, which changes no `updated_at`.
- The `ETag` of the schema is the first 16 bytes, in hexadecimal, of the SHA-256 of the revision and of the requested languages. `If-None-Match: *` and a weak tag (`W/"..."`) answer `304` too.
- Both reads are public and each has its own ClientAddressRateLimitFilter (`plantaludum.rate-limit.taxon-description`, 60 per minute, and `plantaludum.rate-limit.description-schema`, 10 per minute). The filter runs before the controller, so every request counts, a `304` and a `404` included.
- ClientAddressRateLimitFilter takes a path pattern and matches the decoded request path with `PathPattern`, as Spring MVC does. Comparing the raw request URI with the path lets a caller escape the limit by writing one letter of the path percent-encoded (`descriptio%6E`): the controller still answers. A path with a variable (`/api/v1/taxons/{id}/description`) cannot be a servlet mapping, so RateLimitConfig registers its filter on the prefix `/api/v1/taxons/*` and the filter keeps its own requests.
- The test `application.yml` lifts both description limits, because every test client has the address 127.0.0.1. `DescriptionRateLimitTest` sets the shipped values and gets its own context; it has one test method, because the buckets last for the whole class.
- The read of a description checks the `verification` filter before the taxon: a wrong filter on an unknown taxon answers `400`.
- A request without `Accept-Language` gets English texts when they exist, else French: `LanguagePreference.languages` always ends with English, and French is the last fallback because every text of Botascopia is in French.
- A `TAXON_NAME` value is served with `taxonId`, resolved at read time and never stored: the referential changes between imports, and a stored id would need every import of the referential to rewrite the descriptions. `GetTaxonDescriptionUseCase` collects the names of the values it serves, after the verification filter, and asks `TaxonLookupPort.acceptedTaxaByCanonicalName` once for all of them; a description without such a value makes no call. The match is exact, on the name as entered: a name with exactly one accepted taxon, of any rank, gets its id, a name with none or several gets null.
- A failing lookup of those names leaves every `taxonId` null and the read still answers `200`: the ids only link a name to its taxon. This differs from the check that the described taxon exists, in the same use case and through the same port, whose failure fails the read.
- A value is stored as JSON whose shape depends on the kind of its field. The kind is not stored with the value: it is read from the current schema, and a value whose field changed kind is left out of the answers, not converted.
- The export is read as ISO-8859-1 so that no byte is lost, then each cell is decoded by `ExportText`: `\ddd` gives a byte, the bytes are read as UTF-8, and a byte that is not valid UTF-8 is read as Windows-1252. Reading the file as UTF-8 would replace those bytes before they can be repaired.
- The `Author` column is dropped inside `CsvRecords`, which returns only the cells of the wanted columns. No object of the import can hold an e-mail address, so no log line or error message can print one. Keep it so when a column is added.
- The `Source` cell is split on `;` outside double quotes. A source that holds a `;` is written between quotes with its own quotes escaped by a backslash. A `ref:` source is one or two quoted texts, a title then its authors, stored as `title, authors`.
- `description_source` is unique on `(kind, md5(reference))`, not on the reference: some references are longer than the size a b-tree index accepts.
- The merge of an import is set-based: the lines are copied into a temporary table, then joined with the stored values to plan each insert, update or unchanged row. `ANALYZE` runs after each temporary table is filled; without it the planner chooses nested loops and 5,000 values take 25 s where they now take 1 s.
- When two lines give a value to one taxon and path, the last line of the file is written and the others are counted as `duplicate value`. A real run finds them in SQL, a dry run in memory.
- `CanonicalName` keeps the marker and the name of a division of a genus (`Taraxacum sect. Taraxacum`). Without it the section is read as its genus, and its lines are merged with the ones of the genus as duplicates.
- A schema version loaded earlier and replaced since is deleted and reloaded from its file when it is loaded again: its rows are then the ones of the file read now, not the ones of the first load.
- A taxon id that holds `%` is refused with `400` by the HTTP firewall before it reaches the controller, so `TAXON_NOT_FOUND` is never answered for it.
- The schema script clones with `--no-checkout` and reads the files of a commit with `git show <commit>:<path>`, so a run does not depend on the working tree of the clone.
