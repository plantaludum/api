# Observation module: domain review and design decisions

Date: 2026-07-04

## Context

`observation`/`observation-api` are untracked, pre-alpha scaffolding (mirrors
the state `taxon`/`taxon-api` were in before their own fix-up round):
`ObservationId`/domain/ports/workflows/adapters exist only as empty or
placeholder files. The target domain model is described in
`docs/domains/observation/plantaludum-observation-context-2.puml`.

Purpose of this bounded context: cache GBIF occurrences (`dwc:Occurrence` +
Multimedia extension) and their media references locally, so the quiz
feature can pull images for a taxon without hitting the GBIF API on every
request (rate-limit risk with many concurrent mobile users).

## Review of `plantaludum-observation-context-2.puml`

Issues found and corrected in `plantaludum-observation-context-3.puml`:

- `TaxonId.value` was typed `String`; the real type (`taxon-api`) is
  `SimpleType<Long>`. Fixed to `Long`.
- The legend's "L'ACL (module `:api`)" referenced a Gradle Android
  `:api`/`:data` module convention that doesn't exist in this Maven repo —
  looks copied from an unrelated project. Reworded: the ACL is an outbound
  adapter of `observation` itself (`adapter.out.gbif`), not a separate
  module.
- `ObservationRepository` conflated the applicative port with the technical
  repository, and returned raw nullable/`Unit` instead of
  `Either<WorkflowError, T>` — inconsistent with the `FindTaxonPort`/
  `TaxonEventPort` pattern already established. Split into
  `FindObservationPort`, `FindMediaPort` (read side) and
  `ObservationEventPort` (write side, generic `<T: ObservationEvent>` like
  `TaxonEventPort`), all Either-wrapped.
- `findImagesByTaxonId(taxonId, onlyReusable: Boolean)` used a boolean flag
  parameter, against `AGENTS.md`'s explicit guidance against flag-based
  modeling. Replaced with `MediaReusePolicy { ANY, REUSABLE_ONLY }`.
- No pagination/limit on list queries. Added `limit: Int` to
  `findImagesByTaxonId` — a quiz needs a bounded sample, not the full
  history of a popular taxon.
- `observation`/`observation-api` `pom.xml` were missing the `taxon-api`
  dependency needed for `TaxonId`.
- `GbifReference` in this module (`gbifID`/`datasetKey`, GBIF Occurrence API)
  is unrelated to `taxon`'s `GbifReference` (`usageKey`/`nubKey`/
  `parentKey`/`acceptedKey`, GBIF Species API) despite the shared name — no
  code sharing between the two, noted to avoid confusion.
- `OccurrenceStatus` (`PRESENT`/`ABSENT`) removed from the persisted
  aggregate: the GBIF ACL never translates an `ABSENT` occurrence into an
  `Observation` (no usable media), so the field carried no observable value
  once inside the aggregate. The status check becomes an ingestion-time
  filter in `adapter.out.gbif`, not a domain field.
- Added the (previously unmodeled) ingestion boundary:
  `GbifOccurrenceClientPort` (the real ACL, outbound to GBIF) and a note on
  how `observation` resolves an internal `TaxonId` to the `gbifUsageKey`
  GBIF's occurrence search actually needs (via `TaxonApi`, in-process,
  `adapter.out.module`).

## Decisions (resolved with user, 2026-07-04)

- **Media storage scope**: metadata cache only. `MediaItem.url` stays the
  external source URL (iNaturalist/Pl@ntnet/GBIF CDN) — no re-hosting, no
  blob storage port. The stated goal is avoiding GBIF API rate-limiting, not
  building a media proxy/CDN. Mobile clients load images directly from the
  source URL. (Revisit only if broken-link/CDN-latency problems show up in
  practice — that would need a `MediaStoragePort` + blob adapter, deliberately
  out of scope here.)
