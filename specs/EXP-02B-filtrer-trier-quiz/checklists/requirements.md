# Specification Quality Checklist: EXP-02B — Tranche API « Quiz officiels (`QuizType.EDITORIAL`) + tris popularité / nombre de plantes »

**Purpose**: Validate specification completeness and quality before proceeding to tasks
**Created**: 2026-12-02
**Updated**: 2026-12-02 (phase `speckit-tasks` — **écarts A résolus selon décisions lead 2026-12-02** : retouches chirurgicales de `spec.md`/`plan.md` ; `tasks.md` (T160–T178) écrit ; mirroir mobile corrigé pour A5) ; **même jour, raffinement round 2 sur l'analyze** (`analysis.md`, écarts A1–A9) : `tasks.md`/`plan.md` ajustés selon décisions lead — traçabilité §6 ; **C-A1/A6 (question magasin) clos le 2026-12-02 : confirmé user, aucune version publiée**
**Feature**: [spec.md](../spec.md)
**Statut**: **Approved** ; `data-model.md` et `plan.md` écrits ; **`tasks.md` écrit en phase tasks puis raffiné sur l'analyze (round 2, 2026-12-02)** ; `analysis.md` ajouté en phase analyze ; aucun code, aucun commit, aucune branche, aucune migration appliquée.

## Content Quality

- [x] Exigences centrées sur le contrat observable et la sémantique (HTTP, enums, ordre, visibilité, idempotence)
- [x] Toutes les sections obligatoires complétées (Décisions, État des lieux, User Scenarios, Edge Cases, FR, Key Entities, SC, Assumptions, Out of Scope, Traçabilité)
- [x] Décisions utilisateur Q2/Q4/Q6/Q8/Q9 + tâche seeder (T) intégrées (§Décisions normatives)
- [x] Aucun marqueur `[NEEDS CLARIFICATION]` ni décision produit ouverte
- [x] Pas de détail d'implémentation **hors** des exigences de livraison de la tranche : FR-002 (changeSet + SQL), FR-009 (branche native) et FR-011 (SDK) nomment des artefacts de livraison, détaillés dans `data-model.md`/`plan.md` — exception assumée, **A8**

## Requirement Completeness

- [x] **Critère Notion 1 (origine)** couvert : FR-001..FR-004 ; US1 #1..#7
- [x] **Critère Notion 2 (popularité / nombre de plantes)** couvert : FR-005..FR-009 ; US2 #1..#6
- [x] **Critère Notion 3 (filtres visibles + reset un tap)** : côté client, l'API est sans état ; aucune FR API n'est requise — frontière documentée (mobile FR-005..FR-007)
- [x] **Mes quiz** couvert : FR-004 + US1 #4 (`author = caller` + `type = USER_REGISTERED`, toute visibilité)
- [x] **Seeder dev enrichi** couvert : FR-014 (≥ 30 quiz démo, dates distinctes, 4..10 espèces, parties via `UserQuizGameApi.recordUserQuizGame`, `up`/`down` idempotents)
- [x] **SDK 0.3.0** couvert : FR-011 (OpenAPI + SDK régénérés ensemble, tag `sdk-v0.3.0`, publication avant validation mobile)
- [x] **Définitions retenues** : FR-008 (popularité = parties `COMPLETED` via `QuizPopularityMetric` remplaçable ; `PLANT_COUNT` = `COUNT(DISTINCT taxon_id)` du quiz entier)
- [x] **Départages** : FR-007 + `data-model.md` §4 (`<critère> <dir>, created_at <dir>, id ASC` ; `id ASC` final)
- [x] Requirements testable and unambiguous — matrice §1 ; réserves **A1, A2, A9 résolues** (décision lead 2026-12-02)
- [x] Success criteria measurable (SC-001..SC-007)
- [x] Success criteria technology-agnostic — SC-001..SC-004 et SC-007 produit/données ; SC-005/SC-006 sont des gates de livraison, attendues pour une tranche contractuelle
- [x] Acceptance scenarios defined (US1..US4 : 7 + 6 + 4 + 5 scénarios)
- [x] Edge cases identified (ancienne API sur base migrée, client 0.2.0, `SYSTEM_GENERATED`, re-seed, égalités, quiz sans espèce/partie, enum invalide, `taxonId` + `PLANT_COUNT`)
- [x] Scope clearly bounded (Out of Scope : `origin`, extension du feed, champs DTO, favoris, instantané de pagination, index sans mesure)
- [x] Dependencies and assumptions identified (montée coordonnée 0.3.0, ordre API avant migration, « aucun client 0.2.0 publié » **confirmé user 2026-12-02 : aucune version publiée** — décision lead A6)

