# Implementation Plan: EXP-02B — Tranche API « Quiz officiels (`QuizType.EDITORIAL`) + tris popularité / nombre de plantes »

**Branch**: `feat/exp-02b-filtrer-trier-quiz` (à créer en implement) | **Date**: 2026-12-02, amendée en phase `speckit-tasks` (**décisions lead 2026-12-02** : A6 statut C-A1, A7 `down`/likes, A11 fenêtre transitoire, A12 résolubilité `UserQuizGameApi`), **puis raffinée sur l'analyze (round 2, 2026-12-02 — écarts `analysis.md` A1–A9)** : publication = `release.sh minor` depuis `main`, sans bump manuel (analyze A3) ; idempotence games + progression (analyze A8) ; invariant levé dans l'adaptateur, divergence voulue (analyze A7) ; `direction` normalisée `DESC` sans `sort` (analyze A5) ; `QuizContractDriftTest` créé en T177 avec sa référence (analyze A1) ; harnais migration dédié (analyze A9) | **Spec**: [spec.md](./spec.md) | **Data model**: [data-model.md](./data-model.md)

**Input**: `specs/EXP-02B-filtrer-trier-quiz/spec.md` (Approved) ; miroir produit `mobile/specs/003-filtrer-trier-quiz/`.

## Summary

Les quiz officiels deviennent un **type** (`QuizType.EDITORIAL`, toujours `GLOBAL`, nouveau sous-type scellé `EditorialQuiz`), backfillé par un changeSet de données sur l'auteur éditorial déterministe, filtrable par le paramètre `type` existant. La whitelist de tri gagne `POPULARITY` (parties `COMPLETED`, calcul isolé dans un composant `QuizPopularityMetric`) et `PLANT_COUNT` (espèces distinctes). Le paramètre `sort` devient optionnel sans défaut pour que la recherche plein texte puisse **honorer un tri explicite** (Q6=C) tout en gardant la pertinence quand aucun tri n'est demandé. Une branche SQL native unifiée sert les tris d'agrégat et la FTS ; le chemin Criteria historique reste intact. OpenAPI + SDK régénérés ensemble en **0.3.0** (montée coordonnée : rupture de lecture pour 0.2.0). Le seeder dev est enrichi (tâche utilisateur) pour rendre pagination et tris démontrables.

## Technical Context

**Language/Version**: Kotlin 2.3.21 / Java 21, Spring Boot 4, Maven multi-modules (modulith).
**Primary Dependencies**: Spring Data JDBC (Criteria + `NamedParameterJdbcTemplate`), Arrow, Liquibase, springdoc (OpenAPI), générateur SDK (`sdk/scripts/generate.sh` + `postprocess.py`).
**Storage**: PostgreSQL 17 ; **aucun DDL** ; un changeSet de données (`quiz-6-editorial-quiz-type`).
**Testing**: Kotest/AssertK/Testcontainers — `QuizPersistenceAdapterArrowContractTest` (SQL réel), `QuizSearchControllerTest`, `SearchQuizzesUseCaseTest`, `QuizUseCaseTest`, `GetFeedUseCaseTest`, tests seeders `server/src/test/.../seeder/*` (Testcontainers), ArchUnit.
**Performance Goals**: volume MVP (< 1 000 quiz) ; `EXPLAIN` documenté au volume dev enrichi.
**Constraints**: migration et seed jamais au boot ; contrat + SDK régénérés ensemble ; SDK publié avant validation mobile ; rupture = décision de versionnement explicite.

## Constitution Check