- **`ObservationId` identity**: generated locally, independent of `gbifID`.
  Dedup/upsert against GBIF goes through
  `FindObservationPort.findByGbifId(gbifID: Long)`, not through the id
  itself. Keeps the door open to ingesting from sources without a stable
  GBIF-shaped identifier later (e.g. directly from iNaturalist/Pl@ntnet).
  `MediaId` is generated too — GBIF's Multimedia extension has no stable
  per-media identifier at all (only a URL), so there's no natural-key option
  there regardless.
- **Ingestion trigger**: hybrid, updated 2026-07-04.
  - **Eager, at taxon registration**: once `RegisterTaxonCommand` succeeds,
    `taxon` triggers `observation` to pre-fetch a handful of observations
    (e.g. 5-10 — exact number is an implementation-round detail, not a domain
    decision) for the new taxon's `gbifUsageKey`, so the quiz has something to
    show immediately rather than paying the GBIF round-trip on the first
    quiz request. This is best-effort: a failure (GBIF down, zero
    photographable occurrences for a rare taxon) must not fail taxon
    registration itself — `RegisterTaxonUseCase` inspects the `Either` result
    of the ingestion call (per `AGENTS.md`, the error path isn't discarded,
    just not propagated into the overall registration result) and logs a
    warning on `Left`.
  - **Lazy, on demand**: unchanged from the original decision. If the cache
    still doesn't have enough images when the quiz asks (taxa registered
    before this existed, or the eager pre-fetch came up short), `observation`
    tops it up synchronously the same way.
  - No scheduled batch job in either case.
  - **Cross-module wiring**: `taxon` has no existing mechanism to react to
    its own `TaxonRegisteredEvent` other than the synchronous
    `TaxonEventPort.handle(...)` call already in `RegisterTaxonUseCase` — this
    repo has no Spring `ApplicationEventPublisher`/`@EventListener` pub-sub
    layer (checked: none of `common`, `taxon`, `user` use one), so the
    decoupled-event route isn't available for free. Following the same
    pattern already used for `taxon` → `user-api` (`HasRole`), `taxon` will
    depend on `observation-api` and reach `observation` through a new
    outbound port (e.g. `application/port/out/ObservationIngestionPort` in
    `taxon`), implemented in `taxon`'s `adapter/out/module` via
    `ModuleApiRegistry.require<ObservationApi>()` — keeping
    `RegisterTaxonUseCase` itself free of direct `ModuleApiRegistry` usage,
    consistent with `taxon`'s own
    `confineModuleApiRegistryToBoundaryAdaptersAndConfig` ArchUnit rule.

## GBIF SDK integration (resolved 2026-07-04)

`org.plantaludum.gbif:gbif-api-kotlin-sdk-jvm` (Kotlin Multiplatform, Ktor
client, `GbifClient` entry point) is the ACL's HTTP layer. Decided/fixed in
this round:

- **Dependency scope**: the root `pom.xml` had the SDK declared twice —
  unconditionally in the parent's own `<dependencies>` (inherited by *every*
  module, including `-api` modules that must never make HTTP calls) pinned to
  the stale `0.1.1`, and separately in `<dependencyManagement>` pinned to the
  correct `0.1.2` (a no-op, since the direct `<dependencies>` entry's explicit
  version wins over `dependencyManagement` for that same pom). Fixed: removed
  the direct entry, kept `0.1.2` as the single managed version, and added an
  explicit dependency only to `observation/pom.xml` (plus `taxon-api`, for the
  `TaxonId` type `Observation.taxonId` needs) — the only module that will ever
  call GBIF.
