# Feature Specification: EXP-05 — Tranche API « Quiz favoris : aimer, retirer, parcourir »

**Feature Branch**: `feat/exp-05-quiz-favoris` (à créer en phase implement — **aucune branche créée** à ce stade)

**Produit (ID stable)**: `EXP-05` (Linear **PLANT-18** « Mettre un quiz en favori » + **PLANT-53** « Parcourir mes quiz favoris », traités ensemble ; miroir `mobile/specs/005-quiz-favoris/spec.md`). **Numérotation** : `EXP-05` est l'identifiant déjà réservé pour les favoris dans les specs antérieures des deux dépôts — `specs/EXP-01-parcourir-quiz/spec.md` (« favoris (EXP-05) »), `specs/EXP-02A-rechercher-quiz/spec.md` (l. 221), mobile `specs/001` FR-010 (« différée à EXP-05 »), `specs/002`, `003`, `004`. Le slug `quiz-favoris` reprend le nom de l'écran Figma (`882:4791` « Quiz favoris ») et le nom du chantier. Choix de spécification, contestable à la relecture.

**Created**: 2026-12-08 | **Updated**: 2026-12-09 (amendements post-checklist A-1..A-4 ; phase `speckit-tasks`)

**Status**: **Approved** — décisions utilisateur du **2026-12-08** intégrées (**A aux six questions**, § Décisions normatives) ; `plan.md` écrit et **approuvé le 2026-12-09** (gate 2) ; `tasks.md` écrit puis **implémenté le 2026-12-09** ; **validé par l'utilisateur le 2026-12-09 (scénarios partiellement rejoués, accord explicite)**, mergé sur `main` ; SDK 0.5.0 **non publié** (décision utilisateur du 2026-12-09 : publication différée jusqu'à la mise en production de l'app). Aucune migration.

**Input**: Linear PLANT-18 — « En tant qu'utilisateur connecté, je veux ajouter un quiz à mes favoris afin de le retrouver facilement sans avoir à le rechercher à nouveau. » Critères : (1) chaque quiz propose une action ajouter/retirer des favoris ; (2) les quiz favoris accessibles depuis une section dédiée (PLANT-53) ; (3) l'état favori est sauvegardé entre les sessions ; (4) **il est possible de mettre des quiz en favoris sans être connecté**. Linear PLANT-53 — « En tant qu'utilisateur, je veux parcourir les quiz que j'ai mis en favoris afin de retrouver les quiz que j'aime rapidement. »

> **Contradiction PLANT-18 tranchée (Q1=A, 2026-12-08)** : PLANT-18 dit « utilisateur **connecté** » alors que son critère (4) exige des favoris **sans être connecté**. Les favoris anonymes sont une persistance **locale mobile** ; les trois endpoints like restent réservés aux comptes authentifiés et l'API n'introduit aucune identité anonyme.

## Contexte

