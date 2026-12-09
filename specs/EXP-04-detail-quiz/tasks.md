# Tasks: EXP-04 — Tranche API « Détail d'un quiz » (endpoint dédié, read-through GBIF, PLANT-59)

**Input**: Design documents from `specs/EXP-04-detail-quiz/`

**Prerequisites**: `spec.md` (Specified, décisions D1..D10 du 2026-12-09), `plan.md` (**gate 2 passée**, C-A1..C-A9 arrêtés), `checklists/requirements.md` (exigences vérifiées ; A-1..A-4 arbitrés et appliqués, A-5..A-8 = notes)

**Feature**: tranche `api` de EXP-04 (Linear **PLANT-46** + **PLANT-59**). Cinq livraisons, un seul contrat : (1) **sécurité d'abord** — `Quiz.isReadableBy` borne `GET /api/v1/quizzes/{id}` (404 non révélateur), la fuite documentée depuis EXP-02A est fermée ; (2) **SDK GBIF 0.2.0** (6 champs, dont `occurrenceID`) en prérequis local ; (3) **PLANT-59** — migration additive (`event_time`, `institution_code`, `source_url`, 2 index) + drop de `country` (changeSet séparé), mapping d'ingestion, backfill par `./enrich media --force` unique ; (4) **read-through GBIF** — port `getObservationsForTaxa`, limiteur global, scheduler borné, disjoncteur, attente bornée 4 s ; (5) **endpoint dédié** `GET /api/v1/quizzes/{id}/detail` public et borné + OpenAPI + SDK api **0.6.0** régénérés ensemble. `feed` n'est pas modifié ; `user`/`taxon` non touchés (ports existants).

**Tests**: inclus (constitution : domaine, use case, adaptateur GBIF, limiteur, scheduler, persistance Testcontainers, migration, web, CLI, contrat, ArchUnit ; gates ciblées par lot puis `mvn clean test` — le cache `kotlin-ic` est trompeur, `clean` exigé).

**Repo tag**: chaque tâche porte `[api]` ; les tâches mobiles (**T360–T383**) vivent dans `mobile/specs/006-detail-quiz/tasks.md`. Les dépendances inter-dépôts sont signalées `[miroir mobile T…]`.

**Numérotation**: bloc EXP-04. Dernier ID utilisé côté api : **T268** (EXP-05) ; dernier côté mobile : **T305** (EXP-05). Cette tranche occupe **T320–T356** côté `api` et **T360–T383** côté `mobile` ; **T269–T319** et **T306–T359** restent libres. Aucun ID réutilisé.

**Points de contrôle**: **un seul** arrêt obligatoire dans cette tranche — **T328, publication du SDK GBIF 0.2.0** (token `write:packages` fourni par carte sécurisée, pilotée par le lead). Toutes les autres tâches s'exécutent en autonomie dans la phase `implement` (même session), l'utilisateur relisant le résultat à la **gate 3**. Les publications **SDK api 0.6.0** et **merge/push** restent hors tâches (go explicite ultérieur).

## Format: `[ID] [P?] [Story?] [api] Description`

- **[P]**: parallélisable (fichiers différents, pas de dépendance bloquante)
- **[Story]**: US1 (consulter le détail, borné), US2 (read-through GBIF batché), US3 (occurrence enrichie, PLANT-59), US4 (favori sans changement serveur — exclusion)
- **Chemins**: relatifs à `api/`
- **Gate de lot**: `mvn -pl <module> -am test` ; **un commit par lot vert**, `git add` par chemins explicites, `.specify/presets/` et `.specify/workflows/.cache/` jamais indexés

## Couverture FR → tâches

| FR | Tâches |
|---|---|
| FR-001 (`isReadableBy`, 404 non révélateur, amis résolus si besoin) | T321, T322, T323, T324, T347 |
| FR-002 (fuite de `GET /quizzes/{id}` fermée, auth-only, forme 200 inchangée) | T323, T324, T325, T346 |
| FR-003 (endpoint dédié `permitAll`, DTO du détail, 404/5xx) | T344, T345, T346, T347, T348 |
| FR-004 (`SpeciesObservationDtoOut`, pas de `sourceUrl`, `countryCode` seul) | T344, T347, T348 |
| FR-005 (≤ 3 observations, épinglées puis cache stable) | T341, T342, T347 |
| FR-006 (read-through `top-up-below=1`, 20 résultats, garde 30 j/1 h) | T338, T342, T347 |
| FR-007 (GBIF seulement pour les taxons enregistrés) | T342, T345, T347 |
| FR-008 (limiteur 350 ms, concurrence 1, file ≤ 10/50, single-flight, disjoncteur, budget 4 s) | T336, T337, T339, T342 |
| FR-009 (mapping `eventTime`/localisation/institution/source URL, `country` retiré du domaine) | T327, T330, T331, T332 |
| FR-010 (`observation-3` additif + `observation-4` drop, rollback documenté) | T329, T332 |
| FR-011 (média-only sur `saveAll` **et** `refreshAll`, exception `id 201`) | T334, T335 |
| FR-012 (backfill `--force` unique, cible D, compteurs `status`) | T350, T351, T352, T354 |
| FR-013 (SDK GBIF 0.2.0, 6 champs) | T327, T328 |
| FR-014 (OpenAPI + SDK 0.6.0 solidaires, publication différée) | T348, T354 |
| FR-015 (best-effort : taxon/auteur/observations ; quiz et amis bloquants) | T345, T347 |
| US4 (favori) | **aucune tâche** — aucun changement serveur (spec US4) |

---

## Phase 1: Setup

- [x] T320 [api] **Préalable de tranche** : créer `feat/exp-04-detail-quiz` depuis `main` (`api` ; arbre propre, seuls `.specify/presets/` et `.specify/workflows/.cache/` non trackés — **jamais indexés**) ; committer le dossier `specs/EXP-04-detail-quiz/` **par chemins explicites** ; baseline `mvn -q -pl quiz,observation,server -am test` (consigner le chiffre) ; vérifier `git status --porcelain sdk/` **vide** (baseline SDK = diff vide). Lire `spec.md` + `plan.md` + `checklists/requirements.md` amendés du 2026-12-09 (A-1..A-4). **Aucun fichier source touché en setup.** *(plan §Gates 1, §Stratégie de branches et commits)*

**Checkpoint** : baseline verte, SDK byte-identique, branche prête, aucun DDL appliqué.

---

## Phase 2: A — Lecture bornée et fuite fermée (US1, Priority P1) 🎯

**Goal** : un quiz invisible pour l'appelant n'est plus lisible par `GET /api/v1/quizzes/{id}` — 404 identique à un id inconnu, jamais 403 ; le like garde son comportement (y compris `SYSTEM_GENERATED` invisible). Livrable **seul** et **premier** : la fuite se ferme avant l'ouverture de la route publique.