- **Endpoint choice**: `GbifClient().occurrence.search.searchOccurrence(taxonKey = listOf(gbifUsageKey), mediaType = listOf("StillImage"), occurrenceStatus = PRESENT, limit = N)`
  → typed `Occurrence` results (with embedded `media: List<MediaObject>`,
  `license`, `identifiers`, etc. already parsed). Deliberately not
  `OccurrenceSpeciesMultimediaResourceApi.listMultimediaBySpecies(...)` (the
  `/occurrence/experimental/multimedia/species/{taxonKey}` endpoint) — it's
  marked experimental and returns an untyped `List<Map<String, JsonElement>>`
  with no request-side `PRESENT`/`ABSENT` filter, so it would need its own
  manual parsing for no real benefit over the regular typed search.
- **Client wiring**: `observation/config/GbifClientConfig.kt` provides a
  single Spring-managed `GbifClient` bean (`@Bean(destroyMethod = "close")` —
  it owns a Ktor `HttpClient` and connection pool, so it must be a singleton,
  not built per call) with `HttpTimeout` configured, and its base URL/timeouts
  externalized as `observation.gbif.*` properties (defaults: production GBIF,
  5s connect / 15s request) — the SDK also exposes `GbifClient.UAT_BASE_URL`
  for pointing at GBIF's test environment if that's ever useful for manual
  QA.
- GBIF's occurrence/species search endpoints used here require no
  authentication (`requiresAuthentication = false` in the generated client),
  so no API key/credentials wiring is needed for the ACL itself — only the
  existing GitHub Packages credentials (`~/.m2/settings.xml`, already present)
  to resolve the SDK artifact at build time.

## Implemented (2026-07-04)

Everything described above is built end-to-end and wired into `server`:

- Domain (`Observation`/`MediaItem`/`Location`/`Identification`/`License`/
  `GbifReference`, sealed-ADT + delegation, `CachedObservation`).
