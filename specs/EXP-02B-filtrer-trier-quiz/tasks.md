# Tasks: EXP-02B — Tranche API « Quiz officiels (`QuizType.EDITORIAL`) + tris popularité / nombre de plantes »

**Input**: Design documents from `specs/EXP-02B-filtrer-trier-quiz/`

**Prerequisites**: `spec.md`, `data-model.md`, `plan.md`, `checklists/requirements.md`

**Feature**: tranche `api` de EXP-02B (Notion **041**). Ordre imposé : **type `EDITORIAL` (domaine → migration → seeders → anti-dérive) → tris d'agrégat + branche native → seeder enrichi → gates → OpenAPI + SDK 0.3.0**. Le mobile (T180–T196, `mobile/specs/003-filtrer-trier-quiz/tasks.md`) démarre après la tranche locale + SDK local ; la validation finale exige le SDK **publié** (« publié » = tag `sdk-v0.3.0` consommé par le mobile via l'`includeBuild` existant — décision lead M1-b, 2026-12-02, miroir mobile).

**Tests**: inclus (constitution : unitaires, intégration, ArchUnit ; gates ciblées puis `mvn clean test` complet — leçon EXP-02A : cache `kotlin-ic`).

**Repo tag**: chaque tâche porte `[api]` ; les tâches mobiles (T180–T196) vivent dans `mobile/specs/003-filtrer-trier-quiz/tasks.md`.

**Numérotation** : bloc partagé EXP-02B — dernier utilisé **T151** (EXP-02A, deux dépôts ; T152–T159 vérifiés libres) ; cette tranche occupe **T160–T178**, le mobile **T180–T196**.

## Format: `[ID] [P?] [Story?] [api] Description`

- **[P]**: parallélisable (fichiers différents, pas de dépendance bloquante)
- **[Story]**: US-api1 (type EDITORIAL), US-api2/US-api3 (tris + FTS), US-api4 (contrat/SDK), US-T (seeder enrichi, story technique interne)
- **Chemins** : relatifs à `api/`

---

## Phase 1: A + B — Type `EDITORIAL` (US-api1, Priority P1) 🎯

**Goal** : les quiz officiels sont un type de quiz, backfillé par changeSet de données, créés `EDITORIAL` par le seeder, et l'anti-dérive verrouille le littéral UUID (l'enum/contrat est verrouillé en T177, au moment où le snapshot change — [lead 2026-12-02, analyze A1]).

**Préalable de tranche** : créer la branche `feat/exp-02b-filtrer-trier-quiz` depuis `main` (arbre propre), committer `specs/EXP-02B-filtrer-trier-quiz/`, établir la baseline `mvn -q -pl quiz -am test`. **Lecture préalable obligatoire de `analysis.md`** avant toute tâche — écarts A1–A9 + items jaunes §9 (`sortProperty` exhaustif, syntaxe réelle `./seed up --type prod`, registre `ModuleApiRegistry` statique multi-contextes, `servers[0].url`, `QuizSearchCriteria` à constructeur positionnel) [lead 2026-12-02, analyze].

