# Implementation Plan: REF-01-referentiel-taxonomique-ingestion — Référentiel Catalogue of Life et ingestion

**Branch**: `feat/REF-01-referentiel-taxonomique-ingestion` (`api`, `mobile`, et `gbif-api-kotlin-sdk` pour le § G0, à créer en implement depuis `main`) | **Date**: 2026-12-12 | **Statut**: **Approved** (review utilisateur 2026-12-13, arbitrages A-1..A-4 tranchés) | **Spec**: [spec.md](./spec.md) (Approved 2026-12-12) | **Linear**: PLANT-64

**Input**: `spec.md` + décisions Q1..Q10. Code relevé sur `api@2023d3e` et `mobile@fd238e4`.

## Summary

1. Le référentiel passe aux **IDs Catalogue of Life** (`String`) : schéma `taxon` refondu, toute la chaîne (domaine, persistance, contrat, SDK 0.8.0, mobile) suit.
2. La logique vernaculaire GBIF disparaît ; les noms viennent du ColDP, toutes langues.
3. Nouveau CLI **`./ingest`** : ColDP, puis download GBIF `DWCA` filtré (Pl@ntNet), en streaming.
4. Les tables `observation*` sont amincies, rattachées à l'espèce **et** au taxon exact, et leurs lectures **bornées** (préalable à 2,6 M lignes).
5. Données de dev liées aux taxons purgées, puis reseedées par nom canonique.

Les repères **[A-n]** renvoient aux décisions du § Arbitrages tranchés.

## Technical Context

