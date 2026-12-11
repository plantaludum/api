# Tasks: 007-creer-quiz — Tranche API « Créer un quiz : nommer, paramétrer, publier »

**Input**: Design documents from `specs/007-creer-quiz/`

**Prerequisites**: `spec.md` (**Approved**, décisions D1..D6 du 2026-12-11), `plan.md` (**approuvé le 2026-12-11**), `checklists/requirements.md` (phase checklist du 2026-12-11 ; constats A-1..A-7, aucun bloquant)

**Feature**: tranche `api` de l'épic « Créer un Quiz » (Linear **PLANT-61**, **PLANT-33**, **PLANT-30** ; le volet mobile de PLANT-62 vit dans `mobile/specs/007-creer-quiz/tasks.md`). **Aucun code de production** : `POST /api/v1/quizzes` existe déjà et porte tout le contrat (FR-001). Trois livraisons : (1) un test web **`QuizCreateTest`** qui épingle le contrat actuel — 8 cas, dont « mes quiz, toutes visibilités » via `search?author=` (FR-002/FR-004) ; (2) la section `POST /api/v1/quizzes` de `docs/roles-and-permissions.md` (FR-003) ; (3) une note croisée dans `specs/EXP-02C-rechercher-quiz-par-auteur/`. **Aucun endpoint, DTO, changeSet Liquibase, SDK ni publication.**

**Tests**: inclus — un seul fichier de test nouveau (`server/src/test`, Testcontainers, motif `QuizSearchTest` / `QuizLikeTest`). Aucun test unitaire nouveau : `CreateQuizUseCaseTest` couvre la création valide, `< 4` espèces et la visibilité inconnue, **pas** le nom vide (A-1 : ce 400 est prouvé par le cas web 2).

**Repo tag**: chaque tâche porte `[api]` ; les tâches mobiles (**T400–T415**) vivent dans `mobile/specs/007-creer-quiz/tasks.md`.

**Numérotation**: bloc 007. Dernier ID utilisé côté api : **T356** (EXP-04) ; cette tranche occupe **T390–T396**, le mobile **T400–T415** ; **T357–T389 et T397–T399 restent libres**. Aucun ID réutilisé.

## Format: `[ID] [P?] [Story?] [api] Description`

- **[P]**: parallélisable (fichiers différents, pas de dépendance bloquante)
- **[Story]**: US1 (publier : `201` et forme de `QuizDtoOut`), US2 (validations du payload), US3 (accès : `401`/`403`), US4 (« mes quiz » : `search?author=`)
- **Chemins**: relatifs à `api/`
- Les cases restent **non cochées** : cette phase `tasks` n'écrit ni code, ni test, ni branche, ni commit.

## Couverture FR → tâches

| FR | Tâches |
|---|---|
| FR-001 (contrat inchangé, aucun fichier de `src/main`) | T390 (diff vide), T391 (cas 1 et 3), T395 |
| FR-002 (tests web, 8 cas, (h) replié sur le cas 1) | T391 |
| FR-003 (docs `POST /api/v1/quizzes`) | T393 |
| FR-004 (« Créés » : `author=caller` + `PRIVATE`) | T391 (cas 8), T394 |
| FR-005 (aucune régénération OpenAPI/SDK) | T390 (baseline `sdk/` byte-identique), T395 |
| FR-006 (invariants `MIN_SPECIES`, pas de `type`, auteur JWT) | T391 (cas 1 et 3) |

## Constats de la checklist intégrés