| Gate | Statut |
|---|---|
| Chaîne Spec Kit (specify → clarify → plan → tasks → analyze → implement) | PASS — clarify tranchée (Q1..Q9) ; plan écrit ; tasks à suivre |
| Couches et frontières (`domain`, `application.port`, `adapter.out.persistence`, `config`) | PASS — tout reste dans `quiz`/`quiz-api` ; la métrique de popularité vit dans `adapter.out.persistence.ranking` (SQL), câblée dans `config` ; aucune jointure inter-contextes (`quiz_game` appartient au module `quiz`) |
| ArchUnit | PASS sous condition — vérifier que le nouveau paquet `ranking` respecte les règles existantes ; seeders nouveaux implémentent `Seeder` (règle `seederClassesFollowConvention`) |
| Liquibase + rollback + compatibilité version déployée | PASS — changeSet de données avec rollback ; ordre de déploiement documenté (§Versionnement) |
| Contrat OpenAPI + SDK solidaires, publication avant validation mobile | PASS — §E |
| **Rupture de contrat ⇒ décision de versionnement** | **Versionnement acté (0.3.0 coordonnée) ; C-A1 NON marqué validé** — `QuizDtoOut.type` gagne `EDITORIAL` (rupture de lecture SDK 0.2.0) et `sort` perd son défaut (§Versionnement, C-A1). **Reste pendante côté user** la question « l'application 0.2.0 est-elle publiée en magasin ? » — à trancher **au go user** avant la publication `sdk-v0.3.0` (décision lead 2026-12-02 — A6 ; tâche flow-back T196 du `tasks.md` mobile) |
| Tests unitaires + intégration + ArchUnit ; gates par module puis `mvn test` | PASS — §Gates |

## Project Structure

### Documentation (this feature)
```text
specs/EXP-02B-filtrer-trier-quiz/
├── spec.md          # Approved (+ correctifs lead 2026-12-02)
├── data-model.md    # Approved
├── plan.md          # ce fichier
└── tasks.md         # écrit (phase tasks 2026-12-02, T160–T178)
```

### Source Code (impact)
```text
quiz-api/src/main/kotlin/org/plantaludum/base/quiz/application/port/in/
├── QuizDtos.kt                 # QuizType + EDITORIAL, @Schema des 3 sens
└── QuizApi.kt                  # QuizSortField + POPULARITY, PLANT_COUNT ; SearchQuizzesQuery.sort nullable
quiz/src/main/kotlin/org/plantaludum/base/quiz/
├── domain/Quiz.kt              # + EditorialQuiz (GLOBAL forcé)
├── application/mappers/QuizMappers.kt            # when à 3 branches
├── application/port/out/QuizSearchCriteria.kt     # sort nullable
├── application/workflows/SearchQuizzesUseCase.kt  # relais sort nullable (:88)
├── adapter/in/web/api/v1/QuizController.kt       # sort sans défaut ; descriptions name/type/sort
├── adapter/out/persistence/QuizPersistenceAdapter.kt  # routage, branche native unifiée, réhydratation EDITORIAL
├── adapter/out/persistence/ranking/QuizPopularityMetric.kt  # NOUVEAU (interface + CompletedGamesPopularity)
├── adapter/out/persistence/seeders/EditorialQuizzesSeeder.kt  # type EDITORIAL
├── adapter/out/persistence/seeders/DemoQuizzesSeeder.kt       # 30 quiz, dates distinctes, 4..10 espèces
├── adapter/out/persistence/seeders/DemoQuizGamesSeeder.kt     # NOUVEAU (DEV)
├── adapter/out/persistence/seeders/DemoQuizLikesSeeder.kt     # NOUVEAU (DEV, optionnel)
└── adapter/out/config/QuizPersistenceConfig.kt   # bean QuizPopularityMetric
quiz/src/main/resources/db/changelog/quiz/db.changelog-quiz.yaml  # + quiz-6-editorial-quiz-type
feed/                            # aucun changement de code (GetFeedUseCase.kt:61 passe sort = CREATED_AT explicitement)
sdk/specs/api-docs.json, sdk/src/**, sdk/build.gradle.kts (0.3.0 — via `release.sh minor` au moment de publier, analyze A3)
seed                             # commentaire mvn -N liquibase:update
docs/liquibase-notes.md          # quiz-6 + ordre de déploiement
```