- `application/port/out`: `FindObservationPort`, `FindMediaPort`,
  `ObservationEventPort` (`saveAll`, not the generic `<T: Event>` shape —
  batch-of-observations doesn't fit that pattern, see inline KDoc),
  `GbifOccurrenceClientPort`.
- `application/workflows`: `IngestObservationsForTaxonUseCase` (dedups by
  `gbifId` before persisting) and `GetImagesForTaxonUseCase` (read-through:
  serves cache, tops up via ingestion if short, falls back to whatever's
  cached — even empty — if the top-up itself fails; "insufficient" = fewer
  cached reusable images than the requested limit).
- `adapter.out.gbif.GbifOccurrenceClientAdapter`: real ACL against
  `occurrence.search.searchOccurrence`, tested against a canned response via
  Ktor's `MockEngine` (`GbifOccurrenceClientAdapterTest`) rather than live
  GBIF — the automated suite must stay deterministic/offline.
- `adapter.out.persistence`: `ObservationEntity`/`MediaRecord` (Spring Data
  JDBC, `@MappedCollection` child table), `ObservationPersistenceAdapter`,
  `db.changelog-observation.yaml` (unique `gbif_id` for dedup, FK cascade on
  the media child table).
- `ObservationApi` (`ingestObservationsForTaxon`, `getImagesForTaxon`) wired
  through `ModuleApiRegistry` the same way as `TaxonApi`.
- Registration trigger: `taxon` depends on `observation-api`; a new
  `ObservationIngestionPort`/`ObservationIngestionAdapter` pair in `taxon`
  calls `ObservationApi.ingestObservationsForTaxon` after a successful
  `RegisterTaxonCommand`. Best-effort by construction at two levels — the
  adapter catches any exception (including a missing `ObservationApi`
  registration) and turns it into `Left`, and `RegisterTaxonUseCase` only
  logs that `Left`, never propagates it.
- `server`: `observation` dependency + `ObservationModuleConfig` import;
  removed a dead commented-out `GbifClient` bean and a redundant direct SDK
  dependency in `server/pom.xml` that predated this module (superseded by
  `observation`'s own client config).
- One correction made mid-implementation: `ObservationId.of` originally
  required `isPositive()` (copied from `TaxonId`), which rejected the `0L`
  placeholder id used for not-yet-persisted domain objects (same pattern as
  `TaxonRegisteredEvent(taxonId = 0L, ...)`) — relaxed to
  `isGreaterThanOrEqualTo(0L)`, since `0` is a deliberate sentinel here, not
  an invalid value.

Full reactor `mvn test`: every module green except two pre-existing,
unrelated `server` failures (`ApplicationTests`, `ModulithHierarchyBootTest`
— both fail on a missing `JwtDecoder` bean when booting the raw production
config without `BaseWebTest`'s fake; predates this work). Confirmed the live
eager GBIF trigger does not break or hang the existing
`web.integration.taxon.TaxonTest` suite in this sandbox (no network egress
assumed) — failures are swallowed and logged, not propagated.

## `TaxonId` == GBIF usage key (added 2026-07-04, after web adapter work)

Key invariant, stated by the user: **a taxon's own id in Plantaludum IS its
GBIF usage key** — GBIF is Plantaludum's reference taxonomy, not just a data
source it happens to import from. Changes made:

- `taxon`: `RegisterTaxonUseCase` assigns `TaxonRegisteredEvent(taxonId =
  dto.gbifReference.usageKey, ...)` directly — no more DB auto-increment
  placeholder (`taxonId = 0L`). `TaxonPersistenceAdapter` does an explicit
  `JdbcAggregateOperations.insert()` (not `TaxonRepository.save()`) because
  Spring Data JDBC's `save()` decides insert-vs-update by whether the id
  looks "new", which is ambiguous once the id is a natural key assigned up
  front rather than auto-generated. `db.changelog-taxon.yaml`'s `id` column
  lost `autoIncrement: true`; the now-redundant separate `gbif_usage_key`
  column was dropped entirely (domain reconstruction uses `id` for
  `GbifReference.usageKey` instead). `findByGbifUsageKey` (port + repository
  method) was removed as redundant with `findById`.
- `observation`: `gbifUsageKey` dropped as a separate field from
  `IngestObservationsForTaxonCommand`, `GetImagesForTaxonQuery`, and
  `GbifOccurrenceClientPort.fetchObservations` — `taxonId` is passed straight
  through to GBIF's `taxonKey` search parameter. This is also what made the
  web adapter (below) simple: no `TaxonLookupPort`/cross-module resolution
  needed, since the caller-supplied `taxonId` already is what GBIF's API
  wants.
- `taxon`'s `ObservationIngestionPort`/`ObservationIngestionAdapter` simplified
  the same way (no `gbifUsageKey` parameter).

## `adapter.in.web` (added 2026-07-04)

Two endpoints, `user-api` added as a dependency for `HasRole`:

- `GET /api/v1/observations/taxa/{taxonId}/images?limit=N` — any authenticated
  user; serves the read-through cache (`GetImagesForTaxonUseCase`). An
  unknown/unregistered `taxonId` isn't treated as 404 — it just yields an
  empty list (GBIF's search returns nothing for it too), since there's no
  cheap local way to distinguish "not a real taxon" from "no images yet" and
  both deserve the same response.
- `POST /api/v1/observations/taxa/{taxonId}/ingest?limit=N` —
  `@PreAuthorize(HasRole.ADMIN)`; manual/forced refresh for ops (e.g.
  backfilling taxa registered before this module existed), returns
  `ObservationsIngestedEvent` (`ingestedCount`).

No browsing endpoint for full observation metadata (GPS/identification) —
still out of scope, the module only exists for the quiz's media gallery.

## Deferred (not built, no consumer yet)

- `ObservationDtos`/`ObservationApi` shape a future quiz module would
  actually consume (`MediaDtoOut` exists but is minimal/provisional).
- Media re-hosting/blob storage (explicitly out of scope per the "metadata
  cache only" decision above) — revisit only if broken-link/CDN-latency
  problems show up in practice.
- Any scheduled/batch ingestion path — the hybrid eager+lazy trigger was a
  deliberate choice, not a placeholder.