**Language/Version**: Kotlin 2.3.21 / Java 21, Spring Boot 4.0.3, Maven multi-modules, Arrow.
**Storage**: PostgreSQL 17, Liquibase (appliqué hors application), Spring Data JDBC ; bulk par `COPY` (ajouter `org.postgresql:postgresql` en `compile` dans `taxon` et `observation` si absent).
**CLI**: picocli dans `server`, mêmes prérequis que `./seed`.
**Testing**: JUnit + AssertK, Testcontainers, `ktor-client-mock`, ArchUnit.
**Constraints**: mémoire CLI ≤ 1 Go ; aucune exception dans workflows/domaine ; aucun SQL d'un module sur les tables d'un autre ; aucune release du SDK API Plantaludum (seul le SDK GBIF 0.3.0 est publié, par l'utilisateur, § G0) ; `inputs/` jamais lu en entier par un agent, jamais commité.
**Scale/Scope**: ~710 k taxons, ~587 k noms, ~2,6 M observations, ~3,4 M médias. ~60 fichiers de production, ~40 de test, ~30 côté mobile.

## Constitution / AGENTS.md Check

| Gate | Statut |
|---|---|
| Chaîne Spec Kit | PASS — spec approuvée ; plan ; checklist, tasks, analyze à suivre |
| Frontières de modules | PASS avec décision explicite — nouveaux ports publiés `TaxonImportApi` (`taxon-api`) et `ObservationImportApi` (`observation-api`) ; `observation` interroge `TaxonApi` pour savoir quels taxons existent (arête Maven `observation → taxon-api` déjà présente dans `observation/pom.xml`) |
| Couches hexagonales | PASS — CLI → port in → workflow → port out → adapter (`coldp`, `dwca`, `gbif`, `persistence`) |
| Liquibase | PASS — rollback et déploiement simultané documentés (§ A) ; destructif assumé (app non déployée) |
| Contrat + SDK | PASS — rupture versionnée 0.8.0, régénérés ensemble, sans release ; SDK GBIF 0.3.0 publié (§ G0) |
| Permissions | PASS — aucune ligne `SecurityConfig` |
| Secrets | PASS — `GBIF_USERNAME` / `GBIF_PASSWORD` par env ou `.env` ignoré ; `.env.example` sans valeur |

## Ordre des chantiers

| # | Chantier | Dépend de | § |
|---|---|---|---|
| 0 | Préalables et vérifications | — | ci-dessous |
| 1 | Suppression du vernaculaire GBIF (réduit la surface avant la refonte) | 0 | B |
| 2 | Migrations + ids `String` + domaine taxon (un seul bloc compilable) | 1 | A, C |
| 3 | Observations : colonnes slim + lectures bornées | 2 | D |
| 4 | Ingestion ColDP + `./ingest coldp` | 2 | E |
| 5 | Recherche et performance | 2, 4 | F |
| 6a | SDK GBIF 0.3.0 (`taxonKey` `String`) — 🛑 publication par l'utilisateur | 0 | G0 |
| 6 | GBIF : `checklistKey`, flag du read-through | 3, 6a | G |
| 7 | Download + ingestion DWCA + `./ingest gbif` | 3, 4, 6 | H |
| 8 | Seeders (purge + reseed) | 4 | I |
| 9 | OpenAPI + SDK 0.8.0 | 2, 3 | J |
| 10 | Mobile mécanique | 9 | K |
| 11 | Docs, fumigation, flow-back | tous | L |

### Chantier 0 — préalables

- Arbre git : seuls `.specify/presets/`, `.specify/workflows/.cache/`, `inputs/` (et ce dossier de spec) non suivis ; les préserver, ne pas les commiter (spec exceptée).
- Ajouter `inputs/` à `.git/info/exclude` local, sans toucher `.gitignore` sauf demande.
- **V0 (utilisateur, fumigation avant de clore le chantier 7, non bloquant pour le design)** : un petit download `DWCA` réel (une espèce, un pays, `checklistKey` COL) avec son compte GBIF. L'utilisateur a confirmé que **`taxonKey` porte l'ID COL** (`String`) en taxonomie COL ; V0 vérifie les en-têtes et `acceptedTaxonKey`. Extraire 20 lignes anonymisées comme fixture.

## A. Migrations Liquibase

Ordre du master inchangé (`taxon`, `observation`, `quiz`, `user`, `seeder`) ; les nouveaux changeSets s'ajoutent en fin de chaque changelog.

| ChangeSet | Contenu | Rollback documenté |
|---|---|---|
| `taxon-4-col-referential` | `TRUNCATE` taxon, ancestor, vernacular ; `DROP TABLE taxon_ancestor` ; `taxon.id` et `taxon_vernacular_name.taxon_id` → `VARCHAR(32)` ; drop des 5 colonnes GBIF/lookup ; ajout `rank VARCHAR(64) NOT NULL`, `status VARCHAR(30) NOT NULL`, `parent_id VARCHAR(32)` (FK `DEFERRABLE INITIALLY DEFERRED`), `kingdom, phylum, clazz, "order", family, genus` | structure d'origine recréée (`BIGINT`, colonnes, `taxon_ancestor`) ; **données perdues** |
| `taxon-5-multilingual-names` | PK `(taxon_id, language, name)` ; index unique partiel `(taxon_id, language) WHERE preferred` ; drop `idx_taxon_vernacular_name_language` | PK et index d'origine (table vidée d'abord) |
| `taxon-6-unaccent` | `CREATE EXTENSION IF NOT EXISTS unaccent` + `plantaludum_unaccent` identique à `quiz-4` (le master exécute `taxon` **avant** `quiz`, et les tests de module n'ont que leur changelog ; même motif que `user-profile-1`) | no-op documenté |
| `taxon-7-search` | `CREATE EXTENSION IF NOT EXISTS pg_trgm` ; colonnes générées `search_name` (taxon, vernaculaire) ; GIN `gin_trgm_ops` sur `taxon.search_name` et, partiel `WHERE language = 'fra'`, sur le vernaculaire ; `idx_taxon_parent_id` | drop index puis colonnes (extension conservée) |
| `observation-5-col-taxon-id` | `TRUNCATE` observation, media, `taxon_media_refresh` ; `taxon_id` → `VARCHAR(32)` ; ajout `species_taxon_id VARCHAR(32)` **nullable** (sans FK) ; `idx_observation_species_taxon_id_id (species_taxon_id, id)` ; `idx_observation_taxon_id_id (taxon_id, id)` remplace `idx_observation_taxon_id` | types et index d'origine, `species_taxon_id` et son index supprimés |
| `observation-6-slim` | drop des 6 colonnes `observation` et des 6 colonnes `observation_media` (FR-006) | colonnes recréées vides, **nullables** |
| `quiz-7-col-taxon-id` | `TRUNCATE quiz` (cascade espèces/épingles), `quiz_game` (cascade erreurs), `quiz_progression`, `quiz_like` ; `quiz_species.taxon_id`, `quiz_game_error.correct_taxon_id` et `answered_taxon_id` → `VARCHAR(32)` | types `BIGINT` ; données perdues |
| `quiz-8-reset-quiz-seeders` | `DELETE FROM seeder_history WHERE id IN (quiz:demo-quizzes, quiz:editorial-quizzes, quiz:demo-quiz-games)` ; précondition `tableExists`, `onFail: MARK_RAN` (base neuve) | no-op |

- `quiz_game_error` n'était pas listé dans la spec : il porte aussi des ids de taxon.
- **Déploiement** : code et migrations ensemble (arrêt API → `mvn -N liquibase:update` → nouvelle API), comme `observation-4`. L'ancien code ne fonctionne pas sur le nouveau schéma. Rollback : `rollbackCount` d'abord, puis ancien code.
- La purge dans les changeSets vaut pour **tout** environnement : acceptable uniquement parce que l'application n'est pas déployée ; à écrire dans le commentaire des changeSets et `docs/liquibase-notes.md`.
- Comptes, profils, amitiés et blocages ne sont pas touchés.
- Le rollback de `quiz-4` (drop de la fonction) échoue tant que `search_name` existe : annuler `taxon-7` d'abord. Étendre `UnaccentFunctionDriftTest` à `taxon-6`.
- Tests : `TaxonMigrationTest`, `ObservationMigrationTest` (étendu), `QuizMigrationTest` — update, rollback, update.

## B. Suppression du vernaculaire GBIF (FR-004)

**Supprimer** : `RefreshTaxonVernacularNameUseCase`, `GbifVernacularNamePort`, `GbifVernacularNameClientAdapter`, `VernacularNameTopUp(+Adapter)`, `TaxonEnrichmentStatePort/Adapter`, `TaxonGbifConfig`, `TaxonEnrichmentProperties`, `TaxonApi.refreshTaxonVernacularName` + `RefreshTaxonVernacularNameCommand` / événements, les branches `TaxonVernacularName*` de `TaxonPersistenceAdapter.handle`, l'enrichissement dans `RegisterTaxonUseCase`, `EnrichVernacularCommand`, `vernacularTargets`/`vernacularLookupStates`/compteur `taxa_without_french_name`, `taxon.enrichment.*` dans les `application.yml`, les dépendances GBIF SDK et `ktor-client-mock` de `taxon/pom.xml`, et leurs tests.

**ArchUnit** (`taxon`) : aucune classe de `org.plantaludum.base.taxon..` ne dépend de `org.plantaludum.gbif..`.

## C. Identifiant `String` et domaine taxon (FR-002, FR-003)

- `TaxonId : SimpleType<String>` — non vide, ≤ 32, `[0-9A-Z-]` (jeu de caractères vérifié au premier import ; élargir si le compteur de rejets le montre). Aucune conversion numérique nulle part.
- Domaine : `Lineage`, `TaxonRef`, `TaxonRank`, `GbifReference` supprimés ; `Classification(kingdom, phylum, clazz, order, family, genus: String?)`, `rank: NonEmptyString`, `status`, `parentId: TaxonId?`.
- `VernacularName` : langue libre ; `newTaxonData` ne réduit plus à un nom par langue ; invariant : au plus un `preferred` par langue ; `preferredFrench()` inchangé.
- Persistance : `TaxonEntity` sans `ancestors`. Les agrégats de lecture ne chargent que les noms **`fra`** (requête dédiée) : charger toutes les langues sur chaque carte est inutile. Conséquence : interdire tout `update` d'agrégat sur `taxon` (il effacerait les autres langues) — le seul écrit restant est l'insert de `POST /taxons`.
- Ports : `findById/findByIds(String)`, `TaxonSearchCriteria.excludedIds: Set<String>`, nouveau `TaxonApi.getTaxaByCanonicalNames(names)` (seeders) et `TaxonApi.resolveObservationTaxa(ids)` (ingestion observations, § E).
- `POST /api/v1/taxons` (conservé) : `TaxonDtoIn(id, scientificName, classification, rank = "species", parentId?, vernacularName?)` remplace `lineage` + `gbifReference` ; préchauffage observations conservé.
- `quiz` : `QuizSpecies.taxonId`, entités, `UserQuizGame*`, DTO `quiz-api` (dont le filtre `taxonId` de la recherche de quiz), mappers, workflows. Invariant 007 conservé (aucune validation d'existence).
- `observation` : `Observation`, `MediaItem`, ports, `taxon_media_refresh`, contrôleur (`{taxonId}` String), `MediaFillScheduler`.
- Web : `excludeTaxonIds: List<String>?` ; valeur au mauvais format ⇒ 400.

## D. Observations : colonnes slim et lectures bornées (FR-006, SC-007)

### Colonnes

- `ObservationEntity`, `MediaRecord`, domaine (`Identification`, `VerificationStatus`, `remarks`, champs de `Location`, `format`, `title`, `creator`, `source`, `License.attributionRequired/sourceUrl`), mappers et fusion du refresh adaptés. `recordedBy` et `createdDate` restent.
- **Crédit** : `license_rights_holder = rightsHolder ?: creator` à **chaque** écriture (l'adaptateur GBIF le fait déjà) ; `attributionText()` = `rightsHolder ?: "Unknown"`. L'affichage est inchangé : le mobile montre `attributionText`, jamais `creator`.
- **Contrat** : retirer `MediaDtoOut.title` et `SpeciesImageDtoOut.creator` (`rightsHolder` conservé).
- Parsing de licence sorti de l'adaptateur vers le domaine (`LicenseType.parse`), avec priorité au suffixe entre parenthèses (`"Susan Brown (cc-by-sa)"` ⇒ `CC_BY_SA`, quel que soit le nom de l'auteur).

### Rattachement espèce + taxon exact [A-4]

- `observation.taxon_id` = **taxon exact** de l'occurrence ; `observation.species_taxon_id` = **espèce** résolue en remontant `parent_id` jusqu'au rang `species` (le taxon lui-même s'il est une espèce ; `NULL` au-dessus de l'espèce ou sans ancêtre de rang espèce).
- Domaine : `Observation.speciesTaxonId: TaxonId?` ; renseigné à **chaque** écriture (import DWCA, ingest admin, préchauffage, top-up, refresh). Non exposé par l'API.
- Une observation est lue pour `t` si `species_taxon_id = t` **ou** `taxon_id = t`. `selectForDisplay` (filtre et épingles) et le regroupement par taxon des workflows appliquent cette même règle au lieu de la seule égalité sur `taxonId`.
- Aucune requête récursive inter-modules à la lecture.

### Lectures bornées (indispensable)

Aujourd'hui `GetObservationsForTaxa`, `GetCachedImagesForTaxa`, `findFirstImageByTaxonIds`, `findImagesByTaxonId` et `RefreshTaxonMedia` chargent **toutes** les observations d'un taxon, agrégats compris. Une espèce courante Pl@ntNet en aura des dizaines de milliers.

- `FindObservationPort.findDisplayCandidates(taxonIds, perTaxon)` : une requête, deux chemins indexés bornés puis réunis :

```sql
SELECT t.id AS requested_id, c.id AS observation_id
FROM unnest(:taxonIds) AS t(id)
CROSS JOIN LATERAL (
  (SELECT o.id FROM observation o WHERE o.species_taxon_id = t.id AND <média image réutilisable> ORDER BY o.id LIMIT :perTaxon)
  UNION
  (SELECT o.id FROM observation o WHERE o.taxon_id = t.id AND <média image réutilisable> ORDER BY o.id LIMIT :perTaxon)
  ORDER BY id LIMIT :perTaxon
) c;
```

- Sert le détail de quiz, les cartes de recherche, la preview et `/images` ; ordre par id croissant inchangé.
- Refresh : `countByTaxonId` (plafond, même règle espèce ou taxon exact) + `findByGbifIds(fetched)` au lieu de `findByTaxonId`.
- Supprimer `findByTaxonId(s)` des ports pour que le chargement complet ne puisse plus revenir.
- Ingest à la demande : `findByGbifId` unitaire conservé (≤ 20).

## E. Ingestion ColDP (FR-001) et `./ingest`

### Découpage

```text
taxon-api     port/in/TaxonImportApi.importColdp(ImportColdpCommand(path, rootTaxonId="P", limit?, dryRun))
taxon         application/workflows/ImportColdpUseCase
              application/port/out/{ColdpSourcePort, TaxonBulkLoadPort}
              adapter/out/coldp/ColdpFileReader        # lecture ligne à ligne
              adapter/out/persistence/TaxonBulkLoader  # COPY + fusion SQL
server        ingest/IngestCommand (+ sous-commandes), wrapper ./ingest, branche "ingest" dans PlantaludumApplication
```

### Lecture

- TSV **sans quoting** : découpage sur `\t`, déséchappement `\t \n \r \\`, colonnes résolues par l'en-tête `col:*` (jamais par position), UTF-8.
- `NameUsage.tsv` : garder `accepted` ; garder aussi en staging le couple `(id, parentID)` des `provisionally accepted` (résolution des parents). `scientific_name_canonical = scientificName`, `full = "scientificName authorship"`.
- Racine Plantae : l'archive est préfiltrée ; si `--root` ≠ racine de l'archive, filtrer par descendance en SQL sur le staging.
- Ligne malformée, id invalide ou dupliqué : **sautée et comptée** par motif.
- `VernacularName.tsv` : toutes langues ; langue vide ⇒ `und` (38 689 lignes) ; nom blanc ou taxon non retenu (596) ⇒ sauté ; doublons `(taxon, langue, nom)` dédoublonnés (82).

### Fusion (une transaction, depuis des tables de staging `UNLOGGED` temporaires)

1. `parent_id` = plus proche ancêtre **accepté** (CTE récursive sur les 989 cas), `NULL` pour la racine et, avec `--limit`, pour un parent non chargé.
2. Classification : colonnes de la ligne ; si `rank ∈ {kingdom, phylum, class, order, family, genus}`, la colonne de son rang reçoit son propre nom (vide dans l'archive).
3. Upsert `ON CONFLICT (id) DO UPDATE` — seulement si une valeur change (`IS DISTINCT FROM`), pour que la relance soit peu coûteuse.
4. Vernaculaires : pour les taxons de l'import, remplacement complet (delete + insert).
5. Taxons en base absents de l'archive : **conservés** et comptés (aucune suppression implicite).

### Résolution de l'espèce [A-4]

- `TaxonApi.resolveObservationTaxa(ids): Map<TaxonId, TaxonId?>` — les ids inconnus sont absents ; la valeur est l'espèce (CTE récursive sur `parent_id` jusqu'à `rank = 'species'`, dans le module `taxon`), sinon `null`. Appelé par lots.
- S'exécute après l'import ColDP : c'est lui qui pose `parent_id`.
- Mesuré sur l'archive : sur 63 964 taxons infraspécifiques acceptés, 1 894 n'ont aucun ancêtre de rang espèce et 47 passent par une espèce `provisionally accepted` (non ingérée). Leurs observations restent rattachées au seul taxon exact ; les compter à l'import.

### Règle `preferred` (déterministe, indépendante de l'ordre du fichier)

Par `(taxon_id, language)` : le nom **contenu dans le plus grand nombre de noms** du même groupe (comparaison `search_name`), puis `sourceID` numérique croissant, puis `name`. Calculée en SQL sur le staging ; `sourceID` n'est pas persisté.

Essai sur l'archive : *coquelicot*, *bleuet*, *trèfle blanc*, *ortie*. Le tri simple `sourceID` puis nom, cité en exemple au cadrage, donnait « coucou » pour *Trifolium repens* et « barbeau » pour *Centaurea cyanus*.

### CLI

```text
./ingest coldp --path <dir> [--root P] [--limit N] [--dry-run]
./ingest gbif status  [--key K] [--download --out <dir>]
./ingest gbif request [--force] [--wait] [--out <dir>]
./ingest gbif from-zip <zip> [--limit N] [--dry-run]
./ingest status                      # compteurs en base, via les APIs des modules
```

- Wrapper `./ingest` calqué sur `./enrich` ; `-Xmx1g` dans le wrapper.
- Compteurs par étape (lues, retenues, sautées par motif, insérées, modifiées, durée) ; progression toutes les 100 000 lignes.
- Exit ≠ 0 sur échec ; un import échoué ne laisse rien (transaction).
- `--dry-run` : lit et compte, aucune écriture. `--limit N` : N usages (`coldp`) ou N occurrences (`gbif`) **retenus**.
- Prod : autorisé (ce n'est pas un seeder).

## F. Recherche (FR-007) et performance

- Contrat inchangé. Requête réécrite en **union de deux chemins indexés** (le `OR EXISTS` actuel empêche les index) :
- **[A-3]** Espèces seules « pour l'instant » : un seul prédicat SQL ; élargir plus tard = changer ce filtre, sans paramètre ni abstraction ajoutés.

```sql
WITH hits AS (
  SELECT id FROM taxon WHERE search_name LIKE :pattern ESCAPE '\'
  UNION
  SELECT taxon_id FROM taxon_vernacular_name WHERE language = 'fra' AND search_name LIKE :pattern ESCAPE '\'
)
SELECT t.id FROM hits JOIN taxon t USING (id)
WHERE t.rank = 'species'                      -- [A-3] espèces seules
  AND t.id NOT IN (:excluded)
ORDER BY lower(t.scientific_name_canonical), t.id LIMIT :size OFFSET :offset;
```

- `:pattern` = `'%' || plantaludum_unaccent(lower(:term)) || '%'`, jokers échappés comme aujourd'hui.
- **Index après insertion massive** : Liquibase les déclare (source unique). Au chargement initial (table vide), le loader lit leurs définitions dans `pg_indexes`, les supprime, charge, les recrée à l'identique, puis `ANALYZE` — dans la même transaction, sans DDL recopiée. Relance incrémentale : index laissés en place. Même mécanique pour `observation*` (hors PK et `gbif_id` unique, nécessaires à l'upsert).
- **Gate de performance** (avant de clore le chantier 5) : base jetable remplie par `generate_series` (710 k taxons, 590 k noms, 2,6 M observations), `EXPLAIN ANALYZE` pour `pa`, `pap`, `coquelicot`, un terme sans résultat ; cible p95 ≤ 300 ms.
  - `pg_trgm` ne sert pas les termes de **2 caractères** : ils restent en scan séquentiel sur la colonne pré-calculée. Si la cible est manquée pour eux, **arrêt et remontée** (ne pas changer le contrat `q ≥ 2` sans décision).
- `pg_trgm` avait été retiré des titres de quiz (EXP-02A, rejet du flou) : ici il ne sert qu'à accélérer une **sous-chaîne** exacte, aucun flou.

## G0. SDK GBIF 0.3.0 [A-2]

Dépôt `gbif-api-kotlin-sdk` (aujourd'hui `0.2.0` ; `searchOccurrence` a déjà `checklistKey` mais type `taxonKey: List<Int>`).

1. Branche `feat/col-string-taxon-keys` depuis `main`.
2. Surcharger le paramètre `taxonKey` en tableau de `string` dans `scripts/fix_specs.py`, régénérer depuis le snapshot `specs/` (pas de retouche manuelle du code généré). La classification COL de la réponse (`classifications[checklistKey].acceptedUsage.key`) est déjà modélisée en `String`.
3. Tests : requête sortante avec `taxonKey=3W7ZK` + `checklistKey`. README.
4. Version `0.3.0` dans `build.gradle.kts` (rupture de signature, mineure en 0.x). `./gradlew publishToMavenLocal`, puis `api/pom.xml` à `0.3.0`.
5. 🛑 **Point de contrôle utilisateur** (pratique T328) : **l'utilisateur** signe le tag `v0.3.0`, le pousse et crée la GitHub Release qui déclenche `publish.yml`. L'agent ne tague, ne pousse ni ne publie ; `./scripts/release.sh` n'est pas exécuté par l'agent. En attendant, la suite compile sur `mavenLocal` et la CI de l'API reste rouge.

Le mobile n'est pas concerné par ce SDK dans ce lot.

## G. Appels GBIF (FR-008, Q10) [A-2]

- `GbifOccurrenceClientAdapter` : SDK GBIF **0.3.0**, `searchOccurrence` avec `taxonKey` en `String` et `checklistKey` paramétrable (`observation.gbif.checklist-key`, défaut COL), mêmes filtres qu'aujourd'hui. Taxon exact = `classifications[checklistKey].acceptedUsage.key`, à défaut l'id demandé ; espèce résolue par `resolveObservationTaxa` avant écriture. Les champs `taxonKey` de premier niveau de la réponse (anciens entiers) ne sont pas utilisés.
- `observation.enrichment.detail.enabled` : le flag **existe déjà** ; passer le défaut à `false` (classe de propriétés et `application.yml`), documenter. Budget 4 s, pacing, breaker, anti-retry inchangés.
- Restent actifs, adaptés `checklistKey` : `/images` (top-up), ingest admin, préchauffage de `POST /taxons`, `./enrich media`.
- Tests : requête sortante (taxonKey alphanumérique + checklistKey) ; détail par défaut ⇒ aucun appel.

## H. Download et ingestion DWCA (FR-005)

### Demande

- `observation` : port in `ObservationImportApi` ; port out `GbifDownloadPort`, adapter ktor (JSON du prédicat écrit explicitement, auth Basic).
- Prédicat `and` : `DATASET_KEY = 7a3679ef-…`, `TAXON_KEY = P` (avec `checklistKey`), `MEDIA_TYPE = StillImage`, `OCCURRENCE_STATUS = PRESENT`, `LICENSE in (CC0_1_0, CC_BY_4_0, CC_BY_NC_4_0)` ; `format = DWCA`, `checklistKey` à la racine, `sendNotification = false`. Dataset, racine et licences paramétrables.
- Avant demande : `search?…&limit=0`, mêmes filtres ; refus au-delà de `observation.ingest.gbif.max-records` (défaut **3 000 000** ; Pl@ntNet = 2 592 699 aujourd'hui) sauf `--force`.
- `request` affiche la clé ; `--wait` interroge toutes les 60 s jusqu'à `SUCCEEDED` (échec/annulation ⇒ exit ≠ 0) puis télécharge en flux vers `--out` (fichier `.part` renommé à la fin). `status --key` permet de reprendre.

### Ingestion

1. `ZipFile` : `occurrence.txt` puis `multimedia.txt`, lus en flux sans extraction, colonnes par en-tête, `COPY` vers deux tables de staging `UNLOGGED`.
2. **Taxon exact** = `taxonKey` (ID COL `String`, confirmé par l'utilisateur) ; s'il n'est pas dans le référentiel (synonyme : seuls les `accepted` sont ingérés), `acceptedTaxonKey`. **Espèce** (`species_taxon_id`) résolue depuis ce taxon exact (§ E) **[A-4]**.
3. **Garde anti-ancienne backbone** : si les clés des 1 000 premières lignes sont toutes numériques ou inconnues à plus de 80 %, abandon avec message (download fait sans `checklistKey` COL ; certaines clés numériques collisionneraient avec des IDs COL).
4. Clés distinctes validées et résolues par lots via `TaxonApi.resolveObservationTaxa` ; occurrences inconnues sautées et comptées ; occurrences sans espèce comptées.
5. Média retenu si `StillImage`, URL http(s), licence du média (sinon de l'enregistrement si le média n'en déclare aucune) parmi **CC0, CC_BY, CC_BY_NC, CC_BY_SA, CC_BY_NC_SA** (`License.allowsReuse()`, licence inconnue en plus exclue) **[A-1]**. Le filtre CC0/BY/BY-NC de Q9 porte sur l'**enregistrement** (prédicat de download).
6. Occurrence sans média retenu ou sans `eventDate` exploitable ⇒ sautée et comptée (pas de `LocalDate.now()`).
7. Mapping : heure locale, `locality` (`locality` → `verbatimLocality` → `stateProvince`), `sourceUrl` (`references` → `occurrenceID`, http) — mêmes règles que l'adapter API, factorisées.
8. Fusion par lots : upsert sur `gbif_id` (`taxon_id` et `species_taxon_id` compris) (les ids d'observation, donc les épingles, sont conservés) puis remplacement des médias des observations touchées, ordre du fichier préservé. Lots de 50 000 avec commit par lot : une reprise après échec est idempotente.
9. Staging supprimé. Disque : prévoir ~15 Go libres pour le volume Postgres pendant l'import.

## I. Seeders et purge (FR-011)

- La purge est faite par les migrations (§ A) ; rien à lancer à la main.
- `DemoQuizzesSeeder` (32 noms) et `EditorialQuizzesSeeder` (8 noms, 3 quiz, type PROD) : plus de `registerTaxon` ni de clés GBIF ; `getTaxaByCanonicalNames` (accepté, rang `species`). Un nom absent ou ambigu ⇒ échec explicite « lancer d'abord `./ingest coldp` ». Vérifié : 40/40 résolus de façon unique sur l'archive.
- Les noms FR écrits à la main par le seeder éditorial disparaissent ; ceux du référentiel les remplacent (*Hepatica nobilis* n'en a aucun : nom latin affiché).
- `DemoQuizGamesSeeder` : inchangé hors types (ids de quiz stables).
- Ordre opérateur : `mvn -N liquibase:update` → `./ingest coldp …` → `./seed up` (+ `--type prod`) → `./ingest gbif …`.
- Tests de seeders : insérer un mini-référentiel en fixture.
- `./enrich` : `--taxon` String ; cibles et compteurs adaptés ; `EnrichCliTest`.

## J. OpenAPI + SDK 0.8.0 (FR-010)

- API locale lancée sur la base migrée → `sdk/scripts/generate.sh` ; snapshot et code commités ensemble.
- Contrôler : ids `String` partout (dont `excludeTaxonIds`, path params, filtre `taxonId`) ; `GbifReference*`, `TaxonRefDtoIn`, `MediaDtoOut.title`, `SpeciesImageDtoOut.creator` absents ; aucun `Long` de taxon résiduel.
- Version : note README + `0.8.0` dans le mobile, convention 0.7.0. **Aucun tag, aucune release.**

## K. Impact mobile (adaptation mécanique uniquement)

Chemins sous `mobile/shared/src/commonMain/kotlin/org/plantaludum/mobileapp/`. Aucun nouvel écran, aucune nouvelle logique.

| Zone | Fichiers | Changement |
|---|---|---|
| Version | `gradle/libs.versions.toml` | `plantaludum-apiSdk = "0.8.0"` (`includeBuild` inchangé) |
| Room | `core/database/quiz/{TaxonEntity, QuizTaxonCrossRef, QuizDao}.kt`, `core/database/{PlantaludumDatabase, DatabaseMigrations}.kt`, `shared/schemas/…/5.json` | `taxonId` TEXT ; version 5, `MIGRATION_4_5` : recrée `taxon` et `quiz_taxon_cross_ref`, vide le cache `quiz`, met `favorite_quiz.speciesJson` à `NULL` |
| Explore | `features/explore/domain/{Quiz, TaxonMetadata}.kt`, `data/mappers/QuizMapper.kt`, `data/local/{QuizLocalDataSource, RoomQuizLocalDataSource, QuizCacheMapper}.kt`, `data/repository/TaxonMetadataResolver.kt`, `presentation/feed/components/SpeciesCard.kt` (previews) | `Long` → `String` |
| Favoris | `features/favorites/data/local/FavoriteSnapshotMapper.kt` | `taxonId: String` |
| Création | `features/quiz-create/{domain/QuizCreateRepository, data/DefaultQuizCreateRepository, presentation/CreateQuizState, CreateQuizScreen, CreateQuizViewModel}.kt` | `Long` → `String` |
| Sélection | `features/species-select/{domain/SpeciesSearchRepository, data/DefaultSpeciesSearchRepository, di/SpeciesSelectModule, presentation/SpeciesSelectViewModel, SpeciesSelectState, SpeciesSelectScreen}.kt` | `Long` → `String` |
| Navigation | `app/shell/{TopLevelDestination, AppShell}.kt` | `List<String>` dans la route et le retour `savedStateHandle` |
| Détail | `features/quiz-detail/domain/{QuizDetail, QuizDetailMappers}.kt` | `taxonId: String` ; champ `creator` retiré (jamais affiché) ; `rightsHolder` inchangé |
| Tests | `commonTest` : `explore/*`, `favorites/FavoriteFakes`, `quiz-create/*`, `species-select/SpeciesSelectViewModelTest`, `quiz-detail/QuizDetailFixtures`, `search/SearchRepositoryNoCacheTest` ; `androidHostTest` à vérifier | littéraux `String` ; ajouter un test de `MIGRATION_4_5` |

La liste vient d'une recherche textuelle : le compilateur fait foi.

## Tests (FR-012)

| Niveau | Cas |
|---|---|
| Unitaires `taxon` | lecteur TSV (échappements, en-tête réordonné, ligne courte) ; mapping accepted/autres, rang verbatim, `und` ; `TaxonId` |
| Intégration `taxon` | mini-ColDP **généré** (~200 usages, ~100 noms) : parents sautés, classification auto-remplie, `preferred`, résolution d'espèce (variété, sous-espèce, genre ⇒ `null`), relance sans doublon, `--limit`, `--dry-run`, index recréés ; recherche (FR/non-FR ignoré, accents, jokers, rang, exclusion, pagination) |
| Unitaires `observation` | `LicenseType.parse` ; mapping DWCA ; heure/localité ; garde backbone ; seuil et `--force` ; JSON du prédicat ; polling (ktor mock) |
| Intégration `observation` | mini-DWCA zip généré (~100 occurrences + médias) : import, relance (ids stables), médias écartés ; **borne par taxon** (500 observations ⇒ N chargées) ; lecture par espèce **et** par taxon exact ; les 5 licences média acceptées ; refresh |
| Web `server` | ids `String` de bout en bout ; détail `READY` après import ; détail sans appel GBIF par défaut |
| CLI | `IngestCliTest` (codes de sortie, compteurs) ; `EnrichCliTest` ; seeders |
| Migrations | § A |
| ArchUnit | `taxon` sans GBIF ; nouveaux adapters ; frontières inchangées |

Aucun test n'utilise `inputs/`.

## Fumigation réelle

1. `./ingest coldp --path inputs/2026-11-20-catalogue-of-life-xr-plantae --dry-run` (compteurs ≈ 1 928 517 lues, 709 792 retenues).
2. `--limit 5000` deux fois sur une base jetable.
3. `./ingest gbif from-zip <zip V0> --limit 1000`.

Les imports complets (ColDP, download et DWCA Pl@ntNet) sont **lancés par l'utilisateur**. SC-001..SC-004 et SC-007 en conditions réelles se vérifient à ce moment-là.

## L. Documentation

Nouveau `docs/ingestion.md` (CLI, ordre opérateur, identifiants GBIF, disque) ; `docs/{enrichment, seeders, liquibase-notes, modulith, roles-and-permissions}.md` ; `.env.example` ; README du SDK ; notes croisées dans les specs EXP-01/EXP-04/008 (ids, read-through, vernaculaire) ; attribution Catalogue of Life (CC BY) et GBIF (DOI du download) consignée dans `docs/ingestion.md`.

## Gates

1. `mvn -pl taxon -am test`, `-pl observation`, `-pl quiz`, `-pl feed` ; puis `mvn test` complet.
2. Migrations : update / rollback / update verts ; `mvn -N liquibase:update` sur la base de dev.
3. Gate de performance § F.
4. SDK régénéré, build OK.
5. Mobile : tests host et iOS, `assembleDebug` (échec iOS `gbifOccurrenceTest` préexistant à noter).
6. Aucune ligne `SecurityConfig`, aucun tag/release, `inputs/` et `.specify/` intacts.
7. Builds et tests lourds : passer par `openchamber-heavy`.

## Risques

| Risque | Mitigation |
|---|---|
| En-têtes du DWCA différents de la doc | `taxonKey` = ID COL confirmé ; colonnes par nom ; fumigation V0 ; garde § H.3 |
| `species_taxon_id` périmé après un réimport ColDP qui change la hiérarchie | rejouer l'ingestion DWCA (l'upsert le recalcule) ; à écrire dans `docs/ingestion.md` |
| SDK GBIF 0.3.0 non publié au moment du merge | `mavenLocal` en attendant ; merge après le point de contrôle |
| Termes de 2 caractères lents à 710 k lignes | colonne pré-calculée ; gate § F ; remontée |
| Lectures non bornées oubliées | ports « tout charger » supprimés ; test de borne |
| Espèces sans image (read-through coupé) | assumé (Q10=B) ; flag réactivable ; état `UNAVAILABLE` déjà géré par le mobile |
| Purge des quiz créés à la main en dev | assumée (Q4=A) ; annoncée avant `liquibase:update` |
| Disque / durée de l'import | staging `UNLOGGED`, lots, index différés ; mesure au `--limit` puis extrapolation |
| Refonte d'ids large (~60 fichiers) | chantier 2 en un bloc compilable, après la suppression § B |

## Arbitrages tranchés (utilisateur, 2026-12-13 — plan APPROUVÉ)

| # | Décision | § |
|---|---|---|
| **A-1** | **a** — médias SA et NC-SA acceptés : CC0, CC_BY, CC_BY_NC, CC_BY_SA, CC_BY_NC_SA ; le filtre CC0/BY/BY-NC (Q9) reste au niveau de l'enregistrement | H.5 |
| **A-2** | **b** — publication d'un **SDK GBIF 0.3.0** (`taxonKey` `String` + `checklistKey`) ; tag et release par l'utilisateur. Le SDK API Plantaludum reste en `includeBuild` 0.8.0 sans release | G0, G |
| **A-3** | **a** — « Espèces seules pour l'instant » : filtre `rank = 'species'` en SQL | F |
| **A-4** | Réponse utilisateur : rattacher les occurrences sous l'espèce **à la fois à l'espèce et au taxon exact** (`taxon_id` + `species_taxon_id`, index `(species_taxon_id, id)`) ; requête inter-modules récursive écartée | A, D, E, H |

Entrée confirmée par l'utilisateur : dans un download `DWCA` sous taxonomie COL, **`taxonKey`** porte l'ID COL du taxon.

## Volumétrie de tâches estimée

| Chantier | Tâches |
|---|---|
| 0 préalables | 2 |
| 1 suppression vernaculaire | 3 |
| 2 migrations + ids + domaine | 11 |
| 3 observations | 7 |
| 4 ColDP + CLI | 9 |
| 5 recherche + perf | 3 |
| 6a SDK GBIF 0.3.0 | 4 |
| 6 GBIF `checklistKey` | 3 |
| 7 DWCA | 8 |
| 8 seeders / enrich | 4 |
| 9 SDK | 2 |
| 10 mobile | 6 |
| 11 docs, fumigation, flow-back | 4 |
| **Total** | **~66** |