EXP-05 est une feature **transverse** `api` + `mobile`, cinquième temps de l'épic « Explorer les Quiz » (EXP-01 feed, EXP-02A recherche FTS, EXP-02B filtres/tris, EXP-02C auteur). Spécificité forte : **le backend possède déjà une couche « like » complète et publiée** (table, endpoints, cas d'usage, domaine, persistance, tests, SDK) — la valeur ajoutée de cette tranche API est donc concentrée sur (a) la **liste exploitable** pour PLANT-53 (l'endpoint brut actuel renvoie des lignes de like sans quiz ni pagination), (b) la **sémantique anonyme vs connecté** (Q1), (c) le **resserrage de l'autorisation du like** (aujourd'hui, seule l'existence du quiz est vérifiée, pas sa visibilité pour l'appelant), et (d) la **publication du contrat** (SDK 0.5.0) si un filtre/tri est ajouté.

Le vocabulaire diverge déjà : le serveur parle de « like » (`quiz_like`, `/api/v1/quiz-likes`, `UserQuizLikedEvent`), le produit et la maquette parlent de « favori » (Figma « Quiz favoris » `882:4791`, chaîne mobile existante `feed_cd_favorite` « Ajouter aux favoris »). **Décision Q2=A (2026-12-08)** : « like » côté serveur, « favori » côté produit ; **un favori d'un utilisateur connecté EST un like serveur**.

## Décisions normatives (utilisateur, 2026-12-08)

| # | Décision actée | Effet API |
|---|---|---|
| Q1=A | Favoris anonymes = persistance locale mobile seule ; connecté = likes serveur ; merge au login | Aucun device id, aucun endpoint ouvert ; les trois endpoints like restent `USER` |
| Q2=A | « like » côté serveur, « favori » côté produit (équivalence documentée) | Aucun renommage (table, endpoints, événements, SDK) |
| Q3=A | Liste des favoris = filtre `liked` + tri `LIKED_AT` sur `GET /api/v1/quizzes/search`, 401 si anonyme ; `GET /api/v1/quiz-likes` brut conservé (hydratation + merge) | Seul ajout de contrat de la tranche ; SDK 0.5.0 additif |
| Q4=A | Écran mobile dédié « Quiz favoris », liste simple sans filtre ni tri | Aucun effet serveur au-delà de Q3 |
| Q5=A | Merge au login + file hors ligne minimale (serveur fait foi en conflit) | Sémantique existante réutilisée : 409 (déjà liké) et 404 (pas de like) tolérés par le client |
| Q6=A | État des cœurs via `GET /api/v1/quiz-likes` une fois par session + store local | Aucun changement de réponse (`isLiked` absent) |

> **Gate 2 (2026-12-09)** : plan approuvé, choix de plan C-A1..C-A5 validés. Le point supplémentaire de cette gate (session mobile hors ligne) n'a **aucun effet côté API**.

## État des lieux (lecture seule, `main@863f012`, 2026-12-08)

### A. La couche « like » existe déjà, de bout en bout

**Schéma** — `api/quiz/src/main/resources/db/changelog/quiz/db.changelog-quiz-like.yaml`, changeSet `quiz-like-1` (l. 2-34) : table `quiz_like` (`id VARCHAR(255)` PK assigné (jamais auto-généré), `user_id`, `quiz_id`, `liked_at TIMESTAMP NOT NULL`) + contrainte d'unicité `uq_quiz_like_user_quiz (user_id, quiz_id)`. **Aucune clé étrangère vers `quiz`** (contrairement à `quiz_game`, cf. `db.changelog-quiz-game.yaml` l. 77) et **aucun index supplémentaire** — l'unicité `(user_id, quiz_id)` sert de fait d'index préfixé pour les requêtes par `user_id`. Pas de rollback documenté dans ce changeSet (antérieur à la règle constitutionnelle ; à ne pas reproduire, mais **aucune migration n'est nécessaire pour EXP-05** : `liked_at` existe déjà).

**Contrat HTTP** — `UserQuizLikeController.kt` (`adapter.in.web.api.v1`), annoté `@PreAuthorize(HasRole.USER)` (l. 33) :

- `POST /api/v1/quiz-likes` (`V1QuizPaths.LIKE_QUIZ`, l. 13) : corps `LikeQuizDtoIn(quizId)` ; **201** créé, **409** `QUIZ_ALREADY_LIKED` si déjà liké (l. 53-56).
- `DELETE /api/v1/quiz-likes/{quizId}` (`UNLIKE_QUIZ`, l. 14) : **204** retiré, **404** `QUIZ_LIKE_NOT_FOUND` (l. 69-75).
- `GET /api/v1/quiz-likes` (`GET_LIKES`, l. 15) : **200**, tableau complet `UserQuizLikeDtoOut(id, userId, quizId, likedAt)` du caller — **sans pagination, sans payload de quiz, sans ordre garanti** (l. 87-90).

Ces trois chemins figurent dans l'OpenAPI (`sdk/specs/api-docs.json`, 6 occurrences `quiz-likes`) et dans le SDK publié (`api/sdk/src/commonMain/kotlin/org/plantaludum/api/sdk/api/QuizLikesApi.kt` : `likeQuiz`, `unlikeQuiz`, `getLikedQuizzes` ; modèle `UserQuizLikeDtoOut.kt`). Le mobile consomme le SDK **0.4.0** (`mobile/gradle/libs.versions.toml` l. 20) — **aucune usage de `QuizLikesApi` dans l'app aujourd'hui**.

**Cas d'usage** (module `quiz`, couches conformes) : `LikeQuizUseCase` (workflow 2 étapes : `BuildLikeStep` vérifie `FindQuizPort.findById` → `QUIZ_NOT_FOUND`, puis doublon via `FindUserQuizLikePort.findByUserAndQuiz` → `QUIZ_ALREADY_LIKED`, l. 66-72 ; construction domaine `UserQuizLike(UserQuizLikeId.generate(), …)` ; `PersistLikeStep` insère via `UserQuizLikeEventPort`) ; `UnlikeQuizUseCase` (existence du like sinon `QUIZ_LIKE_NOT_FOUND`, l. 53-57, suppression par id) ; `GetLikedQuizzesUseCase` (lecture simple `findByUser`). Domaine : `UserQuizLike` (« plain immutable aggregate with no lifecycle », unicité déléguée au workflow + DB), `UserQuizLikeId` (value class UUID). Ports : `FindUserQuizLikePort` (`findByUserAndQuiz`, `findByUser`), `UserQuizLikeEventPort` (le retrait ré-interroge puis `deleteById` ; `LikedQuizzesRetrievedEvent` explicitement non persistable, `UserQuizLikePersistenceAdapter.kt` l. 58-59). Repository Spring Data : `UserQuizLikeRepository.findByUserIdAndQuizId`, `findByUserId` — **sans `ORDER BY`** (ordre de la liste non garanti).

**Lacune d'autorisation (à resserrer par EXP-05)** : `BuildLikeStep` ne vérifie que l'**existence** du quiz — **pas sa visibilité pour l'appelant**. Aujourd'hui, un utilisateur authentifié qui devine un id peut liker un quiz `PRIVATE` d'un tiers ou un `SYSTEM_GENERATED` (jamais listés par la recherche). EXP-02B a établi l'inverse pour la lecture : le groupe d'autorisation `(GLOBAL OR author = caller OR (FRIEND AND author IN amis))` est **toujours ANDé** dans `QuizPersistenceAdapter.search`/`searchNative`. FR-003 aligne le like sur cette règle.

**Tests existants** : `QuizPlayUseCaseTest.kt` couvre `LikeQuizUseCase`/`UnlikeQuizUseCase`/`GetLikedQuizzesUseCase` ; `QuizPlayPersistenceAdapterArrowContractTest.kt` couvre `UserQuizLikePersistenceAdapter`. **Il n'existe aucun test d'intégration web du contrôleur like** (pas de `UserQuizLikeControllerTest`).

### B. Résolution de l'identité de l'appelant

- Utilisateur : claims du JWT Keycloak via `KeycloackJwtAuthenticationConverter` (`preferred_username`, etc.) → `AuthenticatedUser` ; `@CurrentUser` l'injecte dans les contrôleurs. Rôle requis via `HasRole.USER`.
- Anonyme : `SecurityConfig.kt` (module `server`, l. 42-46) : seuls `GET /api/v1/quizzes/search` et `GET /api/v1/feed` sont `permitAll` ; tout le reste de `/api/**` est `authenticated()` — donc **les trois endpoints like exigent un compte**. Sur les routes ouvertes, l'appelant est `AuthenticatedUser?` **nullable** (`QuizController.search`, l. 103) et descend jusqu'à l'adapter comme `callerId: String?` (`QuizSearchCriteria`, KDoc : anonyme ⇒ quiz `GLOBAL` seuls, `friendIds` vide). **Aucune notion de device id n'existe nulle part dans l'API** : il n'y a pas d'identité pseudonyme serveur à réutiliser pour des favoris anonymes.
- Précédent inter-modules : `friendIds` est résolu par le use case via `user-api` (motif établi EXP-02A) ; EXP-02C a ajouté le miroir `user_profile` du module `user` — sans impact sur EXP-05.

### C. Ce qui manque précisément pour PLANT-18 / PLANT-53

1. **Favoris anonymes (critère 4 de PLANT-18)** : impossible en l'état (auth obligatoire). Q1=A : couvert par la persistance locale mobile, sans changement serveur.
2. **Liste PLANT-53 inexploitable** : `GET /api/v1/quiz-likes` renvoie des ids de like sans quiz (pas de nom, ni espèces, ni images), sans pagination ni ordre. Le mobile ne peut pas rendre l'écran « Quiz favoris » avec. Q3=A : il manque un **filtre `liked` sur la recherche**.
3. **État « aimé » par carte** : `QuizDtoOut` (champs : `id`, `name`, `type`, `visibility`, `author`, `assignedTo`, `species`, `createdAt`, `updatedAt`, `authorName`) **n'expose aucun `isLiked`** ; ni search ni feed ne savent dire si le caller a liké un quiz de la page. Q6=A : hydratation mobile depuis la liste brute, zéro changement de réponse.
4. **Like non borné par la visibilité** (voir A) — à resserrer (FR-003).
5. **Aucun filtre `liked` dans `QuizSearchCriteria`** (champs actuels : `callerId`, `friendIds`, `name`, `visibility`, `type`, `authorId`, `taxonId`, `createdAfter/Before`, `sort`, `direction`, `page`, `authorIdsMatchingName`).
6. **Documentation** : `docs/roles-and-permissions.md` ne mentionne pas `/api/v1/quiz-likes` (0 occurrence).

### D. État git et versions

- `api` sur `main` == `origin/main` @ `863f012` (« docs(user): record the EXP-02C closure »). Seuls éléments non trackés : `.specify/presets/` et `.specify/workflows/.cache/` (outillage, préexistants, non touchés) ; **aucun fichier source non commité à préserver**.
- SDK : `api/sdk/build.gradle.kts` porte `0.4.0` (publié, tag `sdk-v0.4.0`, consommé par le mobile). Un changement de contrat EXP-05 est **additif** ⇒ **0.5.0** ; `sdk/scripts/release.sh minor` lira 0.4.0 et poussera bien 0.5.0 (le piège documenté par EXP-02C — release.sh *incrémente* la version lue — ne s'applique plus).
- Dev : `api/dev/docker-compose.yaml` — PostgreSQL 17, Keycloak 26.0.1. **Aucune migration Liquibase requise par EXP-05** : `quiz_like.liked_at` suffit au tri ; `docs/liquibase-notes.md` n'a pas à bouger (à consigner).

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Ajouter / retirer un favori (Priority: P1 — critère PLANT-18.1)

Un utilisateur connecté toque le cœur d'une carte ; le like est enregistré ; un second tap le retire. Un double-tap ne crée jamais deux likes.

**Why this priority**: critère 1 de PLANT-18 ; l'écriture existe déjà — EXP-05 la **borne par la visibilité** et documente la tolérance idempotente côté client.

**Independent Test**: base dev ; `POST /api/v1/quiz-likes` sur un quiz visible → 201 ; re-POST → 409 (le mobile le traite comme succès de toggle) ; `DELETE /api/v1/quiz-likes/{quizId}` → 204 ; re-DELETE → 404 (idem). Like d'un quiz `PRIVATE` d'un tiers → refusé (FR-003).

**Acceptance Scenarios**:

1. **Given** un quiz visible pour l'appelant, **When** `POST /quiz-likes`, **Then** 201 avec `UserQuizLikeDtoOut` (`likedAt` renseigné) ; la contrainte `uq_quiz_like_user_quiz` et le check workflow double la garantie.
2. **Given** le même quiz déjà liké, **When** re-`POST`, **Then** 409 `QUIZ_ALREADY_LIKED` — comportement inchangé, documenté comme **idempotent-tolérant** pour un toggle.
3. **Given** un like existant, **When** `DELETE /quiz-likes/{quizId}`, **Then** 204 ; la ligne disparaît ; re-`DELETE` → 404 `QUIZ_LIKE_NOT_FOUND` (toléré comme succès de toggle-off).
4. **Given** un quiz `PRIVATE` ou `UNLISTED` d'un tiers, `FRIEND` d'un non-ami, ou `SYSTEM_GENERATED`, **When** `POST /quiz-likes`, **Then** **404 `QUIZ_NOT_FOUND`** (l'existence n'est pas révélée) — **resserrage FR-003** ; l'auteur peut liker son propre quiz ; un ami peut liker un `FRIEND` de son ami ; tout le monde peut liker un `GLOBAL`.
5. **Given** un quiz inexistant, **When** `POST`, **Then** 404 `QUIZ_NOT_FOUND` (inchangé).
6. **Given** un appel **anonyme** (sans jeton), **When** l'un des trois endpoints like, **Then** 401 (inchangé — les favoris anonymes vivent côté mobile, Q1=A).

### User Story 2 - Parcourir ses quiz favoris (Priority: P1 — PLANT-53)

Un utilisateur connecté parcourt ses favoris **paginés**, cartes complètes (nom, plantes, images via `includeTaxon`/`includeTaxonPreview`, auteur via `includeAuthor`), par **ancienneté de like décroissante**.

**Why this priority**: cœur de PLANT-53 ; seul **ajout de contrat** de la tranche (filtre + tri sur la recherche existante).

**Independent Test**: liker 3 quiz via l'UI, puis `GET /api/v1/quizzes/search?liked=true&sort=LIKED_AT&includeTaxon=true&includeTaxonPreview=true&includeAuthor=true` : exactement ces quiz (ordre = like le plus récent d'abord), enrichis comme le feed ; `totalElements` exact.

**Acceptance Scenarios**:

1. **Given** `liked=true` avec appelant authentifié, **When** la recherche s'exécute, **Then** seuls les quiz **likés par l'appelant ET visibles pour lui** sont retournés — le filtre est **ANDé au groupe d'autorisation obligatoire** (un favori devenu invisible, p.ex. `PRIVATE` d'un tiers, **disparaît** de la liste sans erreur).
2. **Given** `liked=true` **sans** `sort`, **When** la réponse arrive, **Then** l'ordre est `liked_at DESC, created_at DESC, id ASC` — ordre total déterministe, pages stables (précédent : le feed fixe `CREATED_AT DESC` en read-through).
3. **Given** `liked=true&sort=LIKED_AT&direction=ASC`, **When** la recherche s'exécute, **Then** l'ordre est `liked_at ASC, created_at ASC, id ASC` ; **`sort=LIKED_AT` sans `liked=true` ⇒ 400** ; sans `sort`, `direction` reste normalisée à `DESC`.
4. **Given** `liked=true` **sans jeton**, **When** l'appel arrive, **Then** rejet explicite (**401**, pas une liste vide silencieuse) — le paramètre n'a de sens que pour une identité.
5. **Given** `liked=true` **combiné** à `name`, `type`, `origin`, `taxonId`, `author`, **When** la recherche s'exécute, **Then** tous les filtres s'appliquent (ET) — chercher **dans** ses favoris fonctionne ; la branche FTS et les tris d'agrégat (`POPULARITY`, `PLANT_COUNT`) restent compatibles (EXP-02B inchangé).
6. **Given** `liked=true` et `page`/`size`, **When** plusieurs pages existent, **Then** l'enveloppe `PagedResult` (`items`, `page`, `size`, `totalElements`, `totalPages`) et le clamp de taille (100) sont ceux d'EXP-02B, `totalElements` exact sur le même `WHERE`.
7. **Given** deux quiz likés à la même seconde, **When** la liste est paginée, **Then** le départage `created_at DESC, id ASC` garantit un ordre total (pages stables).

