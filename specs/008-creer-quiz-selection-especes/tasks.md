# Tasks: 008-creer-quiz-selection-especes — Tranche API « Rechercher des taxons » + plafond `MAX_SPECIES`

**Input**: Design documents from `specs/008-creer-quiz-selection-especes/`

**Prerequisites**: `spec.md` (**Approved**, Q1..Q8 du 2026-12-12), `plan.md` (**approuvé le 2026-12-12**, t2/t6/t8 verrouillées), `checklists/requirements.md` (phase checklist du 2026-12-12 ; **B-1 bloquant tranché**, constats A-1..A-14).

**Feature**: tranche `api` de l'épic « Créer un Quiz » (Linear **PLANT-35** ; PLANT-63 est purement mobile). Deux livraisons serveur, **aucune migration** : (1) la lecture `GET /api/v1/taxons/search` dans le contexte `taxon` — `q` (≥ 2), `page`/`size`, `excludeTaxonIds`, matching canonique + vernaculaire préféré FR (ILIKE + `plantaludum_unaccent`), tri canonique asc, page avec ≤ 3 `MediaDtoOut` du **cache** observation, **aucun GBIF in-request** ; (2) le plafond `MAX_SPECIES = 10` du domaine `quiz` (`400` au-delà), évolution assumée du contrat épinglé par 007. Puis régénération OpenAPI + SDK **0.7.0**, consommé en `includeBuild`, **aucune release GitHub**.

**Tests**: `SearchTaxaUseCaseTest` (workflow), `TaxonPersistenceAdapterArrowContractTest` (adapter + `TestPersistenceConfig`), tests du nouveau use case observation, ArchUnit `taxon`/`observation`, `TaxonSearchTest` (server, Testcontainers), `CreateQuizUseCaseTest` étendu et `QuizCreateTest` étendu.

**Repo tag**: chaque tâche porte `[api]` ; les tâches mobiles (**T432–T447**) vivent dans `mobile/specs/008-creer-quiz-selection-especes/tasks.md`.

**Numérotation**: dernier ID réellement utilisé : **T415** (mobile 007). Cette tranche occupe **T416–T431** côté api, **T432–T447** côté mobile ; **T384–T399 restent libres** (jamais utilisés). Aucun ID réutilisé.

## Format: `[ID] [P?] [Story?] [api] Description`

- **[P]**: parallélisable (fichiers différents, pas de dépendance bloquante)
- **[Story]**: US1 (trouver des espèces par nom), US2 (servir les cartes : médias ≤ 3), US3 (accès authentifié)
- **Chemins**: relatifs à `api/`
- Les cases restent **non cochées** : cette phase `tasks` n'écrit ni code, ni test, ni branche, ni commit.

## Arbitrage B-1 (décidé par le lead — non re-discuté)