- [x] T160 [US-api1] [api] Contrat + domaine : `quiz-api/.../QuizDtos.kt` — `QuizType` gagne **`EDITORIAL`**, `@Schema` décrivant les 3 valeurs (D15) ; `quiz/.../domain/Quiz.kt` — sous-type scellé **`EditorialQuiz`** (`of(...)` force `QuizVisibility.GLOBAL`, porte l'auteur éditorial, KDoc « Official Plantaludum quiz offered to everyone: always GLOBAL ») ; `application/mappers/QuizMappers.kt` — `when` à 3 branches (`type`/`author`/`assignedTo` null) ; `CreateQuizDtoIn` inchangé (création API = `USER_REGISTERED` seulement). Grep de contrôle avant commit : `rg "QuizType\.|is UserRegisteredQuiz|SystemGeneratedQuiz" api/` — tout `when`/`if (type == …)` non exhaustif est revu. Gate : `mvn -pl quiz -am test`.
- [x] T161 [US-api1] [api] Réhydratation + invariant : `quiz/.../adapter/out/persistence/QuizPersistenceAdapter.kt` — branche `EDITORIAL` dans `toRegisteredQuiz` ; une ligne `EDITORIAL` non `GLOBAL` ⇒ `ValidationError("EDITORIAL quiz $id must be GLOBAL")` — **divergence VOULUE d'avec le prétendu « miroir » `SystemGeneratedQuiz ⇒ PRIVATE`** (celui-ci est une coercition silencieuse qui ignore la colonne ; ici l'erreur est explicite) [lead 2026-12-02, analyze A7]. **Où/comment l'invariant est levé** : contrôle dans l'adaptateur **AVANT** l'appel à `EditorialQuiz.of` (qui n'a pas de paramètre de visibilité), dans le bloc `either<ValidationErrors, Quiz>` (erreur = `nonEmptyListOf(ValidationError(...))`, motif `Quiz.kt:45-47`) ; **pas de `requireNotNull`** (lèverait `IllegalArgumentException` hors Raise ⇒ 500). Test **sans SQL brut** : `adapter.handle(QuizCreatedEvent(dto EDITORIAL + visibility PRIVATE))` persiste le DTO tel quel puis `findById` ⇒ `Left(WorkflowValidationError)` [lead 2026-12-02, analyze A7]. Gate : `mvn -pl quiz -am test`.
- [x] T162 [US-api1] [api] ChangeSet **`quiz-6-editorial-quiz-type`** dans `quiz/src/main/resources/db/changelog/quiz/db.changelog-quiz.yaml` (data-model §1, SQL exact) : `UPDATE quiz SET type = 'EDITORIAL' WHERE type = 'USER_REGISTERED' AND author = '438bc830-df5e-3c75-baad-be64b1f08d1e' AND visibility = 'GLOBAL'` ; rollback `UPDATE quiz SET type = 'USER_REGISTERED' WHERE type = 'EDITORIAL'` ; idempotent, aucun DDL, **jamais au boot** (`mvn -N liquibase:update`). Entrée `docs/liquibase-notes.md` : ordre de déploiement + rollback + **fenêtre transitoire (A11)**.
- [x] T163 [US-api1] [api] Seeders : `EditorialQuizzesSeeder` écrit `type = QuizType.EDITORIAL.name` + KDoc mise à jour ; `DemoQuizzesSeeder` et `CreateQuizUseCase` restent `USER_REGISTERED` (inchangés). Constante partagée `internal val EDITORIAL_AUTHOR_ID` dans `adapter/out/persistence/EditorialAuthor.kt` (**hors** du paquet `seeders` — règle ArchUnit `seederClassesFollowConvention`), utilisée par le seeder et les tests.
- [x] T164 [US-api1] [api] Anti-dérive — **périmètre réduit au seul anti-dérive du littéral UUID** [lead 2026-12-02, analyze A1] : `EditorialAuthorDriftTest` (module `quiz`, unitaire) — lit `db.changelog-quiz.yaml` au classpath, extrait le littéral de `quiz-6`, l'égalise à `UUID.nameUUIDFromBytes("plantaludum:editorial-author".toByteArray())` **et** à `EDITORIAL_AUTHOR_ID`. **`QuizContractDriftTest` (enums ↔ `sdk/specs/api-docs.json`) DÉPLACÉ en T177** : sa référence (`api-docs.json`) ne change qu'à la régénération — créé ici, il serait rouge par construction dès T160 (3 valeurs `type`) ou T167 (4 tris), contradiction avec « `sdk/` byte-identique jusqu'à T177 ». Mise à jour **voulue et consignée** : `EditorialQuizzesSeederTest` attend désormais `EDITORIAL` (seule assertion autorisée à changer avec le volume démo, FR-012). Gate : `mvn -pl quiz -am test`.
- [x] T165 [US-api1] [api] Test de migration — **classe dédiée avec son PROPRE conteneur Testcontainers** [lead 2026-12-02, analyze A9] (le conteneur partagé de `QuizPersistenceAdapterArrowContractTest` vide `quiz` en `@BeforeEach` et a déjà tout appliqué) : `Liquibase.update` sur le changelog **module-local** `db/changelog/quiz/db.changelog-quiz.yaml` → `rollbackCount(1)` (**uniquement sur ce changelog — JAMAIS sur le master**, où `user`/`seeder` passent après `quiz` ; `quiz-6` est le dernier changeSet du changelog module-local, les `include` sont en tête) → insérer un quiz éditorial + un communautaire + un `USER_REGISTERED` FRIEND du même auteur synthétique (`visibility = 'GLOBAL'` pour les trois) → `update` → **seul l'éditorial GLOBAL bascule** → `rollbackCount(1)` → retour exact à l'état initial. **« Re-run = 0 » vérifié en JDBC** (Liquibase ne rejoue pas un changeSet appliqué) : ré-exécuter l'`UPDATE` du changeSet et asserter `updateCount = 0` [lead 2026-12-02, analyze A9]. Gate : `mvn -pl quiz -am test` ; commit `feat(quiz): add EDITORIAL quiz type with backfill`.

**Checkpoint** : `type=EDITORIAL` filtrable ; les 3 éditoriaux basculent (et eux seuls) ; invariant GLOBAL par construction ; littéral UUID verrouillé anti-dérive (enum/contrat : T177 — analyze A1) ; `mvn -pl quiz -am test` vert.

---

## Phase 2: D + C — Métrique, tris d'agrégat, branche native unifiée (US-api2/US-api3, Priority P1) 🎯

**Goal** : `sort` nullable, `POPULARITY`/`PLANT_COUNT` en SQL natif partagé avec la FTS, pertinence conservée sans `sort`.