## Design

### A. Type `EDITORIAL` (domaine → contrat)

1. `QuizType` + `EDITORIAL` ; `@Schema` décrivant les 3 valeurs (D15).
2. `Quiz.kt` : `EditorialQuiz(author: UserId, data)` avec `of(id, name, author, species, createdAt, updatedAt)` qui appelle `newQuizData(..., QuizVisibility.GLOBAL, ...)`. KDoc : « Official Plantaludum quiz offered to everyone: always GLOBAL; its author is the synthetic editorial author. »
3. `QuizMappers.toDtoOut` : `type`, `author` (= `author.value`), `assignedTo` (null) pour `EditorialQuiz`.
4. `QuizPersistenceAdapter.toRegisteredQuiz` : branche `EDITORIAL` ; si `visibility != GLOBAL` ⇒ `ValidationError("EDITORIAL quiz $id must be GLOBAL")` — **divergence VOULUE** d'avec le prétendu « miroir » `SystemGeneratedQuiz ⇒ PRIVATE` (celui-ci est une coercition silencieuse qui ignore la colonne) ; le contrôle vit dans l'adaptateur **avant** `EditorialQuiz.of` (qui n'a pas de paramètre de visibilité), dans le bloc `either<ValidationErrors, Quiz>` (erreur = `nonEmptyListOf(ValidationError(...))`, motif `Quiz.kt:45-47`) ; **pas de `requireNotNull`** (hors Raise ⇒ 500) ; test : `handle(QuizCreatedEvent(dto EDITORIAL + visibility PRIVATE))` puis `findById` ⇒ `Left` [lead 2026-12-02, analyze A7].
5. Grep de contrôle avant commit : `rg "QuizType\.|is UserRegisteredQuiz|SystemGeneratedQuiz" api/` — tout `when` non exhaustif (sur `Quiz` sealed, exhaustif par compilation) ou tout `if (type == USER_REGISTERED)` est revu.
6. Effet authz : aucun changement de code — `EDITORIAL` est `GLOBAL` ⇒ visible de tous ; `author = caller` ne matche jamais l'auteur synthétique. `type=SYSTEM_GENERATED` reste vide.

### B. Migration + seeders + anti-dérive

1. ChangeSet `quiz-6-editorial-quiz-type` (data-model §1), rollback documenté, entrée dans `docs/liquibase-notes.md` (ordre de déploiement).
2. `EditorialQuizzesSeeder` : `type = QuizType.EDITORIAL.name` ; KDoc mise à jour.
3. **Test anti-dérive du littéral** `EditorialAuthorDriftTest` (module `quiz`, unitaire) : lit `db.changelog-quiz.yaml` (classpath), extrait le littéral du changeSet `quiz-6`, l'égalise à `UUID.nameUUIDFromBytes("plantaludum:editorial-author".toByteArray())`. Pour partager la valeur avec le seeder sans dupliquer : constante `internal val EDITORIAL_AUTHOR_ID` dans un fichier hors du paquet `seeders` (la règle ArchUnit interdit les types non-`Seeder` dans ce paquet — une constante top-level dans `adapter/out/persistence/EditorialAuthor.kt` convient), utilisée par le seeder et par le test.
4. **Test anti-dérive contrat** `QuizContractDriftTest` : `QuizType.entries` et `QuizSortField.entries` == enums de `sdk/specs/api-docs.json` (paramètres `type`/`sort` de `/api/v1/quizzes/search` et schéma `QuizDtoOut.type`). Échoue si l'enum Kotlin évolue sans régénération. **Créé en T177, en même temps que sa référence** (le snapshot régénéré) — jamais en T164 : rouge par construction tant que `api-docs.json` porte 2 valeurs [lead 2026-12-02, analyze A1].
5. Test de migration — **classe dédiée avec son propre conteneur Testcontainers** [lead 2026-12-02, analyze A9] : `update` → `rollbackCount(1)` **sur le changelog module-local uniquement (jamais le master)** → insérer l'éditorial + le communautaire + le `USER_REGISTERED` FRIEND du même auteur synthétique (garde `visibility = 'GLOBAL'`) → `update` → seul l'éditorial GLOBAL bascule ; `rollbackCount(1)` → retour exact à l'état initial ; « re-run = 0 » vérifié en JDBC (ré-exécuter l'`UPDATE` du changeSet, `updateCount = 0`).
6. Tests seeders existants (`EditorialQuizzesSeederTest:62` compte `type = 'USER_REGISTERED'`) : **mise à jour voulue** vers `EDITORIAL` — consignée en flow-back (seule assertion autorisée à changer, avec `DemoQuizzesSeederTest` pour le nouveau volume).