### User Story 3 - L'état « aimé » n'est pas renvoyé par les lectures (Priority: P2 — Q6=A)

Sans nouveau champ de réponse, le mobile hydrate l'état des cœurs depuis la liste brute existante.

**Independent Test**: `GET /api/v1/feed` et `GET /api/v1/quizzes/search` sur des quiz likés : aucune trace de like dans les réponses (aucun `isLiked`) ; `GET /api/v1/quiz-likes` renvoie la liste brute du caller (contrat 0.4.0 inchangé).

**Acceptance Scenarios**:

1. **Given** un caller authentifié ayant liké des quiz de la page, **When** feed/search répondent, **Then** `QuizDtoOut` est **strictement inchangé** (aucun `isLiked` en v1 — Q6=A ; documenté comme extension future possible).
2. **Given** la liste brute `GET /quiz-likes`, **When** le mobile l'appelle (hydratation initiale + réconciliation au login), **Then** elle reste **inchangée** — non paginée, sans payload quiz, ordre non garanti (documenté : non contractuel ; le parcours passe par la recherche filtrée).

### User Story 4 - Le contrat publie le filtre et le tri (Priority: P2 — dépendance mobile)

**Independent Test**: l'OpenAPI régénéré décrit `liked` (défaut false) et `LIKED_AT` sur `GET /api/v1/quizzes/search` ; le SDK 0.5.0 est publié (tag `sdk-v0.5.0`) **avant** la validation mobile ; un client 0.4.0 désérialise sans erreur (montée additive).

