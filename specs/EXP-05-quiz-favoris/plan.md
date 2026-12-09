# Implementation Plan: EXP-05 — Tranche API « Quiz favoris : aimer, retirer, parcourir »

**Branch**: `feat/exp-05-quiz-favoris` (à créer en implement) | **Date**: 2026-12-08 | **Statut**: **APPROUVÉ par l'utilisateur le 2026-12-09** (gate 2) | **Spec**: [spec.md](./spec.md)

**Input**: `specs/EXP-05-quiz-favoris/spec.md` (Approved, décisions utilisateur du 2026-12-08) ; miroir produit `mobile/specs/005-quiz-favoris/`.

## Summary

La couche « like » existe déjà de bout en bout. La tranche fait quatre choses : (1) le like est **borné par la visibilité** du quiz pour l'appelant ; (2) `GET /api/v1/quizzes/search` gagne le filtre **`liked`** et le tri **`LIKED_AT`**, servis par la branche SQL native existante ; (3) contrat, SDK **0.5.0** additif et documentation sont mis à jour ; (4) le contrôleur like reçoit son premier test web. **Aucun DDL, aucun changeSet Liquibase, aucun changement de réponse.** `feed` n'est pas modifié.

## Technical Context

**Language/Version**: Kotlin 2.3.21 / Java 21, Spring Boot 4, Maven multi-modules (modulith).
**Primary Dependencies**: Spring Data JDBC (Criteria + `NamedParameterJdbcTemplate`), Arrow, springdoc, générateur SDK (`sdk/scripts/generate.sh`).
**Storage**: PostgreSQL 17 ; table `quiz_like(id, user_id, quiz_id, liked_at)` + `uq_quiz_like_user_quiz` **inchangées**.
**Testing**: Kotest/AssertK/Testcontainers ; `QuizPlayUseCaseTest`, `QuizPersistenceAdapterArrowContractTest`, `QuizSearchControllerTest`, `QuizContractDriftTest`, `server/.../web/integration/quiz` (`BaseWebTest`), ArchUnit.
**Performance Goals**: volume MVP ; `EXPLAIN` du chemin `liked` documenté (SC-006).
**Constraints**: contrat + SDK régénérés ensemble ; SDK publié avant validation mobile ; authz jamais élargie.
**Scale/Scope**: modules `quiz-api`, `quiz`, tests `server`, `sdk/`, `docs/`.

## Constitution Check

| Gate | Statut |
|---|---|
| Chaîne Spec Kit | PASS — clarify tranchée (Q1..Q6, 2026-12-08) ; plan écrit ; tasks à suivre |
| Couches et frontières | PASS — tout reste dans `quiz`/`quiz-api` ; les amis passent par `FriendshipApi` (`user-api`, dépendance existante) |
| ArchUnit | PASS — aucun nouveau paquet |
| Liquibase | PASS — **aucun changeSet** ; `docs/liquibase-notes.md` inchangé (FR-009) |
| Contrat OpenAPI + SDK solidaires | PASS — §E ; additif, 0.5.0 |
| Permissions, tri, erreurs précisés | PASS — §A, §B, §D |
| Tests | PASS — §F, §Gates |
| Périmètre MVP | PASS — aucune relation Amis nouvelle : la règle `FRIEND` existante est réutilisée |

## Couverture des FR

| FR | Comment | § |
|---|---|---|
| FR-001 anonymes | aucun changement : `HasRole.USER` conservé ; prouvé par le test web (401 ×3) | F |
| FR-002 vocabulaire | aucun renommage ; équivalence écrite en spec, README SDK et `roles-and-permissions.md` | D |
| FR-003 authz du like | règle de domaine + `LikeQuizUseCase` | A |
| FR-004 `liked` / `LIKED_AT` | contrat, use case, adapter, contrôleur | B, C |
| FR-005 liste brute | code inchangé ; description OpenAPI « order not guaranteed » | D |
| FR-006 pas d'`isLiked` | `QuizDtoOut` non touché ; preuve = diff de contrat | E |
| FR-007 SDK 0.5.0 | régénération + `release.sh minor` | E |
| FR-008 tests | | F |
| FR-009 docs | | D |

## Project Structure

