# Enrichment catch-up (`./enrich`)

Operational, one-shot maintenance for the enrichment debts left by
"enrichment only happens at registration". The bulk data comes
from `./ingest` (`docs/ingestion.md`); `./enrich` repairs what remains.

| Chantier | Debt | What `./enrich` does |
|---|---|---|
| **A** | A quiz taxon with no cached observation has no preview image. | Adds missing observations (up to 10 per taxon) from GBIF. |
| ~~B~~ | French vernacular names. | Removed: the names come from the ColDP import, in every language. |
| ~~C~~ | Media rows of unknown licence. | Removed: the `observation-12-delete-unknown-licence-media` changeset leaves none, and a photo of unknown licence is no longer stored. |
| **D** | An observation without time, place name, institution or source page. | Re-reads the occurrence detail in the same GBIF pass as A. |

A and D share one use case and one GBIF round trip per taxon, so they cannot
diverge. The same pass still re-parses the licences of the cached media.

> Enrichment that starts when a quiz is created (outbox, rapid lane, GBIF download batches) is a
> separate mechanism, explained in
> [`taxon-observations-enrichment.md`](taxon-observations-enrichment.md). Its operator runbook
> is the last part of this file, [Exploitation de l’enrichissement à la création d’un
> quiz](#exploitation-de-lenrichissement-à-la-création-dun-quiz).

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
./enrich media --dry-run         # list A ∪ D targets, no GBIF call
./enrich media                   # backfill media + licences
```

`vernacular` is not a subcommand. Options of `media`:

| Option | Effect |
|---|---|
| `--taxon <id>` | Single taxon (Catalogue of Life id, e.g. `3W7ZK`). |
| `--force` | Bypasses the anti-retry guard only. It never degrades a known licence to UNKNOWN. |
| `--dry-run` | Prints `WOULD_REFRESH taxon=…`, performs no network call. |
| `--limit <n>` | Processes at most N targets. |
| `--pause-ms <n>` | Politeness pause between taxa (default 350 ms). |

The CLI exits `1` when at least one target ended `FAILED` (usable in cron).
`-v` / `--verbose` restores the Spring boot logs, as with `./seed`.

## Anti-retry guard

The media refresh persists the **outcome** of the last attempt and applies the
shared rule `common.enrichment.RefreshGuard`:

| Previous outcome | Retried after | Property |
|---|---|---|
| never attempted | immediately | — |
| any non-failure outcome (media) | **30 days** | `observation.enrichment.media.guard-ttl` |
| `FAILED` (media) | **1 hour** | `observation.enrichment.media.failed-retry-ttl` |

A failure is retried far sooner than an empty answer: a GBIF outage must not
hide a taxon for a month. The state lives in the table `taxon_media_refresh`
of the observation module.

The defaults are also written in `server/src/main/resources/application.yml`;
they can be changed without a code change.

## Media refresh (A + D)

Per taxon, in one GBIF pass:

1. load the cached observations;
2. check the guard (unless `--force`);
3. page through GBIF (`limit` up to 300, at most 3 pages) with the same filters
   as ingestion (`StillImage`, `CC0`/`CC_BY`/`CC_BY_NC`, `PRESENT`), plus
   `HUMAN_OBSERVATION` (009), the
   Catalogue of Life `taxonKey` and `checklistKey`; each occurrence is
   attached to its exact taxon and to its species, resolved by the taxon module;
4. **unknown** observations with a reusable image are inserted, bounded by
   `observation.enrichment.media.max-observations-per-taxon` (default 10). The
   cache ceiling keeps `search` cheap: listings load a taxon's observation rows;
5. **known** observations present in the response have their media rebuilt:
   - a known licence is **never** replaced by `UNKNOWN`;
   - a new photo whose licence stays `UNKNOWN` is not stored;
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
SDK; `limit` is a ceiling on the total number of observations of the taxon. The
richer outcome is available in the CLI output.

## Occurrence detail (D, PLANT-59)

Each cached observation also stores what the quiz detail shows in its
information panel:

| Column | GBIF source | Rule |
|---|---|---|
| `event_time` (`TIME`) | `eventTime`, else the time of `eventDate` | local time of the place: the offset is dropped; a midnight `eventDate` counts as no time |
| `locality` | `locality` > `verbatimLocality` > `stateProvince` | first non-blank value, in the source language, never translated nor geocoded |
| `institution_code` | `institutionCode` | as published |
| `source_url` | `references`, else `occurrenceID` | kept only for an `http(s)` URL; stored, **not exposed** by the API |

`country` (GBIF's English name) is gone; the app localises the name from
`country_code`. These fields are missing from GBIF's published OpenAPI spec; the
GBIF SDK adds them from 0.2.0. Many records lack time or place: the API sends
`null` and the app hides the row.

The media refresh fills them for known observations in the same GBIF pass (`D`),
with the same non-degradation rule as licences: a value GBIF stops publishing
is kept. Target `D` of `./enrich media` is an observation that has none of the
four fields. `./enrich status` reports:

- `observations_without_detail`: observations with none of the four fields.
  A record that GBIF publishes without any of them stays counted after a
  successful refresh, so this counter does not reach 0, and a later `--force`
  asks GBIF again for it.
- `observations_without_displayable_media`: observations whose media hold no
  image the app may show. The store refuses to write such an observation
  (`saveAll` and `refreshAll`); the rows that predate the rule are kept, not
  deleted (one on the dev database, `id 201`).

Target `A` now selects **registered** taxa only: a quiz may reference an id
that is not a taxon (the demo seeder uses 1 to 4, which GBIF reads as whole
kingdoms), and the CLI must not cache observations for it.

## Quiz detail read-through

**Off by default** (`enabled: false`): the cache is filled by
`./ingest gbif`, and a species with nothing cached answers `UNAVAILABLE` without
calling GBIF. When turned on, the rules below apply.

`GET /api/v1/quizzes/{id}/detail` is the first read path that may call GBIF.
`ObservationApi.getObservationsForTaxa` serves up to three observations per
species (pinned first, then the cache by ascending id) and fills a species
that has nothing to show:

1. only **registered** taxa may be filled (the quiz module passes the ids that
   `TaxonApi` knows; if that lookup fails, nothing is filled);
2. a fill runs `RefreshTaxonMediaUseCase` without `force`, so the 30 days / 1 hour
   guard applies, and asks GBIF for 20 observations in at most 2 pages;
3. fills run in the detail lane of `MediaFillScheduler` (see below), at most 10 taxa
   per request and 50 queued;
4. every server-side GBIF occurrence call goes through
   `PacedGbifOccurrenceClient`: one call at a time, 350 ms at least between two
   calls (the CLI keeps its own `--pause-ms` on top);
5. the read waits for its fills at most 4 s, then answers `PENDING` for the
   species still being filled; the fill goes on, and a later read finds it.
   The app reads again at most 3 times, 3 s apart.

| Property (`observation.enrichment.detail.*`) | Default |
|---|---|
| `enabled` (false = cache only; does not affect the search) | `false` |
| `top-up-target` | `20` |
| `top-up-below` (1 = only species without any image; 3 = complete to 3) | `1` |
| `wait-budget` | `4s` |
| `max-taxa-per-request` | `10` |
| `max-queue` | `50` |

## Photos of a taxon

`GET /api/v1/observations/taxa/{taxonId}/photos` serves stored photos by pages and is public.
It is on by default for the fill (`observation.enrichment.photos.enabled: true`). It never
calls GBIF during the request: it may only queue a fill, and wait for it.

A read queues a fill when all of these hold:

1. it asks for the first page;
2. the taxon is a **registered species**: the taxon module resolves the id to itself as its
   species. An unknown id, a genus or a variety queues nothing, and so does a lookup that
   fails;
3. the species has fewer than `top-up-below` stored observations with a displayable image;
4. its last refresh attempt is old enough for the 30 days / 1 hour guard
   (`taxon_media_refresh`).

The fill uses the detail lane of `MediaFillScheduler` (see below) with the fetch settings of
the quiz detail: `RefreshTaxonMediaUseCase` without `force`, 20 observations in at most 2
pages, at most `observation.enrichment.detail.max-queue` taxa queued or running. It has a
switch of its own, so it works while `observation.enrichment.detail.enabled` is `false`.
A taxon that a quiz detail or a search already waits for keeps its single ticket.

What the read does next depends on what is stored:

- **1 to 19 observations**: it answers at once with them; the fill runs after the answer.
- **none**: it waits for the fill for at most `wait-budget`, then reads the storage again
  and answers. The wait suspends a coroutine and holds no thread. The fill belongs to the
  scheduler: it goes on after the wait, and after a caller that left.
- A fill refused at once (queue full, fills paused by the circuit breaker) is not waited
  for.

The page carries `pending`: `true` while a fill of the taxon is waiting or running when the
read answers, whoever asked for it. A refused fill is not pending. A fill that fails or
finds nothing leaves an empty page, never an error, and the guard then keeps the species
from being asked again for 1 hour or 30 days.

| Property (`observation.enrichment.photos.*`) | Default |
|---|---|
| `enabled` (false = stored photos only, nothing queued) | `true` |
| `top-up-below` | `20` |
| `wait-budget` | `4s` |

The route has its own rate limit, 60 requests per minute per client address
(`plantaludum.rate-limit.taxon-photos`), which also bounds what one client can queue.

## Species search fill (009)

`GET /api/v1/taxons/search` is on by default for this
(`observation.enrichment.search.enabled: true`). For the taxa of the served page that
have no cached image and are not under the 30 days / 1 hour guard, it queues a fill
and answers at once with `PENDING`. The client then asks
`GET /api/v1/observations/taxa/previews`, which reads the cache and the queue only.
A fill uses the same refresh as above, so it writes observations, media and
`taxon_media_refresh`, with one GBIF page of 20 observations.

| Property (`observation.enrichment.search.*`) | Default |
|---|---|
| `enabled` | `true` |
| `top-up-target` | `20` |
| `fetch-pages` | `1` |
| `max-queue` (taxa waiting) | `30` |
| `burst` | `3` |

## The fill queue

`MediaFillScheduler` runs one fill at a time, from two lanes:

- **search**: the newest request first, in the order of its page. A new search of the
  same user drops the taxa that only their previous search waits for. Past
  `max-queue`, the oldest waiting taxa are evicted.
- **detail**: first in, first out; past `max-queue`, a request is refused. The fills asked
  by the photos of a taxon wait in this lane too, and count for its `max-queue`.

After `burst` search fills in a row, a waiting detail fill goes first. A taxon asked
by both lanes is filled once, with the settings of the detail. A dropped or evicted
taxon has no attempt recorded, so a later search queues it again. The queue is held
in memory: after a restart the taxa that waited are `UNAVAILABLE` until the next
search.

The lanes share the GBIF pace and the circuit breaker:

| Property (`observation.enrichment.media.*`) | Default |
|---|---|
| `gbif-min-interval` | `350ms` |
| `breaker-failures` / `breaker-cooldown` | `3` / `60s` |

## Source of the images (009)

Every on-demand GBIF occurrence search (search, detail, pre-warm, `./enrich`) asks
for `basisOfRecord=HUMAN_OBSERVATION`, so herbarium sheets and other specimens are
not fetched; an occurrence of another type is also dropped when mapped. Images
already cached are not purged. `./ingest gbif` is unchanged.

## Selection and control SQL

Targets (`EnrichmentTargets`, read-only):

```sql
-- A: registered taxa referenced by a quiz with no cached observation, as exact taxon or as species
select distinct qs.taxon_id from quiz_species qs
  join taxon t on t.id = qs.taxon_id
 where not exists (select 1 from observation o
                    where o.taxon_id = qs.taxon_id or o.species_taxon_id = qs.taxon_id);

-- D: taxa with an observation that has none of the occurrence details
select distinct o.taxon_id from observation o
 where o.event_time is null and o.locality is null
   and o.institution_code is null and o.source_url is null;

-- A ∪ D is what `enrich media` iterates.
```

Control after a backfill:

```sql
-- expected 0
select count(*) from quiz_species qs
 where not exists (select 1 from observation o
                    where o.taxon_id = qs.taxon_id or o.species_taxon_id = qs.taxon_id);

select license_type, count(*) from observation_media group by 1 order by 2 desc;

select last_outcome, count(*) from taxon_media_refresh group by 1;
```

## Backfill of 2026-11-30 (dev database)

The two backfills below predate the Catalogue of Life referential: their ids are GBIF backbone keys and
their tables were purged by its migrations. They are kept as a record.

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

## Backfill of 2026-12-09 (occurrence detail, copy of the dev database)

Run on `plantaludum_exp04`, a `pg_dump` copy of the dev database, because a dev
API instance of the previous code was running against `plantaludum` and still
writes `country`. Steps: `observation-3` and `observation-4` applied with
`mvn -N liquibase:update -Dliquibase.url=…/plantaludum_exp04`, then
`./enrich status`, `./enrich media --force`, `./enrich status`, and a second
`--force` run.

| Metric | Before | After |
|---|---|---|
| Observations cached | 390 | 400 |
| `observations_without_detail` | 390 | 2 |
| `observations_without_displayable_media` | 1 | 1 (`id 201`) |
| Taxa without any observation | 5 | 4 (ids 1 to 4, not registered taxa) |
| `quiz_species` without any observation | 11 | 4 |
| With `event_time` / `locality` / `institution_code` / `source_url` | 0 / 0 / 0 / 0 | 396 / 386 / 372 / 398 |

First run: 40 targets, all `REFRESHED`, 0 failure, 37 s. *Lotus corniculatus*
(`5357013`, never refreshed) received its 10 observations. Second run: 2 targets
(the two records GBIF publishes without any detail), both `UP_TO_DATE`, nothing
rewritten.

A first attempt, before target `A` was restricted to registered taxa, cached 10
observations for each of the ids 1 to 4 (whole kingdoms at GBIF); that copy was
dropped and the measure above was made on a fresh copy. To apply on the dev
database: stop the running API of the previous version, apply the two
changeSets, deploy the matching code, run the same commands.

## Mobile re-validation

No mobile change is required. The API payloads are unchanged in shape; they now
carry real data. Note the mobile cache policy
(`mobile/.../features/explore/data/repository/DefaultQuizRepository.kt`): a
**fresh** taxon entry (30-day TTL) wins over the payload, so an already-cached
taxon keeps its old name/preview/attribution for up to 30 days.

To see the backfill immediately on a device that already browsed: clear the app
cache (logout clears the DB, or "clear storage"/reinstall), then open the feed.
Otherwise the new data appears as entries cross the 30-day TTL.

## Exploitation de l’enrichissement à la création d’un quiz

Cette partie est le manuel d’exploitation : activation, contrôles, reprise, procédures
d’opérateur. Le fonctionnement (déclencheur, parcours d’une demande, voie rapide et lot, tables et
décisions de conception) est expliqué dans
[`taxon-observations-enrichment.md`](taxon-observations-enrichment.md) ; le lire d’abord.

Repères utiles ici : la création d’un quiz écrit une intention dans
`quiz_taxons_observations_enrichment_outbox`, dans la transaction du quiz ; le module observation
l’accepte avec un reçu `taxon_observations_enrichment_request` ; la voie rapide vise 20 médias
locaux par espèce, le lot s’adresse aux espèces de moins de 100 observations illustrées
(`observation.taxon-observations-enrichment.observation-threshold`), et la cible de 1 000
(`observation-target`) mesure le manque local après import sans limiter l’import. Le lot et la
voie rapide ont chacun leur état ; ni l’un ni l’autre ne dépend de `taxon_media_refresh`.

### Migration et activation

1. Migrer PostgreSQL avec les changesets additifs `quiz-9-enrichment-outbox` et
   `observation-9-quiz-enrichment` avant de démarrer le nouveau binaire. Les binaires précédents
   ignorent ces tables.
2. Basculer les producteurs web vers le nouveau binaire avant d’activer les workers, afin que
   toutes les nouvelles créations produisent l’intention. Les quiz créés avant la bascule ne sont
   pas rétroactivement programmés.
3. Activer `TAXON_OBSERVATIONS_ENRICHMENT_ENABLED=true` sur les serveurs web prêts. Laisser la propriété
   désactivée pendant une migration ou une intervention. Le profil `cli` ne prend pas de bail.
4. Configurer un compte technique GBIF et un volume privé pour
   `observation.taxon-observations-enrichment.archive-directory`. Tous les réplicas qui partagent les baux
   peuvent reprendre la même clé GBIF ; un volume partagé permet de réutiliser le ZIP si présent.

Les limites `max-archive-records`, `max-compressed-bytes` et `max-expanded-bytes` de ce préfixe
valent par défaut 3 000 000 lignes d’occurrences, 5 Gio et 50 Gio. Le worker conserve les
archives en échec ou en attente d’intervention au plus sept jours après leur mise en échec ;
les répertoires sans lot correspondant sont éligibles à la purge après 24 h. Les baux actifs
protègent les archives utilisées par un worker.

Pour revenir en arrière, arrêter les producteurs puis les workers, drainer les travaux ou exporter
intentions, reçus, réservations, clés, compteurs, DOI et la table `observation_media_permanent_denial`
(sans elle, un ancien binaire peut republier un média écarté pour un droit contradictoire ou interdit). Réconcilier toute soumission incertaine
avant de retirer les tables. Le rollback Liquibase supprime les membres avant les lots et les états
espèce, la table des interdictions, puis les reçus et l’outbox. Conserver les observations, les médias et les épingles existants.

### Contrôles en lecture seule

```sql
SELECT count(*), max(clock_timestamp() - created_at) AS age_max
FROM quiz_taxons_observations_enrichment_outbox;

SELECT fast_state, batch_outcome, batch_reason, count(*)
FROM species_enrichment
GROUP BY fast_state, batch_outcome, batch_reason;

SELECT id, state, download_key, remote_status, lease_until, next_action_at, error
FROM gbif_batch
WHERE state IN ('UNCERTAIN', 'SUSPENDED', 'FAILED', 'ARCHIVE_HELD')
   OR lease_until <= clock_timestamp()
   OR (state = 'DONE' AND doi IS NULL);

SELECT batch_id, species_id, outcome, reason, source_count, importable_count, added_count, deficit
FROM gbif_batch_species
WHERE finished_at IS NOT NULL AND (outcome <> 'REACHED' OR deficit > 0);
```

Le lot gèle les espèces encore sous le seuil après les gardes de demande. Il ne contient aucun
quota par espèce. Une partition est autorisée avant envoi si le plafond technique est dépassé.
Une espèce indivisible dépassant le plafond reste `OVERSIZE`, observable dans l’état espèce ;
une archive qui dépasse le plafond réel conserve sa clé et son motif. Aucune relance automatique
du POST n’a lieu pour ces dépassements. La voie rapide reste indépendante.

### Licences des photos et données historiques

Les paramètres `license` de Search et `LICENSE` de Download sélectionnent des occurrences, pas les licences de leurs photos. Le lot et `./ingest` lisent `multimedia.txt` ; Search lit `media[].license`. Les cinq familles de licences photo admises sont CC0, CC BY, CC BY-NC, CC BY-SA et CC BY-NC-SA. Une clause ND explicite exclut la photo et reste distincte d’un refus permanent. Les refus permanents déjà inscrits restent sans expiration.

Les anciens libellés, par exemple `CC_BY` ou `CC_BY_NC`, ne distinguent pas une photo réellement publiée sous ces licences d’une photo ND mal classée. Ne pas les déduire par requête SQL : il faut une preuve de la licence donnée par la source pour la même occurrence et la même URL. Aucun retrait global ni réimport automatique n’est prévu. Quand une nouvelle lecture établit ND pour une photo déjà stockée, sa licence peut passer à `NO_DERIVATIVES` sans perte de l’observation ni de son identifiant ; la photo cesse d’être servie et comptée comme réutilisable.

La colonne existante accepte `NO_DERIVATIVES` sans migration de schéma. Les anciennes versions ne comprennent pas ce libellé : faire démarrer tous les lecteurs avec la nouvelle version avant de produire ces lignes ; un retour à une ancienne version demande un plan de compatibilité pour ces lignes attestées.

Une licence omise par la source ne lève pas un ND déjà attesté. En cas de mise à jour pendant l’import d’un lot, une projection modifiée par la politique ND peut déclencher `ARCHIVE_MISMATCH` : utiliser la procédure par clé connue plutôt que relancer un POST.

Quand l’occurrence est stockée, une photo ND nouvellement découverte peut être enregistrée comme preuve non affichable, même si sa photo n’avait jamais été mise en cache. Une occurrence entièrement rejetée sans parent local ne crée pas de ligne de cache ni de preuve ND dans PostgreSQL ; le registre permanent reste réservé aux interdictions permanentes.

Une photo de licence inconnue n’est jamais servie ni stockée. Les anciennes lignes `UNKNOWN` sont supprimées par une migration, sans toucher à leurs observations ni à leurs identifiants. Les nouveaux médias des deux voies d’enrichissement dont la licence effective n’est pas reconnue sont écartés.

### Lots `SUSPENDED` : reprise automatique

Après 5 lectures consécutives en échec, ou 24 h sans progrès, le lot passe à `SUSPENDED`. Il
reprend seul : la même clé est relue après 15, 30 puis 60 minutes au plus (`Retry-After` respecté).
Aucun POST n’est émis et le délai survit à un redémarrage. Le lot garde ses espèces et la place du
compte, car son téléchargement peut encore exister.

| `gbif_batch.error` | Sens | Action |
|---|---|---|
| `POLL_UNAVAILABLE` | GBIF injoignable, 5xx, 420 ou 429 | Aucune ; attendre |
| `POLL_STALLED` | Statut inchangé depuis 24 h | Aucune ; vérifier le statut chez GBIF si cela dure |
| `POLL_REFUSED` | Un refus (400, 401, 403, 404, 414) | Aucune ; une nouvelle sonde suit |
| `POLL_REFUSED_FINAL` | Refus répété, plus aucune sonde | Vérifier la clé, puis procédure « clé connue » |

```sql
SELECT id, download_key, attempts, error, next_action_at, remote_status, last_progress_at
FROM gbif_batch WHERE state = 'SUSPENDED';
```

Le journal porte `metadata unavailable`, `refused again, operator action required` et
`GBIF answers again`. La reprise automatique ne concerne ni `UNCERTAIN` (jamais de second POST), ni
`ARCHIVE_HELD` : une panne qui dure pendant le **téléchargement** de l’archive met encore le lot en
`ARCHIVE_HELD` après quatre essais sur environ 21 minutes, et demande la procédure opérateur.

### Soumission `UNCERTAIN`

Ne pas relancer le POST pendant l’investigation. Garder la réservation des membres. Le
rapprochement vérifie le compte, la fenêtre, le format, la checklist et le prédicat normalisé ;
une seule correspondance vérifiée autorise le rattachement de la clé existante. Une absence dans
l’historique, une erreur réseau, l’expiration d’un bail ou un historique incomplet ne prouve pas
que GBIF n’a rien créé. En présence de plusieurs correspondances, préserver les réservations.

Pour autoriser exceptionnellement un nouvel envoi, l’opérateur doit d’abord neutraliser toutes les
tentatives en vol de l’ancienne génération (arrêt confirmé des anciens émetteurs, invalidation de
leurs moyens d’envoi et résolution de tout appel distant encore en transit). Demander ensuite une
preuve positive attribuable à GBIF que cette soumission n’a créé aucune demande. Sans ces deux
conditions cumulatives, conserver `UNCERTAIN`. Une fois vérifiées, sous verrou sur le lot et ses
membres, consigner la preuve, l’acteur, la décision et l’horodatage, terminer les anciennes réservations
et remettre en attente exclusivement les espèces libérées. Le nouveau travail suit les gardes et
la capacité du compte avant un éventuel POST. Il n’existe pas de route utilisateur pour cette action.

Pour une archive perdue ou un import interrompu, reprendre **par la clé déjà connue**, avec
vérification de l’empreinte persistée, jamais par un nouveau POST. Citer l’archive via
`https://doi.org/{doi}` ; le ZIP peut être supprimé sans effacer le lien entre le lot, les espèces,
la clé et le DOI.

### Transitions opérateur hors API

Arrêter et drainer les workers avant l’intervention, utiliser une connexion d’exploitation
autorisée et verrouiller la coordination (`pg_advisory_xact_lock(661000)`) puis le lot et les
espèces par ordre de clé dans **une** transaction. Vérifier la clé et l’état attendus et l’absence
de bail valide. Si une vérification ne passe pas, annuler. Ne réutiliser aucun jeton de bail.

- **`UNCERTAIN`, clé vérifiée** : conserver les membres réservés et remettre le lot en `POLLING`
  avec cette clé, uniquement si elle est unique et que le compte émetteur d’origine est vérifié.
  La colonne `account_slot` est l’empreinte SHA-256 du nom configuré au gel ; un autre compte
  ne peut ni rapprocher ni décider du quota de l’ancien. Si le rapprochement ne peut pas aboutir,
  garder `UNCERTAIN`.
- **`UNCERTAIN`, non-création positivement prouvée et anciens émetteurs neutralisés** : consigner
  `operator_decision='REARM_PROVEN_ABSENT'`, `operator_actor`, `operator_proof` (référence de la preuve
  et de la neutralisation) et `operator_decided_at`. Terminer les seuls membres encore réservés
  avec un motif de refus. Libérer leur `species_enrichment.batch_id` et définir
  `batch_waiting_since=clock_timestamp()` ; terminer le lot sans clé. Conserver les lignes
  du lot d’origine pour l’audit. Cette branche est interdite sur la seule foi d’un historique vide.
- **`ARCHIVE_HELD`, ou `SUSPENDED` marqué `POLL_REFUSED_FINAL`, clé connue** : consigner `RESUME_KNOWN_KEY` et le diagnostic
  dans les champs opérateur. Rétablir `POLLING` si la vérification distante est suspendue ou
  `READY_TO_SAVE` si l’archive doit être relue. Conserver clé, empreinte ZIP, compteurs et curseurs.
  Réouvrir uniquement les membres d’échec local encore rattachés au lot ; laisser leurs curseurs
  et leurs empreintes intacts et ne pas réouvrir les membres aboutis. Effacer les baux et réinitialiser
  la prochaine échéance avec l’horloge PostgreSQL. Ni l’expiration de la garde ni un nouveau quiz
  ne libèrent `ARCHIVE_HELD`.

Pour le cas **clé connue**, après drainage, utiliser cette transaction avec `psql` et les
variables `batch_id`, `download_key`, `operator_actor` et `operator_proof`. Le diagnostic doit
expliquer comment la reprise de cette même archive peut réussir (par exemple, volume réparé).
Le résultat `transitioned` doit valoir 1 ; sinon, le lot ou sa clé ne correspondent pas aux
préconditions et aucune transition n’est appliquée.

```sql
\set ON_ERROR_STOP on
BEGIN;
SELECT pg_advisory_xact_lock(661000);
SELECT id FROM gbif_batch WHERE id = :'batch_id'::uuid FOR UPDATE;
SELECT species_id FROM species_enrichment
WHERE batch_id = :'batch_id'::uuid ORDER BY species_id FOR UPDATE;

WITH resumed AS (
  UPDATE gbif_batch
  SET state = CASE WHEN state = 'SUSPENDED' THEN 'POLLING' ELSE 'READY_TO_SAVE' END,
      lease_token = NULL, lease_until = NULL, attempts = 0, finished_at = NULL,
      next_action_at = clock_timestamp(), last_progress_at = clock_timestamp(), error = NULL,
      operator_decision = 'RESUME_KNOWN_KEY', operator_decided_at = clock_timestamp(),
      operator_actor = :'operator_actor', operator_proof = :'operator_proof'
  WHERE id = :'batch_id'::uuid AND download_key = :'download_key'
    AND (state = 'ARCHIVE_HELD' OR (state = 'SUSPENDED' AND error = 'POLL_REFUSED_FINAL'))
    AND (lease_until IS NULL OR lease_until <= clock_timestamp())
    AND length(btrim(:'operator_actor')) > 0 AND length(btrim(:'operator_proof')) > 0
  RETURNING id
), opened AS (
  UPDATE gbif_batch_species m
  SET outcome = NULL, reason = NULL, finished_at = NULL, import_attempts = 0,
      import_next_attempt_at = NULL
  FROM resumed r, species_enrichment s
  WHERE m.batch_id = r.id AND m.species_id = s.species_id AND s.batch_id = r.id
    AND m.reason IN ('IMPORT_FAILURE', 'ARCHIVE_MISMATCH', 'LIMIT')
  RETURNING m.species_id
)
SELECT (SELECT count(*) FROM resumed) AS transitioned,
       (SELECT count(*) FROM opened) AS reopened_members;
COMMIT;
```

Cette procédure ne s’applique jamais à une soumission `UNCERTAIN` sans clé.

Pour le réarmement d’une soumission sans clé, les trois étapes de contrôle et de verrouillage
ci-dessus restent obligatoires. Après vérification humaine de la preuve positive et de la
neutralisation, utiliser la même transaction avec le CTE suivant à la place du CTE `resumed`.
Renseigner `neutralization_record` avec la référence du constat de neutralisation. Contrôler
`transitioned=1` et le nombre de membres avant `COMMIT`. L’absence de résultat dans GBIF ne
permet jamais d’exécuter cette transaction.

```sql
WITH closed AS (
  UPDATE gbif_batch
  SET state = 'FAILED', finished_at = clock_timestamp(), lease_token = NULL, lease_until = NULL,
      error = 'OPERATOR_PROVEN_ABSENT', operator_decision = 'REARM_PROVEN_ABSENT',
      operator_decided_at = clock_timestamp(), operator_actor = :'operator_actor',
      operator_proof = concat(:'operator_proof', E'\n', :'neutralization_record')
  WHERE id = :'batch_id'::uuid AND state = 'UNCERTAIN' AND download_key IS NULL
    AND (lease_until IS NULL OR lease_until <= clock_timestamp())
    AND length(btrim(:'operator_actor')) > 0 AND length(btrim(:'operator_proof')) > 0
    AND length(btrim(:'neutralization_record')) > 0
  RETURNING id
), ended AS (
  UPDATE gbif_batch_species m
  SET outcome = 'FAILED', reason = 'OPERATOR_PROVEN_ABSENT', finished_at = clock_timestamp()
  FROM closed c WHERE m.batch_id = c.id AND m.finished_at IS NULL
  RETURNING m.batch_id, m.species_id
), queued AS (
  UPDATE species_enrichment s
  SET batch_id = NULL, batch_waiting_since = clock_timestamp(), batch_estimate_after = NULL
  FROM ended e WHERE s.batch_id = e.batch_id AND s.species_id = e.species_id
  RETURNING s.species_id
)
SELECT (SELECT count(*) FROM closed) AS transitioned,
       (SELECT count(*) FROM ended) AS closed_members,
       (SELECT count(*) FROM queued) AS queued_members;
```

### Limites connues

- Un bloc d’import doit rester bien en dessous du bail de 60 s : le renouvellement du bail attend le verrou que le merge tient pendant le bloc. Les blocs de 500 occurrences par espèce tiennent en quelques secondes ; un bloc plus long serait annulé puis repris au dernier curseur.
- Un média qui déclare une licence mais sans titulaire de droits dans l’archive et sans crédit déjà connu est conservé avec un titulaire absent ; un média sans licence ni titulaire est refusé, sans interdiction permanente ; la lecture affiche alors le crédit de repli existant.
- Une interdiction de média enregistrée est définitive ; la lever demande une intervention SQL d’exploitation hors de cette procédure.
- Le rapprochement d’un POST ambigu considère les demandes créées entre 5 minutes avant le gel et 6 minutes après (60 s d’envoi plus 5 minutes de décalage d’horloge entre la base et GBIF). Au-delà, le lot reste `UNCERTAIN`, ce qui est volontaire. Une correspondance unique reste exigée.
- `ATTACH_ACCOUNT_BUSY` dans `gbif_batch.error` : la clé a été retrouvée mais un autre lot du compte est `SUBMITTING`, `POLLING` ou `SUSPENDED`. Le lot reste `UNCERTAIN` et se rattache seul quand cet autre lot quitte ces états. `DOWNLOAD_KEY_CONFLICT` : la clé appartient déjà à un autre lot, à examiner par l’opérateur.
- Une ligne d’archive illisible (UTF-8 invalide ou colonnes manquantes) est écartée, journalisée et comptée dans `gbif_batch.unattributed_count`. Aucun média déjà stocké de l’occurrence n’est alors supprimé, car une adresse peut être tronquée ; une ligne d’occurrence illisible laisse aussi l’observation inchangée. Une interdiction lisible reste enregistrée, y compris quand l’occurrence n’est pas importée. Si la ligne ne permet même pas de lire `gbifID`, elle est seulement comptée.
- Le registre `observation_media_permanent_denial` est permanent : un média republié sous une licence acceptée reste écarté tant que sa ligne existe ; la lever exige un `DELETE` d'exploitation ciblé sur `(gbif_id, url)`.
- Un lot `SUSPENDED` bloque le gel d'un nouveau lot du compte tant qu'il n'a pas repris.
- Avant d'activer `TAXON_OBSERVATIONS_ENRICHMENT_ENABLED`, valider contre GBIF avec le compte technique, sur une seule espèce, le prédicat, le champ `created`, l'historique et le lien de téléchargement.
- `ARCHIVE_MISMATCH` sur l’empreinte de projection (`gbif_batch_species.projection_sha256`) : la reprise conserve cette empreinte. Si le référentiel ou la projection ont changé entre deux essais, la reprise échoue de nouveau. L’opérateur doit alors remettre à zéro, pour les membres rouverts, `projection_sha256`, `last_gbif_id` et les compteurs `source_count`, `importable_count`, `added_count` et `written_media`.
- Un lot retenu pour `LIMIT` parce que son archive dépasse le plafond de lignes ne peut réussir à la reprise que si `max-archive-records` avait été réglé sous 3 000 000 et qu’on le relève. Avec la valeur par défaut, qui est aussi le maximum accepté par le code, la même archive sera de nouveau refusée : ses espèces restent réservées jusqu’à une intervention SQL qui les libère, et seule la voie rapide peut encore les compléter.
- Depuis cette fonctionnalité, `./ingest` consulte le registre d’interdictions sous les verrous par `gbif_id`. Un bloc de 50 000 lignes peut tenir les 256 verrous jusqu’à son commit et faire attendre les écritures web d’observations, même avec le flag désactivé : lancer `./ingest` hors trafic.
- Les fichiers extraits d’une archive restent sur disque entre deux reprises et ne sont purgés qu’à la fin du lot ou 7 jours après un échec ; prévoir plusieurs fois la taille d’une archive décompressée sur le volume.
- Les lots `QUOTA` ne sont pas purgés ; un refus 420/429 persistant en ajoute environ un par minute. Surveiller leur nombre.
- Le volume d’un lot est borné par le comptage groupé : si une espèce comptée sort de la sélection au gel, les autres espèces de sa page comptent pour 0 et un lot proche du plafond peut finir en `LIMIT`.
- Une URL de média interdit de plus de 2,7 Ko environ dépasse la limite de l’index du registre et ferait échouer le bloc.
