# Enrichment catch-up (`./enrich`)

Operational, one-shot maintenance for the three enrichment debts left by
"enrichment only happens at registration":

| Chantier | Debt | What `./enrich` does |
|---|---|---|
| **A** | A quiz taxon with no cached observation has no preview image. | Adds missing observations (up to 10 per taxon) from GBIF. |
| **B** | Taxa registered before `3c49ab8` never got a French vernacular name. | Looks the name up on GBIF, never overwrites an existing one. |
| **C** | 417 media rows created before `5875934` kept `license_type = UNKNOWN`. | Re-parses cached media licences in the same GBIF pass as A. |

A and C share one use case and one GBIF round trip per taxon, so they cannot
diverge. B is a separate bounded context (`taxon`) with its own state.

Nothing here is a scheduled job: there is no `@Scheduled` in this repository.
A backfill is an execution, never committed data.

## Prerequisites

The target PostgreSQL must be up and **migrated** — exactly like `./seed`.
Spring Boot 4 does not run Liquibase on startup, so:

```bash
docker compose -f dev/docker-compose.yaml up -d postgres
mvn -N liquibase:update          # root aggregator; the plugin is declared there
```

`mvn -N` (non-recursive) matters: `mvn -pl server liquibase:update` does not
find the plugin configuration because the plugin is declared on the root
project only.

Then:

```bash
./enrich status                  # counters + last-outcome diagnostics
./enrich media --dry-run         # list A ∪ C targets, no GBIF call
./enrich media                   # backfill media + licences
./enrich vernacular --dry-run    # list taxa without a French name
./enrich vernacular              # backfill French names
```

Options common to `media` and `vernacular`:

| Option | Effect |
|---|---|
| `--taxon <id>` | Single taxon (GBIF usage key = taxon id). |
| `--force` | Bypasses the anti-retry guard only. It never overwrites an existing vernacular name, and never degrades a known licence to UNKNOWN. |
| `--dry-run` | Prints `WOULD_REFRESH taxon=…`, performs no network call. |
| `--limit <n>` | Processes at most N targets. |
| `--pause-ms <n>` | Politeness pause between taxa (default 350 ms). |

The CLI exits `1` when at least one target ended `FAILED` (usable in cron).
`-v` / `--verbose` restores the Spring boot logs, as with `./seed`.

## Anti-retry guard

Both refreshes persist the **outcome** of the last attempt and apply one shared
rule (`common.enrichment.RefreshGuard`):

| Previous outcome | Retried after | Property |
|---|---|---|
| never attempted | immediately | — |
| `NOTHING_AT_SOURCE` (vernacular) | **7 days** | `taxon.enrichment.vernacular.guard-ttl` |
| `FAILED` (vernacular) | **1 hour** | `taxon.enrichment.vernacular.failed-retry-ttl` |
| any non-failure outcome (media) | **30 days** | `observation.enrichment.media.guard-ttl` |
| `FAILED` (media) | **1 hour** | `observation.enrichment.media.failed-retry-ttl` |

A failure is retried far sooner than an empty answer: a GBIF outage must not
hide a taxon for a month. State lives where the aggregate lives — columns
`vernacular_lookup_at` / `vernacular_lookup_outcome` on `taxon`, table
`taxon_media_refresh` for the observation cache. No schema is shared between
modules.

The defaults are also written in `server/src/main/resources/application.yml`;
they can be changed without a code change.

## Media refresh (A + C)

Per taxon, in one GBIF pass:

1. load the cached observations;
2. check the guard (unless `--force`);
3. page through GBIF (`limit` up to 300, at most 3 pages) with the same filters
   as ingestion (`StillImage`, `CC0`/`CC_BY`/`CC_BY_NC`, `PRESENT`);
4. **unknown** observations with a reusable image are inserted, bounded by
   `observation.enrichment.media.max-observations-per-taxon` (default 10). The
   cache ceiling keeps `search` cheap: listings load a taxon's observation rows;
5. **known** observations present in the response have their media rebuilt:
   - a known licence is **never** replaced by `UNKNOWN`;
   - a missing `rightsHolder` keeps the previous one;
   - `observation.id` is stable (`quiz_species_observation` references it);
   - only rows that actually changed are rewritten (idempotent second run);
   - cached observations absent from the response are left untouched and
     counted `notRefreshed`.
6. write the attempt state and return `REFRESHED` / `UP_TO_DATE` /
   `NOTHING_AT_SOURCE` / `FAILED`.

The licence parser now normalises GBIF's free-text forms (`CC BY-NC 4.0`,
`CC0 1.0`, `CC_BY_4_0`, `…/deed.fr`, `All rights reserved`) in addition to CC
URLs.