| Constat | Traitement en tâches |
|---|---|
| **A-1** — `CreateQuizUseCaseTest` n'a aucun cas « nom vide » | **Aucun test unitaire ajouté** (le plan le dit) : le 400 nom vide est prouvé par le **cas web 2** (T391) ; la formulation est consignée en T396 pour le flow-back spec §D / plan §Tests. |
| **A-2** — le cas 1 du plan envoie un champ `author` étranger (risque de `400` via `FAIL_ON_UNKNOWN_PROPERTIES`) | **T391 retire le champ `author`** du corps : l'auteur est déjà épinglé par `author = sujet du jeton`. La sémantique « champ étranger ignoré » n'est **pas** figée ; son constat éventuel est une tâche séparée à faible priorité (**T392**), non bloquante. |
| **A-3** — `assignedTo` est **absent** du JSON (`NON_NULL`), pas `null` | T391, cas 1 : assertion sur l'**absence du champ** (`jsonPath().getMap("").containsKey("assignedTo")` faux / `doesNotContain`), jamais sur une valeur nulle. |
| **A-4** — « FR-002 cas 1 à 7 » alors que le tableau compte 8 cas | Corrigé dans `plan.md` §Couverture (cas 1 à 8, (h) inclus dans le cas 1) ; pas de tâche. |
| **A-5** — ligne Statut du plan encore « Draft » | Corrigée dans `plan.md` (approuvé le 2026-12-11) ; pas de tâche. |
| **A-6** — `sdk/build.gradle.kts` déclare `0.5.0` par défaut, mobile `0.6.0` | Consigné en T390 : `includeBuild` substitue le build local, **aucun bump** dans cette tranche (FR-005). |
| **A-7** — pas de `Success Criteria`/`Key Entities` numérotés | Sans objet pour `tasks` (template allégé) ; les scénarios US1..US4 tiennent lieu de critères. |

---

## Phase 1: Setup

- [x] T390 [api] **Préalable de tranche** : créer `feat/007-creer-quiz` depuis `main@4310cb7` (arbre propre : seuls `.specify/presets/`, `.specify/workflows/.cache/` et `specs/007-creer-quiz/` non trackés — **jamais indexés** ; `git add` par chemins explicites), committer `specs/007-creer-quiz/` (spec, plan, checklist, tasks) puis établir la baseline `mvn -q -pl quiz -am test`. Vérifier : `git status --porcelain sdk/` **vide** (baseline SDK byte-identique, FR-005) ; **aucun** fichier de `src/main` à modifier (FR-001/FR-006) ; **aucun** changeSet Liquibase à créer. Consigner la note A-6 : le SDK local déclare `0.5.0` par défaut (`sdk/build.gradle.kts`), le mobile `0.6.0` — `includeBuild("../api/sdk")` substitue le build local, **aucun bump ni publication** ici ; ne pas confondre version publiée et défaut local. *(plan §Branche et commits ; FR-005 ; A-6)*

**Checkpoint** : branche créée, baseline verte, SDK byte-identique, périmètre « test + docs seulement » confirmé.

---

## Phase 2: Test web d'épinglage (US1/US2/US3/US4, Priority P1) 🎯

**Goal** : figer par un test web dédié le comportement **actuel** de `POST /api/v1/quizzes` — forme de la réponse, validations, accès, et « mes quiz, toutes visibilités » — sans toucher au contrat.