## Feature Readiness

- [x] All functional requirements have clear acceptance criteria — toutes les FR de contrat ont un scénario ou une gate ; FR-013/FR-014/FR-015 reposent sur SC-007, les tests de seeder et le flow-back (**A3 résolu** : story technique interne US-T + SC-007, décision lead ; **A4 porté par tasks T171/T174/T175**)
- [x] User scenarios cover primary flows (type officiel, tris + départage, tri explicite en FTS, contrat/versionnement)
- [x] Feature meets measurable outcomes defined in Success Criteria
- [x] No implementation details leak into the product specification (détails SQL/changeSet/SDK isolés dans `data-model.md`/`plan.md`, sauf artefacts de livraison nommés — **A8**)
- [x] Dependencies resolved (Q2/Q4/Q6/Q8/Q9) — **C-A1/A6 clos** : « l'application 0.2.0 est-elle publiée en magasin ? » → **confirmé user 2026-12-02 : aucune version publiée** (décision lead A6, tâche flow-back T196 mobile) ; reste la publication sortante du SDK (accord utilisateur, tasks T178)

## Phase checklist — vérification des exigences (2026-12-02)

### 1. Matrice FR → décision → preuve

| FR | Décision / défaut | Scénario(s) | Test / gate | Verdict |
|---|---|---|---|---|
| FR-001 | Q4, D15 | US1 #5, #6, #7 | tests domaine/mappers/adapter ; ArchUnit | OK |
| FR-002 | Q4 | US1 #1 ; US4 #5 | test migration Testcontainers + rollback (classe dédiée, conteneur propre, `rollbackCount(1)` module-local uniquement) | OK (analyze A9 — décision lead 2026-12-02) |
| FR-003 | Q4, T | US1 #2 | `EditorialQuizzesSeederTest` (assertion `EDITORIAL` voulue) | OK |
| FR-004 | Q4 | US1 #3, #4 | `QuizSearchControllerTest` | OK |
| FR-005 | Notion 2 | US2 #1..#6 | `QuizContractDriftTest` | OK (**créé en T177 avec le snapshot régénéré** — analyze A1, décision lead 2026-12-02) |
| FR-006 | Q6 | US3 #1, #3 | contrôleur + drift (`sort` sans défaut) | OK (**A9 résolu** : FR-006 précise `direction` ignoré sans `sort` — décision lead 2026-12-02) |
| FR-007 | Q6, D2 | US2 #1..#4 ; US3 #2, #4 | `QuizPersistenceAdapterArrowContractTest` | OK (**A5/X1 résolu** : contrat mobile corrigé — décision lead 2026-12-02) |
| FR-008 | Q2, D16 | US2 #1..#6 | tests métrique v1 + intégration + substituabilité (plan §D) | OK (**A1 résolu** : substituabilité normée dans FR-012 — décision lead 2026-12-02) |
| FR-009 | Q6 | US2 #5, #6 ; FR-012 | pagination exhaustive, `totalElements`, authz | OK (**A2 résolu** : tests croisés `POPULARITY`/`PLANT_COUNT` × authz normés dans FR-012 — décision lead 2026-12-02) |
| FR-010 | Q8 | SC-003 | `GetFeedUseCaseTest` (`sort = CREATED_AT`) | OK |
| FR-011 | Q4, Q6 | US4 #1, #2 | régénération (baseline `main` + port `generate.sh`) + `QuizContractDriftTest` (créé T177) ; publication `release.sh minor` | OK (analyze A1/A2/A3 — décision lead 2026-12-02) |
| FR-012 | — | couvre FR-001..FR-011 | liste de tests §FR-012 | OK (réserves **A1**, **A2**) |
| FR-013 | — | SC-007 | `EXPLAIN` documenté (`tasks.md`, `docs/liquibase-notes.md`) | OK (vérification manuelle) |
| FR-014 | T | US-T #1..#3 ; SC-007 | `DemoQuizzesSeederTest`, `DemoQuizGamesSeederTest` (plan §F.4 ; up/down idempotents **games + progression**, comptage dans la base propre du test) | OK (**A3 résolu** : story technique interne US-T — décision lead 2026-12-02 ; **analyze A8/A12** — raffinement 2026-12-02) |
| FR-015 | — | — | flow-back `./seed` | OK (doc-only ; **A4 porté par tasks T174** — commentaire `./seed`) |

