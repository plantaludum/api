# Specification Quality Checklist: REF-01 — Nouveau référentiel taxonomique et système d'ingestion de données

**Purpose**: Validate specification completeness and quality before proceeding to tasks
**Created**: 2026-12-13
**Updated**: 2026-12-13 (phase `speckit-checklist`, Spec Kit light — **vérification seule** : aucun `spec.md`/`plan.md` modifié, aucun code, aucune branche, aucun commit)
**Feature**: [spec.md](../spec.md) | **Plan**: [plan.md](../plan.md)
**Linear**: PLANT-64 « Nouveau référentiel taxonomique et système d'ingestion de données »
**Statut**: spec **Approved** (Q1..Q10 + A-1..A-4, 2026-12-12/13) et `plan.md` **Approved**. Les **12 FR** sont couvertes par le plan et par un test ou une gate. **Une divergence bloquante** (B-1, migration `taxon-4` face à la FK du vernaculaire) ferait échouer `liquibase:update` dès la première exécution : elle est corrigeable en trois lignes de changeSet. **7 constats** mineurs (A-1..A-7) sont à porter en `tasks`, dont un (A-1) qui casse le refresh média si la liste des colonnes n'est pas complétée.

## Content Quality

- [x] Focus sur le contrat observable et les livrables réels : identité `String` de bout en bout (taxon, quiz, observation, OpenAPI/SDK 0.8.0), ingestion ColDP et DWCA, CLI `./ingest`, suppression du vernaculaire GBIF, read-through coupé par défaut, purge/reseed
- [x] Sections obligatoires complétées (Summary, Technical Context, Constitution, Ordre des chantiers, A..L, Tests, Fumigation, Gates, Risques, Arbitrages, Volumétrie) ; pas de `[NEEDS CLARIFICATION]`
- [x] Décisions utilisateur Q1..Q10 **et** arbitrages A-1..A-4 écrits comme tels, avec renvoi au chantier qui les applique (table finale du plan)
- [x] Exigences testables : chaque FR est reliée à un chantier, un test nommé ou une gate (matrice §1 ci-dessous) ; FR-010 et FR-012 sont des exigences de livraison/méthode suivies par diff et gate, pas des FR sans preuve
- [x] Détail d'implémentation borné aux artefacts explicitement normés (changeSets nommés, ports, SQL de recherche, CLI, fichiers mobile)
- [x] Périmètre borné : identité GBIF supprimée, pas de lecture récursive inter-modules à l'exécution, pas de release du SDK api, pas de refonte mobile au-delà du mécanique, import complet réservé à l'utilisateur
- [x] Aucun secret, aucune configuration locale, aucune donnée de l'archive recopiée dans `specs/`
- [x] Volumétrie et mesures vérifiées sur l'archive réelle (voir §11) — les chiffres du plan ne sont pas des ordres de grandeur inventés

## Requirement Completeness

- [x] **FR-001 ingestion ColDP** : streaming ligne à ligne, `accepted` seulement, tous rangs (Q2=A), Plantae paramétrable, `parent_id`, classification dénormalisée, vernaculaires toutes langues (Q6=C) — plan §A/§C/§E ; aucune lecture complète en mémoire (staging `UNLOGGED`, lots, `COPY`)
- [x] **FR-002 identité `String`** : `TaxonId : SimpleType<String>` (≤ 32, `[0-9A-Z-]`), aucun convertisseur numérique, purge + reseed (Q4=A) — plan §C ; jeu de caractères **vérifié** sur 200 000 ids de l'archive (0 rejet)
- [x] **FR-003 classification sans jointure** : 6 colonnes (kingdom..genus), `taxon_ancestor` supprimée (Q3=A) — plan §A (`taxon-4`) ; `parent_id` auto-référencé `DEFERRABLE`
- [x] **FR-004 suppression du vernaculaire GBIF** : liste de suppression exhaustive (use case, port, adapter, top-up, état, config, propriétés, branches `handle`, enrichissement de `RegisterTaxonUseCase`, `EnrichVernacularCommand`, cibles/compteurs, YAML, dépendances SDK + `ktor-client-mock`, tests) + ArchUnit « aucun `org.plantaludum.gbif` dans `taxon` » — plan §B ; liste recoupée fichier par fichier (§9)
- [x] **FR-005 pipeline occurrences DWCA** : prédicat complet, `checklistKey`, volume avant demande (`search limit=0`, seuil 3 000 000, `--force`), suivi `SUCCEEDED`, streaming, `from-zip`, licences A-1 — plan §H ; aucune colonne média dans le download SQL (écarté)
- [x] **FR-006 colonnes slim** : 6 colonnes `observation` + 6 colonnes `observation_media` retirées, `recordedBy`/`createdDate`/`institutionCode`/`sourceUrl` conservés, `species_taxon_id` ajouté — plan §A (`observation-5`/`-6`) et §D ; comptage recoupé sur les changelogs (§9)
- [x] **FR-007 recherche inchangée** : même chemin, mêmes paramètres, même forme (`TaxonSearchPageDtoOut`), `excludeTaxonIds` en `String`, `rank = 'species'` (A-3) — plan §F ; SQL vérifié exécutable sur PostgreSQL 17 (§9)
- [x] **FR-008 appels GBIF restants** : `taxonKey` `String` + `checklistKey` paramétrable, exact = `classifications[checklistKey].acceptedUsage.key`, read-through coupé par défaut (Q10=B) — plan §G ; flag existant aux deux sites (propriétés + YAML), défaut à basculer de `true` à `false`
- [x] **FR-009 CLI `./ingest`** : `coldp`, `gbif status|request|from-zip`, `status`, `--dry-run`, `--limit`, chemins, compteurs, exit ≠ 0, idempotence, écritures via les modules — plan §E/§H
- [x] **FR-010 OpenAPI + SDK 0.8.0** : régénération ensemble, contrôle des ids et des champs retirés, `includeBuild`, aucune release — plan §J ; l'OpenAPI actuel porte bien `id int64`, `excludeTaxonIds` items `int64`, `MediaDtoOut.title`, `SpeciesImageDtoOut.creator` (§9)
- [x] **FR-011 purge/reseed** : `TRUNCATE` par module + reset `seeder_history` (`quiz-8`, précondition `tableExists` + `onFail: MARK_RAN`), seeders sans `registerTaxon`, résolution par nom canonique — plan §A/§I ; 40/40 noms résolus de façon unique (§9)
- [x] **FR-012 stratégie de test** : unitaires, intégration (mini-ColDP et mini-DWCA **générés**), web, CLI, migrations update/rollback/update, ArchUnit ; aucun test n'utilise `inputs/`
- [x] Cas limites identifiés : id hors jeu de caractères, parent non chargé (`--limit`), taxon non retenu mais nom vernaculaire présent, doublons exacts, langue vide (`und`), espèce `provisionally accepted`, observation sans espèce ou sans média, reprise après échec, relance incrémentale, disque insuffisant
- [x] Dépendances/assumptions identifiées : SDK GBIF `0.2.0` publié (GitHub Packages) → `0.3.0` à publier (A-2) avec `mavenLocal` en attendant ; arête Maven `observation → taxon-api` préexistante ; `plantaludum_unaccent` déjà déclarée par `quiz-4`/`user-profile-1`

