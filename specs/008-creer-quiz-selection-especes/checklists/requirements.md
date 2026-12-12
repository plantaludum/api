# Specification Quality Checklist: 008-creer-quiz-selection-especes — Tranche API « Rechercher des taxons » + plafond `MAX_SPECIES`

**Purpose**: Validate specification completeness and quality before proceeding to tasks
**Created**: 2026-12-12
**Updated**: 2026-12-12 (phase `speckit-checklist`, Spec Kit light — **vérification seule** : aucun `spec.md`/`plan.md` modifié, aucun code, aucune branche, aucun commit)
**Feature**: [spec.md](../spec.md)
**Plan**: [plan.md](../plan.md) | **Miroir mobile**: [mobile/specs/008-creer-quiz-selection-especes/checklists/requirements.md](../../../../mobile/specs/008-creer-quiz-selection-especes/checklists/requirements.md)
**Statut**: spec **Approved** (Q1..Q8, 2026-12-12) et `plan.md` **approuvé** (t2/t6/t8 verrouillées). Les **9 FR** sont couvertes par le plan et par un test ou une gate. **Une divergence bloquante** (B-1, placement de `TaxonSearchDtoOut`) doit être tranchée avant `tasks` ; 14 constats mineurs (A-1..A-14) sont à porter en `tasks`, dont deux défauts de SQL du plan (A-1, A-2) qui feraient échouer l'implémentation telle quelle.

## Content Quality

