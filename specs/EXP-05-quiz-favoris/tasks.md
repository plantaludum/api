# Tasks: EXP-05 — Tranche API « Quiz favoris : aimer, retirer, parcourir »

**Input**: Design documents from `specs/EXP-05-quiz-favoris/`

**Prerequisites**: `spec.md` (Approved, amendé post-checklist 2026-12-09), `plan.md` (approuvé gate 2 du 2026-12-09), `checklists/requirements.md`

**Feature**: tranche `api` de EXP-05 (Linear **PLANT-18** + **PLANT-53**). Quatre livraisons : (1) le like est **borné par la visibilité** du quiz ; (2) `GET /api/v1/quizzes/search` gagne **`liked`** + **`LIKED_AT`** dans la branche SQL native existante ; (3) contrat, SDK **0.5.0** additif et documentation ; (4) **premier test web** du contrôleur like. **Aucun DDL, aucun changeSet Liquibase, aucun changement de réponse** (`QuizDtoOut`, feed). `feed` n'est pas modifié.

**Tests**: inclus (constitution : domaine, use case, persistance, contrôleur, web, contrat, ArchUnit ; gates ciblées puis `mvn clean test` — piège du cache `kotlin-ic`, `clean` exigé).

**Repo tag**: chaque tâche porte `[api]` ; les tâches mobiles (T280–T305) vivent dans `mobile/specs/005-quiz-favoris/tasks.md`.

**Numérotation**: bloc EXP-05. Dernier ID utilisé côté api : **T224** (EXP-02C) ; cette tranche occupe **T250–T268**, le mobile **T280–T305**. Aucun ID réutilisé.

## Format: `[ID] [P?] [Story?] [api] Description`

- **[P]**: parallélisable (fichiers différents, pas de dépendance bloquante)
- **[Story]**: US-api1 (aimer/retirer borné par la visibilité), US-api2 (filtre `liked` + tri `LIKED_AT`), US-api3 (invariance des lectures), US-api4 (contrat OpenAPI + SDK 0.5.0)
- **Chemins**: relatifs à `api/`

## Couverture FR → tâches

| FR / SC | Tâches |
|---|---|
| FR-001 (`HasRole.USER`, aucun anonyme) | T255 (401 ×3), T267 (non-régression `SecurityConfig`) |
| FR-002 (like = favori, définition unique + renvois) | T264 (README SDK), T266 (roles-and-permissions) |
| FR-003 (`isVisibleTo`, 404, 409 avant 404) | T251, T252, T253, T254, T255 |
| FR-004 (`liked`, `LIKED_AT`, 401/400, ordre total) | T256, T257, T258, T259, T260, T261 |
| FR-005 (liste brute inchangée, ordre non contractuel) | T263, T264 |
| FR-006 (aucun `isLiked`) | T263, T267 |
| FR-007 (OpenAPI + SDK 0.5.0 solidaires, publiés avant mobile) | T262, T264, T265 |
| FR-008 (tests dont web + ArchUnit) | T254, T255, T259, T260, T262, T267 |
| FR-009 (docs + EXPLAIN) | T261, T266 |
| SC-001..SC-006 | T255, T259, T261, T262, T263, T267 |

---

## Phase 1: Setup

- [ ] T250 [api] **Préalable de tranche** : créer la branche `feat/exp-05-quiz-favoris` depuis `main` (arbre propre ; seuls `.specify/presets/` et `.specify/workflows/.cache/` non trackés — jamais indexés), committer `specs/EXP-05-quiz-favoris/` **par chemins explicites**, puis établir la baseline `mvn -q -pl quiz -am test`. Vérifier `git status --porcelain sdk/` **vide** (baseline SDK = diff vide) et l'absence de fichier source non commité à préserver. Confirmer la lecture de `spec.md` + `plan.md` amendés du 2026-12-09 (A-1..A-5, M-1..M-5). **Ne créer aucun changeSet** (`quiz_like.liked_at` et `uq_quiz_like_user_quiz (user_id, quiz_id)` existent — vérifiés en `plan.md` §Technical Context).