**Acceptance Scenarios**:

1. **Given** le contrat modifié, **When** OpenAPI + SDK sont régénérés **ensemble**, **Then** publication **0.5.0** (constitution : publication avant validation mobile) ; `liked` et `LIKED_AT` sont des **valeurs de requête** seulement : un client 0.4.0, qui ne les envoie pas, ne les voit jamais.
2. **Given** un client SDK 0.4.0 existant, **When** il appelle l'API déployée sans `liked`, **Then** comportement strictement inchangé.

### Edge Cases

- **Toggle rapide (double-tap)** : POST→409 et DELETE→404 sont **tolérés comme succès** par le mobile (sémantique idempotente documentée) ; l'unicité DB reste la garde-fou ultime.
- **Like d'un quiz devenu invisible** (favori « fantôme ») : le like reste en base (pas de FK, aucune suppression de quiz n'existe aujourd'hui — aucun endpoint delete) ; il **n'apparaît plus** dans la liste `liked` (l'authz prime) et réapparaît si la visibilité s'élargit. Aucune purge n'est spécifiée en v1.
- **Like d'un quiz supprimé** : flux inexistant aujourd'hui ; si un jour `DELETE /quizzes` apparaît, les likes orphelins seront à traiter (pas de FK — documenté comme hypothèse, hors périmètre).
- **`liked=true` anonyme** : 401 explicite (jamais une liste vide silencieuse) ; le mobile ne l'envoie jamais sans session.
- **Terme très large combiné** : `liked=true` + `name` (recherche plein texte **dans** ses favoris) fonctionne — synergie assumée.
- **Volume** : la liste `liked` parcourt `quiz_like` par `user_id` via `uq_quiz_like_user_quiz` + `EXISTS` par quiz ; le tri `LIKED_AT` trie l'ensemble réduit du caller — `EXPLAIN` à documenter (SC-006), index `(user_id, liked_at)` **non** requis à l'échelle MVP (à documenter, pas à créer).
- **Filtre + tri d'agrégat** : `liked=true&sort=POPULARITY` — le like est un **filtre**, pas un tri ; l'ordre du tri demandé s'applique (authz inchangée).
- **Ancienne API + base inchangée** : **aucune migration** — pas de problème d'ordre de déploiement Liquibase ; seul le déploiement API précède la validation mobile (SDK 0.5.0).

## Requirements *(mandatory)*

> Les FR ci-dessous décrivent les décisions actées du 2026-12-08. Les précisions marquées *(plan)* sont des choix de plan **validés à la gate 2 du 2026-12-09** (C-A1..C-A5, `plan.md` § Choix contestables). *(amendé post-checklist 2026-12-09 — A-4)*

### Functional Requirements

- **FR-001** *(Q1=A — anonymes)* : Les trois endpoints like **restent réservés aux comptes authentifiés** (`HasRole.USER`). L'API **n'introduit aucun device id ni identité pseudonyme** : les favoris d'un visiteur non connecté relèvent de la persistance locale mobile (spec miroir), jamais du serveur. Le critère (4) de PLANT-18 est satisfait côté mobile, pas côté API.
- **FR-002** *(Q2=A — vocabulaire)* : Le vocabulaire **serveur reste « like »** (`quiz_like`, `/api/v1/quiz-likes`, `UserQuizLikedEvent`, `QuizLikesApi`) ; le vocabulaire **produit/mobile est « favori »**. L'équivalence « like = favori » est **définie une seule fois, ici** (définition normative unique) ; `sdk/README.md` et `docs/roles-and-permissions.md` y **renvoient** sans la redéfinir, et la traçabilité des deux dépôts la cite ; aucun renommage de table/endpoint/événement. *(amendé post-checklist 2026-12-09 — A-3)*
- **FR-003** *(resserrage d'autorisation)* : `LikeQuizUseCase` DOIT vérifier la **visibilité du quiz pour l'appelant** avant de persister le like (aujourd'hui seule l'existence est vérifiée — `BuildLikeStep` l. 66-67). Règle alignée sur la recherche : `GLOBAL`, ou auteur = appelant, ou `FRIEND` d'un ami accepté ; tout le reste (dont `UNLISTED` d'un tiers et `SYSTEM_GENERATED`) est refusé par **404 `QUIZ_NOT_FOUND`** *(plan, validé gate 2 du 2026-12-09 — C-A1/C-A2)*. Un like **déjà existant** reste répondu 409 `QUIZ_ALREADY_LIKED`, même si le quiz est devenu invisible. L'unlike d'un like existant reste permis quel que soit l'état de visibilité (retrait toujours possible). *(amendé post-checklist 2026-12-09 — A-4)*
- **FR-004** *(Q3=A — liste PLANT-53)* : `GET /api/v1/quizzes/search` DOIT accepter un paramètre booléen **`liked`** (défaut `false`) : seuls les quiz likés **par l'appelant** sont retournés ; le prédicat (`EXISTS` sur `quiz_like` par `user_id = caller`) est **toujours ANDé au groupe d'autorisation obligatoire** et aux filtres annexes, `liked=true` route **toujours** vers la branche SQL native (`sqlFilter` = source unique des filtres natifs, précédent EXP-02B) *(plan validé gate 2 — C-A5 : le chemin Criteria reste intact)* ; `totalElements` exact sur le même `WHERE`. `liked=true` **sans identité authentifiée ⇒ 401 explicite**. Un nouveau **`QuizSortField.LIKED_AT`** DOIT trier par `liked_at` (départages `created_at`, puis `id ASC`) ; avec `liked=true` et **sans** `sort`, l'ordre par défaut est `LIKED_AT DESC`, **y compris avec `name`** (ordre fixe documenté : il prime sur la pertinence) *(plan validé gate 2 — C-A3)*. `sort=LIKED_AT` sans `liked=true` ⇒ **400** *(plan validé gate 2 — C-A4)*. **Précédence 401 avant 400** : un appel **anonyme** qui porte `sort=LIKED_AT` sans `liked` satisfait les deux règles ; c'est **401 qui prime** (l'identité est vérifiée avant la cohérence des paramètres), le 400 ne s'appliquant qu'à un appelant authentifié. *(amendé post-checklist 2026-12-09 — A-2/A-4)*
- **FR-005** : `GET /api/v1/quiz-likes` (liste brute) **inchangé en v1** : non paginé, `UserQuizLikeDtoOut` sans payload quiz, ordre **non garanti** (à documenter dans l'OpenAPI comme non contractuel) ; il sert à l'hydratation initiale mobile et à la réconciliation au login (Q5/Q6). Sa pagination/son enrichissement sont explicitement hors périmètre.
- **FR-006** *(Q6=A)* : `QuizDtoOut`, `GET /api/v1/feed` et les réponses de recherche restent **sans `isLiked`** en v1 (aucun changement de réponse) ; l'état des cœurs est résolu côté mobile (liste brute + store local).
- **FR-007** : OpenAPI (`sdk/specs/api-docs.json`) et SDK (`api/sdk`) DOIVENT être régénérés **ensemble** et publiés en **0.5.0** (tag `sdk-v0.5.0`) **avant** la validation mobile (constitution) ; montée **additive** documentée dans le README SDK (paramètre optionnel + valeur d'enum tolérante ; client 0.4.0 non cassé). `sdk/scripts/release.sh minor` est utilisable tel quel (0.4.0 → 0.5.0).
- **FR-008** *(tests)* : couvrir — like/unlike/409/404 (existants, à conserver) ; **authz × like** (visible/invisible, auteur, ami, anonyme) ; **filtre `liked`** (exactitude, AND authz — un favori devenu invisible disparaît ; anonyme ⇒ 401 ; combiné `name`/`type`/`origin`/`taxonId`/tris d'agrégat) ; **ordre `LIKED_AT`** (départages, pages stables) ; **contrat** (anti-dérive OpenAPI : `liked` + `LIKED_AT` présents ; test de drift existant `QuizContractDriftTest`) ; **SDK** (génération + build) ; test d'intégration **web** du contrôleur like (lacune actuelle) ; ArchUnit (aucune nouvelle frontière — vérifier que le prédicat liked reste interne au module `quiz`).
- **FR-009** *(docs)* : `docs/roles-and-permissions.md` DOIT documenter les trois endpoints like (rôle USER) et le paramètre `liked` (authentification requise) — lacune actuelle. `docs/liquibase-notes.md` : **rien à changer** (aucune migration) — le consigner. `EXPLAIN` du chemin `liked` documenté (SC-006).

### Key Entities

- **`quiz_like`** (existante, inchangée) : `(id, user_id, quiz_id, liked_at)`, unicité `(user_id, quiz_id)` — la source de vérité serveur du « favori ».
- **`liked`** (nouveau paramètre, défaut false) : filtre « mes favoris » sur `GET /api/v1/quizzes/search`, ANDé à l'authz.
- **`QuizSortField.LIKED_AT`** (nouveau) : tri par ancienneté de like, ordre par défaut avec `liked=true` sans `sort`.
- **`UserQuizLikeApi` / `QuizLikesApi`** (existants, signatures inchangées) : ajout / retrait / liste brute — le vocabulaire « like » fait foi côté serveur.
- **Favori anonyme** : concept **absent de l'API** (Q1=A) — uniquement mobile.

## Success Criteria *(mandatory)*

- **SC-001**: 100 % des exécutions : la liste `liked=true` retourne **exactement** les quiz likés par le caller **et visibles pour lui** (authz ANDée, jamais élargie) ; un favori devenu invisible n'apparaît pas ; `totalElements` exact ; pages stables.
- **SC-002**: Like/unlike : 201/409/204/404 conformes ; **un quiz invisible pour l'appelant ne peut plus être liké** (resserrage FR-003) ; aucune régression des tests like existants (`QuizPlayUseCaseTest`, `QuizPlayPersistenceAdapterArrowContractTest`).
- **SC-003**: Aucune migration de schéma ; la table `quiz_like` est inchangée ; `GET /api/v1/feed`, `GET /api/v1/quizzes/search` sans `liked`, `GET /api/v1/quiz-likes` : réponses strictement inchangées.
- **SC-004**: OpenAPI + SDK régénérés solidairement, **0.5.0** taguée et publiée **avant** validation mobile ; montée additive (client 0.4.0 non cassé).
- **SC-005**: `mvn -pl quiz -am test` puis `mvn clean test` verts (code de production : `quiz-api` et `quiz` seuls ; test web ajouté dans `server` ; `feed` inchangé).
- **SC-006**: `EXPLAIN` documenté du chemin `liked` (`uq_quiz_like_user_quiz` servi par `user_id`) ; `docs/roles-and-permissions.md` couvre quiz-likes.

## Assumptions

- **Q1=A (acté 2026-12-08)** : favoris anonymes = local mobile ; aucune identité pseudonyme serveur. Revenir sur ce point rouvrirait le contrat (header, table, RGPD).
- **Échelle MVP** : la liste brute non paginée reste acceptable (likes par utilisateur ≪ 1000) ; l'ordre non garanti de `GET /quiz-likes` est toléré car non contractuel.
- **Aucune suppression de quiz** n'existe (aucun endpoint delete) : les « likes orphelins » sont impossibles en pratique ; hypothèse documentée, à revoir si un flux de suppression apparaît.
- **L'app mobile est le seul consommateur connu du SDK** ; la montée est additive (paramètre optionnel, enum tolérante).
- **Choix de plan (gate 2, détaillés dans `plan.md` § Choix contestables)** : 404 pour un like sur quiz invisible ; **`UNLISTED` d'un tiers refusé** (C-A2, aligné sur la recherche — à rouvrir quand le partage par lien existera, EXP-04) ; `EXISTS` en branche native ; 401 anonyme / 400 `LIKED_AT` sans `liked` (**401 vérifié d'abord**) ; `LIKED_AT` prime sur la pertinence ; test web du contrôleur like dans `server` (Testcontainers). *(amendé post-checklist 2026-12-09 — A-1/A-2)*

## Clarifications — tranchées le 2026-12-08

> Décisions de l'utilisateur : **A aux six questions**. Numérotation identique à la spec mobile miroir.

- **Q1 — Favoris anonymes.** **Retenu : A**, persistance locale seule (store mobile durable) ; connecté = likes serveur ; merge au login. *Non retenu : B (device id côté API)* — nouvelle identité pseudonyme, endpoints ouverts sans auth (spam), RGPD et nettoyage à spécifier, sans autre besoin produit. *Non retenu : C (abandon du critère 4)* — contredit un critère écrit de PLANT-18.
- **Q2 — Vocabulaire.** **Retenu : A**, « like » serveur / « favori » produit. *Non retenu : B (renommer le serveur en « favorite »)* — rupture de contrat et migration pour une valeur produit nulle. *Non retenu : C (« like » dans l'UI)* — renie la maquette « Quiz favoris » et la chaîne `feed_cd_favorite` déjà livrée.
- **Q3 — Liste PLANT-53.** **Retenu : A**, filtre `liked` + tri `LIKED_AT` sur la recherche (401 anonyme) ; `GET /quiz-likes` conservé pour l'hydratation et le merge. *Non retenu : B (endpoint dédié)* — duplique l'enrichissement et l'authz. *Non retenu : C (liste brute + N+1)* — N+1 réseau, aucun ordre garanti.
- **Q4 — Écran PLANT-53** *(surtout mobile)*. **Retenu : A**, écran dédié, liste simple sans filtre ni tri (maquette `882:4791`), accès par le raccourci Explorer. *Non retenu : B (origine « Favoris » dans la feuille de Rechercher seule)* — contredit le parcours Figma. *Non retenu : C (les deux)* — hors périmètre ; extension possible sans travail serveur.
- **Q5 — Sync local↔serveur** *(surtout mobile)*. **Retenu : A**, merge au login (push des favoris locaux manquants, 409 toléré ; pull `GET /quiz-likes` ; serveur fait foi) + file hors ligne minimale. *Non retenu : B (sync bidirectionnelle)* — moteur de synchronisation hors MVP. *Non retenu : C (mondes étanches)* — favoris anonymes perdus à la connexion. *Non retenu : D (strict réseau)* — cœur mort hors ligne alors que le feed s'affiche.
- **Q6 — État initial des cœurs.** **Retenu : A**, `GET /quiz-likes` une fois par session + store local. *Non retenu : B (`isLiked` sur `QuizDtoOut`)* — chaque page paierait la jointure, et le store local reste indispensable. *Non retenu : C (état par quiz)* — N+1.

## Out of Scope

- Tout renommage like → favorite (table, endpoints, événements, SDK) ; device id / identité pseudonyme serveur ; endpoints ouverts sans auth.
- `isLiked` dans `QuizDtoOut`/feed/search (extension future possible, tranchée Q6=A) ; pagination de `GET /api/v1/quiz-likes` ; suppression de quiz et purge des likes orphelins ; compteurs de likes par quiz (POPULARITY reste `COUNT(quiz_game)`, décision EXP-02B) ; « quiz récemment consultés » (raccourci voisin de la maquette, non planifié) ; partage, boutons « Jouer »/FAB de la variante Full de carte ; détail de quiz (EXP-04, **livré** le 2026-12-09 : `specs/EXP-04-detail-quiz/` ; le favori y reste la couche like de cette tranche, sans `isLiked`).
- Landing EXP-02C (terminé) ; dossiers `.specify/` non trackés — non touchés.

## Traçabilité

- Spec mobile miroir : `mobile/specs/005-quiz-favoris/spec.md` (PLANT-18/53 — cœur sur carte, écran « Quiz favoris », store local durable, merge au login).
- Issues Linear : **PLANT-18**, **PLANT-53** — équipe PLANT (le lead gère le tracking ; cette spec ne modifie pas Linear).
- Maquette Figma v3 (guide, pas interface finale) : page `0:1` — composant « Quiz Card » variante **`Style=Full` (`97:3036`)** (bouton icône 38×38 en fin de rangée de titre, slot cœur) ; écran **« Quiz favoris » (`882:4791`)** (app bar small « Quiz favoris », liste de cartes pleines, aucun filtre/tri) ; écran **Explore (`469:4488`)** (rangées raccourcis `878:4772` « li:heart + Quiz favoris + chevron » et `878:4778` « li:clock-5 + Quiz récemment consultés » au-dessus des segments).
- Specs antérieures et **flow-backs attendus en fin de tranche** : `specs/EXP-01-parcourir-quiz/` (les cartes du feed restent sans action hors le cœur — à réviser côté mobile) ; `specs/EXP-02A`/`EXP-02B` (le filtre `liked` rejoint la liste des filtres search, pertinence/tris inchangés) ; `specs/EXP-02C` (`liked` se combine à la recherche par auteur).
- Constitution : `.specify/memory/constitution.md` (SDK publié avant validation mobile, OpenAPI+SDK régénérés ensemble, authz jamais élargie, tests ciblés `mvn -pl quiz -am test`, flow-back).
- claude-mem : observations des phases specify/clarify (chantier « Quiz favoris », PLANT-18+53).