## Feature Readiness

- [x] Chaque FR a un chantier, un test nommé ou une gate — matrice §1 ; FR-010 et FR-012 sont `traceable` par nature
- [x] Les scénarios couvrent les flux principaux : recherche sur base ingérée, photos réelles partout, ingestion opérationnelle (US1..US3)
- [x] Les invariants de constitution sont respectés (matrice §6) — **sauf** l'erreur de migration B-1, qui est un défaut de changeSet, pas un défaut d'architecture
- [x] Les flow-backs sont consignés côté api (docs, specs EXP-01/EXP-04/008, `.env.example`, README SDK) — exécution planifiée en implement
- [x] Le miroir mobile est décrit zone par zone (Room v5 `MIGRATION_4_5`, `Long`→`String`, `speciesJson` à `NULL`, version SDK 0.8.0) — vérifié contre `PlantaludumDatabase` v4 et `MIGRATION_3_4`
- [x] Les risques du plan couvrent les points sensibles (en-têtes DWCA, `species_taxon_id` périmé, SDK non publié, termes courts, lectures non bornées, purge des quiz manuels, disque)

## Phase checklist — vérification des exigences (2026-12-13)

### 0. Vocabulaire des statuts

| Statut | Sens |
|---|---|
| `covered` | au moins un scénario d'acceptation **et** au moins un cas de test planifié nommé (plan §Tests) |
| `testable` | scénario présent, preuve planifiée **partielle** (statut, compteur) ou **manuelle** (fumigation utilisateur, lecture de diff) |
| `traceable` | pas de scénario direct ; exigence de livraison/documentation suivie par une gate, un diff ou un flow-back |

### 1. Matrice FR → décision → scénario → test planifié

| FR | Décision / défaut | Scénario(s) | Test / gate planifié | Statut |
|---|---|---|---|---|
| FR-001 ingestion ColDP | Q1=A, Q2=A, Q3=A, Q6=C ; root Plantae | US3 #1..#3, SC-003 | unitaires lecteur TSV (échappements, en-tête réordonné, ligne courte) ; intégration mini-ColDP généré (~200 usages) : parents sautés, classification, `preferred`, relance sans doublon, `--limit`, `--dry-run`, index recréés ; fumigation `--dry-run` puis `--limit 5000` ×2 | **covered** (+ A-6) |
| FR-002 identité `String` | Q4=A ; rupture assumée | US1 #1, US3 | `TaxonId` (refus vide, > 32, hors `[0-9A-Z-]`) ; `TaxonMigrationTest` update/rollback/update ; web « ids `String` de bout en bout » | **covered** |
| FR-003 classification sans jointure | Q3=A ; 6 colonnes + `parent_id` | US1 #2 | intégration mini-ColDP : classement auto-rempli par ligne, `parent_id` vers l'ancêtre accepté ; migration | **covered** |
| FR-004 suppression du vernaculaire GBIF | Q5=A | US3 #4 | ArchUnit `taxon` sans `org.plantaludum.gbif` ; `EnrichCliTest` (sans `vernacular`) ; suppression des tests dédiés | **covered** (+ A-2 à porter) |
| FR-005 pipeline DWCA | Q8=A, Q9=A, A-1, A-4 | US2 #1/#2, SC-004 | unitaires : JSON du prédicat, garde backbone, seuil + `--force`, mapping DWCA, heure/localité, polling (ktor mock) ; intégration mini-DWCA généré (~100 occurrences) | **testable** (download réel = fumigation V0 utilisateur) |
| FR-006 colonnes slim | Q7 « slim modifié » | US2 #3 | `ObservationMigrationTest` étendu (update/rollback/update) ; tests adapter (mapping slim, licences) ; web détail | **covered** |
| FR-007 recherche inchangée | A-3 ; FR vernaculaire seule (Q6) | US1 #3, SC-001/SC-002 | intégration recherche : FR/non-FR ignoré, accents, jokers, rang, exclusion, pagination ; gate perf p95 ≤ 300 ms | **covered** (+ A-5) |
| FR-008 appels GBIF restants | A-2, Q10=B | US2 #4 | requête sortante (taxonKey alphanumérique + checklistKey) ; « détail par défaut ⇒ aucun appel » | **covered** |
| FR-009 CLI `./ingest` | Q5=A | US3 #1..#4 | `IngestCliTest` (codes de sortie, compteurs) ; `EnrichCliTest` adapté | **covered** |
| FR-010 OpenAPI + SDK 0.8.0 | A-2 ; `includeBuild`, aucune release | — | régénération `sdk/specs/api-docs.json` + code, `git diff` du seul `sdk/`, build, grep des `int64` de taxon restants | **traceable** (+ A-7) |
| FR-011 purge/reseed | Q4=A | SC-005/SC-006 | `quiz-8` (précondition base neuve) ; tests de seeders sur mini-référentiel en fixture ; `DemoQuizGamesSeeder` inchangé | **covered** |
| FR-012 stratégie de test | Q8/Q9 | — | plan §Tests (5 niveaux) ; `TaxonMigrationTest`/`ObservationMigrationTest`/`QuizMigrationTest` ; `UnaccentFunctionDriftTest` étendu | **traceable** |