- [x] T166 [US-api2] [api] Métrique de popularité (**d'abord** — note utilisateur Q2) : `adapter/out/persistence/ranking/QuizPopularityMetric.kt` (interface + `CompletedGamesPopularity` v1 : `SELECT quiz_id, COUNT(*) AS score FROM quiz_game WHERE status = 'COMPLETED' GROUP BY quiz_id`) ; bean dans `adapter/out/config/QuizPersistenceConfig.kt` ; injection dans `QuizPersistenceAdapter` (constructeur **à 4 paramètres ⇒ adapter aussi la construction dans `TestPersistenceConfig` du test** [lead 2026-12-02, analyze A4]) ; paquet `ranking` vérifié contre ArchUnit. Tests : unitaire (SQL attendu), intégration (3 `COMPLETED` + 5 `ABANDONED` < 4 `COMPLETED` — lignes `quiz_game` insérées/nettoyées en JDBC), **test de substituabilité** — la métrique factice **change RÉELLEMENT l'ordre** (p. ex. `SELECT id AS quiz_id, length(name) AS score FROM quiz` : un score constant laisserait le départage récence masquer la substitution) sans toucher l'adapter (**A1, FR-012**) [lead 2026-12-02, analyze A4] ; KDoc extension favoris/composite + contrat `scoreSql()` (un `SELECT` sans `;` final, deux colonnes). Gate : `mvn -pl quiz -am test`.
- [x] T167 [US-api2] [api] `QuizSortField` + `POPULARITY`/`PLANT_COUNT` (`quiz-api/.../QuizApi.kt`) ; `SearchQuizzesQuery.sort: QuizSortField? = null` et `QuizSearchCriteria.sort: QuizSortField?` ; `SearchQuizzesUseCase.kt:88` relaie tel quel ; vérifier `GetFeedUseCase.kt:61` (passe déjà `CREATED_AT` explicite — aucun changement, test existant reste vert). **Dans le même commit** [lead 2026-12-02, analyze A4] : (1) le `when` de `sortProperty` (`QuizPersistenceAdapter.kt:215-218`) rendu **exhaustif** — branches `POPULARITY`/`PLANT_COUNT` en `error("… handled by the native branch")` (routage réel en T169) ; (2) le défaut de la fixture `criteria()` (`ArrowContractTest.kt:178-186`) passe à **`sort = null`** — avec le défaut `CREATED_AT` actuel, les tests de pertinence (`:319`, `:362`) basculeraient sur le tri explicite et passeraient pour une mauvaise raison. Ajustements de fixture neutres d'assertion, autorisés.
- [x] T168 [US-api2+3] [api] `QuizController` : `@RequestParam(required = false) sort: QuizSortField?` (supprimer `defaultValue`) ; descriptions `name` (FTS par mots), `type` (3 sens), `sort` (« Absent: relevance when `name` is given, otherwise CREATED_AT. POPULARITY = completed games; PLANT_COUNT = distinct species. Ties: created_at in the same direction, then id ascending. ») ; **`direction` NORMALISÉE à `DESC` quand `sort` est absent** [lead 2026-12-02, analyze A5 — sémantique tranchée, remplace « ignorée » : cohérent avec spec FR-006/curl T176, invisible pour le SDK 0.2.0 qui envoie toujours `sort`] — le documenter dans la description `direction` ; supprimer le commentaire `// sort/direction are intentionally ignored for a name search` (devenu faux). Gate : `mvn -pl quiz -am test`.
- [x] T169 [US-api2+3] [api] `QuizPersistenceAdapter` — routage + **branche native unifiée** `searchNative(criteria, tsQuery?)` : `name == null && sort in {null, NAME, CREATED_AT}` ⇒ chemin Criteria inchangé (`sort ?: CREATED_AT`) ; sinon natif. **`direction` normalisée dans `search()` avant le routage : `if (sort == null) DESC else criteria.direction` — s'applique aux DEUX chemins, criteria et natif** [lead 2026-12-02, analyze A5]. `sqlFilter(criteria, tsQuery?)` = ex-`nameSqlFilter` avec clause `name_search` **optionnelle** et colonnes préfixées `q.` — **seule source** des filtres SQL (type, visibility, author, dates, taxonId, authz) ; `orderBy(criteria)` : `POPULARITY` ⇒ `LEFT JOIN (${popularityMetric.scoreSql()}) m` + `COALESCE(m.score, 0) <dir>` ; `PLANT_COUNT` ⇒ `LEFT JOIN (SELECT quiz_id, COUNT(DISTINCT taxon_id) AS score FROM quiz_species GROUP BY quiz_id) m` ; `NAME`/`CREATED_AT` ⇒ `q.name`/`q.created_at <dir>` ; puis `q.created_at <dir>, q.id ASC`. `COUNT(*)` **sans** jointure ; page d'ids `LIMIT/OFFSET` ; rechargement `id IN (page) AND authorizationCriteria` (défense en profondeur) ; ordre restauré en mémoire (motif EXP-02A). KDoc du routage. Gate : `mvn -pl quiz -am test` puis `mvn -pl feed -am test`.
- [x] T170 [US-api2] [api] Tests adapter + contrôleur : `POPULARITY` (COMPLETED seul, **zéro partie ⇒ liste complète au départage récence**, égalités, `direction=ASC` ⇒ `created_at ASC, id ASC`) ; `PLANT_COUNT` (DISTINCT, **quiz entier sous `taxonId`**, égalités, ASC) ; FTS + tri explicite (`name` × 4 tris : **même ensemble et `totalElements`** que la pertinence, ordre demandé) ; FTS sans tri (EXP-02A inchangé) ; **pagination exhaustive sans doublon** (parcours complet à données figées) ; **tests croisés authz × type × deux chemins** (anonyme = GLOBAL seul ; connecté = + propres + FRIEND d'ami), **y compris `POPULARITY`/`PLANT_COUNT` × `GLOBAL`/auteur/ami** (**A2, FR-012**) ; **`direction` sans `sort` ⇒ normalisée `DESC`, testée sur les DEUX chemins (criteria et natif)** [lead 2026-12-02, analyze A5] ; `QuizContractDriftTest` : **retiré de cette tâche** (déplacé en T177 — analyze A1). Gate : `mvn -pl quiz -am test` ; commit `feat(quiz): sort quizzes by popularity and plant count` (+ `feat(quiz): honour an explicit sort in full-text search` si séparé).
- [x] T171 [P] [US-api2] [api] **`EXPLAIN (ANALYZE, BUFFERS)`** des deux tris d'agrégat sur la base dev **enrichie** (après T172/T173 : 33 quiz, ~120 parties) : consigner les plans dans ce fichier (§Implémentation) + `docs/liquibase-notes.md` (T175) ; décision « pas d'index » ou changeSet d'index séparé si la mesure le justifie (hors v1 par défaut, FR-013).

**Checkpoint** : sans `sort` ni `type=EDITORIAL`, recherche (deux chemins) et feed byte-identiques ; `sort=POPULARITY|PLANT_COUNT|NAME|CREATED_AT` honoré sur les deux chemins ; `totalElements` exact ; authz croisée verte ; pertinence EXP-02A intacte.

---

## Phase 3: F — Seeder dev enrichi (US-T, story technique interne)

**Goal** : un jeu de données qui démontre pagination, popularité et nombre de plantes (SC-007).

- [x] T172 [US-T] [api] **Préalable A12 (avant toute écriture du seeder)** : vérifier que `UserQuizGameApi` est exposée par le `ModuleApiRegistry` dans le contexte Spring des tests de seeder — **sous-tâche avec test** (résolution de l'API + enregistrement effectif d'une partie dans le contexte de test) ; si l'API n'y est pas enregistrée, documenter le câblage manuel retenu ; **caveat résolubilité** : le registre est statique et global — `LocalUserQuizGameApi` résout l'API du **dernier contexte enregistré**, possiblement sur une autre base ⇒ **le test compte les lignes dans SA PROPRE base** (jamais « juste pas d'erreur ») [lead 2026-12-02, analyze A12]. Puis `DemoQuizGamesSeeder` (DEV, `order = 35`, après `demo-quizzes`) : 5 joueurs synthétiques `UUID.nameUUIDFromBytes("demo-player:$n")` ; distribution non uniforme (~120 parties : quiz k ⇒ `max(0, 16 − k)` `COMPLETED` + `k % 3` `ABANDONED` sur 15 quiz, quelques éditoriaux si présents) ; enregistrement **via `UserQuizGameApi.recordUserQuizGame`** (validation + progression cohérentes) ; **idempotence** [lead 2026-12-02, analyze A8] : `down()` supprime les rows `quiz_game` **ET** la `quiz_progression` des joueurs synthétiques (`DELETE … WHERE user_id IN (joueurs démo)` sur les deux tables — lignes de joueurs synthétiques, aucun dégât collatéral), et `up()` **commence par ce même nettoyage** (préambule idempotent : les écritures du cas d'usage passent par `withContextIO`, hors transaction du runner — un `up` interrompu laisse des games sans ligne d'historique et le rejeu dupliquerait ; `replay` = régénération, pas accumulation).
- [x] T173 [US-T] [api] `DemoQuizzesSeeder` enrichi : `count = 30`, `createdAt = base.minusHours(i)` (distincts, base = `now` tronqué à l'heure), `speciesPerQuiz` 4..10 déterministe — **formule corrigée `4 + (i * 5) % 7`** (pgcd(5,7)=1 ⇒ vraie variété 4..10 ; l'ex-`4 + (i * 7) % 7` vaut toujours 4, la plage de SC-007 n'était jamais atteinte) [lead 2026-12-02, analyze A6], visibilité GLOBAL ; `down` supprime les 30 ids. `DemoQuizLikesSeeder` (DEV, `order = 36`) via `UserQuizLikeApi` — **sous-tâche optionnelle (A7)** : à couper sans impact sur SC-007 ni sur la validation. Documenter `./seed replay quiz:demo-quizzes` — **les ids 1..10 restent stables** (ids déterministes `quiz:demo-quizzes:$it` : seuls 11..30 sont nouveaux, noms/espèces/dates re-tirés) [lead 2026-12-02, analyze A6] (quickstart + README seed).
- [x] T174 [US-T] [api] Tests seeders : `DemoQuizzesSeederTest` (30 quiz, dates distinctes, plage 4..10), `DemoQuizGamesSeederTest` (comptes `COMPLETED`/`ABANDONED` par quiz, `up`/`down` **idempotents**), likes testés si livrés. Commentaire de `./seed` : citer **`mvn -N liquibase:update`** (FR-015, A4 — corrige la dérive `mvn -pl server liquibase:update`). Gate : `mvn -pl server -am test` ; commit `feat(seed): enlarge the dev dataset`.
- [x] T175 [US-T] [api] Docs : `docs/seeders.md` (nouveaux seeders `demo-quiz-games`/`demo-quiz-likes`, volume 30, `./seed replay`) ; `docs/liquibase-notes.md` : `quiz-6`, ordre de déploiement/rollback, **fenêtre transitoire « nouvelle API en ligne, migration non passée ⇒ `type=EDITORIAL` vide » (A11)**, `EXPLAIN` (T171).

**Checkpoint** : `./seed up --type dev` (base déjà seedée : `./seed replay quiz:demo-quizzes` puis `./seed up --type dev` — `replay` exige un id de seeder, cf. `SeedCommands.kt`) ⇒ 33 quiz, ~120 parties non uniformes ; `up`/`down` idempotents (games **et** progression — analyze A8) ; pagination > 20 et tris démontrables (SC-007, US-T #3).

---

## Phase 4: Gates transverses + OpenAPI/SDK 0.3.0 (US-api4, Priority P2)

- [x] T176 [api] Gates transverses : **`mvn clean test`** complet depuis `api/` (leçon EXP-02A : `clean` exigé, cache `kotlin-ic` trompeur) ; relance locale : `mvn -DskipTests install` puis `SERVER_PORT=8081 mvn -pl server spring-boot:run` + `curl /actuator/health` (200), `mvn -N liquibase:update`, **`./seed up --type prod`** (syntaxe réelle `--type prod`, défaut `dev` — pas « `./seed up PROD` ») puis DEV : `./seed up --type dev`, base déjà seedée ⇒ `./seed replay quiz:demo-quizzes` puis `./seed up --type dev` [lead 2026-12-02, analyze A2 + jaune] ; NB : la génération OpenAPI (T177) exige l'API sur le **port attendu par `generate.sh` (8080 par défaut)** — pas sur l'instance 8081 de ces gates. Curls de validation : `type=EDITORIAL` ⇒ 3 quiz ; `type=USER_REGISTERED` ⇒ aucun éditorial ; `sort=POPULARITY` ; `sort=PLANT_COUNT` ; `name=pres fleur&sort=PLANT_COUNT` ; `direction=ASC` sans `sort` ⇒ `created_at DESC, id ASC` (A5 : direction normalisée `DESC`) ; `/feed` inchangé (items `EDITORIAL` possibles).
- [x] T177 [US-api4] [api] Régénération solidaire OpenAPI + SDK — **baseline D'ABORD** [lead 2026-12-02, analyze A2] : sur `main` (setup propre), générer une fois (`mvn -DskipTests install`, API sur le **port attendu par `generate.sh` — 8080 par défaut**, `sdk/scripts/generate.sh`) pour prouver un **diff VIDE** (valide l'outillage : Node/`npx`, réseau, port, jar) ; puis **sur la branche** : préalable `git status --porcelain sdk/` **vide** ; API locale démarrée **sur 8080, ou générée sur 8081 puis `servers[0].url` restauré** (sinon diff hors périmètre garanti) ; `sdk/scripts/generate.sh` ; **diff restreint** — uniquement `QuizType`/`Type` + `EDITORIAL`, `SortSearchQuizzes` + `POPULARITY`/`PLANT_COUNT`, `sort` sans défaut, descriptions `name`/`type`/`sort` ; **tout autre écart = arrêt et analyse** ; README (changelog 0.3.0 : **montée coordonnée**, client 0.2.0 incompatible `EDITORIAL` ; corrige la section version qui donne encore `0.1.0`) ; **PAS de bump manuel de `sdk/build.gradle.kts`** — le `0.2.0 → 0.3.0` est fait par `release.sh minor` en T178 [lead 2026-12-02, analyze A3] ; `./gradlew build` dans `sdk/` ; **`QuizContractDriftTest` créé ICI** (`QuizType.entries` + `QuizSortField.entries` ↔ enums du nouveau `api-docs.json` : paramètres `type`/`sort` + `QuizDtoOut.type`) — vert par construction, **même commit que sa référence** [lead 2026-12-02, analyze A1]. Commit `chore(sdk): regenerate 0.3.0`.
- [ ] T178 [api] Publication **`sdk-v0.3.0` via `sdk/scripts/release.sh minor`** (0.2.0 → 0.3.0 : bump `build.gradle.kts` + commit + tag `sdk-v0.3.0` + push `HEAD` + tag + release GitHub, qui déclenche le workflow `.github/workflows/sdk-publish.yml` vers packages GitHub) — **exécuté DEPUIS `main` APRÈS le merge API** [lead 2026-12-02, analyze A3 : `release.sh` pousse `HEAD` + tag, ne jamais l'exécuter depuis une branche de travail], **au go utilisateur** : **accord explicite requis** (publication sortante) **+ question « l'application 0.2.0 est-elle publiée en magasin ? » tranchée au préalable** (**préalable C-A1/A6 — reste ouvert**) ; consigner la réponse (miroir mobile T196). Vérifier la disponibilité de l'artifact sur packages GitHub **et** du tag `sdk-v0.3.0` (consommé par la validation mobile via `includeBuild` — décision lead M1-b).

**Checkpoint** : `mvn clean test` vert ; diff SDK restreint vérifié (baseline `main` à diff vide d'abord — analyze A2) ; 0.3.0 publiée **via `release.sh minor` depuis `main`** (accord utilisateur + question magasin tranchée) ; mobile peut valider sur le tag `sdk-v0.3.0` via `includeBuild` (M1-b, T193–T194).

---

## Flow-back de tranche (miroir croisé : T195–T196 dans `mobile/specs/003-filtrer-trier-quiz/tasks.md`)

- `specs/EXP-02A-rechercher-quiz/` (spec/plan) : la branche FTS **honore désormais un tri explicite** (Q6=C) ; libellés « EXP-03 » → « EXP-02B (041) » ; « recherche d'espèce (EXP-02B) » → « recherche d'espèce (non planifiée) ».
- `QuizController`/OpenAPI/SDK : description `name` FTS (corrigée par la régénération T177).
- Résultats de tranche consignés dans `specs/EXP-02B-filtrer-trier-quiz/` : `EXPLAIN` (T171), diff SDK (T177), assertions modifiées volontairement (`EditorialQuizzesSeederTest`, `DemoQuizzesSeederTest`).

## Implémentation (branche `feat/exp-02b-filtrer-trier-quiz`, 2026-12-02)

Section créée en phase implement (absente des phases précédentes, cf. analyze §7 T171).

### Commits

| Sha | Message | Contenu |
|---|---|---|
| `c5e4abb` | `docs(quiz): add EXP-02B spec, plan, tasks and analysis` | dossier `specs/EXP-02B-filtrer-trier-quiz/` seul (premier commit) |
| `5580cec` | `feat(quiz): add EDITORIAL quiz type with backfill` | T160–T165 : type + invariant + `quiz-6` + seeder + anti-dérive UUID + test migration |
| `ae16f80` | `feat(quiz): sort quizzes by popularity and plant count` | T166–T170 : métrique, enums, `sort` nullable, branche native unifiée, tests |

### Gates (commandes et chiffres réels)

| Commande | Résultat |
|---|---|
| `mvn -q -pl quiz -am test` (baseline `main`) | vert avant toute modification |
| `mvn -pl quiz -am test` (après T160–T165) | **65** tests quiz, 0 échec |
| `mvn -pl quiz,feed -am test` (après T166–T170) | quiz **78**, feed **8**, 0 échec |
| `mvn -pl server -am test -Dtest=…SeederTest` | **10** tests seeders (2 demo-quizzes, 4 demo-quiz-games, 4 éditoriaux), 0 échec |
| `mvn clean test` (commit `2449629`, avant T177) | **330** tests, 0 échec, `BUILD SUCCESS` |
| `mvn -pl quiz -am test` (après T177) | **81** tests quiz (78 + 3 `QuizContractDriftTest`), 0 échec |
| **`mvn clean test` final (arbre complet, après T177)** | **333** tests, **0 échec**, `BUILD SUCCESS` (common 27, user-api 5, user 35, taxon-api 2, observation-api 2, taxon 57, observation 51, quiz-api 2, quiz **81**, feed-api 2, feed 8, server 61) |
| `./gradlew build` (`sdk/`) | `BUILD SUCCESSFUL in 50s`, 30 tâches |
| `SKIP_FETCH=1 generate.sh && git diff --exit-code sdk/src sdk/specs` | exit **0** (sources ↔ snapshot) |

Note outillage : RTK peut rejouer la sortie d'une commande identique sans l'exécuter ; toutes les gates ci-dessus ont été lancées avec `rtk bypass` pour forcer l'exécution réelle (leçon EXP-02A appliquée à l'outillage). Le premier `mvn clean test` final a échoué sur un incident du daemon `kotlin-ic` (classes écrites sous `target/kotlin-ic/compile/classes`, `target/classes` vide → `NoClassDefFoundError` dans le module `user`, pourtant non modifié) ; daemon tué puis relancé → 333 tests verts. C'est exactement la leçon EXP-02A sur le cache `kotlin-ic`, ici côté daemon.

### EXPLAIN des tris d'agrégat (T171)

Base dev enrichie mesurée : 33 quiz (30 démo + 3 éditoriaux), 224 lignes `quiz_species`, 138 `quiz_game` (120 `COMPLETED` + 18 `ABANDONED`). Détail complet dans `docs/liquibase-notes.md` §« Aggregate sorts: measured EXPLAIN ».

| Tri | Plan (résumé) | Temps | Buffers |
|---|---|---|---|
| `POPULARITY` (page 20) | `Limit → Sort (quicksort 29kB) → Nested Loop Left Join (33 lignes) → Seq Scan quiz + GroupAggregate quiz_game` | **0,857 ms** | shared hit=15 |
| `PLANT_COUNT` (page 20) | `Limit → Sort (quicksort 29kB) → Merge Left Join (33 lignes) → Sort q.id + Seq Scan quiz, GroupAggregate quiz_species` | **0,456 ms** | shared hit=6 |

**Décision : aucun index ajouté** (FR-013). Les deux plans sont des seq scans + quicksort en mémoire à ce volume, sous la milliseconde ; les estimations de lignes valent 1, donc le planificateur ne pourrait pas encore choisir un chemin indexé utile. Candidats à re-mesurer plus tard : `quiz_game (quiz_id) WHERE status = 'COMPLETED'` et `quiz_species (quiz_id)`.

### OpenAPI / SDK (T177)

**Baseline `main@eda69bd`** (worktree propre, `mvn -DskipTests package`, API sur 8083, `generate.sh`) :

- `sdk/specs/api-docs.json` : **diff VIDE** après restauration de `servers[0].url` → le snapshot commité décrit bien l'API `main`.
- `sdk/src` : **pas vide** — la régénération supprime **11 fichiers générés obsolètes** (`*ControllerApi.kt`, `TestControllerApi.kt`, `PostCarotteDto.kt`). Reproduit à l'identique avec `SKIP_FETCH=1` depuis le snapshot commité : c'est une **dérive préexistante** (fichiers laissés lors d'un ancien renommage de tags), sans lien avec EXP-02B. Décision : la régénération 0.3.0 les supprime, conformément au drift check du README.
- Piège outillage : `ApiClient.BASE_URL` est généré depuis `servers[0].url`. Générer sur un port scratch impose de restaurer **les deux** (snapshot + `BASE_URL`) à `http://localhost:8080`.
- `sdk/build/openapi-gen/out` n'est pas nettoyé par `generate.sh` : un `out/` résiduel réinjecte les anciens fichiers. Supprimer `sdk/build/openapi-gen` avant une régénération propre.

**Branche** (API 8082, `generate.sh`, mêmes restaurations) — diff restreint vérifié champ par champ :

| Fichier | Changement |
|---|---|
| `sdk/specs/api-docs.json` | descriptions `name` (FTS), `type` (3 sens), `sort`, `direction` ; `type` + `EDITORIAL` ; `sort` + `POPULARITY`/`PLANT_COUNT` et **sans `default`** ; `QuizDtoOut.type` idem. Aucun autre écart. |
| `sdk/.../api/QuizzesApi.kt` | enums `TypeSearchQuizzes` (+`EDITORIAL`), `SortSearchQuizzes` (+2) ; `sort: … = null` ; KDoc des paramètres. |
| `sdk/.../model/QuizDtoOut.kt` | enum `Type` (+`EDITORIAL`) + KDoc. |
| 11 fichiers | suppression des générés obsolètes (baseline ci-dessus). |
| `sdk/README.md` | version 0.3.0, montée coordonnée, rupture 0.2.0. |

- `QuizContractDriftTest` (`quiz/src/test/.../contract/`) créé **dans le même commit que le snapshot** : `QuizType.entries` ↔ enums `type`/`QuizDtoOut.type`, `QuizSortField.entries` ↔ enum `sort`, et absence de `default` sur `sort` ; **3 tests verts**.
- Après commit : `SKIP_FETCH=1 generate.sh` puis `git diff --exit-code sdk/src sdk/specs` → **exit 0**.

### Base dev après migration et seeds

- `mvn -N liquibase:update` : `quiz-6` appliqué, **3 lignes** passées en `EDITORIAL`.
- `./seed replay quiz:demo-quizzes` puis `./seed up --type dev` puis `./seed up --type prod` (SKIPPED, déjà appliqué).
- État : **33 quiz** (3 `EDITORIAL` + 30 `USER_REGISTERED`), **138 parties** (120 `COMPLETED` + 18 `ABANDONED` ; les 3 éditoriaux reçoivent 1/2/0 parties abandonnées), **65 lignes** de progression, `sum(times_played)=120`, espèces 4..10, 30 dates distinctes.
- **Instance 8081 de l'utilisateur** : toujours en écoute (PID 35965, ancien code), non touchée. Après migration, elle renverra 500 sur les pages contenant un `EDITORIAL` ; validation faite sur un port scratch **8082** (instance neuve, arrêtée depuis). L'utilisateur doit la relancer.

### Publication SDK (T178 — PRÉPARÉE, NON EXÉCUTÉE)

Rien n'a été publié pendant cette phase : ni tag, ni release, ni `release.sh`.

**Préalables bloquants**

1. Branche API mergée sur `main` (le tag doit contenir le commit de merge) et gate
   `mvn clean test` verte sur `main`.
2. **Accord explicite de l'utilisateur** (publication sortante : push `HEAD` + tag,
   GitHub Release, workflow packages).
3. Réponse à la question magasin : « l'application 0.2.0 est-elle publiée en
   magasin ? » (C-A1/A6 — toujours ouvert). Si oui, coordonner la mise à jour
   magasin avec le déploiement API + SDK.

**Mode opératoire exact (à exécuter depuis `main`, au go user)**

```bash
cd api
git checkout main
git pull --ff-only origin main
git status --porcelain          # doit être vide (release.sh refuse sinon)

cd sdk
./gradlew build                 # compile les cibles + tests
SKIP_FETCH=1 ./scripts/generate.sh
git diff --exit-code src specs  # anti-dérive du snapshot (doit être vide)

./scripts/release.sh minor      # 0.2.0 -> 0.3.0 : bump build.gradle.kts,
                                # commit "chore(sdk): bump version to 0.3.0",
                                # tag sdk-v0.3.0, push HEAD + tag, gh release
```

**Vérifications après publication**

```bash
git ls-remote --tags origin sdk-v0.3.0
gh release view sdk-v0.3.0
gh run list --workflow=sdk-publish.yml --limit=1
```

Le workflow `.github/workflows/sdk-publish.yml` publie
`org.plantaludum:plantaludum-api-kotlin-sdk:0.3.0` sur GitHub Packages. Le mobile
(T193–T194) consomme ensuite le tag via l'`includeBuild` existant (décision lead
M1-b) : « publié » = tag `sdk-v0.3.0` présent et artifact disponible.

**Interdits rappelés (analyze A3)** : ne jamais lancer `release.sh` depuis la
branche de feature (il pousse `HEAD`), ne pas bumper `sdk/build.gradle.kts` à la
main en T177 (le script lirait 0.3.0 et produirait 0.4.0).

## Dependencies & Execution Order

- **Phase 1** (T160–T165) immédiate ; T160 → T161 séquentiels (même fichier domaine/adapter) ; T162/T163/T164 parallélisables après T160 (fichiers distincts) ; T165 après T162.
- **Phase 2** : T166 (métrique) **avant** T169 (l'adapter l'injecte) ; T167/T168 parallélisables ; T170 après T169 ; **T171 après T172/T173** (données enrichies requises).
- **Phase 3** (T172–T175) après la Phase 2 (le seeder de parties est cohérent avec l'enum et la métrique livrés) ; T175 dépend de T171 (EXPLAIN consigné).
- **Phase 4** : T176 après toutes les phases ; T177 après T176 ; T178 **après merge API (exécuté depuis `main`, `release.sh minor` — analyze A3) + accord utilisateur + réponse à la question magasin (A6)**.
- **Couplage mobile** : le mobile (T180+) démarre dès la Phase 2 verte avec le SDK **local** (`includeBuild`) ; la validation device finale (T193–T194) exige le tag `sdk-v0.3.0` (api T178 — consommé via `includeBuild` au checkout du tag, décision lead M1-b, miroir mobile) et l'API 0.3.0 déployée localement.

## Implementation Strategy

- **MVP First** : livrer la Phase 1 seule (type + backfill + seeder) — c'est le seul changement de **données** ; les tris suivent immédiatement mais ne cassent rien (`sort` sans défaut = comportement historique pour les clients 0.2.0).
- **Incremental Delivery** : chaque phase laisse sa gate verte ; le contrat n'est régénéré qu'en T177 (jamais en cours de tranche) ; `sdk/` reste byte-identique jusqu'à T177.
- Aucun merge sans tests du périmètre + revue de diff + flow-back ; push **sans merge** (décision au lead).

## Notes

- **Jamais** de migration ni de seed au boot ; `quiz-6` est un changeSet de **données** (aucun DDL, colonne sans CHECK).
- Ordre de déploiement imposé : **API nouvelle avant `liquibase:update`** ; rollback inverse (`rollbackCount 1` puis ancienne API) ; fenêtre transitoire documentée (A11).
- Le SDK 0.2.0 **envoie toujours** `sort=CREATED_AT` : tant que le mobile n'a pas bumpé, ses recherches sans `name` sont identiques et ses recherches avec `name` passent en récence — sans objet si la montée est coordonnée (plan §Versionnement).
- Assertions autorisées à changer : `EditorialQuizzesSeederTest` (type `EDITORIAL`) et `DemoQuizzesSeederTest` (volume) — **uniquement** celles-là (FR-012). **Adaptations de test neutres d'assertion autorisées** [lead 2026-12-02, analyze A4] : constructions, signatures de fakes/appels et fixtures — défaut `criteria()` → `sort = null` (T167), constructeur 4 paramètres de `TestPersistenceConfig` (T166), fakes — aucune assertion modifiée par ailleurs.
- **C-A4 (enums tolérants)** : hors EXP-02B (dette transverse) — ne pas l'ajouter en cours de tranche.
- `implement` ne démarre qu'après validation lead et `/speckit.analyze` sans divergence critique/élevée.