**`TaxonSearchDtoOut` et `TaxonSearchPageDtoOut` vivent dans le module `taxon`**, dans `taxon/.../application/port/in/TaxonSearchDtos.kt` (le workflow les produit, l'adapter web les sert — même direction que `RegisterTaxonResponse`, DTO web du module), pas dans `taxon-api`. `taxon-api` reste **intact**, aucune arête Maven nouvelle. Précédent au code : `quiz` héberge `SearchQuizzesUseCase` et ses mappers qui référencent `MediaDtoOut` d'`observation-api` alors que `quiz-api` reste propre ; `taxon` dépend déjà d'`observation-api` (`ObservationIngestionAdapter`). Conséquence : le contrat web est servi par le module, l'OpenAPI se génère normalement (springdoc scanne le contrôleur), et le seul port `TaxonApi` reste inchangé (**t8=A**).

## Corrections de SQL imposées par la checklist

| Constat | Correction appliquée |
|---|---|
| **A-1** | Le code de langue du vernaculaire est **`fra`** (et non `fr`) : `VernacularName.FRENCH = "fra"`, écrit par `EnrichmentTargets` et `TaxonPersistenceAdapter`. Le SQL du plan est corrigé en `v.language = 'fra'` (T422). |
| **A-2** | Pas de `SELECT DISTINCT t.* … ORDER BY lower(...)`. Le SQL utilise `EXISTS (SELECT 1 FROM taxon_vernacular_name …)` dans le `OR`, **aucun `DISTINCT`**, `ORDER BY lower(t.scientific_name_canonical), t.id`, `COUNT(*)` sur le même `WHERE` (T422). |

## Couverture FR → tâches

| FR | Tâches |
|---|---|
| FR-001 (endpoint, `q`, `page`/`size`, `excludeTaxonIds`, 400/401, `operationId`) | T421, T424, T425, T427 |
| FR-002 (matching canonique + vernaculaire `fra`, casse/accents, tri stable) | T422, T426, T427 |
| FR-003 (`TaxonSearchDtoOut`, `media` ≤ 3 du cache uniquement) | T418, T419, T424, T427 |
| FR-004 (tests web, unitaires, adapter, ArchUnit) | T420, T426, T427 |
| FR-005 (OpenAPI + SDK 0.7.0 ensemble, `includeBuild`, pas de release) | T430 |
| FR-006 (architecture : ports, `taxon → observation-api` préexistante, Arrow, ArchUnit) | T418, T419, T421, T423, T426 |
| FR-007 (`docs/roles-and-permissions.md`) | T429 |
| FR-008 (invariants : 007, `GET /taxons/{id}`, laxisme `taxonId`, `MIN_SPECIES`, aucune migration) | T422, T425, T427, T428, T431 |
| FR-009 (plafond `MAX_SPECIES = 10`, 400, `maxItems`) | T428 |

## Constats de la checklist intégrés

| Constat | Traitement en tâches |
|---|---|
| **B-1** (placement du DTO) | T421 : `TaxonSearchDtoOut`/`TaxonSearchPageDtoOut` dans `taxon/application/port/in` (module `taxon`), `taxon-api` intact ; `TaxonApi` non étendue (t8=A). |
| **A-1** (`'fra'`) | T422 (SQL), T426 (test vernaculaire FR), T427 (cas b). |
| **A-2** (`DISTINCT` + `ORDER BY`) | T422 (EXISTS, sans `DISTINCT`), T426 (tri + exclusion), T427 (i). |
| **A-3** (page concrète) | T421 (`TaxonSearchPageDtoOut(items, page, size, totalElements, totalPages)`, motif `QuizSearchPageDtoOut`), T430 (schéma publié nommé). |
| **A-4** (`maxItems`) | T428 : constante de contrat `MAX_SPECIES_PER_QUIZ = 10` dans `quiz-api` + `@get:Size(max = …)` sur `CreateQuizDtoIn.species`, assertion `grep maxItems` en T430. |
| **A-5** (borne 10 acceptée / 11 refusée) | T424/T425 (validation ≤ 10), T426/T427 (10 ⇒ 200, 11 ⇒ 400, figés explicitement). |
| **A-6** (corps des 400 de conversion) | T425 : `excludeTaxonIds: List<Long>?` conservé au contrat ; une valeur non numérique est rejetée par Spring **avant** le contrôleur (corps par défaut) → le test T427 (d) **asserte le statut 400 seul**. `q` présent mais vide/1 caractère reste un `ValidationApplicationError`. Limite documentée en T429. |
| **A-7** (constante miroir) | T421 : `MAX_EXCLUDED = 10` avec KDoc « mirrors the quiz species cap; both must change together » ; T424 l'utilise ; T429 le documente. |
| **A-8** (implémentations d'`ObservationApi` à toucher) | T418 (contrat), T419 (`ObservationApiConfig` objet anonyme **et** `LocalObservationApi`, `FindMediaPort` batch, câblage du use case). |
| **A-9** (JDBC dans l'adapter taxon) | T422 : `JdbcClient` injecté dans `TaxonPersistenceAdapter`, `TestPersistenceConfig` du test adapter mis à jour. |
| **A-10** (version SDK) | T430 : **le littéral `sdk/build.gradle.kts` reste `0.5.0`** (convention de non-publication) ; une section README « Version 0.7.0 » documente la tranche et la dérogation ; preuve vérifiable = `gradle/libs.versions.toml` mobile à `0.7.0` + `dependencyInsight` `0.7.0 -> project :sdk`. Aucun tag, aucune release. |
| **A-11** (champs du DTO) | T421 : champs = noms, `classification`, `media` (payload de carte, FR-003) ; T429 corrige la phrase finale de FR-003 (« pas de champ hors noms, classification et médias »). |
| **A-12** (forme de la spec) | T429 : supprimer la clause ArchUnit dupliquée de FR-006 ; **aucune renumérotation** (aucun numéro manquant), signaler l'ordre FR-006 → FR-009 → FR-007 → FR-008. |
| **A-13** (vernaculaire non préféré) | T422 : le `EXISTS` matche **tout** nom `fra` (pas seulement `preferred`), cohérent avec `preferredFrench()` qui sert un nom FR non préféré en repli ; T426 teste le cas. |
| **A-14** (`docs/modulith.md`) | T429 : documenter la lecture cache-seul `taxon → observation-api` en précisant que l'arête Maven **préexistait** (`ObservationIngestionAdapter`). |

---

## Phase 0: Étape 0 — gate de données (BLOQUANTE, avant toute branche)

- [x] T416 [api] **Vérification de données `MAX_SPECIES`** (BLOQUANTE) : sur la base **DEV** (`plantaludum` locale), exécuter
  `SELECT quiz_id, count(*) FROM quiz_species GROUP BY quiz_id HAVING count(*) > 10;`
  **Attendu : 0 ligne** (seeders : démo 4..10, éditorial 4). Si des lignes sortent : **arrêt immédiat**, aucune branche, aucune implémentation, aucune bascule silencieuse vers une vérification création-seule — remonter les `quiz_id` et le compte à l'utilisateur (le plafond en relecture rendrait ces quiz illisibles). Consigner la commande, la date et le résultat dans le flow-back (T431). *(plan §I/§Étape 0 ; FR-009 ; checklist t2)*

**Checkpoint 0** : 0 quiz > 10 espèces. **Sans ce résultat, T417 et tout le reste du lot sont interdits.**

---

## Phase 1: Setup

- [x] T417 [api] **Préalable de tranche** : vérifier `git status --porcelain` (seuls `.specify/presets/`, `.specify/workflows/.cache/` et `specs/008-creer-quiz-selection-especes/` non trackés — **jamais indexés**), puis créer `feat/008-creer-quiz-selection-especes` depuis `main@740c610`. Committer `specs/008-creer-quiz-selection-especes/` (spec, plan, checklist, ce fichier) par chemins explicites. Baseline : `mvn -q -pl taxon,observation,quiz -am test`. Vérifier : `git status --porcelain sdk/` **vide** (baseline SDK byte-identique) ; `taxon/pom.xml` déclare **déjà** `observation-api` (aucune arête à ajouter) ; `taxon-api/pom.xml` ne dépend que de `common` (B-1 : rien à y ajouter) ; **aucun** changeSet Liquibase à créer. *(plan §Constitution/§Gates ; FR-005/FR-006/FR-008)*

**Checkpoint** : branche créée après T416, baseline verte, SDK byte-identique, périmètre « deux changements serveur, zéro migration » confirmé.

---

## Phase 2: Médias cache-seul côté observation (US2, Priority P1) 🎯

**Goal** : un contrat de lecture batch, **cache uniquement**, qui rend jusqu'à 3 médias réutilisables par taxon sans jamais appeler GBIF ni écrire.

- [x] T418 [US2] [api] **Contrat `observation-api`** : `observation-api/.../application/port/in/ObservationDtos.kt` — `data class GetCachedImagesForTaxaQuery(taxonIds: List<Long>, perTaxon: Int = 3) : Query` et `data class CachedImagesRetrievedEvent(byTaxon: Map<Long, List<MediaDtoOut>>) : AppEvent(), ObservationEvent` (taxons sans média **absents** de la map). `ObservationApi.kt` — `suspend fun getCachedImagesForTaxa(query): Either<ApplicationError, CachedImagesRetrievedEvent>` avec KDoc explicite : **cache seul, jamais GBIF, jamais d'écriture**, complément de `getPreviewImagesForTaxa` (1 image) et distinct de `getObservationsForTaxa` (peut écrire/appeler GBIF). *(plan §E ; FR-003/FR-006 ; checklist A-8)*

- [x] T419 [US2] [api] **Implémentation observation** : (1) `observation/.../application/port/out/FindMediaPort.kt` — nouvelle méthode batch `findImagesByTaxonIds(taxonIds, perTaxon, reuse): Either<WorkflowError, Map<Long, List<MediaItem>>>` ; (2) `ObservationPersistenceAdapter` — une seule requête `findByTaxonIdIn`, images par taxon **par id asc**, filtre `isReusableImage()` (`MediaReusePolicy.REUSABLE_ONLY`), `take(perTaxon)` ; (3) `observation/.../application/workflows/GetCachedImagesForTaxaUseCase.kt` (NOUVEAU) sur le motif exact de `GetPreviewImagesForTaxaUseCase`, mapping `MediaDtoOut` par le mapper existant ; (4) câblage : `observation/config/ObservationApiConfig.kt` (instanciation du use case **et** délégation dans l'objet anonyme `ModuleApiRegistry.register(ObservationApi::class, …)`) **et** `observation/.../adapter/out/module/LocalObservationApi.kt` (délégué `ModuleApiRegistry.require`). Aucun import d'adapter depuis un workflow ; Arrow (`Either`/`Raise`), aucune exception métier. *(plan §E ; FR-003/FR-006 ; A-8)*

- [x] T420 [US2] [api] **Tests observation** : `GetCachedImagesForTaxaUseCaseTest` (NOUVEAU, fixtures de `observationUseCaseFixtures.kt`) + cas ajoutés à `ObservationPersistenceAdapterArrowContractTest` — ≤ 3 par taxon depuis ≥ 4 médias ; 1-2 rendus tels quels ; taxon sans média **absent** ; média non réutilisable écarté ; ordre par id asc ; **GBIF jamais invoqué** (fake/client qui **échoue** s'il est appelé) ; aucun `save`/écriture (fake strict). Gate : `mvn -pl observation -am test`. *(plan §Tests ; FR-003/FR-004 ; US2 #1..#3)*

**Checkpoint** : `getCachedImagesForTaxa` compile, répond ≤ 3 sans GBIF, et l'ArchUnit `observation` reste vert.

---

## Phase 3: Recherche dans le contexte `taxon` (US1, Priority P1) 🎯

**Goal** : `GET /api/v1/taxons/search` de bout en bout dans `taxon` — ports, SQL corrigé, médias, DTO, contrôleur — sans toucher à `taxon-api` ni à `SecurityConfig`.

- [x] T421 [P] [US1] [api] **Ports et DTO du module `taxon`** : `taxon/.../application/port/in/SearchTaxaPort.kt` + `SearchTaxaQuery.kt` (NOUVEAUX, **internes au contexte**, motif `Query` + `AppEvent`) — `SearchTaxaQuery(term, excludedTaxonIds: Set<Long>, page: PageQuery) : Query`, `TaxaSearchedEvent(result: TaxonSearchPageDtoOut) : AppEvent`, `internal const val MAX_EXCLUDED = 10` avec KDoc « mirrors the quiz species cap (`MAX_SPECIES`); both must change together » (**A-7**) ; `taxon/.../application/port/in/TaxonSearchDtos.kt` (NOUVEAU, **B-1** : dans le module, pas `taxon-api`, pas `adapter.in.web` pour ne pas inverser workflow → adapter) — `TaxonSearchDtoOut(id, scientificName, scientificNameFull, vernacularName?, classification: ClassificationDtoOut, media: List<MediaDtoOut>)` annoté `@Schema` (vernaculaire nullable) et `TaxonSearchPageDtoOut(items, page, size, totalElements, totalPages)` (**A-3**, motif `QuizSearchPageDtoOut`) ; champs = payload de carte (noms, classification, médias, **A-11**). `taxon/.../application/port/out/FindTaxonPort.kt` — `search(criteria: TaxonSearchCriteria): Either<WorkflowError, PagedResult<Taxon>>` ; `TaxonSearchCriteria.kt` (NOUVEAU : `term`, `excludedIds`, `page`). `TaxonMediaPort.kt` (NOUVEAU, `application.port.out`) — `cachedImagesFor(taxonIds: List<Long>, perTaxon: Int = 3): Either<WorkflowError, Map<Long, List<MediaDtoOut>>>`. **`taxon-api` reste intact** (aucun DTO, aucune méthode `TaxonApi` — t8=A, B-1). *(plan §A/B/E ; FR-001/FR-003/FR-006 ; B-1/A-3/A-7/A-11)*

- [x] T422 [US1] [api] **Persistance (FR-002, sans migration)** : `TaxonPersistenceAdapter` — injecter `JdbcClient` (**A-9**) ; `search` = (1) `COUNT(*)` sur le `WHERE` ci-dessous, (2) requête native paginée des **ids** dans l'ordre, (3) `taxonRepository.findAllById(ids)` puis **réordonnancement** sur la liste d'ids (l'agrégat `Taxon` — ancêtres + vernaculaires — n'est hydraté que par `findAllById`, pas par `t.*`). SQL :
  ```sql
  WHERE (plantaludum_unaccent(lower(t.scientific_name_canonical)) LIKE :pattern ESCAPE '\'
      OR EXISTS (SELECT 1 FROM taxon_vernacular_name v
                 WHERE v.taxon_id = t.id
                   AND v.language = 'fra'
                   AND plantaludum_unaccent(lower(v.name)) LIKE :pattern ESCAPE '\'))
    AND t.id NOT IN (:excluded)          -- clause omise si la liste est vide
  ORDER BY lower(t.scientific_name_canonical), t.id
  LIMIT :size OFFSET :offset
  ```
  `pattern = "%" + term.trim() + "%"` après **échappement de `%`, `_`, `\`** (précédent `FullTextSearch` : les jokers restent inertes) ; `'fra'` (**A-1**) ; **aucun `DISTINCT`**, `EXISTS` (**A-2**) ; tout nom `fra` matche, pas seulement `preferred` (**A-13**) ; exclusion appliquée **avant** `LIMIT/OFFSET` et avant le `COUNT` ⇒ `totalElements` après exclusion ; tri `lower(canonique)` puis `id` (**A-13**/stable). Pas d'index, aucun changeSet. Mettre à jour `TestPersistenceConfig` de `TaxonPersistenceAdapterArrowContractTest` (nouveau `JdbcClient`). *(plan §D ; FR-002/FR-008 ; A-1/A-2/A-9/A-13)*

- [x] T423 [P] [US2] [api] **Adapter média `taxon`** : `taxon/.../adapter/out/module/ObservationMediaAdapter.kt` (NOUVEAU) implémentant `TaxonMediaPort`, motif **exact** de `ObservationIngestionAdapter` (`ModuleApiRegistry.require(ObservationApi::class)`), traduit `CachedImagesRetrievedEvent` en `Map<Long, List<MediaDtoOut>>`, remonte `ApplicationError` en `WorkflowError`. Câbler dans `taxon/config/TaxonModuleAdapterConfig.kt` / `TaxonModuleConfig.kt`. **Aucun import** de `observation.domain|application|adapter` (seul `observation-api`). *(plan §E/F ; FR-003/FR-006 ; Q3=A)*

- [x] T424 [US1] [api] **Workflow de recherche** : `SearchTaxaUseCase.kt` (NOUVEAU) — `either {}` : `term.trim()` non vide et ≥ 2 caractères, `excludedTaxonIds.size <= MAX_EXCLUDED` sur les ids **distincts** (`zipOrAccumulate`, erreurs `ValidationErrors` → 400) ; `FindTaxonPort.search` ; **un seul appel batch** `TaxonMediaPort.cachedImagesFor(pageIds, perTaxon = 3)` ; un échec de ce port **dégrade** en `media = []` avec log WARN (jamais 5xx) ; mapping des items vers `TaxonSearchDtoOut` (réutiliser le mapper de `TaxonDtoOut` pour noms/`ClassificationDtoOut`) ; `Either<ApplicationError, TaxaSearchedEvent>`. Les DTO (`TaxonSearchDtoOut`, `TaxonSearchPageDtoOut`) sont ceux créés en T421 (**B-1/A-3/A-11**). Câbler le use case dans `taxon/config/TaxonModuleConfig.kt`. *(plan §A/B ; FR-001/FR-003 ; B-1/A-5/A-7)*

- [x] T425 [US1] [api] **Contrôleur web** : `V1TaxonPaths.kt` — `const val SEARCH = "$V1/taxons/search"` ; `TaxonController` — `GET /api/v1/taxons/search`, `operationId = "searchTaxons"`, `@RequestParam q: String` (obligatoire), `page`/`size` (`PageQuery`, défauts/clamp existants), `@RequestParam(required = false) excludeTaxonIds: List<Long>?` (**A-6** : type `Long` conservé au contrat ; une valeur non numérique est un 400 Spring par défaut, corps non asserté) ; convertit en `Set` pour le workflow ; réponses OpenAPI 200 (`TaxonSearchPageDtoOut`, enveloppe **annoncée**), 400, 401 ; **aucune** `@PreAuthorize`, **aucune** ligne `SecurityConfig` (401 anonyme hérité de `/api/**`). Vérifier la précédence `/taxons/search` vs `/taxons/{id}` (path littéral prioritaire) et l'ordre des routes. *(plan §C ; FR-001 ; US1/US3 ; A-5/A-6)*

**Checkpoint** : `GET /taxons/search?q=…` répond `200 TaxonSearchPageDtoOut`, exclut les ids, sert ≤ 3 médias du cache, et `taxon-api`/`SecurityConfig` n'ont pas bougé.

---

## Phase 4: Tests de la recherche (US1/US2, Priority P1) 🎯

- [x] T426 [US1] [api] **Tests workflow + adapter + ArchUnit** : `SearchTaxaUseCaseTest` (NOUVEAU, motif `GetTaxonUseCaseTest`) — terme blanc / < 2 ⇒ validation ; `excluded` à **10** accepté, **11** ⇒ validation (A-5) ; page vide ; jointure média par id ; **port média en erreur ⇒ résultats sans `media`** ; ordre conservé. `TaxonPersistenceAdapterArrowContractTest` — canonique ; vernaculaire **`fra`** ; nom `fra` **non préféré** matché (A-13) ; autre langue **non** matchée ; accents + casse (« PAQUERETTE » → « Pâquerette ») ; substring et préfixe ; échappement `%` `_` `\` ; exclusion avant pagination (page 0 = 5 hors exclus, `totalElements` après exclusion) ; **ordre exact `lower(canonical)` puis `id`** (A-2/A-13) ; `OFFSET`. `taxon/.../arch/DependencyRuleTests.kt` renforcé : `adapter.out.module` ne dépend que d'`observation-api`, `application.workflows` sans adapter, **aucun import** `observation.domain|application|adapter` ; `observation/arch` reste vert. Gate : `mvn -pl taxon,observation -am test`. *(plan §Tests/§F ; FR-002/FR-004/FR-006 ; A-2/A-5/A-13)*

- [x] T427 [US1] [US2] [api] **`TaxonSearchTest` web** (NOUVEAU) : `server/src/test/kotlin/org/plantaludum/base/web/integration/taxon/TaxonSearchTest.kt`, `BaseWebTest`, motif `QuizSearchTest`/`QuizDetailTest` (jetons uniques par cas, base Testcontainers partagée). Taxons : `POST /api/v1/taxons` admin avec `vernacularName` **fourni** (le DTO documente qu'aucun appel GBIF n'est fait quand il est fourni — déterministe) ; médias : fixtures SQL `observation`/`observation_media` (motif `EnrichCliTest`, licences **réutilisables** `CC_BY_4_0`/`CC0_1_0`), stub GBIF compteur à **0**. Cas : (a) scientifique ; (b) vernaculaire FR ; (c) « PAQUERETTE » (casse/accents) ; (d) `400` q vide, q = 1 caractère, `excludeTaxonIds` non numérique (**statut seul**, A-6), > 10 ids ; (e) `401` anonyme ; (f) pagination `size=5`, clamp, `totalPages` ; (g) `media` : 3 depuis ≥ 4, 1 depuis 1, `[]` sans média ; (h) terme inconnu ⇒ `200` page vide, jamais 404 ; (i) tri stable ; (j) **exclusion** : `excludeTaxonIds=a,b` retire a,b, remplit la page de 5 avec les suivants, `totalElements` correct ; (k) `/taxons/search` non capturé par `/taxons/{id}` ; (l) **GBIF jamais appelé** (compteur inchangé). Non-régression : `GET /taxons/{id}`, `POST /taxons` admin. Gate : `mvn -pl server -am test -Dtest=TaxonSearchTest -Dsurefire.failIfNoSpecifiedTests=false`. *(plan §Tests ; FR-001/FR-002/FR-003/FR-004/FR-008 ; US1..US3 ; A-6)*

**Checkpoint** : les 12 cas (a)..(l) sont verts ; `totalElements` est post-exclusion ; GBIF n'est jamais sollicité.

---

## Phase 5: Plafond du quiz (FR-009, Priority P1)

- [x] T428 [api] **`MAX_SPECIES = 10`** : `quiz-api/.../QuizDtos.kt` — `const val MAX_SPECIES_PER_QUIZ = 10` (KDoc : valeur **du contrat**, miroir du domaine) et `CreateQuizDtoIn.species` annoté `@get:Size(max = MAX_SPECIES_PER_QUIZ)` pour publier `maxItems` (**A-4** ; le `@RequestBody` reste **sans** `@Valid` : l'annotation documente seulement, le refus vient du domaine, corps du 400 inchangé) ; `quiz/.../domain/Quiz.kt` — `internal const val MAX_SPECIES = MAX_SPECIES_PER_QUIZ` + second `raise.ensure(species.size <= MAX_SPECIES)` dans `newQuizData`, message « A quiz must cover at most $MAX_SPECIES species, got ${species.size} », KDoc de la décision produit (2026-12-12, aligné seeder démo) ; le `400` existant de `CreateQuizUseCase` s'applique sans code neuf. Tests : `CreateQuizUseCaseTest` (`QuizUseCaseTest.kt`) — 10 OK, 11 ⇒ `ValidationErrors` « at most 10 », 4 inchangé, 3 ⇒ min inchangé ; `QuizCreateTest` — cas 3 bis : 10 ⇒ `201`, 11 ⇒ `400` avec le message ; créer/relire un quiz de 10 espèces (réhydratation `newQuizData`) ; **aucune** validation d'existence des `taxonId` ajoutée (invariant 007). Gate : `mvn -pl quiz -am test` puis cas ciblé `-Dtest=QuizCreateTest`. *(plan §I/§Tests ; FR-009 ; Q6=B/t2=A ; A-4)*

**Checkpoint** : 10 espèces créables et relisibles, 11 refusées, `minItems`/`maxItems` cohérents dans l'OpenAPI.

---

## Phase 6: Documentation, SDK et clôture

- [x] T429 [P] [api] **Documentation et flow-backs** : `docs/roles-and-permissions.md` — nouvelle section `GET /api/v1/taxons/search` (authentifié, 401 anonyme, 400 q — et 400 de conversion pour un `excludeTaxonIds` non numérique avec corps par défaut, A-6 —, matching scientifique + vernaculaire **`fra`** insensible casse/accents, `excludeTaxonIds` ≤ 10 (10 accepté, 11 refusé), `media` ≤ 3 du **cache** sans GBIF, page vide jamais 404) et « Creating a quiz » mis à jour (4..10 espèces, 400 au-delà) ; `docs/modulith.md` — lecture cache-seul `taxon → observation-api`, arête Maven **préexistante** (`ObservationIngestionAdapter`) (**A-14**) ; `specs/007-creer-quiz/` — note croisée « `MAX_SPECIES = 10` introduit par 008 » (le contrat « aucun maximum » est levé) et point ouvert n°3 (`observationIds`) confirmé inchangé ; `spec.md` — corriger la phrase finale de FR-003 (« hors noms, classification et médias », **A-11**) et retirer la clause ArchUnit dupliquée de FR-006, sans renumérotation (**A-12**). Preuve : lecture du diff. *(plan §H/§Flow-back ; FR-003/FR-007 ; A-6/A-11/A-12/A-14)*

- [x] T430 [api] **OpenAPI + SDK 0.7.0** : lancer l'API en local puis `sdk/scripts/generate.sh` (fetch `/v3/api-docs` → `sdk/specs/api-docs.json` → sources). Vérifier dans le spec publié : path `/api/v1/taxons/search`, `operationId: searchTaxons`, paramètres `q`/`page`/`size`/`excludeTaxonIds` (array int64), schémas **`TaxonSearchDtoOut`** et **`TaxonSearchPageDtoOut`** (enveloppe **nommée**, pas de `PagedResult` nu), `media` (array de `MediaDtoOut`), `CreateQuizDtoIn.species` avec `maxItems: 10` (**A-4**). Chercher `searchTaxons` dans `sdk/src/.../api/TaxaApi.kt`. **Version (A-10)** : le littéral `sdk/build.gradle.kts` **reste `0.5.0`** (convention : rien n'est publié) ; ajouter une section README « Version 0.7.0 — additive (008) » (nouvelle opération, contrat consommé en `includeBuild`, **aucune release**) et documenter la dérogation. **Aucun tag, aucune release GitHub, aucun `scripts/release.sh`.** Gate : build du SDK (`cd sdk && ./gradlew build`) + `git status --porcelain` limité à `sdk/`. *(plan §G ; FR-005 ; A-3/A-4/A-10)*

- [x] T431 [api] **Gates de tranche et clôture** : (1) `mvn -pl taxon,observation,quiz -am test` ; (2) `mvn -pl server -am test` (Testcontainers : `TaxonSearchTest`, `QuizCreateTest` étendu, non-régression `TaxonTest`, quiz detail/search/feed/like/play) ; (3) `mvn -pl quiz -am test` (ArchUnit). Vérifier `git diff --stat` : **aucun** fichier `taxon-api/`, **aucune** ligne `SecurityConfig`, **aucune** migration `db/changelog/`, fichiers de production limités à la liste du plan. Consigner dans ce fichier une section §Implémentation (commits + SHAs, chiffres réels, résultat T416, écarts) ; cocher la checklist aux endroits prévus ; flow-back : étape 0 (T416), plafond 007, `MAX_EXCLUDED` miroir de `MAX_SPECIES`, aucun déploiement spécifique hormis l'API 008 (SDK 0.7.0 non publié, `includeBuild`). Commits proposés : `feat(observation): serve cached images per taxon`, `feat(taxon): search taxa by name`, `feat(quiz): cap a quiz at ten species`, `docs(taxon): document the taxon search`, `chore(sdk): regenerate for 008` (par chemins explicites). **Merge/push après revue utilisateur** (aucun sans accord du lead, `/speckit.analyze` sans divergence critique/élevée). *(plan §Gates ; FR-005/FR-008 ; constitution)*

**Checkpoint final** : gates vertes, SDK régénéré sans release, documentation à jour, étape 0 consignée, `main` intact jusqu'au merge décidé.

---

## Dependencies & Execution Order

- **Phase 0 (T416)** d'abord, **bloquante** ; **T417** ensuite (branche + baseline).
- **Phase 2** : T418 → T419 → T420. T418 doit précéder T419 (contrat), et T423 consomme T418.
- **Phase 3** : T421 (`[P]`, ports) peut démarrer avec T418 ; T422 (`[P]`, persistance) après T421 ; T423 (`[P]`) après T418/T421 ; **T424** après T421 **et** T423 ; **T425** après T424.
- **Phase 4** : T426 après T422/T424 ; T427 après T425 et T426.
- **Phase 5 (T428)** est indépendante de la recherche (peut se jouer en parallèle de la phase 3) ; elle seule touche `quiz`/`quiz-api`.
- **Phase 6** : T429 après T425/T428 ; **T430 après T425 et T428** (le spec doit porter la recherche et `maxItems`) ; **T431 en dernier**.

## Implementation Strategy

- **SQL corrigé avant d'écrire l'adapter** : `'fra'` (A-1) et `EXISTS` sans `DISTINCT` (A-2) ne sont pas des options — les réintroduire fera échouer `TaxonSearchTest` (b) et le run PostgreSQL.
- **Le DTO reste dans `taxon`** : ne pas « remonter » `TaxonSearchDtoOut` dans `taxon-api` pour faire plaisir à l'OpenAPI ; `taxon-api` intact est une condition de merge (B-1, t8=A).
- **Cache-seul, sans exception** : aucun read-through GBIF dans la recherche ; le pré-chauffage reste `./enrich`/ingest.
- **Une seule constante de plafond par module** : `MAX_SPECIES_PER_QUIZ` (quiz-api, source du contrat) → `MAX_SPECIES` (domaine quiz) ; `MAX_EXCLUDED` (taxon) est un miroir documenté, jamais un import.
- **Petits commits verts** : chaque lot laisse ses gates Maven vertes ; `git add` par chemins explicites, `.specify/presets/` et `.specify/workflows/.cache/` jamais indexés.

## Notes

- **Aucune migration Liquibase**, aucun index : ~40 lignes de SQL sur un corpus de quelques dizaines de taxons ; seuil de ré-examen (> ~10 000 taxons) documenté en T429.
- **`q` manquant** est un 400 Spring (paramètre obligatoire) ; **`q` présent mais invalide** est un `ValidationApplicationError`. Un `excludeTaxonIds` non numérique reste un 400 Spring : le test T427 (d) asserte le statut seul (A-6).
- **Médias** : `media: []` est un état de données assumé (cache froid) ; un échec du port média ne casse jamais la recherche (WARN + liste vide).
- **Plafond** : `newQuizData` sert création **et** relecture — d'où T416 avant toute branche ; ne pas scinder silencieusement en « création seule » si la gate ressort des lignes.
- Cette phase n'écrit **que** ce `tasks.md` ; aucune branche, aucun commit, aucune implémentation.

---

## Implémentation (branche `feat/008-creer-quiz-selection-especes`, 2026-12-12)

Branche locale créée depuis `main@740c610` **après** T416, **non mergée, non poussée** (revue utilisateur). `git add` par chemins explicites ; `.specify/presets/` et `.specify/workflows/.cache/` jamais indexés ni modifiés.

### T416 — étape 0 (gate de données)

`docker exec plantaludum-postgres psql -U plantaludum -d plantaludum -c "SELECT quiz_id, count(*) FROM quiz_species GROUP BY quiz_id HAVING count(*) > 10;"` → **0 ligne** (34 quiz en base DEV, maximum 10 espèces). La branche n'a été créée qu'après ce résultat.

### Commits

| Sha | Message | Tâches |
|---|---|---|
| `190b9a4` | `docs(008): add taxon search spec, plan, checklist and tasks` | T417 |
| `998db4b` | `feat(observation): serve cached images per taxon without GBIF` | T418–T420 |
| `7878567` | `feat(taxon): search registered taxa by name with cached images` | T421–T426 |
| `6b6b9e9` | `test(taxon): pin the taxon search web contract` | T427 |
| `b65db18` | `feat(quiz): cap a quiz at ten species` | T428 |
| `93d11bd` | `docs(taxon): document the taxon search and the species cap` | T429 |
| `7bf3d73` | `chore(sdk): regenerate the sdk for the taxon search (0.7.0)` | T430 |
| (ce commit) | `docs(008): record the api implementation` | T431 |

### Gates (commandes et chiffres réels)

| Commande | Résultat |
|---|---|
| `mvn -q -pl taxon,observation,quiz -am test` (baseline T417) | exit 0 |
| `mvn -o -pl taxon,observation,quiz -am test` (T431) | exit 0 ; common 34, user 75, taxon 75, observation 101, quiz 161 tests, 0 échec (ArchUnit compris) |
| `mvn -o -pl server -am test` (T431) | exit 0 ; server 106 tests, 0 échec (dont `TaxonSearchTest` 12, `QuizCreateTest` 11) ; feed 10 |
| `sdk/scripts/generate.sh` (API locale sur le port 8099, 8080 étant occupé) puis `cd sdk && ./gradlew build` | exit 0 ; `searchTaxons`, `TaxonSearchDtoOut`, `TaxonSearchPageDtoOut`, `maxItems: 10`/`minItems: 4` présents |

`git diff main --name-only` : aucun fichier sous `taxon-api/`, aucun `SecurityConfig`, aucun changelog Liquibase.

### Écarts par rapport aux tâches

- **T419** : pas de nouvelle méthode `FindMediaPort.findImagesByTaxonIds`. `GetCachedImagesForTaxaUseCase` lit `FindObservationPort.findByTaxonIds` (une requête) et réutilise la règle de domaine du détail (`selectForDisplay` sans épinglage + `displayImage`). Les images d'une carte de recherche sont donc exactement celles du détail du quiz, et le use case n'a **aucun** port GBIF ni port d'écriture (cache-seul par construction). Les tests adapter observation existants couvrent déjà `findByTaxonIds` ; aucun cas adapter ajouté.
- **T418** : la query et l'event vivent dans `ObservationApi.kt`, à côté des autres queries du contrat, plutôt que dans `ObservationDtos.kt`.
- **T421** : la validation du terme est un type de domaine `TaxonSearchTerm` (trim, ≥ 2) ; la constante s'appelle `MAX_EXCLUDED_TAXA`. Les deux erreurs (terme, exclusion) sont accumulées (`Either.zipOrAccumulate`).
- **T422** : le motif LIKE applique la même normalisation au terme qu'aux colonnes (`plantaludum_unaccent(lower(:term))`), ce qui fait aussi correspondre un terme accentué. Le code langue vient de `VernacularName.FRENCH` (`'fra'`). Le test adapter crée `plantaludum_unaccent` (copie du corps `quiz-4`) car seul le changelog `taxon` y tourne ; en production, la fonction est déclarée par les changelogs `quiz` et `user`, appliqués par le serveur. `TaxonDtoMappers.kt` factorise le mapping de classification avec `GetTaxonUseCase`.
- **T425** : `TaxonController` a un constructeur `internal` (le port de recherche est interne au module).
- **T427** : les taxons sont insérés en SQL, pas par `POST /taxons` : l'enregistrement déclenche le pré-chauffage d'observations, qui aurait écrit le cache d'images que les tests préparent eux-mêmes. Un cas dédié passe quand même par le `POST` admin (vernaculaire fourni) puis cherche par le nom français. Le cas (k) prouve la route par la forme de page d'un `200` (`/taxons/{id}` ne peut jamais répondre `200` pour `search`).
- **T428** : la constante de contrat est une paire `MIN_SPECIES_PER_QUIZ`/`MAX_SPECIES_PER_QUIZ` dans `quiz-api`, publiée par `@ArraySchema(minItems, maxItems)` (sans `jakarta.validation`). Le domaine garde ses propres constantes (une règle ArchUnit lui interdit d'importer le paquet `application` de `quiz-api`) ; `QuizContractDriftTest` vérifie l'égalité des deux paires **et** les bornes publiées dans `sdk/specs/api-docs.json`.
- **T430** : le générateur écrit l'URL de l'API qui a servi le spec ; elle a été remise à `http://localhost:8080` (spec et `ApiClient.BASE_URL`) pour ne pas changer ce défaut. Littéral `sdk/build.gradle.kts` laissé à `0.5.0`, section README « Version 0.7.0 ». Aucun tag, aucune release.

### Ce qui reste

- Merge et push après la revue utilisateur (aucun sans accord du lead, `/speckit.analyze` sans divergence critique/élevée).
- Déploiement : l'API 008 doit précéder une app construite sur le SDK 0.7.0 (une API plus ancienne n'a pas de recherche). Aucune migration. SDK non publié.

## Retours de revue d'implémentation — boucle 1 (utilisateur, 2026-12-12)

| # | Retour | Traitement |
|---|---|---|
| 1 | Un seul média par taxon (le média de preview) | `TaxonSearchDtoOut.previewMedia: MediaDtoOut?` remplace `media` ; `SearchTaxaUseCase` demande `perTaxon = 1` et garde la première image de la sélection du détail de quiz (cache seul, GBIF jamais appelé) ; `SearchTaxaUseCaseTest` et `TaxonSearchTest` (g) à jour ; description OpenAPI, `docs/roles-and-permissions.md`, `docs/modulith.md` et `sdk/README.md` à jour ; SDK régénéré (`TaxonSearchDtoOut.previewMedia`), version 0.7.0, aucune release ni tag. Le reste de `GET /api/v1/taxons/search` est inchangé. |
| 2 | Modal de confirmation avant suppression | Mobile seulement ; aucun changement API. |

Gates de la boucle 1 : `mvn -o -pl taxon,observation,quiz -am test` exit 0 (common 34, taxon 75, observation 101, quiz 161 tests, 0 échec) ; `mvn -o -pl server -am test` exit 0 (server 106 tests, 0 échec, dont `TaxonSearchTest` 12) ; `generate.sh` (API locale 8099, URL remise à 8080) puis `cd sdk && ./gradlew build` exit 0.

