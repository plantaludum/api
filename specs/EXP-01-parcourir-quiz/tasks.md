# Tasks: EXP-01 — Tranche API « Parcourir les quiz disponibles »

**Input**: Design documents from `specs/EXP-01-parcourir-quiz/`

**Prerequisites**: `spec.md`, `plan.md`, `checklists/requirements.md`

**Feature**: tranche `api` de la feature transverse EXP-01. Ordre imposé : **contrat de pagination → vernaculaire → seed → SDK**. Le mobile démarre après publication du SDK, hors de ce fichier.

**Tests**: inclus (la constitution exige unitaires, intégration et ArchUnit ; les gates sont ciblés puis globaux).

**Repo tag**: chaque tâche porte `[api]` (les tâches `[mobile]` vivent dans `mobile/specs/001-parcourir-quiz-disponibles/tasks.md`).

## Format: `[ID] [P?] [Story?] [api] Description`

- **[P]**: parallélisable (fichiers différents, pas de dépendance bloquante)
- **[Story]**: US1 (pagination), US2 (vernaculaire), US3 (seed), US4 (SDK)
- **Chemins** : relatifs à `api/`

---

## Phase 1: Setup

- [ ] T001 [api] Vérifier la branche `feat/exp-01-parcourir-quiz` (créée depuis `main` en phase spec), l'arbre propre, et établir la base verte : `mvn -q -pl taxon,quiz,feed -am test`.
- [ ] T002 [P] [api] Vérifier la résolution du SDK GBIF 0.1.2 : `mvn -pl observation dependency:tree -Dincludes=org.plantaludum.gbif` puis, après T026, la même commande sur `taxon`.

**Checkpoint** : baseline verte, SDK GBIF disponible.

---

## Phase 2: Foundational — A. Contrat de pagination (US1, Priority P1) 🎯

**Goal** : `searchQuizzes` et `getFeed` annoncent l'enveloppe qu'ils renvoient déjà.

- [ ] T010 [US1] [api] Ajouter `QuizSearchPageDtoOut(items, page, size, totalElements, totalPages)` (avec `@Schema` par champ) dans `quiz-api/src/main/kotlin/org/plantaludum/base/quiz/application/port/in/QuizDtos.kt`.
- [ ] T011 [P] [US1] [api] Ajouter `FeedPageDtoOut(items: List<FeedItemDtoOut>, page, size, totalElements, totalPages)` dans `feed-api/src/main/kotlin/org/plantaludum/base/feed/application/port/in/FeedDtos.kt`.
- [ ] T012 [US1] [api] Dans `quiz/src/main/kotlin/org/plantaludum/base/quiz/application/mappers/QuizMappers.kt`, ajouter `internal fun PagedResult<QuizDtoOut>.toPageDtoOut()` (relais strict des cinq champs, aucun recalcul).
- [ ] T013 [P] [US1] [api] Créer `feed/src/main/kotlin/org/plantaludum/base/feed/application/mappers/FeedMappers.kt` avec `PagedResult<FeedItemDtoOut>.toPageDtoOut()`.
- [ ] T014 [US1] [api] `quiz/src/main/kotlin/org/plantaludum/base/quiz/adapter/in/web/api/v1/QuizController.kt` : renvoyer `it.result.toPageDtoOut()` et `@ApiResponse(200, Schema(implementation = QuizSearchPageDtoOut::class))`.
- [ ] T015 [P] [US1] [api] `feed/src/main/kotlin/org/plantaludum/base/feed/adapter/in/web/api/v1/FeedController.kt` : idem avec `FeedPageDtoOut`.
- [ ] T016 [US1] [api] Étendre `quiz/src/test/kotlin/org/plantaludum/base/quiz/adapter/in/web/api/v1/QuizSearchControllerTest.kt` : type de retour `QuizSearchPageDtoOut`, `totalPages` relayé, `size=500` → `size` effectif `100`, `page` sûre.
- [ ] T017 [P] [US1] [api] Créer `feed/src/test/kotlin/org/plantaludum/base/feed/adapter/in/web/api/v1/FeedControllerTest.kt` (stub `FeedApi`) : enveloppe et clamp.
- [ ] T018 [US1] [api] Créer `server/src/test/kotlin/org/plantaludum/base/web/integration/quiz/QuizSearchTest.kt` : enveloppe complète, `totalPages`, page au-delà de la dernière → `items` vide et HTTP 200, anonyme → `GLOBAL` uniquement.
- [ ] T019 [US1] [api] Étendre `server/src/test/kotlin/org/plantaludum/base/web/integration/feed/FeedTest.kt` : `page`/`size`/`totalPages` en plus de `items`/`totalElements`, et `includeTaxon=true` → `items[0].quiz.species[0].taxon.vernacularName` (assertion attendue par `mobile` T015).
- [ ] T020 [US1] [api] **Flow-back** : corriger `.specify/memory/constitution.md:43` (l'affirmation « l'existant n'a pas d'enveloppe de pagination » est fausse : le runtime renvoie `PagedResult`, l'écart est dans l'OpenAPI/le SDK) et bumper `Version`/`Last Amended` avec la raison.
- [ ] T021 [US1] [api] Gate : `mvn -pl quiz,feed -am test` puis `mvn -pl server test`.