**Checkpoint** : baseline verte, SDK byte-identique, point d'insertion confirmé, aucun DDL prévu.

---

## Phase 2: A — Like borné par la visibilité (US-api1, Priority P1) 🎯

**Goal** : `POST /api/v1/quiz-likes` refuse (404 `QUIZ_NOT_FOUND`) un quiz que l'appelant ne peut pas voir, avec **la même règle d'autorisation que la recherche** ; un re-POST d'un like existant reste 409 même si le quiz est devenu invisible ; l'unlike reste toujours permis.

- [ ] T251 [P] [US-api1] [api] **Extraire la définition unique d'« ami »** : `quiz/src/main/kotlin/org/plantaludum/base/quiz/application/workflows/FriendIds.kt` (NOUVEAU) — `internal suspend fun acceptedFriendIds(friendshipApi: FriendshipApi, callerId: String?): Either<ApplicationError, Set<String>>`, corps déplacé **à l'identique** de `SearchQuizzesUseCase.resolveFriendIds` (l. 111-115 : `getFriends`, filtre `FriendshipStatusDto.ACCEPTED`, résolution `userA`/`userB`, `emptySet()` si anonyme). `SearchQuizzesUseCase` l'appelle sans changer son comportement. Gate : `mvn -pl quiz -am test` ; **aucune assertion modifiée** (`SearchQuizzesUseCaseTest` vert tel quel). *(plan §A.3 ; FR-003)*

- [ ] T252 [US-api1] [api] **Prédicat de domaine** : `quiz/src/main/kotlin/org/plantaludum/base/quiz/domain/Quiz.kt` — `internal fun Quiz.isVisibleTo(userId: String, friendIds: Set<String>): Boolean`, `when` **exhaustif** sur le type scellé : `EditorialQuiz → true` ; `UserRegisteredQuiz → visibility == GLOBAL || author.value == userId || (visibility == FRIEND && author.value in friendIds)` ; `SystemGeneratedQuiz → false` (même pour son destinataire). KDoc « mirrors the search authorization group ». Tests `QuizPlayDomainTest` : matrice type × visibilité × auteur/ami/tiers — `EditorialQuiz` toujours vrai ; `UserRegisteredQuiz` : `GLOBAL` (tiers) vrai, `UNLISTED`/`PRIVATE` d'un tiers **faux**, propre `UNLISTED`/`PRIVATE` vrai, `FRIEND` d'un ami **vrai**, `FRIEND` d'un non-ami **faux** ; `SystemGeneratedQuiz` faux y compris pour `assignedTo`. Gate : `mvn -pl quiz -am test -Dtest=QuizPlayDomainTest`. *(plan §A.1 ; FR-003 ; US1 #4 ; SC-002)*

- [ ] T253 [US-api1] [api] **Workflow du like** : `application/workflows/like/LikeQuizUseCase.kt` — `LikeQuizUseCase` reçoit `friendshipApi: FriendshipApi` ; `BuildLikeStep` exécute, **dans cet ordre** : (a) `findQuizPort.findById` → `QUIZ_NOT_FOUND` ; (b) `findByUserAndQuiz` existant → `QUIZ_ALREADY_LIKED` (**avant** la visibilité : re-POST idempotent-tolérant) ; (c) amis résolus **seulement** si le quiz est `UserRegisteredQuiz` de visibilité `FRIEND` d'un **autre** auteur (via `acceptedFriendIds` de T251) ; un échec de `FriendshipApi` **fait échouer le like** (erreur de workflow dédiée, code mappé dans `QuizUseCaseErrorMappings` — jamais de repli permissif ; ne pas réutiliser `ValidationError`, qui donnerait un 400 trompeur) ; (d) `isVisibleTo` faux ⇒ `QUIZ_NOT_FOUND` — **même code et même message** qu'un id inconnu. `UnlikeQuizUseCase` **inchangé** (retrait toujours possible). Câblage : `config/QuizApiConfig.quizLikeApiRegistration` injecte `friendshipApi` (dépendance `user-api` déjà présente pour la recherche). Contrat : `@ApiResponse(responseCode = "404", …)` sur `likeQuiz` dans `UserQuizLikeController`. Gate : `mvn -pl quiz -am test` (compilation + tests existants adaptés **en construction seulement**). *(plan §A.2/§A.4/§A.6 ; FR-003 ; C-A1/C-A2)*

