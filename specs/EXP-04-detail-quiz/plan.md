# Implementation Plan: EXP-04 — Tranche API « Détail d'un quiz » (endpoint dédié, read-through GBIF, PLANT-59)

**Branch**: `feat/exp-04-detail-quiz` (à créer en implement) | **Date**: 2026-12-09 | **Statut**: **Validé à la gate 2 (2026-12-09) — en implémentation** | **Spec**: [spec.md](./spec.md)

**Input**: `specs/EXP-04-detail-quiz/spec.md` (décisions D1..D10 de la revue de spec du 2026-12-09) ; miroir produit `mobile/specs/006-detail-quiz/`.

## Summary

Cinq chantiers, un seul contrat. (1) **Sécurité d'abord** : une règle de lecture `Quiz.isReadableBy` borne `GET /quizzes/{id}` (404 si invisible) — la fuite documentée depuis EXP-02A est fermée avant tout le reste. (2) **Nouvel endpoint dédié** `GET /api/v1/quizzes/{id}/detail`, public et borné, qui compose quiz + taxons + auteur + **3 observations par espèce**. (3) **Read-through GBIF** pour les espèces sans média : un port `ObservationApi.getObservationsForTaxa` (module `observation`) lit le cache puis déclenche, via un scheduler borné et un **limiteur GBIF global**, la récupération de 20 observations **avec média** ; attente bornée (4 s) puis réponse partielle. (4) **PLANT-59** : migration additive (`event_time`, `institution_code`, `source_url`, deux index) + drop de `country` (changeSet séparé), mapping d'ingestion, SDK GBIF 0.2.0, backfill par la passe `./enrich media` existante. (5) OpenAPI + SDK api **0.6.0** régénérés ensemble, publication différée.

`feed` n'est pas modifié. `user`, `taxon` : **aucun changement** (ports existants).

## Technical Context

**Language/Version**: Kotlin 2.3.21 / Java 21, Spring Boot 4, Maven multi-modules (modulith) — voir `api/AGENTS.md`.
**Primary Dependencies**: Spring Data JDBC, Arrow (`Either`/`either {}`), kotlinx-coroutines, springdoc, `gbif-api-kotlin-sdk-jvm` **0.1.2 → 0.2.0**, générateur SDK (`sdk/scripts/generate.sh`).
**Storage**: PostgreSQL 17 ; `observation` (+3 colonnes, −1), `observation_media`, `taxon_media_refresh` (inchangée).
**Testing**: Kotest/AssertK/Testcontainers ; `server/.../web/integration/quiz` (`BaseWebTest`), ArchUnit (`DependencyRuleTests`), `QuizContractDriftTest`, `EnrichCliTest`.
**Constraints**: modules = frontières dures (aucun import d'implémentation inter-modules ; `quiz` n'appelle `observation`/`taxon`/`user` que par leurs `*-api`) ; contrat + SDK régénérés ensemble ; **aucune publication de SDK** sans go explicite ; route jamais ouverte avant d'être bornée.
**Scale/Scope**: modules `quiz-api`, `quiz`, `observation-api`, `observation`, `server` (SecurityConfig, enrich, tests), `sdk/`, `docs/` ; **prérequis externe** : dépôt frère `gbif-api-kotlin-sdk` (0.2.0).

## Constitution Check

| Gate | Statut |
|---|---|
| Chaîne Spec Kit | PASS — specify + revue de spec (D1..D10) ; plan écrit ; tasks à suivre |
| Couches et frontières | PASS — règle de lecture dans le **domaine** `quiz` ; read-through, scheduler et limiteur **dans** `observation` (ports `out`, adaptateurs `adapter.out.async` / `adapter.out.gbif`) ; `quiz` ne voit que `ObservationApi` |
| ArchUnit | PASS sous réserve §H — nouveau paquet `observation.adapter.out.async` à déclarer ; règles existantes inchangées |
| Liquibase | PASS — `observation-3` (additif) et `observation-4` (drop) avec **rollback documenté** ; `docs/liquibase-notes.md` mis à jour |
| Contrat OpenAPI + SDK solidaires | PASS — §G ; additif, **0.6.0**, publication différée |
| Permissions, erreurs précisées | PASS — §A, §D ; 404 non révélateur |
| Tests | PASS — §H, Gates |
| Périmètre MVP | PASS — aucune relation nouvelle ; le disjoncteur/limiteur sont des protections, pas des fonctionnalités |

## Couverture des FR

