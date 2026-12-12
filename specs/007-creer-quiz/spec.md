# Feature Specification: 007-creer-quiz — Tranche API « Créer un quiz : nommer, paramétrer, publier »

**Feature Branch**: `feat/007-creer-quiz` (à créer en phase implement — **aucune branche créée** à ce stade)

**Produit (ID stable)**: `007-creer-quiz` (identifiant commun aux deux dépôts, décision utilisateur du 2026-12-11) pour l'épic Linear « Créer un Quiz » : **PLANT-61** « Accéder au formulaire de création d'un quiz » (+ sa sous-tâche **PLANT-62** « Creation FAB menu sur l'écran de feed », volet purement mobile), **PLANT-33** « Nommer et paramétrer son quiz », **PLANT-30** « Publier son quiz », traitées ensemble ; miroir `mobile/specs/007-creer-quiz/spec.md`. **Hors lot** : **PLANT-35** « Sélectionner les espèces du quiz » (+ **PLANT-63** « Specie Card ») — la sélection, la Specie Card d'ajout et l'épinglage d'observations.

**Created**: 2026-12-11 | **Updated**: 2026-12-11

**Status**: **Approved** (2026-12-11, décisions utilisateur intégrées — § Décisions) ; plan : [plan.md](./plan.md). **Aucun code n'est écrit à ce stade.**

**Input**: Linear PLANT-61 — « En tant qu'utilisateur connecté, je veux accéder au formulaire de création d'un quiz, afin de créer le quiz que je souhaite créer. » PLANT-33 — saisie du nom ; choix de visibilité (« visible par tous / uniquement par moi »), **défaut privé** ; le formulaire empêche la soumission si le nom est vide. PLANT-30 — un bouton pour soumettre et enregistrer ; après création, le quiz apparaît dans l'onglet « Créés » du profil ; si la visibilité est publique, le quiz est visible par les autres ; message de confirmation après création.

> **Découpage** : (1) **aucun nouvel endpoint** — `POST /api/v1/quizzes` existe déjà et porte tout le contrat de création ; cette tranche **épingle** ce contrat (tests web dédiés, aujourd'hui inexistants) et le documente ; (2) la visibilité « publique / uniquement moi » = `GLOBAL` / `PRIVATE`, déjà bornées par le groupe d'autorisation de la recherche, la règle de lecture du détail (EXP-04 FR-001) et le like — **aucun changement de scoping** ; (3) « Mes quiz » (le futur onglet « Créés », **différé à l'épic Profil**) passera par `GET /api/v1/quizzes/search?author=<caller>` — déjà borné par le même groupe : **aucun endpoint nouveau** ; (4) la publication réelle reste gouvernée par `MIN_SPECIES = 4` : la création est **désactivée côté mobile** tant que PLANT-35 n'a pas alimenté les espèces (D2) — le contrat serveur, lui, est complet et inchangé.

## Contexte

`007-creer-quiz` est la première tranche de l'épic « Créer un Quiz ». Deux spécificités :

1. **Le contrat de création existe déjà, complet, publié et testé en unitaire** : `POST /api/v1/quizzes` (`QuizController.create`, `operationId = createQuiz`, `@PreAuthorize(HasRole.USER)`) sert `CreateQuizDtoIn(name, visibility, species)` → `201 QuizDtoOut`. C'est la première tranche du projet dont l'API **n'a rien à inventer** : le travail est du **pinning** — gel du contrat par des tests web dédiés (le POST n'est aujourd'hui utilisé que comme helper d'ensemencement de `FeedTest`, `QuizDetailTest`, `QuizLikeTest`, `QuizPlayTest`, `QuizSearchTest`) et documentation dans `docs/roles-and-permissions.md` (qui ne mentionne pas le POST).
2. **La constitution tranche deux points produits** (§ VI) : « une création de quiz **privée par défaut** » est **dans** le MVP ; les **relations Amis sont hors MVP**. L'option « Amis » de la maquette ne doit donc pas être exposée par l'UI mobile (`FRIEND`/`UNLISTED` restent des valeurs du contrat API, inchangées).

## État des lieux (lecture seule, `api` `main@4310cb7` == origin, 2026-12-11)

Arbre propre : seuls `.specify/presets/` et `.specify/workflows/.cache/` sont non trackés (outillage préexistant, non touchés).

### A. Le contrat existant : `POST /api/v1/quizzes`

- **Route & autorisation** — `QuizController.kt` l. 45-64 : `@PostMapping(V1QuizPaths.CREATE_QUIZ)` (`"/api/v1/quizzes"`), `@PreAuthorize(HasRole.USER)`, `@CurrentUser AuthenticatedUser` (**l'auteur vient toujours du JWT, jamais du payload**). Anonyme ⇒ `401` (règle `/api/**` → `authenticated()`, `SecurityConfig.kt` l. 46) ; authentifié sans rôle `USER` ⇒ `403` (`AuthorizationApplicationError` via `toErrorResponse`).
- **Payload** — `CreateQuizDtoIn` (`quiz-api/.../QuizDtos.kt` l. 25-50) : `name: String`, `visibility: String` (ensemble fermé documenté `GLOBAL`/`UNLISTED`/`FRIEND`/`PRIVATE`), `species: List<QuizSpeciesDtoIn>` (`taxonId: Long`, `observationIds: List<Long> = []`). **Pas de champ `type`** : un utilisateur ne crée toujours qu'un `USER_REGISTERED` (invariant documenté dans le DTO).
- **Réponse** — `201 QuizDtoOut` : `id`, `name`, `type = USER_REGISTERED`, `visibility`, `author` (= l'appelant), `assignedTo = null`, `species` (ordre de l'auteur préservé), `createdAt`/`updatedAt`. Erreur de validation ⇒ `400` `ValidationApplicationError` (`QuizPlayErrorResponses.kt` l. 17).
- **Use case** — `CreateQuizUseCase.kt` : deux étapes — `BuildUserRegisteredQuizStep` (`UserRegisteredQuiz.of` : nom → `NonEmptyString`, visibilité → `parseQuizEnum<QuizVisibility>`, espèces → `QuizSpecies.of`) puis `PersistQuizCreatedStep` (`quizEventPort.handle(QuizCreatedEvent)`).
- **Validations de domaine** (`Quiz.kt`) : `MIN_SPECIES = 4` appliqué par `Quiz.newQuizData` (`raise.ensure(species.size >= MIN_SPECIES)`) à **toute** construction de quiz ; nom **vide** rejeté par `NonEmptyString` (`isNotEmpty` : un nom composé d'espaces est **accepté**). Les erreurs ne sont **pas accumulées** : `BuildUserRegisteredQuizStep` s'arrête à la première (nom, puis visibilité, puis nombre d'espèces) — une seule 400 portant un seul motif.
- **Ce qui n'est PAS validé** (constat, à documenter tel quel) : les `taxonId` ne sont **pas vérifiés** contre `taxon` (les ids factices 1..4 des seeders passent — les tests de feed en dépendent) ; les `observationIds` ne sont pas vérifiés (peuvent être dangling — cohérent avec `quiz_species_observation` sans FK, EXP-04) ; **pas de longueur max** sur le nom ; **pas d'unicité** du nom (deux quiz homonymes coexistent).

### B. Visibilité : déjà bornée partout

`QuizVisibility` = `GLOBAL`, `UNLISTED`, `FRIEND`, `PRIVATE` — toutes autorisées pour un `UserRegisteredQuiz`. Les trois chemins de lecture existants bornent déjà la nouvelle création **sans aucun code** :

- **Recherche** : groupe d'autorisation obligatoire `visibility = 'GLOBAL' OR author = :caller OR (visibility = 'FRIEND' AND author IN (:amis))` (`QuizPersistenceAdapter.kt` l. 237-246) — un `PRIVATE` d'un tiers est invisible, le mien apparaît dans `author = <moi>`.
- **Détail** : `Quiz.isReadableBy` (EXP-04 FR-001) — l'auteur lit toujours son quiz ; un tiers sur un `PRIVATE` ⇒ `404 QUIZ_NOT_FOUND` (existence non révélée).
- **Like** : `Quiz.isVisibleTo` — un tiers ne peut pas liker ce qu'il ne voit pas.
- **Feed** : `GET /feed` sert les `GLOBAL` — un quiz public fraîchement créé y apparaît au chargement suivant.

### C. « Créés » : déjà servi par la recherche

`GET /api/v1/quizzes/search?author=<caller>` (EXP-02C) retourne les quiz de l'auteur **toutes visibilités confondues** (le filtre `author` est ANDé avec le groupe d'autorisation, qui inclut `author = :caller`) — c'est le contrat du futur onglet « Créés » : **aucun endpoint à créer**. Enrichissements prêts : `includeAuthor`, `includeTaxonPreview`, `includeTaxon`.

### D. Tests, SDK, docs

- **Unitaires** : `CreateQuizUseCaseTest` (création valide, 3 espèces, visibilité `"NOPE"` ⇒ erreurs) — **aucun cas nom vide** (rectifié en implement, checklist A-1 : le cas web 2 de `QuizCreateTest` en est la seule preuve). **Web** : un `QuizCreateTest` **n'existe pas** ; le POST n'apparaît que comme helper privé `createQuiz(...)` des tests feed/detail/like/play/search.
- **SDK** : `sdk/src/.../QuizzesApi.kt` expose déjà `createQuiz(CreateQuizDtoIn): HttpResponse<QuizDtoOut>` — **SDK api 0.6.0, déjà consommé par le mobile ; aucune régénération ni publication** (le contrat ne bouge pas).
- **Docs** : `docs/roles-and-permissions.md` documente `GET /quizzes/search`, `GET /quizzes/{id}`, `GET /quizzes/{id}/detail`, les likes — **pas le POST** (flow-back).

## Verdict de contrat API

| Besoin du lot (PLANT-61/33/30) | État actuel | Verdict |
|---|---|---|
| Créer un quiz authentifié (rôle USER) | `POST /quizzes` complet | **Rien à créer — à épingler** (tests web, FR-002) |
| Nom requis (soumission bloquée si vide) | `NonEmptyString` ⇒ 400 (vide seulement ; blanc accepté) | Contrat inchangé ; le client bloque aussi le nom **blanc** (miroir mobile FR-005) |
| Visibilité « visible par tous / uniquement moi » | `GLOBAL` / `PRIVATE` au contrat | Rien : deux valeurs existantes, bornées partout (§ B) |
| « Si public, visible par les autres » | feed + search + détail servent les `GLOBAL` | Rien (scénario US1.2) |
| « Apparaît dans l'onglet Créés » | `search?author=` borné par le groupe | Aucun code ; test web d'épinglage (FR-004). **Critère PLANT-30 partiellement ouvert** : l'écran est différé à l'épic Profil (D5) |
| Message de confirmation après création | `201 QuizDtoOut` | Rien : l'app navigue vers le détail du quiz créé (D6) |
| Option « Amis » de la maquette | `FRIEND` existe au contrat | **Non exposée par l'UI** (Amis hors MVP, constitution § VI) — contrat inchangé |
| Brouillon / publication sans espèce | N'existe pas (`MIN_SPECIES = 4` inconditionnel) — D2 | **Aucun ajout recommandé** ; publication désactivée côté mobile tant que < 4 espèces |

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Publier son quiz (Priority: P1 — PLANT-30)

**Independent Test** : connecté avec rôle `USER`, `POST /api/v1/quizzes` (`name = "Fleurs de ma cour"`, `visibility = "PRIVATE"`, 4 espèces) ⇒ `201` ; `GET /quizzes/search?author=<moi>` le renvoie ; un autre utilisateur ne le voit ni en search ni au détail (404) ; le même POST en `visibility = "GLOBAL"` ⇒ visible dans `GET /feed` anonyme.

**Acceptance Scenarios**:

1. **Given** un appelant authentifié rôle `USER` et un payload valide (nom non vide, `visibility ∈ {GLOBAL, UNLISTED, FRIEND, PRIVATE}`, ≥ 4 espèces), **When** `POST /quizzes`, **Then** `201` avec `QuizDtoOut` : `type = USER_REGISTERED`, `author = <caller>`, `assignedTo = null`, espèces dans l'ordre du payload, `createdAt = updatedAt`.
2. **Given** un quiz créé `GLOBAL`, **When** un tiers (ou un anonyme) charge `GET /feed` ou `GET /quizzes/search`, **Then** le quiz apparaît.
3. **Given** un quiz créé `PRIVATE`, **When** un tiers le cherche (search, détail, like), **Then** invisible (absent du search, `404` au détail, like refusé) ; **When** l'auteur demande `search?author=<moi>`, **Then** il apparaît.
4. **Given** deux quiz homonymes du même auteur, **Then** deux `201` distincts (pas d'unicité du nom — documenté).
5. **Given** des `taxonId` absents de `taxon` (ex. ids factices), **Then** `201` quand même (aucune validation d'existence — invariant conservé ; l'épinglage d'observations arrive avec PLANT-35).

### User Story 2 - Validations du payload (Priority: P1 — PLANT-33)

**Independent Test** : les trois corps invalides (nom vide ; `visibility = "NOPE"` ; 3 espèces) renvoient chacun `400` ; les trois combinés renvoient une 400 (motif : la première erreur rencontrée).

**Acceptance Scenarios**:

1. **Given** `name` vide (`""`), **When** POST, **Then** `400` `ValidationApplicationError`. Un nom composé uniquement d'espaces est accepté par le contrat actuel (documenté, non modifié).
2. **Given** `visibility` hors énumération, **Then** `400`.
3. **Given** `species.size < 4` (`MIN_SPECIES`), **Then** `400` (message « at least 4 species »).
4. **Given** plusieurs champs invalides, **Then** une seule `400` portant la première erreur (pas d'accumulation).

### User Story 3 - Accès à la création (Priority: P1 — PLANT-61)

**Acceptance Scenarios** :

1. **Given** un appelant sans jeton, **When** POST, **Then** `401` (`WWW-Authenticate: Bearer`) — l'écran de création n'est pas atteignable anonymement côté mobile (miroir FR-001 mobile).
2. **Given** un jeton sans rôle `USER`, **Then** `403` (le contrôle d'accès reste le premier gardien ; le blocage « nom vide » côté client est un confort, pas la sécurité).

### User Story 4 - « Mes quiz » : contrat pour l'épic Profil (Priority: P2 — critère PLANT-30.2, D5)

**Acceptance Scenario** : **Given** deux quiz de l'appelant (`GLOBAL` + `PRIVATE`), **When** `GET /quizzes/search?author=<caller>`, **Then** la page renvoie **les deux** (bornage par le groupe, jamais élargi par le filtre) — c'est le contrat que l'épic Profil utilisera pour l'onglet « Créés », sans endpoint nouveau. Aucun test web ne couvre `author=` aujourd'hui : FR-004 l'ajoute.

## Requirements fonctionnels

- **FR-001** *(épinglage de contrat)* : le contrat de `POST /api/v1/quizzes` DOIT rester **inchangé** (path, `operationId = createQuiz`, rôle `USER`, `201 QuizDtoOut` / `400` Validation / `401` / `403`, `CreateQuizDtoIn` sans champ `type`) ; l'auteur provient toujours du JWT ; les validations restent : nom non vide (`NonEmptyString`), `visibility` dans l'énumération, `species.size ≥ MIN_SPECIES (4)`, une 400 portant la première erreur. **Aucun nouvel endpoint, aucun DTO nouveau, aucune migration.**
- **FR-002** *(tests web — le vrai chantier)* : un **`QuizCreateTest`** (server, Testcontainers, motif `QuizSearchTest`) DOIT épingler : (a) `201` et la forme complète de `QuizDtoOut` (dont `type = USER_REGISTERED`, `author`, ordre des espèces) ; (b) `400` nom vide ; (c) `400` < 4 espèces ; (d) `400` visibilité inconnue ; (e) une 400 pour un payload multi-erreurs (statut seul, sans asserter d'accumulation) ; (f) `401` anonyme ; (g) `403` authentifié sans rôle `USER` ; (h) `201` malgré des `taxonId` absents de `taxon` (invariant des ids factices).
- **FR-003** *(docs)* : `docs/roles-and-permissions.md` DOIT documenter `POST /api/v1/quizzes` : rôle `USER`, `401`/`403`, `400` (nom, visibilité, `MIN_SPECIES = 4`), nom blanc accepté, pas de validation d'existence des taxons/observations, pas d'unicité du nom, `USER_REGISTERED` seul type créable, `GLOBAL` ⇒ visible de tous / `PRIVATE` ⇒ auteur seul.
- **FR-004** *(« Créés »)* : le contrat « mes quiz, toutes visibilités » (`search?author=caller` borné par le groupe) DOIT être **éprouvé par un test web** (cas `author = caller` avec un `PRIVATE` de l'appelant, absent de la même recherche faite par un tiers). Il épingle le contrat que l'épic Profil utilisera. Aucun changement de code au-delà.
- **FR-005** *(SDK)* : **aucune** régénération OpenAPI/SDK ni publication n'est déclenchée par cette tranche : le contrat est déjà publié (SDK 0.6.0 expose `createQuiz`).
- **FR-006** *(invariants protégés)* : `MIN_SPECIES = 4`, l'absence de champ `type` dans `CreateQuizDtoIn`, et l'écriture du miroir auteur par la voie JWT (EXP-02C — aucun code dans `CreateQuiz`) restent **inchangés** ; toute demande de brouillon ou de publication sans espèce serait une **décision de contrat** (D2), pas une retouche silencieuse.

## Hors périmètre

Sélection des espèces, Specie Card d'ajout et épinglage d'observations (**PLANT-35/63**) ; brouillon/draft (aucun concept — D2) ; écran « Mes quiz »/onglet « Créés » (épic Profil — D5) ; exposition UI de `FRIEND`/`UNLISTED` (contrat inchangé, Amis hors MVP) ; `UNLISTED` par lien ; édition/suppression d'un quiz ; longueur max du nom (point ouvert) ; unicité du nom ; limitation du nombre de créations par utilisateur ; validation d'existence des taxons (casserait les seeders/ids factices) ; tout changement de feed/search/détail/like.

## Décisions (utilisateur, 2026-12-11 — plus aucune question ouverte)

- **D1 — Identifiant** : `007-creer-quiz` pour les deux dépôts.
- **D2 — « Publier » face à `MIN_SPECIES = 4`** : publication désactivée côté mobile sans ≥ 4 espèces (aide « 4 espèces minimum ») ; « Ajouter une espèce » est un placeholder attendant PLANT-35 ; **contrat serveur inchangé** ; aucun brouillon.
- **D3 — Visibilités exposées** : Public (`GLOBAL`) / Privé (`PRIVATE`), **défaut Privé** ; pas d'option Amis (`FRIEND`/`UNLISTED` restent au contrat, non exposés).
- **D4 — FAB menu** : une seule option, « Créer un quiz » (mobile).
- **D5 — « Mes quiz »** : écran **différé à l'épic Profil**. Le critère PLANT-30 « apparaît dans l'onglet Créés » reste **partiellement ouvert** : le contrat API le sert et FR-004 l'épingle, aucun écran ne le montre dans ce lot (flow-back vers l'épic Profil).
- **D6 — Après création** : navigation directe vers le détail du quiz créé (mobile) ; l'arrivée sur le détail tient lieu de « message de confirmation » de PLANT-30.

## Points ouverts (non bloquants)

1. **Longueur max du nom** : aucune borne côté domaine/contrat (`NonEmptyString` seul). Rien dans ce lot, à rouvrir si les listes s'avèrent cassées.
2. **Nom blanc accepté** par le contrat (`isNotEmpty`) : le mobile le bloque ; durcir l'API serait une retouche de validation à décider à part.
3. **`observationIds` non vérifiés** : cohérent avec l'absence de FK (EXP-04) ; l'omission silencieuse à la lecture est déjà la règle ; à documenter avec PLANT-35.

> **Note croisée (008-creer-quiz-selection-especes, 2026-12-12)** : le contrat de création « aucun maximum d'espèces » est **levé** — `MAX_SPECIES = 10` au domaine `quiz` (création **et** relecture), `400` « A quiz must cover at most 10 species, got N », `maxItems: 10` dans l'OpenAPI (`specs/008-creer-quiz-selection-especes/`, FR-009). Le point ouvert n°3 reste ouvert et inchangé : PLANT-35 exclut l'épinglage (Q7=A), le mobile envoie des `observationIds` vides.

## Flow-back prévu

- `docs/roles-and-permissions.md` : section `POST /api/v1/quizzes` (FR-003).
- `specs/EXP-02C-rechercher-quiz-par-auteur/` : note croisée — le cas `author = caller` + `PRIVATE` devient la référence « Créés » (FR-004).
- **Épic Profil** : reprendre le critère PLANT-30 « onglet Créés » (`search?author=<moi>`, D5).
- Rien d'autre : aucun contrat ne bouge.

## Améliorations proposées aux descriptions Linear (signalées, non appliquées)

1. **PLANT-62** : la description n'est qu'un lien Figma ; proposer : « FAB (composant `522:8044`) sur l'écran Explorer : fermé = "+", ouvert = menu à une option "Créer un quiz" (ouvre le formulaire `469:6116`) ».
2. **PLANT-33** : préciser que seules deux visibilités sont exposées dans le MVP (Public/Privé, défaut Privé).
3. **PLANT-30** : sortir le critère « onglet "Créés" du profil » vers l'épic Profil (ou garder PLANT-30 ouvert jusque-là) ; « message de confirmation » = arrivée sur le détail du quiz créé.