### 2. Couverture

- [x] **Notion 1 — origine** : FR-001..FR-004, US1 ; `EDITORIAL` toujours `GLOBAL`, filtre par `type` existant, backfill des 3 quiz, création impossible par l'API
- [x] **Notion 2 — popularité / plantes** : FR-005..FR-009, US2 ; `POPULARITY` = `COMPLETED` (Q2), `PLANT_COUNT` = `DISTINCT` sur le quiz entier, `LEFT JOIN`/`COALESCE` (jamais exclu)
- [x] **Notion 3 — filtres visibles + reset** : côté mobile (stateless API) ; aucun contrat supplémentaire nécessaire
- [x] **Mes quiz** : FR-004 + US1 #4 ; authz inchangée (`GLOBAL OR author = caller OR FRIEND`), `SYSTEM_GENERATED` jamais listé
- [x] **Seeder enrichi** : FR-014 ; ≥ 30 quiz, dates distinctes, 4..10 espèces, ~120 parties via le cas d'usage, `up`/`down` idempotents ; **+ US-T (story technique interne, décision lead A3 — 2026-12-02)**
- [x] **SDK 0.3.0** : FR-011 + §Versionnement ; régénération solidaire, tag, publication avant validation mobile, bump mobile coordonné
- [x] **Popularité remplaçable** : FR-008 (`QuizPopularityMetric` dans `adapter.out.persistence.ranking`, bean `config`) ; test de substituabilité **normé dans FR-012** (**A1 résolu** — décision lead 2026-12-02)
- [x] **PLANT_COUNT** : FR-008 + `data-model.md` §4 ; non restreint par `taxonId`
- [x] **Départages** : FR-007 + `data-model.md` §4 ; `created_at` suit la direction, `id ASC` final ; glissement de pagination assumé (D1)
- [x] **Feed inchangé** : FR-010 ; `GetFeedUseCase` passe déjà `sort = CREATED_AT` explicitement (vérifié)
- [x] **i18n / accessibilité** : sans objet côté API ; descriptions OpenAPI en anglais, messages d'erreur existants inchangés

### 3. Cohérence inter-dépôts (spec/data-model API ↔ contrat mobile)

