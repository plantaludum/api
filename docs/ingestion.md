# Ingestion: taxon referential and GBIF occurrences

`./ingest` loads the two bulk data sets the API reads:

- the **taxon referential**, from a Catalogue of Life ColDP archive (`./ingest coldp`);
- the **observation cache**, from a GBIF occurrence download in `DWCA` format
  (`./ingest gbif`).

Both commands stream their files and write through PostgreSQL `COPY` into staging
tables, so a full import needs about 1 GB of heap (the wrapper sets `-Xmx1g`).
Plan for about **15 GB free** on the PostgreSQL volume during a full import
(staging tables, indexes and the WAL).

Like `./seed`, the commands start the server jar in a quiet CLI profile; add `-v`
to see the boot and progress logs (one line every 100,000 lines read).

## Operator order

The GBIF `LICENSE` download predicate selects occurrence records. The importer checks each photo
separately, using the occurrence licence only if the photo declares none. It accepts CC0, CC BY,
CC BY-NC, CC BY-SA and CC BY-NC-SA. An explicit ND clause makes a photo ineligible even when its
occurrence is reusable. See [the enrichment runbook](enrichment.md#licences-des-photos-et-données-historiques)
for existing cached photos and the permanent denial registry.

```
mvn -N liquibase:update                                   # schema (and, on an older database, the purge of the GBIF backbone ids)
./ingest coldp --path <ColDP directory>                   # taxon referential
./seed up                                                 # DEV seeders
./seed up --type prod                                     # PROD seeders
./ingest gbif from-zip <download.zip>                     # observation cache
```

The quiz seeders resolve their species by canonical name in the referential, and
the DWCA import attaches each occurrence to a taxon of the referential: both need
`./ingest coldp` first. The purge done by the migrations on a pre-Catalogue-of-Life
database is described in `docs/seeders.md` and `docs/liquibase-notes.md`.

## Identifiers

- A taxon id is the **Catalogue of Life id** of the accepted name usage
  (alphanumeric, at most 32 characters, e.g. `3W7ZK`; the Plantae root is `P`).
- GBIF is always asked with the Catalogue of Life checklist:
  `checklistKey = 7ddf754f-d193-4cc9-b351-99906754a03b`
  (`observation.gbif.checklist-key`). With it, the `taxonKey` filter and the
  taxon columns of a download carry Catalogue of Life ids.
- The **GBIF backbone keys are not used**: they are numeric, the backbone was
  renumbered, and some of them collide with Catalogue of Life ids. The DWCA
  import refuses an archive made without the checklist (see below).

## `./ingest coldp`

```
./ingest coldp --path inputs/2026-11-20-catalogue-of-life-xr-plantae
./ingest coldp --path <dir> --dry-run       # read and count, write nothing
./ingest coldp --path <dir> --limit 5000    # stop after 5,000 accepted usages (tests on the real files)
./ingest coldp --path <dir> --root P        # keep only this taxon and its descendants
```

- Reads `NameUsage.tsv` and `VernacularName.tsv` of an unzipped ColDP archive,
  columns by header name.
- Keeps the accepted usages of every rank, with their parent and the six
  classification columns. Provisionally accepted usages only serve to resolve
  parents. Synonyms are skipped and counted.
- Keeps the vernacular names in every language; the undetermined
  language is stored as `und`. One name per taxon and language is marked preferred.
- `--root` is off by default: the archive above is already limited to Plantae.
- Prints the counters: lines read, usages retained, skips by reason, taxa
  inserted, updated, unchanged, and kept because they are no longer in the
  archive (a taxon is never deleted, since quizzes may reference it).
- The import runs in **one transaction**: a failure leaves the referential as it
  was. A second run updates in place without duplicates.
- `--dry-run` cannot see duplicate ids or names of unimported taxa (they are
  detected in SQL during a real load).

The 2026-11-20 archive has 1,928,516 data lines in `NameUsage.tsv` (header
excluded), of which 709,792 accepted usages are kept.

Measured on a disposable database (2026-12-13, `--limit 5000` run twice): 5,000
taxa and 6,059 vernacular names written in 2.1 s; the second run inserted
nothing, left the 5,000 taxa unchanged and wrote no duplicate.

## `./ingest gbif`

### Download

```
./ingest gbif status                          # live count, configured maximum, predicate JSON
./ingest gbif request --dry-run               # live count and predicate JSON, nothing submitted
./ingest gbif request                         # request a DWCA download (needs an account)
./ingest gbif request --wait --out <dir>      # poll every 60 s (--poll-seconds), then save the zip
./ingest gbif status --key <key>              # status of a download
./ingest gbif status --key <key> --download --out <dir>
```

- The predicate selects the Pl@ntNet dataset
  (`7a3679ef-5582-4aaa-81f0-8c2545cafc81`), the Plantae root (`TAXON_KEY P`),
  still images, present records and the record licences `CC0_1_0`, `CC_BY_4_0`,
  `CC_BY_NC_4_0`, in `DWCA` format, with no e-mail notification. The checklist
  above appears twice, as GBIF requires: at the root of the request (taxonomy of
  the archive's taxon columns) and on the `TAXON_KEY` predicate (taxonomy of the
  filter). Without the second, GBIF reads `P` as a backbone key and the download
  is empty. Every value comes from `observation.ingest.gbif.*` in
  `application.yml`.
- **Threshold**: `request` counts first (occurrence search, same filter) and
  refuses above `observation.ingest.gbif.max-records` (3,000,000) unless
  `--force` is given. A count far above the expected ~2.6 million usually means
  a wrong filter.
- **Account**: `GBIF_USERNAME` and `GBIF_PASSWORD` in the environment or the
  git-ignored `.env` (see `.env.example`). Without them `request` fails before
  it submits the download, after the live count; `status` needs no account.
- The archive is written to `<dir>/<key>.zip.part`, then renamed to
  `<key>.zip` once complete.

### Import

```
./ingest gbif from-zip <download.zip>
./ingest gbif from-zip <download.zip> --dry-run
./ingest gbif from-zip <download.zip> --limit 1000
```

- Reads `occurrence.txt` and `multimedia.txt` straight from the zip, columns by
  header name.
- **Taxon**: the exact taxon is `taxonKey` if the referential holds it, else
  `acceptedTaxonKey`; an occurrence whose taxon the referential does not hold is
  skipped and counted. Its species (`species_taxon_id`) comes from the
  referential; it is empty above the species rank.
- **Dataset**: the dataset key of each occurrence goes to the
  `gbif_observation_dataset` dictionary; `observation.dataset_id` points to it.
- **Media**: still images with an http(s) URL, under the licence of the media
  item, else of the record, among CC0, CC BY, CC BY-NC, CC BY-SA and
  CC BY-NC-SA; an unknown licence is excluded. The credit is `rightsHolder`,
  else `creator`.
- An occurrence without a usable `eventDate` or without such a media item is
  skipped and counted.
- **Guard**: after reading and before any write, the first 1,000 taxon keys are
  checked. All numeric, or more than 80 % unknown to the referential, means a
  download made without the checklist (or a referential not loaded): the import
  stops and writes nothing.
- `--limit N` stops after N occurrences staged (date and taxon key present); the
  number written can be lower once the taxon and media filters apply.
- Prints the counters: lines read, skips by reason, observations inserted and
  updated, media written, observations without species.

### Resuming after a failure

The merge writes batches of 50,000 file lines, each committed on its own. A run
stopped half-way keeps the batches already written; run the same command again.
It upserts on `gbif_id`, so it writes the same rows without duplicates and keeps
the observation ids, and thus the observations pinned in quizzes.

### After a new ColDP import

`species_taxon_id` is resolved when an observation is written. If a new ColDP
import moves taxa (a variety attached to another species, a synonymy), the
cached values are stale: run `./ingest gbif from-zip` again on the last
download.

## Quiz-triggered downloads

The quiz worker freezes a disjoint, species-scoped selection of `HUMAN_OBSERVATION` occurrences,
from any dataset, after the coordination window. How the whole mechanism works is explained in
[taxon-observations-enrichment.md](taxon-observations-enrichment.md). It uses the same Catalogue of Life checklist semantics as the CLI. The interactive CLI
keeps its existing root and dataset defaults. Quiz archive bodies do not include a per-species
target or an import-only filter.

Quiz import verifies the archive, stages source identity before applying local filters, and merges
one species at a time. Each database block preserves the observation ID and advances the member
cursor and inserted counts in the same commit as the observations and their media. A resumed
worker stages the same archive again and verifies the stored ZIP and species projection hashes
before advancing that cursor. See the [operations notes](enrichment.md#exploitation-de-lenrichissement-à-la-création-dun-quiz).

## Attributions

- **Catalogue of Life**: the referential is published under **CC BY 4.0**. Cite
  the checklist version used, e.g. Catalogue of Life Checklist, DOI
  `10.48580/dgzzc` (the eXtended Release of the archive under `inputs/`).
- **GBIF**: each download has its own DOI, printed by `./ingest gbif status
  --key <key>`; cite it with the date of the download. Each image keeps its own
  licence and credit, shown with it.
