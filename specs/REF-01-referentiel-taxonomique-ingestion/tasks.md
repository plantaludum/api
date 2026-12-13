# Tasks: REF-01-referentiel-taxonomique-ingestion — Référentiel Catalogue of Life et ingestion

**Input**: `specs/REF-01-referentiel-taxonomique-ingestion/` — `spec.md` (**Approved**, Q1..Q10 + A-1..A-4, 2026-12-12/13), `plan.md` (**Approved**, 2026-12-13, chantiers 0..11 + G0), `checklists/requirements.md` (2026-12-13 : **B-1 bloquant**, constats **A-1..A-7**).

**Feature**: passage de l'identité taxon aux **IDs Catalogue of Life** (`String`), suppression de toute la logique vernaculaire GBIF, ingestion ColDP en streaming (`./ingest coldp`), download GBIF `DWCA` filtré Pl@ntNet + ingestion en streaming (`./ingest gbif`), tables `observation*` amincies et lectures **bornées**, purge/reseed des données de dev, OpenAPI + SDK **0.8.0** (aucune release), mobile en **adaptation mécanique** uniquement.

**Dépôts** : `api` (T448–T487, T492–T508, T515–T518), `gbif-api-kotlin-sdk` (T488–T491), `mobile` (T509–T514). Chemins relatifs à `api/` sauf mention explicite.

**Numérotation**: dernier ID réellement utilisé : **T447** (mobile 008). Cette tranche occupe **T448–T518**. Aucun ID réutilisé. Les cases restent **non cochées** : cette phase n'écrit ni code, ni test, ni branche, ni commit.

---

## Garde-fous (valables pour toutes les tâches)

1. **`inputs/` est en lecture seule pour l'agent** : jamais lu en entier, jamais commité, jamais copié. Seules des mesures en flux (`awk`/`wc`) et des compteurs de ligne sont autorisés. L'archive `inputs/2026-11-20-catalogue-of-life-xr-plantae` est la source de référence mais **aucune tâche de ce lot ne la charge**.
2. **L'ingestion complète est lancée par l'utilisateur seul** : ColDP entier, download GBIF Pl@ntNet entier, DWCA entier. L'agent ne télécharge ni n'ingère ces volumes ; il ne fait que `--dry-run`, `--limit` et les mini-archives générées des tests.
3. **Aucune release du SDK api** : 0.8.0 consommé par `includeBuild` / `mavenLocal` uniquement. `sdk/build.gradle.kts` reste à son littéral `0.5.0` (checklist **A-7**) ; seule la version du catalogue mobile passe à `0.8.0`. Aucun tag, aucun `scripts/release.sh`, aucune GitHub Release.
4. **Seul le SDK GBIF est publié**, et **par l'utilisateur** (T491, 🛑). L'agent s'arrête à `publishToMavenLocal` + `api/pom.xml`.
5. **Aucun merge, aucun push** : une branche locale `feat/REF-01-referentiel-taxonomique-ingestion` par dépôt (`api`, `mobile`, `gbif-api-kotlin-sdk` sur `feat/col-string-taxon-keys`), livrées locales jusqu'à la review `implement`. `main` reste intact.
6. **Fichiers non suivis préservés** : `api/.specify/presets/`, `api/.specify/workflows/.cache/`, `api/inputs/` — jamais indexés, jamais modifiés, jamais supprimés.
7. **Pas de retouche du code généré** du SDK : toujours passer par `scripts/fix_specs.py` + `scripts/generate.sh`.
8. **Builds et tests lourds via `openchamber-heavy`** (wrapper + `claim`), jamais un `mvn test` complet en avant-plan nu.
9. **Aucun secret** dans les specs, les logs, Linear ou claude-mem : `GBIF_USERNAME` / `GBIF_PASSWORD` par env ou `.env` (git-ignoré).

## Format: `[ID] [chantier-n] [dépôt] Description`

- **[P]** : parallélisable (fichiers différents, aucune dépendance bloquante).
- **🛑** : point de contrôle **utilisateur** — l'agent s'arrête et rend la main.
- **⚠** : tâche dont l'ordre est **critique** (casse le build ou la migration si mal placée).
- Chaque tâche porte **fichiers**, **critère d'acceptation** et **gate**.

## Marquage des points de contrôle et des ordres critiques