| FR | Comment | § |
|---|---|---|
| FR-001 règle de lecture | `Quiz.isReadableBy`, `friendIdsNeededFor` extrait | A |
| FR-002 fuite fermée | `GetQuizWithIdQuery.callerId`, `GetQuizUseCase` | A |
| FR-003 / FR-004 endpoint + DTO | `GetQuizDetailUseCase`, contrôleur, `SecurityConfig` | B, D |
| FR-005 sélection 3 observations | `selectForDisplay` (domaine `observation`) | C |
| FR-006 read-through | `GetObservationsForTaxaUseCase` + `RefreshTaxonMediaUseCase` (`fetchTarget`) | C |
| FR-007 taxons enregistrés seulement | `fetchableTaxonIds` calculé par `quiz` | B, C |
| FR-008 batch / limiteur / disjoncteur | `PacedGbifOccurrenceClient`, `MediaFillScheduler` | C |
| FR-009 mapping PLANT-59 | adapter GBIF, domaine | E |
| FR-010 schéma + rollback | `observation-3`, `observation-4` | E |
| FR-011 média-only verrouillé | garde `saveAll` **et** `refreshAll` (exception `id 201`) + compteur `status` | F |
| FR-012 backfill | `RefreshTaxonMediaUseCase` (détail), cible D, `--force` unique | F |
| FR-013 SDK GBIF 0.2.0 | prérequis externe | E.0 |
| FR-014 SDK api 0.6.0 | régénération + README | G |
| FR-015 best-effort | `GetQuizDetailUseCase` | B |

## Project Structure

```text
specs/EXP-04-detail-quiz/ : spec.md, plan.md (ce fichier) ; tasks.md à écrire en phase tasks

quiz-api/src/main/kotlin/org/plantaludum/base/quiz/application/port/in/
├── QuizApi.kt                  # GetQuizWithIdQuery(+callerId) ; GetQuizDetailQuery ; QuizDetailRetrievedEvent ; getQuizDetail
└── QuizDtos.kt                 # QuizDetailDtoOut, QuizDetailSpeciesDtoOut
observation-api/src/main/kotlin/org/plantaludum/base/observation/application/port/in/
├── ObservationApi.kt           # getObservationsForTaxa ; GetObservationsForTaxaQuery ; ObservationsForTaxaRetrievedEvent ;
│                               # RefreshTaxonMediaCommand(+fetchTarget,+fetchPages) ; TaxonMediaRefreshedEvent(+occurrencesDetailUpdated)
└── ObservationDtos.kt          # ObservationsAvailability, SpeciesObservationDtoOut, SpeciesImageDtoOut, TaxonObservationsDto

quiz/src/main/kotlin/org/plantaludum/base/quiz/
├── domain/Quiz.kt                                   # + isReadableBy (isVisibleTo inchangée)
├── application/workflows/FriendIds.kt               # + friendIdsNeededFor (extrait de LikeQuizUseCase)
├── application/workflows/GetQuizUseCase.kt          # scoping (FR-002)
├── application/workflows/GetQuizDetailUseCase.kt    # NOUVEAU
├── application/mappers/QuizDetailMappers.kt         # NOUVEAU
├── config/QuizApiConfig.kt                          # câblage
└── adapter/in/web/{V1QuizPaths,api/v1/QuizController}.kt   # GET_QUIZ_DETAIL ; getById passe user?.id

observation/src/main/kotlin/org/plantaludum/base/observation/
├── domain/{Observation,GbifReference,Location}.kt   # +eventTime, +institutionCode/+sourceUrl, −country ; ObservationSelection.kt (NOUVEAU)
├── application/port/out/{FindObservationPort,ObservationEventPort}.kt   # +findByTaxonIds, +findByIds ; saveAll/refreshAll rejettent « sans média »
├── application/port/out/MediaFillPort.kt            # NOUVEAU
├── application/workflows/{GetObservationsForTaxaUseCase (NOUVEAU),RefreshTaxonMediaUseCase,GbifPagination}.kt
├── application/mappers/ObservationMappers.kt        # NOUVEAU (domaine → SpeciesObservationDtoOut)
├── adapter/out/gbif/{GbifOccurrenceClientAdapter,PacedGbifOccurrenceClient (NOUVEAU)}.kt
├── adapter/out/async/MediaFillScheduler.kt          # NOUVEAU
├── adapter/out/persistence/{ObservationEntity,ObservationRepository,ObservationPersistenceAdapter}.kt
├── adapter/out/module/LocalObservationApi.kt
└── config/{ObservationApiConfig,ObservationEnrichmentProperties}.kt ; resources/db/changelog/observation/db.changelog-observation.yaml
server/src/main/kotlin/…/config/SecurityConfig.kt ; …/enrich/{EnrichmentTargets,EnrichCommand}.kt ; resources/application.yml
server/src/test/…/web/integration/quiz/QuizDetailTest.kt                      # NOUVEAU
sdk/specs/api-docs.json, sdk/src/**, sdk/README.md ; docs/{roles-and-permissions,enrichment,liquibase-notes}.md ; pom.xml (gbif sdk 0.2.0)
```

