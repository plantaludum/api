# Feature Specification: EXP-02B — Tranche API « Quiz officiels (`QuizType.EDITORIAL`) + tris popularité / nombre de plantes »

**Feature Branch**: `feat/exp-02b-filtrer-trier-quiz` (à créer en phase implement — **aucune branche créée** à ce stade).

**Produit (ID stable)**: `EXP-02B` (Notion tâche **041**, epic « Explorer les Quiz », sprint S2).

**Created**: 2026-12-02 | **Updated**: 2026-12-02 (phase `speckit-plan` ; phase `speckit-tasks` — écarts A1, A2, A3, A9, A11 résolus selon **décisions lead 2026-12-02**)

**Status**: **Approved** — décisions utilisateur du 2026-12-02 intégrées (miroir `mobile/specs/003-filtrer-trier-quiz/spec.md` §Clarifications) ; écarts de checklist résolus par **décisions lead 2026-12-02** (retouches chirurgicales) ; `plan.md` écrit ; **`tasks.md` écrit en phase tasks** ; aucun code, aucun commit, aucune migration appliquée.

**Input**: Notion 041 (filtrer par origine officiels/communautaires ; trier par popularité ou nombre de plantes ; filtres visibles et réinitialisables — côté mobile). Tranche API : tagger les quiz officiels par une **nouvelle valeur de `QuizType`**, étendre la whitelist de tri, faire honorer un tri explicite par la recherche plein texte, isoler le calcul de popularité, régénérer OpenAPI + SDK 0.3.0, enrichir le seeder dev.

## Décisions normatives (2026-12-02)

| # | Décision | Effet API |
|---|---|---|
| Q2 | Popularité = parties **menées à terme** ; calcul **isolé** pour pouvoir changer | `POPULARITY` = `COUNT(quiz_game WHERE status = 'COMPLETED')` via un composant de métrique dédié, remplaçable sans toucher au reste |
| Q4 | « Rajoute une valeur dans l'enum QuizType pour tagger les quiz officiels de plantaludum, proposés à tout le monde. » | `QuizType.EDITORIAL` ; quiz `EDITORIAL` toujours `GLOBAL` ; backfill des 3 éditoriaux ; filtre via le paramètre `type` existant |
| Q6 | Tri choisi = remplace la pertinence ; sans tri, pertinence | la branche FTS honore `sort`/`direction` **explicites** ; `sort` devient optionnel sans défaut |
| Q8 | Défaut = `CREATED_AT DESC` | inchangé sans `name` |
| Q9 | Livrer `POPULARITY` malgré 0 partie | ordre de départage = récence |
| T | Seeder dev enrichi | > 20 quiz, dates distinctes, 4..10 espèces, parties enregistrées, favoris optionnels |

## État des lieux (lecture seule, `main@eda69bd`)