```text
specs/EXP-05-quiz-favoris/
├── spec.md   # Approved
├── plan.md   # ce fichier
└── tasks.md  # phase tasks — écrit le 2026-12-09 (T250–T268)

quiz-api/src/main/kotlin/org/plantaludum/base/quiz/application/port/in/
└── QuizApi.kt                      # QuizSortField + LIKED_AT ; SearchQuizzesQuery.liked
quiz/src/main/kotlin/org/plantaludum/base/quiz/
├── domain/Quiz.kt                  # + isVisibleTo(userId, friendIds)
├── application/workflows/FriendIds.kt          # NOUVEAU : acceptedFriendIds (extrait de SearchQuizzesUseCase)
├── application/workflows/like/LikeQuizUseCase.kt
├── application/workflows/SearchQuizzesUseCase.kt
├── application/port/out/QuizSearchCriteria.kt  # + liked
├── config/QuizApiConfig.kt                     # FriendshipApi injecté au like
├── adapter/out/persistence/QuizPersistenceAdapter.kt
└── adapter/in/web/api/v1/{QuizController,UserQuizLikeController}.kt
quiz/src/test/...                    # §F
server/src/test/kotlin/org/plantaludum/base/web/integration/quiz/QuizLikeTest.kt   # NOUVEAU
server/src/test/kotlin/org/plantaludum/base/test/BaseWebTest.kt                    # + delete()
sdk/specs/api-docs.json, sdk/src/**, sdk/README.md
docs/roles-and-permissions.md
```

## Design

### A. Like borné par la visibilité (FR-003)

1. `domain/Quiz.kt` : `internal fun Quiz.isVisibleTo(userId: String, friendIds: Set<String>): Boolean`, `when` exhaustif sur le type scellé :
   - `EditorialQuiz` → `true` (toujours `GLOBAL`) ;
   - `UserRegisteredQuiz` → `visibility == GLOBAL || author.value == userId || (visibility == FRIEND && author.value in friendIds)` ;
   - `SystemGeneratedQuiz` → `false` (jamais listé par la recherche, même pour son destinataire).
2. `BuildLikeStep`, ordre : (a) `findById` → `QUIZ_NOT_FOUND` ; (b) like existant → `QUIZ_ALREADY_LIKED` (**avant** la visibilité : un re-POST reste idempotent-tolérant) ; (c) `isVisibleTo` sinon `QUIZ_NOT_FOUND` — **même code et même message** qu'un id inconnu.
3. Amis résolus **seulement** si le quiz est `FRIEND` d'un autre auteur. La logique `ACCEPTED` de `SearchQuizzesUseCase.resolveFriendIds` est extraite dans `FriendIds.kt` et partagée (une seule définition de « ami »). Un échec de `FriendshipApi` fait échouer le like (jamais de repli permissif).
4. `LikeQuizUseCase` reçoit `friendshipApi` ; câblage dans `QuizApiConfig.quizLikeApiRegistration`.
5. `UnlikeQuizUseCase` : inchangé (retrait toujours possible).
6. Annotation `@ApiResponse(404)` ajoutée sur `likeQuiz`.

### B. Filtre `liked` : contrat et use case (FR-004)

1. `QuizSortField` + `LIKED_AT` (KDoc + `@Schema` : « only with `liked=true` »).
2. `SearchQuizzesQuery.liked: Boolean = false` ; `QuizSearchCriteria.liked: Boolean = false` ; `toCriteria` le relaie. `GetFeedUseCase` garde le défaut.
3. `QuizController.search` : paramètre `liked` **en dernière position**, `@RequestParam(required = false, defaultValue = "false") liked: Boolean = false` (les appels existants des tests restent valides). Avant d'appeler le module :
   - `(liked || sort == LIKED_AT) && user == null` ⇒ **401** avec en-tête `WWW-Authenticate: Bearer`, corps `ApplicationError.Unauthorized` ;
   - `sort == LIKED_AT && !liked` ⇒ **400**, corps `ApplicationError.Validation`.
4. La route reste `permitAll` dans `SecurityConfig` : **aucune modification** (un jeton invalide y reçoit déjà 401).

### C. Persistance (FR-004)

Dans `QuizPersistenceAdapter` :