## Design

### A. Visibilité de lecture et fuite fermée (FR-001, FR-002) — **livrable en premier, indépendant**

1. `domain/Quiz.kt` : `internal fun Quiz.isReadableBy(callerId: String?, friendIds: Set<String>): Boolean`, `when` **exhaustif** sur le type scellé :
   - `EditorialQuiz` → `true` ;
   - `UserRegisteredQuiz` → `visibility == GLOBAL || (callerId != null && (author.value == callerId || (visibility == FRIEND && author.value in friendIds)))` ;
   - `SystemGeneratedQuiz` → `callerId != null && assignedTo.value == callerId`.
   `isVisibleTo` (like) est **conservée telle quelle** : le like ne s'ouvre pas au `SYSTEM_GENERATED` (hors périmètre) — la différence est écrite en KDoc des deux fonctions.
2. `FriendIds.kt` : `friendIdsNeededFor(friendshipApi, quiz, callerId)` extrait de `LikeQuizUseCase` (corps identique : amis résolus **seulement** pour un `FRIEND` d'un autre auteur ; échec ⇒ erreur, jamais de repli permissif) ; `LikeQuizUseCase` l'appelle (refactor sans changement de comportement, tests like existants verts).
3. `GetQuizWithIdQuery(quizId, callerId: String? = null)` ; `GetQuizUseCase` reçoit `friendshipApi` ; `LoadQuizStep` → `isReadableBy` sinon `DomainError(QUIZ_NOT_FOUND_CODE, "No quiz found for id …")` (**même message** qu'un id inconnu). `QuizApiConfig` câble `friendshipApi` ; `QuizController.getById` passe `user?.id` (paramètre `@CurrentUser user: AuthenticatedUser?`) ; annotation `@ApiResponse(404)` précisée (« unknown **or not visible** »).
4. `SecurityConfig` : `GET /api/v1/quizzes/{id}` **inchangé** (auth-only) ; le commentaire l. 41 est réécrit (« bounded since EXP-04 ; still auth-only: no consumer needs it anonymously, the detail endpoint is the public read »).

### B. Endpoint dédié et use case de détail (FR-003, FR-004, FR-007, FR-015)

1. **Contrat** (`quiz-api`) : `GetQuizDetailQuery(quizId, callerId: String?)` ; `QuizDetailRetrievedEvent(detail)` ; `QuizApi.getQuizDetail` (+ `LocalQuizApi`). DTO :
   - `QuizDetailDtoOut(id, name, type: QuizType, visibility: String, authorName: String?, createdAt, species: List<QuizDetailSpeciesDtoOut>)` ;
   - `QuizDetailSpeciesDtoOut(taxonId, scientificName: String?, vernacularName: String?, observationsStatus: ObservationsAvailability, observations: List<SpeciesObservationDtoOut>)` ;
   - `ObservationsAvailability { READY, PENDING, UNAVAILABLE }` et `SpeciesObservationDtoOut`/`SpeciesImageDtoOut` dans **`observation-api`** (précédent : `quiz-api` embarque déjà `MediaDtoOut`). Tous annotés `@Schema` (descriptions, `nullable`, exemples). **Pas** de `sourceUrl`, pas d'ids `author`/`assignedTo`.
2. **Route** : `V1QuizPaths.GET_QUIZ_DETAIL = "$V1/quizzes/{id}/detail"` ; `QuizController.getDetail(@CurrentUser user: AuthenticatedUser?, @PathVariable id)` — `operationId = "getQuizDetail"`, `@ApiResponse` 200 / 404 / 5xx (erreur applicative, ex. résolution des amis). `SecurityConfig` : `.requestMatchers(HttpMethod.GET, "/api/v1/quizzes/*/detail").permitAll()` **avant** `/api/**` ; **commité avec** le use case borné et `QuizDetailTest` (jamais ouvert avant d'être borné).
3. **`GetQuizDetailUseCase`** (workflow `useCase { … }` comme `GetQuizUseCase`, décoration hors workflow comme `SearchQuizzesUseCase`) :
   1. `findQuizPort.findById` → absent ⇒ 404 ;
   2. `friendIdsNeededFor` puis `isReadableBy` ⇒ 404 sinon (erreurs bloquantes : chargement, amis) ;
   3. **taxons** : `taxonApi.getTaxaWithIds(distinct taxonIds)` → noms ; l'ensemble des clés renvoyées = **`fetchableTaxonIds`** (FR-007) ; échec du port ⇒ noms `null` **et `fetchableTaxonIds = ∅`** (fermé par défaut vis-à-vis de GBIF) ;
   4. **auteur** : `userProfileApi.getUsernames` pour un `UserRegisteredQuiz` seulement (best-effort) ;
   5. **observations** : `observationApi.getObservationsForTaxa(GetObservationsForTaxaQuery(taxonIds, fetchableTaxonIds, pinned = species→observationIds, perTaxon = 3))` ; échec ⇒ tout `UNAVAILABLE` ;
   6. mapper → `QuizDetailDtoOut` (espèces dans l'ordre du quiz, taxon absent ⇒ noms `null`).

### C. Module `observation` : lecture, read-through, batch (FR-005, FR-006, FR-008)

1. **Port publié** : `ObservationApi.getObservationsForTaxa(query): Either<ApplicationError, ObservationsForTaxaRetrievedEvent>`. `GetObservationsForTaxaQuery(taxonIds: List<Long>, fetchableTaxonIds: Set<Long> = emptySet(), pinned: Map<Long, List<Long>> = emptyMap(), perTaxon: Int = 3)`. Événement : `Map<Long, TaxonObservationsDto(status, observations)>` — **une entrée par taxon demandé**. KDoc : lecture + remplissage **gardé** ; contraste explicite avec `getPreviewImagesForTaxa` (cache-only) et `getImagesForTaxon` (non gardé, inchangé).
2. **Sélection pure** (`domain/ObservationSelection.kt`, `internal fun selectForDisplay(pinnedIds: List<Long>, cached: List<Observation>, limit: Int): List<Observation>`) : épinglées d'abord (dans l'ordre fourni ; doivent appartenir au taxon et avoir ≥ 1 image réutilisable, sinon omises), puis cache par `id` **croissant** (stabilité), dédoublonné, plafonné à `limit`. Une observation ⇒ **une** image (la première `isReusableImage()` par id de média).
3. **Ports `out`** : `FindObservationPort.findByTaxonIds(Collection<Long>)` (`ObservationRepository.findByTaxonIdIn`, **une** requête) et `findByIds(Collection<Long>)` (`findAllById`).
4. **`GetObservationsForTaxaUseCase`** :
   1. lecture batch (cache + épinglées) → sélection par taxon ;
   2. `needFill = fetchable ∩ {taxon : sélection.size < topUpBelow}` (défaut 1), **tronqué à `maxTaxaPerRequest` (10)** — l'excédent est `PENDING` sans ticket (le re-sondage du client le reprendra) ;
   3. `tickets = mediaFillPort.request(needFill)` ; `withTimeoutOrNull(waitBudget) { tickets.awaitAll() }` — l'expiration **n'annule pas** les remplissages (les `Deferred` appartiennent au scheduler) ;
   4. relecture des seuls taxons dont le ticket est terminé ; **statuts** : sélection non vide ⇒ `READY` ; vide + ticket non terminé (ou excédent) ⇒ `PENDING` ; sinon `UNAVAILABLE` (garde `SKIPPED_RECENT_ATTEMPT`, `NOTHING_AT_SOURCE`, `FAILED`, disjoncteur ouvert, taxon non remplissable).
5. **`MediaFillPort`** (`application.port.out`) : `fun request(taxonIds: List<Long>): Map<Long, Deferred<MediaFillResult>>` ; `MediaFillResult` scellé (`Filled`, `Skipped`, `Failed`). **`MediaFillScheduler`** (`adapter.out.async`, calqué sur `VernacularNameTopUpAdapter`) :
   - scope propre `SupervisorJob + Dispatchers.IO.limitedParallelism(1)` (concurrence **1**), fermé avec le contexte (`AutoCloseable`) ;
   - **single-flight** : `ConcurrentHashMap<Long, Deferred<MediaFillResult>>` ; un taxon en vol renvoie le même `Deferred` ;
   - **file bornée** (50) : au-delà ⇒ `Skipped` immédiat ;
   - exécute `RefreshTaxonMediaUseCase.execute(RefreshTaxonMediaCommand(taxonId, force = false, maxNewObservations = topUpTarget, fetchTarget = topUpTarget, fetchPages = 2))` — **la garde s'applique** ; jamais `force` ;
   - **disjoncteur** : 3 `FAILED` consécutifs ⇒ ouvert `breakerCooldown` (60 s) ; ouvert ⇒ `Skipped` sans appel ; un succès le referme ;
   - toute exception capturée → `Failed` (journalisée, jamais propagée).
6. **Limiteur GBIF global** — `PacedGbifOccurrenceClient(delegate: GbifOccurrenceClientPort, minInterval, clock)` (décorateur dans `adapter.out.gbif`, câblé dans `GbifClientConfig`) : `Mutex` + horodatage du dernier appel ⇒ **un appel GBIF à la fois, espacés d'au moins `gbif-min-interval` (350 ms)**, pour **tous** les chemins serveur (read-through, top-up `getImagesForTaxon`, endpoint admin). La CLI conserve son `--pause-ms`. Choix d'un limiteur plutôt qu'un appel **multi-`taxonKey`** : la recherche multi-`taxonKey` ne garantit aucun quota par taxon (une espèce commune écraserait les autres dans les `limit` résultats) — rejeté (C-A3).
7. **`RefreshTaxonMediaUseCase`** : `RefreshTaxonMediaCommand` gagne `fetchTarget: Int? = null` et `fetchPages: Int? = null` (défauts = comportement actuel : 300 / 3) ; `GbifPagination.fetchObservationsPaged` reçoit `maxPages` du command. Le chemin de lecture demande **20** résultats, **≤ 2 pages** ⇒ 1 appel GBIF dans le cas nominal.
8. **Configuration** `observation.enrichment.detail.*` (`ObservationEnrichmentProperties.DetailProperties`, défauts reproduits dans `application.yml`) : `enabled` (true), `top-up-target` (20), `top-up-below` (1), `wait-budget` (4 s), `gbif-min-interval` (350 ms), `max-taxa-per-request` (10), `max-queue` (50), `breaker-failures` (3), `breaker-cooldown` (60 s). `enabled=false` ⇒ lecture cache seule (statuts `READY`/`UNAVAILABLE`).

### D. Sécurité et robustesse du chemin public

- Aucun id inconnu n'atteint GBIF (FR-007) ; la garde `taxon_media_refresh` borne le débit **par taxon**, le scheduler **par processus**, le limiteur **par appel**, le disjoncteur **en cas de panne**. Pire cas anonyme : un quiz de 10 espèces froides ⇒ 10 appels GBIF espacés (~4-6 s) **une seule fois** (30 j), puis 0.
- Un détail demandé par un anonyme sur un quiz `GLOBAL` déclenche donc un effet de bord (écriture cache) : assumé (C-A1) ; l'attaque par énumération de ids est neutralisée par FR-007 + garde.
- Réponse 404 identique pour inconnu/invisible ; pas d'ids d'auteur/destinataire dans le DTO.

### E. PLANT-59 : schéma, domaine, ingestion (FR-009, FR-010, FR-013)

0. **Prérequis externe — dépôt `gbif-api-kotlin-sdk`** : **six** champs nullable `eventTime`, `institutionCode`, `locality`, `verbatimLocality`, `stateProvince`, `occurrenceID` dans `Occurrence` (KDoc « présents dans la réponse réelle, absents de la spec officielle », précédent `GbifDateInterval`), test de désérialisation sur la fixture réelle du 2026-12-09 (iNaturalist `5153030374` + record IFN), version **0.2.0**. Développement api contre `publishToMavenLocal` ; **aucune publication GitHub Packages dans cette phase** — elle conditionne le build hors machine de dev (CI) et reste un **go explicite** du lead/utilisateur (voir Risques).
1. **Liquibase** (`db.changelog-observation.yaml`) :
   - `observation-3-occurrence-detail` : `addColumn event_time TIME`, `institution_code TEXT`, `source_url TEXT` ; `createIndex idx_observation_taxon_id (taxon_id)` et `idx_observation_media_observation_id (observation_id)` ; **rollback** : `dropIndex` ×2, `dropColumn` ×3.
   - `observation-4-drop-observation-country` : `dropColumn country` ; **rollback** : `addColumn country TEXT` (nullable ; valeurs **non restaurées**, re-créables par `./enrich media --force`). Deux changeSets pour pouvoir redescendre/redéployer indépendamment l'additif et le destructif.
   - ⚠️ ordre de déploiement : l'API **précédente** écrit `country` ; le drop casse donc l'ingestion de l'ancienne version. Monolithe mono-instance : déployer le nouveau code **avec** la migration (Liquibase au démarrage) ; rollback = `rollbackCount 1` **puis** redéploiement de l'ancien code. Consigné dans `docs/liquibase-notes.md`.
2. **Domaine** : `ObservationFields.eventTime: LocalTime?` ; `GbifReference.of(gbifId, datasetKey, institutionCode?, sourceUrl?)` ; `Location` **perd `country`** ; `Observation.withOccurrenceDetail(from)` (copie eventTime/locality/institution/sourceUrl d'une observation fraîche, identité préservée). `ObservationEntity`/`toDomain`/`toEntity` suivent (suppression de `country`).
3. **Adapter GBIF** (`toObservation`) : `eventTime` ← `Occurrence.eventTime` (parse `HH:mm:ss[±hh:mm]` → `LocalTime`, **décalage retiré** = heure locale du lieu), à défaut l'heure de `eventDate.from` s'il est un datetime ; `locality` ← `locality` > `verbatimLocality` > `stateProvince` (premier non-vide, `trim`) ; `institutionCode` ; `sourceUrl` ← `references` puis `occurrenceID` **si `http(s)://`**. `LocalDate.now()` pour date absente : **non touché** (signalé Linear).
4. `ObservationController` (endpoint admin d'ingestion) : contrat inchangé.

### F. Média-only verrouillé et backfill (FR-011, FR-012)

1. **Garde média (`saveAll` et `refreshAll`)** (`ObservationPersistenceAdapter`) : toute observation sans `hasUsableMedia()` ⇒ `WorkflowValidationError` (aucune écriture partielle ; test). `refreshAll` est couvert par la même garde : une réécriture qui laisserait une observation existante sans média est rejetée. **Exception documentée** : `id 201` (licence `ALL_RIGHTS_RESERVED`) est conservée telle quelle et n'est jamais rejetée. Les couches 1-3 existantes sont citées en KDoc et **couvertes par tests de caractérisation** (`mediaType=StillImage` transmis ; `toObservation` null sans image).
2. **Refresh C/D** : `applyRefresh` compare `old` et `incoming` sur les 4 champs ; si différents ⇒ `refreshAll(old.withMedia(merged).withOccurrenceDetail(incoming))` ; **non-dégradation** : une valeur déjà connue n'est jamais effacée par une absence (`null`) dans la réponse fraîche, comme pour les licences. `TaxonMediaRefreshedEvent.occurrencesDetailUpdated` (défaut 0) ; sortie CLI mise à jour.
3. **`EnrichmentTargets`** : `mediaTargets()` = A ∪ C ∪ **D** (`observation` dont `event_time`, `locality`, `institution_code`, `source_url` sont **tous** `NULL`) ; `status()` + `observations_without_detail` et `observations_without_displayable_media` ; `EnrichCliTest` étendu.
4. **Exécution unique** après migration : `./enrich status` (avant) → `./enrich media --force` (≈ 39 taxons × ≤ 3 appels × 350 ms) → `./enrich status` (après) ; résultat consigné dans `docs/enrichment.md` (tableau avant/après, motif 2026-11-30). Ré-exécution idempotente (aucune ligne réécrite).
5. `id 201` : non supprimée (point ouvert) ; le compteur la rend visible.

### G. OpenAPI + SDK 0.6.0 (FR-014)

1. Baseline : `git status --porcelain sdk/` vide ; régénération sur `main` ⇒ diff vide (leçon EXP-02B).
2. Sur la branche : `mvn -DskipTests install`, API relancée, `sdk/scripts/generate.sh` (`API_DOCS_URL` selon le port). **Diff attendu uniquement** : opération `getQuizDetail`, modèles `QuizDetailDtoOut`, `QuizDetailSpeciesDtoOut`, `ObservationsAvailability`, `SpeciesObservationDtoOut`, `SpeciesImageDtoOut`, description/404 de `getQuiz`. **Aucun modèle existant modifié** ; vérifier `servers[0].url`.
3. `QuizContractDriftTest` : snapshot régénéré **dans le même commit** ; assertions : `getQuizDetail` sans paramètre, `observationsStatus` à 3 valeurs, **absence de `sourceUrl`**.
4. `sdk/README.md` : section « 0.6.0 — additive (EXP-04) », avertissement « non publié, différé jusqu'à la mise en production ». **Aucun bump manuel** de `sdk/build.gradle.kts`, **aucun** `release.sh` ici ; le mobile consomme via `includeBuild`.

### H. Tests

| Niveau | Fichier | Cas |
|---|---|---|
| Domaine `quiz` | `QuizReadabilityTest` | matrice type × visibilité × (anonyme, auteur, ami, tiers, destinataire) ; `isVisibleTo` inchangée |
| Use case `quiz` | `GetQuizUseCaseTest` (adapté), `GetQuizDetailUseCaseTest` | 404 identique inconnu/invisible ; amis résolus seulement pour `FRIEND` d'un autre ; échec amis ⇒ 5xx ; taxon KO ⇒ noms `null` **et fetchable = ∅** ; observation KO ⇒ `UNAVAILABLE` ; auteur seulement USER_REGISTERED ; ordre des espèces |
| Domaine `observation` | `ObservationSelectionTest` | épinglées d'abord, omises si autre taxon/sans image ; ordre par `id` stable ; plafond 3 ; une image par observation |
| Adapter GBIF | `GbifOccurrenceClientAdapterTest` | fixtures réelles (iNaturalist, IFN, sparse) : heure sans décalage, précédence `locality`, `sourceUrl` http-only, rejet sans image ; paramètres `mediaType=StillImage`/licences |
| Limiteur | `PacedGbifOccurrenceClientTest` (temps virtuel) | ≥ 350 ms entre deux appels ; concurrence 1 ; erreur propagée |
| Scheduler | `MediaFillSchedulerTest` | single-flight (10 demandes ⇒ 1 exécution) ; file pleine ⇒ `Skipped` ; disjoncteur (3 échecs ⇒ ouvert ⇒ referme) ; poursuite après annulation de l'appelant ; garde respectée (jamais `force`) |
| Use case `observation` | `GetObservationsForTaxaUseCaseTest` | `READY` direct sans GBIF ; fill dans le budget ⇒ `READY` ; budget dépassé ⇒ `PENDING` puis `READY` au 2ᵉ appel ; garde ⇒ `UNAVAILABLE` sans appel ; non remplissable ⇒ jamais de fill ; excédent > 10 ⇒ `PENDING` |
| Use case `observation` | `RefreshTaxonMediaUseCaseTest` | `fetchTarget`/`fetchPages` relayés ; mise à jour des 4 champs d'occurrence ; non-dégradation ; idempotence ; `occurrencesDetailUpdated` |
| Persistance (Testcontainers) | `ObservationPersistenceAdapter…Test` | aller-retour des nouveaux champs ; plus de `country` ; `saveAll` **et** `refreshAll` rejettent « sans média » (exception `id 201`) ; `findByTaxonIds`/`findByIds` |
| Migration | test Liquibase (modèle des tests de migration existants, cf. `docs/liquibase-notes.md`) | `observation-3` et `-4` montent et **redescendent** (`rollbackCount 2`) |
| **Web (premier du détail)** | `server/.../quiz/QuizDetailTest` | anonyme 200 `GLOBAL` ; 404 `PRIVATE`/`UNLISTED`/`SYSTEM_GENERATED` d'un tiers ; auteur, `FRIEND` avant/après acceptation, destinataire ; `GET /quizzes/{id}` : 401 anonyme, 404 invisible, 200 inchangé ; forme du DTO (pas de `sourceUrl`/ids) ; GBIF **stubbé** (bean de test du port) : espèce froide ⇒ `READY` ou `PENDING` puis `READY`, taxon non enregistré ⇒ 0 appel |
| CLI | `EnrichCliTest` | cible D, compteurs `status` |
| Contrat | `QuizContractDriftTest` | §G.3 |
| Archi | `DependencyRuleTests` (`quiz`, `observation`, `*-api`) | verts ; `observation.adapter.out.async` ajouté aux règles de couches si elles énumèrent les paquets ; `quiz` n'importe aucun type d'implémentation d'`observation` |

## Rollback et risques

| Risque | Mitigation |
|---|---|
| Fuite de visibilité résiduelle | §A en tête ; `QuizDetailTest` + `getById` testés **avant** l'ouverture de la route |
| Drop de `country` casse l'ancienne API | deux changeSets ; déployer code + migration ensemble ; rollback documenté (valeurs non restaurées) |
| GBIF bloque notre IP | limiteur 350 ms, concurrence 1, scheduler borné, garde 30 j/1 h, disjoncteur, 20 résultats/appel, jamais d'id non enregistré |
| Latence du détail à froid | attente **bornée** 4 s ; réponse partielle `PENDING` ; remplissage poursuivi ; re-sondage client |
| Le détail fait écrire la base sur lecture publique | assumé (C-A1), borné par la garde ; `enabled=false` coupe le read-through |
| Ids factices 1..4 = règnes GBIF | FR-007 (fermé par défaut) ; test web ; consigné pour les seeders |
| SDK GBIF 0.2.0 non publié ⇒ CI api rouge | **go de publication explicite** requis avant merge ; en attendant `mavenLocal` (dev). Non fait par cette phase |
| Ordre des images instable | tri par `id` ; test de stabilité |
| Dérive sparse GBIF (heure/lieu absents) | `NULL` accepté partout ; mobile masque la rangée |
| Taille du cache (20/taxon à la demande vs 10) | plafond distinct du chemin de lecture ; surveillé via `status` ; réglable |
| Re-sondage client en boucle | 3 relances max côté mobile (spec 006), endpoint idempotent et cache-only hors remplissage |

Rollback code : revert (l'endpoint est additif) ; schéma : `rollbackCount 2` **puis** ancien code ; un SDK publié ne se dépublie pas (non publié ici).

## Gates

1. Par lot : `mvn -pl quiz -am test`, `mvn -pl observation -am test` ; `mvn -pl server -am test` pour `QuizDetailTest`, `EnrichCliTest` et la migration ; `mvn -pl feed -am test` (non-régression du contrat de module).
2. Fin de tranche : `mvn clean test` depuis `api/` (cache `kotlin-ic` trompeur).
3. `./gradlew build` dans `sdk/` après régénération ; `./gradlew test` dans `gbif-api-kotlin-sdk/`.
4. Vérification manuelle : `./enrich status` avant/après ; `curl` du détail (anonyme, quiz froid) ; `EXPLAIN` de `findByTaxonIdIn` avec l'index.

## Stratégie de branches et commits

Branche `feat/exp-04-detail-quiz`. Commits (un par lot vert, `git add` par chemins explicites ; `.specify/presets/` et `.specify/workflows/.cache/` jamais indexés ; **aucun commit en phase plan**) :
1. `fix(quiz): bound quiz reads by visibility` (§A, test web de `getById`) ;
2. `feat(observation): store occurrence time, locality, institution and source url` (§E, après SDK GBIF local) ;
3. `feat(observation): guard observations without displayable media` (§F.1) ;
4. `feat(observation): fill missing taxon media on demand through a paced scheduler` (§C) ;
5. `feat(quiz): add the quiz detail endpoint` (§B, SecurityConfig, OpenAPI + SDK **ensemble**, drift test) ;
6. `feat(enrich): backfill occurrence details` (§F.2-3) ;
7. `docs(exp-04): …` (roles, enrichment, liquibase, README SDK, flow-back).

## Ordre d'exécution

1. §A + tests + test web de `getById` (livrable seul — ferme la fuite).
2. SDK GBIF 0.2.0 (dépôt frère, local) → §E → §F.1.
3. §C (limiteur → scheduler → use case → port).
4. §B (use case, DTO, route + SecurityConfig **dans le même lot** que `QuizDetailTest`) → §G.
5. §F.2-5 : backfill (une exécution), docs.
6. Flow-back : `specs/EXP-02A` (dette éteinte), `EXP-05`, `docs/*`, `SecurityConfig` (commentaire).
7. Merge ; **publications (SDK GBIF 0.2.0, SDK api 0.6.0) = go explicite ultérieur**.

## Choix contestables — **à valider en revue de plan**

- **C-A1 — Remplissage GBIF hybride** (attente bornée 4 s puis réponse partielle `PENDING`, travail poursuivi en arrière-plan). *Trade-off* : **synchrone pur** = écran toujours complet mais latence = k × (RTT GBIF + 350 ms) (3 espèces froides ≈ 3-4 s, 10 ≈ 10 s) et un client qui annule perd le travail s'il est lié à la requête ; **asynchrone pur** = réponse instantanée mais le premier affichage d'un quiz froid est toujours partiel ; **hybride** retenu : cas courant (cache chaud) = 0 latence, cas froid typique complet, pire cas borné et complété au re-sondage.
- **C-A2 — Sort de `GET /quizzes/{id}`** : **conservé, borné (404), auth-only, non déprécié**, plutôt que déprécié ou supprimé. Aucun consommateur mobile ; surface minimale (pas d'ouverture anonyme) ; la dépréciation est une décision de contrat sans bénéfice immédiat (réversible plus tard par un simple `deprecated = true`).
- **C-A3 — Limiteur global + file par taxon** plutôt qu'**un seul appel GBIF multi-`taxonKey`** (pas de quota par taxon : une espèce populaire écraserait les autres).
- **C-A4 — GBIF seulement pour les taxons enregistrés** (réponse de `taxonApi`), fermé par défaut si ce port échoue.
- **C-A5 — Règle de lecture distincte de celle du like** (`SYSTEM_GENERATED` au destinataire) plutôt que d'élargir `isVisibleTo`.
- **C-A6 — `top-up-below = 1`** (littéral de la note) ; 3 = « toujours compléter à 3 », une propriété.
- **C-A7 — 3 observations = 3 images** (une image par observation, chaque image a son panneau).
- **C-A8 — Heure locale sans décalage** (`TIME`), car l'affichage est « l'heure à laquelle la plante a été vue sur place ».
- **C-A9 — Autorisation dans la couche application** (comme le like) et non dans l'adapter SQL : un seul quiz, pas de duplication du prédicat SQL de recherche.
