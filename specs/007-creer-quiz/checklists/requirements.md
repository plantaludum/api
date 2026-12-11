# Specification Quality Checklist: 007-creer-quiz — Tranche API « Créer un quiz : nommer, paramétrer, publier »

**Purpose**: Validate specification completeness and quality before proceeding to tasks
**Created**: 2026-12-11
**Updated**: 2026-12-11 (phase `speckit-checklist`, Spec Kit light — **vérification seule** : aucun fichier de `spec.md`/`plan.md` modifié, aucun code, aucune branche, aucun commit)
**Feature**: [spec.md](../spec.md)
**Plan**: [plan.md](../plan.md) | **Miroir mobile**: [mobile/specs/007-creer-quiz/checklists/requirements.md](../../../../mobile/specs/007-creer-quiz/checklists/requirements.md)
**Statut**: spec **Approved** (décisions D1..D6 du 2026-12-11), `plan.md` **approuvé** (gate 2). La présente checklist consigne la couverture exigence → scénario → test planifié. **Aucun défaut bloquant pour `tasks`** : 6 constats (A-1..A-6), dont un seul de sévérité moyenne (A-2, conception d'un cas de test), tous sans incidence sur les FR ni sur les décisions.

## Content Quality

- [x] Focus sur le contrat observable (`POST /api/v1/quizzes`, `201`/`400`/`401`/`403`, forme de `QuizDtoOut`, `search?author=`, visibilité `GLOBAL`/`PRIVATE`) et sur les livrables réels (tests web, documentation, note croisée)
- [x] Sections obligatoires complétées (Contexte, État des lieux A..D, Verdict de contrat, US1..US4, FR-001..FR-006, Hors périmètre, Décisions D1..D6, Points ouverts, Flow-back) — **sans `Key Entities`, `Success Criteria` ni `Assumptions` numérotées** ; les Acceptance Scenarios en tiennent lieu (A-6)
- [x] Décisions utilisateur D1..D6 du 2026-12-11 intégrées ; D5 (critère PLANT-30 « onglet Créés » **partiellement ouvert**) est écrite comme telle, pas masquée
- [x] Aucun marqueur `[NEEDS CLARIFICATION]` ni décision produit ouverte (§Décisions : « plus aucune question ouverte »)
- [x] Exigences testables et non ambiguës ; FR-003 (documentation) et FR-005 (SDK) sont des exigences de livraison suivies par une gate, pas des FR sans preuve
- [x] Pas de détail d'implémentation hors des artefacts explicitement normés (nom du test, section de doc, note croisée) — assumé pour une tranche d'épinglage de contrat
- [x] Périmètre borné (Hors périmètre : sélection d'espèces/PLANT-35+63, brouillon, écran « Mes quiz »/épic Profil, `FRIEND`/`UNLISTED` exposés, édition/suppression, longueur max et unicité du nom, validation d'existence des taxons/observations)
- [x] Aucun secret ni configuration locale dans `specs/`

## Requirement Completeness

- [x] **PLANT-61 — accéder à la création, utilisateur connecté** couvert côté contrat : US3 #1/#2 (anonyme `401`, sans rôle `USER` `403`), FR-002 (f)(g) ; l'écran lui-même est mobile (miroir)
- [x] **PLANT-33 — nommer, visibilité « par défaut privé », blocage si nom vide** couvert : US2 #1..#4, FR-001 (validations inchangées), FR-002 (b) ; le défaut Privé est une exigence **client** (D3), le contrat n'a pas de défaut
- [x] **PLANT-30 — soumettre/enregistrer** couvert : US1 #1, FR-001, FR-002 (a)
- [x] **PLANT-30 — « si public, visible par les autres »** couvert : US1 #2/#3, FR-001 (bornage existant), FR-004 ; preuve par `POST` puis `GET /feed` et `GET /search` anonymes
- [x] **PLANT-30 — « apparaît dans l'onglet Créés »** couvert **côté contrat seulement** : US4, FR-004 ; écran différé à l'épic Profil (D5) — critère **partiellement ouvert**, assumé
- [x] **PLANT-30 — message de confirmation après création** couvert : D6 (l'arrivée sur le détail du quiz créé en tient lieu), FR-001 (`201 QuizDtoOut`)
- [x] **MIN_SPECIES = 4** épinglé : US1 #1, US2 #3, FR-002 (c), FR-006 ; vérifié `quiz/.../domain/Quiz.kt` l. 14 et 45
- [x] **Auteur issu du JWT, jamais du payload** épinglé : US1 #1, FR-002 (a), FR-006
- [x] **Aucun endpoint / DTO / migration nouvelle** : FR-001, FR-005, FR-006 ; plan §Fichiers touchés = 1 test + 2 documents
- [x] **Contrat et SDK solidaires** : FR-005 (`createQuiz` déjà dans `sdk/.../QuizzesApi.kt` l. 68) ; aucune régénération, aucune publication
- [x] **Documentation du POST** : FR-003 ; `docs/roles-and-permissions.md` ne mentionne aucun `POST /api/v1/quizzes` aujourd'hui (seul `POST /api/v1/quiz-likes`, l. 101)
- [x] Scénarios d'acceptation définis (US1 5, US2 4, US3 2, US4 1) avec Independent Tests pour US1/US2
- [x] Cas limites identifiés : homonymes (US1 #4), `taxonId` factices (US1 #5), `observationIds` pendants, nom blanc accepté, erreurs non accumulées, jeton sans `USER`, anonyme
- [x] Dépendances/assumptions identifiées : Docker + Testcontainers (base partagée entre classes), SDK 0.6.0 déjà publié, aucun changeSet, aucun consommateur à prévenir

## Feature Readiness

- [x] Chaque FR a un scénario et un test/une gate planifiés — matrice §1 ; FR-003 et FR-005 sont `traceable` par nature (documentation, absence de régénération), pas sans preuve
- [x] Les scénarios couvrent les flux principaux (création valide, visibilité publique/privée, « mes quiz » toutes visibilités, validations, accès)
- [x] Les invariants de constitution sont respectés (matrice §5) : aucun code de production, aucun changeSet, OpenAPI/SDK intacts, ArchUnit inchangé, MVP respecté (création privée par défaut côté client, Amis non exposé)
- [x] Les flow-backs sont consignés **côté api** (docs FR-003, note croisée EXP-02C, épic Profil pour D5) — exécution planifiée en implement
- [x] Les décisions D1..D6 sont reflétées sans contradiction résiduelle détectée en substance ; les seuls écarts sont des formulations de test (A-1..A-3) et des notes de forme (A-4..A-6)
- [x] Le miroir mobile est cohérent : mêmes décisions D1..D6, même contrat (`POST`, `GLOBAL`/`PRIVATE`, `MIN_SPECIES`), aucune dépendance serveur nouvelle, aucune régénération de SDK
- [x] Les risques du plan couvrent les points sensibles (écart révélé par un test → le test fige le comportement et flow-back ; base Testcontainers partagée → sujets de jeton uniques)

## Phase checklist — vérification des exigences (2026-12-11)

### 0. Vocabulaire des statuts

| Statut | Sens |
|---|---|
| `covered` | au moins un scénario d'acceptation **et** au moins un cas de test planifié nommé (plan §Tests) |
| `testable` | scénario présent, preuve planifiée **partielle** (statut HTTP seul, comportement documenté) ou **manuelle** (lecture de doc, diff) |
| `traceable` | pas de scénario direct ; exigence de livraison/documentation suivie par une gate, un diff ou un flow-back |

### 1. Matrice FR → décision → scénario → test planifié

| FR | Décision / défaut | Scénario(s) | Test / gate planifié | Statut |
|---|---|---|---|---|
| FR-001 contrat inchangé | D1..D6 ; `POST` existant | US1 #1..#5 ; US2 ; US3 | `QuizCreateTest` cas 1 (forme complète de `QuizDtoOut`, `type`, `author`, ordre des espèces, `createdAt == updatedAt`), cas 2..7 (statuts) ; diff `src/main` **vide** | **covered** |
| FR-002 tests web | plan §Tests, 8 cas | US1 #1/#5, US2 #1..#4, US3 #1/#2, US4 | `QuizCreateTest` : cas 1 (a **et** h, `taxonId` factices), 2 (b nom vide), 3 (c `< 4` espèces), 4 (d visibilité `NOPE`), 5 (e multi-erreurs, statut seul), 6 (f `401`), 7 (g `403`), 8 (FR-004) | **covered** |
| FR-003 docs | — | — | section `POST /api/v1/quizzes` dans `docs/roles-and-permissions.md` (anglais) ; vérification par lecture du diff (aucun test automatisé de doc) | **traceable** (livrable doc) |
| FR-004 « Créés » | D5 (écran différé) | US4 #1 | `QuizCreateTest` cas 8 : `GLOBAL` + `PRIVATE` de l'appelant ; `search?author=<lui>` par l'auteur (les deux), par un tiers et anonyme (`GLOBAL` seul) ; `author` est un `@RequestParam` réel (`QuizController` l. 170-171) | **covered** |
| FR-005 SDK | — | — | absence de modification de `sdk/` et de `sdk/specs/api-docs.json` ; `QuizzesApi.createQuiz` déjà présent (l. 68) ; vérification par diff | **traceable** (gate de non-régénération) |
| FR-006 invariants | D2, EXP-02C | US1 #1 (auteur JWT), US2 #3 (`MIN_SPECIES`), US1 #5 (taxons non vérifiés) | cas 1 (`type = USER_REGISTERED`, auteur = sujet du jeton) et cas 3 (`< 4` espèces) ; diff `src/main` vide ; aucun changeSet | **covered** |

**Success criteria** : la spec 007 ne définit **pas** de `SC-xxx` numérotés (A-6) ; les Acceptance Scenarios US1..US4 en tiennent lieu. FR-001/FR-002/FR-004/FR-006 sont `covered` ; FR-003/FR-005 sont `traceable` (livrable doc, gate de non-régénération).

**Revue FR par FR (cohérence spec ↔ plan)** : FR-001 ↔ plan §Summary/§Couverture §« aucun fichier de `src/main` touché » — le contrat est décrit au §A et le plan ne touche que `server/src/test` + `docs/` + `specs/`. FR-002 ↔ plan §Tests cas 1..8 — les huit comportements (a)..(h) sont couverts, (h) étant volontairement replié sur le cas 1 (plan l. 66). FR-003 ↔ plan §Documentation (l. 72-74) — chaque point exigé (rôle, 401/403, 400 et première erreur, nom blanc accepté, pas de longueur max ni d'unicité, taxons/observations non vérifiés, `USER_REGISTERED` seul, `GLOBAL`/`PRIVATE`) figure dans la section prévue. FR-004 ↔ plan cas 8 — l'assertion « tiers et anonyme ne voient que le `GLOBAL` » est exactement le bornage par le groupe attendu (`QuizPersistenceAdapter` l. 237-246). FR-005 ↔ plan §Couverture « aucune régénération » — cohérent avec FR-001 (contrat inchangé). FR-006 ↔ plan cas 1/3 + §Constraints — cohérent.

### 2. Critères Linear

| Issue | Critère | Couverture API | Verdict |
|---|---|---|---|
| PLANT-61 | « utilisateur connecté, accéder au formulaire de création » | US3 #1/#2, FR-001/FR-002 (f)(g) | couvert côté contrat (`401`/`403`) ; le FAB et l'écran sont mobile |
| PLANT-62 | « Creation FAB menu sur l'écran de feed » | aucun impact API (D4, volet purement mobile) | hors tranche API ; couvert par le miroir mobile |
| PLANT-33 | « saisir un nom » | US2 #1/#4, FR-001/FR-002 (b) | couvert |
| PLANT-33 | « visible par tous ou uniquement par lui, par défaut privé » | FR-001 (`GLOBAL`/`PRIVATE` au contrat), D3 ; le défaut Privé est client | couvert (contrat), défaut = mobile |
| PLANT-33 | « le formulaire empêche la soumission si le nom est vide » | US2 #1, FR-002 (b) ; nom blanc accepté serveur (documenté, non durci) | couvert (le 400 serveur est le filet, le blocage est client) |
| PLANT-30 | « un bouton permet de soumettre et enregistrer le quiz » | US1 #1, FR-001, FR-002 (a) | couvert côté contrat (bouton = mobile) |
| PLANT-30 | « après création, le quiz apparaît dans l'onglet Créés du profil » | US4, FR-004 | **couvert côté contrat** ; écran différé (D5), flow-back épic Profil |
| PLANT-30 | « si la visibilité est publique, le quiz est visible par les autres » | US1 #2/#3, FR-001/FR-004 | couvert |
| PLANT-30 | « un message de confirmation est affiché après la création » | D6, FR-001 (`201`), miroir mobile FR-008 | couvert (navigation vers le détail = confirmation) |
| PLANT-35 / PLANT-63 | sélection des espèces, Specie Card | Hors périmètre | exclu, assumé |

### 3. Décisions actées D1..D6 — reflètement et contradictions

| Décision | Où (api) | Contradiction ? |
|---|---|---|
| D1 — `007-creer-quiz` pour les deux dépôts | titre, en-tête, plan §Branche | aucune |
| D2 — pas de brouillon, `MIN_SPECIES` inchangé, publication désactivée côté mobile | Verdict tableau, US2 #3, FR-006, plan §Hors périmètre | aucune ; le contrat reste `MIN_SPECIES = 4` inconditionnel |
| D3 — `GLOBAL`/`PRIVATE` exposés, `FRIEND`/`UNLISTED` au contrat | Verdict, §B, FR-001, plan §Documentation | aucune ; `FRIEND`/`UNLISTED` restent documentés, non exposés par l'UI |
| D4 — FAB menu à une option | aucun impact API | aucune (volet mobile) |
| D5 — « Mes quiz » différé à l'épic Profil | Verdict, US4, FR-004, §Décisions, §Hors périmètre | aucune ; « partiellement ouvert » est écrit et le critère Linear n'est pas présenté comme fermé |
| D6 — après création, détail du quiz créé | §Verdict (message de confirmation), miroir mobile FR-008 | aucune |

### 4. Flow-backs

| Flow-back | Consigné côté nouvel artefact (api) | État du document amont |
|---|---|---|
| `docs/roles-and-permissions.md` : section `POST /api/v1/quizzes` | FR-003, plan §Documentation/§Flow-back | **non appliqué** (fichier sans POST quizzes, 175 l.) — prévu en implement |
| `specs/EXP-02C-rechercher-quiz-par-auteur/` : note croisée « `author = caller` + `PRIVATE` = référence Créés » | FR-004, plan §Fichiers touchés/§Flow-back | **non appliqué** ; EXP-02C couvre déjà `author=<id>` + `name` au niveau **adapter** (plan EXP-02C l. 297), pas au niveau **web** — FR-004 ajoute le web, sans doublon |
| **Épic Profil** : onglet « Créés » (`search?author=<moi>`) | D5, §Flow-back prévu | hors dépôt ; à reprendre à l'ouverture de l'épic |
| Descriptions Linear PLANT-30/33/62 | §Améliorations proposées | **signalé, non appliqué** (par décision) |

### 5. Invariants de constitution

| Invariant | Où | Verdict |
|---|---|---|
| Chaîne Spec Kit (`specify → clarify → plan → checklist → tasks → analyze → implement`) | Statut spec/plan ; checklist avant `tasks.md` (non créé) | **respecté** |
| Aucun code de production, aucun changeSet Liquibase | FR-001/FR-006, plan §Fichiers touchés | **respecté** (1 test, 2 documents) |
| Contrat OpenAPI + SDK régénérés **ensemble** quand le contrat change | FR-005 (aucun changement) | **respecté** (aucune régénération) |
| Frontières de modules Maven / ArchUnit | plan §Constitution Check | **respecté** (aucun fichier de module touché) |
| Permissions et erreurs précisées | FR-001/FR-003, §A, `QuizController` l. 61-66, `SecurityConfig` l. 46 | **respecté** |
| Tests : unitaires/intégration/ArchUnit, gates Maven ciblées | FR-002, plan §Gates (`mvn -pl quiz -am test`, `mvn -pl server -am test`) | **respecté** |
| Périmètre MVP : création privée par défaut, **Amis hors MVP** | D2/D3, §B, constitution §VI | **respecté** (Amis non exposé ; défaut Privé côté client) |
| Aucun secret ni configuration locale dans `specs/` | spec/plan | **respecté** |

### 6. Couverture des tests planifiés — points non couverts

- [x] Contrat de création : forme complète, `type`, auteur JWT, ordre des espèces, `createdAt == updatedAt` — cas 1
- [x] Validations : nom vide, `< 4` espèces (message « at least 4 species »), visibilité inconnue, multi-erreurs (statut seul) — cas 2..5
- [x] Accès : `401` anonyme, `403` sans rôle `USER` (précédent `QuizLikeTest` l. 116-123) — cas 6/7
- [x] « Mes quiz » : `author = caller`, `GLOBAL` + `PRIVATE`, tiers/anonyme bornés — cas 8
- [x] Visibilité — chemins de lecture déjà couverts ailleurs et **non repris** : détail `404` d'un `PRIVATE` tiers (`QuizDetailTest`), like refusé (`QuizLikeTest`), feed `GLOBAL` (`FeedTest`)
- [ ] **`author=` n'est couvert par aucun test web aujourd'hui** (vérifié : aucun `author=` dans `server/src/test`) — c'est précisément l'objet de FR-004 ; les tests d'adapter d'EXP-02C ne remplacent pas le web
- [ ] **Le nom vide n'a aucun test unitaire** : `CreateQuizUseCaseTest` (`quiz/src/test/.../QuizUseCaseTest.kt` l. 51-90) ne contient que 3 cas (création valide l. 55, `< 4` espèces l. 70, visibilité `NOPE` l. 81) — la preuve du 400 nom vide repose sur le seul cas 2 web (A-1)
- [ ] **Comportement des champs inconnus non figé** : le cas 1 envoie un `author` étranger ; `JacksonConfig` construit un `JsonMapper` nu (`FAIL_ON_UNKNOWN_PROPERTIES` par défaut à `true`), donc le corps pourrait être rejeté en `400` **avant** le contrôleur (A-2)
- [ ] **`assignedTo` est absent du JSON**, pas `null` : `JacksonConfig` applique `NON_NULL` et `QuizDetailTest` l. 176 asserte l'absence — le cas 1 doit viser l'absence (A-3)
- [ ] Nom blanc accepté **volontairement non figé** dans un test (documenté seulement) — assumé au plan l. 68
- [ ] Accumulation d'erreurs **volontairement non assertée** (cas 5 : statut seul) — assumé (FR-002 e)
- [ ] `taxonId` / `observationIds` non validés : invariant couvert par le cas 1 (ids factices), pas de test de rejet — assumé (FR-006, US1 #5)
- [ ] Docs (FR-003) : preuve par lecture du diff, aucun test automatisé de contenu de doc — assumé

### 7. Défauts constatés

- **A-1 — Faible — état des lieux inexact sur `CreateQuizUseCaseTest`.** La spec (§D) annonce « `CreateQuizUseCaseTest` (nom trop court, 3 espèces, visibilité `"NOPE"` ⇒ erreurs) » et le plan conclut « `CreateQuizUseCaseTest` couvre déjà les rejets de domaine ». En réalité le test (l. 51-90) couvre la création valide, `< 4` espèces (nommée « Trop court » mais c'est le cas des 3 espèces) et la visibilité inconnue : **aucun cas nom vide**. Aucune conséquence sur FR-002 (le cas 2 web le couvre), mais la phrase doit être rectifiée en flow-back (spec §D, plan §Tests) pour ne pas laisser croire qu'un test unitaire existe.
- **A-2 — Moyenne — le cas 1 parie sur la tolérance aux champs inconnus.** Le plan (§Tests, cas 1) ajoute un champ `author` étranger au corps et attend `201` avec l'auteur du jeton. `CreateQuizDtoIn` ne porte pas `@JsonIgnoreProperties`, et `JacksonConfig` (l. 12-19) construit un `JsonMapper` à la main (sans le réglage Spring Boot qui désactive `FAIL_ON_UNKNOWN_PROPERTIES`) : si ce bean est bien celui des convertisseurs HTTP (défaut Boot pour un `ObjectMapper` unique), le corps part en `400` avant le contrôleur et le cas échoue pour une mauvaise raison. **Mitigation** : retirer le champ étranger (l'auteur est déjà épinglé par `author = sujet du jeton`), ou constater le comportement au premier run et flow-back. Aucun impact sur les FR.
- **A-3 — Faible — « `assignedTo = null` » est en réalité une absence de champ.** La spec (US1 #1) et le plan (cas 1) écrivent `assignedTo = null` ; l'inclusion `NON_NULL` de `JacksonConfig` l'omet du JSON, et `QuizDetailTest` l. 176 asserte déjà `doesNotContain("assignedTo")`. Le cas 1 doit asserter l'absence (ou utiliser un matcher null tolérant), sinon l'intention et le contrat divergent à la lecture.
- **A-4 — Info — renvoi de couverture imprécis.** Plan §Couverture des FR : « FR-002 tests web — `QuizCreateTest` cas 1 à 7 » alors que le tableau §Tests compte 8 cas (le cas 8 est FR-004) et que FR-002 (h) est replié sur le cas 1 (dit au §Tests mais pas au §Couverture). Écrire « cas 1 à 7, (h) inclus dans le cas 1 ».
- **A-5 — Info — ligne Statut du plan encore « Draft — à revoir par l'utilisateur ».** Le plan est approuvé ; la ligne n'a pas été mise à jour (même constat que M-9 de la checklist 006). Aucune incidence.
- **A-6 — Info — le build local du SDK déclare `0.5.0` par défaut** (`sdk/build.gradle.kts` l. 9) alors que le mobile déclare `0.6.0` (`mobile/gradle/libs.versions.toml` l. 20) et que la spec parle de « SDK 0.6.0 ». `includeBuild` substitue le build local : sans effet ici (aucune régénération, contrat inchangé), mais ne pas confondre version **publiée** et défaut local dans les tasks.
- **A-7 — Info — pas de `Success Criteria`, `Key Entities` ni `Assumptions` numérotés.** Template allégé ; les Acceptance Scenarios en tiennent lieu (même constat que M-8 de la checklist 006). Sans incidence sur les FR.

### 8. Ce qui a été lu pour vérifier

- `api/specs/007-creer-quiz/spec.md` (142 l.) et `plan.md` (95 l.), intégralement.
- `mobile/specs/007-creer-quiz/spec.md` (143 l.) et `plan.md` (160 l.), intégralement (miroir des décisions, du contrat, des limites D5/D6).
- Checklists de convention : `api/specs/EXP-02C-rechercher-quiz-par-auteur/checklists/requirements.md`, `api/specs/EXP-02B-filtrer-trier-quiz/checklists/requirements.md`, `mobile/specs/006-detail-quiz/checklists/requirements.md`.
- Constitutions : `api/.specify/memory/constitution.md` (§I..§VI, §Contrats OpenAPI et SDK, §Tests), `mobile/.specify/memory/constitution.md` (§VI), `api/AGENTS.md`.
- Code recoupé en lecture seule : `quiz/.../adapter/in/web/api/v1/QuizController.kt` (create l. 45-66, `author` param l. 170-171, `includeAuthor` l. 199-200) ; `quiz-api/.../port/in/QuizDtos.kt` (`CreateQuizDtoIn` sans `type`, `QuizDtoOut.assignedTo`, `authorName`) ; `quiz/.../domain/Quiz.kt` (`MIN_SPECIES` l. 14, `newQuizData` l. 45) ; `quiz/.../application/workflows/CreateQuizUseCase.kt` (étapes l. 37-38, ordre nom → visibilité → espèces l. 61-70) ; `server/.../config/SecurityConfig.kt` (l. 41/46/49 : search, detail et feed publics) ; `server/.../config/JacksonConfig.kt` (NON_NULL, mapper nu) ; `sdk/.../api/QuizzesApi.kt` (l. 68 `createQuiz`) ; `sdk/.../model/CreateQuizDtoIn.kt` (visibilités, pas de `type`) ; `sdk/build.gradle.kts` (l. 9, défaut `0.5.0`) ; `docs/roles-and-permissions.md` (175 l., `POST /api/v1/quizzes` absent) ; `quiz/src/test/.../QuizUseCaseTest.kt` (l. 51-90) ; `server/src/test/.../integration/quiz/*` (absence de `QuizCreateTest` ; helpers `createQuiz` dans `QuizDetailTest` l. 62, `QuizLikeTest` l. 19, `QuizPlayTest` l. 11, `QuizSearchTest` l. 17 ; `FeedTest` l. 14 `createGlobalQuiz`) ; `QuizDetailTest` l. 176 (`assignedTo` absent) ; `QuizLikeTest` l. 116-123 (précédent `403`) ; `BaseWebTest` (`post`, `tokenFor`) ; `specs/EXP-02C/plan.md` l. 297 (couverture adapter de `author=<id>`).
- État git : `api` propre hors `.specify/presets/`, `.specify/workflows/.cache/` et `specs/007-creer-quiz/` non trackés (conforme à l'état des lieux de la spec).

## Notes

- Vérification faite par lecture croisée spec ↔ plan ↔ miroir mobile ↔ issues Linear ↔ constitution ↔ code (lecture seule). Aucun fichier hors `checklists/` écrit ; aucun code, aucune branche, aucun commit.
- FR-003 et FR-005 sont `traceable` par nature (documentation, absence de régénération) ; ce ne sont pas des FR sans preuve.
- **Aucune décision restante avant `tasks`** : les six constats A-1..A-6 sont des corrections de formulation ou de conception de test, à intégrer en `tasks` (A-1, A-3, A-4, A-6) ou à lever au premier run (A-2, avec mitigation déjà indiquée). Aucun ne change une FR, une décision ou le contrat.
- Le découpage « aucun nouvel endpoint » est confirmé au code : le POST existe, l'auteur vient du JWT, `search?author=` est un paramètre réel, et `MIN_SPECIES` est appliqué dans le domaine.

## Résolution en implement (2026-12-11)

- **A-1** : rectifié dans `spec.md` §D et `plan.md` §Tests ; aucun test unitaire ajouté, le cas web 2 de `QuizCreateTest` est la preuve du 400 nom vide.
- **A-2** : levé au premier run. Le `POST` **ignore** les champs inconnus (le mapper des convertisseurs HTTP ne rejette pas `author`) ; la sonde T392 est gardée comme cas dédié (« unknown body fields are ignored and cannot set the author »).
- **A-3** : **le constat était inexact pour cette réponse**. Le `201` du `POST` sérialise `assignedTo` (et `authorName`) avec la valeur `null` : la clé est présente. Le cas 1 asserte donc `assignedTo == null` (comportement observé figé), conformément à la formulation d'origine de la spec (US1 #1). `QuizDetailTest` l. 176 porte sur une autre réponse et reste valable.
- **A-4, A-5** : corrigés dans `plan.md` en phase `tasks`.
- **A-6** : consigné ; aucun bump, aucune régénération.
