# Ingestion: taxon referential, GBIF occurrences and species descriptions

`./ingest` loads the bulk data sets the API reads:

- the **taxon referential**, from a Catalogue of Life ColDP archive (`./ingest coldp`);
- the **observation cache**, from a GBIF occurrence download in `DWCA` format
  (`./ingest gbif`);
- the **species descriptions**, from the scheme repository and a data export of Botascopia
  (`./ingest botascopia`, see [Species descriptions](#species-descriptions)).

The commands stream their files and write through PostgreSQL `COPY` into staging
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
./ingest botascopia schema --file <schema.json>           # description schema
./ingest botascopia data --file <export.csv> --names dev/botascopia-name-mapping.csv   # descriptions
```

The quiz seeders resolve their species by canonical name in the referential, the DWCA import
attaches each occurrence to a taxon of the referential, and the description import resolves
each name in the referential: all three need `./ingest coldp` first. The description import
also needs a loaded schema. The two `botascopia` commands depend on nothing else, so they can
run before or after the seeders and the GBIF import. The purge done by the migrations on a pre-Catalogue-of-Life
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

## Species descriptions

The descriptions come from [Botascopia](https://botascopia.inria.fr). Two inputs are needed:

- the **scheme repository** (`https://gitlab.inria.fr/botascopia/model.git`), which defines the
  questions of a description. [The schema script](#the-schema-script) turns one commit of it
  into a schema file;
- a **data export**, a CSV file with one line per answer, downloaded from the
  [Botascopia site](https://botascopia.inria.fr).

Neither is committed. Keep the clone, the schema file and the export under the git-ignored
`inputs/` directory.

> **Production**: no import into the production database before the written agreement of the
> Botascopia team on the reuse of the data and of the scheme. Development and test databases
> are not concerned.

### The schema script

```
uv run --project scripts/botascopia-schema botascopia-schema --ref production --out inputs/botascopia/schema.json
```

- Needs [uv](https://docs.astral.sh/uv/) and `git`; uv installs Python by itself. Run it from
  the root of the repository: the clone is kept in `inputs/botascopia/model` and fetched again
  on each run.
- `--ref` is a branch, a tag or a commit. `--repo` gives another address, or the path of a
  local clone.
- Reads the files of `schemes/common/`, expands every reference between them, and writes one
  JSON file: the tree of sections, groups, lists and fields, with the French label and help
  text of each, the options of each choice field, and the commit read (address, ref, commit,
  commit date).
- Prints the repository, the ref, the commit and its date, the number of nodes, fields and
  options, and the path of the file. A scheme it cannot read stops the script with status 1 and
  the file and line of the error; nothing is written.
- Its tests: `uv run --project scripts/botascopia-schema pytest`.

The kind of a choice field comes from the prefix of its options in the scheme:

| Prefix in the scheme | Kind | Stored value |
|---|---|---|
| `[ ]` and `?[ ]` | `WEIGHTED_CHOICE` | one or more options, each with a weight above 0 and at most 1 |
| `*[ ]` | `MULTIPLE_CHOICE` | one or more options |
| `@[ ]` | `SINGLE_CHOICE` | exactly one option |

### `./ingest botascopia schema`

```
./ingest botascopia schema --file inputs/botascopia/schema.json
./ingest botascopia schema --file inputs/botascopia/schema.json --dry-run   # read, compare and count, write nothing
```

- Loads the file as a new version of the schema and makes it the current one, in **one
  transaction**. The version is the commit of the scheme repository.
- A file whose commit is already the current version writes nothing
  (`Botascopia schema unchanged (nothing written)`). A commit loaded earlier and replaced since
  becomes current again, reloaded from its file.
- **No stored value is changed or deleted.** A value whose field or option the new schema
  removed, or whose field changed kind, stays stored and is left out of the answers of the
  API; it is served again if a later schema defines it.
- The labels that came from Botascopia are replaced by the ones of the file. A label of
  another origin (a translation, a corrected text) is never changed or deleted by a load.
- Prints the commit read (`source_repository`, `source_ref`, `source_commit`,
  `source_committed_at`), `nodes`, `fields` and `options`, then the differences with the schema
  that was current: `fields_added`, `fields_removed`, `fields_kind_changed`, `options_added`,
  `options_removed`, and `values_not_defined` with one line per reason
  (`values_not_defined[field removed]`, `[kind changed]`, `[option removed]`). A first load
  reports every field and option as added.
- Exit status: 0 done, 1 failed (unreadable or invalid file; `FAILED <reason>` on the error
  output, nothing written), 2 wrong options.

### `./ingest botascopia data`

```
./ingest botascopia data --file <export.csv> --names dev/botascopia-name-mapping.csv
./ingest botascopia data --file <export.csv> --names <mapping.csv> --dry-run   # read, check and count, write nothing
./ingest botascopia data --file <export.csv> --limit 5000                      # stop after 5,000 lines read
```

- Reads the columns `Latin`, `Path`, `Value`, `Source` and `Verified` by header name. Bytes
  written as `\ddd` are decoded as UTF-8.
- **Taxon**: the canonical name of `Latin` (genus, epithet, and `subsp.`, `var.` or `f.` with
  its epithet; authors dropped) must be the name of exactly one accepted taxon of the
  referential. A name that matches none, or several, is looked up in the file given with
  `--names`. Every line of a name that is still unresolved is skipped, and the name is printed
  with its number of lines.
- **`--names`**: a CSV file with the header `name,taxon_id`, one canonical name per line with
  the id of its accepted taxon. `dev/botascopia-name-mapping.csv` holds the synonyms of the
  export of 2026-12 against the Catalogue of Life archive of 2026-11-20. A name is added only
  when the archive gives one accepted usage for the name with the author the export writes,
  and when the export does not describe that accepted taxon under another name.
- **Value**: checked against the kind of its field in the current schema. One value is stored
  per taxon and path; a list item keeps its index (`type0`, `type1`).
- **Sources**: the `Source` column is split into sources of kind `ISBN`, `DOI`, `URL`,
  `REFERENCE` (a title and its authors) or `OBSERVATION`. Each distinct source is stored once
  and linked to its values.
- The import runs in **one transaction**: a failure writes nothing. A second run of the same
  file writes nothing; a changed value replaces the stored one, with its sources and its
  verified state. A value that is no longer in the file is **kept** and counted
  (`values_kept_outside_file`).
- `--dry-run` reads, checks and counts like a real run, and writes nothing.
- Exit status: 0 done, 1 failed (`FAILED <reason>`, nothing written: unreadable file, missing
  column, no schema loaded), 2 wrong options (`--limit` must be above 0).

**Never imported**:

- the `Author` column. It holds the e-mail address of the contributor of each line: it is
  dropped when the line is split, and is never stored, printed or logged;
- the photos: the lines of a field of kind `PHOTO` are counted in `photos_skipped`, and a
  source that names an image (`img:`) is left out like any source of an unknown kind;
- the `Family` column: the family of a taxon comes from the referential.

Counters printed:

| Line | Meaning |
|---|---|
| `lines_read` | data lines of the file, header excluded |
| `values_accepted` | lines that give a value to write |
| `lines_skipped[<reason>]` | lines left out, one line per reason (below) |
| `photos_skipped` | lines of a photo field, not counted in `lines_skipped` |
| `sources_left_out` | sources without a reference or of an unknown kind; their value is imported |
| `taxa_matched` | distinct taxa that the names of the file resolve to |
| `unresolved_names` | names without a taxon, then one `unresolved_name[<name>] <lines>` per name |
| `values_inserted`, `values_updated`, `values_unchanged` | what the merge did (real run only) |
| `values_kept_outside_file` | stored values that the file does not hold (real run only) |
| `duration_ms` | duration of the run |

| Skip reason | A line is skipped when |
|---|---|
| `malformed line` | it does not have the columns of the header |
| `blank name` | `Latin` is empty |
| `unresolved name` | its name gives no taxon, even with `--names` |
| `unknown path` | its path is no field of the current schema |
| `wrong shape` | its value is not written as its kind requires (an empty text, two options for a single choice, a text where a range is expected) |
| `unknown option` | it names an option its field does not have |
| `invalid weight` | a weight is 0 or less, or above 1 |
| `duplicate value` | a later line gives a value to the same taxon and path: the last line of the file is kept |

### Checks on the real inputs

The schema file of the commit `580e655ddcb1a9e04f72f5ff9d860448e25a4803` (2026-12-02), read
through the branch `production`. `main` and `development` were at the same commit on
2026-12-31; `production` is the branch to use until the Botascopia team names another.

- 2,617 nodes, 2,104 fields, 7,684 options. Fields by kind: 1,745 `WEIGHTED_CHOICE`, 156
  `SINGLE_CHOICE`, 108 `TEXT`, 66 `RANGE`, 24 `PHOTO`, 4 `MULTIPLE_CHOICE`, 1 `TAXON_NAME`.
- Compared with a reading of the input form of the Botascopia site (2,104 field slots): **no
  difference**. Same paths, same kind for each field, same labels, same options in the same
  order, same nested questions under each option. The comparison confirms the mapping of the
  prefixes above: every field the site shows as a single choice has `@[ ]`, every multiple
  choice without frequency has `*[ ]`, every choice with a frequency has `[ ]` or `?[ ]`.
- Compared with the data export (126,892 lines): its 1,879 distinct paths, once the item
  indexes are removed, are 1,120 paths of the schema. **None is unknown to the schema.** 984
  fields of the schema have no line in the export.

Run on the development database (2026-12-31, referential of 494,098 accepted taxa, mapping
file of 35 names):

```
Botascopia data import
lines_read                  126892
values_accepted             121208
lines_skipped[wrong shape] 365
lines_skipped[unresolved name] 756
lines_skipped[invalid weight] 5
photos_skipped              4558
sources_left_out            10
taxa_matched                1192
unresolved_names            7
values_inserted             121208
values_updated              0
values_unchanged            0
values_kept_outside_file    0
duration_ms                 18543
```

- A second run of the same command: 0 inserted, 0 updated, 121,208 unchanged, in 9.1 s. The
  dry run takes 2.7 s.
- Stored: 121,208 values on 1,189 taxa (61,659 verified), 1,609 distinct sources (979 `URL`,
  549 `REFERENCE`, 38 `OBSERVATION`, 37 `ISBN`, 6 `DOI`) and 94,676 links between a value and
  a source. No stored value or source holds an e-mail address.
- The names resolve to 1,192 taxa and 1,189 hold values: three taxa have only photo lines
  or skipped lines.
- Read through the API with `Accept-Language: fr`: `GET /api/v1/taxons/58Q42/description`
  (*Trifolium pratense*) answers `200` with 344 values, 290 of them verified, in 437 nodes
  under the six sections, with French labels. With `verification=verified` it serves the 290
  verified values and `filledCount` stays 344. `GET /api/v1/description-schema` answers `200`
  with 2,617 nodes (1.7 MB before compression), then `304` when its `ETag` is sent back.
- `wrong shape`: empty names of a species to compare with (`""` in a `TAXON_NAME` field), and
  11 lines that give two weighted options to a single choice (`[yes:0.5 no:0.5]`).
- `invalid weight`: 4 weights of 0 or less and 1 weight above 1.
- Without the mapping file, 42 names are unresolved (3,929 lines). The mapping file resolves
  35 of them. The 7 names that stay unresolved (756 lines) have no accepted taxon of their own
  in the referential:

| Name in the export | Lines | Why it is not mapped |
|---|---|---|
| `Alopecurus pratensis` | 91 | the archive holds this name only as an ambiguous synonym by another author |
| `Epipactis helleborine`, `Epipactis palustris`, `Epipactis phyllanthes` | 61, 73, 66 | provisionally accepted in the archive: the referential keeps accepted usages only |
| `Rubus fruticosus` | 174 | the archive gives the Linnaean name as a synonym of `Dasiphora fruticosa`, another plant than the bramble the export describes |
| `Beta vulgaris subsp. vulgaris` | 106 | a synonym of `Beta vulgaris`, which the export describes on its own lines: one taxon cannot receive both |
| `Taraxacum sect. Taraxacum` | 185 | the referential holds no section of a genus |

After a new ColDP import or a new export, run the data import with `--dry-run` first and
review the unresolved names: a taxon that became a synonym needs a line in the mapping file,
and a line of the mapping file whose taxon is no longer accepted must be corrected.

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
- **Botascopia**: the descriptions and the scheme come from
  [Botascopia](https://botascopia.inria.fr). The wording of the credit and the terms of reuse
  are part of the agreement to get from the Botascopia team before any production import.
- **GBIF**: each download has its own DOI, printed by `./ingest gbif status
  --key <key>`; cite it with the date of the download. Each image keeps its own
  licence and credit, shown with it.