1. **Normalisation** en tête de `search` : `liked && sort == null` ⇒ `sort = LIKED_AT, direction = DESC` (y compris avec `name`) ; sinon règle actuelle (`sort == null` ⇒ `DESC`).
2. **Routage** : `liked` rejoint la condition de la branche native. Le chemin Criteria n'est pas modifié.
3. **Défense en profondeur** : `liked && callerId == null` ⇒ page vide (le 401 est porté par le web ; un appel de module sans identité ne voit rien).
4. `sqlFilter` : `EXISTS (SELECT 1 FROM quiz_like ql WHERE ql.quiz_id = q.id AND ql.user_id = :likedBy)`, ANDé aux filtres et au groupe d'autorisation ; `COUNT(*)` utilise le même `WHERE`.
5. `metricJoin(LIKED_AT)` : `LEFT JOIN (SELECT quiz_id, liked_at AS score FROM quiz_like WHERE user_id = :likedBy) m ON m.quiz_id = q.id` (une ligne par quiz grâce à l'unicité ; `:likedBy` est fourni par le filtre).
6. `orderBy(LIKED_AT)` : `m.score <dir>`, puis le départage commun ⇒ **`liked_at DESC, created_at DESC, id ASC`** (ASC : `liked_at ASC, created_at ASC, id ASC`).
7. `sortProperty(LIKED_AT)` : même branche `error(...)` que les tris d'agrégat.
8. `liked_at` existe, `uq_quiz_like_user_quiz (user_id, quiz_id)` sert les deux sous-requêtes : **pas d'index** `(user_id, liked_at)` à l'échelle MVP ; `EXPLAIN (ANALYZE, BUFFERS)` consigné dans `tasks.md`.

### D. Documentation (FR-002, FR-005, FR-009)

1. `docs/roles-and-permissions.md` : nouvelle section « Quiz favorites (likes) » : `POST`/`DELETE`/`GET /api/v1/quiz-likes` (rôle `USER`), règle de visibilité du like (404), `GET /api/v1/quizzes/search` public mais `liked=true` / `sort=LIKED_AT` authentifiés (401), équivalence like = favori (renvoi à la spec).
2. OpenAPI : descriptions de `liked`, `sort`, `direction`, de l'opération de recherche ; `getLikedQuizzes` : « raw list, order not guaranteed ».
3. `docs/liquibase-notes.md` : rien (aucune migration) — consigné ici.

### E. OpenAPI + SDK 0.5.0 (FR-007)

1. `git status --porcelain sdk/` vide ; baseline : régénération sur `main` = diff vide (leçon EXP-02B).
2. Sur la branche : `mvn -DskipTests install`, API relancée, `sdk/scripts/generate.sh` (`API_DOCS_URL` selon le port). Diff attendu **uniquement** : paramètre `liked` (défaut `false`), `LIKED_AT` dans `SortSearchQuizzes`, descriptions et codes 400/401/404. Aucun modèle de réponse modifié. Vérifier `servers[0].url`.
3. ⚠️ `QuizContractDriftTest` compare `QuizSortField.entries` au snapshot : il devient rouge dès l'ajout de `LIKED_AT`. **L'enum et le snapshot régénéré partent dans le même commit.** Ajouter l'assertion « `liked` booléen optionnel, défaut `false` ».
4. `sdk/README.md` : section « 0.5.0 — additive (EXP-05) » et coordonnées. **Aucun bump manuel** de `sdk/build.gradle.kts`.
5. Publication : `sdk/scripts/release.sh minor` (0.4.0 → 0.5.0, tag `sdk-v0.5.0`), **depuis `main` propre, après merge, au go explicite de l'utilisateur** (push + release GitHub). Avant la validation mobile.

### F. Tests (FR-008)

| Niveau | Fichier | Cas |
|---|---|---|
| Domaine | `QuizPlayDomainTest` (ou voisin) | `isVisibleTo` : matrice type × visibilité × auteur/ami/tiers |
| Use case | `QuizPlayUseCaseTest` | visible ⇒ OK ; invisible ⇒ `QuizNotFoundError` ; ami accepté vs demande en attente ; déjà liké devenu invisible ⇒ 409 ; échec amis ⇒ erreur. Existants : construction adaptée, assertions intactes |
| Persistance | `QuizPersistenceAdapterArrowContractTest` | `liked` : exactitude, likes d'autrui ignorés, favori devenu invisible absent, `totalElements` ; ordre par défaut, ASC, égalités de `liked_at`, pagination sans doublon ; combiné à `name`, `type`, `taxonId`, `POPULARITY`, `PLANT_COUNT` ; `callerId == null` ⇒ vide |
| Contrôleur | `QuizSearchControllerTest` | relais de `liked` ; 401 anonyme (`liked`, `LIKED_AT`) sans appel au module ; 400 `LIKED_AT` sans `liked` |
| **Web (premier du contrôleur like)** | `server/.../quiz/QuizLikeTest` | 401 sur les trois endpoints anonymes ; 201 → 409 → `GET` → 204 → 404 ; `PRIVATE` d'un tiers ⇒ 404 ; son propre quiz ; `FRIEND` avant/après acceptation ; `search?liked=true` (200 ordonné, 401 anonyme) |
| Contrat | `QuizContractDriftTest` | §E.3 |
| Archi | `DependencyRuleTests` | verts sans modification |

## Rollback et risques

| Risque | Mitigation |
|---|---|
| Le resserrage casse un client qui like un quiz invisible | aucun client n'appelle `quiz-likes` aujourd'hui |
| Likes déjà en base sur des quiz invisibles | conservés ; jamais listés (authz) ; retirables |
| Ancienne API + client 0.5.0 : `liked` ignoré (la liste renverrait tout le catalogue) et `sort=LIKED_AT` en 400 | **déployer l'API avant** de distribuer l'app |
| Drift test rouge entre l'enum et le snapshot | même commit (§E.3) |
| Dérive Criteria ↔ natif | `liked` n'existe que dans `sqlFilter` |
| Gate trompeuse (cache `kotlin-ic`) | `mvn clean test` en fin de tranche |

Rollback : revert du code (aucune donnée ni schéma modifiés) ; un SDK publié ne se dépublie pas, le mobile revient à 0.4.0.

## Gates

1. Par lot : `mvn -pl quiz -am test` ; `mvn -pl server -am test` pour le test web ; `mvn -pl feed -am test` (non-régression du contrat de module).
2. Fin de tranche : `mvn clean test` depuis `api/`.
3. `./gradlew build` dans `sdk/` après régénération.

## Stratégie de branches et commits

Branche `feat/exp-05-quiz-favoris`. Commits : `fix(quiz): only allow liking a visible quiz` ; `feat(quiz): list liked quizzes through search` (enum + snapshot + SDK ensemble) ; `docs(quiz): document quiz like permissions` ; `docs(exp-05): …`. `git add` par chemins explicites (`.specify/presets/`, `.specify/workflows/.cache/` jamais indexés). Aucun commit en phase plan.

## Ordre d'exécution

1. A + tests domaine/use case.
2. B + C + E + tests persistance/contrôleur/contrat.
3. Test web (F), docs (D), `mvn clean test`, `EXPLAIN`.
4. Merge puis publication SDK (go utilisateur) ; le mobile peut développer avant via `includeBuild`.
5. Flow-back : `specs/EXP-02A`, `EXP-02B`, `EXP-02C` (`liked` rejoint les filtres de recherche).

## Choix contestables — **validés par l'utilisateur le 2026-12-09** (gate 2)

- **C-A1 — 404 (et non 403) pour un like sur quiz invisible** : ne révèle pas l'existence. *(validé 2026-12-09)*
- **C-A2 — `UNLISTED` d'un tiers refusé** : aligné sur la recherche (il ne pourrait pas apparaître dans la liste). À rouvrir quand le partage par lien existera (EXP-04). *(validé 2026-12-09)*
- **C-A3 — `LIKED_AT` prime sur la pertinence** quand `liked=true` sans `sort`, même avec `name`. *(validé 2026-12-09)*
- **C-A4 — `sort=LIKED_AT` sans `liked=true` ⇒ 400** plutôt qu'un tri « likés d'abord ». *(validé 2026-12-09)*
- **C-A5 — Toute requête `liked` passe par la branche native** : une seule implémentation du prédicat. *(validé 2026-12-09)*
