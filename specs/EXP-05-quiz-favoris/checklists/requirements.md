# Specification Quality Checklist: EXP-05 — Tranche API « Quiz favoris : aimer, retirer, parcourir »

**Purpose**: Validate specification completeness and quality before proceeding to tasks
**Created**: 2026-12-09
**Updated**: 2026-12-09 (phase `speckit-checklist`, Spec Kit light — **vérification seule** : aucun fichier de `spec.md`/`plan.md` modifié, aucun code, aucune branche, aucun commit ; seuls les `checklists/` sont écrits)
**Feature**: [spec.md](../spec.md)
**Plan**: [plan.md](../plan.md)
**Statut**: **Approved** (décisions gate 1 du 2026-12-08, Q1..Q6 = A) ; **`plan.md` approuvé le 2026-12-09** (gate 2 ; C-A1..C-A5 validés). La checklist consigne la couverture exigence → scénario → test planifié. **Aucun défaut bloquant** : 1 écart faible de traçabilité (A-1), 3 notes de formulation (A-2, A-3, A-4) et 1 point de robustesse d'implémentation (A-5).

## Content Quality

- [x] Focus sur le contrat observable et la sémantique (HTTP, visibilité, filtre `liked`, tri `LIKED_AT`, enveloppe `PagedResult`, additivité SDK)
- [x] Toutes les sections obligatoires complétées (Décisions normatives, État des lieux, User Scenarios, Edge Cases, FR, Key Entities, SC, Assumptions, Clarifications, Out of Scope, Traçabilité)
- [x] Décisions utilisateur Q1..Q6 intégrées ; la contradiction interne de PLANT-18 (« utilisateur connecté » vs critère 4 « sans être connecté ») est explicitement tranchée (Q1=A, §Input/§Contexte/§Clarifications) et non masquée
- [x] Aucun marqueur `[NEEDS CLARIFICATION]` ni décision produit ouverte
- [x] Exigences testables et non ambiguës ; seule réserve de formulation : précédence 400/401 non énoncée dans la FR (A-2), tranchée par le plan §B.3
- [x] Pas de détail d'implémentation hors des artefacts de livraison explicitement normés (paramètre `liked`, valeur d'enum `LIKED_AT`, `EXISTS` natif, SDK 0.5.0) — assumé pour une tranche contractuelle
- [x] Périmètre borné (Out of Scope : renommage like → favorite, device id, `isLiked`, pagination de la liste brute, compteurs de likes, suppression de quiz, détail EXP-04)

## Requirement Completeness