- [ ] T254 [US-api1] [api] **Tests du cas d'usage** : `quiz/src/test/.../application/workflows/QuizPlayUseCaseTest.kt` — visible `GLOBAL`/propre/`FRIEND` d'ami accepté ⇒ like créé ; `PRIVATE` et `UNLISTED` d'un tiers, `FRIEND` d'une demande **en attente**, `SYSTEM_GENERATED` ⇒ `QuizNotFoundError` ; **déjà liké + devenu invisible ⇒ 409** ; échec `FriendshipApi` ⇒ erreur (aucun like) ; `unlike` d'un quiz invisible ⇒ 204/`Right` (inchangé). Les assertions existantes 201/409/404 restent **intactes** (seules les constructions changent). Gate : `mvn -pl quiz -am test -Dtest=QuizPlayUseCaseTest`. *(plan §F ; FR-008 ; US1 #1..#5)*

- [ ] T255 [US-api1] [api] **Premier test web du contrôleur like** (lacune actuelle) : `server/src/test/kotlin/org/plantaludum/base/web/integration/quiz/QuizLikeTest.kt` (NOUVEAU, sur `BaseWebTest`) + helper `delete(path, token)` dans `server/src/test/.../test/BaseWebTest.kt`. Scénarios : **401** sur `POST`/`DELETE`/`GET /api/v1/quiz-likes` sans jeton ; **201 → 409 → GET (1 ligne) → 204 → 404** ; like d'un `PRIVATE` d'un tiers ⇒ **404** (et aucune ligne créée) ; like de son propre quiz ⇒ 201 ; `FRIEND` d'un ami **avant** acceptation ⇒ 404, **après** ⇒ 201 ; quiz inexistant ⇒ 404. Deux comptes de test + fixture d'amitié (motif `QuizSearchTest`). Le cas **`search?liked=true`** (200 ordonné / 401 anonyme) est ajouté par T263, une fois le filtre livré. Gate : `mvn -pl server -am test -Dtest=QuizLikeTest`. *(plan §F ; FR-001/FR-003/FR-008 ; SC-002 ; US1 #6)*

**Checkpoint** : un quiz invisible ne peut plus être liké (404, sans révéler l'existence) ; 409 prioritaire pour un like existant ; unlike toujours possible ; contrôleur like couvert par un test web ; `mvn -pl quiz -am test` et `mvn -pl server -am test -Dtest=QuizLikeTest` verts.

---

## Phase 3: B + C — Filtre `liked` + tri `LIKED_AT` (US-api2, Priority P1) 🎯

**Goal** : `GET /api/v1/quizzes/search?liked=true` renvoie exactement les quiz likés **par l'appelant et visibles pour lui**, paginés, ordonnés `liked_at DESC, created_at DESC, id ASC` ; `sort=LIKED_AT` fonctionne seul (400 sinon) ; anonyme ⇒ 401.

> ⚠️ **Aucun commit intermédiaire de cette phase avant T262** : ajouter `LIKED_AT` à `QuizSortField` rend `QuizContractDriftTest` **rouge** tant que `sdk/specs/api-docs.json` n'est pas régénéré. L'enum et le snapshot régénéré partent dans **le même commit** (`feat(quiz): list liked quizzes through search`, T262). En attendant, les gates de phase sont ciblées (`compile` + `-Dtest=…`) ; `mvn -pl quiz -am test` complet n'est exigé qu'après T262.

- [ ] T256 [US-api2] [api] **Contrat et relais** : `quiz-api/src/main/kotlin/org/plantaludum/base/quiz/application/port/in/QuizApi.kt` — `QuizSortField` gagne **`LIKED_AT`** (KDoc + `@Schema` : « only meaningful with `liked=true` ; falls back to `liked_at DESC` when no sort is given ») ; `SearchQuizzesQuery.liked: Boolean = false`. `quiz/.../application/port/out/QuizSearchCriteria.kt` — `liked: Boolean = false` (KDoc : prédicat `EXISTS` ANDé à l'autorisation). `SearchQuizzesUseCase.toCriteria` relaie `liked`. `GetFeedUseCase` **inchangé** (défaut `false`). Gate : `mvn -pl quiz -am -DskipTests compile` + `mvn -pl quiz -am test -Dtest=SearchQuizzesUseCaseTest`. *(plan §B.1/§B.2 ; FR-004 ; C-A5)*

- [ ] T257 [US-api2] [api] **Contrôleur** : `quiz/.../adapter/in/web/api/v1/QuizController.kt` — paramètre `liked` **en dernière position**, `@RequestParam(required = false, defaultValue = "false") liked: Boolean = false` (les appels existants des tests restent valides). Avant d'appeler le module, **dans cet ordre** : (1) `(liked || sort == QuizSortField.LIKED_AT) && user == null` ⇒ **401** avec en-tête `WWW-Authenticate: Bearer` et corps `ApplicationError.Unauthorized` ; (2) `sort == LIKED_AT && !liked` ⇒ **400** `ApplicationError.Validation` (précédence 401 d'abord, A-2). Descriptions OpenAPI : `liked` (« only the caller's liked quizzes; visibility-bounded; requires authentication »), `sort` (ajouter `LIKED_AT`), `direction` (inchangée). `SecurityConfig` **non modifié** (la route reste `permitAll` ; un jeton invalide y reçoit déjà 401). Gate : `mvn -pl quiz -am test -Dtest=QuizSearchControllerTest`. *(plan §B.3 ; FR-004 ; US2 #3/#4 ; A-2)*

- [ ] T258 [US-api2] [api] **Persistance** : `quiz/.../adapter/out/persistence/QuizPersistenceAdapter.kt` —
  1. **Normalisation** en tête de `search` : `liked && sort == null` ⇒ `sort = LIKED_AT, direction = DESC` (**y compris avec `name`**) ; sinon règle actuelle (`sort == null` ⇒ `direction = DESC`).
  2. **Routage** : `liked` rejoint la condition de la branche native (`return@either searchNative(effective).bind()`), le chemin Criteria n'est **pas** modifié.
  3. **Défense en profondeur** : `liked && callerId == null` ⇒ **page vide** (`totalElements = 0`, le 401 est porté par le web) ; **A-5 — garde de module** : `sort == LIKED_AT && !liked` ⇒ **page vide** + KDoc (jamais `metricJoin(LIKED_AT)` sans paramètre `:likedBy` ; aucun appelant interne prévu). Test de ces deux gardes en T259.
  4. `sqlFilter` : clause `EXISTS (SELECT 1 FROM quiz_like ql WHERE ql.quiz_id = q.id AND ql.user_id = :likedBy)` + `params["likedBy"] = criteria.callerId`, ANDée aux filtres et au groupe d'autorisation ; `COUNT(*)` utilise **le même `WHERE`**.
  5. `metricJoin(LIKED_AT)` : `LEFT JOIN (SELECT quiz_id, liked_at AS score FROM quiz_like WHERE user_id = :likedBy) m ON m.quiz_id = q.id` (une ligne par quiz via `uq_quiz_like_user_quiz`).
  6. `orderBy(LIKED_AT)` : `m.score <dir>`, puis le départage commun ⇒ **`liked_at DESC, created_at DESC, id ASC`** (ASC : `liked_at ASC, created_at ASC, id ASC`).
  7. `sortProperty(LIKED_AT)` : même branche `error("… handled by the native branch")` que les tris d'agrégat (exhaustivité conservée).
  8. KDoc du routage mise à jour ; **aucun index** `(user_id, liked_at)` (MVP ; à consigner avec l'`EXPLAIN`, T261). Gate : `mvn -pl quiz -am test -Dtest=QuizPersistenceAdapterArrowContractTest`. *(plan §C.1..§C.8 ; FR-004 ; C-A3/C-A4/C-A5 ; A-5)*

- [ ] T259 [US-api2] [api] **Tests de persistance** : `quiz/src/test/.../adapter/out/persistence/QuizPersistenceAdapterArrowContractTest.kt` — `liked` : exactitude (likes d'autrui ignorés), favori devenu invisible **absent** (authz ANDée), `totalElements` exact sur le même `WHERE` ; **ordre par défaut** `liked_at DESC, created_at DESC, id ASC` **y compris avec `name`** ; `direction=ASC` ⇒ `liked_at ASC, created_at ASC, id ASC` ; **égalités de `liked_at`** départagées par `created_at` puis `id` ; **pagination exhaustive sans doublon** (pages 0/1/2, retrait entre deux pages non simulé ici) ; combinés `liked` × `name`, × `type`, × `taxonId`, × `POPULARITY`, × `PLANT_COUNT` ; `callerId == null` ⇒ page vide ; **`LIKED_AT` sans `liked` ⇒ page vide, `totalElements = 0`** (A-5). Fixture `criteria()` : ajouter `liked = false` au constructeur positionnel (adaptation neutre). Gate : `mvn -pl quiz -am test -Dtest=QuizPersistenceAdapterArrowContractTest`. *(plan §F ; FR-004/FR-008 ; SC-001)*

- [ ] T260 [US-api2] [api] **Tests de contrôleur** : `quiz/.../adapter/in/web/api/v1/QuizSearchControllerTest.kt` — relais de `liked` dans `SearchQuizzesQuery` ; **401 anonyme** pour `liked=true` et pour `sort=LIKED_AT` (module **non appelé**) ; **401 prioritaire** pour un anonyme `sort=LIKED_AT` sans `liked` (A-2) ; **400** `LIKED_AT` sans `liked` pour un appelant authentifié (module non appelé) ; `liked=true&sort=LIKED_AT` authentifié ⇒ module appelé avec les deux valeurs. Gate : `mvn -pl quiz -am test -Dtest=QuizSearchControllerTest`. *(plan §F ; FR-004 ; US2 #3/#4 ; A-2)*

- [ ] T261 [P] [US-api2] [api] **`EXPLAIN (ANALYZE, BUFFERS)` du chemin `liked`** : base dev (après quelques likes réels ou seedés), requête de la branche native (`COUNT(*)` + page `ORDER BY liked_at …`) avec `liked=true`, puis variante `name` + `liked` ; consigner plan, temps et buffers dans ce fichier (§Implémentation → EXPLAIN) et **décider explicitement « aucun index »** à l'échelle MVP (candidat si le volume grossit : `quiz_like (user_id, liked_at)`). Ne pas modifier `docs/liquibase-notes.md` (aucune migration — consigné en T266). *(plan §C.8 ; FR-009 ; SC-006)*

**Checkpoint** : `liked=true` exact et borné par l'authz ; ordre total stable sur les deux directions ; 401/400 déterministes (401 d'abord) ; gardes de module testées ; `EXPLAIN` consigné.

---

## Phase 4: Contrat OpenAPI + SDK 0.5.0 (US-api4 / US-api3, Priority P2)

- [ ] T262 [US-api4] [api] **Régénération solidaire OpenAPI + SDK** — baseline d'abord : sur `main` (worktree/setup propre), `mvn -DskipTests install`, API sur le port attendu par `generate.sh` (8080 par défaut), `sdk/scripts/generate.sh` ⇒ **diff vide** (valide l'outillage). Puis sur la branche, `git status --porcelain sdk/` vide, `mvn -DskipTests install`, API relancée sur 8080 (**ou** génération sur un port scratch puis restauration de **`servers[0].url` et `ApiClient.BASE_URL`**), `sdk/scripts/generate.sh`. **Diff attendu et rien d'autre** : paramètre `liked` (booléen optionnel, défaut `false`), `LIKED_AT` dans `SortSearchQuizzes`, descriptions (`liked`/`sort`), codes 400/401 (si l'outil les porte). **Aucun modèle de réponse modifié** (`QuizDtoOut`, feed). Nettoyer `sdk/build/openapi-gen` avant régénération (piège EXP-02B). Dans **le même commit** : `QuizContractDriftTest` (`quiz/src/test/.../contract/`) — `QuizSortField.entries` ↔ enum `sort` du snapshot régénéré, plus l'assertion **« `liked` booléen optionnel, défaut `false` »**. `./gradlew build` dans `sdk/` ; `SKIP_FETCH=1 ./scripts/generate.sh && git diff --exit-code src specs` ⇒ **exit 0**. Commit unique `feat(quiz): list liked quizzes through search` (**enum + snapshot + code de la phase 3 ensemble**). *(plan §E.1..§E.3 ; FR-007 ; SC-004)*

- [ ] T263 [US-api3] [api] **Preuve d'invariance des réponses et test web de la liste** : relire le diff `sdk/specs/api-docs.json` champ par champ (aucun ajout dans `QuizDtoOut`, `QuizSearchPageDtoOut`, feed) ; `GET /api/v1/feed`, `GET /api/v1/quizzes/search` **sans** `liked` et `GET /api/v1/quiz-likes` ⇒ réponses strictement inchangées (curl avant/après sur la même base ; `getLikedQuizzes` : description « raw list, order not guaranteed », aucun paramètre). Ajouter dans `QuizLikeTest` le cas **`GET /api/v1/quizzes/search?liked=true&sort=LIKED_AT`** : 200 avec les quiz likés dans l'ordre `liked_at DESC`, et **401** sans jeton (le filtre et son authz sont prouvés de bout en bout). Consigner le diff restreint dans ce fichier (§Implémentation → SDK). *(plan §D.2/§E ; FR-004/FR-005/FR-006 ; US2 #1.. #4 ; US3 #1/#2 ; SC-003)*

- [ ] T264 [US-api4] [api] **README SDK** : `sdk/README.md` — section « 0.5.0 — additive (EXP-05) » : paramètre `liked` (défaut `false`, authentification requise), valeur `LIKED_AT` (utilisable seulement avec `liked=true`), montée additive (client 0.4.0 non cassé), coordonnées `org.plantaludum:plantaludum-api-kotlin-sdk:0.5.0`. **Renvoi** à la définition normative « like = favori » de `specs/EXP-05-quiz-favoris/spec.md` FR-002 **sans la redéfinir** (A-3). **Aucun bump manuel** de `sdk/build.gradle.kts` (le `0.4.0 → 0.5.0` est fait par `release.sh minor`). *(plan §E.4 ; FR-002/FR-007)*

- [ ] T265 [US-api4] [api] **Publication `sdk-v0.5.0`** — **bloquée** jusqu'au merge de la branche sur `main` + gate `mvn clean test` verte sur `main` + **go explicite de l'utilisateur** (publication sortante) + réponse à la question « une app 0.4.0 est-elle publiée en magasin ? » (coordination de la montée). Depuis **`main` propre** : `sdk/scripts/release.sh minor` (0.4.0 → 0.5.0, bump + commit + tag `sdk-v0.5.0` + push + GitHub Release, workflow `sdk-publish.yml`). Vérifier `git ls-remote --tags origin sdk-v0.5.0`, `gh release view sdk-v0.5.0`, disponibilité de l'artifact packages. **Le tag doit être publié avant le bump mobile** (mobile T298), et **l'API EXP-05 déployée avant l'app**. *(plan §E.5 ; FR-007 ; SC-004 ; constitution)*

**Checkpoint** : OpenAPI + SDK solidaires, diff restreint vérifié, drift test vert dans le même commit ; 0.5.0 publiée (ou préparée et bloquée sur le go utilisateur, consigné) ; mobile peut développer via `includeBuild` avant le tag.

---

## Phase 5: Documentation, gates et clôture

- [ ] T266 [api] [api] **Documentation des permissions** : `docs/roles-and-permissions.md` — nouvelle section « Quiz favorites (likes) » : `POST`/`DELETE`/`GET /api/v1/quiz-likes` (rôle `USER`, `@PreAuthorize(HasRole.USER)`) ; **règle de visibilité du like** (GLOBAL, auteur, FRIEND d'un ami accepté ; tout le reste ⇒ 404, y compris `UNLISTED` d'un tiers) ; `GET /api/v1/quizzes/search` reste public mais **`liked=true` et `sort=LIKED_AT` exigent une identité** (401) et `LIKED_AT` sans `liked` ⇒ 400 (401 d'abord) ; **renvoi** à la définition « like = favori » (FR-002, A-3) sans la redéfinir. Consigner que `docs/liquibase-notes.md` ne change pas (**aucun changeSet**) et que l'`EXPLAIN` du chemin `liked` vit dans ce `tasks.md` (T261). *(plan §D.1/§D.3 ; FR-002/FR-009 ; SC-006)*

- [ ] T267 [api] [api] **Gates transverses** : `mvn clean test` complet depuis `api/` (**`clean` obligatoire** — cache `kotlin-ic` trompeur ; si une gate paraît trop rapide, relancer avec `rtk bypass`), plus `mvn -pl feed -am test` (non-régression du contrat de module) ; `DependencyRuleTests` / ArchUnit **verts sans modification** (aucune nouvelle frontière : le prédicat `liked` reste interne au module `quiz`) ; vérifier `git diff --stat` : **aucun fichier sous `quiz/src/main/resources/db/changelog/`**, aucun `liquibase.properties` touché. Commit `docs(quiz): document quiz like permissions`. *(plan §Gates ; FR-008 ; SC-003/SC-005)*

- [ ] T268 [api] [api] **Clôture et flow-back** : cocher `checklists/requirements.md` (sections à cocher en implement) ; consigner dans ce fichier (§Implémentation) commits, chiffres de gates, diff SDK, `EXPLAIN`, assertions modifiées volontairement (aucune attendue hors test web ajouté) ; **flow-back** : `specs/EXP-02A-rechercher-quiz/`, `specs/EXP-02B-filtrer-trier-quiz/`, `specs/EXP-02C-rechercher-quiz-par-auteur/` — `liked` rejoint la liste des filtres de recherche, pertinence/tris inchangés ; `specs/EXP-01-parcourir-quiz/` — les cartes du feed restent sans action hors le cœur (vol mobile). Consigner l'**ordre de déploiement** (API EXP-05 + SDK 0.5.0 **avant** l'app ; rollback = revert du code, aucune donnée ni schéma modifiés ; un SDK publié ne se dépublie pas ⇒ retour mobile à 0.4.0) et les **conditions de merge** (aucune sans accord du lead, gates vertes, `/speckit.analyze` sans divergence critique/élevée). *(plan §Rollback/§Ordre d'exécution ; constitution)*

**Checkpoint final** : `mvn clean test` vert, SDK 0.5.0 publié ou publication préparée, docs à jour, flow-backs consignés, aucun changeSet, `main` intact jusqu'au merge décidé.

---

## Dependencies & Execution Order

- **Phase 1 (T250)** immédiate.
- **Phase 2** : T251 → T252 (T251 indépendant de T252) ; T253 après T251+T252 ; T254 après T253 ; T255 après T253 (le contrôleur n'a pas besoin de `liked` ; l'assertion `search?liked=true` du test web est ajoutée en T260/T262 — sinon la garder hors T255).
- **Phase 3** : T256 → T257 → T258 (même flux de données) ; T259/T260 après T258/T257 ; T261 après T258 (le chemin doit exister) et après un jeu de likes en base. **Aucun commit entre T256 et T262** (drift test rouge par construction).
- **Phase 4** : T262 après toutes les phases 2–3 (le snapshot ne peut être régénéré qu'avec le code complet) ; T263 après T262 ; T264 après T262 (version et section) ; T265 **après merge sur `main` + go utilisateur**, et **avant** mobile T298.
- **Phase 5** : T266 peut se faire dès la fin de la phase 2 (docs indépendantes du SDK) ; T267 après T262/T266 ; T268 en clôture, après validation du lead.
- **Couplage mobile** : le mobile démarre la phase H (T280) sans dépendre de cette tranche ; il développe la liste connectée dès que la branche api compile via `includeBuild`, mais **T298 (bump 0.5.0) exige le tag `sdk-v0.5.0` (T265)** et la **validation finale** exige une API EXP-05 déployée.
- **Déploiement** : API avant app (une ancienne API ignore `liked` et renvoie 400 sur `LIKED_AT`).

## Implementation Strategy

- **MVP First** : la phase A (T251–T255) est livrable seule — c'est un **resserrage de sécurité** sans changement de contrat ni de données. La phase 3 ajoute le seul contrat nouveau ; la phase 4 ne publie qu'après merge et go.
- **Incremental Delivery** : chaque phase laisse ses gates ciblées vertes ; `sdk/` reste byte-identique jusqu'à T262 ; aucun commit de la phase 3 avant que l'enum et le snapshot ne soient solidaires.
- Aucun merge sans tests du périmètre + revue de diff + flow-back ; `git add` **par chemins explicites** (jamais `.specify/presets/`, `.specify/workflows/.cache/`) ; push sans merge (décision au lead).

## Notes

- **Aucune migration** : `quiz_like.liked_at` et `uq_quiz_like_user_quiz (user_id, quiz_id)` existent ; pas de FK vers `quiz` ; aucun changeSet à créer, `docs/liquibase-notes.md` inchangé.
- **Aucun changement de réponse** : pas d'`isLiked` (Q6=A) ; la liste brute `GET /quiz-likes` reste non paginée et non ordonnée (documentée non contractuelle).
- **A-5** : la garde de module `LIKED_AT` sans `liked` ⇒ page vide est **choisie et testée** (T258/T259) en complément du 400 web ; elle évite un `metricJoin` sans `:likedBy`.
- **Drift test** : `QuizContractDriftTest` devient rouge dès l'ajout de l'enum ; l'enum et `sdk/specs/api-docs.json` régénéré partent dans le **même commit** (T262).
- `implement` ne démarre qu'après validation du lead et `/speckit.analyze` sans divergence critique/élevée.

## Implémentation (à remplir en phase implement)

### Commits

| Sha | Message | Contenu |
|---|---|---|
| — | `feat(quiz): only allow liking a visible quiz` | T251–T255 |
| — | `feat(quiz): list liked quizzes through search` | T256–T262 (enum + snapshot + SDK ensemble) |
| — | `docs(quiz): document quiz like permissions` | T264, T266 |

### Gates (commandes et chiffres réels)

| Commande | Résultat |
|---|---|
| `mvn -q -pl quiz -am test` (baseline) | à consigner |
| `mvn -pl server -am test -Dtest=QuizLikeTest` | à consigner |
| `mvn clean test` final | à consigner |

### EXPLAIN du chemin `liked` (T261)

| Requête | Plan (résumé) | Temps | Buffers |
|---|---|---|---|
| à remplir | à remplir | à remplir | à remplir |

**Décision index** : à consigner (attendu : aucun index à l'échelle MVP).

### OpenAPI / SDK (T262–T265)

- Baseline `main` : diff vide à consigner.
- Diff restreint : à consigner champ par champ.
- Tag `sdk-v0.5.0` : à consigner (publié / préparé et bloqué sur le go utilisateur).