- [x] Focus sur le contrat observable (`GET /api/v1/taxons/search`, `q`, `page`/`size`, `excludeTaxonIds`, `PagedResult`, `TaxonSearchDtoOut.media`, `400`/`401`, plafond `MAX_SPECIES` du `POST /quizzes`) et sur les livrables réels (tests web et adapter, documentation, SDK 0.7.0)
- [x] Sections obligatoires complétées (Contexte, État des lieux A..D, Verdict de contrat, US1..US3, FR-001..FR-009, Hors périmètre, Points ouverts, Flow-back) — **sans `Key Entities`, `Success Criteria` ni `Assumptions` numérotées** ; les Acceptance Scenarios en tiennent lieu (A-14)
- [x] Décisions utilisateur Q1..Q8 **et** décisions de plan t2 (plafond en création **et** relecture, étape 0) / t8 (`TaxonApi` non étendue) intégrées et écrites comme telles
- [x] Aucun marqueur `[NEEDS CLARIFICATION]` ; le point ouvert « réhydratation vs `MAX_SPECIES` » est **tranché** (t2=A) avec une étape 0 bloquante, pas laissé implicite
- [x] Exigences testables et non ambiguës ; FR-005 (SDK) et FR-007 (documentation) sont des exigences de livraison suivies par une gate, pas des FR sans preuve
- [x] Détail d'implémentation borné aux artefacts explicitement normés (nom des tests, ports, `operationId`, fichier de doc) — assumé pour une tranche d'épinglage de contrat
- [x] Périmètre borné (Hors périmètre : GBIF live, auto-enregistrement, validation d'existence des `taxonId`, épinglage, filtres/classification, FTS dédiée, `permitAll`, `includeMedia`, UI mobile)
- [x] Aucun secret ni configuration locale dans `specs/`

## Requirement Completeness

- [x] **PLANT-35 critère 1 — « trouver des espèces par nom »** couvert côté contrat : US1 #1..#6, FR-001, FR-002 (scientifique + vernaculaire préféré FR, casse/accents, préfixe et substrat)
- [x] **PLANT-35 critère 2 — « cartes avec 3 photos »** couvert : US2, FR-003 (`media` ≤ 3 du cache, jamais de GBIF in-request) ; la formulation « jusqu'à 3 » est explicite (état de données, pas défaut de contrat)
- [x] **PLANT-35 critères 3-5 (sélection, résumé, suppression)** hors tranche API, assurés par le miroir mobile ; le contrat de création (`species: List<QuizSpeciesDtoIn>`) reste inchangé hors plafond
- [x] **Plafond 10 (Q6=B, t2=A)** épinglé : FR-009, plan §I, `400` contractuel, `newQuizData` comme site unique, test domaine + `QuizCreateTest` étendu
- [x] **Risque de relecture** traité : `newQuizData` est bien appelé à la réhydratation (vérifié `QuizPersistenceAdapter` l. 358/387) ; étape 0 (0 quiz > 10 espèces) **avant** implémentation, arrêt et remontée si des lignes sortent
- [x] **Exclusion serveur (Q8)** épinglée : FR-001, plan §Décision (option retenue, alternatives écartées avec motif de pagination)
- [x] **`TaxonApi` non étendue (t8=A)** épinglée : plan §A (port in interne `SearchTaxaPort`), `taxon-api` = DTO web seulement
- [x] **Aucun appel GBIF dans la recherche** : FR-002 (SQL sur le corpus enregistré), FR-003/FR-006 (port cache-seul ; `getObservationsForTaxa` exclu car il peut écrire/appeler GBIF ; `getPreviewImagesForTaxa` exclu car 1 image)
- [x] **Aucune migration Liquibase** : plan §Constitution/§Perf (pas d'index sous ~10 000 taxons, seuil de ré-examen documenté) ; `plantaludum_unaccent` et `taxon_vernacular_name` existent
- [x] **Sécurité** : US3 #1/#2, FR-001 (aucune ligne `permitAll` ; héritage `/api/**` → `authenticated()`, vérifié `SecurityConfig` l. 50)
- [x] **Contrat et SDK solidaires** : FR-005 (régénération ensemble, 0.7.0 avant validation mobile, `includeBuild`, aucune release)
- [x] **Documentation** : FR-007 (`GET /taxons/search` + plafond dans « Creating a quiz ») ; section existante vérifiée (`docs/roles-and-permissions.md` l. 157-171)
- [x] Scénarios d'acceptation définis (US1 6, US2 4, US3 2) avec Independent Tests pour US1/US2
- [x] Cas limites identifiés : `q` < 2 / blanc, terme sans correspondant (200 page vide), taxon sans média, médias 1-2, deux recherches successives (ordre stable), anonyme, `excludeTaxonIds` long/mal formé, corpus DEV non déterministe (tests via POST admin)
- [x] Dépendances/assumptions identifiées : arête Maven `taxon → observation-api` **préexistante** (vérifiée `taxon/pom.xml`), Testcontainers, `ModuleApiRegistry`, `PageQuery` (défauts 20/100, `size=5` licite)

## Feature Readiness

- [x] Chaque FR a un scénario et un test/une gate planifiés — matrice §1 ; FR-005 et FR-007 sont `traceable` par nature (régénération + diff, doc)
- [x] Les scénarios couvrent les flux principaux : recherche scientifique/vernaculaire, casse/accents, pagination, exclusion, médias, accès, plafond
- [x] Les invariants de constitution sont respectés (matrice §6), **sauf** le point de placement du DTO (B-1) qui demande un arbitrage
- [x] Les flow-backs sont consignés côté api (docs FR-007, `docs/modulith.md`, note croisée 007 pour le plafond) — exécution planifiée en implement
- [x] Les décisions Q1..Q8/t2/t8 sont reflétées sans contradiction de fond ; les écarts sont des précisions de SQL (A-1, A-2, A-13), de forme de contrat (A-3, A-4, A-11) et de liste de fichiers (A-8, A-9, A-10)
- [x] Le miroir mobile est cohérent : même contrat (`searchTaxons`, `excludeTaxonIds`, ≤ 3 médias), même plafond 10, `savedStateHandle`, aucune pré-coche ; le nom du type de page reste à aligner (A-3)
- [x] Les risques du plan couvrent les points sensibles (relecture > 10, faux positifs LIKE, cache froid, arête perçue comme nouvelle, seeders DEV)

## Phase checklist — vérification des exigences (2026-12-12)

### 0. Vocabulaire des statuts

| Statut | Sens |
|---|---|
| `covered` | au moins un scénario d'acceptation **et** au moins un cas de test planifié nommé (plan §Tests) |
| `testable` | scénario présent, preuve planifiée **partielle** (statut HTTP seul, comportement documenté) ou **manuelle** (lecture de diff/doc) |
| `traceable` | pas de scénario direct ; exigence de livraison/documentation suivie par une gate, un diff ou un flow-back |

### 1. Matrice FR → décision → scénario → test planifié

| FR | Décision / défaut | Scénario(s) | Test / gate planifié | Statut |
|---|---|---|---|---|
| FR-001 endpoint + `excludeTaxonIds` | Q5, Q8 ; `PageQuery` ; pas de `permitAll` | US1 #1..#6, US3 #1/#2 | `TaxonSearchTest` (a) scientifique, (b) vernaculaire, (c) accents/casse, (d) 400 `q`, (e) 401, (f) pagination/clamp, (j) exclusion avant pagination et `totalElements`, (k) `/search` non capturé par `/{id}` ; `SearchTaxaUseCaseTest` (terme, > 10 exclus, page vide) | **covered** (+ A-5, A-6) |
| FR-002 matching canonique + vernaculaire FR | Q2 ; ILIKE + `plantaludum_unaccent` | US1 #1..#3, US2 #4 | `TaxonPersistenceAdapterArrowContractTest` : canonique, vernaculaire **préféré FR**, non préféré/autre langue **non** matchés, accents + casse, substring, échappement `%` `_`, tri stable, `OFFSET` | **covered** (+ A-1, A-2, A-13) |
| FR-003 DTO + `media` ≤ 3 | Q3=A ; cache-seul | US2 #1..#3 | `TaxonSearchTest` (g) 3 depuis ≥ 4, 1 depuis 1, `[]` sans média, (l) GBIF jamais appelé ; tests du nouveau use case observation (≤ 3, cache seul, fake GBIF qui échoue si invoqué) | **covered** (+ A-8, A-11) |
| FR-004 tests web | — | US1..US3 | `TaxonSearchTest` (a)..(l) ; `SearchTaxaUseCaseTest` ; tests observation ; ArchUnit | **covered** (+ A-6 : (d) « non numérique ») |
| FR-005 SDK/OpenAPI 0.7.0 | Q3, décision « includeBuild, pas de release » | — | régénération `sdk/specs/api-docs.json` + code, `git diff` du seul `sdk/`, build SDK, présence de `searchTaxons` et de l'enveloppe de page | **traceable** (gate) (+ A-3, A-10) |
| FR-006 architecture | t8=A ; arête `taxon → observation-api` préexistante | — | plan §Design A/B/E/F ; `taxon/arch/DependencyRuleTests` (out.module, workflows sans adapter, aucun import `observation.domain|application|adapter`), `observation/arch` | **covered** (+ B-1, A-8, A-9) |
| FR-009 plafond `MAX_SPECIES = 10` | Q6=B, t2=A | US1 (création), plan §I | `CreateQuizUseCaseTest` + test domaine (10 OK, 11 ⇒ `ValidationErrors` « at most 10 », 3 ⇒ min inchangé) ; `QuizCreateTest` cas 3 bis (10 ⇒ 201, 11 ⇒ 400) ; OpenAPI `maxItems` | **covered** (+ A-4, A-7) |
| FR-007 docs | — | — | section `GET /api/v1/taxons/search` + « Creating a quiz » 4..10 dans `docs/roles-and-permissions.md` ; preuve par lecture du diff | **traceable** |
| FR-008 invariants protégés | Q7=A | US1 #5 ; non-régression | suite `server` (`TaxonTest`, quiz detail/search/feed/like/play), `QuizCreateTest` (4 espèces, taxons factices), aucun changeSet, diff `src/main` limité aux fichiers du plan | **covered** |

**Success criteria** : la spec 008 ne définit **pas** de `SC-xxx` numérotés (A-14) ; les Acceptance Scenarios US1..US3 en tiennent lieu. 7 FR `covered`, 2 `traceable` (FR-005, FR-007).

**Revue FR par FR (spec ↔ plan)** : FR-001 ↔ plan §A/B/C/§Décision — paramètres, `operationId`, 400/401, exclusion avant `LIMIT`/`COUNT` décrits ; écart A-6 sur le corps des 400 de conversion. FR-002 ↔ plan §D — la requête couvre canonique et vernaculaire FR, mais **le code de langue du plan est faux** (A-1) et le SQL `DISTINCT` est invalide en PostgreSQL (A-2). FR-003 ↔ plan §A/E — DTO et port cache-seul décrits ; A-11 sur les champs non consommés par le mobile. FR-004 ↔ plan §Tests — les 12 cas (a)..(l) sont nommés. FR-005 ↔ plan §G — cohérent, mais le type de page et le fichier de version restent à préciser (A-3, A-10). FR-006 ↔ plan §A/E/F — cohérent ; trois fichiers de câblage manquent à la liste (A-8, A-9). FR-009 ↔ plan §I — le site unique et l'étape 0 sont corrects ; le `maxItems` OpenAPI est rendu conditionnel (A-4) et la borne d'exclusion duplique la constante avec une sémantique à documenter (A-7). FR-007 ↔ plan §H — chaque point exigé figure dans la section prévue. FR-008 ↔ plan §Tests/§Gates — non-régression nommée, aucun changeSet, aucune ligne `SecurityConfig`.

### 2. Critères Linear

| Issue | Critère | Couverture API | Verdict |
|---|---|---|---|
| PLANT-35 | « un champ de recherche permet de trouver des espèces par nom » | US1, FR-001/FR-002 ; `TaxonSearchTest` (a)(b)(c) | couvert côté contrat (le champ et le debounce sont mobile) |
| PLANT-35 | « les résultats s'affichent sous forme de cartes avec 3 photos » | US2, FR-003 ; `TaxonSearchTest` (g)(l) | couvert côté contrat, en « jusqu'à 3 » (réalité du cache) |
| PLANT-35 | « sélectionner ou désélectionner une plante » | hors tranche API (aucun contrat d'écriture) | exclu, assumé — miroir mobile FR-005 |
| PLANT-35 | « les plantes sélectionnées sont résumées dans le formulaire » | hors tranche API ; le payload 007 porte déjà la liste ordonnée | exclu, assumé — miroir mobile FR-006 |
| PLANT-35 | « supprimer une espèce depuis la page de création » | hors tranche API | exclu, assumé — miroir mobile FR-007 |
| PLANT-63 | Specie Card | hors tranche API ; seules les données (noms + ≤ 3 médias) sont servies | exclu, assumé — miroir mobile FR-003/FR-004 |

### 3. Décisions actées Q1..Q8, t2, t8 — reflètement et contradictions

| Décision | Où (api) | Contradiction ? |
|---|---|---|
| Q1 — `008-creer-quiz-selection-especes`, branche à créer en implement | titre, en-tête, plan §Branch | aucune ; aucune branche créée à ce stade (vérifié) |
| Q2 — taxons enregistrés seulement, pas de GBIF live | Verdict, §État des lieux B, FR-002, plan §D | aucune ; le SQL ne lit que `taxon`/`taxon_vernacular_name`, aucun appel GBIF |
| Q3 — photos dans la réponse, ≤ 3, cache, aucun GBIF in-request | FR-003/FR-006, plan §E | aucune ; le nouveau port cache-seul est justifié contre `getObservationsForTaxa` (écrit) et `getPreviewImagesForTaxa` (1 image) |
| Q4 — plein écran | volet mobile uniquement | aucune (miroir) |
| Q5 — `PagedResult`, `size` au client, mobile = 5 | FR-001, plan §C | aucune ; `PageQuery` clampe 1..100, `size=5` licite, défauts 20 inchangés |
| Q6=B — plafond 10 | FR-009, plan §I | aucune sur le fond ; A-4 (`maxItems` conditionnel) et A-7 (constante miroir) |
| Q7=A — épinglage exclu | FR-008, §Hors périmètre | aucune ; `observationIds` vides côté mobile, contrat 007 inchangé |
| Q8=B — écran d'ajout pur | FR-001 (`excludeTaxonIds`), plan §Décision | aucune sur le mécanisme ; A-5 (borne 10 vs 9 en pratique) et A-6 (corps des 400) |
| t2=A — plafond en création **et** relecture, étape 0 | FR-009, plan §I, §Risques, §Étape 0, §Gates | aucune ; le risque est réel (vérifié : `newQuizData` appelé par `UserRegisteredQuiz.of`/`EditorialQuiz.of`/`SystemGeneratedQuiz.of` depuis l'adapter l. 358/387) |
| t8=A — `TaxonApi` non étendue | plan §A, §Fichiers touchés | aucune sur `TaxonApi` (intacte) ; B-1 porte sur le **module** qui héberge le DTO, pas sur le port |

### 4. Cohérence inter-dépôts (contrat ↔ SDK ↔ mobile)

| Point | API (source) | Mobile (miroir) | Verdict |
|---|---|---|---|
| Endpoint | `GET /api/v1/taxons/search`, `operationId=searchTaxons` | `TaxaApi.searchTaxons` (FR-012) | cohérent |
| `q` | obligatoire, trim, ≥ 2, 400 | debounce 300 ms, seuil 2, aucun appel sous le seuil | cohérent |
| Pagination | `PageQuery` (0/20 défaut, 1..100), `totalElements` après exclusion | `size=5`, `PAGE_SIZE=5`, load-more, `hasMore` | cohérent |
| `excludeTaxonIds` | répété en query, ≤ 10 (400 au-delà), inconnus ignorés, exclus avant `LIMIT`/`COUNT` | ids du brouillon (≤ 9 en pratique), transmis à chaque page | cohérent ; A-5 sur la borne, A-6 sur le corps d'erreur |
| Réponse | `TaxonSearchDtoOut(id, scientificName, scientificNameFull, vernacularName?, classification, media)` | `SpeciesCandidate(taxonId, scientificName, vernacularName?, media)` | cohérent sur le nécessaire ; A-3 (nom de l'enveloppe), A-11 (champs non consommés), M-3 mobile (canonique vs complet) |
| Médias | `MediaDtoOut` (url, type, title?, attributionText, licenseType, allowsReuse), ≤ 3, cache | `MediaUi` à définir (url, attributionText, licenseType suffisent à `ImageAttribution`) | cohérent sur la donnée ; mapping à nommer (M-1 mobile) |
| Accès | authentifié, 401 anonyme, aucun rôle | Bearer automatique, écran atteint connecté | cohérent |
| SDK | régénération + 0.7.0, `includeBuild`, pas de release | `libs.versions.toml` 0.6.0 → 0.7.0, `includeBuild` | cohérent ; A-10 sur le littéral du build SDK |
| Plafond | `MAX_SPECIES = 10`, 400 « at most 10 species » | `MAX_SPECIES = 10`, entrée bloquée à 10, `remainingSlots` | cohérent ; A-7 sur la duplication de constante |
| Création | `POST /quizzes` inchangé (`observationIds` vides) | payload 007 inchangé, ordre de sélection préservé | cohérent |

### 5. Flow-backs

| Flow-back | Consigné côté nouvel artefact (api) | État du document amont |
|---|---|---|
| `docs/roles-and-permissions.md` : `GET /api/v1/taxons/search` + plafond 4..10 | FR-007, plan §H | **non appliqué** (vérifié : aucune section search taxons ; « Creating a quiz » l. 157-171 dit seulement « 400 invalid payload ») — prévu en implement |
| `specs/007-creer-quiz/` : note croisée `MAX_SPECIES = 10` (le contrat « aucun maximum » est levé) | FR-009, plan §Fichiers touchés (l. 98), §Risques | **non appliqué** — prévu en implement |
| `specs/007-creer-quiz/` point ouvert n°3 (`observationIds` non vérifiés) : confirmé inchangé | FR-008, §Hors périmètre | **non appliqué** ; Q7=A confirme, rien à changer au contrat |
| `docs/modulith.md` : lecture cache-seul `taxon → observation-api` | FR-006, plan §F | **non appliqué** ; le doc ne mentionne aujourd'hui **aucune** arête taxon→observation (vérifié : `grep taxon` ne rend qu'une commande de test) — A-14 |
| Descriptions Linear PLANT-35/PLANT-63 | §Améliorations proposées | **signalé, non appliqué** (par décision) |

### 6. Invariants de constitution

| Invariant | Où | Verdict |
|---|---|---|
| Chaîne Spec Kit (`specify → clarify → plan → checklist → tasks → analyze → implement`) | Statut spec/plan ; checklist avant `tasks.md` (non créé) | **respecté** |
| Frontières de modules Maven / ArchUnit | plan §Frontières (l. 29) ; `taxon/pom.xml` (observation-api présent) | **respecté sur l'arête runtime** `taxon → observation-api` (préexistante) ; **B-1** : le DTO dans `taxon-api` créerait une arête `taxon-api → observation-api` non listée |
| Couches hexagonales (web → port in → workflow → port out → adapter) | plan §Design A/B/C/D/E | **respecté** |
| Aucune migration Liquibase | plan §Perf, §Gates | **respecté** |
| Contrat OpenAPI + SDK régénérés **ensemble** | FR-005, plan §G | **respecté** ; A-3/A-10 à préciser |
| Permissions et erreurs précisées | FR-001/FR-007, `SecurityConfig` l. 50 | **respecté** ; A-6 sur le corps des 400 de conversion |
| Tests : unitaires, adapter, web, ArchUnit, gates Maven ciblées | FR-004, plan §Tests/§Gates | **respecté** |
| Périmètre MVP | §Hors périmètre | **respecté** (pas de filtre, pas de FTS, pas de GBIF live) |
| Aucun code, commit, branche en phase checklist ; fichiers non commités préservés | cette checklist | **respecté** (voir §9) |

### 7. Couverture des tests planifiés — points non couverts

- [x] Contrat de lecture : forme de la page, `operationId`, `400`/`401`, page vide, tri stable — plan §Tests (`TaxonSearchTest`)
- [x] Matching : canonique, vernaculaire FR, accents/casse, substring, jokers échappés, exclusion avant pagination — adapter + web
- [x] Médias : 3 sur ≥ 4, tous sur 1-2, `[]` sans cache, **GBIF sans interaction** — web + use case observation
- [x] Plafond : 10 OK, 11 refusé, 3 refusé (min inchangé) — domaine + web
- [x] Non-régression : `POST /taxons` admin, `GET /taxons/{id}`, detail/search/feed/like/play
- [ ] **`excludeTaxonIds` non numérique** (plan (d), FR-001) : Spring MVC rejette la conversion (`MethodArgumentTypeMismatchException`) **avant** le contrôleur, avec le corps d'erreur par défaut — pas `ValidationApplicationError`. Le test doit soit asserter le seul statut 400, soit lire la liste en `List<String>` et la valider dans le workflow. **A-6**
- [ ] **`maxItems` du `CreateQuizDtoIn.species`** (FR-009) : aucun test ne lit l'OpenAPI publié ; la preuve serait un `grep` sur `sdk/specs/api-docs.json` en gate. **A-4**
- [ ] **Ordre exact du tri** (plan (i)) : `lower(canonical)` puis `id` — à figer explicitement côté test, sinon « stable » peut passer avec un autre ordre. **A-13**
- [ ] **Dégradation du port média** (plan §B.3) : test unitaire prévu (port en erreur ⇒ `media=[]`, jamais 5xx) ; aucune assertion sur le log WARN, assumé
- [ ] **Précédence de route** `/taxons/search` vs `/taxons/{id}` : test (k) prévu, dépend du comportement Spring `PathPattern` (littéral prioritaire) — assumé
- [ ] **Tests du vernaculaire en DEV** : non déterministes (enrichissement best-effort) ⇒ les tests passent par `POST /taxons` admin avec vernaculaire fourni, comme prévu
- [ ] **Docs (FR-007)** : preuve par lecture du diff, aucun test automatisé de contenu de doc — assumé
- [ ] **SDK** : preuve par diff + build, non par un test de consommation — assumé (FR-005 `traceable`)

### 8. Divergences constatées

- **B-1 — BLOQUANT (placement du DTO) — `TaxonSearchDtoOut` est prévu dans `taxon-api` alors qu'il porte `MediaDtoOut`.** Plan §Fichiers touchés (l. 66-67) et §A (l. 110) placent le DTO dans `taxon-api/.../port/in/TaxonDtos.kt`. Or `taxon-api/pom.xml` ne dépend que de `common` (vérifié), et `MediaDtoOut` vit dans `observation-api` : le DTO imposerait une **nouvelle arête Maven `taxon-api → observation-api`**, que le plan ne liste nulle part. La seule arête revendiquée par le plan est `taxon → observation-api`, décrite comme **préexistante** (plan §Frontières l. 29 ; FR-006 « aucune nouvelle arête Maven » — au sens du module `taxon`, pas de `taxon-api`). t8=A rend par ailleurs l'arête inutile : aucun autre module ne consomme ce DTO (`TaxonApi` n'est pas étendue ; `QuizApi` n'expose pas de quiz de recherche par taxon). **Résolution recommandée** : héberger `TaxonSearchDtoOut` (et l'enveloppe de page, cf. A-3) dans le module `taxon` (`adapter.in.web` ou `application.port.in`, à côté de `RegisterTaxonResponse`), `taxon-api` restant intact. Variante : déclarer l'arête `taxon-api → observation-api` (précédent `quiz-api`, vérifié) et corriger la matrice de constitution. Aucune FR n'est touchée ; il faut trancher **avant** d'écrire les fichiers.
- **A-1 — Majeure (bug de plan) — le code de langue du vernaculaire est `fra`, pas `fr`.** Plan §D (l. 129) : `v.language = 'fr'`. Le domaine déclare `VernacularName.FRENCH = "fra"` (`taxon/.../domain/VernacularName.kt` l. 23), l'enrichissement écrit `'fra'` (`server/.../enrich/EnrichmentTargets.kt` l. 87/110) et l'adapter persiste `language = VernacularName.FRENCH` (`TaxonPersistenceAdapter` l. 112). Avec `'fr'`, le matching vernaculaire ne rend **rien** et `TaxonSearchTest` (b) échoue. Correction : `AND v.language = 'fra'`.
- **A-2 — Majeure (bug de plan) — `SELECT DISTINCT t.* ... ORDER BY lower(t.scientific_name_canonical)` est invalide en PostgreSQL.** Avec `SELECT DISTINCT`, toute expression d'`ORDER BY` doit figurer dans la liste de sélection ; `lower(...)` n'y est pas (erreur `for SELECT DISTINCT, ORDER BY expressions must appear in select list`). Le `COUNT` jumelé doit aussi dédupliquer. **Correction recommandée** : remplacer le `LEFT JOIN` par `EXISTS (SELECT 1 FROM taxon_vernacular_name v WHERE v.taxon_id = t.id AND v.language = 'fra' AND plantaludum_unaccent(lower(v.name)) LIKE :pattern)` dans le `OR`, supprimer `DISTINCT`, garder `ORDER BY lower(t.scientific_name_canonical), t.id` et un `COUNT(*)` sur le même `WHERE`. Sinon, sélectionner `lower(t.scientific_name_canonical) AS sort_name` et ordonner sur l'alias.
- **A-3 — Moyenne (forme du contrat) — l'enveloppe de page doit être un DTO concret, pas `PagedResult<T>`.** FR-001/FR-005 et plan §A/C annoncent `PagedResult<TaxonSearchDtoOut>`, et plan §G prédit `PagedResultTaxonSearchDtoOut`. Le dépôt a une convention inverse, **documentée au code** : `QuizSearchPageDtoOut` (`quiz-api/.../QuizDtos.kt` l. 110-129, « mirrors `PagedResult` field for field so the published OpenAPI … describe the page … instead of announcing the bare element schema ») et `FeedPageDtoOut`. `sdk/specs/api-docs.json` ne contient **aucun** schéma `PagedResult` (vérifié). **Action** : ajouter `TaxonSearchPageDtoOut(items, page, size, totalElements, totalPages)` au contrat, le retourner depuis le contrôleur, et nommer le type attendu côté SDK (test de génération). Le miroir mobile (`SpeciesPage`) est inchangé.
- **A-4 — Moyenne (FR-009 partiellement conditionnelle) — `maxItems` OpenAPI « si exprimée ».** FR-009 dit que l'OpenAPI **DOIT** annoncer `maxItems`/description cohérents ; plan §G (l. 156) écrit « avec la contrainte `maxItems` **si exprimée** ». `CreateQuizDtoIn.species` (`quiz-api`) doit porter la contrainte explicitement (p. ex. `@get:Size(max = 10)` / `@ArraySchema(maxItems = 10)`) ; nommer le site et l'annotation en `tasks`, et l'asserter dans le `git diff` de `sdk/specs/api-docs.json`. Attention : `MAX_SPECIES` est `internal` au module `quiz` — la constante de l'annotation doit être une valeur du contrat (`quiz-api`), pas un import impossible.
- **A-5 — Moyenne (borne ambiguë) — `excludeTaxonIds` : 10 accepté au contrat, 9 en pratique.** FR-001 dit « borné à `MAX_SPECIES` valeurs — au-delà ⇒ 400 » ; plan §Décision dit « au plus 9 ids (le brouillon max 10 — à 10 l'entrée est bloquée) » ; miroir mobile §A dit « ≤ 9 en pratique ». Le contrat doit accepter **10** et refuser **11** ; les tests doivent figer les deux (10 ⇒ 200, 11 ⇒ 400), pas seulement « > 10 ». Sinon un futur appelant (autre client, test) sera refusé pour une raison non écrite.
- **A-6 — Moyenne (corps d'erreur) — les 400 de conversion de type ne sont pas `ValidationApplicationError`.** Plan §Tests (d) attend 400 pour `excludeTaxonIds` non numérique ; plan §C ne valide que `q` et la borne dans le workflow. Un paramètre mal typé est rejeté par Spring MVC **avant** le contrôleur, avec le corps d'erreur par défaut, pas l'enveloppe `ApplicationError`. **Trancher** : soit le test asserte le statut seul (comme 007 l'a fait pour les erreurs accumulées), soit le contrôleur lit `List<String>` et le workflow émet `ValidationApplicationError` (cohérent avec `q`). Même sujet pour `page`/`size` non numériques.
- **A-7 — Moyenne (constante dupliquée) — `taxon.MAX_EXCLUDED = 10` duplique `quiz.MAX_SPECIES = 10` sans lien écrit.** Le plan §Fichiers touchés mentionne `MAX_EXCLUDED` dans le port in ; les modules sont isolés, donc `taxon` ne peut pas importer `quiz.MAX_SPECIES` (`internal`). Il faut un KDoc du type « mirrors the quiz species cap; both must change together » (précédent : `MIN_SPECIES` mobile, `quiz-create/domain/QuizCreateRepository.kt` l. 5-9) et une note dans FR-001/plan, sinon les deux plafonds divergeront silencieusement.
- **A-8 — Moyenne (fichiers manquants) — l'ajout d'une méthode à `ObservationApi` casse deux implémentations non listées.** `ObservationApi` est implémentée par un objet anonyme dans `observation/config/ObservationApiConfig.kt` (l. 96-116) **et** par `adapter/out/module/LocalObservationApi.kt` (délégation). Ajouter `getCachedImagesForTaxa` sans toucher `ObservationApiConfig.kt` ne compile pas. Ajouter aussi `observation/.../application/port/out/FindMediaPort.kt` (nouvelle méthode batch `findImagesByTaxonIds(ids, perTaxon, reuse)`) à la liste, et le câblage du use case dans `ObservationApiConfig` (l. 96).
- **A-9 — Faible (fichiers manquants) — `TaxonPersistenceAdapter` doit gagner une dépendance JDBC, donc son test de contexte aussi.** L'adapter n'a aujourd'hui que `taxonRepository` + `jdbcAggregateOperations` ; une requête native paginée impose `JdbcClient`/`NamedParameterJdbcTemplate` (précédent : `TaxonEnrichmentStateAdapter` prend `JdbcClient`). La classe `TestPersistenceConfig` de `TaxonPersistenceAdapterArrowContractTest` construit l'adapter à la main : elle doit être mise à jour, sinon la gate adapter casse.
- **A-10 — Faible (version SDK) — `sdk/build.gradle.kts` n'est pas dans les fichiers touchés.** Plan §G exige « version `0.7.0` dans le projet SDK » ; le build porte `0.5.0` par défaut (`sdk/build.gradle.kts` l. 9) et le README documente que le littéral reste `0.5.0` tant que rien n'est publié, seule la version du catalogue mobile (`0.6.0`) faisant foi via `includeBuild`. Trancher : bump du littéral + README (et l'ajouter aux fichiers), ou conserver la convention et l'écrire dans le plan. Sans quoi « 0.7.0 » n'a aucune preuve vérifiable.
- **A-11 — Faible (FR-003 se contredit) — « pas de champ que le mobile n'affiche pas » vs `scientificNameFull` et `classification`.** FR-003 impose ces deux champs et interdit dans la même phrase les champs non affichés ; le miroir mobile ne consomme ni l'un ni l'autre (`SpeciesCandidate`). `classification` est explicitement requis (« réutiliser `ClassificationDtoOut` ») : c'est la phrase finale qu'il faut corriger (« pas de champ hors noms, classification et médias »), ou assumer les deux champs comme payload de carte. À noter : la maquette affiche « Papaver dubium. L », donc un nom **complet** — le mobile devra probablement lire `scientificNameFull` (constat M-3 mobile).
- **A-12 — Info (forme) — FR-006 duplique une clause et FR-009 est inséré avant FR-007/FR-008.** « les règles ArchUnit sont conservées/renforcées en conséquence ; » apparaît deux fois de suite (l. 118) ; l'ordre FR-006 → FR-009 → FR-007 → FR-008 est non séquentiel (aucun numéro manquant, donc pas de renumérotation nécessaire, contrairement à 007 M-1). Correction de forme en `tasks`.
- **A-13 — Info (sémantique du vernaculaire) — la SQL filtre `v.preferred` alors que le domaine accepte un nom FR non marqué.** `Taxon.kt` l. 65-67 (`preferredFrench()`) prend le nom FR préféré, **sinon** le premier nom FR ; `TaxonDtoOut.vernacularName` suit cette règle. La SQL du plan ne matche que `preferred = true`. Sans effet aujourd'hui (l'adapter écrit toujours `preferred = true`, l. 76/112), mais si une ligne `fra` non préférée apparaissait, la réponse porterait un `vernacularName` non cherchable. Soit répliquer la règle du domaine (préféré d'abord, sinon n'importe quel `fra`), soit documenter l'équivalence.
- **A-14 — Info (doc) — `docs/modulith.md` ne mentionne aucune arête `taxon → observation-api`.** Le flow-back prévu (§F) l'ajoute ; il doit préciser que l'arête Maven **préexistait** (usage écrit : `ObservationIngestionAdapter`), sinon le document laissera croire à une dépendance introduite par 008.

### 9. Ce qui a été lu pour vérifier

- `api/specs/008-creer-quiz-selection-especes/spec.md` (146 l.) et `plan.md` (205 l.), intégralement.
- `mobile/specs/008-creer-quiz-selection-especes/spec.md` (167 l.) et `plan.md` (145 l.), intégralement (miroir : contrat, plafond, `savedStateHandle`, écran d'ajout pur, pagination 5).
- Convention de forme : `api/specs/007-creer-quiz/checklists/requirements.md` (intégralement).
- Constitutions : `api/.specify/memory/constitution.md`, `api/AGENTS.md` (§Frontières, §Couches, §Tests), `mobile/.specify/memory/constitution.md` (§SDK, §Cache, §i18n).
- POMs : `taxon-api/pom.xml` (dépend de `common` **seul**), `quiz-api/pom.xml` (`observation-api` + `taxon-api`), `taxon/pom.xml` (`observation-api` présent).
- Code recoupé en lecture seule, `api` `main@740c610` :
  - `taxon-api/.../port/in/{TaxonDtos,TaxonApi}.kt` (`TaxonDtoOut` sans `scientificNameFull`, `ClassificationDtoOut`, 4 opérations, aucune recherche) ;
  - `taxon/.../adapter/in/web/V1TaxonPaths.kt` (2 constantes) et `.../api/v1/TaxonController.kt` (POST admin, GET `{id}`, mapper d'erreurs 404/409/400/403) ;
  - `taxon/.../application/port/out/FindTaxonPort.kt` (findById, findByIds) et `.../domain/{Taxon,VernacularName}.kt` (`FRENCH = "fra"`, `preferredFrench()` l. 65-67) ;
  - `taxon/.../adapter/out/persistence/{TaxonEntity,TaxonPersistenceAdapter,TaxonRepository}.kt` (`scientificNameCanonical`, `preferred` l. 44, `preferred = true` l. 76/112, adapter sans accès JDBC direct) ;
  - `server/.../enrich/EnrichmentTargets.kt` l. 87/110 (`v.language = 'fra'`) ;
  - `observation-api/.../port/in/{ObservationApi,ObservationDtos}.kt` (`MediaDtoOut`, `getPreviewImagesForTaxa` 1 image cache-only, `getObservationsForTaxa` peut écrire) ;
  - `observation/.../config/ObservationApiConfig.kt` l. 90-120 (implémentation anonyme de `ObservationApi`) et `.../adapter/out/module/LocalObservationApi.kt` ;
  - `observation/.../application/port/out/FindMediaPort.kt` (`findImagesByTaxonId`, `findFirstImageByTaxonIds`) et `GetPreviewImagesForTaxaUseCase.kt` ;
  - `quiz/.../domain/Quiz.kt` l. 14/37-46 (`MIN_SPECIES`, `newQuizData`) et `quiz/.../adapter/out/persistence/QuizPersistenceAdapter.kt` l. 358/387 (réhydratation via `newQuizData`) ;
  - `quiz-api/.../port/in/QuizDtos.kt` l. 110-129 (`QuizSearchPageDtoOut`, commentaire de convention) et `feed-api/.../FeedDtos.kt` (`FeedPageDtoOut`) ;
  - `common/.../application/pagination/Pagination.kt` (défauts 20/100, clamp, `totalPages`) ;
  - `server/.../config/SecurityConfig.kt` l. 38-58 (`/api/**` authenticated, 3 `permitAll` GET) ;
  - `sdk/build.gradle.kts` l. 9 (`0.5.0` par défaut), `sdk/README.md` (0.6.0 non publié, `includeBuild`), `sdk/.../api/TaxaApi.kt` (getTaxon/registerTaxon), `sdk/specs/api-docs.json` (2 paths taxon, aucun `PagedResult`) ;
  - `docs/roles-and-permissions.md` l. 157-171 (« Creating a quiz »), `docs/modulith.md` ;
  - tests : `server/.../integration/taxon/TaxonTest.kt`, `server/.../integration/quiz/QuizSearchTest.kt`, `taxon/.../arch/DependencyRuleTests.kt`, `taxon/.../adapter/out/persistence/TaxonPersistenceAdapterArrowContractTest.kt` (+ `TestPersistenceConfig`), `server/.../UnaccentFunctionDriftTest.kt`.
- État git : `api` sur `main@740c610`, seul non tracké préexistant `.specify/presets/`, `.specify/workflows/.cache/`, plus `specs/008-creer-quiz-selection-especes/` (documents du lot) — conforme à l'état des lieux.

## Notes

- Vérification faite par lecture croisée spec ↔ plan ↔ miroir mobile ↔ code (lecture seule). **Aucun fichier hors `checklists/` écrit** ; aucun code, aucune branche, aucun commit. Les fichiers non commités (`api/.specify/presets/`, `api/.specify/workflows/.cache/`) sont intacts.
- **Une seule divergence bloquante (B-1)** : le placement de `TaxonSearchDtoOut` dans `taxon-api` contredit l'absence de nouvelle arête Maven et t8=A. La résolution recommandée (héberger le DTO dans `taxon`) ne change aucune FR, aucune décision, aucun test.
- Les deux défauts de SQL du plan (A-1 : `'fr'` au lieu de `'fra'` ; A-2 : `DISTINCT` + `ORDER BY` d'une expression absente) feraient échouer l'implémentation « telle quelle » : ils doivent être corrigés avant d'écrire l'adapter, pas découverts au run.
- Les 9 FR sont couvertes (7 `covered`, 2 `traceable`). Les constats A-3..A-14 sont des précisions de contrat, de fichiers ou de forme, à intégrer en `tasks`.
- **Aucune décision produit restante** : Q1..Q8, t2 et t8 sont écrites et cohérentes ; B-1 est un arbitrage technique de placement, pas une question produit.