**Success criteria** : SC-001/SC-003/SC-004/SC-006 et SC-002/SC-007 sont des mesures **réelles** (base pleine, imports lancés par l'utilisateur) ⇒ `testable` par fumigation, pas par test automatisé ; SC-005 (idempotence) est `covered` par les tests d'intégration (relance sans doublon).

### 2. Critères Linear PLANT-64 / user stories

| Issue | Critère | Couverture API | Verdict |
|---|---|---|---|
| PLANT-64 (XL, « Tâches techniques ») | référentiel COL + ingestion | FR-001..FR-004, FR-009, plan §A/§C/§E/§B | couvert |
| US1 — chercher une vraie espèce | `GET /taxons/search?q=coquelicot` rend *Papaver rhoeas* | FR-002/FR-003/FR-007 ; tests de recherche | couvert |
| US2 — photos réelles partout | détail et cartes lisent le cache, bornés | FR-006/FR-008, plan §D « lectures bornées », §H | couvert |
| US3 — ingestion opérationnelle | `./ingest` + ordre opérateur | FR-001/FR-005/FR-009/FR-011 | couvert |
| Volet mobile | adaptation mécanique | plan §K | hors tranche API, assumé |

### 3. Décisions actées Q1..Q10, A-1..A-4 — reflètement et contradictions

| Décision | Où (api) | Contradiction ? |
|---|---|---|
| Q1=A — lot REF-01 | titre spec/plan, Linear PLANT-64 | aucune |
| Q2=A — `accepted`, tous rangs | FR-001, plan §E | aucune ; 709 792 usages dont 406 467 espèces **vérifiés** (§11) |
| Q3=A — `parent_id` + colonnes, `taxon_ancestor` supprimée | plan §A (`taxon-4`), §C | aucune ; `TaxonAncestorRecord`/`ancestors` disparaissent de l'entité |
| Q4=A — rupture ids + SDK 0.8.0 + purge/reseed | FR-002/FR-010/FR-011, plan §A/§C/§J | aucune ; purge assumée (app non déployée) |
| Q5=A — `./ingest`, enrich = catch-up média | FR-009, plan §E/§I | aucune ; `./enrich` garde `status|media` |
| Q6=C — toutes langues, PK `(taxon_id, language, name)` | FR-001, plan §A (`taxon-5`), §C | aucune ; exposition FR seule et recherche `fra` restent écrites (spec Q6) |
| Q7 — slim modifié | FR-006, plan §D | aucune ; `recordedBy` et `createdDate` conservés, `creator`/`title` retirés du contrat |
| Q8=A — predicate DWCA + `checklistKey` + count/seuil | FR-005, plan §H | aucune ; `max-records` 3 000 000 + `--force` écrits |
| Q9=A — licences réutilisables + `--limit` | FR-005, plan §H.5 | aucune ; prédicat (enregistrement) et `allowsReuse` (média) séparés explicitement |
| Q10=B — read-through off par défaut, code conservé | FR-008, plan §G | aucune ; flag existant aux **deux** sites, défaut `true` aujourd'hui (vérifié) |
| A-1 — SA/NC-SA acceptés | plan §H.5 | aucune ; `LicenseType` porte bien `CC_BY_SA` et `CC_BY_NC_SA` |
| A-2 — SDK GBIF 0.3.0 publié, SDK api non releasé | plan §G0/§G, §Risques | aucune ; `checklistKey` et `taxonKey: List<Int>` **vérifiés** dans le SDK `0.2.0` |
| A-3 — espèces seules dans la recherche | plan §F | aucune ; voir A-5 (portée du mot « contractuellement identique ») |
| A-4 — taxon exact **et** espèce | plan §A (`species_taxon_id`), §D, §E, §H.2 | aucune ; 1 894 infraspécifiques sans espèce et 47 via « provisionally accepted » **vérifiés** |

### 4. Cohérence inter-dépôts (api ↔ mobile ↔ SDK api ↔ SDK GBIF ↔ archive)

| Point | Source | Contrepartie | Verdict |
|---|---|---|---|
| Identité | `TaxonId` `String` | mobile Room v5, `Long`→`String` | cohérent ; `PlantaludumDatabase` v4 et `MIGRATION_3_4` vérifiés |
| Contrat | `TaxonDtoOut.id`, `QuizSpeciesDtoIn/Out.taxonId`, `QuizDetailSpeciesDtoOut.taxonId`, `excludeTaxonIds` en `String` | SDK api régénéré, `includeBuild` | cohérent ; l'OpenAPI actuel est bien en `int64` sur ces champs |
| Champs retirés | `MediaDtoOut.title`, `SpeciesImageDtoOut.creator`, `GbifReference*`, `TaxonRefDtoIn` | mobile n'affiche que `attributionText` | cohérent ; les deux champs sont bien exposés aujourd'hui |
| Read-through | `observation.enrichment.detail.enabled=false` | mobile gère déjà `UNAVAILABLE` | cohérent |
| Vernaculaire | ColDP toutes langues, exposition FR | mobile affiche `vernacularName` ou repli latin | cohérent |
| GBIF | `taxonKey` `String` + `checklistKey` (SDK `0.3.0`) | API GBIF occurrence v1 | cohérent ; `searchOccurrence` porte déjà `checklistKey` et `limit` |
| Archive | `parentID`, `rank` minuscule, `taxonID` 5 caractères | `parent_id VARCHAR(32)`, `rank = 'species'` | cohérent (échantillon 200 000 ids) |
| Seeder | ids de quiz déterministes par nom | `seeder_history.id` = `seeder.id` | cohérent ; `quiz-8` supprime les trois lignes exactes |
| Purge | `TRUNCATE` + reset `seeder_history` | ordre `taxon → observation → quiz → user → seeder` | cohérent ; `quiz_like`/`quiz_progression` sans FK ⇒ truncate explicite justifié |

### 5. Flow-backs

| Flow-back | Consigné | État du document amont |
|---|---|---|
| `docs/ingestion.md` (nouveau) : CLI, ordre opérateur, identifiants COL, disque, attributions CC BY / DOI | plan §L | **absent** — prévu en implement |
| `docs/{enrichment, seeders, liquibase-notes, modulith, roles-and-permissions}.md` | plan §L | **non appliqué** — `docs/enrichment.md` documente encore le top-up vernaculaire et le read-through actif |
| `specs/EXP-01`, `EXP-04`, `008` : ids, read-through, vernaculaire | plan §L | **non appliqué** — prévu en implement |
| `.env.example`, README SDK | plan §L | **non appliqué** |
| `sdk/build.gradle.kts` | — | littéral `0.5.0` (vérifié) ; le plan dit « convention 0.7.0 », voir A-7 |

### 6. Invariants de constitution

| Invariant | Où | Verdict |
|---|---|---|
| Chaîne Spec Kit (`specify → clarify → plan → checklist → tasks → analyze → implement`) | statut spec/plan ; `tasks.md` non créé | **respecté** |
| Frontières Maven / ArchUnit | plan §B (ArchUnit `taxon` sans GBIF), §Constitution (arête `observation → taxon-api` préexistante, vérifiée) | **respecté** ; `taxon` perd son adapter `out.gbif`, la règle `outgoing("out.gbif")` de `DependencyRuleTests` doit être retirée en même temps |
| Couches hexagonales (web → port in → workflow → port out → adapter) | plan §C (« port in `ObservationImportApi` », `resolveObservationTaxa` côté `taxon`) | **respecté** ; aucune requête SQL croisée entre modules |
| Aucune lecture récursive inter-modules à l'exécution | plan §D/§E | **respecté** ; la récursion est au moment de l'écriture (`taxon`), pas à la lecture |
| Contrat OpenAPI + SDK régénérés **ensemble** | FR-010, plan §J | **respecté** |
| Permissions inchangées | aucune ligne `SecurityConfig` (gate 6) | **respecté** |
| Aucune release / aucun tag | A-2, plan §J, gate 6 | **respecté** |
| Migrations réversibles documentées | plan §A (rollback par changeSet) | **respecté sur le papier** ; voir B-1 (le changeSet `taxon-4` ne peut pas s'appliquer tel quel) |
| Tests : unitaires, intégration, web, CLI, migrations, ArchUnit | FR-012, plan §Tests | **respecté** |
| Phase checklist sans code, commit, branche ; fichiers non suivis préservés | cette checklist | **respecté** (voir §12) |

### 7. Couverture des tests planifiés — points non couverts

- [x] Lecteur TSV, mapping et résolution d'espèce — unitaires + intégration mini-ColDP généré
- [x] Migrations update/rollback/update des trois changelogs touchés
- [x] Recherche : accents, jokers, rang, exclusion, pagination, non-régression 008
- [x] Licence : `LicenseType.parse` (dont priorité au suffixe parenthésé) ; 5 licences média acceptées en intégration
- [x] Bornes de lecture : 500 observations ⇒ N chargées ; lecture par espèce **et** par taxon exact
- [x] CLI : codes de sortie, compteurs, `--dry-run`, `--limit`, `--force`
- [ ] **Gate de performance §F** (p95 ≤ 300 ms à 710 k) : mesure réelle, non automatisable en CI — assumé, porte SC-002/SC-007
- [ ] **Garde anti-ancienne backbone** (1 000 premières clés numériques / > 80 % inconnues) : test unitaire prévu, mais aucune fixture « vieux download » réelle avant V0 — assumé
- [ ] **`speciesTaxonId` posé à toutes les écritures** (import, ingest admin, préchauffage, top-up, refresh) : 5 sites à couvrir ; le plan nomme la règle, pas un test par site — à détailler en `tasks`
- [ ] **Docs (FR-004/FR-010/§L)** : preuve par lecture du diff, aucun test de contenu — assumé (`traceable`)
- [ ] **SDK api** : preuve par diff + build, pas par un test de consommation — assumé
- [ ] **Fumigation réelle** (V0 DWCA, imports complets) : exécutée par l'utilisateur, hors CI — assumé

### 8. Divergences constatées

- **B-1 — BLOQUANT (migration) — `taxon-4-col-referential` change le type de `taxon_vernacular_name.taxon_id` alors que la FK `fk_taxon_vernacular_name_taxon` est encore en place.** Plan §A (l. 68) : `TRUNCATE taxon, ancestor, vernacular ; DROP TABLE taxon_ancestor ; taxon.id et taxon_vernacular_name.taxon_id → VARCHAR(32)`. La FK `fk_taxon_vernacular_name_taxon` (`taxon/src/main/resources/db/changelog/taxon/db.changelog-taxon.yaml` l. 110-116, `ON DELETE CASCADE`) n'est jamais supprimée : PostgreSQL **refuse** alors les deux `ALTER COLUMN TYPE`, dans les deux ordres, car la contrainte exigerait des types incompatibles. Reproduit sur PostgreSQL 17 (base de travail locale, puis bases jetables supprimées) : `ERROR: foreign key constraint "fk_taxon_vernacular_name_taxon" cannot be implemented / DETAIL: Key columns "taxon_id" and "id" are of incompatible types: bigint and character varying`. L'erreur survient quel que soit l'ordre (`taxon` puis enfant, ou enfant puis `taxon`). **Correction (vérifiée exécutable de bout en bout)** : dans `taxon-4`, insérer `ALTER TABLE taxon_vernacular_name DROP CONSTRAINT fk_taxon_vernacular_name_taxon` **avant** les deux `ALTER COLUMN`, puis recréer la contrainte à l'identique après ; le `DROP TABLE taxon_ancestor` doit rester avant (il emporte `fk_taxon_ancestor_taxon`). Sans cela, la gate 2 (`mvn -N liquibase:update`) est rouge à la première exécution et tout le chantier 2 est bloqué.
- **A-1 — Majeure (liste de colonnes incomplète) — `observation-5-col-taxon-id` ne change pas le type de `taxon_media_refresh.taxon_id`.** Plan §A (l. 70) : « `TRUNCATE observation, media, taxon_media_refresh` ; `taxon_id` → `VARCHAR(32)` » — le `taxon_id` visé est implicitement celui d'`observation`. Or `taxon_media_refresh.taxon_id` est la **PK** de la table d'état du refresh (`observation/.../db.changelog-observation.yaml` l. 145-151, `BIGINT`) et le code la manipule en `Long` (`TaxonMediaRefreshEntity.kt` l. 13, `MediaRefreshStatePort.kt` l. 15/18, `MediaRefreshStateAdapter.kt` l. 25/34, `MediaFillScheduler`). Avec des ids `String` et une colonne `BIGINT`, tout refresh média échoue à l'écriture (et `./enrich media`, `GET /observations/taxa/{id}/images`, le top-up cassent). **Correction** : nommer explicitement `taxon_media_refresh.taxon_id` → `VARCHAR(32)` dans `observation-5` et l'ajouter au rollback.
- **A-2 — Majeure (gate de build) — `ApplicationYamlTest` asserte les clés `taxon.enrichment.vernacular` que §B supprime.** `server/src/test/kotlin/org/plantaludum/base/server/ApplicationYamlTest.kt` l. 43-53 vérifie `guard-ttl=7d`, `failed-retry-ttl=1h`, `top-up-enabled=true`, `top-up-max-taxa=3` sous `taxon.enrichment.vernacular`. Plan §B (l. 86) supprime `taxon.enrichment.*` des `application.yml` et ne cite que « leurs tests » (ceux du module `taxon`) ; ce test vit dans `server`. Sans extension de la liste, la gate 1 casse après le chantier 1. **Correction** : citer `ApplicationYamlTest` (section à réduire à `observation.enrichment.*`) dans §B, et profiter du passage pour asserter `observation.enrichment.detail.enabled=false` (Q10=B).
- **A-3 — Moyenne (exhaustivité `Long`→`String`) — quatre sites porteurs d'ids ne sont pas nommés par §C.** (1) `quiz/.../application/port/out/QuizSearchCriteria.kt` l. 21 (`taxonId: Long?`, filtre de recherche, distinct des DTO `quiz-api`) ; (2) `taxon/.../adapter/out/persistence/TaxonPersistenceAdapter.kt` l. 64/69 (`query(Long::class.javaObjectType)` pour `COUNT` et la page — doit passer en `String`, sinon `ClassCastException`) ; (3) les out-ports du module `taxon` vers `observation-api` : `TaxonMediaPort.cachedImagesFor(List<Long>)`, `ObservationIngestionPort` ; (4) les commandes `observation-api` (`GetObservationsForTaxaQuery.taxonIds/pinned/fetchableTaxonIds`, `ObservationDtos`). Le fond est couvert (« `quiz` : … DTO/filtre », « `observation` : ports »), mais la liste de `tasks` doit les énumérer pour ne pas découvrir les erreurs de compilation une par une.
- **A-4 — Faible (normalisation du rang) — ColDP écrit `species` en minuscules, le code actuel raisonne en majuscules.** `TaxonRefDtoIn.rank` exemple `"FAMILY"`, les seeders passent `rank = "SPECIES"`, `TaxonRank` est une enum ; le plan écrit « rang verbatim » (§E) et filtre `t.rank = 'species'` (§F), avec `TaxonDtoIn(rank = "species")` par défaut (§C). C'est cohérent, mais un client (test, outil) qui enverrait `"SPECIES"` produirait un taxon **invisible** de la recherche. **Action** : écrire la règle (valeurs canoniques minuscules, `rank` normalisé à l'écriture de `POST /taxons`) dans §C et dans le KDoc du DTO.
- **A-5 — Faible (portée du mot « identique ») — FR-007 dit « contractuellement identique » alors que A-3 change les résultats.** `TaxonPersistenceAdapter.SEARCH_WHERE` (l. 154-159) ne filtre **aucun** rang aujourd'hui : avec 709 792 usages COL (genres, familles, `unranked`), la recherche rendrait des taxons non-espèces. Le filtre `rank = 'species'` est la décision A-3 et ne change ni le chemin, ni les paramètres, ni la forme de la réponse — donc FR-007 tient si « contractuellement » = forme. **Action** : le préciser dans le flow-back `specs/008-...` (comportement observable resserré, contrat inchangé), et le figer dans le test de recherche (déjà prévu « rang »).
- **A-6 — Info (précision de compte) — « ≈ 1 928 517 lues » compte l'en-tête.** Lignes de données de `NameUsage.tsv` : **1 928 516** ; 709 792 `accepted` et 406 467 espèces sont exacts (§11). Aucun impact ; à corriger dans les compteurs attendus de la fumigation si le CLI imprime le nombre de lignes de données.
- **A-7 — Info (version du SDK api) — le littéral du build SDK n'est pas `0.7.0`.** `sdk/build.gradle.kts` l. 9 porte `0.5.0` par défaut et le mobile référence `0.7.0` via `includeBuild` (`mobile/gradle/libs.versions.toml` l. 20). Plan §J dit « `0.8.0` dans le mobile, convention 0.7.0 » : la formulation est juste mais ambiguë (on pourrait chercher un `0.7.0` dans le build). **Action** : écrire « `sdk/build.gradle.kts` reste à son défaut ; seule la version du catalogue mobile passe à `0.8.0` », comme 008 l'a tranché.

### 9. Vérifications de code (lecture seule)

- **FR-004, exhaustivité de la liste §B** (recoupée fichier par fichier) : `RefreshTaxonVernacularNameUseCase.kt`, `GbifVernacularNamePort.kt`, `adapter/out/gbif/GbifVernacularNameClientAdapter.kt` (+ test), `VernacularNameTopUp.kt` + `VernacularNameTopUpAdapter.kt` (+ test), `TaxonEnrichmentStatePort.kt` + `TaxonEnrichmentStateAdapter.kt`, `TaxonGbifConfig.kt`, `TaxonEnrichmentProperties.kt`, les branches `TaxonVernacularName*` de `TaxonPersistenceAdapter.handle`, l'enrichissement de `RegisterTaxonUseCase.kt`, `EnrichVernacularCommand` (`EnrichCommand.kt` l. 142-166), `vernacularTargets()`/`vernacularLookupStates()` (`EnrichmentTargets.kt`), `taxon.enrichment.*` (`server/src/main/resources/application.yml` l. 64-72), le SDK GBIF et `ktor-client-mock` (`taxon/pom.xml` l. 36-57). Restent volontairement en place : `VernacularName.kt` (domaine), `TaxonEntity.vernacularNames`, `preferredFrench()`, les lectures FR de `GetTaxonUseCase`/`SearchTaxaUseCase`. **Manquants à la liste** : `ApplicationYamlTest` (A-2) ; le `localTaxonApi` et `TaxonController` suivent mécaniquement `TaxonApi`.
- **FR-006, comptage des colonnes** : `observation` perd `geodetic_datum`, `coordinate_uncertainty_in_meters`, `identified_by`, `date_identified`, `verification_status`, `remarks` (6) et garde `recorded_by`, `decimal_latitude/longitude`, `dataset_key`, `event_date/time`, `country_code`, `locality`, `institution_code`, `source_url` ; `country` a **déjà** été supprimé par `observation-4`. `observation_media` perd `format`, `title`, `creator`, `source`, `license_attribution_required`, `license_source_url` (6) et garde `created_date`, `type`, `url`, `license_type`, `license_rights_holder`. **Conforme à FR-006 et à `observation-6-slim`.**
- **Licences (A-1)** : `LicenseType` = `CC0`, `CC_BY`, `CC_BY_NC`, `CC_BY_SA`, `CC_BY_NC_SA`, `ALL_RIGHTS_RESERVED`, `UNKNOWN` ; `License.allowsReuse() = type != ALL_RIGHTS_RESERVED`. Le plan (§H.5) accepte les 5 CC et **exclut en plus** l'inconnue côté DWCA : cohérent avec A-1, plus strict que le read-through actuel.
- **Read-through (Q10=B)** : `ObservationEnrichmentProperties.DetailProperties.enabled = true` (l. 36) **et** `application.yml` l. 49 `enabled: true` ; `server/src/test/resources/application.yml` n'override pas ce flag. Les deux sites du plan sont les bons.
- **`plantaludum_unaccent`** : déclarée par `quiz-4` puis re-déclarée par `user-profile-1` (`IMMUTABLE STRICT PARALLEL SAFE`, l. 158-165 de `db.changelog-quiz.yaml`), ce qui autorise les colonnes générées — précédent `quiz-5` (`name_search`). `taxon-6` avant `quiz-4` dans le master est donc correct, et `UnaccentFunctionDriftTest` (comparaison quiz-4 ↔ user-profile-1) doit passer à trois sources. Le rollback de `quiz-4` échouera tant que `taxon-7` existe : l'ordre de rollback du plan est le bon.
- **Ordre des purges** : `observation_media` a une FK `CASCADE` vers `observation` ; `taxon_ancestor` et `taxon_vernacular_name` vers `taxon` ; `quiz_species`/`quiz_species_observation` vers `quiz` ; `quiz_game_error` vers `quiz_game` ; **`quiz_like` et `quiz_progression` n'ont aucune FK** ⇒ leur `TRUNCATE` explicite dans `quiz-7` est nécessaire et vérifié.
- **`seeder_history`** : `id` = `seeder.id` (une ligne par seeder, `SeederRunner` l. 50/87), les identités sont `quiz:demo-quizzes`, `quiz:editorial-quizzes`, `quiz:demo-quiz-games` ⇒ le `DELETE ... WHERE id IN (...)` de `quiz-8` est exact.
- **Seeders** : 32 noms distincts (demo) + 8 (éditorial) = **40** ; aucun chevauchement ; les 8 noms FR manuscrits de l'éditorial disparaissent (plan §I exact). `DemoQuizGamesSeeder` ne porte aucun id de taxon.
- **SDK GBIF** : `searchOccurrence` porte déjà `checklistKey: String?` et `limit: Int?`, et `taxonKey: List<Int>` (l. 2465) ⇒ §G0 est précis. Le dépôt local est sur `0.2.0`, `maven-publish` actif, `~/.m2` contient 0.1.1/0.1.2/0.2.0 ; `publishToMavenLocal` d'une 0.3.0 est donc jouable, CI rouge tant que la release n'est pas faite (assumé par A-2).
- **Contrat actuel** (`sdk/specs/api-docs.json`) : `TaxonDtoOut.id`, `RegisterTaxonResponse.id`, `QuizSpeciesDtoIn/Out.taxonId`, `QuizDetailSpeciesDtoOut.taxonId`, `QuizTaxonDtoOut.id`, `UserQuizGameErrorDtoIn/Out.correctTaxonId|answeredTaxonId`, `IngestObservationsDtoOut.taxonId` en `integer/int64` ; `excludeTaxonIds` items `int64` ; `MediaDtoOut.title` et `SpeciesImageDtoOut.creator` présents. **Tout le périmètre FR-002/FR-006 est bien là.**
- **Mobile** : `PlantaludumDatabase` `version = 4`, migrations `MIGRATION_1_2`..`MIGRATION_3_4`, `schemas/1..4.json`, `favorite_quiz.speciesJson` existe ⇒ plan §K (`MIGRATION_4_5`, `5.json`, `speciesJson` à `NULL`) est cohérent.
- **SQL de recherche du plan §F** exécuté sur PostgreSQL 17 (base jetable, schéma minimal) : exécutable tel quel, filtre `rank = 'species'` appliqué après déduplication, ordre stable. Le `unnest(:taxonIds)` nécessite un cast explicite en `varchar[]` à l'implémentation (non écrit dans le plan).

### 10. Mesures de l'archive (vérifiées, hors contexte de conversation — seuls les agrégats sont conservés)

| Mesure du plan | Valeur vérifiée | Verdict |
|---|---|---|
| `NameUsage.tsv` ≈ 1 928 517 lues | 1 928 516 lignes de données (+ en-tête) | exact à l'unité près (A-6) |
| 709 792 usages `accepted` | 709 792 | exact |
| 406 467 espèces acceptées | 406 467 | exact |
| 63 964 infraspécifiques acceptés | 63 964 (variety 31 472 + subspecies 31 428 + form 1 064) | exact |
| 1 894 infra sans ancêtre de rang espèce | 1 894 | exact |
| 47 via une espèce `provisionally accepted` | 47 | exact |
| 989 parents non acceptés | 989 | exact |
| `VernacularName.tsv` 587 600 lignes, 666 langues, 27 969 `fra`, 38 689 langue vide, 82 doublons, 596 taxons non retenus | 587 600 / 666 / 27 969 / 38 689 / 82 / 596 | exact |
| 40 noms de seeders résolus de façon unique | 40/40, 0 ambigu, 0 absent | exact |
| `TaxonId` sur `[0-9A-Z-]`, ≤ 32 | 200 000 ids échantillonnés, 0 rejet, longueur observée 5 | hypothèse confirmée à l'échantillon |
| Colonne `preferred` du fichier vernaculaire | vide sur **toutes** les lignes | la règle déterministe du plan est indispensable (le fichier ne porte aucune préférence) |

### 11. Ce qui a été lu pour vérifier

- `api/specs/REF-01-referentiel-taxonomique-ingestion/spec.md` (318 l.) et `plan.md` (373 l.), intégralement.
- Convention de forme : `api/specs/008-creer-quiz-selection-especes/checklists/requirements.md` (intégralement) ; `api/specs/EXP-04-detail-quiz/checklists/requirements.md` (sections de statut).
- `api/AGENTS.md` (frontières, couches, tests) et `pom.xml` racine (modules, SDK GBIF `0.2.0`, searchPath Liquibase).
- POMs : `taxon/pom.xml` (SDK GBIF + `ktor-client-mock`), `observation/pom.xml` (arête `taxon-api`), `sdk/build.gradle.kts`.
- `taxon-api` : `TaxonDtos.kt`, `TaxonApi.kt`, `TaxonId.kt` ; `observation-api` : `ObservationDtos.kt`, `ObservationApi.kt` ; `quiz-api` : `QuizDtos.kt`, `QuizApi.kt`, `UserQuizGameDtos.kt` ; `feed-api` (aucun id de taxon).
- `taxon` : domaine (`Taxon`, `VernacularName`, `Lineage`, `GbifReference`), `TaxonEntity`, `TaxonPersistenceAdapter` (SQL de recherche, `handle`), `RegisterTaxonUseCase`, `GetTaxonUseCase`, `SearchTaxaUseCase`, `TaxonSearchDtos`, `TaxonApiConfig`, `TaxonGbifConfig`, `TaxonEnrichmentProperties`, `VernacularNameTopUp(Adapter)`, `TaxonEnrichmentState(Adapter)`, `arch/DependencyRuleTests`.
- `observation` : `Observation`, `MediaItem`, `License`, `LicenseType`, `MediaReusePolicy`, `ObservationSelection`, `ObservationEntity`, `MediaRecord`, `TaxonMediaRefreshEntity`, `ObservationPersistenceAdapter`, `ObservationRepository`, `FindObservationPort`, `FindMediaPort`, `MediaFillPort`, `MediaRefreshStatePort`, `MediaRefreshStateAdapter`, `MediaFillScheduler`, `GetObservationsForTaxaUseCase`, `RefreshTaxonMediaUseCase`, `GbifOccurrenceClientAdapter`, `PacedGbifOccurrenceClient`, `ObservationEnrichmentProperties`, `ObservationApiConfig`, `ObservationController`, `V1ObservationPaths`.
- `quiz` : `QuizSpecies`, `QuizEntity`, `QuizSpeciesRecord`, `UserQuizGameEntity`, `UserQuizGameError`, `QuizSearchCriteria`, `GetQuizDetailUseCase`, `SearchQuizzesUseCase`, les trois seeders, `QuizController`.
- `server` : `application.yml` (blocs `observation.enrichment`, `taxon.enrichment`), `PlantaludumApplication`, `EnrichCommand`, `EnrichmentTargets`, `SeederRunner`, `SeederHistory`, `ApplicationYamlTest`, `UnaccentFunctionDriftTest`, `EnrichCliTest`, `./enrich`/`./seed` (wrappers), `db.changelog-master.yaml`.
- Changements Liquibase : `taxon-1..3`, `observation-1..4`, `quiz-1..6`, `quiz-game-1`, `quiz-progression-1`, `quiz-like-1`, `seeder-history-1` (colonnes, PK, FK, index).
- `sdk/specs/api-docs.json` (schémas et paramètres), `mobile/gradle/libs.versions.toml`, `mobile/settings.gradle.kts`, `mobile/shared/.../PlantaludumDatabase.kt`, `DatabaseMigrations.kt`, `FavoriteQuizEntity.kt`, `shared/schemas/`.
- Dépôt `gbif-api-kotlin-sdk` (`build.gradle.kts`, `SearchingOccurrencesApi.searchOccurrence`, modèles de download) et `~/.m2/repository/org/plantaludum/gbif`.
- Archive `api/inputs/2026-11-20-catalogue-of-life-xr-plantae` : **agrégats seulement** (`awk` en flux sur `NameUsage.tsv`, `VernacularName.tsv`, `Metadata` d'en-têtes) — aucun contenu de ligne copié dans ce document.

### 12. État git et périmètre de la phase

- `api` sur `main@2023d3e` (= `origin`) ; non suivis : `.specify/presets/`, `.specify/workflows/.cache/`, `inputs/`, `specs/REF-01-referentiel-taxonomique-ingestion/` — **inchangés**.
- **Aucun fichier hors `checklists/` écrit** ; aucun code, aucune branche, aucun worktree, aucune release, rien dans Linear.
- Bases PostgreSQL jetables créées puis supprimées pour valider les migrations (B-1) et le SQL de recherche ; aucune écriture dans la base de dev `plantaludum`.

## Notes

- Vérification faite par lecture croisée spec ↔ plan ↔ code ↔ archive (lecture seule). Les gabarits de mesure de l'archive sont en flux, jamais chargés en mémoire.
- **Une seule divergence bloquante (B-1)** : la FK `fk_taxon_vernacular_name_taxon` doit être supprimée puis recréée autour des deux `ALTER COLUMN TYPE` de `taxon-4`. Correction vérifiée exécutable ; elle ne change aucune FR, aucune décision, aucun test.
- **A-1** (type de `taxon_media_refresh.taxon_id`) est le second point à corriger **avant** d'écrire `observation-5` : sans lui le refresh média casse silencieusement à la première écriture, et les tests d'intégration média ne le verront que s'ils exercent le chemin complet.
- Les 12 FR sont couvertes : **9 `covered`**, **1 `testable`** (FR-005, dont la preuve réelle est la fumigation V0/imports utilisateur) et **2 `traceable`** (FR-010 régénération SDK, FR-012 stratégie de test). Les constats A-2..A-7 sont des précisions de fichiers, de formulation ou de forme, à intégrer en `tasks`.
- **Aucune décision produit restante** : Q1..Q10 et A-1..A-4 sont écrites et cohérentes ; B-1 et A-1 sont des corrections techniques de changeSet, pas des arbitrages.