- [x] **Critère PLANT-18.1 (ajouter/retirer un favori)** couvert : US1 #1..#6, FR-003
- [x] **Critère PLANT-18.2 / PLANT-53 (section dédiée, parcourir)** couvert : US2 #1..#7, FR-004
- [x] **Critère PLANT-18.3 (état sauvegardé entre sessions)** couvert côté API : like persisté (`quiz_like`), liste brute relue (FR-005) ; la persistance anonyme relève du miroir mobile (FR-001)
- [x] **Critère PLANT-18.4 (favoris sans être connecté)** couvert **par exclusion explicite** : FR-001 (aucun device id, aucun endpoint ouvert) ; satisfaction côté mobile (miroir)
- [x] **Authz jamais élargie** couverte : FR-003 (like borné par la visibilité), FR-004 (filtre `liked` ANDé au groupe d'autorisation), US1 #4, US2 #1, SC-001/SC-002
- [x] **Liste brute conservée pour l'hydratation / merge** couverte : FR-005, US3 #2
- [x] **Aucun `isLiked` dans les réponses** couvert : FR-006, US3 #1
- [x] **Contrat + SDK solidaires, 0.5.0 additif, publié avant validation mobile** couvert : FR-007, US4 #1/#2, SC-004
- [x] **Tests** couverts : FR-008 (domaine, use case, persistance, contrôleur, web, contrat, ArchUnit) ; **`EXPLAIN`** : FR-009, SC-006
- [x] Success criteria mesurables (SC-001..SC-006)
- [x] Scénarios d'acceptation définis (US1 6, US2 7, US3 2, US4 2)
- [x] Edge cases identifiés (double-tap 409/404 tolérés, favori devenu invisible, like orphelin, `liked` anonyme, `EXPLAIN`/index, filtre + tri d'agrégat, fenêtre de déploiement)
- [x] Dependencies/assumptions identifiées (échelle MVP, aucun client `quiz-likes` aujourd'hui, aucune migration, montée additive, choix de plan)

## Feature Readiness

- [x] Chaque FR a un scénario et/ou un test/gate planifié — matrice §1 ; seules FR-002, FR-007 et FR-009 sont des exigences de documentation/livraison (statut `traceable`)
- [x] Les scénarios couvrent les flux principaux (toggle + authz, liste paginée ordonnée, hydratation, publication du contrat)
- [x] Les invariants de constitution sont respectés (matrice §6)
- [x] Les flow-backs sont consignés côté api (EXP-01, EXP-02A, EXP-02B, EXP-02C, docs) — exécution planifiée en fin de tranche (§5)
- [x] Les décisions Q1..Q6 et les choix C-A1..C-A5 sont reflétés sans contradiction résiduelle détectée ; seule réserve : C-A2 non énuméré dans §Assumptions (A-1)

## Phase checklist — vérification des exigences (2026-12-09)

### 0. Vocabulaire des statuts

| Statut | Sens |
|---|---|
| `covered` | au moins un scénario d'acceptation **et** au moins un test planifié nommé (plan §F) |
| `testable` | scénario présent, preuve planifiée **partielle** (diff de contrat) ou **manuelle** (gate, `EXPLAIN`) |
| `traceable` | pas de scénario direct ; exigence de livraison/documentation suivie par une gate ou un flow-back |

### 1. Matrice FR → décision → scénario → test planifié

| FR | Décision / défaut | Scénario(s) | Test / gate planifié | Statut |
|---|---|---|---|---|
| FR-001 | Q1=A (anonymes hors serveur) | US1 #6 ; US3 #1/#2 | test web `QuizLikeTest` : 401 sur les trois endpoints anonymes ; non-régression `SecurityConfig` (search/feed seuls `permitAll`) | **covered** |
| FR-002 | Q2=A (like serveur / favori produit) | — (aucune modification de contrat) | `docs/roles-and-permissions.md` + `sdk/README.md` : équivalence écrite, renvoi à la spec ; diff de contrat = aucun renommage | **traceable** (doc) |
| FR-003 | C-A1 (404), C-A2 (UNLISTED tiers refusé) | US1 #1..#5 | `QuizPlayDomainTest` (`isVisibleTo` : type × visibilité × auteur/ami/tiers) ; `QuizPlayUseCaseTest` (visible/invisible, ami accepté vs en attente, déjà liké invisible ⇒ 409, échec `FriendshipApi`) ; `QuizLikeTest` (`PRIVATE` tiers ⇒ 404, son propre quiz, `FRIEND` avant/après acceptation) | **covered** |
| FR-004 | Q3=A ; C-A3 (LIKED_AT prime), C-A4 (400), C-A5 (branche native) | US2 #1..#7 ; US3 #1 | `QuizPersistenceAdapterArrowContractTest` (exactitude, likes d'autrui ignorés, favori invisible absent, `totalElements`, ordre défaut/ASC/égalités, pages sans doublon, combinés `name`/`type`/`taxonId`/`POPULARITY`/`PLANT_COUNT`, `callerId == null` ⇒ vide) ; `QuizSearchControllerTest` (relais, 401, 400) ; `QuizLikeTest` (`search?liked=true` 200 ordonné / 401 anonyme) ; `QuizContractDriftTest` | **covered** |
| FR-005 | Q3=A (liste brute conservée) | US3 #2 | diff de contrat `getLikedQuizzes` (aucun changement de modèle/paramètre) + description OpenAPI « raw list, order not guaranteed » | **testable** (diff/doc) |
| FR-006 | Q6=A (pas d'`isLiked`) | US3 #1 | diff de contrat `QuizDtoOut` (search + feed) + `QuizContractDriftTest` | **testable** (diff) |
| FR-007 | — (livraison SDK) | US4 #1/#2 | régénération solidaire (baseline `main` diff vide puis diff restreint), `QuizContractDriftTest`, `./gradlew build` dans `sdk/`, publication `sdk/scripts/release.sh minor` (tag `sdk-v0.5.0`, go user, depuis `main`) | **traceable** (gate de publication) |
| FR-008 | méta-exigence de tests | couvre FR-001..FR-007 | plan §F : domaine, use case, persistance, contrôleur, **web** (premier `QuizLikeTest`), contrat, ArchUnit (`DependencyRuleTests` verts sans modification) | **covered** |
| FR-009 | documentation | SC-006 | `docs/roles-and-permissions.md` (trois endpoints, règle de visibilité, `liked` authentifié) ; `docs/liquibase-notes.md` = rien (consigné) ; `EXPLAIN (ANALYZE, BUFFERS)` du chemin `liked` consigné dans `tasks.md` | **traceable** (doc + manuel) |

**Success criteria** : SC-001 `covered` (US2 + adapter) ; SC-002 `covered` (US1 + use case/web + non-régression des deux tests like) ; SC-003 `testable` (diff de contrat + absence de changeSet) ; SC-004 `traceable` (gate de publication) ; SC-005 `traceable` (gates Maven) ; SC-006 `testable` (`EXPLAIN` + doc, vérification manuelle).

**Revue FR par FR (cohérence interne)** : FR-001 ↔ US1 #6 + US3 #1/#2 + plan §A/§D.1 — aucun chemin serveur anonyme n'est introduit. FR-002 ↔ §Contexte + Q2 + plan §D.1 — aucun renommage, équivalence référencée. FR-003 ↔ US1 #1..#5 + plan §A.1 — l'ordre (b) 409 avant (c) 404 est cohérent avec US1 #2 et l'edge case « double-tap ». FR-004 ↔ US2 #1..#7 + plan §B/§C — 401/400 avant le module, normalisation `liked && sort == null ⇒ LIKED_AT/DESC`, `EXISTS` ANDé, `COUNT` sur le même `WHERE`, défense en profondeur `liked && callerId == null` ⇒ page vide. FR-005 ↔ US3 #2 + plan §D.2 — contrat inchangé et ordre non contractuel documenté. FR-006 ↔ US3 #1 + plan §E — preuve par diff. FR-007 ↔ US4 #1/#2 + plan §E (`QuizContractDriftTest` rouge dès l'ajout de `LIKED_AT` ⇒ enum et snapshot dans le même commit). FR-008 ↔ plan §F. FR-009 ↔ SC-006 + plan §D.3. Aucune contradiction interne détectée.

### 2. Critères Linear

| Issue | Critère | Couverture API | Verdict |
|---|---|---|---|
| PLANT-18 | « action ajouter/retirer des favoris sur chaque quiz » | US1, FR-003 (écriture existante, désormais bornée par la visibilité) | couvert |
| PLANT-18 | « quiz favoris accessibles depuis une section dédiée » (PLANT-53) | US2, FR-004 (filtre + tri sur la recherche) | couvert |
| PLANT-18 | « état favori sauvegardé entre les sessions » | FR-005 (`quiz_like` durable, liste brute relue) ; anonyme = mobile | couvert (partie serveur) |
| PLANT-18 | « possible de mettre des quiz en favoris sans être connecté » | FR-001 : **hors API**, porté par la persistance locale mobile (miroir `mobile/specs/005`) | couvert par exclusion explicite |
| PLANT-53 | « parcourir les quiz mis en favoris » | US2, FR-004 (`liked` + `LIKED_AT`, cartes enrichies) | couvert |

### 3. Décisions gate 1 (Q1..Q6) — reflètement et contradictions

| Décision | Où (api) | Contradiction ? |
|---|---|---|
| Q1=A — favoris anonymes locaux, connectés = likes serveur | §Décisions, FR-001, §Contexte, US1 #6, plan §A | aucune ; la contradiction PLANT-18 est explicitement traitée (encadré §Input) |
| Q2=A — « like » serveur / « favori » produit | §Décisions, FR-002, §Contexte, plan §D.1 | aucune en substance ; réserve de formulation A-4 (portée « une seule fois ») |
| Q3=A — `liked` + `LIKED_AT` sur `search`, liste brute conservée | §Décisions, FR-004/FR-005, US2, US3 #2, plan §B/§C | aucune |
| Q4=A — écran dédié mobile sans filtre/tri | §Décisions (aucun effet serveur au-delà de Q3), §Traçabilité | aucune |
| Q5=A — merge au login + file hors ligne minimale | §Décisions, FR-003 (409/404 tolérés), FR-005, plan §A.2 | aucune |
| Q6=A — `GET /quiz-likes` une fois par session + store local | §Décisions, FR-005/FR-006, US3, plan §D.2 | aucune (aucun champ de réponse ajouté) |

### 4. Choix de plan gate 2 (C-A1..C-A5) — validés le 2026-12-09

| Choix | Ancrage dans les FR / décisions | Verdict |
|---|---|---|
| C-A1 — 404 (et non 403) pour un like sur quiz invisible | FR-003, US1 #4, SC-002 | cohérent (ne révèle pas l'existence) |
| C-A2 — `UNLISTED` d'un tiers refusé | FR-003 (« tout le reste, dont `UNLISTED` d'un tiers »), US1 #4 | cohérent ; **non énuméré dans §Assumptions** (A-1) |
| C-A3 — `LIKED_AT` prime sur la pertinence (`liked=true` sans `sort`, même avec `name`) | FR-004, US2 #5, edge « terme très large combiné » | cohérent |
| C-A4 — `sort=LIKED_AT` sans `liked=true` ⇒ 400 | FR-004, US2 #3 | cohérent ; précédence avec le 401 non énoncée dans la spec (A-2) |
| C-A5 — toute requête `liked` passe par la branche native | FR-004, plan §C.2/§C.5 | cohérent (une seule implémentation du prédicat ; branche Criteria intacte) |

### 5. Flow-backs

| Flow-back | Consigné côté nouvel artefact (api) | État du document amont |
|---|---|---|
| EXP-01 — les cartes du feed restent sans action hors le cœur (côté mobile) | spec §Traçabilité, plan §Ordre d'exécution | **non appliqué** : prévu en fin de tranche (le feed lui-même est inchangé) |
| EXP-02A / EXP-02B — `liked` rejoint les filtres de recherche, pertinence/tris inchangés | spec §Traçabilité, plan §Ordre d'exécution | **non appliqué** : prévu en fin de tranche |
| EXP-02C — `liked` se combine à la recherche par auteur | spec §Traçabilité | **non appliqué** : prévu en fin de tranche |
| Docs (`roles-and-permissions.md`, `liquibase-notes.md`, README SDK) | FR-002/FR-007/FR-009, plan §D/§E | prévus (fichiers existants ; sections à ajouter) |

### 6. Invariants de constitution

| Invariant | Où | Verdict |
|---|---|---|
| Chaîne Spec Kit (`specify → clarify → plan → checklist → tasks → analyze → implement`) | Statut spec/plan ; checklist avant `tasks.md` (non créé) | **respecté** |
| Frontières Maven (`quiz`, `quiz-api`) ; amis via `FriendshipApi` (`user-api`) | FR-003, plan §A.3/§Constitution Check ; `resolveFriendIds` existe déjà dans `SearchQuizzesUseCase` (l. 111-115) | **respecté** — le nouvel extrait `FriendIds.kt` reste interne au module `quiz` |
| ArchUnit conservé/renforcé, aucun nouveau paquet | FR-008, plan §Constitution Check/§F (`DependencyRuleTests` verts sans modification) | **respecté** |
| Liquibase : changement de schéma avec rollback, jamais au boot | **aucun changeSet** ; `quiz_like.liked_at` et `uq_quiz_like_user_quiz` existent (vérifiés) ; `docs/liquibase-notes.md` inchangé | **respecté** |
| Contrat OpenAPI + SDK régénérés ensemble, publiés avant validation mobile | FR-007, US4, SC-004, plan §E ; `sdk/build.gradle.kts` = `0.4.0` (vérifié) ⇒ `release.sh minor` donne `0.5.0` | **respecté** (publication sous go explicite, depuis `main` propre) |
| Permissions, tri par défaut, erreurs précisés | FR-001/FR-003/FR-004, plan §A/§B/§C (401, 400, 404, 409, ordre total) | **respecté** |
| Tests ciblés par contexte puis `mvn clean test` | FR-008, SC-005, plan §Gates | **respecté** |
| Périmètre MVP ; aucune relation Amis nouvelle | plan §Constitution Check ; `FRIEND` préexistant (EXP-02A/02B/02C), aucune création/altération d'amitié dans EXP-05 | **respecté** |
| Aucun secret ni configuration locale dans `specs/` | spec/plan | **respecté** |
| Aucun code, commit, branche, migration en phase checklist | cette checklist | **respecté** |

### 7. Couverture des tests planifiés — points non couverts

- [x] Like/unlike : 201 / 409 / 204 / 404 et tolérance de toggle — plan §F (use case + web)
- [x] Authz × like : quiz visible/invisible, auteur, ami accepté/attente, `SYSTEM_GENERATED`, anonyme — plan §A/§F
- [x] Filtre `liked` : exactitude, AND authz, favori invisible absent, `totalElements`, `callerId == null` ⇒ vide — plan §F
- [x] Tri `LIKED_AT` : défaut, ASC, égalités de `liked_at`, pages stables — plan §F
- [x] Combinaisons `liked` × `name` / `type` / `origin` (via `type`) / `taxonId` / tris d'agrégat — plan §F
- [x] Contrat : anti-dérive enum (`LIKED_AT`) + paramètre `liked` booléen optionnel défaut `false` — plan §E.3
- [x] Web : premier test d'intégration du contrôleur like (`QuizLikeTest`) — plan §F
- [x] Archi : `DependencyRuleTests` sans modification — plan §F
- [x] **Aucun test automatisé de performance** : SC-006 repose sur un `EXPLAIN` manuel — **consigné le 2026-12-09** dans `tasks.md` §Implémentation (aucun index, volume MVP)
- [ ] **Publication SDK non automatisable** : gate manuelle `release.sh minor` + go utilisateur (assumé)
- [x] **A-5** : résolu en implémentation (2026-12-09) — garde de module `LIKED_AT` sans `liked` ⇒ page vide dans `QuizPersistenceAdapter.search`, testée par `QuizPersistenceAdapterArrowContractTest` (tasks T258/T259)

### 8. Défauts constatés

- **A-1 — Faible — C-A2 absent de l'énumération §Assumptions.** La spec énumère cinq choix de plan (« 404 », « `EXISTS` natif », « 401 anonyme / 400 `LIKED_AT` », « `LIKED_AT` prime », « test web dans `server` ») et omet C-A2 (`UNLISTED` d'un tiers refusé), alors que le plan le liste et le valide. La règle est bien normative ailleurs (FR-003, US1 #4) : ce n'est pas une contradiction, seulement une traçabilité incomplète. Lieu : `spec.md` §Assumptions (l. 182) vs `plan.md` §Choix contestables (l. 170). **Rapporté pour décision (non corrigé).**
- **A-2 — Faible — précédence 400 / 401 non énoncée.** FR-004 pose deux règles indépendantes (`liked=true` sans identité ⇒ 401 ; `sort=LIKED_AT` sans `liked` ⇒ 400). Un appel anonyme `?sort=LIKED_AT` sans `liked` satisfait les deux. Le plan tranche (401 d'abord, §B.3) et US2 #4 ne parle que du cas `liked=true` : le contrat livré est donc déterministe, mais la spec ne l'écrit pas. Lieu : `spec.md` FR-004 vs `plan.md` §B.3. **Rapporté (non corrigé).**
- **A-3 — Info — FR-002 « documentée une seule fois, ici » vs plan §Couverture des FR.** La FR exige une documentation unique de l'équivalence like = favori ; le plan prévoit de l'écrire aussi dans `sdk/README.md` et `docs/roles-and-permissions.md`. Lecture cohérente = définition normative unique + renvois, mais la formulation prête à confusion. Lieu : `spec.md` FR-002 vs `plan.md` l. 39. **Rapporté (non corrigé).**
- **A-4 — Info — formulations « *(plan)* … contestables à la gate 2 » périmées.** L'intro §Requirements et les parenthèses de FR-003/FR-004 renvoient encore à la gate 2 comme à venir, alors que le plan est approuvé le 2026-12-09 (Statut spec/plan). Purement rédactionnel. Lieu : `spec.md` l. 145, 151, 152. **Rapporté (non corrigé pour ne pas modifier la spec en phase checklist).**
- **A-5 — Faible (robustesse d'implémentation) — `sort=LIKED_AT` sans `liked` non gardé au niveau module.** Le 400 est porté par le contrôleur (plan §B.3) ; la défense en profondeur du plan ne couvre que `liked && callerId == null` ⇒ page vide (§C.3). Un appel interne au module avec `sort = LIKED_AT, liked = false` atteindrait `metricJoin(LIKED_AT)` sans paramètre `:likedBy`. Aucune FR n'exige cette garde (aucun appelant interne prévu) : point à traiter en `tasks`/implémentation (guard ou test), pas une incohérence de spec. Lieu : `plan.md` §C.3. **Rapporté (non corrigé).**

### 9. Ce qui a été lu pour vérifier

- `api/specs/EXP-05-quiz-favoris/spec.md` (208 l.) et `plan.md` (173 l.), intégralement.
- `mobile/specs/005-quiz-favoris/spec.md` (204 l.) et `plan.md` (254 l.), intégralement (miroir des décisions, FR-014, SDK 0.5.0, i18n, Room 3 → 4).
- Specs amont citées : `api/specs/EXP-01-parcourir-quiz/spec.md` (Out of Scope « favoris (EXP-05) », l. 193), `api/specs/EXP-02A-rechercher-quiz/spec.md` (l. 221), `mobile/specs/001-parcourir-quiz-disponibles/spec.md` (FR-010 l. 138, l. 170/188), `mobile/specs/002-rechercher-quiz/spec.md` (FR-011 l. 139), `003` (l. 243), `004` (l. 169).
- Checklists de convention : `api/specs/EXP-02B-filtrer-trier-quiz/checklists/requirements.md`, `mobile/specs/003-filtrer-trier-quiz/checklists/requirements.md`, `api/specs/EXP-02C-rechercher-quiz-par-auteur/checklists/requirements.md`, `mobile/specs/004-rechercher-quiz-par-auteur/checklists/requirements.md`.
- Constitutions : `api/.specify/memory/constitution.md` (l. 25-54), `mobile/.specify/memory/constitution.md` (l. 25-57), `api/AGENTS.md`.
- Code recoupé en lecture seule : `UserQuizLikeController.kt` (`@PreAuthorize(HasRole.USER)`, 201/409, 204/404, liste brute), `LikeQuizUseCase.kt` (`BuildLikeStep` = `findById` puis doublon, **aucune** vérification de visibilité), `QuizController.search` (`sort` sans défaut, `size` défaut 20, `includeTaxon`/`includeTaxonPreview`/`includeAuthor`), `SecurityConfig.kt` (search + feed `permitAll`, reste `authenticated()`), `QuizPersistenceAdapter.kt` (routage natif par `name`/`POPULARITY`/`PLANT_COUNT`, `sqlFilter` l. 193, `metricJoin` l. 232, `orderBy` l. 245 avec `checkNotNull(tsQuery)` sur `sort == null`, `sortProperty` l. 298), `QuizApi.kt` (`QuizSortField` l. 34 = NAME/CREATED_AT/POPULARITY/PLANT_COUNT ; `SearchQuizzesQuery` l. 42), `QuizSearchCriteria.kt` (l. 14, aucun `liked`), `SearchQuizzesUseCase.resolveFriendIds` (l. 111-115, filtre `ACCEPTED`), `GetFeedUseCase` (passe `CREATED_AT`, pas `liked`), `QuizContractDriftTest.kt` (enum `sort` = `QuizSortField.entries`, `sort` sans défaut), SDK `QuizzesApi.searchQuizzes` (paramètres nullables avec défauts, donc paramètre `liked` additif en dernière position), `SortSearchQuizzes` (4 valeurs), `QuizLikesApi` (`likeQuiz`/`unlikeQuiz`/`getLikedQuizzes`), `sdk/build.gradle.kts` (l. 9 = `0.4.0`), `sdk/scripts/release.sh` + `generate.sh` présents, `docs/roles-and-permissions.md` (**0** occurrence de `quiz-likes`), `docs/liquibase-notes.md`, `server/.../web/integration/quiz/` (`QuizPlayTest`, `QuizSearchTest`, pas de `QuizLikeTest`), `BaseWebTest.kt`, `QuizPersistenceAdapterArrowContractTest.kt`, `QuizPlayPersistenceAdapterArrowContractTest.kt`, `QuizPlayDomainTest.kt`, `mobile/gradle/libs.versions.toml` (l. 20 = SDK `0.4.0`).

## Notes

- Vérification faite par lecture croisée spec ↔ plan ↔ spec/plan mobile ↔ specs amont ↔ constitution ↔ code (lecture seule). Aucun fichier hors `checklists/` écrit ; aucun commit, aucune branche.
- FR-002, FR-007 et FR-009 sont `traceable` par nature (documentation et gate de livraison) ; ce ne sont pas des FR sans preuve.
- Les C-A1..C-A5 sont validés à la gate 2 et cohérents avec les FR ; seul C-A2 n'est pas repris dans l'énumération §Assumptions (A-1, non bloquant).
- Le contrat est cohérent de bout en bout avec le miroir mobile : `liked` booléen défaut `false`, `LIKED_AT` optionnel, `includeTaxon`/`includeTaxonPreview`/`includeAuthor` déjà publiés, liste brute `GET /quiz-likes` conservée pour l'hydratation, 409/404 tolérés côté client, SDK `0.5.0` additif publié avant validation mobile.