| Élément | API | Mobile | Verdict |
|---|---|---|---|
| Type officiel | `QuizType.EDITORIAL`, `GLOBAL`, auteur éditorial | `OFFICIAL → EDITORIAL` | OK |
| Communautaires | `type = USER_REGISTERED` | `COMMUNITY → USER_REGISTERED` | OK |
| Mes quiz | `type = USER_REGISTERED` + `author = caller` | `author = UserProfile.subject` | OK |
| Tris | `NAME`, `CREATED_AT`, `POPULARITY`, `PLANT_COUNT` | `NEWEST`, `RELEVANCE`, `POPULAR`, `PLANT_COUNT` | OK |
| `sort` absent | pertinence si `name`, sinon `CREATED_AT DESC` | même règle (RELEVANCE n'envoie pas `sort`) | OK |
| `sort` nullable | sans défaut (SDK 0.3.0) | requis par la pertinence | OK |
| `direction` | défaut `DESC` | toujours `DESC` | OK |
| Popularité | `COUNT(quiz_game WHERE status='COMPLETED')` | parties menées à terme | OK |
| Nombre de plantes | `COUNT(DISTINCT quiz_species.taxon_id)` | espèces distinctes du quiz | OK |
| Ordre | agrégats : `<critère>, created_at <dir>, id ASC` ; NAME/CREATED_AT sans `name` : `<col> <dir>, id ASC` | contrat §Ordre **corrigé (décision lead A5, 2026-12-02)** : même distinction, plus d'affirmation fausse « sur les deux chemins » | OK (**X1 résolu**) |
| Montée 0.3.0 | régénération + tag + publication avant validation | bump `libs.versions.toml` + validation sur version publiée | OK |
| Ordre de déploiement | API nouvelle **avant** `liquibase:update` ; rollback inverse | renvoi au plan API, non repris | OK, **X2** |
| Feed | paramètres/enveloppe inchangés ; items `EDITORIAL` | `QuizMapper` ignore `type` | OK |
| Quickstart | gates §Gates + curls locaux | V1..V14 (phase tasks) | OK |
| Erreurs | enum invalide → 400 | — | OK |

> **X1 = écart A5 résolu** (contrat mobile §Ordre corrigé — décision lead 2026-12-02). **X2** = l'ordre de déploiement est normé ici et seulement référencé côté mobile (informationnel, aucune décision lead).

### 4. Constitution

- [x] **Frontières de modules** : tout reste dans `quiz`/`quiz-api` ; métrique dans `adapter.out.persistence.ranking`, câblée dans `config` ; aucune jointure inter-contextes (`quiz_game`/`quiz_species` appartiennent au module `quiz`)
- [x] **Choix de plan C-A2..C-A8 consignés et cohérents** : C-A2 (métrique dans l'adapter, pas de port applicatif), C-A3 (`EDITORIAL`), C-A4 (enums tolérants : **fait, commit `b97f6c6`** — `coerceInputValues` dans `PlantaludumClient.json`, `enumUnknownDefaultCase=true` dans `generate.sh`, défauts `UNKNOWN_DEFAULT_OPEN_API` post-traités sur les modèles de réponse ; version 0.3.0 inchangée), C-A5 (auteur synthétique conservé), C-A6 (backfill restreint à `GLOBAL`), C-A7 (modifier `demo-quizzes`), C-A8 (parties via le cas d'usage)
- [x] **Architecture** : `domain` (sous-type scellé `EditorialQuiz`), `application.port`/workflows, `adapter.out.persistence`, `config` respectés ; aucun import d'implémentation d'un autre contexte
- [x] **Invariant de domaine** : `EDITORIAL ⇒ GLOBAL` par construction, `ValidationError` à la réhydratation d'une ligne non `GLOBAL` ; `when` exhaustifs (mappers, réhydratation)
- [x] **ArchUnit** : nouveau paquet `ranking` à vérifier à l'implémentation ; `EditorialAuthor.kt` prévu hors du paquet `seeders` pour respecter `seederClassesFollowConvention` ; les nouveaux `DemoQuizGamesSeeder`/`DemoQuizLikesSeeder` devront implémenter `Seeder`
- [x] **Liquibase** : changeSet de données `quiz-6-editorial-quiz-type`, aucun DDL, rollback documenté, **jamais au boot**, ordre de déploiement/rollback documenté (`docs/liquibase-notes.md`)
- [x] **Contrat + SDK** : OpenAPI et SDK régénérés ensemble, version 0.3.0, tag `sdk-v0.3.0`, publication avant validation mobile ; description `name` (FTS) et `type` corrigées
- [x] **Tests par dépôt** : `mvn -pl quiz -am test`, `mvn -pl feed -am test`, puis `mvn clean test` ; authz × type × deux chemins, migration/rollback (harnais dédié — analyze A9), agrégats, FTS + tri, pagination exhaustive, seeders (idempotence games + progression — analyze A8), anti-dérive UUID (T164) et enum/OpenAPI (créé en T177 — analyze A1)
- [x] **Pagination / concurrence** : `totalElements` exact et page exhaustive à données figées ; glissement sous compteurs mouvants assumé et documenté (D1) ; dédoublonnage client (mobile)
- [x] **Documentation / flow-back** : EXP-02A (tri explicite, libellés EXP-03/EXP-02B), `QuizController`/OpenAPI/SDK, `docs/liquibase-notes.md`, `./seed`, `docs/seeders.md`, `specs/EXP-02B` (résultats/`EXPLAIN`, assertions modifiées) ; KDoc du seeder éditorial mise à jour (plan §B.3) et nouveaux seeders documentés
- [x] **Aucun secret / configuration locale** dans `specs/` ; aucun code mobile ni `mobile/shared/build.gradle.kts` touché
- [x] **Zéro code / commit / branche / migration** en phase checklist + tasks + raffinement round 2 (seuls les dossiers `specs/` sont édités ; `tasks.md` T160–T178 écrit puis ajusté sur l'analyze)
- [x] **C-A1** : **CLOS (confirmé user 2026-12-02 : aucune version publiée)** — l'application mobile 0.2.0 n'est publiée en magasin dans aucune version : la montée coordonnée 0.3.0 ne casse donc aucun client publié. Le versionnement 0.3.0 reste **acté** dans `plan.md` §Constitution Check/§Versionnement et la publication passe par `release.sh minor` depuis `main` (analyze A3) ; seul subsiste l'accord explicite de publication (T178). Tâche flow-back T196 mobile : plus de blocage magasin.

### 5. Écarts (gravité + où corriger)

- [x] **A1 — Moyenne — test de substituabilité absent de FR-012** — **résolu (décision lead 2026-12-02)** : FR-012 norme explicitement le test de substituabilité de `QuizPopularityMetric` (métrique factice ⇒ l'adapter ordonne selon elle). Appliqué : `spec.md` FR-012.
- [x] **A2 — Faible — authz × tris d'agrégat à verrouiller** — **résolu (décision lead 2026-12-02)** : FR-012 norme les tests croisés `POPULARITY`/`PLANT_COUNT` × authz (`GLOBAL`/auteur/ami). Appliqué : `spec.md` FR-012.
- [x] **A3 — Faible — FR-014 sans scénario d'acceptance** — **résolu (décision lead 2026-12-02)** : mini story technique interne **US-T** ajoutée (3 scénarios, Independent Test), FR-014 rattaché explicitement à SC-007 et US-T. Appliqué : `spec.md` §User Story T + FR-014.
- [x] **A4 — Faible — FR-013 et FR-015 sans test** — **porté par tasks (décision lead 2026-12-02)** : `EXPLAIN` = tâche T171, commentaire `./seed` = tâche T174, docs = T175 ; vérification manuelle assumée.
- [x] **A5 — Faible — ordre NAME/CREATED_AT sans `name`** — **résolu (décision lead 2026-12-02)** : `mobile/contracts/api-contract.md` §Ordre corrigé — sans `name`, `NAME`/`CREATED_AT` restent `<col> <dir>, id ASC` (pas de `created_at` intermédiaire) ; le départage `created_at <dir>, id ASC` ne vaut que pour les tris d'agrégat et le chemin FTS avec tri explicite. FR-007 côté api était déjà correct.
- [x] **A6 — Faible — statut de versionnement périmé** — **mis à jour (décision lead 2026-12-02)** : `plan.md` §Constitution Check et §Versionnement portent « versionnement acté, **C-A1 non marqué validé** ; question “app publiée en magasin ?” à trancher au go user » ; tâche flow-back T196 (mobile) — point depuis **clos** : confirmé user 2026-12-02, aucune version publiée.
- [x] **A7 — Faible — points de plan non tranchés** — **résolu (décision lead 2026-12-02)** : `down` de `DemoQuizGamesSeeder` = suppression des **rows seedées** (`quiz_game`), **progression non compensée** (outil dev, `./seed replay` régénère) — clôture le « à confirmer avec le schéma » ; `demo-quiz-likes` = **sous-tâche optionnelle** (coupable sans impact sur SC-007). Appliqué : `plan.md` §F.2/§F.3 ; `spec.md` FR-014 + US-T #2.
- [x] **A8 — Faible — détails de livraison dans les FR** — **exception assumée et consignée (décision lead 2026-12-02)** : FR-002/FR-009/FR-011 nomment des artefacts de livraison (tranche contractuelle) ; déjà tracée §Content Quality ; aucune modification supplémentaire.
- [x] **A9 — Faible — `direction` sans `sort`** — **résolu (décision lead 2026-12-02)** : FR-006 précise que `direction` est **ignoré quand `sort` est absent**. Appliqué : `spec.md` FR-006 ; test prévu T170.
- [x] **A10 — Faible — Q7 absent** — **résolu (décision lead 2026-12-02, avec M9 mobile)** : trace « Q7 fusionnée dans Q6 » consignée dans `mobile/research.md` §0 et `mobile/spec.md` §Clarifications (métadonnée partagée).
- [x] **A11 — Info — fenêtre de déploiement** — **résolu (décision lead 2026-12-02)** : fenêtre « nouvelle API en ligne, migration non passée ⇒ `type=EDITORIAL` vide (pas d'erreur) » documentée dans `plan.md` §Versionnement + `spec.md` §Edge Cases ; inscription dans `docs/liquibase-notes.md` = **tâche flow-back T175** du `tasks.md`.
- [x] **A12 — Faible — résolubilité du seeder** — **résolu (décision lead 2026-12-02)** : vérification de la résolubilité de `UserQuizGameApi` via `ModuleApiRegistry` dans le contexte des tests de seeder inscrite comme **sous-tâche avec test (T172)**, préalable à l'écriture du seeder. Appliqué : `plan.md` §F.2.

### 6. Raffinement `tasks.md` round 2 — analyze (2026-12-02), décisions lead appliquées

Lecture préalable : `analysis.md` (écarts A1–A9 + items jaunes §9). Traçabilité des ajustements (« décision lead 2026-12-02 + analysis.md ») :

| Item analyze | Décision appliquée | Tâche(s)/lieu |
|---|---|---|
| A1 | `QuizContractDriftTest` déplacé de T164 en T177 (créé avec sa référence, le snapshot régénéré) | T164, T170, T177 ; `plan.md` §B.4 |
| A2 | Baseline de génération sur `main` (diff vide) ; API sur le port attendu par `generate.sh` (8080 par défaut) ou `servers[0].url` restauré ; syntaxe réelle `./seed up --type prod` (et `replay` par id) | T176, T177 ; `plan.md` §E.2, §Gates |
| A3 | Publication = `sdk/scripts/release.sh minor` (0.2.0 → 0.3.0), **aucun bump manuel**, exécuté **depuis `main`** après merge, au go utilisateur (accord explicite + question « app publiée en magasin ? » préalables ; le script pousse `HEAD` + tag : jamais depuis une branche de travail) | T177 (sans bump), T178 ; `plan.md` §E.3/§E.5/§Versionnement |
| A4 | Constructeur 4 paramètres (`TestPersistenceConfig` aussi) ; factice de substituabilité qui **change réellement l'ordre** (`length(name)`) ; `when sortProperty` exhaustif ; fixture `criteria()` défaut `sort = null` — adaptations de signatures de fakes autorisées si neutres d'assertion | T166, T167, T170 ; `plan.md` §D ; Notes tasks |
| A5 | `direction` **normalisée à `DESC`** quand `sort` est absent (remplace « ignorée ») — les deux chemins (criteria et natif) testés | T168, T169, T170, T176 ; `plan.md` §C.4 |
| A6 | Formule seeder corrigée `4 + (i * 5) % 7` (vraie variété 4..10) ; « ids changent » reformulé : **ids 1..10 stables** | T173 ; `plan.md` §F.1 |
| A7-analyze | Invariant levé dans l'adaptateur **avant** `EditorialQuiz.of`, via `ValidationErrors` ; « miroir SystemGenerated » rebaptisé **divergence voulue** ; pas de `requireNotNull` ; test `handle(QuizCreatedEvent(EDITORIAL+PRIVATE))` | T161 ; `plan.md` §A.4 |
| A8 | Idempotence : `down` supprime `quiz_game` **ET** `quiz_progression` des joueurs synthétiques ; `up()` commence par ce nettoyage (préambule idempotent) ; le test compte les lignes dans **sa propre base** | T172 ; `plan.md` §F.2 |
| A9 | Harnais migration : classe dédiée + **conteneur Testcontainers propre** ; `rollbackCount(1)` sur le changelog **module-local uniquement** (jamais le master) ; « re-run = 0 » vérifié en JDBC | T165 ; `plan.md` §B.5 |
| — | Lecture préalable obligatoire de `analysis.md` (items jaunes §9) avant toute tâche | Préalable de tranche (`tasks.md`) |
| — | Mobile M1-b : « publié » = tag `sdk-v0.3.0` consommé via l'`includeBuild` existant (miroir mobile, question magasin commune) | T178/couplage mobile ; `plan.md` §E.5 |

**C-A1/A6 (question magasin) : CLOS** — confirmé user 2026-12-02 : aucune version publiée ; aucune décision ci-dessus ne le rouvre.

## À cocher en phase implement (2026-12-02)

Suivi d'exécution des tâches (source normative : `tasks.md` T160–T178). Cocher au fur et à mesure ; toute case non cochée en fin de tranche doit être justifiée dans le rapport.

- [x] T160 — `QuizType.EDITORIAL`, `EditorialQuiz` (GLOBAL forcé), `when` exhaustifs (`QuizMappers`)
- [x] T161 — réhydratation `EDITORIAL` + invariant non-GLOBAL levé dans l'adaptateur via `ValidationErrors` (pas de `requireNotNull`) + test `handle(QuizCreatedEvent(EDITORIAL+PRIVATE))`
- [x] T162 — changeSet `quiz-6-editorial-quiz-type` (UPDATE + rollback) + `docs/liquibase-notes.md`
- [x] T163 — `EditorialQuizzesSeeder` en `EDITORIAL`, constante `EDITORIAL_AUTHOR_ID` hors `seeders`
- [x] T164 — `EditorialAuthorDriftTest` (littéral UUID ↔ constante ↔ `nameUUIDFromBytes`) ; `QuizContractDriftTest` **déplacé en T177**
- [x] T165 — test de migration (classe dédiée, conteneur propre, `rollbackCount(1)` module-local, « re-run = 0 » JDBC)
- [x] T166 — `QuizPopularityMetric` + `CompletedGamesPopularity` + bean + injection 4 params (`TestPersistenceConfig`) + test de substituabilité (`length(name)`)
- [x] T167 — `QuizSortField` `POPULARITY`/`PLANT_COUNT` ; `sort` nullable ; `sortProperty` exhaustif ; fixture `criteria()` → `sort = null`
- [x] T168 — `QuizController` : `sort` sans défaut ; descriptions `name`/`type`/`sort`/`direction` ; commentaire « ignored » supprimé
- [x] T169 — routage + branche native unifiée `searchNative`/`sqlFilter`/`orderBy` ; `direction` normalisée à `DESC` avant routage
- [x] T170 — tests adapter/contrôleur (agrégats, FTS × 4 tris, pagination exhaustive, authz croisée × type × deux chemins, `direction` sans `sort` sur les deux chemins)
- [x] T171 — `EXPLAIN (ANALYZE, BUFFERS)` des deux tris d'agrégat consigné dans `tasks.md` §Implémentation (+ `docs/liquibase-notes.md`)
- [x] T172 — `DemoQuizGamesSeeder` (via `UserQuizGameApi`, idempotence games **+** progression, comptage dans la base du test)
- [x] T173 — `DemoQuizzesSeeder` enrichi : 30 quiz, dates distinctes, `4 + (i * 5) % 7`, ids 1..10 stables ; likes optionnels
- [x] T174 — tests seeders + commentaire `./seed` (`mvn -N liquibase:update`)
- [x] T175 — docs `docs/seeders.md` + `docs/liquibase-notes.md` (quiz-6, fenêtre transitoire, `EXPLAIN`)
- [x] T176 — gates `mvn -pl quiz -am test`, `mvn -pl feed -am test`, `mvn clean test` ; relance locale + curls scratch
- [x] T177 — baseline OpenAPI `main` (diff vide), régénération branche (diff restreint), README SDK, `QuizContractDriftTest`, `./gradlew build`
- [ ] T178 — publication `release.sh minor` **préparée, non exécutée** ; mode opératoire consigné dans `tasks.md`

## Notes

- Vérification faite par lecture croisée de `spec.md`, `data-model.md`, `plan.md` et du miroir mobile (`spec.md`, `data-model.md`, `contracts/api-contract.md`, `plan.md`) ; faits de code recoupés : `quiz-6` est bien le prochain changeSet, `EditorialQuizzesSeeder` écrit encore `USER_REGISTERED`, le SDK 0.2.0 envoie `sort = CREATED_AT` par défaut, `GetFeedUseCase` passe `CREATED_AT`, `QuizController` a encore `sort` avec `defaultValue`.
- Constat de numérotation : les specs EXP-02A citent encore « EXP-03 » / « EXP-02B recherche d'espèce » ; l'alignement est prévu au flow-back des deux plans — aucun blocage.
- Assertions autorisées à changer : `EditorialQuizzesSeederTest` (type `EDITORIAL`) et `DemoQuizzesSeederTest` (nouveau volume) — consigné (FR-012, plan §B.6) ; **adaptations de fixtures/constructions/signatures neutres d'assertion autorisées** (analyze A4 — raffinement round 2, 2026-12-02 : défaut `criteria()` → `sort = null`, constructeur 4 paramètres de `TestPersistenceConfig`, fakes).
- Aucun autre fichier modifié, aucun commit, aucune branche.