The existing admin endpoint `POST /api/v1/observations/taxa/{id}/ingest` now
runs this refresh with `force = true` (so it also repairs cached licences). Its
HTTP contract is intentionally unchanged — same `limit` parameter, same
`ingestedCount` response — because the endpoint is present in the generated
SDK; `limit` now bounds the number of new observations for that call. The
richer outcome is available in the CLI output.

## Vernacular refresh (B)

1. an existing French name wins immediately (`UP_TO_DATE`, no network call) —
   **nothing is ever overwritten**, `--force` included;
2. the guard decides whether a lookup is due;
3. GBIF's `fra` name (preferred first) is persisted through
   `TaxonVernacularNameEnrichedEvent`; the aggregate re-checks "no existing
   French name" before writing;
4. a GBIF failure is `FAILED` + 1-hour TTL, not an exception.

### Read-path top-up (bounded, asynchronous)

`GetTaxonUseCase.executeBatch` (the call behind quiz `search` and therefore the
`feed`) builds its response first, then hands the taxa **without** a French name
to a fire-and-forget top-up:

- **bounded**: at most `taxon.enrichment.vernacular.top-up-max-taxa` (3) taxa
  per request, at most 2 concurrent refreshes via a bounded dispatcher;
- **single-flight**: a taxon already being refreshed is not scheduled twice;
- **non-blocking**: `requestRefresh` only launches coroutines — the response is
  already served;
- **guard-aware**: it calls the use case without `force`, so the 7-day / 1-hour
  TTLs still apply; a taxon answered `NOTHING_AT_SOURCE` yesterday is not asked
  again;
- **silent**: every error is logged and swallowed; a read must never fail
  because of an opportunistic enrichment;
- **vernacular only**: media are not refreshed from the read path.

Disable it with `taxon.enrichment.vernacular.top-up-enabled: false`. The scope
is cancelled when the application context closes.

## Selection and control SQL

Targets (`EnrichmentTargets`, read-only):

```sql
-- A: taxa referenced by a quiz with no cached observation
select distinct qs.taxon_id from quiz_species qs
 where not exists (select 1 from observation o where o.taxon_id = qs.taxon_id);

-- C: taxa with at least one media whose licence is unknown
select distinct o.taxon_id from observation o
  join observation_media m on m.observation_id = o.id
 where m.license_type = 'UNKNOWN';

-- A ∪ C is what `enrich media` iterates.

-- B: taxa without a French name
select t.id from taxon t
 where not exists (select 1 from taxon_vernacular_name v
                    where v.taxon_id = t.id and v.language = 'fra');
```

Control after a backfill:

```sql
-- expected 0
select count(*) from quiz_species qs
 where not exists (select 1 from observation o where o.taxon_id = qs.taxon_id);

select license_type, count(*) from observation_media group by 1 order by 2 desc;

select count(*) as rows, count(distinct taxon_id) as taxa from taxon_vernacular_name;

select last_outcome, count(*) from taxon_media_refresh group by 1;
select vernacular_lookup_outcome, count(*) from taxon group by 1;
```

## Backfill of 2026-11-30 (dev database)

Before → after, on the seeded dev database:

| Metric | Before | After |
|---|---|---|
| `quiz_species` without any observation | 16 | 0 |
| Taxa without any observation | 8 | 0 |
| `observation_media` with `license_type = UNKNOWN` | 417 | 1 |
| Vernacular name rows / taxa | 8 / 8 | 22 / 22 |
| Taxa without a French name | 32 | 18 (GBIF has no `fra` name for them) |
| Observations cached | 310 | 390 (10 per taxon) |
| Media rows cached | 563 | 709 |

Media licences after: `CC_BY_NC 512`, `CC_BY 140`, `CC0 52`, `CC_BY_NC_SA 2`,
`CC_BY_SA 1`, `ALL_RIGHTS_RESERVED 1`, `UNKNOWN 1`.

The first media run used the GBIF page size as the cache target and grew the
cache to ~11k observations; the per-taxon ceiling (`max-observations-per-taxon`,
default 10) was added and the excess pruned to 10 per taxon. No quiz observation
was referenced at the time (`quiz_species_observation` was empty), so no quiz
was affected.

## Mobile re-validation

No mobile change is required. The API payloads are unchanged in shape; they now
carry real data. Note the mobile cache policy
(`mobile/.../features/explore/data/repository/DefaultQuizRepository.kt`): a
**fresh** taxon entry (30-day TTL) wins over the payload, so an already-cached
taxon keeps its old name/preview/attribution for up to 30 days.

To see the backfill immediately on a device that already browsed: clear the app
cache (logout clears the DB, or "clear storage"/reinstall), then open the feed.
Otherwise the new data appears as entries cross the 30-day TTL.