**Checkpoint** : le contrat annoncé décrit le runtime ; la constitution est corrigée.

---

## Phase 3: B. Nom vernaculaire FR (US2, Priority P1)

**Goal** : `vernacularName` FR ingéré depuis GBIF, persisté, exposé dans le contrat taxon et quiz.

- [ ] T030 [P] [US2] [api] Créer `taxon/src/main/kotlin/org/plantaludum/base/taxon/domain/VernacularName.kt` : VO immuable (`name`, `language`, `preferred`) validé à la construction (nom non blanc, langue non blanche) ; fabrique `of(...)` en `Either`/`Raise`.
- [ ] T031 [US2] [api] `taxon/.../domain/Taxon.kt` : `vernacularNames: List<VernacularName>` dans `TaxonFields`/`TaxonData` avec défaut `emptyList()`, propagé par `RegisteredTaxon.of(...)`.
- [ ] T032 [US2] [api] Ajouter `vernacularName: String? = null` **en dernier paramètre** à `TaxonDtoIn` et `TaxonDtoOut` dans `taxon-api/src/main/kotlin/org/plantaludum/base/taxon/application/port/in/TaxonDtos.kt` (+ `@Schema`), pour ne casser aucun appelant existant (`DemoQuizzesSeeder`, fixtures).
- [ ] T033 [US2] [api] Ajouter le changeSet `taxon-2-vernacular-names` dans `taxon/src/main/resources/db/changelog/taxon/db.changelog-taxon.yaml` : table `taxon_vernacular_name` (`taxon_id BIGINT`, `language VARCHAR(10)`, `name TEXT`, `preferred BOOLEAN`), PK `(taxon_id, language)`, FK CASCADE vers `taxon`, index `language`, **rollback `dropTable`** documenté.
- [ ] T034 [P] [US2] [api] `taxon/.../adapter/out/persistence/TaxonEntity.kt` : `@MappedCollection(idColumn = "taxon_id") vernacularNames: Set<TaxonVernacularNameRecord>` où `TaxonVernacularNameRecord(@Id val language: String, val name: String, val preferred: Boolean)` — l'`@Id` sur `language` matérialise la PK composite `(taxon_id, language)`.
- [ ] T035 [US2] [api] `taxon/.../adapter/out/persistence/TaxonPersistenceAdapter.kt` : mapping `TaxonDtoIn → TaxonEntity` (vernaculaire FR fourni) et `TaxonEntity → RegisteredTaxon` (reconstruction des VO, échec de validation → `WorkflowValidationError`).
- [ ] T036 [P] [US2] [api] Créer `taxon/src/main/kotlin/org/plantaludum/base/taxon/application/port/out/GbifVernacularNamePort.kt` : `suspend fun findPreferredFrenchName(usageKey: Long): Either<WorkflowError, String?>`.
- [ ] T037 [US2] [api] Créer `taxon/.../adapter/out/gbif/GbifVernacularNameClientAdapter.kt` : vérifier `usageKey` dans la plage `Int` **avant** conversion (aucune troncature), puis `gbifClient.species.species.getNameUsageVernacularNames(usageKey.toInt(), Pageable(), limit = 20)`, filtre `VernacularName.Language.FRA`, `preferred` prioritaire puis ordre stable, réponse vide → `null`, clé hors plage → `null` + log, erreur HTTP/parse → `ServerError`.
- [ ] T038 [P] [US2] [api] Créer `taxon/.../config/TaxonGbifConfig.kt` : `TaxonGbifProperties` (`taxon.gbif.base-url`, timeouts), bean `GbifClient` (`destroyMethod = "close"`), bean adapter ; KDoc expliquant le client propre au module (isolation).
- [ ] T039 [US2] [api] `taxon/pom.xml` : ajouter `gbif-api-kotlin-sdk-jvm` et `kotlinx-serialization-json-jvm` (même précaution de médiation que `observation`).
- [ ] T040 [US2] [api] `taxon/src/test/.../arch/DependencyRuleTests.kt` : déclarer `.outgoing("out.gbif")` ; vérifier qu'aucun `domain`/`workflows` ne dépend de l'adaptateur.
- [ ] T041 [US2] [api] `RegisterTaxonUseCase.kt` : valider `vernacularName` s'il est fourni (non blanc) ; si absent, enrichir le DTO via `GbifVernacularNamePort` **best-effort** (échec → log `warn`, DTO inchangé, jamais bloquant) ; si fourni, aucun appel GBIF.
- [ ] T042 [US2] [api] `GetTaxonUseCase.kt` : exposer le nom FR préféré (sinon premier FR, sinon `null`) dans `TaxonDtoOut.vernacularName`, pour l'unitaire et le batch.
- [ ] T043 [P] [US2] [api] `quiz-api/.../QuizDtos.kt` : `QuizTaxonDtoOut.vernacularName: String?` ; `quiz/.../application/mappers/QuizMappers.kt` : le transmettre depuis `TaxonDtoOut`.
- [ ] T044 [US2] [api] Tests taxon : `VernacularNameTest` (validation), `RegisteredTaxonTest` (round-trip VO), `TaxonPersistenceAdapterArrowContractTest` (migration + insert/read + taxon sans vernaculaire), `RegisterTaxonUseCaseTest` (fourni → pas d'appel ; absent → enrichi ; GBIF en erreur → succès + `null`), `GetTaxonUseCaseTest` (préféré FR), `taxonUseCaseFixtures.kt` mis à jour.
- [ ] T045 [P] [US2] [api] `taxon/src/test/.../adapter/out/gbif/GbifVernacularNameClientAdapterTest.kt` (Ktor MockEngine) : filtre `fra`, `preferred`, plusieurs noms, aucun nom, HTTP 500, clé hors plage.
- [ ] T046 [US2] [api] Tests web et quiz : `TaxonTest` (vernaculaire présent/absent, 400 si blanc), `SearchQuizzesUseCaseTest` (`includeTaxon=true` → `vernacularName` propagé), cas taxon non enregistré → `taxon` nul.
- [ ] T047 [US2] [api] Gate : `mvn -pl taxon -am test` puis `mvn -pl quiz,feed -am test`.

**Checkpoint** : un taxon enregistré porte son nom FR ; le contrat quiz l'expose ; GBIF ne bloque jamais.

---

## Phase 4: C. Seeder éditorial (US3, Priority P1)

**Goal** : un visiteur anonyme voit ≥ 3 quiz `GLOBAL` complets.

- [ ] T050 [US3] [api] Créer `quiz/src/main/kotlin/org/plantaludum/base/quiz/adapter/out/persistence/seeders/EditorialQuizzesSeeder.kt` : `PROD`, `order = 40`, `USER_REGISTERED` + `GLOBAL`, auteur `UUID.nameUUIDFromBytes("plantaludum:editorial-author")`, 3 quiz × 4 espèces issues d'un pool fixe de 8 taxons (avec `vernacularName` FR fourni), `createdAt = 2026-01-01T12:00 + index min`, ids `UUID.nameUUIDFromBytes("quiz:editorial-quizzes:$i")`, `require(speciesPerQuiz >= MIN_SPECIES)`, `up()` tolérant `TaxonAlreadyExistError`, `down()` supprimant exactement les 3 ids.
- [ ] T051 [US3] [api] Vérifier `quiz/src/test/.../arch/DependencyRuleTests.kt` (`seederClassesFollowConvention`) et que la classe reste top-level `…Seeder` dans `..seeders..`.
- [ ] T052 [US3] [api] Créer `server/src/test/kotlin/org/plantaludum/base/server/seeder/EditorialQuizzesSeederTest.kt` via `SeederTestSupport` : `up` → 3 quiz / 12 espèces / tous `GLOBAL`+`USER_REGISTERED` / ≥ 4 espèces / chaque espèce a un taxon enregistré avec `vernacularName` FR non nul / ids déterministes ; `down` → 0 quiz ; `replay` → 3 ; second `up` sans doublon ; taxons laissés en place.
- [ ] T053 [US3] [api] Gate : `mvn -pl quiz,server test`.
- [ ] T054 [US3] [api] Exécuter (Postgres migré requis) `./seed up --type prod --only quiz:editorial-quizzes` puis vérifier sans autorisation `GET /api/v1/quizzes/search?size=5` : `items` non vide, `100 %` `visibility=GLOBAL`, ordre stable ; vérifier `./seed down --type prod --only quiz:editorial-quizzes` puis `replay`.

**Checkpoint** : catalogue anonyme démontrable ; seed idempotent et réversible.

---

## Phase 5: D. SDK (US4, Priority P2) — bloquant pour le mobile

- [ ] T060 [US4] [api] Démarrer l'API puis `sdk/scripts/generate.sh` → régénérer `sdk/specs/api-docs.json` + `sdk/src/commonMain/kotlin/org/plantaludum/api/sdk/{api,model}`.
- [ ] T061 [US4] [api] Relire le diff généré : `QuizSearchPageDtoOut`, `FeedPageDtoOut`, `QuizTaxonDtoOut.vernacularName`, `TaxonDtoIn/Out.vernacularName`; `QuizzesApi.searchQuizzes` et `FeedApi.getFeed` renvoient l'enveloppe ; **aucune** édition manuelle.
- [ ] T062 [US4] [api] Compiler le SDK (`sdk/gradlew build`) puis publier la version **0.2.0** (tag `sdk-v0.2.0` ou `workflow_dispatch` `version=0.2.0`) ; vérifier l'artefact dans GitHub Packages.
- [ ] T063 [US4] [api] Contrôle de dérive : `SKIP_FETCH=1 sdk/scripts/generate.sh` puis `git diff --exit-code sdk/src sdk/specs` → **0** différence. Documenter la commande dans `sdk/README.md`.
- [ ] T064 [US4] [api] Flow-back : consigner la version réellement publiée dans `spec.md`/`plan.md` si elle diffère de 0.2.0, et la déclarer au mobile.

**Checkpoint** : SDK publié, sans dérive, consommable en version déclarée.

---

## Phase 6: Polish & Cross-Cutting

- [ ] T070 [api] `mvn test` depuis `api/` (avant merge).
- [ ] T071 [api] Re-lancer `/speckit.analyze` après flow-back ; aucune divergence critique/élevée.
- [ ] T072 [api] Vérifier le flow-back final : constitution ligne 43 + version, contrat SDK, versions documentées, `docs/archive/pre-speckit/...taxon-module-design.md` explicitement révisé par EXP-01 (document non normatif, aucune édition requise).
- [ ] T073 [api] Commit + push de la branche `feat/exp-01-parcourir-quiz` ; **pas de merge** (décision du lead).

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)** : immédiat.
- **Phase 2 (A, contrat)** : après Setup. Ne dépend d'aucune autre phase ; débloque T018/T019 (tests d'intégration) et T060 (génération SDK).
- **Phase 3 (B, vernaculaire)** : après Setup ; parallélisable avec la Phase 2 sauf T043 (dépend de T032/T042) et T046 (dépend de T018 pour le test d'intégration search).
- **Phase 4 (C, seed)** : dépend de T032/T041 (taxons enregistrables avec vernaculaire) et de T043 pour la carte complète.
- **Phase 5 (D, SDK)** : dépend de **A + B + C** (contrat, vernaculaire, seed visibles dans l'OpenAPI) et d'une API démarrée.
- **Phase 6** : après D.

### Within Each Phase

Contrat/DTO avant contrôleurs avant tests ; domaine avant migration avant persistance avant workflows avant contrat exposé ; seeder après le contrat taxon ; tests écrits avant implémentation quand c'est praticable (TDD recommandé sur le domaine et les workflows).

### Parallel Opportunities

- T011 ∥ T010 ; T013 ∥ T012 ; T017 ∥ T016 ; T030 ∥ T032 ; T034 ∥ T036/T038 ; T043 ∥ T044 ; T045 ∥ T046.
- Phase 2 (fichiers `quiz`/`feed`) et Phase 3 (fichiers `taxon`) ne se croisent qu'en T043/T046 : deux développeurs peuvent avancer en parallèle.

## Coverage (FR → tâches)

| FR | Tâches |
|---|---|
| FR-001, FR-002 | T010, T011, T014, T015 |
| FR-003 | T014, T015, T061 |
| FR-004 | T012, T013, T016, T017, T018 |
| FR-005 | T012, T013 (aucun changement de `PagedResult`), T018 |
| FR-006 | T032, T041, T046 |
| FR-007 | T043, T046 |
| FR-008 | T030, T031, T044 |
| FR-009 | T033, T034, T035, T044 |
| FR-010 | T036, T037, T039, T045 |
| FR-011 | T037, T041, T044 |
| FR-012 | T041, T044, T050 |
| FR-013 | T042, T044 |
| FR-014 | T037, T038, T040 |
| FR-015 | T050, T052 |
| FR-016 | T050, T052 |
| FR-017 | T050, T052, T054 |
| FR-018 | T050, T052 |
| FR-019 | T060, T061 |
| FR-020 | T062, T064 |
| FR-021 | T063 |
| FR-022 | T018, T019 |
| FR-023 | T020, T072 |

## Implementation Strategy

1. **MVP contractuel** : Phase 2 seule rend le mobile capable de paginer (enveloppe annoncée) — livrable et testable sans vernaculaire ni seed.
2. **Vernaculaire** (Phase 3) : complète la carte ; testable indépendamment du seed (taxon enregistré à la main).
3. **Seed** (Phase 4) : rend la démo anonyme possible ; dépend du vernaculaire pour des cartes complètes.
4. **SDK** (Phase 5) : publie le tout ; gate pour le mobile.
5. **Aucun merge** sans `mvn test`, revue de diff, flow-back et `/speckit.analyze` propre.

## Notes

- `MIN_SPECIES = 4` est vérifié à la reconstruction du domaine : un quiz de moins de 4 espèces n'est pas lisible — d'où le `require` du seeder.
- Ne jamais éditer `sdk/specs/api-docs.json` à la main : passer par `generate.sh`.
- T054 et T060/T062 exigent un environnement (Postgres migré, API démarrée, accès GitHub Packages) : à exécuter en implémentation, pas en phase spec.
- Les tâches `[mobile]` (UI, Room, TTL 30 j, LRU, états, i18n) restent dans `mobile/specs/001-parcourir-quiz-disponibles/tasks.md`.

## Flow-back — rattrapage d'enrichissement (2026-11-30)

Branche `feat/enrichment-refresh` (API), non mergée. Elle lève les dettes
d'enrichissement constatées en re-validation EXP-01, sans toucher au contrat
HTTP ni au SDK :

- **V4/V5 (vernaculaire)** : `./enrich vernacular` complète les noms FR manquants
  (22 taxons nommés au lieu de 8 sur la base de dev) ; un top-up asynchrone borné
  (max 3 taxons/requête, single-flight, garde 7 j / 1 h) rafraîchit aussi les
  taxons sans nom au fil des `search`/`feed`, sans retarder la réponse.
- **BUG 5 (attribution/licence)** : `./enrich media` répare les licences connues
  (417 `UNKNOWN` → 1) et la règle « une licence connue n'est jamais dégradée »
  s'applique aux refreshs suivants.
- **Aperçus manquants** : les 16 lignes `quiz_species` sans observation ont une
  observation (plafond 10/taxon), donc une image d'aperçu quand GBIF en a une.
- Aucun changement d'OpenAPI/SDK ; endpoints et DTO mobile inchangés.
- Exploitation : `docs/enrichment.md`. La re-validation mobile doit vider le
  cache Room (entrée taxon fraîche < 30 j servie à la place du payload).