### C. Tris d'agrégat + branche native unifiée

1. `QuizSortField` + `POPULARITY`, `PLANT_COUNT` ; `SearchQuizzesQuery.sort: QuizSortField? = null` ; `QuizSearchCriteria.sort: QuizSortField?`.
2. `QuizController` : `@RequestParam(required = false) sort: QuizSortField?` (supprimer `defaultValue`) ; descriptions `name` (FTS), `type` (3 sens), `sort` (« Absent: relevance when `name` is given, otherwise CREATED_AT. POPULARITY = completed games; PLANT_COUNT = distinct species. Ties: created_at in the same direction, then id ascending. »).
3. `GetFeedUseCase` (module `feed`) passe déjà `sort = QuizSortField.CREATED_AT` explicitement (`GetFeedUseCase.kt:61`, vérifié) ⇒ aucun changement de code ni de comportement ; `SearchQuizzesUseCase.kt:88` relaie `sort` tel quel vers `QuizSearchCriteria` (type nullable propagé).
4. `QuizPersistenceAdapter.search` — routage :
   - `name == null && sort in {null, NAME, CREATED_AT}` ⇒ **chemin Criteria inchangé** (`sort ?: CREATED_AT`) ; **`direction` normalisée à `DESC` quand `sort` est absent, dans `search()` avant le routage — s'applique aux deux chemins (criteria et natif), test dédié T170** [lead 2026-12-02, analyze A5].
   - sinon ⇒ `searchNative(criteria, tsQuery?)`.
5. `searchNative` = généralisation de `searchByFullText` :
   - `tsQuery` calculé seulement si `name` ; mot vide ⇒ page vide (EXP-02A).
   - `sqlFilter(criteria, tsQuery?)` = ex-`nameSqlFilter` avec clause `name_search` optionnelle et colonnes préfixées `q.` ; **seule source** des filtres SQL (type, visibility, author, dates, taxonId, authz).
   - `orderBy(criteria)` : `when (sort)` → `null` (avec name) ⇒ `ts_rank(q.name_search, to_tsquery('simple', :tsQuery)) DESC, q.created_at DESC, q.id ASC` ; `POPULARITY` ⇒ `LEFT JOIN (${popularityMetric.scoreSql()}) m …` + `COALESCE(m.score, 0) <dir>` ; `PLANT_COUNT` ⇒ `LEFT JOIN (SELECT quiz_id, COUNT(DISTINCT taxon_id) AS score FROM quiz_species GROUP BY quiz_id) m …` ; `NAME`/`CREATED_AT` ⇒ `q.name`/`q.created_at <dir>` ; puis `q.created_at <dir>, q.id ASC`.
   - `COUNT(*)` sans jointure ; page d'ids ; rechargement `id IN (page) AND authorizationCriteria` ; ordre restauré en mémoire (motif EXP-02A).