| Marque | Tâches | Nature du risque |
|---|---|---|
| 🛑 | **T454** | La migration `taxon-4` **efface** taxons, noms vernaculaires et (par `quiz-7`) les quiz créés à la main en dev. Annonce obligatoire à l'utilisateur **avant** `mvn -N liquibase:update` sur la base de dev. |
| 🛑 | **T491** | Publication du SDK GBIF 0.3.0 : tag `v0.3.0` signé, push, GitHub Release (déclenche `publish.yml`). **Jamais exécuté par l'agent.** |
| ⚠ | **T454** | **B-1** : sans `DROP CONSTRAINT fk_taxon_vernacular_name_taxon` avant les `ALTER COLUMN TYPE`, PostgreSQL 17 refuse les deux changements de type (dans les deux ordres). |
| ⚠ | **T456** | `taxon-6` déclare `plantaludum_unaccent` ; `taxon` est inclus **avant** `quiz` dans le master. Conséquence : le rollback de `quiz-4` échoue tant que `taxon-7` existe (rollback de `taxon-7` d'abord). |
| ⚠ | **T458** | `quiz-7` doit venir **après** `taxon-4`/`observation-5` dans l'ordre d'exécution du lot : le code compilé (T465) ne peut pas écrire des ids `String` sur des colonnes encore `BIGINT`. |
| ⚠ | **T468** | **A-1 (checklist)** : `observation-5` doit changer **aussi** `taxon_media_refresh.taxon_id` en `VARCHAR(32)`, sinon tout le refresh média casse à la première écriture. |
| ⚠ | **T471–T473** | Les lectures bornées doivent précéder l'ingestion massive : l'ingestion DWCA est interdite tant que `findByTaxonId(s)` n'est pas supprimé des ports (plan §D/§H). |
| ⚠ | **T453** | La suppression de `out.gbif` et la règle ArchUnit `taxon` sans `org.plantaludum.gbif` doivent être faites **avant** T462–T466, sinon le module ne compile plus proprement et la règle reste du code mort. |

## Corrections imposées par la checklist (intégrées aux tâches)

| Constat | Correction appliquée | Tâches |
|---|---|---|
| **B-1** (bloquant) | Dans `taxon-4` : `DROP CONSTRAINT fk_taxon_vernacular_name_taxon` **avant** les deux `ALTER COLUMN TYPE`, récréation à l'identique (`ON DELETE CASCADE`) après. `DROP TABLE taxon_ancestor` reste **avant** (il emporte `fk_taxon_ancestor_taxon`). Correction vérifiée exécutable sur PG 17. | **T454** |
| **A-1** (majeure) | `observation-5` ajoute `taxon_media_refresh.taxon_id` → `VARCHAR(32)` (PK) et son rollback ; sans quoi `MediaRefreshStatePort`/`MediaFillScheduler`/`./enrich media`/`/images` cassent silencieusement. | **T468** |
| **A-2** (majeure, build) | `server/src/test/kotlin/.../ApplicationYamlTest.kt` : retirer l'assertion `taxon.enrichment.vernacular` et asserter `observation.enrichment.detail.enabled = false`. | **T452** (réduction) + **T493** (bascule du défaut) |
| **A-3** (exhaustivité `Long`→`String`) | Sites nommés explicitement : `quiz/.../application/port/out/QuizSearchCriteria.kt:21` ; `taxon/.../adapter/out/persistence/TaxonPersistenceAdapter.kt:64/69` (`query(Long::class.javaObjectType)`) ; `taxon/.../application/port/out/TaxonMediaPort.kt:13` ; `taxon/.../application/port/out/ObservationIngestionPort.kt:19` ; `observation-api/.../ObservationApi.kt` (l. 25, 37–39, 49, 67, 78, 83, 95, 101, 106, 111) et `ObservationDtos.kt:24`. | **T462, T463, T465, T466** |
| **A-4** (normalisation du rang) | Forme stockée **canonique minuscule** (`species`, `genus`, …), rangs ColDP exotiques conservés verbatim (`unranked`, `lusus`, `section botany`). `POST /taxons` normalise (`trim` + `lowercase`) ; la recherche filtre `rank = 'species'`. KDoc du DTO. Un client qui envoie `"SPECIES"` obtient un taxon **visible**. | **T462, T479, T485, T486** |
| **A-5** (« contractuellement identique ») | FR-007 = **forme** inchangée (paths, paramètres, `PagedResult`, tri, exclusion), **résultats resserrés aux espèces** (`rank = 'species'`, A-3 du plan). À écrire dans le flow-back `specs/008-…/spec.md` et à figer dans le test de recherche. | **T486, T516** |
| **A-6** (compte de lignes) | `NameUsage.tsv` = **1 928 516 lignes de données** (en-tête exclu) ; les compteurs attendus du CLI et de la fumigation portent ce nombre, pas 1 928 517. | **T483, T517** |
| **A-7** (version du SDK api) | `sdk/build.gradle.kts:9` reste à **`0.5.0`** (convention de non-publication) ; c'est **`mobile/gradle/libs.versions.toml:20`** qui passe à `0.8.0`. Aucune recherche de `0.7.0` dans le build. | **T507, T509** |

## Couverture FR → tâches

| FR | Tâches |
|---|---|
| FR-001 (ColDP streaming, accepted/tous rangs, Plantae, vernaculaires toutes langues) | T476–T484 |
| FR-002 (identité `String`, colonnes GBIF supprimées, `taxon_ancestor` supprimée) | T454, T461–T464, T465, T466 |
| FR-003 (classification sans jointure, 6 colonnes + `parent_id`) | T454, T461, T479, T480 |
| FR-004 (suppression du vernaculaire GBIF, ArchUnit) | T450–T453 |
| FR-005 (predicate DWCA, `checklistKey`, volume avant demande, streaming, licences A-1 spec, espèce + taxon exact) | T468, T492, T495–T502 |
| FR-006 (colonnes slim, `species_taxon_id`, index `(species_taxon_id, id)`) | T468–T475 |
| FR-007 (recherche : forme inchangée, espèces seules, index, p95 ≤ 300 ms) | T457, T485–T487 |
| FR-008 (`taxonKey` String + `checklistKey`, SDK 0.3.0, read-through off par défaut) | T488–T494 |
| FR-009 (CLI `./ingest`, `--dry-run`, `--limit`, compteurs, idempotence) | T483, T501, T505 |
| FR-010 (OpenAPI + SDK 0.8.0 ensemble, `includeBuild`, aucune release) | T507, T508 |
| FR-011 (purge + reseed par nom canonique, 40/40) | T459, T503, T504, T506 |
| FR-012 (stratégie de test : unitaires, mini-archives, web, CLI, migrations, ArchUnit) | T460, T474, T484, T502, T509–T514, T518 |

---

## Phase 0 — Étape 0 (BLOQUANTE, avant toute branche)

- [x] T448 [chantier-0] [api/mobile/sdk] **État des lieux de départ** (BLOQUANTE) : enregistrer dans ce fichier (§ Implémentation, à créer) :
  - `git -C api log --oneline -1` (**attendu `2023d3e`**), `git -C mobile log --oneline -1` (**attendu `fd238e4`**), `git -C gbif-api-kotlin-sdk log --oneline -1` ;
  - `git -C api status --porcelain` (**attendu** : seuls `.specify/presets/`, `.specify/workflows/.cache/`, `inputs/`, `specs/REF-01-…/` non suivis) ; `git -C mobile status --porcelain` et `git -C gbif-api-kotlin-sdk status --porcelain` **vides** ;
  - baseline **verte** avant modification : `mvn -q -pl common,taxon,observation,quiz,feed -am test` puis `mvn -q -pl server test` (via `openchamber-heavy`) ; noter le nombre de tests par module ;
  - `mvn -q -N liquibase:update` **non lancé** ici sur la base de dev (destructif, T454) : seulement vérifier que `liquibase.properties` pointe sur la base de dev et que `docker`/Postgres 17 répond (`psql -c 'select version()'`).
  **Critère** : les trois HEAD sont consignés, les trois arbres sont conformes, les deux gates de baseline sont vertes. **Sinon arrêt immédiat**, remontée à l'utilisateur — aucune branche, aucune implémentation.
  *(plan §Chantier 0/§Gates ; constitution ; checklist §12)*

- [x] T449 [chantier-0] [api] **Préalables de tranche** : ajouter `inputs/` à `.git/info/exclude` (**pas** `.gitignore`, sauf demande) ; vérifier `sdk/build.gradle.kts` à `0.5.0` (**A-7**) et `mobile/gradle/libs.versions.toml:20` à `0.7.0` ; vérifier les arêtes Maven attendues (`observation/pom.xml:25` → `taxon-api` ; `taxon/pom.xml` → `observation-api` + SDK GBIF 0.2.0) ; créer **après** T448 les branches locales `feat/REF-01-referentiel-taxonomique-ingestion` dans `api` et `mobile` (depuis leurs `main`), et `feat/col-string-taxon-keys` dans `gbif-api-kotlin-sdk` (depuis son `main`) ; committer **par chemins explicites** `specs/REF-01-referentiel-taxonomique-ingestion/` (spec, plan, checklist, ce fichier) — jamais `.specify/`, jamais `inputs/`.
  **Critère** : trois branches locales créées, aucun push, `git status --porcelain` du `api` ne montre plus que `.specify/presets/`, `.specify/workflows/.cache/`, `inputs/`.
  **Gate** : `git branch --show-current` + `git log --oneline -1` par dépôt.
  *(plan §Chantier 0/§Constitution ; FR-010 ; garde-fou 5)*

**Checkpoint 0** : HEAD consignés, baselines vertes, branches locales créées, `inputs/` exclu localement. **Sans T448 vert, tout le reste est interdit.**

---

## Phase 1 — Chantier 1 : suppression du vernaculaire GBIF (FR-004)

**Goal** : réduire la surface avant la refonte ; le module `taxon` ne dépend plus d'aucun GBIF, `taxon-api` perd un port.

- [x] T450 [chantier-1] [api] **Suppression dans le module `taxon`** : supprimer les fichiers `taxon/src/main/kotlin/org/plantaludum/base/taxon/application/workflows/RefreshTaxonVernacularNameUseCase.kt`, `taxon/.../application/port/out/GbifVernacularNamePort.kt`, `taxon/.../application/port/out/TaxonEnrichmentStatePort.kt`, `taxon/.../application/port/out/VernacularNameTopUp.kt`, `taxon/.../adapter/out/gbif/GbifVernacularNameClientAdapter.kt`, `taxon/.../adapter/out/async/VernacularNameTopUpAdapter.kt`, `taxon/.../adapter/out/persistence/TaxonEnrichmentStateAdapter.kt`, `taxon/.../config/TaxonGbifConfig.kt`, `taxon/.../config/TaxonEnrichmentProperties.kt` et leurs tests ; retirer les branches `TaxonVernacularName*` de `TaxonPersistenceAdapter.handle`, l'enrichissement à l'enregistrement dans `RegisterTaxonUseCase.kt`, le top-up de lecture dans `GetTaxonUseCase.kt`, le câblage dans `config/TaxonModuleConfig.kt` / `TaxonModuleAdapterConfig.kt` / `TaxonApiConfig.kt` ; retirer de `taxon/pom.xml` le SDK GBIF et `ktor-client-mock`.
  **Conserver** : `domain/VernacularName.kt` (nom vernaculaire du référentiel), `TaxonEntity.vernacularNames`, `preferredFrench()`, les lectures FR de `GetTaxonUseCase`/`SearchTaxaUseCase`.
  **Critère** : `grep -rn "org.plantaludum.gbif" taxon/src/main` **vide** ; `./enrich vernacular` n'existe plus côté taxon.
  **Gate** : `mvn -pl taxon -am test`. *(plan §B ; FR-004 ; checklist §9 FR-004)*

- [x] T451 [chantier-1] [api] **Contrat `taxon-api`** : retirer de `taxon-api/src/main/kotlin/org/plantaludum/base/taxon/application/port/in/TaxonApi.kt` `refreshTaxonVernacularName`, `RefreshTaxonVernacularNameCommand`, `TaxonVernacularNameEnrichedEvent`, `TaxonVernacularNameRefreshedEvent` ; adapter `taxon/.../adapter/out/module/LocalTaxonApi.kt` et `taxon/.../adapter/in/web/api/v1/TaxonController.kt` en conséquence (aucune route vernaculaire n'existe : vérifier) ; retirer les imports `RefreshOutcome` devenus inutiles.
  **Critère** : `taxon-api` ne référence plus `RefreshOutcome`/`RefreshAttempt` ; `mvn -o -pl taxon-api,taxon -am test` vert ; aucune signature publique ne mentionne GBIF.
  **Gate** : `mvn -pl taxon -am test`. *(plan §B ; FR-004)*

- [x] T452 [chantier-1] [api] **CLI `./enrich` et configuration** : dans `server/.../enrich/EnrichCommand.kt`, supprimer `EnrichVernacularCommand` et l'enregistrement de la sous-commande (`status|media` restent) ; dans `server/.../enrich/EnrichmentTargets.kt`, supprimer `vernacularTargets()`, `vernacularLookupStates()` et le compteur `taxa_without_french_name` ; dans `server/src/main/resources/application.yml`, supprimer tout le bloc `taxon.enrichment.*` (l. ~64–72) ; **A-2 (checklist)** : dans `server/src/test/kotlin/org/plantaludum/base/server/ApplicationYamlTest.kt`, retirer le bloc `taxon.enrichment.vernacular` et asserter `observation.enrichment.detail.enabled` (**valeur attendue à ce stade : `true`**, la bascule est T493 — l'assertion est écrite ici une fois pour toutes, elle sera mise à `false` en T493).
  **Critère** : `grep -rn "enrichment.vernacular\|EnrichVernacular" server/src` **vide** ; `ApplicationYamlTest` passe.
  **Gate** : `mvn -pl server -am test -Dtest=ApplicationYamlTest,EnrichCliTest -Dsurefire.failIfNoSpecifiedTests=false`, puis `mvn -pl server -am test`.
  *(plan §B ; FR-004 ; checklist A-2)*

- [x] T453 [chantier-1] [api] ⚠ **ArchUnit et tests résiduels** : dans `taxon/src/test/kotlin/org/plantaludum/base/taxon/arch/DependencyRuleTests.kt`, retirer la règle `outgoing("out.gbif")` et **ajouter** la règle « aucune classe de `org.plantaludum.base.taxon..` ne dépend de `org.plantaludum.gbif..` » ; supprimer les tests dédiés (`RefreshTaxonVernacularNameUseCaseTest`, `GbifVernacularNameClientAdapterTest`, `VernacularNameTopUpAdapterTest`, `TaxonEnrichmentStateAdapterTest` et fixtures associées) ; vérifier `server/.../enrich/EnrichCliTest.kt` sans cas `vernacular`.
  **Critère** : ArchUnit vert avec la nouvelle règle ; plus aucune référence GBIF dans les tests `taxon`.
  **Gate** : `mvn -pl taxon -am test` ; `mvn -pl server -am test -Dtest=EnrichCliTest -Dsurefire.failIfNoSpecifiedTests=false`.
  ⚠ À faire **avant** T462–T466. *(plan §B ; FR-004 ; checklist §6)*

**Checkpoint 1** : `taxon` sans GBIF, `taxon-api` sans port vernaculaire, `./enrich` = `status|media`, YAML sans `taxon.enrichment`, ArchUnit renforcé.

---

## Phase 2 — Chantier 2 : migrations + identité `String` + domaine `taxon` (FR-002, FR-003)

**Goal** : un seul bloc compilable — schéma, domaine, contrats, persistance, `quiz`, `observation` — après la purge.

### Migrations

- [x] T454 [chantier-2] [api] ⚠🛑 **`taxon-4-col-referential`** (`taxon/src/main/resources/db/changelog/taxon/db.changelog-taxon.yaml`, nouveau changeSet en fin de fichier) — **ordre exact** :
  1. `TRUNCATE TABLE taxon, taxon_ancestor, taxon_vernacular_name;`
  2. `DROP TABLE taxon_ancestor;` (emporte `fk_taxon_ancestor_taxon`) ;
  3. **B-1** : `ALTER TABLE taxon_vernacular_name DROP CONSTRAINT fk_taxon_vernacular_name_taxon;`
  4. `ALTER TABLE taxon ALTER COLUMN id TYPE VARCHAR(32);`
  5. `ALTER TABLE taxon_vernacular_name ALTER COLUMN taxon_id TYPE VARCHAR(32);`
  6. **B-1** : `ALTER TABLE taxon_vernacular_name ADD CONSTRAINT fk_taxon_vernacular_name_taxon FOREIGN KEY (taxon_id) REFERENCES taxon(id) ON DELETE CASCADE;`
  7. `DROP COLUMN` sur `taxon` : `gbif_nub_key`, `gbif_parent_key`, `gbif_accepted_key`, `vernacular_lookup_at`, `vernacular_lookup_outcome` ;
  8. `ADD COLUMN` : `rank VARCHAR(64) NOT NULL` (défaut temporaire `'species'` puis drop du défaut, table vide), `status VARCHAR(30) NOT NULL`, `parent_id VARCHAR(32)` + FK auto-référencée `DEFERRABLE INITIALLY DEFERRED`, `kingdom/phylum/clazz/"order"/family/genus TEXT` ;
  9. rollback documenté : structure d'origine recréée (`BIGINT`, colonnes, `taxon_ancestor`), **données perdues** — commentaire de changeSet + `docs/liquibase-notes.md` (T515).
  **Critère** : `mvn -pl taxon -am test -Dtest=TaxonMigrationTest` vert (update → rollback → update) ; sur une base jetable, le changeSet passe au **premier** essai sans intervention manuelle (c'est le point B-1).
  **Gate** : `mvn -pl taxon -am test` ; `mvn -N liquibase:update` sur la base de dev **uniquement après l'annonce utilisateur de cette tâche** (🛑 : la purge efface les taxons et, via `quiz-7`, les quiz créés à la main en dev).
  *(plan §A ; FR-002/FR-003 ; **B-1** ; checklist §8)*

- [x] T455 [chantier-2] [api] **`taxon-5-multilingual-names`** (même fichier, changeSet suivant) : `ALTER TABLE taxon_vernacular_name DROP CONSTRAINT pk_…` puis `ADD PRIMARY KEY (taxon_id, language, name)` ; `CREATE UNIQUE INDEX … ON taxon_vernacular_name (taxon_id, language) WHERE preferred` ; `DROP INDEX idx_taxon_vernacular_name_language` ; rollback : PK et index d'origine (table vidée d'abord).
  **Critère** : deux noms de même langue coexistent ; un seul `preferred` par `(taxon, langue)` (l'index unique partiel le prouve).
  **Gate** : `mvn -pl taxon -am test -Dtest=TaxonMigrationTest`. *(plan §A ; FR-001 ; Q6=C)*

- [x] T456 [chantier-2] [api] ⚠ **`taxon-6-unaccent`** (même fichier) : `CREATE EXTENSION IF NOT EXISTS unaccent;` puis `CREATE OR REPLACE FUNCTION plantaludum_unaccent(...)` **corps identique** à `quiz-4` (`quiz/.../db.changelog-quiz.yaml` l. 149–169, `IMMUTABLE STRICT PARALLEL SAFE`) ; rollback no-op documenté. Étendre `server/src/test/kotlin/org/plantaludum/base/server/UnaccentFunctionDriftTest.kt` à **trois sources** (`quiz-4`, `user-profile-1`, `taxon-6`).
  **Critère** : les trois corps sont byte-identiques (test) ; `taxon` peut déclarer des colonnes générées même quand seul son changelog tourne (tests de module).
  **Gate** : `mvn -pl taxon -am test` puis `mvn -pl server -am test -Dtest=UnaccentFunctionDriftTest -Dsurefire.failIfNoSpecifiedTests=false`.
  ⚠ `taxon` est inclus **avant** `quiz` dans `db.changelog-master.yaml` ; le rollback de `quiz-4` échouera tant que `taxon-7` existe → rollback de `taxon-7` d'abord. *(plan §A/§F ; checklist §9 `plantaludum_unaccent`)*

- [x] T457 [chantier-2] [api] **`taxon-7-search`** (même fichier) : `CREATE EXTENSION IF NOT EXISTS pg_trgm;` ; `taxon.search_name TEXT GENERATED ALWAYS AS (plantaludum_unaccent(lower(scientific_name_canonical))) STORED` ; `taxon_vernacular_name.search_name` idem sur `name` ; `CREATE INDEX … USING gin (search_name gin_trgm_ops)` sur `taxon` et index partiel `WHERE language = 'fra'` sur le vernaculaire ; `CREATE INDEX idx_taxon_parent_id ON taxon(parent_id)` ; rollback : drop index puis colonnes (extension conservée).
  **Critère** : migration verte ; `EXPLAIN` d'un `LIKE '%pap%'` utilise l'index trigram (constaté en T487).
  **Gate** : `mvn -pl taxon -am test -Dtest=TaxonMigrationTest`. *(plan §A/§F ; FR-007)*

- [x] T458 [chantier-2] [api] ⚠ **`quiz-7-col-taxon-id`** (`quiz/src/main/resources/db/changelog/quiz/db.changelog-quiz.yaml`) : `TRUNCATE TABLE quiz, quiz_species, quiz_species_observation, quiz_game, quiz_game_error, quiz_progression, quiz_like;` (ou `TRUNCATE quiz CASCADE` + les deux tables **sans FK** `quiz_like`/`quiz_progression` explicitement — vérifié en checklist §9) ; `quiz_species.taxon_id`, `quiz_game_error.correct_taxon_id`, `quiz_game_error.answered_taxon_id` → `VARCHAR(32)` ; rollback : `BIGINT`, données perdues.
  **Critère** : les trois colonnes sont `character varying(32)` ; `QuizEditorialMigrationTest` update/rollback/update vert.
  **Gate** : `mvn -pl quiz -am test -Dtest=QuizEditorialMigrationTest -Dsurefire.failIfNoSpecifiedTests=false`.
  ⚠ À exécuter **après** T454 et T468 dans l'ordre du lot (le code T465 est écrit ensuite). *(plan §A ; FR-002/FR-011)*

- [x] T459 [chantier-2] [api] **`quiz-8-reset-quiz-seeders`** (`quiz/.../db.changelog-quiz.yaml`, dernier changeSet) : `DELETE FROM seeder_history WHERE id IN ('quiz:demo-quizzes','quiz:editorial-quizzes','quiz:demo-quiz-games');` avec `preConditions: onFail: MARK_RAN` (`tableExists`) pour la base neuve ; rollback no-op.
  **Critère** : sur base existante, les trois lignes disparaissent (les seeders rejoueront au prochain `./seed up`) ; sur base neuve, le changeSet est `MARK_RAN`.
  **Gate** : `mvn -pl quiz -am test -Dtest=QuizEditorialMigrationTest -Dsurefire.failIfNoSpecifiedTests=false`. *(plan §A/§I ; FR-011 ; checklist §9 `seeder_history`)*

- [x] T460 [chantier-2] [api] **Tests de migration** : créer `taxon/src/test/kotlin/org/plantaludum/base/taxon/adapter/out/persistence/TaxonMigrationTest.kt` (motif `ObservationMigrationTest.kt`) — update → rollback → update, types `VARCHAR(32)`, PK vernaculaire `(taxon_id, language, name)`, FK `fk_taxon_vernacular_name_taxon` présente après update, `taxon_ancestor` absente, colonnes GBIF absentes, colonnes générées présentes ; étendre `quiz/.../QuizEditorialMigrationTest.kt` aux colonnes `VARCHAR(32)`.
  **Critère** : les deux tests verts, y compris le rollback complet.
  **Gate** : `mvn -pl taxon,quiz -am test -Dtest='TaxonMigrationTest,QuizEditorialMigrationTest' -Dsurefire.failIfNoSpecifiedTests=false`. *(plan §A/§Tests ; FR-012 ; B-1)*

### Domaine et contrats

- [x] T461 [chantier-2] [api] **`TaxonId` et domaine `taxon`** : `taxon-api/.../TaxonId.kt` — `TaxonId : SimpleType<String>` (non vide, ≤ 32, `[0-9A-Z-]`), fabriques `TaxonId.of(String): Either<…>`, aucune conversion numérique ; `taxon/.../domain/Taxon.kt` — `rank: NonEmptyString` (**forme canonique minuscule**), `status: String`, `parentId: TaxonId?`, `classification: Classification` ; nouveau `domain/Classification.kt` (`kingdom, phylum, clazz, order, family, genus: String?`) ; supprimer `Lineage.kt`, `TaxonRank.kt`, `GbifReference.kt` (module `taxon`) ; `VernacularName.kt` — langue libre, `newTaxonData` ne réduit plus à un nom par langue, invariant « au plus un `preferred` par langue », `preferredFrench()` inchangé.
  **Critère** : `TaxonId` refuse `""`, `> 32`, `a_b` ; un taxon porte `rank`/`status`/`parentId`/`Classification` ; plus aucun `Lineage`/`TaxonRank`/`GbifReference` dans `taxon.domain`.
  **Gate** : `mvn -pl taxon-api,taxon -am test`. *(plan §C ; FR-002/FR-003 ; **A-4**)*

- [x] T462 [chantier-2] [api] **Contrat `taxon-api` en `String`** : `TaxonDtoIn(id: String, scientificName, classification: ClassificationDtoIn?, rank: String = "species", parentId: String?, vernacularName?)` — **retirer** `lineage: List<TaxonRefDtoIn>` et `gbifReference` ; `TaxonDtoOut.id: String`, **retirer** `gbifReference: GbifReferenceDtoOut` ; supprimer `TaxonRefDtoIn`, `GbifReferenceDtoIn`, `GbifReferenceDtoOut` ; `GetTaxonWithIdQuery(taxonId: TaxonId)`, `GetTaxaWithIdsQuery(taxonIds: List<TaxonId>)`, `TaxaRetrievedEvent(taxa: Map<TaxonId, TaxonDtoOut>)`, `TaxonRegisteredEvent(taxonId: TaxonId, …)` ; **nouveaux** : `TaxonApi.getTaxaByCanonicalNames(names: List<String>)` (seeders) et `TaxonApi.resolveObservationTaxa(ids: Collection<TaxonId>): Map<TaxonId, TaxonId?>` (les ids inconnus sont absents, la valeur est l'espèce ou `null` — implémentation en T482) ; `RegisterTaxonResponse.id: String` ; KDoc de `TaxonDtoIn.rank` : « stored canonical form is lowercase (`species`, `genus`, …); the value is normalized on write » (**A-4**).
  **Critère** : aucun `Long` de taxon dans `taxon-api` ; `gbifReference`/`TaxonRefDtoIn` absents ; la normalisation du rang est documentée.
  **Gate** : `mvn -pl taxon-api -am test` (compile seule à ce stade, `taxon` suit en T463–T464).
  *(plan §C ; FR-002 ; checklist A-3/A-4)*

- [x] T463 [chantier-2] [api] **Persistance `taxon`** : `TaxonEntity.kt` sans `ancestors` (et sans `TaxonAncestorRecord`) ; `TaxonRepository.kt` en `String` ; `TaxonPersistenceAdapter.kt` — `findById(TaxonId)`, `findByIds(List<TaxonId>)`, **`query(String::class.javaObjectType)` aux deux sites `COUNT` et page (l. 64/69, checklist A-3)**, `params["excluded"] = criteria.excludedIds.toList()` (liste de `String`), `TaxonSearchCriteria` en `Set<TaxonId>`/`Set<String>` ; chargement des noms **`fra` uniquement** pour les agrégats de lecture (requête dédiée) ; interdire tout `update` d'agrégat sur `taxon` (seul écrit : insert de `POST /taxons`).
  **Critère** : aucune `ClassCastException` possible (aucun `Long` dans les `query`) ; un taxon relu porte ses noms `fra`.
  **Gate** : `mvn -pl taxon -am test -Dtest=TaxonPersistenceAdapterArrowContractTest -Dsurefire.failIfNoSpecifiedTests=false`.
  *(plan §C ; FR-002/FR-003 ; checklist A-3)*

- [x] T464 [chantier-2] [api] **Workflows et web `taxon`** : `GetTaxonUseCase.kt`, `RegisterTaxonUseCase.kt` (plus d'enrichissement vernaculaire ; rang normalisé `trim().lowercase()` — **A-4** ; préchauffage observations conservé), `SearchTaxaUseCase.kt` (`excludeTaxonIds: List<String>`, `Set<TaxonId>` ; validation : valeur au mauvais format ⇒ `ValidationApplicationError`), `TaxonDtoMappers.kt` (`ClassificationDtoOut` inchangée), `taxon/.../adapter/in/web/V1TaxonPaths.kt` + `TaxonController.kt` — `@PathVariable id: String`, `excludeTaxonIds: List<String>?` ; `config/TaxonModuleConfig.kt`/`TaxonApiConfig.kt` ; `taxon/.../application/port/out/FindTaxonPort.kt` + `TaxonSearchCriteria.kt`.
  **Critère** : `POST /taxons` avec `rank = "SPECIES"` stocke `species` ; `GET /taxons/{id}` répond sur un id alphanumérique ; `GET /taxons/search?excludeTaxonIds=a,b` compile et répond.
  **Gate** : `mvn -pl taxon -am test`. *(plan §C ; FR-002 ; **A-4**)*

- [x] T465 [chantier-2] [api] **`quiz` en `String`** : `quiz-api/.../QuizDtos.kt` — `QuizSpeciesDtoIn/Out.taxonId: String`, `QuizDetailSpeciesDtoOut.taxonId: String`, `QuizTaxonDtoOut.id: String`, `UserQuizGameDtos.kt` — `correctTaxonId/answeredTaxonId: String` ; `quiz-api/.../QuizApi.kt:57` — filtre `taxonId: String?` ; `quiz/.../application/port/out/QuizSearchCriteria.kt:21` — **`taxonId: String?` (checklist A-3)** ; `domain/QuizSpecies.kt`, `domain/game/UserQuizGameError.kt`, `adapter/out/persistence/QuizEntity.kt`, `QuizPersistenceAdapter.kt` (filtre `taxon_id = :taxonId` en `String`), `UserQuizGameEntity.kt`/`UserQuizGamePersistenceAdapter.kt`, `application/mappers/*` (`QuizMappers`, `QuizDetailMappers`, `QuizPlayMappers`), `CreateQuizUseCase`/`SearchQuizzesUseCase`/`GetQuizDetailUseCase`/`RecordUserQuizGameUseCase`, `adapter/in/web/api/v1/*` (path params `String`), `feed` si un `Long` de taxon y apparaît (`grep -rn "taxonId" feed/src/main`).
  **Critère** : **invariant 007 conservé** (aucune validation d'existence des `taxonId` ajoutée) ; `QuizSearchCriteria` porte `String` ; aucun `Long` de taxon dans `quiz`/`quiz-api`.
  **Gate** : `mvn -pl quiz,feed -am test`. *(plan §C ; FR-002 ; checklist A-3)*

- [x] T466 [chantier-2] [api] **`observation` et `observation-api` en `String`** : `observation-api/.../ObservationApi.kt` — toutes les queries/events à ids : `IngestObservationsForTaxonCommand.taxonId`, `GetImagesForTaxonQuery.taxonId`, `GetPreviewImagesForTaxaQuery.taxonIds`, `GetObservationsForTaxaQuery` (`taxonIds`, `fetchableTaxonIds: Set<String>`, `pinned: Map<String, List<Long>>`), `GetCachedImagesForTaxaQuery.taxonIds`, `*RetrievedEvent` (`Map<String, …>`) ; `ObservationDtos.kt:24` (`taxonId: String`) ; `observation/.../domain/Observation.kt` (taxonId `TaxonId`), `ObservationEntity.kt`, `ObservationPersistenceAdapter.kt`, `ObservationRepository.kt`, `FindObservationPort`/`FindMediaPort`/`MediaRefreshStatePort`/`MediaFillPort` (ids `String`), `TaxonMediaRefreshEntity.kt`, `MediaFillScheduler.kt`, `GetObservationsForTaxaUseCase`/`GetImagesForTaxonUseCase`/`GetPreviewImagesForTaxaUseCase`/`GetCachedImagesForTaxaUseCase`/`IngestObservationsForTaxonUseCase`/`RefreshTaxonMediaUseCase`, `adapter/in/web/api/v1/ObservationController.kt` (`{taxonId}: String`, `IngestObservationsDtoOut.taxonId: String`) ; **et les out-ports du module `taxon`** : `taxon/.../application/port/out/TaxonMediaPort.kt:13` (`List<TaxonId>`, `Map<TaxonId, …>`) et `taxon/.../application/port/out/ObservationIngestionPort.kt:19` (`taxonId: TaxonId`), plus `ObservationMediaAdapter.kt`/`ObservationIngestionAdapter.kt`.
  **Critère** : aucun `Long` de taxon dans `observation`/`observation-api`/les ports sortants de `taxon` ; `grep -rn "taxonId: Long\|taxonIds: List<Long>" taxon observation observation-api` vide.
  **Gate** : `mvn -pl observation,taxon -am test`. *(plan §C ; FR-002 ; **checklist A-3**)*

- [x] T467 [chantier-2] [api] **Gate du bloc compilable** : compiler et tester l'ensemble (`common`, `taxon-api`, `taxon`, `observation-api`, `observation`, `quiz-api`, `quiz`, `feed-api`, `feed`, `server`) ; corriger les résidus de `Long` révélés par le compilateur (la liste T465/T466 est issue d'une recherche textuelle : **le compilateur fait foi**) ; renforcer `taxon/.../arch/DependencyRuleTests.kt`, `observation/.../arch/DependencyRuleTests.kt`, `quiz/.../arch/DependencyRuleTests.kt` si une nouvelle dépendance apparaît ; vérifier `taxon-api/.../arch/DependencyRuleTests.kt` (aucune arête nouvelle).
  **Critère** : `mvn -q -pl common,taxon-api,taxon,observation-api,observation,quiz-api,quiz,feed-api,feed -am test` vert ; ArchUnit vert ; `git diff --stat` ne montre aucune ligne `SecurityConfig`.
  **Gate** : `mvn test` (via `openchamber-heavy`) — c'est le point de sortie du chantier 2.
  *(plan §C/§Gates ; FR-002/FR-006 ; constitution)*

**Checkpoint 2** : schéma COL, domaine et contrats en `String`, `quiz`/`observation` alignés, build complet vert.

---

## Phase 3 — Chantier 3 : observations amincies et lectures bornées (FR-006, SC-007)

- [x] T468 [chantier-3] [api] ⚠ **`observation-5-col-taxon-id`** (`observation/src/main/resources/db/changelog/observation/db.changelog-observation.yaml`) : `TRUNCATE TABLE observation, observation_media, taxon_media_refresh;` ; `observation.taxon_id TYPE VARCHAR(32)` ; **A-1 (checklist)** : `taxon_media_refresh.taxon_id TYPE VARCHAR(32)` (PK — vérifier que la PK est recréée si PostgreSQL exige le drop/recreate de la contrainte de PK, ordre à valider sur PG 17) ; `ADD COLUMN observation.species_taxon_id VARCHAR(32)` **nullable, sans FK** ; `CREATE INDEX idx_observation_species_taxon_id_id ON observation (species_taxon_id, id)` ; `DROP INDEX idx_observation_taxon_id` puis `CREATE INDEX idx_observation_taxon_id_id ON observation (taxon_id, id)` ; rollback : types et index d'origine, `species_taxon_id` et son index supprimés, `taxon_media_refresh.taxon_id` en `BIGINT`.
  **Critère** : `\d taxon_media_refresh` montre `taxon_id character varying(32)` (preuve A-1) ; update/rollback/update vert.
  **Gate** : `mvn -pl observation -am test -Dtest=ObservationMigrationTest -Dsurefire.failIfNoSpecifiedTests=false`.
  *(plan §A ; FR-006 ; **checklist A-1**)*

- [x] T469 [chantier-3] [api] **`observation-6-slim`** (même fichier) : `observation` — drop `identified_by`, `date_identified`, `remarks`, `geodetic_datum`, `coordinate_uncertainty_in_meters`, `verification_status` (6) ; `observation_media` — drop `format`, `title`, `source`, `creator`, `license_attribution_required`, `license_source_url` (6) ; rollback : colonnes recréées **vides, nullables**.
  **Critère** : `observation` garde `recorded_by`, `decimal_latitude/longitude`, `dataset_key`, `event_date/time`, `country_code`, `locality`, `institution_code`, `source_url` ; `observation_media` garde `created_date`, `type`, `url`, `license_type`, `license_rights_holder`.
  **Gate** : `mvn -pl observation -am test -Dtest=ObservationMigrationTest -Dsurefire.failIfNoSpecifiedTests=false`.
  *(plan §A/§D ; FR-006 ; Q7)*

- [x] T470 [chantier-3] [api] **Domaine `observation` aminci** : `Observation.kt` (`speciesTaxonId: TaxonId?`, sans `Identification`/`VerificationStatus`/`remarks`, `Location` réduit à lat/long), `MediaItem.kt` (sans `format`, `title`, `creator`, `source`, `attributionRequired`, `sourceUrl`), `License.kt` (`allowsReuse()` inchangé ; `attributionText()` = `rightsHolder ?: "Unknown"`), **`LicenseType.parse`** déplacé dans le domaine avec priorité au suffixe parenthésé (`"Susan Brown (cc-by-sa)"` ⇒ `CC_BY_SA`) ; supprimer `Identification.kt`, `VerificationStatus.kt` ; `MediaReusePolicy`/`MediaType` conservés ; `ObservationSelection.kt` adapté.
  **Critère** : `LicenseType.parse` testé sur 7 variantes (dont parenthèse) ; `attributionText()` stable.
  **Gate** : `mvn -pl observation -am test`. *(plan §D ; FR-006 ; Q7/A-1 spec)*

- [x] T471 [chantier-3] [api] **Persistance `observation` amincie** : `ObservationEntity.kt`/`MediaRecord.kt` (colonnes slim + `species_taxon_id`), `ObservationPersistenceAdapter.kt` (mapping, `insert/update` sans les colonnes supprimées, fusion du refresh), `ObservationRepository.kt`, `MediaRefreshStateAdapter.kt`/`TaxonMediaRefreshEntity.kt` (id `String`), `MediaFillScheduler.kt` ; **crédit** : `license_rights_holder = rightsHolder ?: creator` à **chaque** écriture.
  **Critère** : une écriture avec `creator` seul produit `license_rights_holder = creator` ; le refresh ne perd pas `created_date`.
  **Gate** : `mvn -pl observation -am test`. *(plan §D ; FR-006)*

- [x] T472 [chantier-3] [api] **`speciesTaxonId` à toutes les écritures** (checklist §7, 5 sites nommés) : import DWCA (T499/T500), ingest admin (`IngestObservationsForTaxonUseCase`), préchauffage `POST /taxons` (`ObservationIngestionAdapter`), top-up `/images` (`GetImagesForTaxonUseCase`), refresh (`RefreshTaxonMediaUseCase`) — chacun appelle `TaxonApi.resolveObservationTaxa` (ou reçoit la valeur déjà résolue) **avant** écriture ; **règle de lecture** : une observation sert `t` si `species_taxon_id = t` **ou** `taxon_id = t` — appliquée dans `ObservationSelection.selectForDisplay` et dans le regroupement par taxon des workflows.
  **Critère** : un test par site (ou un test paramétré) prouve que `speciesTaxonId` est non nul pour une variété ; lecture par espèce **et** par taxon exact rendent la même observation.
  **Gate** : `mvn -pl observation,taxon -am test`. *(plan §D [A-4] ; FR-005/FR-006 ; checklist §7)*

- [x] T473 [chantier-3] [api] ⚠ **Lectures bornées** : `observation/.../application/port/out/FindObservationPort.kt` — **nouvelle** `findDisplayCandidates(taxonIds: List<String>, perTaxon: Int): Either<WorkflowError, Map<String, List<Observation>>>` (une requête, `unnest(:taxonIds)` **casté `varchar[]`** — checklist §9 —, deux chemins indexés bornés puis `UNION`), `countByTaxonId`, `findByGbifIds(fetched)` ; **supprimer** `findByTaxonId`/`findByTaxonIds` des ports (pour que le chargement complet ne puisse plus revenir) ; conserver `findByGbifId` unitaire ; adapter `GetObservationsForTaxaUseCase`, `GetCachedImagesForTaxaUseCase`, `GetPreviewImagesForTaxaUseCase`, `GetImagesForTaxonUseCase`, `RefreshTaxonMediaUseCase`, `ObservationPersistenceAdapter`, `FindMediaPort`.
  **Critère** : 500 observations pour un taxon ⇒ au plus `N` chargées (test de borne) ; `grep -rn "findByTaxonIds\|findByTaxonId(" observation/src/main` vide.
  **Gate** : `mvn -pl observation -am test`.
  ⚠ **Avant** toute ingestion massive (chantier 7). *(plan §D ; FR-006/SC-007 ; checklist §7)*

- [x] T474 [chantier-3] [api] **Tests `observation`** : étendre `observation/src/test/kotlin/.../ObservationMigrationTest.kt` (update/rollback/update, slim, `species_taxon_id`, `taxon_media_refresh` en `VARCHAR`) ; adapter : mapping slim, `LicenseType.parse`, heure locale, 5 licences média acceptées (`CC0`, `CC_BY`, `CC_BY_NC`, `CC_BY_SA`, `CC_BY_NC_SA`) + `ALL_RIGHTS_RESERVED`/inconnue écartées ; **B-1 de la checklist §7** : borne par taxon (500 ⇒ N), lecture par espèce **et** par taxon exact, refresh (count plafond + `findByGbifIds`).
  **Critère** : tous les cas nommés verts ; aucun test n'utilise `inputs/`.
  **Gate** : `mvn -pl observation -am test`. *(plan §Tests ; FR-006/FR-012)*

- [x] T475 [chantier-3] [api] **Contrat média** : retirer `MediaDtoOut.title` et `SpeciesImageDtoOut.creator` de `observation-api/.../ObservationDtos.kt` et de leurs mappers ; vérifier que `rightsHolder` et `attributionText` restent exposés ; mettre à jour `GetCachedImagesForTaxaUseCase`/`GetPreviewImagesForTaxaUseCase` et les tests web (`server/src/test/kotlin/org/plantaludum/base/web/integration/observation/`, `…/quiz/`, `…/feed/`).
  **Critère** : les deux champs ont disparu des DTO ; aucune assertion web ne les référence.
  **Gate** : `mvn -pl observation -am test` puis `mvn -pl server -am test`. *(plan §D ; FR-006 ; Q7)*

**Checkpoint 3** : schéma slim, `species_taxon_id` écrit partout, lectures bornées, aucun port « tout charger ».

---

## Phase 4 — Chantier 4 : ingestion ColDP et CLI `./ingest coldp` (FR-001, FR-009)

- [x] T476 [chantier-4] [api] **Port in `TaxonImportApi`** : `taxon-api/.../application/port/in/TaxonImportApi.kt` (NOUVEAU) — `importColdp(command: ImportColdpCommand): Either<ApplicationError, ColdpImportedEvent>` avec `ImportColdpCommand(path: Path, rootTaxonId: TaxonId = TaxonId("P"), limit: Int? = null, dryRun: Boolean = false): Command` et `ColdpImportedEvent(counters: ColdpImportCounters)` (lues, retenues, sautées par motif, taxons insérés/modifiés, vernaculaires, durée) ; KDoc : streaming, aucune lecture complète, aucune exception métier.
  **Critère** : le contrat ne dépend d'aucun type d'`observation` ; `taxon-api` compile seul.
  **Gate** : `mvn -pl taxon-api -am test`. *(plan §E ; FR-001/FR-009)*

- [x] T477 [chantier-4] [api] **Ports sortants et DTO d'import `taxon`** : `taxon/.../application/port/out/ColdpSourcePort.kt` — `readNameUsages(...)`/`readVernacularNames(...)` **en séquences/flux** (`Sequence<ColdpNameUsageRow>`), jamais de `List` complète ; `taxon/.../application/port/out/TaxonBulkLoadPort.kt` — staging, fusion (`mergeColdp`), compteurs, gestion des index (drop/recreate/`ANALYZE`) ; DTO internes `ColdpNameUsageRow` (id, parentID, status, scientificName, authorship, rank, kingdom..genus, extinct) et `ColdpVernacularNameRow` (taxonID, sourceID, name, language, preferred) ; aucun couplage Spring dans les ports.
  **Critère** : les ports ne manipulent que des types du module + `common` ; aucune signature ne prend une `List` de toutes les lignes.
  **Gate** : `mvn -pl taxon -am test` (compile). *(plan §E ; FR-001)*

- [x] T478 [chantier-4] [api] **`ColdpFileReader`** : `taxon/.../adapter/out/coldp/ColdpFileReader.kt` (NOUVEAU) implémentant `ColdpSourcePort` — TSV UTF-8 **sans quoting**, découpage sur `\t`, déséchappement `\t \n \r \\`, **colonnes résolues par l'en-tête `col:*`** (jamais par position), en-tête réordonné toléré, ligne courte/malformée ⇒ ligne **sautée et comptée** par motif, streaming `BufferedReader.useLines`.
  **Critère** : tests unitaires — échappements, en-tête réordonné, ligne courte, champ vide, UTF-8 accentué ; aucune ligne chargée en mémoire.
  **Gate** : `mvn -pl taxon -am test`. *(plan §E ; FR-001 ; checklist §7)*

- [x] T479 [chantier-4] [api] **Mapping ColDP et normalisation du rang** : `taxon/.../adapter/out/coldp/ColdpMappers.kt` (NOUVEAU) — `accepted` seulement (les `provisionally accepted` vont en staging `(id, parentID)`), `scientific_name_canonical = scientificName`, `full = "scientificName authorship"`, `status = 'accepted'` ; **rang** (checklist **A-4**) : forme stockée **canonique minuscule**, rangs exotiques conservés verbatim (`unranked`, `lusus`, `section botany`), KDoc de la règle ; langue vide ⇒ `und` ; nom blanc ou taxon non retenu ⇒ sauté ; doublons `(taxon, langue, nom)` dédoublonnés ; règle **`preferred`** déterministe (nom contenu dans le plus grand nombre de noms du groupe via `search_name`, puis `sourceID` numérique croissant, puis `name`).
  **Critère** : tests unitaires — accepted/synonym, rang `species`/`variety`/`unranked`, `und`, doublon, préférence (« coucou » ne doit **pas** gagner sur *Trifolium repens*) ; rang `"SPECIES"` en entrée ⇒ `species` stocké.
  **Gate** : `mvn -pl taxon -am test`. *(plan §E ; FR-001 ; **A-4**)*

- [x] T480 [chantier-4] [api] **`ImportColdpUseCase`** : `taxon/.../application/workflows/ImportColdpUseCase.kt` (NOUVEAU) — une transaction : `dryRun` (lit et compte, aucune écriture), `limit N` usages **retenus**, filtrage par descendance si `--root` ≠ racine de l'archive, staging `UNLOGGED`, `parent_id` = plus proche ancêtre **accepté** (CTE récursive, `NULL` racine et parent non chargé sous `--limit`), classification complétée par le nom du taxon si `rank ∈ {kingdom, phylum, class, order, family, genus}`, upsert `ON CONFLICT (id) DO UPDATE … WHERE … IS DISTINCT FROM`, vernaculaires remplacés (delete + insert) pour les taxons de l'import, taxons en base absents de l'archive **conservés et comptés**, progression toutes les 100 000 lignes, un import échoué ne laisse rien.
  **Critère** : tests d'intégration sur mini-ColDP généré (~200 usages, ~100 noms) : parents sautés, classification auto-remplie, `preferred`, relance sans doublon, `--limit`, `--dry-run`, taxons hors archive conservés.
  **Gate** : `mvn -pl taxon -am test`. *(plan §E ; FR-001)*

- [x] T481 [chantier-4] [api] **`TaxonBulkLoader`** : `taxon/.../adapter/out/persistence/TaxonBulkLoader.kt` (NOUVEAU) implémentant `TaxonBulkLoadPort` — `COPY` vers deux tables de staging `UNLOGGED`, fusion SQL, **index différés** au chargement initial : lire les définitions dans `pg_indexes`, les supprimer, charger, les recréer **à l'identique** (sans DDL recopiée), puis `ANALYZE` ; relance incrémentale : index laissés en place ; ajouter `org.postgresql:postgresql` en `compile` dans `taxon/pom.xml` si absent ; câblage dans `config/TaxonModuleConfig.kt`/`TaxonPersistenceConfig.kt` + `TaxonApiConfig.kt` (objet anonyme et `LocalTaxonApi`).
  **Critère** : les index sont recréés après un chargement sur table vide ; une relance ne les supprime pas ; mémoire constante (lots 5–10 k).
  **Gate** : `mvn -pl taxon -am test`. *(plan §E/§F ; FR-001/FR-007)*

- [x] T482 [chantier-4] [api] **`resolveObservationTaxa`** : implémenter `TaxonApi.resolveObservationTaxa` dans `taxon/.../application/workflows/ResolveObservationTaxaUseCase.kt` + `TaxonPersistenceAdapter.kt` (CTE récursive sur `parent_id` jusqu'à `rank = 'species'` ; le taxon lui-même s'il est une espèce ; `NULL` au-dessus de l'espèce ou sans ancêtre espèce ; ids inconnus **absents** de la map) ; par lots (≤ 5 000 ids) ; `LocalTaxonApi.kt` + config ; test avec variété, sous-espèce, genre, id inconnu, espèce `provisionally accepted` non ingérée (⇒ `null`).
  **Critère** : 1 894 infraspécifiques sans espèce et 47 via « provisionally accepted » renvoient `null` (cas de test) ; aucune requête SQL croisée inter-modules.
  **Gate** : `mvn -pl taxon -am test`. *(plan §E/[A-4] ; FR-005/FR-006)*

- [x] T483 [chantier-4] [api] **CLI `./ingest coldp`** : `server/src/main/kotlin/org/plantaludum/base/server/ingest/IngestCommand.kt` (NOUVEAU, picocli, motif `EnrichCommand.kt`) — sous-commandes `coldp`, `gbif status|request|from-zip`, `status` ; `coldp --path <dir> [--root P] [--limit N] [--dry-run]` ; compteurs par étape (**A-6** : `NameUsage.tsv` = **1 928 516** lignes de données, en-tête exclu ; 709 792 retenues) ; progression toutes les 100 000 lignes ; `exit ≠ 0` en échec ; wrapper `api/ingest` (NOUVEAU, calqué sur `enrich`, `-Xmx1g`) ; branche `ingest` dans `server/.../PlantaludumApplication.kt`.
  **Critère** : `./ingest coldp --path inputs/2026-11-20-catalogue-of-life-xr-plantae --dry-run` affiche les compteurs attendus (dont `1 928 516` lues) sans aucune écriture ; `./ingest --help` liste les sous-commandes.
  **Gate** : `mvn -pl server -am test -Dtest=IngestCliTest -Dsurefire.failIfNoSpecifiedTests=false` (test créé en T484).
  *(plan §E ; FR-009 ; **A-6**)*

- [x] T484 [chantier-4] [api] **Tests d'ingestion ColDP** : unitaires (T478/T479) ; intégration `taxon` sur **mini-archive générée** (~200 usages, ~100 noms) — parents sautés, classification, `preferred`, résolution d'espèce, relance sans doublon, `--limit`, `--dry-run`, index recréés ; `server/src/test/kotlin/org/plantaludum/base/server/ingest/IngestCliTest.kt` (NOUVEAU) — codes de sortie, compteurs, `--dry-run`/`--limit` ; **aucun test n'utilise `inputs/`**.
  **Critère** : suite complète verte ; la mini-archive est écrite dans un répertoire temporaire du test.
  **Gate** : `mvn -pl taxon,server -am test`. *(plan §Tests ; FR-001/FR-012 ; checklist §7)*

**Checkpoint 4** : `./ingest coldp` opérationnel (`--dry-run`, `--limit`), mini-ColDP vert, `resolveObservationTaxa` livré.

---

## Phase 5 — Chantier 5 : recherche et performance (FR-007)

- [x] T485 [chantier-5] [api] **Requête de recherche** : réécrire `TaxonPersistenceAdapter.SEARCH_WHERE` en **union de deux chemins indexés** (le `OR EXISTS` actuel empêche les index) :
  ```sql
  WITH hits AS (
    SELECT id FROM taxon WHERE search_name LIKE :pattern ESCAPE '\'
    UNION
    SELECT taxon_id FROM taxon_vernacular_name WHERE language = 'fra' AND search_name LIKE :pattern ESCAPE '\'
  )
  SELECT t.id FROM hits JOIN taxon t USING (id)
  WHERE t.rank = 'species'
    AND t.id NOT IN (:excluded)
  ORDER BY lower(t.scientific_name_canonical), t.id LIMIT :size OFFSET :offset;
  ```
  `:pattern = '%' || plantaludum_unaccent(lower(:term)) || '%'`, jokers échappés comme aujourd'hui ; **`rank = 'species'`** (A-3 du plan, forme de rang de T479) ; `COUNT(*)` sur le même `WHERE` ; exclusion avant pagination ; renseigner `TaxonSearchCriteria` en `String` (T463) ; KDoc : « contract shape unchanged; results restricted to species » (**A-5**).
  **Critère** : le SQL s'exécute tel quel sur PG 17 **avec cast `varchar[]`** pour `unnest`/`IN` (si utilisé) ; aucun `DISTINCT` ; tri stable.
  **Gate** : `mvn -pl taxon -am test -Dtest=TaxonPersistenceAdapterArrowContractTest -Dsurefire.failIfNoSpecifiedTests=false`.
  *(plan §F ; FR-007 ; A-3 plan ; **A-4/A-5**)*

- [x] T486 [chantier-5] [api] **Tests de recherche** : adapter — nom scientifique, vernaculaire **`fra`** seulement (autre langue ignorée), accents et casse (« PAQUERETTE »), substring/préfixe, échappement `%` `_` `\`, **rang : un genre/famille/unranked homonyme n'apparaît pas** (**A-5**), exclusion avant pagination (`totalElements` post-exclusion), ordre `lower(canonical)` puis `id`, `OFFSET` ; workflow — terme blanc/< 2, page vide, jointure média par id, port média en erreur ⇒ `media` vide ; web — `TaxonSearchTest` (`server/src/test/kotlin/.../web/integration/taxon/`) : ids `String` de bout en bout, `excludeTaxonIds` alphanumérique, 400 sur format invalide, 401 anonyme, `previewMedia` (non-régression boucle 1 de 008), GBIF jamais appelé ; non-régression `GET /taxons/{id}` et `POST /taxons`.
  **Critère** : tous les cas verts ; la recherche ne rend **que** des `species` ; le contrat (paths, paramètres, enveloppe) est inchangé.
  **Gate** : `mvn -pl taxon,server -am test`. *(plan §F/§Tests ; FR-007 ; **A-5**)*

- [x] T487 [chantier-5] [api] **Gate de performance** : base **jetable** remplie par `generate_series` (710 k taxons, 590 k noms, 2,6 M observations) ; `EXPLAIN ANALYZE` pour `pa`, `pap`, `coquelicot`, un terme sans résultat ; cible **p95 ≤ 300 ms** ; vérifier l'usage des index trigram et, pour les termes de **2 caractères**, le scan séquentiel sur colonne pré-calculée. **Si la cible est manquée pour les 2 caractères : arrêt et remontée à l'utilisateur** — ne pas changer le contrat `q ≥ 2` sans décision.
  **Critère** : chiffres consignés dans ce fichier (§ Implémentation) et dans `docs/ingestion.md` (T515) ; base jetable supprimée après mesure.
  **Gate** : manuelle (hors CI), documentée. *(plan §F ; SC-002/SC-007)*

**Checkpoint 5** : recherche espèces-seules indexée, p95 mesurée, non-régression 008 prouvée.

---

## Phase 6a — Chantier 6a : SDK GBIF 0.3.0 (dépôt `gbif-api-kotlin-sdk`)

⚠ **Ordre** : T488–T490 peuvent démarrer dès la phase 0, mais **T491 (publication) est un point de contrôle utilisateur** ; le chantier 6 (T492–T494) ne peut pas compiler contre le SDK publié avant T491, et la CI de l'API reste rouge en attendant (assumé, plan §G0/§Risques).

- [x] T488 [chantier-6a] [gbif-sdk] **`taxonKey` en `String`** : dans `gbif-api-kotlin-sdk/scripts/fix_specs.py`, surcharger le paramètre `taxonKey` en **tableau de `string`** ; régénérer depuis le snapshot `specs/` avec `scripts/generate.sh` (jamais de retouche manuelle du code généré) ; vérifier que `checklistKey` existe toujours côté appelant et que `classifications[checklistKey].acceptedUsage.key` reste `String`.
  **Critère** : `SearchingOccurrencesApi.searchOccurrence` expose `taxonKey: List<String>?` et `checklistKey: String?` ; aucun `Int` de taxonKey dans le code généré ; le diff du dépôt est limité à `specs/` + sources générées + `scripts/fix_specs.py`.
  **Gate** : `./gradlew build` (dépôt SDK). *(plan §G0 ; FR-008 ; A-2 spec)*

- [x] T489 [chantier-6a] [gbif-sdk] **Tests et README** : test de la requête sortante (mock) avec `taxonKey=3W7ZK` **et** `checklistKey=<COL>` — vérifier l'URL/les query params produits ; README : section `0.3.0` (rupture `taxonKey: Int → String`, exemple COL, `checklistKey` obligatoire pour interroger les IDs COL).
  **Critère** : le test échoue si `taxonKey` redevient numérique ou si `checklistKey` est omis ; README à jour.
  **Gate** : `./gradlew test`. *(plan §G0 ; FR-008)*

- [x] T490 [chantier-6a] [api] **Version 0.3.0 et bascule de la consommation** : `gbif-api-kotlin-sdk/build.gradle.kts:9` — défaut `0.3.0` ; `./gradlew publishToMavenLocal` ; `api/pom.xml` — dépendance SDK GBIF `0.3.0` (à la place de `0.2.0`) ; vérifier `~/.m2/repository/org/plantaludum/gbif/…/0.3.0`.
  **Critère** : `api` compile contre `0.3.0` (`mvn -o -pl observation -am test` compile les adapters GBIF) — les appels ne sont adaptés qu'en T492.
  **Gate** : `./gradlew publishToMavenLocal` + `mvn -pl observation -am test` (compile).
  ⚠ **Aucun tag, aucun push, aucun `scripts/release.sh`** de la part de l'agent. *(plan §G0 ; FR-008)*

- [ ] T491 [chantier-6a] [gbif-sdk] 🛑 **PUBLICATION SDK GBIF 0.3.0 — POINT DE CONTRÔLE UTILISATEUR** : **l'utilisateur** signe le tag `v0.3.0`, le pousse et crée la GitHub Release qui déclenche `publish.yml` (GitHub Packages). L'agent **ne tague, ne pousse et ne publie pas** ; il rend la main ici avec l'état de T488–T490. Tant que la release n'existe pas, la CI de l'API reste rouge et la consommation se fait par `mavenLocal` (assumé).
  **Critère** : confirmation utilisateur que la release 0.3.0 est publiée ; la suite peut alors quitter `mavenLocal` pour GitHub Packages.
  **Gate** : aucune commande agent. *(plan §G0.5 ; FR-008 ; garde-fou 4)*

---

## Phase 6 — Chantier 6 : appels GBIF restants (`checklistKey`, read-through) (FR-008)

- [x] T492 [chantier-6] [api] **`GbifOccurrenceClientAdapter`** : SDK **0.3.0**, `searchOccurrence(taxonKey = listOf(taxonId.value), checklistKey = properties.checklistKey, …)` ; `observation/.../config/ObservationEnrichmentProperties.kt` (ou propriétés média) — nouveau `observation.gbif.checklist-key` (défaut COL `7ddf754f-d193-4cc9-b351-99906754a03b`), paramétrable ; **taxon exact** = `classifications[checklistKey].acceptedUsage.key`, à défaut l'id demandé ; **espèce** résolue via `TaxonApi.resolveObservationTaxa` **avant** écriture ; ne pas utiliser les `taxonKey` de premier niveau (anciens entiers) ; mêmes filtres qu'aujourd'hui (`mediaType=StillImage`, licences, `occurrenceStatus=PRESENT`).
  **Critère** : une requête sortante porte `taxonKey=3W7ZK&checklistKey=<COL>` ; l'occurrence écrite a `taxon_id` exact et `species_taxon_id` résolu.
  **Gate** : `mvn -pl observation -am test`. *(plan §G ; FR-008/FR-005 [A-4])*

- [x] T493 [chantier-6] [api] **Read-through désactivé par défaut (Q10=B)** : `ObservationEnrichmentProperties.DetailProperties.enabled = false` (classe, l. ~36) **et** `server/src/main/resources/application.yml` l. ~49 `enabled: false` ; `ApplicationYamlTest` passe son assertion à `false` (créée en T452) ; KDoc/commentaire : « serving from the cache only; re-enable to restore the on-demand fill » ; budget 4 s, pacing, breaker, anti-retry **inchangés** ; les autres appels restent actifs et adaptés `checklistKey` : `/images` (top-up), ingest admin, préchauffage `POST /taxons`, `./enrich media`.
  **Critère** : un détail de quiz avec la config par défaut ne fait **aucun** appel GBIF ; `enabled=true` restaure le remplissage.
  **Gate** : `mvn -pl observation,server -am test -Dtest=ApplicationYamlTest -Dsurefire.failIfNoSpecifiedTests=false`. *(plan §G ; FR-008 ; Q10=B ; checklist A-2)*

- [x] T494 [chantier-6] [api] **Tests GBIF** : `ktor-client-mock` — requête sortante (taxonKey alphanumérique + checklistKey), absence de `checklistKey` ⇒ erreur explicite ; web — détail par défaut ⇒ **compteur GBIF à 0** ; `/images` et ingest admin ⇒ appels avec `checklistKey` ; préchauffage `POST /taxons` ⇒ `checklistKey`.
  **Critère** : tous les cas verts ; aucune assertion ne dépend d'un appel réseau réel.
  **Gate** : `mvn -pl observation,server -am test`. *(plan §G/§Tests ; FR-008)*

**Checkpoint 6** : SDK 0.3.0 consommé, `checklistKey` partout, read-through coupé par défaut.

---

## Phase 7 — Chantier 7 : download et ingestion DWCA (FR-005)

- [x] T495 [chantier-7] [api] **Contrat d'import `observation`** : `observation/.../application/port/in/ObservationImportApi.kt` (NOUVEAU, exposé par le module) + commandes dans `observation/.../application/port/in/ObservationImportDtos.kt` : `RequestGbifDownloadCommand(force, wait, out)`, `CheckGbifDownloadCommand(key)`, `ImportDwcaCommand(zipPath, limit?, dryRun)`, `ImportStatusQuery` ; événements avec compteurs ; `observation/.../application/port/out/GbifDownloadPort.kt` (NOUVEAU) — `count(filters)`, `request(filters)`, `status(key)`, `download(key, out)` ; `observation/.../application/port/out/DwcaSourcePort.kt` (NOUVEAU) — flux `occurrence.txt`/`multimedia.txt` par en-tête ; aucune signature ne prend un fichier entier en mémoire.
  **Critère** : contrats indépendants de ktor/zip ; câblage `ObservationApiConfig`/`LocalObservationApi` prévu.
  **Gate** : `mvn -pl observation -am test` (compile). *(plan §H ; FR-005/FR-009)*

- [x] T496 [chantier-7] [api] **`GbifDownloadAdapter`** : `observation/.../adapter/out/gbif/GbifDownloadAdapter.kt` (NOUVEAU) — JSON du **prédicat** écrit explicitement (`and` : `DATASET_KEY = 7a3679ef-5582-4aaa-81f0-8c2545cafc81`, `TAXON_KEY = P` avec `checklistKey`, `MEDIA_TYPE = StillImage`, `OCCURRENCE_STATUS = PRESENT`, `LICENSE in (CC0_1_0, CC_BY_4_0, CC_BY_NC_4_0)`), `format = DWCA`, `checklistKey` à la racine, `sendNotification = false` ; auth **Basic** (`GBIF_USERNAME`/`GBIF_PASSWORD` par config/env, jamais en dur) ; `status` → `SUCCEEDED`/`FAILED`/`CANCELLED` ; `download` en **flux** vers `<out>/….part` puis renommage ; dataset/racine/licences **paramétrables** ; câblage `adapter/out/config/GbifClientConfig.kt`.
  **Critère** : le JSON du prédicat est testé en comparaison exacte ; une erreur d'auth ⇒ `WorkflowError` explicite (exit ≠ 0 côté CLI).
  **Gate** : `mvn -pl observation -am test`. *(plan §H/§G ; FR-005)*

- [x] T497 [chantier-7] [api] **Check de volume avant demande** : `observation.ingest.gbif.max-records` (défaut **3 000 000** ; Pl@ntNet = 2 592 699 aujourd'hui) dans les propriétés + `application.yml` ; avant `request`, `GET /v1/occurrence/search?…&limit=0` avec **les mêmes filtres** (le `count` de `search` est le compteur fiable — `occurrence/count` refuse `mediaType`) ; refus explicite au-delà du seuil sauf `--force` ; `status` réaffiche `size`/`totalRecords`.
  **Critère** : au-delà du seuil sans `--force`, aucune demande n'est envoyée (mock) et le message nomme le seuil ; `--force` passe.
  **Gate** : `mvn -pl observation -am test`. *(plan §H ; FR-005 ; Q8=A)*

- [x] T498 [chantier-7] [api] **`DwcaFileReader`** : `observation/.../adapter/out/dwca/DwcaFileReader.kt` (NOUVEAU) — `ZipFile` sans extraction, `occurrence.txt` puis `multimedia.txt` lus en flux, colonnes **par en-tête**, `COPY` vers deux tables de staging `UNLOGGED`, ligne malformée sautée et comptée ; gestion `meta.xml`/`rights.txt`/`citations.txt` ignorés (documenté).
  **Critère** : un zip généré de ~100 lignes se lit sans extraction ; mémoire constante.
  **Gate** : `mvn -pl observation -am test`. *(plan §H.1 ; FR-005)*

- [x] T499 [chantier-7] [api] **Mapping DWCA et garde-fous** : mapper `DwcaMappers.kt` — **taxon exact** = `taxonKey` (ID COL), à défaut `acceptedTaxonKey` s'il est dans le référentiel ; **espèce** via `resolveObservationTaxa` ; **garde anti-ancienne backbone** (1 000 premières clés toutes numériques ou inconnues à > 80 % ⇒ abandon avec message) ; **média retenu** si `StillImage`, URL http(s), licence du média (sinon de l'enregistrement) ∈ {`CC0`, `CC_BY`, `CC_BY_NC`, `CC_BY_SA`, `CC_BY_NC_SA`} selon `License.allowsReuse()`, licence inconnue exclue (**A-1 spec**) ; occurrence sans média retenu ou sans `eventDate` exploitable ⇒ sautée et comptée (jamais `LocalDate.now()`) ; heure locale, `locality` (`locality` → `verbatimLocality` → `stateProvince`), `sourceUrl` (`references` → `occurrenceID`, http) — règles **factorisées** avec `GbifOccurrenceClientAdapter`.
  **Critère** : tests unitaires — 5 licences acceptées, `ALL_RIGHTS_RESERVED`/inconnue écartées, garde backbone déclenchée, `eventDate` absente sautée, priorité localité/sourceUrl.
  **Gate** : `mvn -pl observation -am test`. *(plan §H.2/H.5/H.7 ; FR-005 ; **A-1 spec (SA/NC-SA)**)*

- [x] T500 [chantier-7] [api] **Fusion par lots** : `DwcaImportUseCase.kt` (NOUVEAU) — upsert sur `gbif_id` (`taxon_id` + `species_taxon_id` compris ; les ids d'observation, donc les épingles, sont **conservés**), remplacement des médias des observations touchées, ordre du fichier préservé, lots de **50 000** avec **commit par lot** (reprise idempotente), staging supprimé en fin, compteurs (lues, retenues, sautées par motif, insérées, modifiées, durée), `--limit N` occurrences **retenues**, `--dry-run`.
  **Critère** : relance sur le même zip ⇒ 0 doublon, ids stables (épingles intactes) ; `--dry-run` n'écrit rien.
  **Gate** : `mvn -pl observation -am test`. *(plan §H.8 ; FR-005/FR-009 ; SC-005)*

- [x] T501 [chantier-7] [api] **CLI `./ingest gbif`** : compléter `server/.../ingest/IngestCommand.kt` — `gbif status [--key K] [--download --out <dir>]`, `gbif request [--force] [--wait] [--out <dir>]` (affiche la clé, `--wait` interroge toutes les 60 s jusqu'à `SUCCEEDED`, télécharge en flux), `gbif from-zip <zip> [--limit N] [--dry-run]`, `status` (compteurs en base via les APIs des modules, **sans SQL croisé**) ; `exit ≠ 0` sur échec/cancel ; doc d'usage dans `--help`.
  **Critère** : `./ingest gbif status` affiche le count live et l'estimation ; `./ingest gbif from-zip <zip V0> --limit 1000` ingère 1 000 occurrences.
  **Gate** : `mvn -pl server -am test -Dtest=IngestCliTest -Dsurefire.failIfNoSpecifiedTests=false`. *(plan §H/§E.5 ; FR-005/FR-009)*

- [x] T502 [chantier-7] [api] **Tests DWCA** : unitaires `LicenseType.parse`, mapping, heure/localité, garde backbone, JSON du prédicat, seuil + `--force`, polling (ktor mock) ; intégration `observation` sur **mini-DWCA zip généré** (~100 occurrences + médias) — import, relance (ids stables), médias écartés, borne par taxon, lecture par espèce **et** par taxon exact, 5 licences média, refresh ; web — détail `READY` après import ; `IngestCliTest` étendu.
  **Critère** : tous les cas verts ; aucun test n'utilise `inputs/` ni le zip réel de l'utilisateur.
  **Gate** : `mvn -pl observation,server -am test`. *(plan §Tests ; FR-005/FR-012)*

**Checkpoint 7** : `./ingest gbif request|status|from-zip` opérationnel, mini-DWCA vert, reprise idempotente. **V0 (utilisateur) requis avant de clore** : petit download `DWCA` réel (une espèce, un pays) pour confirmer les en-têtes et `acceptedTaxonKey`.

---

## Phase 8 — Chantier 8 : seeders, purge, `./enrich` (FR-011)

- [x] T503 [chantier-8] [api] **Seeders par nom canonique** : `quiz/.../adapter/out/persistence/seeders/DemoQuizzesSeeder.kt` (32 noms) et `EditorialQuizzesSeeder.kt` (8 noms, 3 quiz, type PROD) — **plus de `registerTaxon`**, plus de clés GBIF ni `GbifReferenceDtoIn`/`TaxonRefDtoIn` ; résolution via `TaxonApi.getTaxaByCanonicalNames` (**accepté, rang `species`**) ; un nom absent ou ambigu ⇒ échec explicite « lancer d'abord `./ingest coldp` » ; les noms FR manuscrits du seeder éditorial disparaissent (ceux du référentiel les remplacent ; *Hepatica nobilis* n'en a aucun : nom latin affiché).
  **Critère** : les 40 noms sont résolus de façon unique (40/40) contre un mini-référentiel de fixture ; aucun id GBIF dans les seeders.
  **Gate** : `mvn -pl quiz -am test`. *(plan §I ; FR-011 ; Q4=A)*

- [x] T504 [chantier-8] [api] **Tests de seeders** : fixtures d'un mini-référentiel (taxons + noms FR) ; cas 40/40, nom absent (message), nom ambigu (message), *Hepatica nobilis* sans nom FR ; `DemoQuizGamesSeeder` **inchangé** hors types (ids de quiz stables) — vérifier qu'il ne porte aucun id de taxon ; `SeedCliTest` adapté si nécessaire.
  **Critère** : tests verts ; les ids de quiz de démo sont identiques à ceux d'avant (stabilité `seeder_history`).
  **Gate** : `mvn -pl quiz,server -am test`. *(plan §I/§Tests ; FR-011)*

- [x] T505 [chantier-8] [api] **`./enrich` adapté** : `EnrichCommand.kt` — `--taxon` en `String` ; `EnrichmentTargets` — cibles et compteurs adaptés (`taxa_without_observation`, `unlicensed_media`, `observations_without_detail` ; plus de vernaculaire) ; `PacedGbifOccurrenceClient` inchangé ; `EnrichCliTest` adapté ; la cible A reste restreinte aux taxons **enregistrés** (les ids 1..4 ne sont plus des règnes mais des ids COL arbitraires : vérifier la requête).
  **Critère** : `./enrich status` sur base pleine affiche des compteurs cohérents (SC-006) ; `--taxon 3W7ZK` fonctionne.
  **Gate** : `mvn -pl server -am test -Dtest=EnrichCliTest -Dsurefire.failIfNoSpecifiedTests=false`. *(plan §I/§B ; FR-004/FR-009)*

- [x] T506 [chantier-8] [api] **Ordre opérateur et purge** : consigner dans `docs/seeders.md` (et `docs/liquibase-notes.md` pour la partie migration) l'ordre : `mvn -N liquibase:update` → `./ingest coldp …` → `./seed up` (+ `--type prod`) → `./ingest gbif …` ; vérifier que la purge est **entièrement** faite par les migrations (aucune commande manuelle) ; noter la perte assumée des quiz créés à la main (🛑 T454) et des noms FR manuscrits.
  **Critère** : la doc décrit l'ordre exact ; aucune tâche manuelle de purge ne subsiste.
  **Gate** : lecture du diff. *(plan §I ; FR-011 ; Q4=A)*

**Checkpoint 8** : seeders sans GBIF, 40/40 résolus, `./enrich` adapté, ordre opérateur documenté.

---

## Phase 9 — Chantier 9 : OpenAPI + SDK 0.8.0 (FR-010)

- [x] T507 [chantier-9] [api] **Régénération OpenAPI + SDK** : lancer l'API locale sur la base migrée, puis `sdk/scripts/generate.sh` (fetch `/v3/api-docs` → `sdk/specs/api-docs.json` → sources) ; **snapshot et code commités ensemble** ; contrôler : ids `String` partout (`TaxonDtoOut.id`, `QuizSpeciesDtoIn/Out.taxonId`, `QuizDetailSpeciesDtoOut.taxonId`, `QuizTaxonDtoOut.id`, `RegisterTaxonResponse.id`, `UserQuizGameErrorDtoIn/Out.*TaxonId`, `IngestObservationsDtoOut.taxonId`, `excludeTaxonIds` items **string**, path params, filtre `taxonId` de la recherche de quiz) ; `GbifReference*`, `TaxonRefDtoIn`, `MediaDtoOut.title`, `SpeciesImageDtoOut.creator` **absents** ; aucun `int64` de taxon résiduel (`grep` ciblé) ; **A-7** : `sdk/build.gradle.kts` **reste `0.5.0`**, section `sdk/README.md` « Version 0.8.0 — breaking (REF-01) » (ids `String`, champs retirés, `includeBuild`, **aucune release**) ; remettre l'URL du spec à `http://localhost:8080` si le générateur l'a changée.
  **Critère** : `git diff` limité à `sdk/` ; le spec ne porte plus aucun `Long` de taxon.
  **Gate** : `cd sdk && ./gradlew build`. *(plan §J ; FR-010 ; **A-7**)*

- [x] T508 [chantier-9] [api] **Consommation du SDK**: vérifier `includeBuild` dans `mobile/settings.gradle.kts` (inchangé) et que le mobile compile contre `0.8.0` (T509) ; preuve de version : `./gradlew :shared:dependencyInsight --configuration … --dependency plantaludum-apiSdk` ⇒ `0.8.0 -> project :sdk` ; documenter la dérogation (pas de release) ; **aucun tag, aucune release**.
  **Critère** : la résolution pointe sur le projet local en 0.8.0 ; aucune publication.
  **Gate** : commande Gradle ci-dessus (mobile). *(plan §J ; FR-010 ; garde-fou 3)*

**Checkpoint 9** : OpenAPI et SDK 0.8.0 cohérents, aucune release.

---

## Phase 10 — Chantier 10 : adaptation mobile mécanique (`mobile`, FR-002/FR-006 côté client)

**Goal** : aucun nouvel écran, aucune nouvelle logique. `mobile/gradle/libs.versions.toml` est le seul point de version. Le compilateur fait foi sur la liste des fichiers.

- [x] T509 [chantier-10] [mobile] **Version du SDK** : `mobile/gradle/libs.versions.toml:20` — `plantaludum-apiSdk = "0.8.0"` (`includeBuild` inchangé) ; vérifier `plantaludum-gbifSdk` **non concerné** par ce lot (reste `0.1.2`).
  **Critère** : la résolution pointe sur 0.8.0 ; aucun autre changement de version.
  **Gate** : `./gradlew :shared:compileKotlinMetadata` (ou build partiel). *(plan §K ; FR-010 ; **A-7**)*

- [x] T510 [chantier-10] [mobile] **Room v5** : `shared/src/commonMain/kotlin/org/plantaludum/mobileapp/core/database/quiz/TaxonEntity.kt`, `QuizTaxonCrossRef.kt`, `QuizDao.kt` — `taxonId` **TEXT** ; `core/database/PlantaludumDatabase.kt` — `version = 5` + déclaration `MIGRATION_4_5` ; `core/database/DatabaseMigrations.kt` — `MIGRATION_4_5` : recrée `taxon` et `quiz_taxon_cross_ref`, vide le cache `quiz`, met `favorite_quiz.speciesJson` à `NULL` ; générer `shared/schemas/<db>/5.json` (KSP).
  **Critère** : migration testée (voir T514) ; `5.json` présent ; aucun `INTEGER` de taxonId.
  **Gate** : `./gradlew :shared:kspCommonMainKotlinMetadata` puis `:shared:testAndroidHostTest`.
  *(plan §K ; FR-002 ; checklist §9 mobile)*

- [x] T511 [chantier-10] [mobile] **Explore et favoris en `String`** : `features/explore/domain/Quiz.kt`, `domain/TaxonMetadata.kt`, `data/mappers/QuizMapper.kt`, `data/local/QuizLocalDataSource.kt`, `RoomQuizLocalDataSource.kt`, `QuizCacheMapper.kt`, `data/repository/TaxonMetadataResolver.kt`, `presentation/feed/components/SpeciesCard.kt` (previews) → `Long` ⇒ `String` ; `features/favorites/data/local/FavoriteSnapshotMapper.kt` — `taxonId: String`.
  **Critère** : aucun `Long` de taxon dans ces fichiers ; le cache et les favoris se désérialisent.
  **Gate** : `./gradlew :shared:testAndroidHostTest`. *(plan §K ; FR-002)*

- [x] T512 [chantier-10] [mobile] **Création, sélection et navigation** : `features/quiz-create/{domain/QuizCreateRepository, data/DefaultQuizCreateRepository, presentation/CreateQuizState, CreateQuizScreen, CreateQuizViewModel}.kt` ; `features/species-select/{domain/SpeciesSearchRepository, data/DefaultSpeciesSearchRepository, di/SpeciesSelectModule, presentation/SpeciesSelectViewModel, SpeciesSelectState, SpeciesSelectScreen}.kt` ; `app/shell/{TopLevelDestination, AppShell}.kt` — `List<String>` dans la route et le retour `savedStateHandle`.
  **Critère** : création de quiz et sélection d'espèces compilent avec des ids `String` ; la navigation transport les ids sans cast numérique.
  **Gate** : `./gradlew :shared:testAndroidHostTest`. *(plan §K ; FR-002)*

- [x] T513 [chantier-10] [mobile] **Détail de quiz** : `features/quiz-detail/domain/QuizDetail.kt`, `QuizDetailMappers.kt` — `taxonId: String` ; **retirer le champ `creator`** (jamais affiché) ; `rightsHolder` inchangé (le crédit affiché reste `attributionText`).
  **Critère** : le détail compile en `String` ; plus aucune référence à `creator` dans le module détail.
  **Gate** : `./gradlew :shared:testAndroidHostTest`. *(plan §K ; FR-006)*

- [x] T514 [chantier-10] [mobile] **Tests mobiles et gates** : mettre à jour `commonTest` — `explore/*`, `favorites/FavoriteFakes`, `quiz-create/*`, `species-select/SpeciesSelectViewModelTest`, `quiz-detail/QuizDetailFixtures`, `search/SearchRepositoryNoCacheTest` (littéraux `String`) ; **ajouter un test de `MIGRATION_4_5`** ; vérifier `androidHostTest`.
  **Critère** : tests host verts ; `assembleDebug` vert ; tests iOS verts **hors** l'échec préexistant `gbifOccurrenceTest` (toléré et noté) ; aucun écran modifié au-delà du typage.
  **Gate** : `./gradlew :shared:testAndroidHostTest` ; `./gradlew :androidApp:assembleDebug` ; `./gradlew :shared:iosSimulatorArm64Test`.
  *(plan §K/§Gates ; FR-012)*

**Checkpoint 10** : mobile compile en `String`, Room v5 migré, tests host/Android/iOS au niveau attendu.

---

## Phase 11 — Chantier 11 : documentation, fumigation, flow-back

- [x] T515 [chantier-11] [api] **Documentation** : créer `docs/ingestion.md` — CLI (`coldp`, `gbif status|request|from-zip`, `status`), ordre opérateur, identifiants GBIF (`checklistKey` COL, base backbone périmée), disque (~15 Go), `--force`/seuil, **attributions** Catalogue of Life (**CC BY**, DOI `10.48580/dgzzc`) et GBIF (DOI du download), reprise après échec, `species_taxon_id` périmé après réimport ColDP ⇒ rejouer l'import DWCA ; mettre à jour `docs/enrichment.md` (plus de top-up vernaculaire, read-through off par défaut), `docs/seeders.md` (T506), `docs/liquibase-notes.md` (purge assumée, rollback de `taxon-7` avant `quiz-4`, **B-1**), `docs/modulith.md` (nouveaux ports `TaxonImportApi`/`ObservationImportApi`, arêtes), `docs/roles-and-permissions.md` (ids `String`, `POST /taxons` sans `gbifReference`), `api/.env.example` (sans valeur).
  **Critère** : chaque affirmation de doc est vérifiable au code ; aucun secret.
  **Gate** : lecture du diff. *(plan §L ; FR-004/FR-009/FR-010)*

- [x] T516 [chantier-11] [api/mobile] **Flow-back des specs amont** : `specs/008-creer-quiz-selection-especes/spec.md` — **A-5** : « contractuellement identique » = forme inchangée, **résultats resserrés aux espèces** (`rank = 'species'`) ; `specs/EXP-01-…` et `specs/EXP-04-…` — ids `String`, vernaculaire issu de l'ingestion, read-through désactivé par défaut ; `specs/REF-01-…/spec.md` §F — corriger les 6 incohérences relevées (dont `vernacular_lookup_outcome`, `checklistKey`, compte 1 928 516) ; note croisée mobile ↔ api (SDK 0.8.0) ; `sdk/README.md` (déjà T507).
  **Critère** : les flow-backs sont écrits et datés ; aucune renumérotation de FR.
  **Gate** : lecture du diff. *(plan §L ; checklist §5 ; **A-5**)*

- [ ] T517 [chantier-11] [api] **Fumigation** (agent : `--dry-run`/`--limit` **seulement**) : (1) `./ingest coldp --path inputs/2026-11-20-catalogue-of-life-xr-plantae --dry-run` ⇒ compteurs ≈ **1 928 516** lues (en-tête exclu, **A-6**), 709 792 retenues, 27 969 noms FR, 0 écriture ; (2) `--limit 5000` **deux fois** sur une base **jetable** ⇒ compteurs, 0 doublon ; (3) `./ingest gbif from-zip <zip V0> --limit 1000` ⇒ 1 000 occurrences ; consigner chiffres et durée, puis supprimer la base jetable.
  **Critère** : chiffres conformes ; aucune exécution complète, aucun téléchargement par l'agent ; `inputs/` jamais lu en entier.
  **Gate** : manuelle, tracée ici (§ Implémentation) et dans `docs/ingestion.md`.
  *(plan §Fumigation ; FR-009 ; **A-6** ; garde-fou 2)*

- [x] T518 [chantier-11] [api] **Gates finales et clôture** : (1) `mvn test` **complet** côté `api` (via `openchamber-heavy`) ; (2) migrations **update → rollback → update** vertes (`TaxonMigrationTest`, `ObservationMigrationTest`, `QuizEditorialMigrationTest`, `UnaccentFunctionDriftTest`) puis `mvn -N liquibase:update` sur la base de dev **après annonce 🛑 T454** ; (3) gate de performance T487 consignée ; (4) mobile : T514 ; (5) SDK GBIF : T488–T490 (`./gradlew test`, `publishToMavenLocal`) ; (6) `git diff --stat` : **aucune** ligne `SecurityConfig`, **aucun** tag/release, `inputs/` et `.specify/` intacts, aucun fichier hors périmètre ; (7) consigner dans ce fichier (§ Implémentation : commits, SHAs, chiffres réels, écarts) ; **merge/push seulement après review utilisateur**.
  **Critère** : toutes les gates vertes ou écarts explicitement consignés (iOS `gbifOccurrenceTest` préexistant toléré, SDK GBIF publié uniquement si T491 fait).
  **Gate** : `mvn test` + gates ci-dessus.
  *(plan §Gates ; constitution ; garde-fous 3/5)*

**Checkpoint final** : référentiel COL ingéré (`./ingest coldp`), occurrences Pl@ntNet ingérées (`./ingest gbif`), recherche espèces-seules p95 ≤ 300 ms, mobile aligné, doc et flow-backs écrits, `main` intact jusqu'au merge décidé.

---

## Dependencies & exécution

- **T448 → T449** : bloquants, séquentiels.
- **Chantier 1** : T450 → T451 → T452 → T453 (T453 ⚠ dernier, avant T462).
- **Chantier 2** : T454 → T455 → T456 → T457 → T458 → T459 → T460, puis T461 → T462 → T463 → T464 (taxon) et T465 (`quiz`), T466 (`observation`), **T467 en dernier** (build complet).
- **Chantier 3** : T468 → T469 → T470 → T471 → T472 → T473 → T474 → T475. T473 ⚠ **avant** toute ingestion massive.
- **Chantier 4** : T476 → T477 → T478 → T479 → T480 → T481 → T482 → T483 → T484. T482 requis par T472 (écritures `speciesTaxonId`).
- **Chantier 5** : T485 → T486 → T487 (dépend de T457 et de T480, base peuplée).
- **Chantier 6a** : T488 → T489 → T490 → **T491 🛑 (utilisateur)**. Peut démarrer dès la phase 0.
- **Chantier 6** : T492 → T493 → T494 (compile contre le SDK 0.3.0 de `mavenLocal` avant T491).
- **Chantier 7** : T495 → T496 → T497 → T498 → T499 → T500 → T501 → T502 ; dépend de T473 (lectures bornées) et T492.
- **Chantier 8** : T503 → T504 ; T505 ; T506 (doc). Dépend de T480 (référentiel).
- **Chantier 9** : T507 → T508, après T462/T466/T475.
- **Chantier 10** : T509 → T510 → T511 → T513 → T512 → T514, après T507.
- **Chantier 11** : T515, T516, T517, T518 en dernier.

## Stratégie d'implémentation

- **Migrations d'abord, une par une, avec leur test** : le changeSet destructif n'est appliqué qu'après la gate `…MigrationTest` verte et l'annonce utilisateur (🛑 T454).
- **B-1 n'est pas une option** : si `taxon-4` passe sans le `DROP CONSTRAINT`, PostgreSQL 17 refuse les deux `ALTER COLUMN` et tout le chantier 2 est bloqué. Le SQL de T454 est la référence.
- **A-1 (checklist) est le second point à écrire** : sans `taxon_media_refresh.taxon_id` en `VARCHAR`, le refresh média échoue silencieusement à la première écriture ; seuls les tests qui exercent le chemin complet le voient.
- **Un bloc compilable par chantier** : T467 est la porte de sortie du chantier 2 ; ne pas commencer les observations (chantier 3) avec des `Long` résiduels.
- **Ports « tout charger » supprimés** : T473 rend le retour en arrière impossible par construction ; l'ingestion massive (chantier 7) en dépend.
- **Le compilateur fait foi** sur la liste `Long` → `String` (mobiles comprises) : la liste T465/T466/T511–T513 est un point de départ, pas un contrat.
- **Petits commits verts** : un commit par chantier au minimum, `git add` par chemins explicites, `.specify/` et `inputs/` jamais indexés, `inputs/` exclu localement (T449).
- **Ordre opérateur final** : `liquibase:update` → `./ingest coldp` → `./seed up` (+ `--type prod`) → `./ingest gbif` — les deux ingestions complètes sont **de l'utilisateur**.

## Notes

- **Aucune release du SDK api**, **aucun merge/push**, **aucun tag** de l'agent : la seule publication prévue (SDK GBIF 0.3.0) est le point de contrôle 🛑 T491.
- **V0** (utilisateur, plan §Chantier 0) : petit download `DWCA` réel pour confirmer les en-têtes et `acceptedTaxonKey` ; non bloquant pour le design, **bloquant pour clore le chantier 7**.
- **SC-001..SC-004 et SC-006** se mesurent sur base pleine, après les imports de l'utilisateur ; **SC-005** (idempotence) et **SC-007** (bornes) sont couverts par les tests d'intégration.
- **Termes de 2 caractères** : si la cible p95 est manquée, **arrêt et remontée** (T487) — ne pas changer le contrat `q ≥ 2` sans décision.
- Cette phase n'écrit **que** ce `tasks.md` : aucun code, aucune branche, aucun commit, rien dans Linear, aucune release.

---

## Implémentation (branche `feat/REF-01-referentiel-taxonomique-ingestion`, à remplir en phase `implement`)

Section remplie au fil de l'exécution : HEAD de départ (T448), commits + SHAs par chantier, chiffres réels des gates (tests par module, migrations, p95, compteurs de fumigation), écarts par rapport aux tâches et décisions prises en cours de route. Les trois branches locales restent **non mergées et non poussées** jusqu'à la review utilisateur.

### T448 — état des lieux (2026-12-13)

| Dépôt | HEAD de départ | Arbre |
|---|---|---|
| `api` | `2023d3e` (`main`) | non suivis : `.specify/presets/`, `.specify/workflows/.cache/`, `inputs/`, `specs/REF-01-…/` |
| `mobile` | `fd238e4` (`main`) | propre |
| `gbif-api-kotlin-sdk` | `395fccc` (`main`, 0.2.0) | non suivi préexistant `.openidea/` (outillage IDE de l'utilisateur, préservé, jamais indexé) |

Baselines :

| Gate | Résultat |
|---|---|
| `mvn -q test` (api, complet) | exit 0 ; 575 tests, 0 échec (common 34, user 75, user-api 5, taxon 75, taxon-api 2, observation 101, observation-api 2, quiz 161, quiz-api 2, feed 10, feed-api 2, server 106) |
| `./gradlew jvmTest` (SDK GBIF) | exit 0 ; 6 tests, 0 échec |
| `./gradlew :shared:testAndroidHostTest` (mobile) | exit 0 ; 245 tests, 0 échec (le dernier rapport iOS présent sur disque montre 251 tests dont l'échec préexistant de `SharedCommonTest`) |

`mvn -N liquibase:update` n'est **pas** lancé sur la base de dev (🛑 T454, action utilisateur).

### Écarts

- **Outillage** : `openchamber-heavy` n'est pas installé sur la machine ; les builds lourds sont lancés en tâche de fond du shell de l'agent, un à la fois.
- **SDK GBIF** : projet KMP, la tâche de test est `jvmTest` (pas `test`).
- **T449 / branche SDK GBIF** : la consigne d'implémentation impose `feat/REF-01-referentiel-taxonomique-ingestion` dans **les trois** dépôts ; elle remplace le nom `feat/col-string-taxon-keys` prévu par le plan §G0.
- **T450–T453** : le test `server` `ApplicationYamlTest` asserte en plus l'absence de tout bloc `taxon:` ; `BaseWebTest` et `SeederTestSupport` perdent la propriété `taxon.enrichment.vernacular.top-up-enabled=false` et `server/src/test/resources/application.yml` le bloc `taxon.gbif` (devenus sans objet). L'ArchUnit `taxon` perd aussi `outgoing("out.async")` (le seul adapter async était le top-up). `EnrichCliTest` remplace les deux cas `vernacular` par « `vernacular` n'est plus une sous-commande » (exit USAGE).
- **Ordre chantier 2 / chantier 3** : `observation-5-col-taxon-id` (**T468**, A-1 compris) est écrit **dans le bloc du chantier 2** : T466 passe `observation.taxon_id` et `taxon_media_refresh.taxon_id` en `String` dans le code, ce qui exige la colonne `VARCHAR` au même commit. `observation-6-slim` (T469) reste au chantier 3.
- **Chantier 6a pendant le chantier 2** : T488–T490 (SDK GBIF 0.3.0, `mavenLocal`, `api/pom.xml`) sont faits au milieu du chantier 2 : l'adapter GBIF ne compile avec des `taxonKey` `String` qu'avec le SDK 0.3.0. `checklistKey` reste T492. 🛑 T491 n'est pas exécuté.
- **SDK GBIF (T488)** : la régénération depuis `specs/` reproduisait `mediaType: List<MediaType>` alors que les sources 0.2.0 portaient `List<String>` (retouche manuelle du commit `ab4d4cf`). La surcharge est désormais dans `scripts/fix_specs.py` (`STRING_ENUM_PARAMS`), de sorte que la régénération ne change que `taxonKey`/`acceptedTaxonKey` (`acceptedTaxonKey` passe aussi en `String` : même sémantique « clé du checklist »). Test `OccurrenceSearchRequestTest` (ktor `MockEngine`, ajouté en `commonTest`).
- **T462 (contrat)** : `TaxonDtoIn(id, scientificName, rank = "species", parentId?, classification: ClassificationDtoIn?, vernacularName?)` ; nouvelle constante `SPECIES_RANK`. `TaxonApi` gagne `getTaxaByCanonicalNames` et `resolveObservationTaxa` (queries/événements dédiés), **implémentés dès T462** (et non en T482) car l'interface doit être réalisée pour compiler ; `resolveSpecies` = CTE récursive bornée (profondeur 64).
- **T463 (persistance)** : `TaxonEntity` ne porte plus les noms vernaculaires ; ils sont lus (`fra` seulement) et écrits par requêtes dédiées. `TaxonDtoIn.toEntity` ne sert plus qu'à l'insert de `POST /taxons`, aucun `update` d'agrégat n'existe.
- **T464** : `POST /taxons` refuse un `parentId` non enregistré (400) pour ne pas heurter la FK `fk_taxon_parent` ; `GET /taxons/{id}` répond 404 pour un id au mauvais format (même réponse qu'un id inconnu) ; `getTaxaWithIds` ignore un id malformé (invariant 007 : un quiz peut référencer un id inconnu).
- **T457** : index supplémentaire `idx_taxon_rank_canonical (rank, lower(scientific_name_canonical), id)` pour servir le filtre `rank = 'species'` + tri de la recherche (T485) sans tri global.
- **T458/T459** : `quiz-7` et `quiz-8` portent le label Liquibase `ref01-purge`. Sans filtre de label (`liquibase:update`, tests applicatifs) ils s'appliquent normalement ; `QuizEditorialMigrationTest` (quiz-6) applique `!ref01-purge` pour ne pas purger ses propres données (un `update(count)` Liquibase n'appliquait rien sur ce conteneur partagé). Un second cas teste `quiz-7` (purge + types + rollback).
- **Chantier 3 (T469–T475)** :
  - `License` ne garde que `type` + `rightsHolder` ; `attributionText()` = `rightsHolder ?: "Unknown"`, suivi de ` — LICENCE` sauf licence inconnue (affichage inchangé). Le crédit est posé à l'écriture par l'adapter GBIF (`rightsHolder ?: creator`) ; l'import DWCA fera de même (T499).
  - `LicenseType.parse` (domaine) remplace `licenseTypeFromUrl` de l'adapter, avec priorité au suffixe parenthésé ; `LicenseTypeTest` couvre URLs, libellés, parenthèses, texte inconnu.
  - `speciesTaxonId` : nouveau port `TaxonResolutionPort` (adapter `out.module/TaxonResolutionAdapter` → `TaxonApi.resolveObservationTaxa`) et fonction `attachSpecies` appelée par **les deux** use cases d'écriture existants : `IngestObservationsForTaxonUseCase` (sert l'ingest admin, le top-up `/images` et le préchauffage de `POST /taxons`) et `RefreshTaxonMediaUseCase` (ajouts **et** réécritures). L'import DWCA l'appellera aussi (T500). Une résolution en échec fait échouer l'écriture (rien d'écrit sans espèce résolue quand le référentiel est joignable). Règle de lecture : `Observation.belongsTo(t)` = taxon exact **ou** espèce, utilisée par `selectForDisplay`.
  - Lectures bornées : `FindObservationPort.findDisplayCandidates(taxonIds, perTaxon, reuse)` (SQL `unnest(ARRAY[...]::varchar[])` + `CROSS JOIN LATERAL` + `UNION` des deux chemins indexés), `countByTaxonId`, `findByGbifIds` ; `findByTaxonId(s)` supprimés du port et du repository. `FindMediaPort` (images, previews) passe par la même requête bornée. Le refresh lit les observations en cache **par GBIF id des occurrences renvoyées** et compte le reste ; `mediaNotRefreshed` = cache − observations revues.
  - Tests : borne (500 observations insérées en SQL ⇒ 3 candidats / 5 images), lecture par espèce **et** par taxon exact, 5 licences CC affichables / ARR écartée, `speciesTaxonId` posé à l'ingest et au refresh (nouveaux et réécrits), résolution en échec ⇒ rien d'écrit, plafond calculé par comptage.
- **Chantier 4 (T476–T484)** :
  - `ImportColdpCommand.rootTaxonId` est **nullable, sans défaut `P`** : `null` garde toute l'archive (extrait déjà filtré Plantae), une valeur filtre par descendance en SQL et échoue si l'archive ne contient pas cette racine. Avec `P` par défaut, une chaîne de parents interrompue dans l'archive aurait écarté des taxons acceptés sans raison.
  - Ports : `ColdpSourcePort` en callback ligne à ligne (`(ColdpLine) -> Boolean`, `false` arrête la lecture, ce qui sert `--limit`) ; `TaxonBulkLoadPort.load { session -> … }` = une transaction sur une seule connexion, tables temporaires `ON COMMIT DROP` remplies par `COPY` (texte, tampons de 64 Kio), fusion SQL, rollback si le bloc rend un Left ou lève. Les doublons d'id sont dédoublonnés et comptés en SQL (`DISTINCT ON`) plutôt qu'en mémoire.
  - Le FK `fk_taxon_parent` différé laisse des triggers en attente qui interdisent `CREATE INDEX` dans la même transaction : la fusion fait `SET CONSTRAINTS ALL IMMEDIATE` avant de recréer les index supprimés au chargement initial.
  - `resolveObservationTaxa` (T482) était déjà livré au chantier 2.
  - La progression (toutes les 100 000 lignes) est **journalisée** (INFO) ; le CLI démarre en profil `cli-quiet` comme `./enrich`, donc elle n'est visible qu'avec `-v`. Les compteurs finaux sont toujours imprimés.
  - `--dry-run` ne détecte pas les doublons d'id ni les noms de taxons non importés (détection faite en SQL au chargement) ; il compte les lignes lues et retenues.
  - `IngestCliTest` porte `@DirtiesContext(BEFORE_CLASS)` : dans la suite complète, `ModuleApiRegistry` (statique, partagé par tous les contextes Spring de la JVM) résolvait `TaxonImportApi` vers le contexte d'une autre classe de test, donc une autre base ; l'import réussissait ailleurs (constat A12 déjà relevé par `DemoQuizGamesSeederTest`).
  - Tests : `ColdpFileReaderTest` (6 cas), `ColdpImportIntegrationTest` (10 cas, mini-archive générée de 162 lignes et 12 noms, paquet `taxon.integration` hors couches hexagonales car il assemble un workflow et deux adapters), `IngestCliTest` (4 cas).
- **Chantier 5 (T485–T487)** :
  - SQL final, différent du plan §F sur trois points, tous dictés par la gate de performance : (1) le filtre `rank = 'species'` est posé **dans chaque branche** de l'union (le plan le posait après une jointure qui relisait les 406 k espèces) ; (2) total et page sortent d'**une seule requête** (`count(*) OVER ()`) ; un second `COUNT` n'est fait que pour une page au-delà de la fin ; (3) le motif LIKE est calculé par une petite requête (`'%' || plantaludum_unaccent(lower(:term)) || '%'`) puis **inscrit comme littéral SQL** (guillemets doublés) : avec un paramètre lié, la requête préparée passe en plan générique, qui lit tout l'index trigram pour un terme de 2 caractères (3,6 s mesurées pour `pa`) au lieu d'un scan séquentiel (≈ 50 ms). Test : guillemet dans le terme pris littéralement.
  - **Gate de performance (T487)**, base jetable `postgres:17-alpine` dédiée (conteneur `ref01-perf-pg`, port 55499, supprimé après mesure ; la base de dev n'est pas touchée) : 709 792 taxons (406 467 espèces), 590 001 noms (28 001 `fra`), 2 600 000 observations + médias ; `pgbench`, 50 exécutions par terme, requête finale :

    | Terme | Espèces trouvées | p50 | p95 |
    |---|---|---|---|
    | `pa` | 2 | 47,9 ms | 52,2 ms |
    | `ra` | ≈ 42 000 | 76,7 ms | 78,9 ms |
    | `er` | 39 756 | 116,8 ms | 120,6 ms |
    | `pap` | 2 | 0,4 ms | 0,6 ms |
    | `coquelicot` | 1 | 0,6 ms | 0,7 ms |
    | terme absent | 0 | 0,4 ms | 0,5 ms |
    | candidats d'affichage, 10 taxons × 3 (SC-007) | — | 0,3 ms | 0,4 ms |

    Cible p95 ≤ 300 ms tenue, y compris pour les termes de 2 caractères (pas de remontée nécessaire). Les noms de la base jetable sont des pseudo-mots générés : la mesure réelle se refait sur base pleine (SC-002).
- **Chantier 6 (T492–T494)** :
  - `observation.gbif.checklist-key` (défaut `7ddf754f-…`, constante `CATALOGUE_OF_LIFE_CHECKLIST`) dans `GbifClientProperties`, préfixe `observation.gbif` existant (le plan citait le même nom).
  - Taxon exact = `classifications[checklistKey].acceptedUsage.key` (validé `TaxonId.isValid`), à défaut l'id demandé ; les `taxonKey` de premier niveau (backbone) ne sont jamais lus.
  - **Ajout** : `attachSpecies(observations, requestedTaxonId)` rattache au taxon demandé une observation dont le taxon exact est inconnu du référentiel (GBIF peut nommer un taxon enfant non ingéré, p. ex. sous `--limit`) ; sinon elle serait invisible pour l'espèce demandée. L'import DWCA n'a pas de taxon demandé : il saute et compte ces occurrences (T499).
  - Read-through désactivé par défaut : `ObservationEnrichmentProperties.DetailProperties.enabled = false` et `application.yml`. `QuizDetailTest` (qui teste ce remplissage) l'active pour sa classe ; nouveau `QuizDetailCacheOnlyTest` : défaut ⇒ `UNAVAILABLE` et 0 appel GBIF ; ingest admin ⇒ `taxonKey=<id>&checklistKey=<COL>`.
  - Gate : `mvn -o clean test` → 1 échec (`FeedTest`, collision de fixture : mon test réutilisait l'id `3W7ZK` dans la base partagée des tests web) ; corrigé (id dédié), classes `FeedTest`/`QuizDetailTest`/`QuizDetailCacheOnlyTest` vertes ; tous les autres modules verts dans la même gate (common 34, user 75, taxon 88, observation 114, quiz 162, feed 10).
- **Chantier 7 (T495–T502)** :
  - `ObservationImportApi` vit dans **`observation-api`** (et non dans le module) : le CLI du `server` l'appelle, comme `TaxonImportApi` dans `taxon-api`. Opérations : `countGbifOccurrences`, `requestGbifDownload(force)`, `getGbifDownload(key)`, `saveGbifDownload(key, out)`, `importDwca(zip, limit, dryRun)`.
  - Propriétés `observation.ingest.gbif.*` (`ObservationIngestProperties`) : dataset Pl@ntNet, racine `P`, licences d'enregistrement, `max-records` 3 000 000, `username`/`password` = `${GBIF_USERNAME:}`/`${GBIF_PASSWORD:}` dans `application.yml` (aucune valeur commitée). Le `checklistKey` est celui de `observation.gbif.checklist-key` (T492).
  - `GbifDownloadAdapter` : comptage par le SDK (`searchOccurrence … limit=0`, mêmes filtres que le prédicat), demande/statut/sauvegarde par le client ktor du `GbifClient` (auth Basic, JSON du prédicat écrit explicitement et figé par un test, téléchargement en flux vers `<key>.zip.part` puis déplacement atomique).
  - Règles de lecture d'une occurrence (date, heure locale, localité, URL source) **factorisées** dans `domain/OccurrenceText` et utilisées par l'adapter GBIF API et l'import DWCA.
  - Import : staging de session (`COPY`) puis fusion **par tranches de 50 000 lignes, chacune committée** (upsert `gbif_id` → ids d'observation et épingles conservés ; remplacement des médias des observations écrites, ordre du fichier). Les tables temporaires ne sont donc **pas** `ON COMMIT DROP` mais supprimées en fin de session. **Index secondaires `observation*` laissés en place** (écart au plan §F) : chaque tranche supprime les médias par `observation_id`, ce qui exige son index, et les tranches commitent séparément.
  - Garde anti-ancienne backbone exécutée **après le staging et avant toute écriture** : 1 000 premières clés toutes numériques, ou > 80 % inconnues du référentiel (message qui rappelle aussi `./ingest coldp`).
  - `--limit N` compte les occurrences **mises en staging** (date et clé présentes), pas les observations finalement écrites (les filtres taxon/média ne sont connus qu'en SQL) ; sous `--limit`, seuls les médias de ces occurrences sont mis en staging.
  - Média retenu : `StillImage`, URL http(s), licence du média sinon de l'enregistrement, parmi CC0/BY/BY-NC/BY-SA/BY-NC-SA (`License.allowsReuse()` sans `UNKNOWN`) ; crédit = `rightsHolder` sinon `creator`.
  - `./ingest status` (compteurs en base via les APIs des modules) **non implémenté** : `./enrich status` couvre déjà les compteurs du cache ; à décider si un compteur d'ingestion dédié est utile.
  - Tests : `GbifDownloadAdapterTest` (7 cas : prédicat exact, POST + Basic, sans compte ⇒ aucun appel, 401, statut, comptage, sauvegarde), `GbifDownloadUseCaseTest` (3 : seuil/`--force`, statut requis), `DwcaImportIntegrationTest` (8 cas sur un zip généré de 101 lignes d'occurrence et 106 de médias : sauts par motif, taxon exact/espèce/clé acceptée, localité/heure/URL/licence/crédit, relance idempotente à ids stables, `--limit`, `--dry-run`, deux gardes), `IngestCliTest` (+3 : `gbif status` sur stub, `gbif request` sans compte ⇒ exit 1 sans POST, `gbif from-zip` + `--dry-run`).
  - Aucune demande de download réelle (aucun compte) ; **V0** (petit download réel) reste à faire par l'utilisateur avant de clore le chantier 7.
- **T503/T504 avancés dans le chantier 2** : les seeders ne compilaient plus sans `TaxonRefDtoIn`/`GbifReferenceDtoIn` ; ils sont réécrits directement en résolution par nom canonique (`TaxonApi.resolveSpeciesIdsByCanonicalName`, fonction d'extension dans `quiz.adapter.out.persistence` car l'ArchUnit des seeders interdit toute classe non-seeder dans leur paquet). Les tests serveur de seeders insèrent un mini-référentiel (`SeedReferentialFixture.kt`, 40 espèces, *Hepatica nobilis* sans nom FR) ; l'éditorial asserte désormais qu'**une** espèce n'a pas de nom FR (celui du référentiel) et qu'un nom introuvable fait échouer le seed avec le message « `./ingest coldp` ».
- **Chantier 8 (T503–T506)** :
  - `./enrich media` : la cible A (espèce de quiz sans observation) compte une observation rattachée **comme taxon exact ou comme espèce** (`species_taxon_id`), la règle de lecture du détail ; `--taxon` accepte un id Catalogue of Life. `EnrichCliTest` +2.
  - Ordre opérateur et purge documentés (`docs/seeders.md`, `docs/liquibase-notes.md`) ; la purge est entièrement faite par `taxon-4`, `observation-5`, `quiz-7` et `quiz-8` (vérifié dans les changeSets) ; `user:demo-user-profiles` n'est pas réinitialisé (les profils sont conservés).
- **Chantier 9 (T507–T508)** :
  - Spec obtenu d'une API lancée sur une base **jetable** migrée (conteneur `ref01-sdk-pg`, port 55499, supprimé ensuite) ; la migration passe par `LiquibaseCommandLine` avec les `target/classes` des modules, car le classpath Maven résolvait les jars `1.0-SNAPSHOT` **périmés** de `~/.m2` (changelogs d'avant REF-01). La chaîne complète s'applique sur base vide (31 changeSets).
  - **`sdk/scripts/generate.sh` corrigé** : il ne vidait pas `build/openapi-gen/out`, de sorte que les modèles retirés du spec (`GbifReferenceDtoIn/Out`, `TaxonRefDtoIn`) survivaient. Il le vide désormais.
  - URL du spec remise à `http://localhost:8080`. `sdk/build.gradle.kts` reste `0.5.0` ; README « Version 0.8.0 — breaking (REF-01) ». `./gradlew build` vert.
  - T508 : `./gradlew :shared:dependencyInsight --configuration androidCompileClasspath --dependency plantaludum-api-kotlin-sdk` ⇒ `org.plantaludum:plantaludum-api-kotlin-sdk:0.8.0 -> project :sdk`.
- **Chantier 10 (T509–T514)** :
  - Liste de fichiers du plan complétée par le compilateur : aperçus Compose (`FeedScreen`, `QuizCard`, `SpeciesCard`, `SearchScreen`) et fixtures JSON des tests (ids de taxon en chaîne, sinon kotlinx refuse un nombre pour un `String`). `QuizMapper` ne range plus `previewTitle` dans `metadataJson` (champ retiré du contrat).
  - Le test de `MIGRATION_4_5` vit dans **`iosTest`** (`RoomMigration4To5Test`), comme les tests 2→3 et 3→4 : le driver SQLite embarqué n'a pas de bibliothèque native sur la JVM hôte Android.
- **Chantier 11 (T515–T518)** :
  - Docs : `docs/ingestion.md` (nouveau), `enrichment.md` (B retiré, read-through `false`, SQL des cibles), `seeders.md`, `liquibase-notes.md` (section REF-01, B-1, rollback `taxon-7` avant `quiz-4`), `modulith.md` (`TaxonImportApi`/`ObservationImportApi`), `roles-and-permissions.md` (espèces seules, ids `String`, 400 sur id d'exclusion hors format, mesure de performance), `.env.example` (`GBIF_USERNAME`/`GBIF_PASSWORD` vides).
  - Flow-back : api `008`, `EXP-01`, `EXP-04`, `REF-01` (révision datée, compte 1 928 516 corrigé aux trois endroits) ; mobile `001`, `006`, `008`. La description Linear PLANT-64 n'est **pas** modifiée (proposition à l'utilisateur).
  - **Bug trouvé par la fumigation (corrigé, `7198eb2`)** : les deux chargeurs en masse ouvraient le second `COPY` de leur session (noms vernaculaires, médias) pendant que le premier était encore ouvert dès qu'un fichier dépassait le tampon de 64 Kio ; pgjdbc n'accepte qu'un `COPY` à la fois par connexion et **bloque indéfiniment**. Les mini-archives des tests restaient sous le tampon. Chaque session termine désormais le flux en cours avant d'écrire dans un autre ; un test de non-régression par chargeur dépasse le tampon sur les deux fichiers, avec `@Timeout(SEPARATE_THREAD)` (sans le correctif il échoue en 65 s au lieu de bloquer le build).

### Fumigation (T517, 2026-12-13)

Base **jetable** `postgres:17-alpine` (conteneur `ref01-fum-pg`, 127.0.0.1:55499), migrée de zéro (31 changeSets), supprimée après mesure. La base de dev n'est pas touchée. Commandes lancées depuis `api/`, `SPRING_DATASOURCE_URL` pointé sur la base jetable :

| Commande | Résultat |
|---|---|
| `./ingest coldp --path inputs/2026-11-20-catalogue-of-life-xr-plantae --dry-run --limit 5000` | 5 019 lignes `NameUsage` lues, 5 000 usages retenus, 19 non acceptés ; 587 600 lignes vernaculaires lues (le dry-run ne filtre pas les noms des taxons non importés) ; 0 écriture ; 0,6 s |
| `./ingest coldp --path … --limit 5000` (1ʳᵉ fois, jar d'avant `7198eb2`) | **bloqué** (interblocage `COPY`, voir Écarts) ; processus tué, transaction annulée (0 ligne écrite) |
| `./ingest coldp --path … --limit 5000` (après correctif) | 5 000 taxons insérés ; 6 059 noms vernaculaires écrits (581 541 sautés : taxon non importé) ; 2,1 s |
| idem, 2ᵉ fois | 0 inséré, 0 mis à jour, **5 000 inchangés** ; 6 059 noms réécrits ; 1,8 s |

Contrôle SQL après les deux passages : 5 000 taxons (5 000 ids distincts), 6 059 noms (6 059 distincts), 288 noms `fra` sur 184 taxons, **0** couple (taxon, langue) avec deux noms préférés ; rangs : species 4 204, subspecies 301, genus 231, variety 223, tribe 15, family 11.

Non faits par l'agent, à faire par l'utilisateur :
- `--dry-run` **complet** (lit les 1 928 516 lignes de `NameUsage.tsv`) : attendu 709 792 usages retenus ;
- `./ingest gbif from-zip <zip V0> --limit 1000` : aucun download disponible (aucun compte GBIF côté agent, **V0** à faire) ;
- les imports complets (ColDP, download et DWCA Pl@ntNet).

### Gates finales (T518, 2026-12-13)

| Gate | Résultat |
|---|---|
| `mvn -o clean test` (api, complet, après `7198eb2`) | exit 0 ; **638 tests, 0 échec** (common 34, user 75, user-api 5, taxon 89, taxon-api 2, observation 133, observation-api 2, quiz 162, quiz-api 2, feed 10, feed-api 2, server 122) ; baseline 575 |
| Migrations update → rollback → update | vertes dans la gate (`TaxonMigrationTest`, `ObservationMigrationTest`, `QuizEditorialMigrationTest`, `UnaccentFunctionDriftTest`) ; chaîne complète appliquée aussi sur deux bases jetables (31 changeSets) |
| Performance (T487) | p95 `pa` 52 ms, `er` 121 ms, ≥ 3 caractères < 1 ms (cible 300 ms) |
| `./gradlew build` (SDK api 0.8.0) | vert |
| `./gradlew :shared:testAndroidHostTest` (mobile) | vert, 245 tests |
| `./gradlew :androidApp:assembleDebug` | vert |
| `./gradlew :shared:iosSimulatorArm64Test` | 252 tests, 1 échec **préexistant toléré** (`SharedCommonTest.gbifOccurrenceTest`) ; `RoomMigration4To5Test` vert |
| SDK GBIF (T488–T490) | `jvmTest` vert, `publishToMavenLocal` 0.3.0 fait ; **non publié** (🛑 T491) |
| `git diff 2023d3e..HEAD` | aucun `SecurityConfig`, aucun tag ni release, `inputs/` et `.specify/` non indexés |

Non faits par l'agent (utilisateur) : `mvn -N liquibase:update` sur la base de dev (🛑 T454), publication du SDK GBIF 0.3.0 (🛑 T491), V0 et les imports complets. Les trois branches restent locales, non mergées et non poussées.

### Suivi de review implement (2026-12-13) — changements demandés

**R1 — filtre de `./ingest gbif request` (T496, T501)** :
- Constat utilisateur : la demande de download renvoyait **0 occurrence** ; il a téléchargé le zip à la main depuis gbif.org (`0017173-261203113834103`).
- Cause : le prédicat portait `checklistKey` **à la racine seulement**. GBIF ne l'applique qu'aux colonnes de l'archive ; le filtre `{"type":"equals","key":"TAXON_KEY","value":"P"}` est lu contre la backbone, où `P` n'existe pas. Preuve en lecture seule sur l'API publique : `occurrence/search?taxonKey=P` = 0 sans `checklistKey`, 2 592 699 avec. La documentation GBIF (« checklistKey should be specified for the whole request … as well as in taxonomic filters ») et la requête du site, relevée dans le `metadata.xml` du zip, mettent `checklistKey` sur le prédicat `TAXON_KEY`.
- Correctif : `checklistKey` ajouté au prédicat `TAXON_KEY` (gardé à la racine). `GbifDownloadAdapterTest` fige le JSON exact ; `IngestCliTest` +1 (`request --dry-run` : affiche comptage et prédicat, aucun POST).
- `P` est l'id de Plantae dans le référentiel de dev (`taxon` : `P | Plantae | kingdom`, sans parent). Il n'est pas codé en dur dans l'adapter : il vient de `observation.ingest.gbif.root-taxon-key` (`ObservationIngestProperties.rootTaxonKey`, défaut `P`), comme le dataset et les licences.
- `OCCURRENCE_STATUS` reste `PRESENT` : le site écrit `DETECTED`, mais les deux valeurs donnent le même comptage (2 592 699) et GBIF a accepté `PRESENT` lors de la demande en échec.
- Aucune demande de download soumise par l'agent.

**R2 — normalisation de `observation.dataset_key` (`observation-7`, `observation-8`)** :
- Mesure en lecture seule sur la base de dev (`default_transaction_read_only=on`) : `observation` 984 MB (heap 587, index 397), 2 590 019 lignes, **1** dataset ; `dataset_key` `text`, `avg_width` 37 ⇒ ≈ 96 MB, 16 % du heap ; aucun index dessus. Plus grosse colonne : `source_url` (66 o, ≈ 170 MB) ; index `(taxon, id)` 126 MB chacun.
- Variante retenue : **dictionnaire** `gbif_observation_dataset` (`id` smallint, `dataset_key` varchar(36) unique) + `observation.dataset_id` FK, proposé par l'utilisateur. Gain mesuré sur base jetable au même volume : heap 547 → 450 MB (−97 MB) ; l'UUID natif n'aurait gagné que ≈ 54 MB.
- `observation-8` (`VACUUM FULL`, hors transaction) est nécessaire : sans lui, le backfill double la table (1 628 MB mesurés).
- Code : `GbifDatasetDictionary` (cache mémoire des quelques lignes, insertion à la première écriture d'un dataset) dans `ObservationPersistenceAdapter` ; le chargeur DWCA alimente le dictionnaire avant les lots et joint `dataset_id`. Lectures bornées inchangées (aucune jointure ajoutée). `GbifReference.datasetKey` borné à 36 caractères (UUID GBIF).
- Tests : `ObservationMigrationTest` +1 (backfill sur données, rollback qui restaure les clés, ré-application), le test existant annule d'abord `observation-8`/`7` ; `ObservationPersistenceAdapterArrowContractTest` +1 (un dataset une fois dans le dictionnaire, clé relue) ; `DwcaImportIntegrationTest` vérifie la jointure.
- Écart de test : `ObservationMigrationTest` vide les caches Liquibase (`ChangeLogHistoryServiceFactory.resetAll`, `FastCheckService.clearCache`) avant chaque migration : avec deux tests sur un même conteneur, le second lisait l'historique « à jour » laissé par le premier et n'appliquait rien.
- **À faire par l'utilisateur** : `mvn -N liquibase:update` sur sa base de dev, API arrêtée ; pas de purge, environ 1 min 30 au volume actuel.

**R3 — description Linear PLANT-64** : patchée (six corrections de § F en ligne, détail dans une section repliée « Agent notes »), statut, assigné et labels inchangés.