- `QuizType { USER_REGISTERED, SYSTEM_GENERATED }` (`quiz-api/.../QuizDtos.kt:10`) « mirrors the domain's sealed Quiz types » ; utilisé : paramètre `type` de `/quizzes/search` (`QuizController.kt:105-106`), **réponse** `QuizDtoOut.type`, `QuizSearchCriteria.type`, filtre Criteria (`buildCriteria`) et SQL (`nameSqlFilter`), mapping domaine `QuizMappers.kt:25-28`, réhydratation `QuizPersistenceAdapter.kt:245` (`when (QuizType.valueOf(type))`), seeders (`.name`).
- Colonne `quiz.type VARCHAR(20) NOT NULL`, **sans contrainte CHECK** : `EDITORIAL` ne demande aucun DDL.
- Authz (`authorizationCriteria`, `nameSqlFilter`) : `GLOBAL OR author = caller OR (FRIEND AND author IN amis)`. Les quiz `SYSTEM_GENERATED` (PRIVATE, `author` NULL) ne sont **jamais listés** — y compris pour leur destinataire (l'authz porte sur `author`, pas `assigned_to`).
- Éditorial : `EditorialQuizzesSeeder` (PROD), 3 quiz `USER_REGISTERED`/`GLOBAL`, `author = UUID.nameUUIDFromBytes("plantaludum:editorial-author")` = `438bc830-df5e-3c75-baad-be64b1f08d1e`.
- `QuizSortField { NAME, CREATED_AT }` (`QuizApi.kt:23`) ; contrôleur `sort` défaut `CREATED_AT` — le SDK 0.2.0 **envoie toujours** `sort=CREATED_AT` ; la branche FTS ignore `sort`/`direction` (`QuizPersistenceAdapter.kt:57`, `:129-131`).
- SDK 0.2.0 : `PlantaludumClient.json = Json { ignoreUnknownKeys = true; isLenient = true }` ; `QuizDtoOut.type` `@Required` sans défaut ⇒ **une valeur d'enum inconnue fait échouer la désérialisation de la page entière**.
- Données dev : 13 quiz, 0 `quiz_game`, 0 `quiz_like`, 10 quiz démo au même `created_at`.
- Dérives : description `name` « Case-insensitive substring match » (`QuizController.kt:101`, `api-docs.json:618`, SDK `QuizzesApi.kt:174`) alors que le runtime est FTS ; commentaire de `./seed` cite `mvn -pl server liquibase:update` au lieu de `mvn -N liquibase:update`.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Quiz officiels : un type explicite, proposé à tous (Priority: P1)

**Independent Test**: base migrée + seed PROD+DEV : `?type=EDITORIAL` renvoie exactement les 3 quiz éditoriaux (anonyme compris) ; `?type=USER_REGISTERED` n'en renvoie aucun ; sans `type`, tout le catalogue visible.

**Acceptance Scenarios**:

1. **Given** une base existante contenant les 3 quiz éditoriaux en `USER_REGISTERED`, **When** la migration est appliquée, **Then** ces 3 quiz (et eux seuls) passent en `EDITORIAL` ; toute autre ligne est inchangée.
2. **Given** une base vierge, **When** migration puis `EditorialQuizzesSeeder` s'exécutent, **Then** les 3 quiz sont créés directement en `EDITORIAL`, `GLOBAL`.
3. **Given** `type=EDITORIAL`, **When** un anonyme appelle la recherche (avec ou sans `name`), **Then** seuls des quiz officiels reviennent ; `type=USER_REGISTERED` n'en renvoie aucun.
4. **Given** `author=<caller>&type=USER_REGISTERED` (« Mes quiz »), **When** l'appelant est authentifié, **Then** seuls ses quiz (toute visibilité) reviennent.
5. **Given** un quiz `EDITORIAL` en base, **When** il est lu (`GET /quizzes/{id}`, recherche, feed), **Then** la réponse porte `type = "EDITORIAL"`, `visibility = "GLOBAL"`, `author` = l'auteur éditorial (inchangé).
6. **Given** une ligne `EDITORIAL` dont la visibilité n'est pas `GLOBAL` (corruption), **When** elle est réhydratée, **Then** une erreur de validation est levée (invariant de type, comme `SystemGeneratedQuiz` ⇒ `PRIVATE`).
7. **Given** `POST /api/v1/quizzes`, **When** un utilisateur crée un quiz, **Then** il est `USER_REGISTERED` (aucun moyen de créer un `EDITORIAL` par l'API).

### User Story 2 - Trier par nombre de plantes et par popularité (Priority: P1)

**Independent Test**: seeder dev enrichi appliqué ; `?sort=PLANT_COUNT` ⇒ espèces distinctes décroissantes ; `?sort=POPULARITY` ⇒ parties `COMPLETED` décroissantes ; départage récence puis id.

**Acceptance Scenarios**:

1. **Given** des quiz avec des parties `COMPLETED` et `ABANDONED`, **When** `sort=POPULARITY` (direction par défaut `DESC`), **Then** l'ordre est `nb COMPLETED DESC, created_at DESC, id ASC` ; les `ABANDONED` ne comptent pas.
2. **Given** aucune partie, **When** `sort=POPULARITY`, **Then** la réponse est complète et ordonnée `created_at DESC, id ASC`.
3. **Given** des quiz de 4 à 10 espèces, **When** `sort=PLANT_COUNT`, **Then** l'ordre est `COUNT(DISTINCT taxon_id) DESC, created_at DESC, id ASC`, calculé sur le **quiz entier** même si `taxonId` filtre la liste.
4. **Given** `direction=ASC` avec un tri d'agrégat, **When** l'appel aboutit, **Then** l'ordre est `<agrégat> ASC, created_at ASC, id ASC` (la date suit la direction ; la clé finale reste `id ASC`).
5. **Given** les deux tris, **When** `totalElements` est calculé, **Then** il est exact (authz + filtres identiques au chemin page).
6. **Given** des données figées, **When** on parcourt toutes les pages, **Then** l'union des pages = l'ensemble filtré, sans doublon ni perte (ordre total). Si les compteurs changent entre deux pages, un glissement est possible (pas d'instantané en v1 — documenté).

### User Story 3 - La recherche plein texte honore un tri explicite (Priority: P1)

**Acceptance Scenarios**:

1. **Given** `name=…` **sans** `sort`, **When** la recherche s'exécute, **Then** l'ordre est `ts_rank DESC, created_at DESC, id ASC` (EXP-02A inchangé).
2. **Given** `name=…&sort=POPULARITY|PLANT_COUNT|CREATED_AT|NAME`, **When** la recherche s'exécute, **Then** les résultats sont ceux qui correspondent au terme (mêmes ensemble et `totalElements` qu'en pertinence), ordonnés par `<critère> <dir>, created_at <dir>, id ASC`.
3. **Given** `name` absent et `sort` absent, **When** la recherche s'exécute, **Then** l'ordre est `created_at DESC, id ASC` (défaut historique).
4. **Given** `name` + `type` + `sort`, **When** la recherche s'exécute, **Then** tous les filtres s'appliquent (ET) et le tri est honoré.

### User Story 4 - Contrat régénéré, versionné, sans régression (Priority: P2)

**Acceptance Scenarios**:

1. **Given** le chantier livré, **When** l'OpenAPI est inspecté, **Then** il décrit : `QuizType` à trois valeurs (paramètre `type` et `QuizDtoOut.type`), `sort` à quatre valeurs **sans défaut** avec la règle « absent ⇒ pertinence si `name`, sinon `CREATED_AT` », descriptions corrigées de `name` (FTS) et `type` (sens de chaque valeur) ; aucun autre écart.
2. **Given** l'enum `QuizType`/`QuizSortField` et `sdk/specs/api-docs.json`, **When** le test anti-dérive s'exécute, **Then** les valeurs coïncident exactement.
3. **Given** le littéral UUID du backfill, **When** le test anti-dérive s'exécute, **Then** il est égal à `UUID.nameUUIDFromBytes("plantaludum:editorial-author")` et à l'auteur du seeder.
4. **Given** les tests existants de recherche, feed, seeders, **When** `mvn -pl quiz -am test`, `mvn -pl feed -am test` puis `mvn test`, **Then** ils sont verts ; seules les assertions qui fixaient `type = USER_REGISTERED` pour les quiz **éditoriaux** évoluent (changement voulu, consigné).
5. **Given** la migration, **When** appliquée par `mvn -N liquibase:update`, **Then** jamais au boot, idempotente, rollback documenté et testé.

### User Story T - Seeder dev enrichi : un jeu de données qui démontre la pagination et les tris (technique interne, Priority: P2)

**Why this priority**: tâche technique demandée par l'utilisateur ; sans elle, `POPULARITY` (0 partie), les égalités et la pagination ne sont pas démontrables. Rattachée explicitement à **SC-007** et à **FR-014**. *(Décision lead 2026-12-02 — A3 : mini story technique interne.)*

**Independent Test**: `./seed up --type dev` (puis `./seed replay` sur une base déjà seedée) : 33 quiz (30 démo aux `created_at` distincts + 3 éditoriaux), 4 à 10 espèces, ~120 parties non uniformes ⇒ `sort=POPULARITY` et `sort=PLANT_COUNT` produisent des ordres non triviaux et une pagination > 20 sans doublon (SC-007).

**Acceptance Scenarios**:

1. **Given** une base dev, **When** `./seed up --type dev` s'exécute, **Then** : 30 quiz démo `GLOBAL` aux `created_at` distincts, 4 à 10 espèces chacun, et ~120 parties `COMPLETED`/`ABANDONED` réparties non uniformément sur 5 joueurs synthétiques, enregistrées via `UserQuizGameApi.recordUserQuizGame` (progression cohérente).
2. **Given** un seed appliqué, **When** `up` puis `down` sont rejoués, **Then** les deux sont idempotents ; `down` supprime les **rows seedées** (quiz/parties) **sans compenser la progression** (outil dev : `./seed replay` régénère — décision lead 2026-12-02, A7).
3. **Given** le jeu enrichi, **When** la validation mobile V4/V6 du quickstart s'exécute, **Then** SC-007 est tenu : tris populaires/plantes démontrables et pagination > 20 sans doublon.

### Edge Cases

- **Ancienne API + base migrée** : `QuizType.valueOf("EDITORIAL")` échoue dans l'ancienne version ⇒ ordre de déploiement : nouvelle API d'abord (elle lit les deux états), migration ensuite ; rollback : migration d'abord, API ensuite.
- **Nouvelle API + base non migrée (fenêtre transitoire, décision lead 2026-12-02 — A11)** : entre le déploiement de la nouvelle API et `liquibase:update`, la base ne porte pas encore `EDITORIAL` ⇒ `type=EDITORIAL` renvoie une **page vide** (filtre sur une valeur absente, aucune erreur) ; comportement silencieux et transitoire, à documenter dans `docs/liquibase-notes.md` (tâche flow-back T175).
- **Client SDK 0.2.0 après déploiement** : échoue sur toute page contenant un `EDITORIAL` ⇒ montée coordonnée (plan §Versionnement).
- **`type=SYSTEM_GENERATED`** : page vide (jamais listés) — inchangé.
- **Re-seed** : `EditorialQuizzesSeeder` écrit `EDITORIAL` ; un ledger déjà appliqué ne rejoue pas (`seeder_history`) — la migration couvre l'existant.
- **Égalités** (plage 4..10 espèces, popularité nulle) : départage date puis id.
- **Quiz sans espèce / sans partie** : `LEFT JOIN` + `COALESCE(…, 0)` — jamais exclu.
- **Valeur d'enum invalide** (`type`, `sort`, `direction`) : 400 Spring existant.
- **`taxonId` + `PLANT_COUNT`** : le compte n'est pas restreint au taxon filtré.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: `QuizType` DOIT gagner la valeur **`EDITORIAL`** (quiz officiel Plantaludum, proposé à tous) ; le domaine gagne le sous-type scellé correspondant, dont la visibilité est **toujours `GLOBAL`** par construction (miroir de `SystemGeneratedQuiz` ⇒ `PRIVATE`) et qui porte l'auteur éditorial ; les `when` exhaustifs (mappers, réhydratation) le traitent.
- **FR-002**: Un changeSet Liquibase (`quiz-6-editorial-quiz-type`) DOIT backfiller `UPDATE quiz SET type = 'EDITORIAL' WHERE type = 'USER_REGISTERED' AND author = '438bc830-df5e-3c75-baad-be64b1f08d1e' AND visibility = 'GLOBAL'`, avec rollback `UPDATE quiz SET type = 'USER_REGISTERED' WHERE type = 'EDITORIAL'` ; exécuté par `mvn -N liquibase:update`, jamais au boot ; aucun DDL.
- **FR-003**: `EditorialQuizzesSeeder` DOIT écrire `type = EDITORIAL` ; `DemoQuizzesSeeder` et `CreateQuizUseCase` restent `USER_REGISTERED`.
- **FR-004**: Le filtre d'origine DOIT réutiliser le paramètre `type` existant (aucun nouveau paramètre) : officiels = `EDITORIAL`, communautaires = `USER_REGISTERED` ; sa description OpenAPI DOIT expliciter les trois valeurs.
- **FR-005**: `QuizSortField` DOIT devenir `{ NAME, CREATED_AT, POPULARITY, PLANT_COUNT }`.
- **FR-006**: Le paramètre `sort` DOIT devenir **optionnel sans valeur par défaut** : absent ⇒ pertinence (`ts_rank DESC, created_at DESC, id ASC`) si `name` est présent, sinon `created_at DESC, id ASC`. `direction` garde le défaut `DESC` **et est normalisée à `DESC` quand `sort` est absent** — l'ordre par défaut (pertinence ou `CREATED_AT DESC`) est fixe, la direction ne s'applique qu'à un tri explicite ; vocabulaire unique « normalisée à `DESC` », plus de « ignorée » (analyze A5, décision lead 2026-12-02). *(Décision lead 2026-12-02 — A9.)*
- **FR-007**: Avec `sort` présent, l'ordre DOIT être `<critère> <dir>, created_at <dir>, id ASC` pour les tris d'agrégat, sur les deux chemins (avec ou sans `name`) ; les tris `NAME`/`CREATED_AT` sans `name` gardent exactement l'ordre actuel (chemin Criteria intact : `<colonne> <dir>, id ASC`).
- **FR-008**: `PLANT_COUNT` = `COUNT(DISTINCT quiz_species.taxon_id)` du quiz entier ; `POPULARITY` = valeur fournie par le **composant de métrique de popularité** (v1 : `COUNT(*) FROM quiz_game WHERE status = 'COMPLETED' GROUP BY quiz_id`). Changer la définition de la popularité NE DOIT toucher que ce composant (et son test).
- **FR-009**: Les tris d'agrégat et la branche FTS avec tri explicite DOIVENT s'exécuter en SQL natif, avec authz et filtres annexes **identiques** au chemin Criteria (un seul constructeur de clause partagé), `totalElements` exact, rechargement défense en profondeur par ids de page (motif EXP-02A).
- **FR-010**: `GET /api/v1/feed` : paramètres, enveloppe et ordre inchangés ; ses items peuvent porter `type = EDITORIAL`.
- **FR-011**: OpenAPI (`sdk/specs/api-docs.json`) et SDK (`api/sdk`) DOIVENT être régénérés **ensemble** ; version **0.3.0** (tag `sdk-v0.3.0`) publiée **avant** la validation mobile ; descriptions `name` (FTS) et `type` corrigées.
- **FR-012**: Tests DOIVENT couvrir : backfill (base peuplée : éditoriaux seuls basculés ; rollback) ; invariant `EDITORIAL ⇒ GLOBAL` ; `type=EDITORIAL|USER_REGISTERED` × authz (anonyme, caller, amis) sur les deux chemins ; **`POPULARITY`/`PLANT_COUNT` × authz (`GLOBAL` / auteur / ami) — tests croisés : les tris d'agrégat ne révèlent jamais plus que le chemin Criteria (décision lead 2026-12-02 — A2)** ; `POPULARITY` (COMPLETED seul, zéro partie, égalités, ASC) ; **test de substituabilité de `QuizPopularityMetric`** (l'adapter construit avec une métrique factice ordonne selon elle — prouver que changer la définition ne touche que le composant et son test — décision lead 2026-12-02, **A1**) ; `PLANT_COUNT` (DISTINCT, quiz entier sous `taxonId`, égalités, ASC) ; FTS + tri explicite (même ensemble, ordre demandé) ; FTS sans tri (EXP-02A inchangé) ; pagination exhaustive sans doublon ; anti-dérive enum ↔ OpenAPI et littéral UUID ↔ seeder ; seeder enrichi idempotent (`up`/`down`).
- **FR-013**: `EXPLAIN` des deux tris d'agrégat DOIT être documenté au volume dev enrichi ; aucun index ajouté sans mesure (`quiz_species.quiz_id`, `quiz_game.quiz_id` : évolution documentée).
- **FR-014**: Le seeder dev DOIT être enrichi (tâche utilisateur) : ≥ 30 quiz démo, `created_at` distincts, 4 à 10 espèces, parties `COMPLETED`/`ABANDONED` réparties de façon non uniforme enregistrées par le cas d'usage de `POST /api/v1/quiz-games` (`UserQuizGameApi.recordUserQuizGame`) ; favoris optionnels ; `up`/`down` idempotents ; **`down` supprime les rows seedées (quiz_game) sans compenser la progression** (outil dev, `./seed replay` régénère — décision lead 2026-12-02, A7). Ce seeder est rattaché explicitement à **SC-007** et à la story technique interne « User Story T » (décision lead 2026-12-02, **A3**).
- **FR-015**: Le commentaire de `./seed` DOIT citer `mvn -N liquibase:update`.

### Key Entities

- **`QuizType.EDITORIAL`** : quiz officiel ; `GLOBAL` ; auteur = auteur éditorial synthétique.
- **Auteur éditorial** : `438bc830-df5e-3c75-baad-be64b1f08d1e` — utilisé par le backfill (une fois) et le seeder ; jamais dans la logique de requête.
- **Métrique de popularité** : composant de persistance fournissant le sous-ensemble SQL `(quiz_id, score)` ; v1 = parties `COMPLETED`.
- **`QuizSortField`** : whitelist ; `sort` nullable dans `SearchQuizzesQuery`/`QuizSearchCriteria`.

## Success Criteria *(mandatory)*

- **SC-001**: `type=EDITORIAL` renvoie exactement les 3 quiz officiels (seed PROD+DEV), `type=USER_REGISTERED` aucun d'eux, avec et sans `name`, dans 100 % des exécutions.
- **SC-002**: Ordres `POPULARITY`/`PLANT_COUNT` exacts, pages exhaustives sans doublon à données figées, `totalElements` exact.
- **SC-003**: Sans `sort` ni `type=EDITORIAL`, recherche (deux chemins) et feed identiques à aujourd'hui (contenu, ordre, enveloppe) — hormis la valeur `type` des 3 quiz éditoriaux.
- **SC-004**: Backfill + rollback vérifiés sur base Testcontainers peuplée.
- **SC-005**: OpenAPI + SDK 0.3.0 régénérés solidairement, anti-dérive vert, SDK publié avant validation mobile.
- **SC-006**: `mvn -pl quiz -am test`, `mvn -pl feed -am test`, `mvn test` verts (`mvn clean test` si une gate paraît suspecte).
- **SC-007**: `EXPLAIN` documenté ; seeder enrichi rend pagination (> 20) et tris démontrables.

## Assumptions

- L'officiel est un **type**, pas une colonne (note utilisateur Q4) ; `type` cesse de ne coder que « qui a produit » pour coder aussi l'origine éditoriale — décrit dans l'OpenAPI.
- Les quiz officiels gardent `author` = auteur éditorial (aucun changement de colonne, rollback trivial, `QuizDtoOut.author` inchangé).
- Pas de compteurs dénormalisés ; agrégation à la lecture ; volume MVP.
- Popularité : `ABANDONED` exclu (cohérent avec `quiz_progression.times_played`) ; favoris = évolution par remplacement du composant de métrique.
- La 0.3.0 est une montée **coordonnée** (rupture de lecture pour 0.2.0) ; seul consommateur connu : l'application mobile.

## Out of Scope

- Nouveau paramètre `origin` (remplacé par `type`, Q4) ; extension de `/feed` ; champs ajoutés à `QuizDtoOut` (compteurs, nom d'auteur). *(Le nom d'auteur est ajouté depuis par EXP-02C : `authorName`, sur demande `includeAuthor=true`, search et feed — voir la révision en fin de document.)*
- Favoris dans la popularité, filtres `likedBy`/`playedBy`/`min/maxSpeciesCount`.
- Instantané de pagination (keyset/snapshot).
- Index sans mesure ; exécution de migration ou de seed au boot.

## Traçabilité

- Spec produit : `mobile/specs/003-filtrer-trier-quiz/spec.md` (+ `research.md`, `contracts/api-contract.md`).
- `data-model.md`, `plan.md` (ce dossier).
- Specs antérieures : `specs/EXP-01-parcourir-quiz/`, `specs/EXP-02A-rechercher-quiz/`.
- Constitution : `.specify/memory/constitution.md`.
- claude-mem : #7080–#7083 (clarify) + notes de la phase plan.


## Révision — flow-back EXP-02C (2026-12-07, PLANT-50/PLANT-52)

- L'invariant « aucun nom d'auteur exposé » est **levé** : `QuizDtoOut` porte un champ plat nullable **`authorName`** (`username` de l'auteur), rempli seulement si `includeAuthor=true` (search **et** feed) pour un quiz `USER_REGISTERED` dont l'auteur est connu du miroir local `user_profile` ; **null** pour `EDITORIAL` et `SYSTEM_GENERATED`. SDK 0.4.0, montée additive.
- `name` matche aussi le `username` de l'auteur ; un tri explicite (`POPULARITY`, `PLANT_COUNT`, …) s'applique à l'union titre ∪ auteur, autorisations inchangées.
- Détail : `specs/EXP-02C-rechercher-quiz-par-auteur/`.

## Révision — flow-back EXP-05 (2026-12-09, PLANT-18/PLANT-53)

- `liked` rejoint les filtres de la branche SQL native (`sqlFilter`, prédicat `EXISTS` sur `quiz_like`, ANDé à l'autorisation) ; le chemin Criteria est inchangé.
- `QuizSortField` gagne **`LIKED_AT`** (seulement avec `liked=true`, 400 sinon, 401 anonyme d'abord) ; départage commun `created_at` même direction puis `id ASC`. `POPULARITY`/`PLANT_COUNT` se combinent à `liked` sans changement. SDK 0.5.0 additif.
- Détail : `specs/EXP-05-quiz-favoris/`.