6. Commentaire `// sort/direction are intentionally ignored for a name search` supprimé (devenu faux) ; KDoc de `search` décrivant le routage.
7. `EXPLAIN (ANALYZE, BUFFERS)` des deux tris sur la base dev enrichie (33 quiz, ~120 parties) consigné dans `tasks.md` + `docs/liquibase-notes.md` ; décision « pas d'index » ou changeSet d'index séparé si mesure le justifie (hors v1 par défaut).

### D. Métrique de popularité isolée (note utilisateur Q2)

`QuizPopularityMetric` (interface, `adapter.out.persistence.ranking`) + `CompletedGamesPopularity` (v1) ; bean dans `QuizPersistenceConfig` ; injecté dans l'adapter (constructeur — **adapter aussi `TestPersistenceConfig` du test**, analyze A4). Test unitaire de l'implémentation v1 (SQL attendu) + test d'intégration : 3 `COMPLETED` + 5 `ABANDONED` < 4 `COMPLETED`. Test de **substituabilité** : l'adapter construit avec une métrique factice **qui change réellement l'ordre** (p. ex. `SELECT id AS quiz_id, length(name) AS score FROM quiz` — un score constant laisserait le départage récence masquer la substitution) ordonne selon elle — prouve que changer la définition ne touche que le composant [lead 2026-12-02, analyze A4]. KDoc : extension favoris/composite documentée.

### E. OpenAPI + SDK 0.3.0