- [x] T391 [US1] [api] **`QuizCreateTest`** (NOUVEAU) : `server/src/test/kotlin/org/plantaludum/base/web/integration/quiz/QuizCreateTest.kt`, sur `BaseWebTest` (`server/src/test/kotlin/org/plantaludum/base/test/BaseWebTest.kt`), motif `QuizSearchTest` (`post`, `get`, `tokenFor(subject = …)`). Helper local `body(name, visibility, species)` ; **sujets de jeton uniques par cas** (base Testcontainers partagée entre classes) ; assertions sur les ids créés. Les huit cas :
  1. **Payload valide** : rôle `USER`, `PRIVATE`, 4 espèces dont les `taxonId` sont **dans un ordre non trié** (et **absents de `taxon`** — les ids factices couvrent à eux seuls US1 #5 / FR-002 (h)) ; **le corps ne porte PAS de champ `author`** (A-2) ⇒ `201` ; `type = USER_REGISTERED` ; `author = sujet du jeton` ; **`assignedTo` absent du JSON** (A-3, `NON_NULL`) ; `species[].taxonId` dans l'ordre envoyé ; `createdAt == updatedAt` (comparaison des chaînes) ; `visibility = PRIVATE`.
  2. **`name = ""`** ⇒ `400` `ValidationApplicationError`. **Seule preuve du nom vide** : `CreateQuizUseCaseTest` n'a pas ce cas (A-1) — le consigner dans le test (commentaire bref) et en T396. Ne pas ajouter de test unitaire (hors plan).
  3. **3 espèces** ⇒ `400`, message « at least 4 species » (`MIN_SPECIES = 4`).
  4. **`visibility = "NOPE"`** ⇒ `400`.
  5. **Les trois erreurs à la fois** (nom vide + visibilité inconnue + 3 espèces) ⇒ `400`, **statut seul** (aucune accumulation assertée — FR-002 (e)).
  6. **Sans jeton** ⇒ `401` (en-tête `WWW-Authenticate: Bearer` si `SecurityConfig` le pose ; ne pas durcir l'assertion au-delà de l'observé).
  7. **Jeton sans rôle `USER`** ⇒ `403` (précédent `QuizLikeTest`).
  8. **« Mes quiz » (FR-004)** : un auteur crée un `GLOBAL` et un `PRIVATE` ; `GET /api/v1/quizzes/search?author=<lui>` par **l'auteur** ⇒ les deux ; par un **tiers** et **anonyme** ⇒ le `GLOBAL` seul. `author` est un `@RequestParam` réel (`QuizController`).
  Gate : `mvn -pl server -am test -Dtest=QuizCreateTest`. Ne rien changer dans `quiz/src/main`, `quiz-api`, `server/src/main` ni `SecurityConfig` : un écart révélé par le test se **consigne** (flow-back spec) et tout durcissement de validation repasse par l'utilisateur. *(plan §Tests ; FR-001/FR-002/FR-004/FR-006 ; US1..US4 ; A-1/A-2/A-3)*

- [x] T392 *[faible priorité, non bloquante pour le merge]* [api] **Sonde « champ inconnu » (optionnelle)** : si le lead veut connaître le comportement réel plutôt que le supposer, ajouter **temporairement** au `QuizCreateTest` un corps portant `author` et vérifier au premier run s'il sort `201` (champ ignoré) ou `400` (mapper nu, A-2). **Aucun changement de `CreateQuizDtoIn`, de `JacksonConfig` ni de contrat n'est autorisé** quel que soit le résultat. Si `400` : retirer la sonde, consigner « les champs inconnus sont rejetés » dans ce fichier et en T396, et clore. Si `201` : la garder comme cas dédié avec un **nom explicite** (« unknown body fields are tolerated ») et l'ajouter à la couverture FR-001. Ne pas laisser ce cas dans le corps du cas 1. *(checklist A-2 ; FR-001)*

**Checkpoint** : `QuizCreateTest` vert (8 cas) ; le contrat est figé sans qu'aucun fichier de production n'ait bougé ; le comportement « champ inconnu » est soit non figé, soit tranché par T392.

---

## Phase 3: Documentation et flow-back (Priority P2)

- [x] T393 [P] [api] **Documentation des permissions** : `docs/roles-and-permissions.md` — nouvelle section « Creating a quiz » (en anglais, comme le fichier), placée après « Quiz favorites (likes) » / « Quiz detail and single-quiz reads » : tableau `POST /api/v1/quizzes` (rôle `USER`, `201 QuizDtoOut`) ; `401` anonyme (règle `/api/**`), `403` sans rôle `USER` ; `400` pour nom vide, visibilité inconnue ou moins de 4 espèces, **une seule erreur** (la première : nom → visibilité → nombre d'espèces) ; **nom blanc accepté** (seul le vide est rejeté) ; **pas de longueur max** ni d'**unicité** du nom ; `taxonId` et `observationIds` **non vérifiés** (ids factices des seeders, épinglage d'observations à venir avec PLANT-35) ; seul `USER_REGISTERED` est créable (pas de champ `type`) ; **l'auteur vient toujours du jeton**, jamais du corps ; visibilité : `GLOBAL` visible de tous, `PRIVATE` de l'auteur seul, `FRIEND`/`UNLISTED` selon la règle de lecture déjà décrite. Ajouter une ligne « my quizzes » : `GET /api/v1/quizzes/search?author=<caller>` renvoie toutes les visibilités de l'appelant (contrat du futur onglet « Créés », cf. EXP-02C). Preuve : lecture du diff (aucun test automatisé de doc). *(plan §Documentation ; FR-003)*

- [x] T394 [P] [api] **Note croisée EXP-02C** : `specs/EXP-02C-rechercher-quiz-par-auteur/spec.md` — ajouter en fin de document (ou dans §Flow-back) un encadré court « Cross-reference: quiz creation (007-creer-quiz) » : le cas web `author = caller` + un `PRIVATE` de l'appelant, ajouté par `QuizCreateTest` cas 8, est la **référence de contrat du futur onglet « Créés »** de l'épic Profil ; EXP-02C couvrait `author=` au niveau adapter, 007 ajoute la preuve **web**. **Ne modifier aucune FR, aucun scénario ni aucune décision d'EXP-02C** ; aucune note dans `mobile/specs/004-rechercher-quiz-par-auteur/` (rien n'y change). *(plan §Fichiers touchés/§Flow-back ; FR-004 ; US4)*

**Checkpoint** : le `POST` est documenté ; la référence « Créés » est reliée à EXP-02C sans réécrire la spec amont.

---

## Phase 4: Gates et clôture

- [x] T395 [api] **Gates de tranche** : (1) `mvn -pl quiz -am test` (compilation et non-régression du module, y compris ArchUnit) ; (2) `mvn -pl server -am test` (Testcontainers : `QuizCreateTest` + non-régression des tests web feed/detail/like/play/search). Vérifier `git diff --stat` avant commit : **aucun** fichier sous `quiz/src/main`, `quiz-api/`, `server/src/main`, `sdk/`, `quiz/src/main/resources/db/changelog/` ; seuls `server/src/test/…/QuizCreateTest.kt`, `docs/roles-and-permissions.md` et `specs/EXP-02C…/spec.md` changent. Commits (par chemins explicites, jamais `.specify/presets/`, `.specify/workflows/.cache/`) : `test(quiz): pin the quiz creation contract` (T391, T392 si retenue), `docs(quiz): document the quiz creation endpoint` (T393, T394). *(plan §Gates ; FR-001/FR-005/FR-006)*

- [x] T396 [api] **Clôture et flow-back** : cocher les cases correspondantes de `checklists/requirements.md` (sections à cocher en implement) ; consigner dans ce fichier une section §Implémentation (commits + SHAs, chiffres réels des gates, résultat de T392, écarts) ; **flow-back** : (a) `spec.md` §D et `plan.md` §Tests — rectifier « `CreateQuizUseCaseTest` couvre les rejets de domaine » : il ne couvre **pas** le nom vide (A-1), le 400 nom vide est prouvé par le cas web 2 ; (b) consigner le comportement des champs inconnus s'il est connu (A-2/T392) ; (c) rappeler que **rien n'est publié** (SDK 0.6.0 déjà publié, aucune régénération) et que **rien ne change à l'exécution serveur** (aucun déploiement spécifique requis, aucun changeSet) ; (d) rappeler les **conditions de merge** : aucune sans accord du lead, gates vertes, `/speckit.analyze` sans divergence critique/élevée ; pas de push/merge décidé ici. *(plan §Risques/§Branche ; constitution)*

**Checkpoint final** : `QuizCreateTest` vert et `mvn -pl server -am test` vert ; contrat documenté ; flow-backs consignés ; aucun fichier de production, aucun changeSet, aucun SDK touché ; `main` intact jusqu'au merge décidé.

---

## Dependencies & Execution Order

- **Phase 1 (T390)** immédiate : sans branche ni baseline, les gates de T395 ne sont pas interprétables.
- **Phase 2 (T391)** dépend de T390 ; **T392** dépend de T391 (elle réutilise le helper et les jetons) et reste **facultative**.
- **Phase 3 (T393, T394)** est indépendante du test et peut se faire en parallèle de T391 (fichiers disjoints) ; T394 doit rester une **note** sans réécriture d'EXP-02C.
- **Phase 4** : T395 après T391 (et T392/T393/T394 si retenues) ; T396 en dernier, après les gates.
- Aucune dépendance au mobile : le contrat est déjà publié et le mobile consomme `QuizzesApi.createQuiz` (SDK 0.6.0) ; l'ordre de merge entre les deux dépôts est indifférent.

## Implementation Strategy

- **Un seul commit de test, un commit de doc** : le périmètre est volontairement minuscule ; ne pas mélanger une correction de formulation de la spec avec le test.
- **Le test fige l'observé, pas le souhaité** : tout écart entre spec et comportement se consigne en flow-back (T396) ; aucun durcissement silencieux (nom blanc, accumulation d'erreurs, validation des taxons, longueur/unicité du nom).
- **Aucune tentation de « compléter » le contrat** : pas de champ `type`, pas de défaut de visibilité serveur, pas de nouvel endpoint « mes quiz ».

## Notes

- **Aucun code de production, aucun changeSet, aucun DTO, aucun SDK** : la tranche est un épinglage + de la documentation (FR-001/FR-005/FR-006).
- **Le nom vide** n'a pas de test unitaire (A-1) : le cas web 2 est la preuve ; ne pas l'ajouter à `CreateQuizUseCaseTest` sans décision (le plan l'exclut).
- **Champs inconnus** : non figés par défaut (A-2) ; T392 est une sonde facultative, jamais un prétexte pour modifier le mapper ou le DTO.
- **`assignedTo`** est absent du JSON (A-3) : l'assertion porte sur l'absence, pas sur `null`.
- **Aucune modification de `docs/liquibase-notes.md`** : pas de migration.
- Cette phase n'écrit **que** `tasks.md` et les lignes de statut/couverture des plans ; aucune branche, aucun commit, aucune implémentation.

---

## Implémentation (branche `feat/007-creer-quiz`, 2026-12-11)

Branche locale créée depuis `main@4310cb7`, **non mergée, non poussée** (revue utilisateur). `git add` par chemins explicites ; `.specify/presets/` et `.specify/workflows/.cache/` jamais indexés.

### Commits

| Sha | Message | Tâches |
|---|---|---|
| `bc42255` | `docs(007): add quiz creation spec, plan, checklist and tasks` | T390 |
| `b24e599` | `test(quiz): pin the quiz creation contract` | T391, T392 |
| `efafa8e` | `docs(quiz): document the quiz creation endpoint` | T393, T394 |
| (ce commit) | `docs(007): record the api implementation and flow-back` | T395, T396 |

### Gates (commandes et chiffres réels)

| Commande | Résultat |
|---|---|
| `mvn -q -pl quiz -am test` (baseline T390, avant tout changement) | succès |
| `mvn -pl server -am test -Dtest=QuizCreateTest -Dsurefire.failIfNoSpecifiedTests=false` | 9 tests, 0 échec (après les deux corrections ci-dessous) |
| `mvn -pl quiz -am test` | **BUILD SUCCESS**, exit 0 ; module `quiz` : 157 tests, 0 échec (ArchUnit compris) |
| `mvn -pl server -am test` | **BUILD SUCCESS**, exit 0 ; module `server` : 92 tests, 0 échec ; `QuizCreateTest` 9/9, `QuizSearchTest` 4, `QuizLikeTest` 8, `QuizPlayTest` 2, `QuizDetailTest` 6 |

`git diff main --stat` : seuls `server/src/test/.../QuizCreateTest.kt`, `docs/roles-and-permissions.md`, `specs/EXP-02C-rechercher-quiz-par-auteur/spec.md` et `specs/007-creer-quiz/` changent. Aucun fichier de `src/main`, de `sdk/` ni de changelog Liquibase.

### Écarts par rapport aux tâches

- **T391, cas 1 (A-3 inexact)** : le premier run a montré `assignedTo` **présent avec la valeur `null`** dans le `201` (de même `authorName`). Le test asserte `assignedTo == null`, qui est le comportement observé et la formulation d'origine de la spec (US1 #1). Flow-back : `plan.md` §Tests, checklist §Résolution.
- **T392 (A-2) jouée et retenue** : un `author` étranger dans le corps est **ignoré** (`201`, auteur = sujet du jeton). Cas dédié `unknown body fields are ignored and cannot set the author` ; `docs/roles-and-permissions.md` le mentionne. Aucun changement de DTO ni de mapper.
- **T391, cas 1** : les `taxonId` sont lus en `Number` (RestAssured rend des `Integer` pour des petites valeurs).
- **T393** : la doc ne cite pas de code d'erreur pour le `400` (non asserté par les tests).

### Ce qui reste

- Rien à publier ni à déployer côté serveur : aucun changement d'exécution, aucun changeSet, SDK 0.6.0 inchangé.
- Merge et push après la revue utilisateur (aucun sans accord du lead, `/speckit.analyze` sans divergence critique/élevée).