- [x] T321 [US1] [api] **Prédicat de lecture** : `quiz/src/main/kotlin/org/plantaludum/base/quiz/domain/Quiz.kt` — `internal fun Quiz.isReadableBy(callerId: String?, friendIds: Set<String>): Boolean`, `when` **exhaustif** : `EditorialQuiz → true` ; `UserRegisteredQuiz → visibility == GLOBAL || (callerId != null && (author.value == callerId || (visibility == FRIEND && author.value in friendIds)))` ; `SystemGeneratedQuiz → callerId != null && assignedTo.value == callerId`. `isVisibleTo` (like) **inchangée** ; KDoc des deux fonctions expliquant la différence (`SYSTEM_GENERATED` : lisible par son destinataire, jamais liké) et renvoyant à D1/C-A5. Test `quiz/src/test/.../domain/QuizReadabilityTest.kt` (NOUVEAU) : matrice type × visibilité × (anonyme, auteur, ami accepté, tiers, destinataire) ; anonyme ⇒ `GLOBAL` + éditorial seulement ; `isVisibleTo` non modifiée. Gate : `mvn -pl quiz -am test -Dtest=QuizReadabilityTest,QuizPlayDomainTest`. *(plan §A.1 ; FR-001 ; US1 #1/#2 ; C-A5)*

- [x] T322 [P] [US1] [api] **« Amis » résolus si besoin, définition partagée** : `quiz/src/main/kotlin/org/plantaludum/base/quiz/application/workflows/FriendIds.kt` — `internal suspend fun friendIdsNeededFor(friendshipApi, quiz: Quiz, callerId: String): Either<ApplicationError, Set<String>>`, corps **déplacé à l'identique** de la méthode privée de `LikeQuizUseCase` (l. 94-101 : amis seulement pour un `FRIEND` d'un autre auteur ; échec ⇒ erreur d'exécution, jamais de repli permissif) ; `like/LikeQuizUseCase.kt` l'appelle (refactor **sans changement de comportement**). Gate : `mvn -pl quiz -am test` — `QuizPlayUseCaseTest` vert **sans assertion modifiée**. *(plan §A.2 ; FR-001 ; A-3 : l'échec d'amis reste une erreur d'exécution ⇒ 5xx)*

- [x] T323 [US1] [api] **Scoping du use case existant** : `quiz-api/.../QuizApi.kt` — `GetQuizWithIdQuery(quizId, callerId: String? = null)` (défaut = anonyme, le plus restrictif) ; `quiz/.../application/workflows/GetQuizUseCase.kt` — reçoit `friendshipApi` ; `LoadQuizStep` : quiz absent **ou** `!isReadableBy(callerId, friendIdsNeededFor(…))` ⇒ `DomainError(QUIZ_NOT_FOUND_CODE, "No quiz found for id …")` (**même code et même message** qu'un id inconnu) ; échec de résolution des amis ⇒ échec de la requête (pas de `Left` 404 maquillé) ; `config/QuizApiConfig.kt` câble `friendshipApi` (déjà dépendance `user-api`) ; `adapter/in/web/api/v1/QuizController.kt` — `getById(@CurrentUser user: AuthenticatedUser?, @PathVariable id)`, passe `user?.id`, `@ApiResponse(404)` devient « unknown **or not visible to the caller** ». **`SecurityConfig` non modifié pour cette route** (reste auth-only). Gate : `mvn -pl quiz -am test`. *(plan §A.3 ; FR-001/FR-002 ; US1 #2/#8 ; C-A2)*

- [x] T324 [US1] [api] **Tests du use case** : `quiz/src/test/.../application/workflows/QuizUseCaseTest.kt` (adapté ; plan §H l'appelle « `GetQuizUseCaseTest` ») + cas ajoutés — quiz visible ⇒ 200/événement ; `PRIVATE`/`UNLISTED` d'un tiers, `SYSTEM_GENERATED` d'un autre destinataire, `FRIEND` d'un non-ami ⇒ **404 identique** (même code, même message qu'un id inconnu) ; auteur ⇒ 200 ; `FRIEND` d'un ami accepté ⇒ 200 ; destinataire ⇒ 200 ; anonyme ⇒ `GLOBAL`/éditorial seulement ; **aucun appel `FriendshipApi`** pour `GLOBAL`, éditorial, anonyme ou quiz propre ; échec `getFriends` ⇒ erreur applicative (jamais 404). Assertions existantes (201/409/404 du like) **intactes**. Gate : `mvn -pl quiz -am test -Dtest=QuizUseCaseTest,QuizPlayUseCaseTest`. *(plan §H ; FR-001/FR-002 ; US1 #2/#7 ; A-3)*

- [x] T325 [api] **Premier test web des lectures unitaires** : `server/src/test/kotlin/org/plantaludum/base/web/integration/quiz/QuizDetailTest.kt` (NOUVEAU, sur `BaseWebTest`) — volet `getById` seulement : `GET /api/v1/quizzes/{id}` **401 sans jeton** (auth-only inchangé) ; `404` pour `PRIVATE`/`UNLISTED` d'un tiers et `SYSTEM_GENERATED` d'un tiers (même corps qu'un id inconnu) ; `200` **de forme inchangée** pour `GLOBAL` authentifié et pour l'auteur de son `PRIVATE` ; `FRIEND` avant/après acceptation. Deux comptes + fixture d'amitié (motif `QuizLikeTest`). Ce fichier sera **étendu** en T347 (le détail), pas dupliqué. Gate : `mvn -pl server -am test -Dtest=QuizDetailTest`. *(plan §A/§H ; FR-002 ; US1 #8)*

- [x] T326 [api] **GATE LOT A + commit** : `mvn -pl quiz -am test` **et** `mvn -pl server -am test -Dtest=QuizDetailTest` **verts**, puis commit `fix(quiz): bound quiz reads by visibility` (T321–T325). ⚠️ **Aucun changement de `SecurityConfig`** dans ce commit : la route publique n'existe pas encore. *(plan §Gates 1, §Stratégie de branches 1)*

**Checkpoint** : plus aucun quiz invisible lisible par l'endpoint existant ; 404 non révélateur prouvé en web ; le like est inchangé ; `mvn -pl quiz -am test` vert.

---

## Phase 3: SDK GBIF 0.2.0 (prérequis externe, FR-013) — **POINT DE CONTRÔLE**

**Goal** : le dépôt frère `gbif-api-kotlin-sdk` expose les **six** champs d'occurrence absents de la spec officielle ; l'api compile contre 0.2.0 **en local**. La **publication** GitHub Packages est un arrêt obligatoire (token `write:packages`).

- [x] T327 [US3] [api] **SDK GBIF — six champs, régénérés, testés** : dans le dépôt frère `gbif-api-kotlin-sdk/` (hors `api/`, **relecture par le lead avant commit**) —
  1. **Patcher la spec locale** `specs/occurrence.json` (c'est **elle** que `scripts/generate.sh` consomme) : ajouter à `Occurrence` six propriétés nullables `eventTime`, `institutionCode`, `locality`, `verbatimLocality`, `stateProvince`, `occurrenceID` (`type: string`), avec description « présent dans la réponse réelle du 2026-12-09, absent de la spec OpenAPI officielle ». **Ne pas** éditer `src/.../occurrence/model/Occurrence.kt` à la main : `generate.sh` régénère et effacerait le patch (précédent `GbifDateInterval`, qui est un *type mapping*, pas un champ).
  2. `./scripts/generate.sh` (SKIP/diff vérifiés) ; `git diff` **restreint** à `Occurrence.kt` (+ la spec) ; `ignoreUnknownKeys = true` ne jette plus les six champs.
  3. **Test de désérialisation contractuel** sur **fixture réelle** (réponse GBIF `5153030374` *Papaver rhoeas* iNaturalist + un record IFN sans heure/lieu), dans `src/jvmTest/kotlin/.../GbifClientTest.kt` ou un `OccurrenceDeserializationTest.kt` : `eventTime = "10:59:13+02:00"`, `verbatimLocality`, `stateProvince`, `institutionCode = "iNaturalist"`, `references`, `occurrenceID` ; fixture **sparse** ⇒ tous `null`, aucune exception.
  4. Version **0.2.0** (`build.gradle.kts`), KDoc « présents dans la réponse réelle, absents de la spec officielle » ;
  5. `./gradlew test` **et** `./gradlew publishToMavenLocal` (0.2.0 disponible dans `~/.m2`) ;
  6. `api/pom.xml` — `gbif-api-kotlin-sdk-jvm` **0.1.2 → 0.2.0** ; `mvn -pl observation -am -DskipTests compile` vert contre l'artefact local.
  **Aucune publication GitHub Packages dans cette tâche.** *(plan §E.0 ; FR-013 ; US3 #5 ; §3.1 checklist)*

- [ ] T328 [api] 🛑 **POINT DE CONTRÔLE — publication du SDK GBIF 0.2.0 (arrêt + rapport au lead)** : **ne pas exécuter en autonomie**. Le lead ouvre la **carte sécurisée** pour le token `write:packages`, puis : depuis `gbif-api-kotlin-sdk/` avec l'arbre propre ⇒ `./scripts/release.sh minor` (0.1.2 → 0.2.0 : bump, commit, tag, push, GitHub Release, workflow `publish.yml`) ; vérifier `git ls-remote --tags origin` (tag 0.2.0), `gh release view`, disponibilité de l'artefact `org.plantaludum.gbif:gbif-api-kotlin-sdk-jvm:0.2.0` sur GitHub Packages ; constater que l'api construit **sans** `~/.m2` préchauffé (CI). Go **utilisateur déjà donné** (checklist §3.1) — l'arrêt porte sur le **token** et le **moment**. Échec/refus ⇒ **consigner et continuer en local** (les tâches suivantes compilent via `mavenLocal`) ; la CI api restera rouge jusqu'à publication (risque assumé, plan §Rollback et risques). *(plan §E.0, §Rollback ; FR-013 ; §3.1 checklist)*

**Checkpoint** : 0.2.0 compilée et testée en local, `pom.xml` à 0.2.0 ; publication **faite ou explicitement bloquée et consignée**.

---

## Phase 4: E — Schéma, domaine, ingestion PLANT-59 (US3, Priority P1)

**Goal** : chaque observation stockée porte l'heure, la localisation précise, l'institution et l'URL source ; `country` disparaît ; la migration se monte **et** redescend.

- [x] T329 [US3] [api] **Liquibase — deux changeSets** : `observation/src/main/resources/db/changelog/observation/db.changelog-observation.yaml` —
  - `observation-3-occurrence-detail` (**additif**) : `addColumn event_time TIME NULL`, `institution_code TEXT NULL`, `source_url TEXT NULL` ; `createIndex idx_observation_taxon_id (observation.taxon_id)` et `idx_observation_media_observation_id (observation_media.observation_id)` ; **rollback** : `dropIndex` ×2, `dropColumn` ×3.
  - `observation-4-drop-observation-country` (**séparé, destructif**) : `dropColumn country` ; **rollback** : `addColumn country TEXT` nullable (valeurs **non restaurées** — recréables par `./enrich media --force`).
  Aucun `CASCADE` ; aucun trigger. *(plan §E.1 ; FR-010 ; US3 #4 ; constitution Liquibase)*

- [x] T330 [US3] [api] **Domaine et entité** : `observation/.../domain/` — `ObservationFields.eventTime: LocalTime?`, `Observation.withOccurrenceDetail(from: Observation)` (copie `eventTime`/`location.locality`/`gbifRef.institutionCode`/`gbifRef.sourceUrl` d'une observation fraîche, **identité préservée**, `null` **n'écrase jamais** une valeur connue), `GbifReference.of(gbifId, datasetKey, institutionCode: String? = null, sourceUrl: String? = null)`, `Location` **perd `country`** (garde `locality`, `countryCode`) ; `ObservationEntity`/`toDomain`/`toEntity` suivent (colonne `country` supprimée, trois colonnes ajoutées) ; propager la compilation dans `IngestObservationsForTaxonUseCase`, `GetImagesForTaxonUseCase`, `RefreshTaxonMediaUseCase` **sans changement de comportement**. Test `domain/ObservationTest.kt` étendu : `withOccurrenceDetail` n'efface pas, identité conservée. Gate : `mvn -pl observation -am -DskipTests compile` puis `mvn -pl observation -am test -Dtest=ObservationTest,GbifReferenceTest`. *(plan §E.2 ; FR-009 ; C-A8)*

- [x] T331 [US3] [api] **Mapping d'ingestion GBIF** : `observation/.../adapter/out/gbif/GbifOccurrenceClientAdapter.kt` — `eventTime` ← `Occurrence.eventTime` (parse `HH:mm:ss[±hh:mm]` ⇒ `LocalTime`, **décalage retiré** = heure locale du lieu), à défaut l'heure de `eventDate.from` s'il porte un datetime ; `locality` ← premier non vide (`trim`) de `locality` > `verbatimLocality` > `stateProvince` (**D2**, langue source) ; `institutionCode` ← `Occurrence.institutionCode` ; `sourceUrl` ← `references` puis `occurrenceID`, **seulement si `http(s)://`** ; `Location(country = …)` retiré. `LocalDate.now()` pour date absente : **non touché**. Tests `GbifOccurrenceClientAdapterTest.kt` (extraits réels) : iNaturalist complet ; record IFN (`locality = "ISDES"`) ; **sparse** (heure/lieu absents ⇒ `null`, aucune exception) ; précédence ; `sourceUrl` **http-only** (une référence `urn:` ⇒ `null`) ; rejet sans image conservé ; `mediaType=StillImage` + licences transmis (caractérisation). Gate : `mvn -pl observation -am test -Dtest=GbifOccurrenceClientAdapterTest`. *(plan §E.3/§H ; FR-009 ; US3 #1/#2 ; C-A8)*

- [x] T332 [US3] [api] **Tests persistance et migration** :
  - `observation/src/test/.../adapter/out/persistence/ObservationMigrationTest.kt` (NOUVEAU, **conteneur propre**, modèle `QuizEditorialMigrationTest`) : `update` du changelog **module-local** `db/changelog/observation/db.changelog-observation.yaml` ⇒ colonnes/index présents ⇒ `rollbackCount 2` ⇒ `country` revient (nullable) et les 3 colonnes + 2 index disparaissent ⇒ `update` ; **idempotence** ; les rollbacks ne touchent aucune autre table (`taxon_media_refresh` intacte).
  - `ObservationPersistenceAdapterArrowContractTest.kt` étendu : aller-retour des 3 nouveaux champs (+ `locality`) ; **plus de `country`** (la colonne n'existe pas) ; `findByTaxonIdIn` en **une** requête et `findAllById` (si les ports sont déjà livrés par T340, sinon tester via le repository) ; `event_time NULL` accepté.
  Gate : `mvn -pl observation -am test -Dtest=ObservationMigrationTest,ObservationPersistenceAdapterArrowContractTest`. *(plan §E/§H ; FR-009/FR-010 ; US3 #3/#4)*

- [x] T333 [api] **GATE LOT E + commit** : `mvn -pl observation -am test` **et** `mvn -pl server -am test` (les changelogs sont assemblés dans `server`) **verts**, puis commit `feat(observation): store occurrence time, locality, institution and source url` (T327/T329–T332 ; `pom.xml` GBIF inclus). *(plan §Gates 1, §Stratégie 2)*

**Checkpoint** : migration montée/redescendue prouvée ; 390 observations re-mappables ; `country` absente du schéma et du domaine ; ingestion enrichie, sparse toléré.

---

## Phase 5: F.1 — Garde média-only verrouillée (US2, Priority P1)

**Goal** : **aucune** écriture ne peut persister (ou laisser) une observation sans image réutilisable — sans casser l'existante `id 201`.

- [x] T334 [US2] [api] **Garde en quatrième couche** : `observation/.../adapter/out/persistence/ObservationPersistenceAdapter.kt` — `saveAll` **et** `refreshAll` **valident tout le lot avant la première écriture** : une observation sans `hasUsableMedia()` ⇒ `WorkflowValidationError` (erreur de workflow, **aucune écriture partielle**, message nommant le `gbifId` fautif). KDoc citant les couches 1-3 déjà en place (filtre serveur `StillImage`+licences, `toObservation` ⇒ `null`, `hasUsableMedia()` dans les use cases). **Exception `id 201`** : la garde ne s'applique qu'aux lots **entrants** ; une ligne déjà en base sans média exploitable n'est jamais re-soumise (GBIF ne la renvoie pas, ses médias sont `ALL_RIGHTS_RESERVED`), donc jamais rejetée — le test le prouve. Tests `ObservationPersistenceAdapterArrowContractTest.kt` : `saveAll` sans média ⇒ erreur, **0 ligne** ; `refreshAll` qui dégraderait une ligne (média retiré) ⇒ erreur, **0 écriture** ; lot mixte ⇒ rien n'est écrit ; une ligne type `id 201` survit intacte à un cycle de refresh qui ne la contient pas ; tests de **caractérisation** des couches 1-3. *(plan §F.1 ; FR-011 ; US2 #3 ; A-2)*

- [x] T335 [api] **GATE LOT F.1 + commit** : `mvn -pl observation -am test` **et** `mvn -pl server -am test` verts, puis commit `feat(observation): guard observations without displayable media` (T334). *(plan §Gates 1, §Stratégie 3)*

**Checkpoint** : le média-only tient en quatre couches ; `id 201` documentée et préservée ; aucune écriture partielle possible.

---

## Phase 6: C — Read-through GBIF batché (US2, Priority P1) 🎯

**Goal** : une espèce sans média est complétée **à la demande**, par lots rythmés, sans jamais exposer l'API à un blocage GBIF ; l'attente du lecteur est bornée à 4 s.

> Ordre imposé (plan §B/§C) : **limiteur → scheduler → use case → port**. T336 (**limiteur**) doit précéder T339 (le scheduler passe par lui) et T338 (`fetchTarget`) précède T342.

- [x] T336 [US2] [api] **Limiteur GBIF global** : `observation/.../adapter/out/gbif/PacedGbifOccurrenceClient.kt` (NOUVEAU) — décorateur de `GbifOccurrenceClientPort` : `Mutex` + horodatage du dernier appel + `Clock` injectée ⇒ **un appel GBIF à la fois**, espacés d'au moins `gbif-min-interval` (350 ms) pour **tous** les chemins serveur (read-through, `getImagesForTaxon`, endpoint admin) ; erreur propagée telle quelle, aucune capture. Câblage `adapter/out/config/GbifClientConfig.kt` : le bean exposé est le décorateur (la CLI garde son `--pause-ms`). Test `PacedGbifOccurrenceClientTest.kt` (**temps virtuel**) : ≥ 350 ms entre deux appels, concurrence 1, délégation et erreur propagée, `min-interval = 0` ⇒ pas d'attente. Gate : `mvn -pl observation -am test -Dtest=PacedGbifOccurrenceClientTest`. *(plan §C.6 ; FR-008 ; US2 #1 ; C-A3)*

- [x] T337 [P] [US2] [api] **Propriétés du read-through** : `observation/.../config/ObservationEnrichmentProperties.kt` — `detail: DetailProperties` (`enabled = true`, `topUpTarget = 20`, `topUpBelow = 1`, `waitBudget = 4 s`, `gbifMinInterval = 350 ms`, `maxTaxaPerRequest = 10`, `maxQueue = 50`, `breakerFailures = 3`, `breakerCooldown = 60 s`) avec KDoc (pourquoi 20 vs `maxObservationsPerTaxon = 10`, pourquoi `topUpBelow = 1` = littéral de la note) ; mêmes défauts reproduits dans `server/src/main/resources/application.yml` sous `observation.enrichment.detail.*` ; `enabled = false` ⇒ lecture **cache seule** (`READY`/`UNAVAILABLE`, aucun ticket). *(plan §C.8 ; FR-006/FR-008 ; C-A6)*

- [x] T338 [US2] [api] **Pagination et commande paramétrables** : `observation-api/.../ObservationApi.kt` — `RefreshTaxonMediaCommand` gagne `fetchTarget: Int? = null` et `fetchPages: Int? = null` (défauts = comportement actuel 300/3) ; `observation/.../application/workflows/GbifPagination.kt` — `fetchObservationsPaged(taxonId, target, maxPages)` reçoit `maxPages` du command ; `RefreshTaxonMediaUseCase` relaie les deux (le chemin de lecture demandera **20** résultats, **≤ 2 pages** ⇒ 1 appel GBIF au nominal) ; `IngestObservationsForTaxonUseCase`/`GetImagesForTaxonUseCase` **inchangés** (défauts). Tests `RefreshTaxonMediaUseCaseTest.kt` : `fetchTarget`/`fetchPages` relayés (500/20 et 3/2), défauts préservés, garde respectée. Gate : `mvn -pl observation -am test -Dtest=RefreshTaxonMediaUseCaseTest`. *(plan §C.7 ; FR-006 ; US1 #4)*

- [x] T339 [US2] [api] **Scheduler borné et single-flight** : `observation/.../application/port/out/MediaFillPort.kt` (NOUVEAU) — `fun request(taxonIds: List<Long>): Map<Long, Deferred<MediaFillResult>>`, `MediaFillResult` scellé (`Filled`, `Skipped(reason)`, `Failed`) ; `observation/.../adapter/out/async/MediaFillScheduler.kt` (NOUVEAU, calqué sur `taxon/adapter/out/async/VernacularNameTopUpAdapter`) : scope propre `SupervisorJob + Dispatchers.IO.limitedParallelism(1)` (**concurrence 1**) fermé en `AutoCloseable` ; **single-flight** `ConcurrentHashMap<Long, Deferred<…>>` ; **file bornée** (`maxQueue = 50`, au-delà ⇒ `Skipped` immédiat) ; exécute `refreshTaxonMedia(RefreshTaxonMediaCommand(taxonId, force = false, maxNewObservations = topUpTarget, fetchTarget = topUpTarget, fetchPages = 2))` — **jamais `force`** ; **disjoncteur** (3 `FAILED` consécutifs ⇒ ouvert `breakerCooldown` 60 s, ouvert ⇒ `Skipped` sans appel, un succès referme) ; toute exception capturée ⇒ `Failed` journalisé, **jamais propagée** ; `CancellationException` relancée. Test `MediaFillSchedulerTest.kt` : single-flight (10 demandes ⇒ **1** exécution), file pleine ⇒ `Skipped`, disjoncteur 3×60 s puis refermeture, **poursuite après annulation de l'appelant**, garde respectée (`force = false` vérifié), `enabled = false` ⇒ `Skipped` sans travail. *(plan §C.5 ; FR-008 ; US2 #1..#4)*

- [x] T340 [P] [US2] [api] **Lectures batch** : `observation/.../application/port/out/FindObservationPort.kt` — `findByTaxonIds(Collection<Long>)` (`ObservationRepository.findByTaxonIdIn`, **une** requête) et `findByIds(Collection<Long>)` (`findAllById`) ; implémentation dans `ObservationPersistenceAdapter.kt` (`withContextIO`, collection vide ⇒ `emptyList` sans SQL). Gate : `mvn -pl observation -am test -Dtest=ObservationPersistenceAdapterArrowContractTest`. *(plan §C.3 ; FR-005)*

- [x] T341 [P] [US2] [api] **Sélection pure des 3 observations** : `observation/.../domain/ObservationSelection.kt` (NOUVEAU) — `internal fun selectForDisplay(pinnedIds: List<Long>, cached: List<Observation>, limit: Int): List<Observation>` : **épinglées d'abord** (ordre fourni ; omises si autre taxon, absentes ou sans image réutilisable), puis cache par **`id` croissant** (stabilité), dédoublonnées, plafonnées à `limit`. Une observation ⇒ **une** image = la première `isReusableImage()` par id de média. Test `domain/ObservationSelectionTest.kt` (NOUVEAU) : épinglées prioritaires et dans l'ordre ; omission silencieuse (autre taxon / sans image) ; ordre stable par `id` ; plafond 3 ; `limit = 0`. *(plan §C.2 ; FR-005 ; US1 #3 ; US2 #5 ; C-A7)*

- [x] T342 [US2] [api] **Port publié, use case et statuts** :
  - `observation-api/.../ObservationApi.kt` — `GetObservationsForTaxaQuery(taxonIds: List<Long>, fetchableTaxonIds: Set<Long> = emptySet(), pinned: Map<Long, List<Long>> = emptyMap(), perTaxon: Int = 3)`, `ObservationsForTaxaRetrievedEvent(Map<Long, TaxonObservationsDto>)` (**une entrée par taxon demandé**), `getObservationsForTaxa` ; KDoc : lecture + remplissage **gardé**, contraste avec `getPreviewImagesForTaxa` (cache-only) et `getImagesForTaxon` (non gardé, inchangé).
  - `observation-api/.../ObservationDtos.kt` — `ObservationsAvailability { READY, PENDING, UNAVAILABLE }`, `TaxonObservationsDto(status, observations)`, `SpeciesObservationDtoOut(id, image, eventDate, eventTime?, countryCode?, locality?, institutionCode?)`, `SpeciesImageDtoOut(url, attributionText, licenseType, creator?, rightsHolder?)` ; tous `@Schema` (descriptions, `nullable`, exemples) ; **aucun `sourceUrl`**.
  - `observation/.../application/workflows/GetObservationsForTaxaUseCase.kt` (NOUVEAU) : lecture batch (cache + épinglées) → `selectForDisplay` ; `needFill = fetchable ∩ {taxon : sélection < topUpBelow}` **tronqué à `maxTaxaPerRequest` (10)**, l'excédent reste `PENDING` **sans ticket** ; `withTimeoutOrNull(waitBudget) { tickets.awaitAll() }` (l'expiration **n'annule pas** les `Deferred`, propriété du scheduler) ; relecture des seuls taxons dont le ticket est terminé ; statuts : sélection non vide ⇒ `READY` ; vide + ticket en vol (ou excédent) ⇒ `PENDING` ; sinon `UNAVAILABLE` (garde `SKIPPED_RECENT_ATTEMPT`/`NOTHING_AT_SOURCE`/`FAILED`, disjoncteur ouvert, taxon non remplissable, `enabled = false`).
  - `observation/.../application/mappers/ObservationMappers.kt` (NOUVEAU) : domaine → `SpeciesObservationDtoOut` (une image par observation, `eventTime` `HH:mm:ss`, jamais de nom de pays).
  - `adapter/out/module/LocalObservationApi.kt` + `config/ObservationApiConfig.kt` : enregistrement du port et du scheduler ; `arch/DependencyRuleTests.kt` : déclarer `adapter.out.async` (indépendant de `adapter.out.persistence` et `adapter.out.gbif`).
  - Tests `GetObservationsForTaxaUseCaseTest.kt` (NOUVEAU, fakes ports) : chaud ⇒ `READY` **sans** ticket ; remplissage dans le budget ⇒ `READY` avec les nouvelles observations ; budget dépassé ⇒ `PENDING` puis `READY` au 2ᵉ appel (cache-only) ; garde ⇒ `UNAVAILABLE` sans appel ; taxon hors `fetchable` ⇒ **jamais** de fill (`UNAVAILABLE`) ; > 10 taxons ⇒ excédent `PENDING` ; une entrée par taxon demandé ; taxon inconnu ⇒ `UNAVAILABLE` vide. Gate : `mvn -pl observation -am test`. *(plan §C.1/§C.4 ; FR-005/FR-006/FR-007/FR-008 ; US1 #3..#6 ; US2 #1..#5 ; C-A1/C-A4)*

- [x] T343 [api] **GATE LOT C + commit** : `mvn -pl observation -am test` **et** `mvn -pl feed -am test` (non-régression du contrat de module) verts, puis commit `feat(observation): fill missing taxon media on demand through a paced scheduler` (T336–T342). *(plan §Gates 1, §Stratégie 4)*

**Checkpoint** : 3 observations par espèce servies, complétées à la demande ; 1 appel GBIF par taxon et par 30 j ; jamais d'id non enregistré vers GBIF ; budget 4 s tenu puis `PENDING` sans annulation.

---

## Phase 7: B + G — Endpoint dédié, route publique, OpenAPI + SDK 0.6.0 (US1, Priority P1) 🎯

**Goal** : `GET /api/v1/quizzes/{id}/detail` renvoie un quiz enrichi, **public** mais **borné**, sans révéler l'invisible ; OpenAPI et SDK partent **dans le même commit** que le test web.

> ⚠️ **Un seul commit** : la route `permitAll`, le scoping, `QuizDetailTest`, la régénération OpenAPI et le snapshot de `QuizContractDriftTest` sont **inséparables** (la route ne s'ouvre jamais avant d'être bornée ; le drift test est rouge tant que le snapshot n'est pas régénéré).

- [x] T344 [US1] [api] **Contrat `quiz-api`** : `quiz-api/.../application/port/in/QuizApi.kt` — `GetQuizDetailQuery(quizId, callerId: String?)`, `QuizDetailRetrievedEvent(detail)`, `suspend fun getQuizDetail(...)` ; `QuizDtos.kt` — `QuizDetailDtoOut(id, name, type: QuizType, visibility: String, authorName: String?, createdAt, species: List<QuizDetailSpeciesDtoOut>)` et `QuizDetailSpeciesDtoOut(taxonId, scientificName?, vernacularName?, observationsStatus: ObservationsAvailability, observations: List<SpeciesObservationDtoOut>)`. Tous annotés `@Schema` ; **pas** de `sourceUrl`, **pas** d'ids `author`/`assignedTo`. Gate : `mvn -pl quiz-api -am test` (compilation). *(plan §B.1 ; FR-003/FR-004 ; D6)*

- [x] T345 [US1] [api] **`GetQuizDetailUseCase` et mappers** : `quiz/.../application/workflows/GetQuizDetailUseCase.kt` (NOUVEAU, `useCase { … }` comme `GetQuizUseCase`, décoration hors workflow comme `SearchQuizzesUseCase`) —
  1. `findQuizPort.findById` ⇒ absent ⇒ 404 ;
  2. `friendIdsNeededFor` puis `isReadableBy` ⇒ 404 (erreurs **bloquantes** : chargement, amis) ;
  3. `taxonApi.getTaxaWithIds(distinct taxonIds)` ⇒ noms ; **`fetchableTaxonIds` = clés réellement renvoyées** ; échec du port ⇒ noms `null` **et `fetchableTaxonIds = ∅`** (fermé par défaut, FR-007) ;
  4. `userProfileApi.getUsernames` **seulement** pour `UserRegisteredQuiz` (best-effort) ;
  5. `observationApi.getObservationsForTaxa(GetObservationsForTaxaQuery(taxonIds, fetchableTaxonIds, pinned = espèces→observationIds, perTaxon = 3))` ; échec ⇒ tout `UNAVAILABLE` ;
  6. `application/mappers/QuizDetailMappers.kt` (NOUVEAU) : espèces dans l'ordre du quiz, statut préservé, `authorName` seulement si connu.
  `config/QuizApiConfig.kt` câble `taxonApi`/`userProfileApi`/`observationApi` (déjà présents pour la recherche) ; `LocalQuizApi` relaie. Tests `GetQuizDetailUseCaseTest.kt` (NOUVEAU) : 404 identique inconnu/invisible ; amis résolus seulement pour un `FRIEND` d'un autre auteur ; échec amis ⇒ **erreur** (5xx) ; taxon KO ⇒ noms `null` **et** `fetchable = ∅` ; observation KO ⇒ `UNAVAILABLE` ; auteur seulement USER_REGISTERED (éditorial ⇒ `null`) ; ordre des espèces = ordre du quiz. Gate : `mvn -pl quiz -am test -Dtest=GetQuizDetailUseCaseTest`. *(plan §B.3 ; FR-003/FR-007/FR-015 ; US1 #6/#7 ; C-A4)*

- [x] T346 [US1] [api] **Route et ouverture publique** : `quiz/.../adapter/in/web/V1QuizPaths.kt` — `GET_QUIZ_DETAIL = "$V1/quizzes/{id}/detail"` (segment littéral déclaré, il prime sur `{id}`) ; `adapter/in/web/api/v1/QuizController.kt` — `getDetail(@CurrentUser user: AuthenticatedUser?, @PathVariable id)`, `operationId = "getQuizDetail"`, `@ApiResponse` 200 / 404 (« unknown **or not visible** ») / 5xx (erreur applicative, ex. résolution des amis) ; `server/.../config/SecurityConfig.kt` — `.requestMatchers(HttpMethod.GET, "/api/v1/quizzes/*/detail").permitAll()` **avant** `/api/**`, et **réécriture du commentaire l. 41** (« bounded since EXP-04 ; still auth-only: no consumer needs it anonymously, the detail endpoint is the public read »). Gate : `mvn -pl quiz -am -DskipTests compile` + `mvn -pl server -am -DskipTests compile`. *(plan §B.2/§A.4 ; FR-003 ; US1 #1/#2 ; #157 checklist « route jamais ouverte avant d'être bornée »)*

- [x] T347 [US1] [api] **`QuizDetailTest` — volet détail** (étend T325) : anonyme sur `GLOBAL` ⇒ **200** enrichi ; `PRIVATE`/`UNLISTED` d'un tiers, `SYSTEM_GENERATED` d'un autre destinataire, `FRIEND` d'un non-ami ⇒ **404** (même corps que l'inconnu) ; auteur, ami avant/après acceptation, destinataire ⇒ 200 ; forme du DTO : `observationsStatus` à 3 valeurs, **≤ 3** observations par espèce, **pas de `sourceUrl`**, **pas d'ids** d'auteur/destinataire, `countryCode` seul ; **échec de décoration** (faux ports taxon/observation en erreur) ⇒ **200** avec décoration manquante ; échec de résolution des amis ⇒ **5xx** ; **GBIF stubbé** (bean de test du port, `@Primary` ou profil) : espèce froide ⇒ `READY` (dans le budget) **ou** `PENDING` puis `READY` au 2ᵉ appel, **taxon non enregistré ⇒ 0 appel GBIF**. Gate : `mvn -pl server -am test -Dtest=QuizDetailTest`. *(plan §H ; FR-003/FR-004/FR-005/FR-007/FR-015 ; US1 #1..#8 ; US2 #1)*

- [x] T348 [US1] [api] **OpenAPI + SDK 0.6.0 solidaires** — baseline d'abord : sur `main` (worktree propre), `mvn -DskipTests install`, API sur le port attendu par `generate.sh`, `sdk/scripts/generate.sh` ⇒ **diff vide** (valide l'outillage ; leçon EXP-02B : nettoyer `sdk/build/openapi-gen`). Puis sur la branche : `git status --porcelain sdk/` **vide**, `mvn -DskipTests install`, API relancée, `sdk/scripts/generate.sh`. **Diff attendu et rien d'autre** : opération `getQuizDetail` (sans paramètre), modèles `QuizDetailDtoOut`, `QuizDetailSpeciesDtoOut`, `ObservationsAvailability`, `SpeciesObservationDtoOut`, `SpeciesImageDtoOut`, description/404 de `getQuiz` ; **aucun modèle existant modifié** ; `servers[0].url` et `ApiClient.BASE_URL` restaurés. Dans **le même commit** : `QuizContractDriftTest` — snapshot régénéré + assertions `getQuizDetail` **sans paramètre**, `observationsStatus` à **3** valeurs, **absence de `sourceUrl`** ; `sdk/README.md` — section « Version 0.6.0 — additive (EXP-04) », avertissement « **non publié**, différé jusqu'à la mise en production ». **Aucun bump manuel** de `sdk/build.gradle.kts` (il reste `0.5.0` ; `release.sh minor` produira `0.6.0` le jour de la publication — précédent EXP-05, où le mobile déclarait `0.5.0` face à un artefact `0.4.0` substitué par `includeBuild`) ; **aucun** `release.sh`. Gate : `./gradlew build` dans `sdk/` ; `SKIP_FETCH=1 ./scripts/generate.sh && git diff --exit-code src specs` ⇒ **exit 0** après commit. *(plan §G.1..§G.4 ; FR-014 ; US4 indirect ; D10)*

- [x] T349 [api] **GATE LOT B+G + commit** : `mvn -pl quiz -am test`, `mvn -pl server -am test`, `mvn -pl feed -am test` **verts**, puis **un seul** commit `feat(quiz): add the quiz detail endpoint` (T344–T348 : contrat, use case, route, `SecurityConfig`, `QuizDetailTest`, snapshot OpenAPI, SDK, drift test, README). *(plan §Gates 1, §Stratégie 5)*

**Checkpoint** : le détail est public, borné et prouvé en web ; l'OpenAPI et le SDK sont byte-cohérents ; la route n'a été ouverte que dans le commit qui la borne.

---

## Phase 8: F.2-5 — Backfill d'occurrence et clôture (US3)

**Goal** : les 390 observations existantes reçoivent leurs nouveaux champs en **une** exécution `--force`, idempotente, mesurée avant/après ; les compteurs `./enrich status` rendent l'état visible.

- [x] T350 [US3] [api] **Refresh C/D** : `observation/.../application/workflows/RefreshTaxonMediaUseCase.kt` — `applyRefresh` compare `old` et `incoming` sur les **4** champs (`eventTime`, `locality`, `institutionCode`, `sourceUrl`) ; si différents ⇒ `refreshAll(old.withMedia(merged).withOccurrenceDetail(incoming))` ; **non-dégradation** : une valeur connue n'est jamais effacée par un `null` frais (même règle que les licences) ; `TaxonMediaRefreshedEvent.occurrencesDetailUpdated` (défaut `0`) et sortie CLI mise à jour. Tests `RefreshTaxonMediaUseCaseTest.kt` : mise à jour des 4 champs, non-dégradation, idempotence (2ᵉ passe ⇒ `0`), compteur, garde toujours appliquée. *(plan §F.2 ; FR-009/FR-012)*

- [x] T351 [US3] [api] **Cibles et compteurs CLI** : `server/.../enrich/EnrichmentTargets.kt` — `mediaTargets()` = A ∪ C ∪ **D** (observation dont `event_time`, `locality`, `institution_code`, `source_url` sont **tous** `NULL`), ordre `taxon_id` ; `status()` gagne `observations_without_detail` et `observations_without_displayable_media` ; `EnrichCommand.kt` affiche les nouveaux compteurs. `EnrichCliTest.kt` étendu : cible D sélectionnée, compteurs exacts, idempotence (`down`/`up` si le test en a). KDoc de `observations_without_detail` : une observation réellement sparse reste tous-NULL et **ne peut pas** atteindre 0 (note A-6). *(plan §F.3 ; FR-011/FR-012 ; A-6)*

- [x] T352 [US3] [api] **Exécution unique du backfill (dev)** : base de dev migrée ⇒ `./enrich status` (**avant**, noter les compteurs) ⇒ `./enrich media --force` (≈ 39 taxons × ≤ 3 appels × 350 ms) ⇒ `./enrich status` (**après**) ⇒ **rejouer** `./enrich media --force` et constater **0 réécriture** (idempotence). Contrôles SQL : `select count(*) filter (where event_time is not null), … from observation` ; `select count(*) from observation_media where license_type = 'ALL_RIGHTS_RESERVED'` (⇒ `id 201` seule) ; `\d observation` **sans** `country`. Consigner chiffres et durée dans `tasks.md` (§Implémentation, en implement) et les reporter en T354. **Ne pas** committer de données. *(plan §F.4 ; FR-012 ; US3 #3)*

- [x] T353 [api] **GATE LOT backfill + commit** : `mvn -pl observation -am test`, `mvn -pl server -am test -Dtest=EnrichCliTest` verts, puis commit `feat(enrich): backfill occurrence details` (T350–T352). ⚠️ Le commit **n'embarque pas** les chiffres du backfill dans `docs/` (commit suivant). *(plan §Gates 1, §Stratégie 6)*

**Checkpoint** : `./enrich status` expose la complétude ; une seule passe `--force` a rempli les nouvelles colonnes ; la ré-exécution est idempotente ; `id 201` reste la seule observation sans média réutilisable.

---

## Phase 9: Docs, flow-backs, gates transverses et clôture

- [x] T354 [api] **Documentation et flow-backs** (commit `docs(exp-04): document the quiz detail endpoint and occurrence fields`) :
  - `docs/roles-and-permissions.md` — nouvelle section « Quiz detail » : `GET /api/v1/quizzes/{id}` (**auth-only**, borné, 404 si invisible) et `GET /api/v1/quizzes/{id}/detail` (**public** `permitAll`, groupe de visibilité `GLOBAL` ∪ propres ∪ `FRIEND` des amis, `SYSTEM_GENERATED` à son destinataire, `UNLISTED`/`PRIVATE` d'un tiers ⇒ 404), **différence assumée avec la règle du like** (renvoi à C-A5) ; erreur applicative ⇒ 5xx.
  - `docs/enrichment.md` — chantier **D** (champs d'occurrence), **read-through du détail** (limiteur 350 ms, scheduler ≤ 10/50, single-flight, disjoncteur, propriétés `observation.enrichment.detail.*`, `enabled=false`), tableau **avant/après** du backfill (motif 2026-11-30), sémantique des compteurs dont `observations_without_detail` (A-6) et `observations_without_displayable_media` (= 1, `id 201`, non nettoyée automatiquement).
  - `docs/liquibase-notes.md` — `observation-3` / `observation-4` : DDL, rollbacks, **ordre de déploiement** (l'API précédente écrit `country` : déployer le nouveau code **avec** la migration ; rollback = `rollbackCount 1` **puis** redéploiement de l'ancien code) et valeurs `country` non restaurées.
  - Flow-backs amont : `specs/EXP-02A-rechercher-quiz/spec.md` l. 221 (« dette EXP-04 » **éteinte**), `specs/EXP-05-quiz-favoris/spec.md` § Hors périmètre (« détail **livré** »).
  - `sdk/README.md` : vérifier la section 0.6.0 (déjà posée en T348).
  *(plan §Flow-back ; FR-002/FR-012/FR-014 ; checklist §5)*

- [x] T355 [api] **Gates transverses et vérification manuelle** : `mvn clean test` complet depuis `api/` (**`clean` obligatoire** ; si une gate paraît trop rapide, relancer avec `rtk bypass`) ; `mvn -pl feed -am test` ; ArchUnit `DependencyRuleTests` verts dans les modules touchés (nouveau paquet `observation.adapter.out.async` déclaré) et `quiz` n'importe **aucune** implémentation d'`observation`/`taxon`/`user` ; `./gradlew test` dans `gbif-api-kotlin-sdk/` ; `./gradlew build` dans `sdk/` ; `git diff --stat main..HEAD` **sans** fichier `.specify/` ; **vérifications manuelles** : `curl` du détail anonyme sur un quiz `GLOBAL` froid (statuts, ≤ 3 images, temps ≤ ~5 s) et sur un `PRIVATE` ⇒ 404 ; `EXPLAIN` de `findByTaxonIdIn` avec `idx_observation_taxon_id` (consigner dans `tasks.md` §Implémentation) ; `./enrich status` avant/après déjà consigné (T352). *(plan §Gates 2..4 ; FR-008/FR-010)*

- [x] T356 [api] **Clôture** : cocher `checklists/requirements.md` (sections à cocher en implement) ; consigner dans `tasks.md` (§Implémentation) : commits et SHAs, chiffres réels des gates, diff SDK, `EXPLAIN`, chiffres du backfill, **statut de T328** (publié / bloqué et pourquoi), écarts éventuels ; rappeler les **conditions de merge** (aucune sans accord du lead, gates vertes, `/speckit.analyze` sans divergence critique/élevée) et l'**ordre de déploiement inter-dépôts** : merge api ⇒ SDK GBIF 0.2.0 publié (T328) ⇒ API EXP-04 déployée **avec** la migration ⇒ régénération SDK api 0.6.0 consommée par le mobile ⇒ publication **0.6.0 différée**. Rollback code : revert (endpoint additif) ; schéma : `rollbackCount 2` **puis** ancien code ; un SDK publié ne se dépublie pas (0.6.0 non publié ici). *(plan §Rollback, §Ordre d'exécution ; constitution)*

**Checkpoint final** : `mvn clean test` vert, backfill mesuré, docs à jour, flow-backs consignés, SDK 0.6.0 régénéré mais **non publié**, point de contrôle T328 tranché (fait ou bloqué et consigné).

---

## Dependencies & Execution Order

- **Phase 1 (T320)** immédiate.
- **Phase 2 (T321–T326)** en premier et **livrable seule** : c'est un resserrage de sécurité sans contrat nouveau. T321 ∥ T322 ; T323 après T321+T322 ; T324 après T323 ; T325 après T323 ; T326 en clôture de phase.
- **Phase 3 (T327–T328)** : T327 après T326 (l'arbre api doit être propre) ; **T328 est un arrêt** (carte sécurisée du lead). Les phases suivantes **ne dépendent pas** de la publication : elles compilent via `mavenLocal` posé par T327.
- **Phase 4 (T329–T333)** après T327 : T329 → T330 → T331 → T332 (même module, cascade) ; T333 en clôture.
- **Phase 5 (T334–T335)** après T333 (`refreshAll` doit porter les nouveaux champs).
- **Phase 6 (T336–T343)** après T335, dans l'ordre **limiteur → propriétés → commande/pagination → scheduler → lectures batch → sélection → port** : T336 → T337 ∥ T338 → T339 → T340 ∥ T341 → T342 → T343. Le scheduler (T339) exige le limiteur (T336) et `fetchTarget` (T338) ; T342 exige T339, T340, T341.
- **Phase 7 (T344–T349)** après T343 : T344 → T345 → T346 → T347 → T348 → T349. **T344–T349 = un seul commit** : la route ne s'ouvre jamais avant d'être bornée et le snapshot OpenAPI part avec le drift test.
- **Phase 8 (T350–T353)** après T349 : T350 → T351 → T352 (exige la migration T329 appliquée en dev) → T353.
- **Phase 9 (T354–T356)** : T354 après T352 (chiffres disponibles) ; T355 après T354 ; T356 en clôture, après revue du lead.
- **Couplage mobile** : `[miroir mobile T365–T372]` le mobile ne compile qu'après **T348** (SDK 0.6.0 produit dans `sdk/`, consommé via `includeBuild`) ; sa validation finale exige une **API EXP-04 déployée** (T356 §ordre) ; le SDK GBIF 0.2.0 (T328) n'a **aucun** impact mobile.

## Implementation Strategy

- **MVP First** : la phase A (T321–T326) est livrable seule et ferme une fuite de données — elle ne touche ni contrat ni schéma. La phase 3 (PLANT-59) est indépendante du détail ; la phase 6 (read-through) est indépendante de la route ; la phase 7 assemble.
- **Incremental Delivery** : chaque phase laisse ses gates ciblées vertes, avec **un commit par lot** (`git add` par chemins explicites, jamais `.specify/presets/`, `.specify/workflows/.cache/`). Aucun commit sans gate verte.
- **Ordre non négociable** : fuite d'abord (§A) ; route publique **dans le commit** qui la borne ; code + migration de `country` déployés ensemble.
- **Publications hors tâches** : SDK GBIF 0.2.0 = **arrêt T328** (token sur carte sécurisée) ; SDK api 0.6.0 = go explicite ultérieur (`release.sh minor`, aucun bump manuel ici) ; merge/push = décision du lead à la gate 3.

## Notes

- **Aucune tâche pour le favori** (US4 / PLANT-46.2) : décision EXP-05 Q6=A, pas d'`isLiked` dans `QuizDetailDtoOut`, aucun endpoint nouveau — traçabilité portée par la spec mobile.
- **`GET /quizzes/{id}` conservé** (C-A2) : borné, auth-only, non déprécié, forme 200 inchangée. La dépréciation éventuelle est une décision de contrat ultérieure.
- **`top-up-below = 1`** (C-A6) : une espèce avec 1-2 médias en cache en affiche 1-2 (« **jusqu'à 3** images par espèce ») ; passer à 3 est un simple réglage de propriété, sans code.
- **`id 201`** : conservée telle quelle (aucune FK ne la protège d'un nettoyage ; le compteur la rend visible, le nettoyage n'est pas décidé).
- **Cible D de FR-012** : une observation réellement sparse reste tous-NULL après un rafraîchissement réussi ; `observations_without_detail` ne peut pas atteindre 0 (A-6) — documenté en T354, sans impact tant qu'il n'y a qu'une exécution `--force`.
- **SDK api** : `sdk/build.gradle.kts` reste `0.5.0` cette tranche (plan §G.4) ; le mobile déclarera `0.6.0` et sera substitué par `includeBuild` (précédent EXP-05 : `0.5.0` déclaré, `0.4.0` réel). `release.sh` lira `0.5.0` et produira `0.6.0` le jour de la publication.
- **Réserves de forme non bloquantes** (checklist) : A-5 (formulation « ordre par `id` » vs épinglées d'abord — le code suit FR-005/T341), A-7 (pas de `SC-xxx`), A-8 (`plan.md` l. 3 dit encore « PROPOSÉ » — **non corrigé** dans cette phase, l'instruction n'autorise que `tasks.md` ; à corriger en implement ou à la gate 3).
- `implement` ne démarre qu'après validation de ces tâches et `/speckit.analyze` sans divergence critique/élevée.

## Implémentation (branche `feat/exp-04-detail-quiz`, 2026-12-09)

Branche locale créée depuis `main@8c3c838`, **non mergée, non poussée** (gate 3 = revue utilisateur). `.specify/presets/` et `.specify/workflows/.cache/` jamais indexés. Session interrompue une fois par le quota du fournisseur (reprise sans perte depuis l'état réel des dépôts).

### Commits

| Sha | Message | Tâches |
|---|---|---|
| `1e1274c` | `docs(exp-04): add quiz detail spec, plan, tasks and checklist` | T320 (+ statut de `plan.md` passé à « validé gate 2, en implémentation ») |
| `eb60bd2` | `fix(quiz): bound quiz reads by visibility` | T321–T326 |
| `062df38` | `feat(observation): store occurrence time, locality, institution and source url` | T327 (côté api : `pom.xml` GBIF 0.2.0), T329–T333 |
| `bb80fcf` | `feat(observation): guard observations without displayable media` | T334–T335 |
| `3b62b23` | `feat(observation): fill missing taxon media on demand through a paced scheduler` | T336–T343 |
| `66756f4` | `feat(quiz): add the quiz detail endpoint` | T344–T349 (route, `SecurityConfig`, `QuizDetailTest`, OpenAPI + SDK 0.6.0, drift test, README SDK : **un seul commit**) |
| `a3450b2` | `feat(enrich): backfill occurrence details` | T350–T351 (+ cible A limitée aux taxons enregistrés, voir Écarts) |
| `490603c` | `docs(exp-04): document the quiz detail endpoint and occurrence fields` | T354 |
| (ce commit) | `docs(exp-04): record the api implementation` | T352, T355, T356 |

Dépôt frère `gbif-api-kotlin-sdk`, branche locale `feat/occurrence-detail-fields` : `0fce052 feat(occurrence): expose event time, locality, institution and occurrence id` (T327). **Non poussée.**

### Gates (commandes et chiffres réels)

| Commande | Résultat |
|---|---|
| Baseline `mvn -q -pl quiz,observation,server -am test` | vert, 454 tests (lancée alors que les premiers fichiers du lot A existaient déjà) |
| Lot A : `mvn -pl quiz,feed -am test` + `QuizDetailTest`/`QuizLikeTest` | quiz 146, feed 10, `QuizDetailTest` 4, `QuizLikeTest` 8 — 0 échec |
| Lot E : `mvn -pl server -am test` | 474, 0 échec (observation 61) |
| Lot F.1 : idem | observation 65, 0 échec |
| Lot C : idem | 506, 0 échec (observation 93) |
| Lot B+G : idem | 519, 0 échec (quiz 157, `QuizDetailTest` 6) |
| Lot F.2 : idem | 524, 0 échec ; puis `EnrichCliTest` 8/8 après la restriction de la cible A |
| **Final `mvn clean test`** (worktree détaché sur `490603c`) | **525 tests, 0 échec, BUILD SUCCESS** — common 34, user-api 5, user 75, taxon-api 2, taxon 57, observation-api 2, observation 96, quiz-api 2, quiz 157, feed-api 2, feed 10, server 83 |
| ArchUnit `DependencyRuleTests` | verts ; `observation` déclare `out.async` |
| `./gradlew build` (`sdk/`) | succès |
| `SKIP_FETCH=1 ./scripts/generate.sh && git diff --exit-code src specs` | exit **0** |
| `gbif-api-kotlin-sdk` `./gradlew allTests` (seule cible de test : JVM ; `test` n'existe pas dans ce projet KMP) | 6 tests, 0 échec (dont `OccurrenceDeserializationTest` 3) |

Les gates du lot ont tourné avec `-am test` sans `clean` sur `server` (sauf le final, en worktree) : une API de dev de l'utilisateur tournait depuis 14:25 sur `:8081` à partir de `server/target/classes` de ce checkout (devtools). Voir Écarts.

### OpenAPI / SDK 0.6.0

- Baseline `main@8c3c838` (worktree, `:8083`) : `generate.sh` ⇒ seuls `servers[0].url` et `ApiClient.BASE_URL` diffèrent (port) ⇒ **diff vide**.
- Branche (`:8084`, URL restaurées à `:8080`) : `getQuizDetail` (paramètre `id` seul), modèles `QuizDetailDtoOut`, `QuizDetailSpeciesDtoOut`, `SpeciesObservationDtoOut`, `SpeciesImageDtoOut` ; description et 404 de `getQuiz`. **Aucun modèle existant modifié.** L'énumération `ObservationsAvailability` est générée **en ligne** (`QuizDetailSpeciesDtoOut.ObservationsStatus`, défaut `UNKNOWN_DEFAULT_OPEN_API`) et non comme modèle séparé.
- `sdk/build.gradle.kts` reste à `0.5.0` ; le README documente 0.6.0, **non publié**.

### Backfill (T352) et vérifications manuelles (T355)

Exécuté sur **`plantaludum_exp04`, copie `pg_dump` de la base de dev**, et non sur `plantaludum` : l'API de l'utilisateur (`:8081`, code précédent) écrit encore `country` et aurait échoué après `observation-4`. Chiffres dans `docs/enrichment.md` § Backfill of 2026-12-09 : `observations_without_detail` 390 → 2, 40 cibles `REFRESHED` en 37 s, 0 échec, seconde passe : 2 cibles `UP_TO_DATE`, aucune réécriture. `observation_media` : `id 201` reste la seule observation sans image affichable.

| Vérification | Résultat |
|---|---|
| `curl …/quizzes/0e6ed69b…/detail` anonyme, *Lotus corniculatus* rendu froid | 200 en 1,8 s, *Lotus* `READY` avec 3 observations (remplissage GBIF dans le budget) |
| même appel à chaud | 200 en 0,12 s |
| détail anonyme d'un `PRIVATE` / id inconnu | 404 / 404 `QUIZ_NOT_FOUND` |
| `GET /quizzes/{id}` anonyme | 401 |
| forme | aucune clé `sourceUrl`, `author`, `assignedTo` ; `countryCode`, `eventTime` `HH:mm:ss`, `locality`, `institutionCode` présents |
| `EXPLAIN` `observation WHERE taxon_id IN (…)` | seq scan à 400 lignes (0,05 ms) ; `idx_observation_taxon_id` utilisé dès que le seq scan est désactivé — consigné dans `docs/liquibase-notes.md` |

### Point de contrôle T328 — SDK GBIF 0.2.0

**Prêt, en attente du lead.** Commit `0fce052` sur la branche locale `feat/occurrence-detail-fields` du dépôt `gbif-api-kotlin-sdk` ; artefact `0.2.0` dans `~/.m2` (`publishToMavenLocal -PreleaseVersion=0.2.0`) ; **rien poussé, rien publié**. `build.gradle.kts` reste à `0.1.2` exprès : `release.sh minor` produira `0.2.0` (un bump manuel aurait donné `0.3.0`). Mode opératoire : fusionner la branche sur `main` du dépôt SDK, puis `./scripts/release.sh minor` avec le jeton `write:packages`. Tant que ce n'est pas fait, la CI api ne trouve pas `gbif-api-kotlin-sdk-jvm:0.2.0`.

### Écarts par rapport aux tâches

- **T327** : les six champs sont ajoutés par `scripts/fix_specs.py` (`OCCURRENCE_EXTRA_PROPERTIES`) et non dans `specs/occurrence.json`, pour qu'un rafraîchissement des specs depuis GBIF ne les perde pas. `stateProvince` existait déjà dans la spec ; cinq champs ont été ajoutés. La régénération a aussi modifié `SearchingOccurrencesApi.kt` (dérive du générateur, sans rapport : `mediaType` passait en `List<MediaType>`) : ce fichier a été restauré pour garder le diff limité à `Occurrence`.
- **T334** : la garde rejette tout lot entrant ; `RefreshTaxonMediaUseCase` n'applique pas une réécriture de médias qui ne laisserait aucune image affichable (la ligne existante reste) et ne réécrit pas le détail d'une ligne déjà sans image affichable (cas `id 201`).
- **T336** : le limiteur est câblé dans `ObservationApiConfig` (bean `PacedGbifOccurrenceClient`, injecté par type concret), pas dans `GbifClientConfig` : les propriétés vivent dans `config` et `adapter` ne doit pas en dépendre. Temps injecté (`now`/`pause`) au lieu de `kotlinx-coroutines-test`, absent du dépôt.
- **T339** : `fetchPages = 2` fixé dans la config (deux pages de `top-up-target`).
- **T345** : `GetQuizDetailUseCase` réutilise `GetQuizUseCase` pour charger et autoriser : une seule règle de lecture et un seul 404 pour les deux endpoints.
- **T346** : `@ApiResponse(500)` (le contrat parlait de « 5xx »).
- **T351 (ajout)** : la cible A de `./enrich media` ne sélectionne plus que des **taxons enregistrés**. Une première passe `--force` sur la copie a mis en cache 10 observations pour chacun des ids factices 1 à 4 (règnes entiers chez GBIF) ; la copie a été jetée et la mesure refaite. Comportement préexistant de la CLI, corrigé avec un test.
- **T352** : sur une copie de la base (voir plus haut). Pour la base de dev : arrêter l'API `:8081`, `mvn -N liquibase:update`, déployer le code EXP-04, rejouer `./enrich status && ./enrich media --force && ./enrich status`.
- **Instance de dev de l'utilisateur** (`mvn -pl server spring-boot:run`, `:8081`, depuis 14:25) : les installs `~/.m2` des lots A et E (`quiz`, `observation`, dépendances) et la recompilation de `server/target/classes` ont touché son classpath ; elle a pu redémarrer (devtools) sur un mélange de versions. Aucun `clean` de `server` ensuite ; la régénération OpenAPI et le test final ont tourné dans des worktrees. **À redémarrer après la revue.**

### Ordre de déploiement (rappel, non exécuté)

Merge api ⇒ publication SDK GBIF 0.2.0 (T328, lead) ⇒ arrêt de l'API, `observation-3`/`-4`, déploiement EXP-04 ⇒ `./enrich media --force` unique ⇒ app mobile (SDK 0.6.0 via `includeBuild`, publication différée). Rollback : revert du code ; schéma `rollbackCount 2` **puis** ancien code (valeurs `country` perdues).