1. Préalable : `git status --porcelain sdk/` vide (aucune dérive avant régénération).
2. Régénération solidaire : **baseline d'abord sur `main` (setup propre) pour prouver un diff VIDE** [lead 2026-12-02, analyze A2] ; puis sur la branche : démarrer l'API locale **sur le port attendu par `generate.sh` (8080 par défaut)** (ou générer sur 8081 puis restaurer `servers[0].url`), `mvn -DskipTests install` avant relance (leçon V12), `sdk/scripts/generate.sh` (OpenAPI → `sdk/specs/api-docs.json` → sources) ; vérifier le diff : **uniquement** `QuizType`/`Type` + `EDITORIAL`, `SortSearchQuizzes` + 2 valeurs, `sort` par défaut `null`, descriptions `name`/`type`/`sort`. Tout autre écart = arrêt et analyse.
3. Version : **aucun bump manuel** — `sdk/build.gradle.kts` reste à `0.2.0` sur la branche ; le passage `0.2.0 → 0.3.0` est effectué par `sdk/scripts/release.sh minor` au moment de publier (T178, depuis `main`) [lead 2026-12-02, analyze A3] ; README SDK (changelog 0.3.0 : **montée coordonnée**, client 0.2.0 incompatible avec les quiz `EDITORIAL` ; corrige la section version qui donne encore `0.1.0`).
4. Option (contestable C-A4) : faire générer/post-traiter les enums de réponse avec une valeur de repli (`UNKNOWN`) ou activer `coerceInputValues` + défaut, pour que les futures valeurs d'enum ne cassent plus les anciens clients. **Recommandation : hors EXP-02B** (changement de génération transverse), ticket de dette.
5. Publication : **`sdk/scripts/release.sh minor`** (lit `0.2.0` dans `build.gradle.kts`, produit `0.3.0`, commit, tag `sdk-v0.3.0`, push `HEAD` + tag, release GitHub ⇒ le workflow `.github/workflows/sdk-publish.yml` publie l'artifact sur packages GitHub) — **exécuté depuis `main`, après le merge API et avant la validation mobile**, au go utilisateur : accord explicite (publication sortante) + question « l'application 0.2.0 est-elle publiée en magasin ? » tranchée avant (C-A1/A6, reste ouvert) ; ne jamais lancer `release.sh` depuis une branche de travail [lead 2026-12-02, analyze A3]. La validation mobile consomme le tag via l'`includeBuild` existant (M1-b, plan mobile).

### F. Seeder dev enrichi (tâche utilisateur)

1. `DemoQuizzesSeeder` : `count = 30` ; `createdAt = base.minusHours(i)` (distincts, base = `now` tronqué à l'heure) ; `speciesPerQuiz` variable 4..10 (déterministe : **`4 + (i * 5) % 7`** — pgcd(5,7)=1 ⇒ vraie plage 4..10 ; l'ex-`4 + (i * 7) % 7` vaut toujours 4 [lead 2026-12-02, analyze A6] ; ou tirage faker seedé) ; visibilité GLOBAL. `down` supprime les 30 ids. Changement de volume ⇒ `./seed replay quiz:demo-quizzes` documenté (quickstart mobile + README seed) ; **les ids 1..10 restent stables** (seuls 11..30 sont nouveaux) [lead 2026-12-02, analyze A6].
2. `DemoQuizGamesSeeder` (DEV, `order = 35`, après `demo-quizzes`) : 5 joueurs synthétiques (`UUID.nameUUIDFromBytes("demo-player:$n")`) ; distribution décroissante de parties sur 15 quiz démo (ex. quiz k reçoit `max(0, 16 − k)` parties `COMPLETED` + `k % 3` `ABANDONED`), sur quelques éditoriaux si présents ; enregistrement **via `UserQuizGameApi.recordUserQuizGame`** (même cas d'usage que `POST /api/v1/quiz-games` : validation, progression) ; **idempotence** [lead 2026-12-02, analyze **A8** — amende la décision A7 précédente] : `down` supprime les rows `quiz_game` **ET** la `quiz_progression` des joueurs synthétiques (`DELETE … WHERE user_id IN (joueurs démo)` sur les deux tables — lignes de joueurs synthétiques uniquement, aucun dégât collatéral), et `up()` **commence par ce même nettoyage** (préambule idempotent : les écritures du cas d'usage passent par `withContextIO`, hors transaction du runner — un `up` interrompu laisse des games sans ligne d'historique et le rejeu dupliquerait ; `replay` = régénération, pas accumulation). ⚠️ Le test compte les lignes **dans sa propre base** : `ModuleApiRegistry` est un registre statique global, `LocalUserQuizGameApi` résout l'API du dernier contexte enregistré, possiblement sur une autre base (analyze A12). **Préalable d'implémentation (décision lead 2026-12-02 — A12)** : vérifier que `UserQuizGameApi` est exposée par le `ModuleApiRegistry` dans le contexte Spring utilisé par les tests de seeder, **avant** d'écrire le seeder — sous-tâche dédiée avec test (tasks T172).
3. `DemoQuizLikesSeeder` (DEV, **sous-tâche optionnelle** — décision lead 2026-12-02, A7 : coupable sans impact sur SC-007 ni sur la validation, si le budget serre), `order = 36`) via `UserQuizLikeApi` — sans effet v1.
4. Tests : `DemoQuizzesSeederTest` (30 quiz, dates distinctes, plage 4..10), `DemoQuizGamesSeederTest` (comptes `COMPLETED`/`ABANDONED` par quiz, `up`/`down` idempotents).
5. `./seed` : commentaire `mvn -N liquibase:update`.

## Versionnement et déploiement (décision lead requise — C-A1)

- **Rupture de lecture** : un client SDK 0.2.0 ne désérialise pas `type = "EDITORIAL"` (`PlantaludumClient.json` sans `coerceInputValues`, `type` `@Required`) ⇒ le **feed** d'une application 0.2.0 échoue dès que la migration est appliquée. Seul consommateur connu : l'application mobile (aucune version publiée en magasin connue — **à confirmer au go user** ; décision lead 2026-12-02, A6 : cette question reste pendante côté user, C-A1 n'est **pas** marqué validé tant qu'elle n'est pas tranchée).
- **Changement de défaut** : `sort` sans défaut. Un client 0.2.0 envoie `sort=CREATED_AT` : sans `name`, comportement identique ; avec `name`, ses recherches passeraient en ordre récence au lieu de pertinence — sans objet si la montée est coordonnée.
- **Fenêtre transitoire assumée** (décision lead 2026-12-02 — **A11**) : entre le déploiement de la nouvelle API et `liquibase:update`, la base ne porte pas encore `EDITORIAL` ⇒ `type=EDITORIAL` renvoie une **page vide** (filtre sur une valeur absente, aucune erreur) ; comportement silencieux et transitoire, à documenter dans `docs/liquibase-notes.md` (tâche **T175** du `tasks.md`).
- **Proposition** : SDK **0.3.0** = montée mineure 0.x **assumée cassante**, livrée en bloc : (1) merge API, (2) publication `sdk-v0.3.0` **via `sdk/scripts/release.sh minor` — sans bump manuel préalable, exécuté depuis `main` au go utilisateur** (accord explicite + question « app publiée en magasin ? » tranchée avant ; le script pousse `HEAD` + tag : jamais depuis une branche de travail) [lead 2026-12-02, analyze A3], (3) bump mobile + validation, (4) déploiement API puis `liquibase:update` (ordre imposé par la compatibilité version déployée), (5) l'application 0.3.0 suit.
- Alternative compatible (non recommandée) : ne pas exposer `EDITORIAL` dans `QuizDtoOut.type` (le mapper renverrait `USER_REGISTERED`) — contredit la note utilisateur (type honnête) et rend `type` du paramètre et de la réponse incohérents.

## Rollback et risques

| Risque | Mitigation |
|---|---|
| Ancienne API sur base migrée (crash `valueOf`) | ordre : déployer l'API puis migrer ; rollback : `rollbackCount 1` puis ancienne API |
| Client 0.2.0 cassé | montée coordonnée 0.3.0 (ci-dessus) ; dette « enums tolérants » ouverte |
| Dérive SQL Criteria ↔ natif | `sqlFilter` unique pour le natif ; tests croisés authz × type × deux chemins |
| Agrégats lents | `EXPLAIN` documenté ; index séparé si mesure |
| Glissement de pagination sous compteurs mouvants | assumé v1 (D1), documenté dans la description `sort` et la spec |
| Seeder enrichi déjà appliqué en dev | `./seed replay` documenté |
| Gate trompeuse (cache `kotlin-ic`) | `mvn clean test` si gate suspecte (leçon EXP-02A) |

## Complexity Tracking

| Ajout | Pourquoi | Alternative plus simple rejetée |
|---|---|---|
| Sous-type scellé `EditorialQuiz` | `QuizType` miroir du domaine ; invariant GLOBAL par construction | traiter `EDITORIAL` comme `UserRegisteredQuiz` + champ — casse le miroir et l'invariant |
| `QuizPopularityMetric` | note utilisateur : changer le calcul facilement | SQL en dur dans l'adapter |
| `sort` nullable | seul moyen de distinguer « pertinence » d'un tri explicite (le SDK 0.2.0 envoie toujours `CREATED_AT`) | valeur `RELEVANCE` + défaut — garde l'ambiguïté avec les clients 0.2.0 et ajoute une valeur sans effet hors `name` |
| Branche native unifiée | tris d'agrégat inexprimables en Criteria ; FTS + tri explicite | deux branches natives parallèles (dérive) |

## Gates

1. Par lot : `mvn -pl quiz -am test` (puis `mvn -pl feed -am test` pour l'effet `sort` nullable et `EDITORIAL` dans le feed).
2. Avant commit final de la tranche : **`mvn clean test`** complet depuis `api/` (leçon EXP-02A : `kotlin-ic` peut masquer une erreur — `clean` obligatoire si une gate paraît suspecte, et systématique en fin de tranche).
3. Relance locale : `mvn -DskipTests install`, relance du serveur, `curl` health, puis `mvn -N liquibase:update`, `./seed up --type prod` puis DEV `./seed up --type dev` (base déjà seedée : `./seed replay quiz:demo-quizzes` puis `./seed up --type dev`), curls de validation (`type=EDITORIAL`, `sort=POPULARITY`, `name=…&sort=PLANT_COUNT`).
4. Régénération SDK : diff restreint (§E.2) ; `./gradlew build` dans `sdk/`.

## Stratégie de branches et commits

Branche `feat/exp-02b-filtrer-trier-quiz` (api). Commits conventionnels séparés : `feat(quiz): add EDITORIAL quiz type with backfill` ; `feat(quiz): sort quizzes by popularity and plant count` ; `feat(quiz): honour an explicit sort in full-text search` ; `feat(seed): enlarge the dev dataset` ; `chore(sdk): regenerate 0.3.0` ; `docs(quiz): …`. Aucun commit sans gate verte. Aucun commit en phase plan.

## Ordre d'exécution

1. **A + B** (type, migration, seeders éditoriaux, anti-dérive) → gate quiz.
2. **D** (métrique) puis **C** (QuizSortField, `sort` nullable, routage, branche native) → gates quiz + feed.
3. **F** (seeder enrichi) → gate server (tests seeders) ; relance locale + `EXPLAIN`.
4. `mvn clean test` complet.
5. **E** (OpenAPI + SDK 0.3.0) → build SDK ; publication après accord.
6. Flow-back documentaire (§ci-dessous).

## Flow-back documentaire (à exécuter en fin de tranche)

- `specs/EXP-02A-rechercher-quiz/` (spec/plan) : la branche FTS **honore désormais un tri explicite** (Q6=C EXP-02B) ; libellés « EXP-03 » → « EXP-02B (041) » ; « recherche d'espèce (EXP-02B) » → « recherche d'espèce (non planifiée) ».
- `QuizController.kt:101` + OpenAPI + SDK : description `name` FTS (corrigée par la régénération).
- `docs/liquibase-notes.md` : `quiz-6`, ordre de déploiement, rollback, **fenêtre transitoire « nouvelle API en ligne, migration non passée ⇒ `type=EDITORIAL` vide » (A11)**, `EXPLAIN` des tris d'agrégat (T171).
- `./seed` : commentaire `mvn -N liquibase:update`.
- `docs/seeders.md` : seeders `demo-quiz-games` / `demo-quiz-likes`, nouveau volume `demo-quizzes`, `./seed replay`.
- `specs/EXP-02B-filtrer-trier-quiz/` : résultats (`EXPLAIN`, diff SDK), assertions modifiées volontairement (seeders éditoriaux).

## Choix contestables (validation lead)

- **C-A1 — Versionnement 0.3.0 cassant et coordonné** (rupture de lecture `EDITORIAL` + `sort` sans défaut) vs alternatives compatibles.
- **C-A2 — Emplacement de la métrique** : `adapter.out.persistence.ranking` (SQL, bean `config`) vs port `application.port.out` (le tri devant rester en SQL paginé, un port applicatif n'apporterait qu'une indirection).
- **C-A3 — Nom `EDITORIAL`** (vocabulaire du seeder et du code) vs `OFFICIAL` (vocabulaire produit/Notion). Reco : `EDITORIAL`.
- **C-A4 — Enums tolérants dans le SDK** : hors EXP-02B (dette) vs inclus.
- **C-A5 — `EditorialQuiz` conserve l'auteur synthétique** (exposé dans `author`) vs auteur nul (changerait la colonne, le DTO et l'authz).
- **C-A6 — Backfill restreint à `visibility = 'GLOBAL'`** (prudence) vs tout quiz de l'auteur éditorial.
- **C-A7 — Seeder enrichi : modifier `demo-quizzes`** (replay nécessaire) vs nouveau seeder `demo-quizzes-large` (aucun replay, deux seeders démo).
- **C-A8 — Parties seedées via le cas d'usage** (`UserQuizGameApi`, progression cohérente) vs insertion JDBC directe (plus rapide, progression incohérente).
