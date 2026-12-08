# Tasks: EXP-02C — Tranche API « Recherche de quiz par nom d'auteur : miroir `user_profile` synchronisé + `includeAuthor` »

**Input**: Design documents from `specs/EXP-02C-rechercher-quiz-par-auteur/`

**Prerequisites**: `spec.md` (Approved, décisions gate 1 du 2026-12-06), `plan.md` (gate 2 **approuvée le 2026-12-07**, amendements intégrés : badge `BadgeCheck` côté mobile, guide de sync §K / FR-013), `checklists/requirements.md` (couverture vérifiée ; K-5 = flow-backs à exécuter en clôture)

**Feature**: tranche `api` de EXP-02C (Linear **PLANT-52**, parent **PLANT-50**). Ordre imposé : **spike T0 → tranche `user` (miroir + `FullTextSearch` + contrat `UserProfileApi` + voie JWT + seeders) → tranche `quiz`/`feed` (recherche combinée titre OU auteur, `includeAuthor`/`authorName`) → voie 2 (client admin, rattrapage 15 s, réconciliation 6 h, scheduler) → seeder quiz → gates → régénération SDK 0.4.0 → flow-back**. C'est l'ordre du plan §Ordre d'exécution (0..7) ; aucun écart admis sans flow-back.

**Tests**: inclus (constitution : unitaires, intégration Testcontainers, ArchUnit ; gates par lot puis `mvn clean test` complet — leçon EXP-02A : `clean` exigé, cache `kotlin-ic` trompeur).

**Repo tag**: chaque tâche porte `[api]` ; les tâches mobiles (T230–T242) vivent dans `mobile/specs/004-rechercher-quiz-par-auteur/tasks.md`. Les préoccupations miroir entre dépôts (consommation SDK 0.4.0, flow-back 002/003/001, retour Figma) sont signalées `[miroir mobile T230–T242]`.

**Numérotation** : bloc EXP-02C — dernier bloc utilisé **EXP-02B T160–T196** (api T160–T178, mobile T180–T196) ; **T197–T199 et T225–T229 sont libres** (vérifié : `grep -rhoE 'T2[0-9]{2}' api/specs mobile/specs` ne renvoie rien avant cette tranche). Cette tranche occupe **T200–T224** côté `api` et **T230–T242** côté `mobile`.

**Publication SDK : HORS TÂCHES.** La régénération est la tâche **T223** ; le tag `sdk-v0.4.0`, le `git push` et la GitHub Release exigent un **go explicite de l'utilisateur** et sont décrits en fin de fichier (§Publication — préparée, non exécutée), sans case à cocher.

## Format: `[ID] [P?] [Story?] [api] Description`

- **[P]**: parallélisable (fichiers différents, pas de dépendance bloquante)
- **[Story]**: US-api1 (recherche par nom d'auteur), US-api2 (paramètre `includeAuthor`/`authorName`), US-api3 (parité Keycloak / miroir), US4 (officiel sans nom, généré absent), US-api4 (contrat OpenAPI/SDK), US-T (seeders démo, story technique interne)
- **Chemins** : relatifs à `api/`

---

## Phase 0: Setup + spike T0 (bloquant)

**Goal** : branche et baseline vertes, et comportement **réel** des API d'événements Keycloak 26.0.1 connu avant d'écrire la voie 2 et le guide §K.

- [x] T200 [api] Préalable de tranche : créer `feat/exp-02c-rechercher-quiz-par-auteur` depuis `main` ; vérifier l'arbre (`.specify/presets/`, `.specify/workflows/.cache/`, `specs/EXP-02C-…` non trackés = état attendu, cf. spec §État des lieux) ; committer le dossier `specs/EXP-02C-rechercher-quiz-par-auteur/` **par chemins explicites** ; établir la baseline `mvn -q -pl user,quiz,feed -am test`. **Consigner sans les toucher** les deux commits de bump locaux `fe600ae`/`0e44766` (non poussés, `sdk/build.gradle.kts` déjà à 0.4.0). Gate : baseline **BUILD SUCCESS, 0 échec** ; `git log --oneline origin/main..main` consigné. *(plan §Stratégie de branches et commits, §Ordre 0 ; C13)*
- [x] T201 [api] **Spike T0 — Keycloak 26.0.1 (dev, `dev/docker-compose.yaml`, `http://localhost:8095`)** : déterminer (1) le format accepté par `dateFrom` sur `/admin/realms/plantaludum/admin-events` — date `yyyy-MM-dd` seule vs epoch ms ; si jour seul ⇒ filtrage client sur `time` (epoch ms) ; (2) la pagination (`first`/`max`, `max` plafonné ?) ; (3) la forme réelle des entrées `admin-events` (`resourcePath`, `operationType`, `time`) et `events` (`type` `UPDATE_PROFILE`/`DELETE_ACCOUNT`) ; (4) les **libellés de console** exacts (Realm settings → Events → *User events settings* / *Admin events settings*) pour le guide §K. Commandes minimales : jeton `admin-cli`, puis `…/admin-events?first=0&max=10`, `…/events?type=UPDATE_PROFILE&first=0&max=10`, `…/admin-events?dateFrom=<testé>&max=1`, `…/users?first=0&max=1`. Livrable : section **« Spike T0 »** ajoutée à ce fichier en implement (aucun nouveau fichier de spec). Gate : **200 + tableau JSON** pour chaque appel ; constat du format `dateFrom` écrit noir sur blanc. *(plan §B « Spike T0 », §K ; FR-003/FR-013)*

**Checkpoint** : baseline verte ; le design « indices → relecture d'état » est confirmé insensible au format d'événement, et le guide §K dispose de ses libellés vérifiés.

---

## Phase 1: A + contrat + voie JWT + seeders `user` (US-api3, priorité P1) 🎯

**Goal** : le miroir existe, il est lisible de l'extérieur par un contrat, il s'écrit dès la première requête authentifiée, et la démo dev a des auteurs nommés.

- [x] T202 [US-api1] [api] **`FullTextSearch` — source unique de la tokenisation** : `common/src/main/kotlin/org/plantaludum/common/persistence/FullTextSearch.kt` (fonction produisant le SQL `tsquery` par `regexp_matches(lower(plantaludum_unaccent(:term)), '[[:alnum:]]+', 'g')` + `string_agg(token || ':*', ' & ')`), **refactor neutre** de `quiz/…/adapter/out/persistence/QuizPersistenceAdapter.kt` (l. 129-146, construction du `tsQuery`) pour l'appeler ; KDoc « une seule tokenisation pour le titre (quiz) et le `username` (miroir) ». Test `common/src/test/kotlin/org/plantaludum/common/persistence/FullTextSearchTest.kt` : accents (`élodie`↔`elodie`), séparateurs (`jane.doe`, `marc_dupont`, `lea-fleurs`), ponctuation et jokers `% _ !`, terme sans mot valide ⇒ requête vide. Gate : `mvn -pl common -am test` **puis** `mvn -pl quiz -am test` ⇒ verts, SQL quiz inchangé fonctionnellement (« pres fleur » toujours couvert par les tests EXP-02A). *(plan §D.2, §J ; C7 ; FR-001/FR-012)*
- [x] T203 [US-api3] [api] **Changesets du miroir (module `user`)** : nouveau `user/src/main/resources/db/changelog/user/db.changelog-user-profile.yaml` inclus depuis `db.changelog-user.yaml` (motif `friendship`/`block`) — `user-profile-1-unaccent` (`CREATE EXTENSION IF NOT EXISTS unaccent` + `CREATE OR REPLACE FUNCTION plantaludum_unaccent(text)`, **corps identique à `quiz-4`**), `user-profile-2-user-profile` (`user_profile` : `id VARCHAR(255) PK`, `username VARCHAR(255) NOT NULL`, `source VARCHAR(16) NOT NULL`, `source_as_of TIMESTAMP NOT NULL`, `created_at`/`updated_at`, colonne générée STOCKÉE `username_search tsvector` = `to_tsvector('simple', regexp_replace(plantaludum_unaccent(username), '[^[:alnum:]]+', ' ', 'g'))`), `user-profile-3-user-profile-fts-index` (`idx_user_profile_username_search` GIN), `user-profile-4-sync-state` (`user_profile_sync_state`, `id SMALLINT PK CHECK (id = 1)`, `events_cursor`, `last_full_scan_at`, ligne unique). **Rollbacks documentés, sans CASCADE** (`user-profile-1` : rollback vide + ordre inverse expliqué). **Aucun changeset ne touche `quiz`.** Gate : `mvn -pl user -am test` vert (les tests liquibase du module ne voient que son changelog) ; `mvn -N liquibase:update` applique 4 changesets sur base dev **plus tard** (T222), jamais au boot. *(plan §A ; FR-002/FR-009 ; SC-003 ; constitution « Liquibase + rollback »)*
- [x] T204 [US-api3] [api] **Domaine + ports internes `user`** : `user/…/domain/UserProfile.kt` (`UserProfile(id: UserId, username: Username)`, value classes/refined types, aucune dépendance framework) ; `application/port/out/UserProfilePort.kt` (`findUsernames(ids)`, `findIdsByName(term, limit)`, `upsert(profile, source, asOf)`, `deleteById`), `application/port/out/KeycloakDirectoryPort.kt` (relecture d'état, scan paginé, événements — signature indépendante du client), `application/port/out/ProfileSyncStatePort.kt` (curseur monotone, dernière réconciliation) ; `application/port/in/RecordSeenUser.kt` (port entrant **interne**). Erreurs typées `sealed interface UserProfileError : ApplicationError` (pas d'exception hors frontières). Gate : `mvn -pl user -am test`. *(plan §B/§C, AGENTS.md ; FR-002/FR-004 ; FR-012)*
- [x] T205 [US-api1] [api] **Contrat `user-api`** : `user-api/src/main/kotlin/org/plantaludum/base/user/application/port/in/UserProfileApi.kt` — `GetUsernamesQuery(userIds: Set<String>)`, `FindUserIdsByNameQuery(term, limit = DEFAULT_LIMIT /* 500 */)`, `UsernamesRetrievedEvent(Map<id, username>)`, `UserIdsFoundEvent(userIds, truncated)`, `interface UserProfileApi { suspend fun getUsernames(...); suspend fun findUserIdsByName(...) }` ; KDoc : lecture seule, aucun accès aux internals de `user`. **Aucune opération d'écriture exposée.** Gate : `mvn -pl user-api test` + `mvn -pl user -am test`. *(plan §C ; FR-004 ; FR-012)*
- [x] T206 [US-api3] [api] **Adaptateurs de persistance du miroir (SQL natif)** : `user/…/adapter/out/persistence/UserProfilePersistenceAdapter.kt` (`NamedParameterJdbcTemplate`) — **upsert conditionnel** exact du plan §B (`ON CONFLICT (id) DO UPDATE … WHERE username IS DISTINCT FROM EXCLUDED.username AND source_as_of <= EXCLUDED.source_as_of`), `getUsernames` (`WHERE id IN (…)`, une requête, vide ⇒ aucun SQL), `findUserIdsByName` (FTS `username_search @@ tsquery` via `FullTextSearch`, tri `username, id`, `LIMIT` = plafond + 1 pour `truncated`) ; `ProfileSyncStateAdapter.kt` (curseur monotone `UPDATE … WHERE events_cursor < :new`). Test intégration Testcontainers `user/src/test/…/adapter/out/persistence/UserProfilePersistenceAdapterArrowContractTest.kt` : upsert conditionnel (inchangé ⇒ 0 écriture logique, plus ancien ⇒ non écrasé), FTS `jane.doe` trouvé par `jane`/`doe`/`jane doe`/`jane.doe`, `élodie`↔`elodie`, préfixe, ET multi-mots, `getUsernames` groupé, plafond/`truncated`, ordre déterministe. Gate : `mvn -pl user -am test` ; **consigner le SQL/plan `EXPLAIN` de la résolution** (GIN du miroir) pour T222. *(plan §A/C/§D.5, §J ; FR-002/FR-004 ; SC-001/SC-006)*
- [x] T207 [US-api3] [api] **Test de migration dédié (conteneur propre)** : `user/src/test/…/adapter/out/persistence/UserProfileMigrationTest.kt` — `Liquibase.update` sur le changelog **module-local** `db/changelog/user/db.changelog-user.yaml` ⇒ `rollbackCount(4)` **sur ce seul changelog** ⇒ état initial **exact** ⇒ `update` ; vérifier `user_profile`, `username_search`, `idx_user_profile_username_search`, `user_profile_sync_state`, la colonne générée, **`quiz` inchangée** (absente du changelog `user`, donc intouchée) et l'idempotence. Gate : `mvn -pl user -am test` ⇒ test vert, aucun `CASCADE` dans les rollbacks. *(plan §A/§I, §J ; FR-002/FR-009 ; SC-003)*
- [x] T208 [US-api3] [api] **Voie 1 — JWT immédiate** : `user/…/application/workflows/RecordSeenUserUseCase.kt` (cache LRU borné 10 000 `id → username`, `Clock` injectée, `asOf = jwt.issuedAt`, upsert conditionnel, **best-effort** : exception DB journalisée WARN + métrique, jamais d'échec d'authentification, cache alimenté seulement après succès) ; branchement dans `user/…/adapter/in/keycloak/KeycloackJwtAuthenticationConverter.kt` **après** construction d'`AuthenticatedUser` (couvre aussi les routes `permitAll` search/feed portant un jeton). Tests `RecordSeenUserUseCaseTest` : inchangé ⇒ aucun accès DB ; changé ⇒ upsert ; erreur avalée + journal ; **garde `source_as_of ≤ iat`** (jeton périmé n'écrase pas une valeur plus récente, horloge injectée) ; dégradation **table `user_profile` absente** ⇒ WARN, pas de crash, requête servie. Gate : `mvn -pl user -am test`. *(plan §B voie 1, §I, §J ; FR-003 ; US3 #1..#3 ; SC-007a)*
- [x] T209 [US-api1] [api] **Publication interne du contrat + ArchUnit** : `user/…/application/workflows/{GetUsernamesUseCase,FindUserIdsByNameUseCase}.kt` ; `user/…/adapter/out/module/LocalUserProfileApi.kt` ; enregistrement dans `user/…/config/UserApiConfig.kt` (`ModuleApiRegistry`, motif `FriendshipApi`) et bean dans `UserModuleAdapterConfig.kt` ; mise à jour de `user/src/test/…/arch/DependencyRuleTests.kt` pour déclarer les nouveaux adaptateurs (`in.scheduler`, `out.keycloak`) et vérifier `out.keycloak` ≠ `out.persistence`. Test de contrat `UserProfileApiTest` (ids vides ⇒ résultat vide sans requête ; appel inconnu ⇒ map partielle). Gate : `mvn -pl user -am test` ; ArchUnit vert. *(plan §C, §Constitution Check ; FR-004 ; FR-012)*
- [x] T210 [US-T] [api] **Seeders dev — auteurs démontrables** : `common/src/main/kotlin/org/plantaludum/common/seeder/DemoIdentities.kt` (`AUTHOR_COUNT = 8`, `authorId(n) = UUID.nameUUIDFromBytes("demo-author:$n")`, pool `instelce`, `élodie`, `jane.doe`, `marc_dupont`, `lea-fleurs`, `botaniste75`, `camille`, `pierre` — accent + séparateurs démontrés) **hors** du paquet `seeders` (type non-`Seeder`, règle ArchUnit `seederClassesFollowConvention`) ; `user/…/adapter/out/persistence/seeders/DemoUserProfilesSeeder.kt` (DEV, `order = 20`, `source = 'SEED'`, `source_as_of = epoch`, `down` supprime **exactement** les 8 ids, jamais une ligne `JWT`). Tests `DemoUserProfilesSeederTest` (8 lignes, `up`/`down` idempotents, `down` préserve une ligne `JWT` étrangère). Gate : `mvn -pl user -am test`. *(plan §H.1-2 ; FR-011 ; US-T #1..#3 ; SC-006)*
- [x] T211 [api] **GATE LOT `user`** : `mvn -pl user -am test` **et** `mvn -pl user-api test` — tâche à part entière, exécutée sur l'arbre complet de la Phase 1. Attendu : **BUILD SUCCESS, 0 échec** (unitaires + Testcontainers + migration + ArchUnit). Échec ⇒ pas de passage à la Phase 2. *(plan §Gates 1 ; FR-012 ; SC-005 ; constitution « Tests »)*

**Checkpoint** : `user_profile` migrée et indexée ; `UserProfileApi` publiée ; une requête authentifiée met le miroir à jour ; 8 auteurs démo nommés ; **gate `user` verte**.

---

## Phase 2: D + E — recherche combinée, `includeAuthor`, feed (US-api1/US-api2, priorité P1) 🎯

**Goal** : `name` matche titre **ou** `username` — sans jamais élargir la visibilité — et un client peut demander le nom de l'auteur sur search **et** feed.

- [x] T212 [US-api1] [api] **Use case de recherche** : `quiz/…/application/port/out/QuizSearchCriteria.kt` + `authorIdsMatchingName: Set<String> = emptySet()` ; `quiz/…/application/workflows/SearchQuizzesUseCase.kt` — après résolution des amis, **si `name != null`** : `userProfileApi.findUserIdsByName(...)` → `authorIdsMatchingName` (`truncated` ⇒ WARN journalisé) ; **échec de résolution ⇒ erreur applicative typée** (jamais un sous-ensemble silencieux, C10) ; injection du `UserProfileApi` dans `quiz/…/config/QuizApiConfig.kt` (même mécanisme que `FriendshipApi`). Tests `SearchQuizzesUseCaseTest` : sans `name` ⇒ **aucun** appel `findUserIdsByName` ; échec ⇒ erreur ; `truncated` ⇒ requête quand même servie avec WARN. Gate : `mvn -pl quiz -am test`. *(plan §C/§D.1 ; FR-001/FR-004 ; US1 #11 ; SC-001)*
- [x] T213 [US-api1] [api] **Adaptateur — clause OR + ordre combiné** : `quiz/…/adapter/out/persistence/QuizPersistenceAdapter.kt` — dans `sqlFilter` (l. 191-217), `if (tsQuery != null)`: `(q.name_search @@ to_tsquery('simple', :tsQuery) OR q.author IN (:nameAuthors))` **seulement si** `authorIdsMatchingName` non vide ; le groupe d'autorisation reste **le dernier AND** (visibilité jamais élargie) ; tokenisation via `FullTextSearch` (T202) ; `orderBy` sans `sort` : `(q.name_search @@ to_tsquery(…)) DESC, ts_rank(…) DESC, q.created_at DESC, q.id ASC` (booléen **explicite**, C5) ; `COUNT(*)`, page d'ids et rechargement partagent **le même `WHERE`** (`totalElements` exact, rechargement ré-applique l'authz) ; **sans `nameAuthors`, SQL byte-identique à EXP-02A**. Tests `QuizPersistenceAdapterArrowContractTest` étendus : OR titre/auteur (unions exactes), préfixe/casse/accents, ET multi-mots, `totalElements` exact, ordre titre-d'abord + départages + pages stables, **authz × nom** (anonyme = GLOBAL seul ; PRIVATE d'un auteur correspondant invisible aux tiers et visible à l'auteur ; FRIEND entre amis ; `author=<id>` + `name`), `name=<auteur>` × `sort=POPULARITY` et `sort=PLANT_COUNT` (union exacte, ordre du tri demandé, authz intacte), **non-régression « pres fleur »**. Gate : `mvn -pl quiz -am test` **puis** `mvn -pl feed -am test`. *(plan §D.2-5, §J ; FR-001/FR-005/FR-006 ; US1 #1..#8 ; SC-001/SC-006)*
- [x] T214 [US-api2] [api] **Contrat `quiz-api` + enrichissement `authorName`** : `quiz-api/…/QuizDtos.kt` — `QuizDtoOut.authorName: String? = null` **en dernier paramètre** (défaut null ⇒ aucun appelant cassé) avec `@get:Schema(description = "Username of the quiz author; only when includeAuthor=true …", nullable = true)` ; `QuizApi.kt` — `SearchQuizzesQuery.includeAuthor: Boolean = false` ; `quiz/…/application/mappers/QuizMappers.kt` — `toDtoOut(..., authorNames)` (`UserRegisteredQuiz` ⇒ nom du miroir ou null ; `EditorialQuiz`/`SystemGeneratedQuiz` ⇒ **null par construction**) ; `SearchQuizzesUseCase` — si `includeAuthor` : `ids` distincts de la page → **un seul** `getUsernames`, **best-effort** (échec ⇒ noms null) ; **sans `includeAuthor`, aucun appel au miroir** ; `QuizController.search` — `@RequestParam(required = false, defaultValue = "false") includeAuthor` + descriptions (`name` = « title **or author username** », `includeAuthor` = valeur/default/null). Tests : mapper (3 types), `QuizSearchControllerTest` (`includeAuthor` true/false, défaut false, null partout sans paramètre, `EDITORIAL` ⇒ null). Gate : `mvn -pl quiz -am test`. *(plan §E.1-3, §J ; FR-007/FR-008 ; US2 #1..#7 ; SC-002)*
- [x] T215 [US-api2] [api] **Relais feed** : `feed-api/…/FeedDtos.kt` — `GetFeedQuery.includeAuthor: Boolean = false` ; `feed/…/adapter/in/web/api/v1/FeedController.kt` — paramètre `includeAuthor` (+ description) ; `feed/…/application/workflows/GetFeedUseCase.kt` — relaie vers `SearchQuizzesQuery` (l. 59-65) : **seul point d'implémentation** des deux endpoints. Tests `FeedControllerTest`/`GetFeedUseCaseTest` : `includeAuthor` transmis, `authorName` présent avec `true`, absent/null sans. Gate : `mvn -pl feed -am test`. *(plan §E.2 ; FR-007/FR-008 ; US2 #1/#4 ; SC-002)*
- [x] T216 [api] **GATE LOT `quiz` + `feed`** : `mvn -pl quiz -am test` **puis** `mvn -pl feed -am test`, tâche à part entière. Attendu : **BUILD SUCCESS, 0 échec** ; aucune assertion EXP-02A/02B modifiée hors celles explicitement listées (mapper 3 types, `includeAuthor`). *(plan §Gates 1 ; FR-012 ; SC-005)*

**Checkpoint** : taper un `username` trouve ses quiz visibles, les correspondances titre restent premières, l'authz n'est jamais élargie ; `includeAuthor=true` remplit `authorName` sur search et feed, rien ne change sans le paramètre.

---

## Phase 3: Voie 2 — rattrapage Keycloak admin + garde-fous (US-api3, priorité P1)

**Goal** : un renommage fait par un tiers (console admin) ou en self-service est reflété en ≤ 15 s ; la réconciliation complète amène le miroir à parité **d'ensemble** sans jamais supprimer massivement.

- [x] T217 [US-api3] [api] **Client Keycloak admin** : `user/…/adapter/out/keycloak/KeycloakAdminDirectory.kt` (`RestClient`, **aucune nouvelle dépendance**) — jeton `client_credentials` en cache jusqu'à expiration ; `GET …/admin-events?resourceTypes=USER&operationTypes=CREATE|UPDATE|DELETE&dateFrom=…&first=&max=`, `GET …/events?type=UPDATE_PROFILE&type=DELETE_ACCOUNT&dateFrom=…`, `GET …/users/{id}` (404 ⇒ absent), `GET …/users?first=&max=200&briefRepresentation=true` ; format `dateFrom` et pagination **conformes au spike T0** ; `user/…/config/ProfileSyncProperties.kt` + `application.yml` (`plantaludum.user.profile-sync.*` : `enabled`, `keycloak.base-url/realm/client-id/client-secret` par **variables d'environnement**, `events-poll-interval: PT15S`, `events-overlap: PT2M`, `full-scan-interval: PT6H`). Tests `KeycloakAdminDirectoryTest` (`MockRestServiceServer`/MockWebServer) : obtention et réutilisation du jeton, pagination, 401/403/5xx, 404. Gate : `mvn -pl user -am test`. **Aucun secret dans le dépôt.** *(plan §B voie 2, §J ; FR-003 ; constitution « aucun secret »)*
- [x] T218 [US-api3] [api] **Rattrapage, réconciliation, scheduler** : `CatchUpUserProfilesUseCase` (curseur − `events-overlap` ; extrait les **ids** puis **relit l'état** : 200 ⇒ `upsert(source='KEYCLOAK', as_of = instant de réception)`, 404 ⇒ suppression **sauf `SEED`** ; curseur monotone avancé **seulement après succès**, même sans événement = témoin de vie) ; `ReconcileUserProfilesUseCase` (démarrage asynchrone après `ApplicationReadyEvent`, puis toutes les `full-scan-interval` ; insertion/correction/suppression **si scan complet sans erreur ET ≤ 50 % des lignes non `SEED`**, lignes `SEED` exclues) ; `user/…/adapter/in/scheduler/UserProfileSyncScheduler.kt` (`@Profile("!cli")`, `@ConditionalOnProperty`, `@Scheduled(fixedDelayString)`), observabilité INFO/WARN du plan §B (**jamais** de secret ni de jeton dans les logs). Tests unitaires (curseur monotone, doublons/ordre, scan interrompu ⇒ **aucune** suppression, garde 50 %) ; intégration Keycloak **simulé** : rename par tiers ⇒ miroir à jour en ≤ intervalle (SC-007b) ; **dégradation secret vide** ⇒ WARN, démarrage OK, aucun appel admin. Gate : `mvn -pl user -am test`. *(plan §B, §J ; FR-003 ; US3 #4..#10 ; SC-007b/c)*
- [x] T219 [US-api3] [api] **Garde-fous d'architecture et anti-dérive** : ArchUnit `user` (nouveaux paquets : `adapter.out.keycloak` indépendant de `adapter.out.persistence`, `application` sans dépendance vers `adapter`/`config`) ; garde-fou `quiz` n'importe **aucun** type de `user` hors `user-api` (déjà imposé par Maven, test explicite ajouté) ; **anti-dérive `plantaludum_unaccent`** : test dans `server/src/test/…/UnaccentFunctionDriftTest.kt` (seul module dont le classpath porte les deux changelogs) — corps de `quiz-4` **identique** à `user-profile-1`. Gate : `mvn -pl user -am test` + `mvn -pl quiz -am test` + `mvn -pl server test`. *(plan §J « Architecture », C6 ; FR-004/FR-012 ; constitution « ArchUnit »)*

**Checkpoint** : la sync tourne à 15 s, la réconciliation à 6 h avec garde de suppression ; Keycloak n'est jamais dans le chemin de lecture ; les paquets et la fonction `unaccent` sont verrouillés.

---

## Phase 4: Seeders quiz + gates + SDK (US-T, US-api4)

- [x] T220 [US-T] [api] **Seeder quiz sur le pool d'auteurs** : `quiz/…/adapter/out/persistence/seeders/DemoQuizzesSeeder.kt` — `author = DemoIdentities.authorId(index % AUTHOR_COUNT)` au lieu de `UuidGenerator.nextId()` (**ids de quiz inchangés**, 3–4 quiz par auteur) ; `EditorialQuizzesSeeder` **inchangé** (Q5=B) ; `docs/seeders.md` (nouveau seeder `user:demo-user-profiles`, volume démo, `./seed replay quiz:demo-quizzes` puis `./seed up --type dev`). Tests : `DemoQuizzesSeederTest` étendu (auteurs du pool, répartition), `DemoUserProfilesSeederTest` (déjà T210), **test de cohérence `server`** : après `up` complet, chaque auteur des quiz démo existe dans le miroir. Gate : `mvn -pl server test`. *(plan §H.2-6 ; FR-011 ; US-T #1..#3 ; SC-006)*
- [x] T221 [api] **GATE LOT `server`** : `mvn -pl server test`, tâche à part entière (seeders, ArchUnit global, cohérence miroir↔quiz). Attendu : **BUILD SUCCESS, 0 échec**. *(plan §Gates 1 ; SC-005)*
- [x] T222 [api] **GATE GLOBALE + validation manuelle** : (1) **`mvn clean test`** complet depuis `api/` (leçon EXP-02A : `clean` obligatoire) ; (2) relance locale : `mvn -DskipTests install`, serveur, `curl /actuator/health` ⇒ 200, `mvn -N liquibase:update` (4 changesets appliqués), `./seed up --type prod`, `./seed replay quiz:demo-quizzes`, `./seed up --type dev` ; (3) curls de contrat : `?name=<username du pool>`, `?name=…&includeAuthor=true`, `?name=pres fleur` (inchangé), `/feed?includeAuthor=true`, `?name=<auteur>&sort=POPULARITY`, `sort=PLANT_COUNT` ; (4) **`EXPLAIN`** du chemin combiné et de la résolution d'auteurs avec `SET enable_seqscan = off` (attendu : `BitmapOr` `idx_quiz_name_search` + `idx_quiz_author`, `Bitmap Index Scan on idx_user_profile_username_search`), consigné dans `docs/liquibase-notes.md` (T224) ; (5) **gate 5 manuelle** (Keycloak dev réel) : renommer par la console admin ⇒ miroir ≤ 15 s ; renommer par la console de compte ⇒ idem ; jeton renouvelé ⇒ immédiat. Attendu : **0 échec**, plans et mesures consignés. *(plan §Gates 1-3/5, §D.5, §J ; SC-005/SC-006/SC-007)*
- [x] T223 [US-api4] [api] **Régénération solidaire OpenAPI + SDK 0.4.0** (**pas de publication**) : **baseline d'abord** sur `main` (worktree propre, `mvn -DskipTests install`, API sur le port attendu par `sdk/scripts/generate.sh` — 8080 —, `sdk/scripts/generate.sh`) ⇒ **diff vide** prouvant l'outillage (nettoyer `sdk/build/openapi-gen` et restaurer `servers[0].url`/`ApiClient.BASE_URL` comme en EXP-02B) ; puis sur la branche : préalable `git status --porcelain sdk/` **vide** ; régénérer ; **diff restreint** = `includeAuthor` (search + feed, défaut false), `QuizDtoOut.authorName` (nullable), descriptions `name`/`includeAuthor` ; **tout autre écart = arrêt et analyse** ; README SDK (changelog 0.4.0 **additif**, client 0.3.0 non cassé) ; **`QuizContractDriftTest` étendu** (`includeAuthor`/`authorName` dans `sdk/specs/api-docs.json`) **dans le même commit que le snapshot** ; `./gradlew build` dans `sdk/` ; **ne pas bumper** `sdk/build.gradle.kts` (déjà 0.4.0) et **ne pas lancer `release.sh`** (il produirait 0.5.0). Gate : `SKIP_FETCH=1 ./scripts/generate.sh` puis `git diff --exit-code src specs` ⇒ **exit 0** ; `./gradlew build` ⇒ BUILD SUCCESSFUL. *(plan §G.1-2/§G.4-5, §J ; FR-010 ; SC-004 ; C9)*
- [x] T224 [api] **Flow-back documentaire (clôture obligatoire, K-5)** : (1) `docs/liquibase-notes.md` — `user-profile-1..4`, rollbacks, redéfinition idempotente de `plantaludum_unaccent`, ordre de déploiement **API puis `liquibase:update`**, fenêtre transitoire, `EXPLAIN` (T222) ; (2) **`docs/keycloak-profile-sync.md` — livrable explicite gate 2 (FR-013)** : guide **pas à pas** §K (0 à 8 : à quoi ça sert, activer événements utilisateur `UPDATE_PROFILE`/`DELETE_ACCOUNT` **et** admin, créer le client confidentiel `plantaludum-sync`, activer le compte de service, rôles `view-users`/`view-events` **sans écriture**, fournir `KEYCLOAK_SYNC_CLIENT_SECRET`, vérifier par `curl` + logs + `SELECT events_cursor, last_full_scan_at FROM user_profile_sync_state`, test de bout en bout par les deux consoles, dépannage 401/403/événements vides/miroir figé, limites 15–20 s et dégradation sans compte de service), **libellés vérifiés au spike T0** ; (3) `docs/seeders.md` (fait T220) ; (4) `docs/modulith.md` (contrat `UserProfileApi`), `docs/roles-and-permissions.md` si pertinent ; (5) **flow-backs amont** : `specs/EXP-02A-rechercher-quiz/` — `name` = titre **ou** `username` (élargit « titre seul »), tokenisation partagée `FullTextSearch` ; `specs/EXP-02B-filtrer-trier-quiz/` — « aucun nom d'auteur exposé » **levé** (`authorName` sur demande) ; `specs/EXP-01-parcourir-quiz/` — enveloppe/permissions inchangées, le feed peut porter `authorName` ; (6) consigner dans le dossier `specs/EXP-02C-…/` les résultats (EXPLAIN, diff SDK, mesure SC-007, écarts). Gate : relecture croisée spec ↔ plan ↔ docs, **aucune contradiction résiduelle** ; `/speckit.analyze` à relancer. *(plan §Flow-back, §K ; FR-013 ; constitution IV ; K-5)*

**Checkpoint** : `mvn clean test` vert ; migration et seeds rejouables ; contrat 0.4.0 régénéré à diff restreint et **non publié** ; guide de sync livré ; plus aucune spec amont contradictoire.

---

## Dependencies & Execution Order

- **T200** d'abord (branche + baseline). **T201** avant T217 (format `dateFrom`, libellés §K) — T201 ne bloque ni T202 ni T203.
- **Phase 1** : T202 ∥ T203 (fichiers distincts) ; T204 après T203 (le domaine ne dépend pas du DDL mais les tests de persistance oui) ; T205 ∥ T204 ; T206 après T203/T204/T202 (`FullTextSearch` + schéma) ; T207 après T203 ; T208 après T204/T205/T206 ; T209 après T205/T206 ; T210 après T203/T206 ; **T211** en clôture, après T202–T210.
- **Phase 2** : T212 après T209 (contrat disponible) ; T213 après T202 (tokenisation) et T212 (`authorIdsMatchingName`) ; T214 après T209/T212/T213 ; **T215** après T214 (`QuizDtoOut.authorName`) ; **T216** en clôture.
- **Phase 3** : T217 après T201 + T204 (`KeycloakDirectoryPort`) ; T218 après T206/T217 ; T219 après T209/T218.
- **Phase 4** : T220 après T210 + T218 (cohérence miroir) ; **T221** après T220 ; **T222** après toutes les phases de code (T202–T220), **T223** après T222 (l'API doit être à jour pour la génération) ; **T224** après T222/T223 (les résultats s'y consignent).
- **Miroir mobile** : T231 (bump 0.4.0) exige **T223** (SDK régénéré servi par `includeBuild`) ; T241 (validation V1..V9) exige en plus le **tag `sdk-v0.4.0`** — hors tâches, sous go utilisateur.
- **Aucune parallélisation** entre T222 et T223 (T223 exige l'API de la branche installée).

## Implementation Strategy

- **MVP First** : la Phase 1 + T212/T213/T214 livrent déjà le critère PLANT-50.1/50.3 (recherche par nom + `authorName`) sur le miroir peuplé par la voie JWT ; la Phase 3 n'ajoute que la fraîcheur pour les tiers.
- **Incremental Delivery** : chaque phase laisse sa gate verte ; `sdk/` reste byte-identique jusqu'à T223 ; aucune migration ni seed au boot ; aucun commit sans gate verte.
- **Assertions autorisées à changer** : `QuizPersistenceAdapterArrowContractTest` (nouvelles branches, non-régression additive), `QuizSearchControllerTest`/`FeedControllerTest` (nouveau paramètre), `DemoQuizzesSeederTest` (auteurs du pool), `SearchQuizzesUseCaseTest` (nouvelle dépendance `UserProfileApi`). **Adaptations neutres d'assertion** (constructeurs, fakes, fixtures) permises partout ailleurs.
- Push **sans merge** ; merge et publication = décision utilisateur.

## Notes

- **Aucune tâche pour `CreateQuiz`** : l'invariant « un auteur communautaire a une ligne miroir » découle de la voie JWT (le `POST` est authentifié) — plan §F.
- **Aucune tâche pour `EditorialQuizzesSeeder`** : inchangé (Q5=B, aucun backfill, `quiz` non touchée) — FR-009.
- **Dégradations verrouillées par test** : secret vide ⇒ voie 2 inactive + WARN + boot OK ; table `user_profile` absente ⇒ voie JWT/scheduler best-effort, `name=…` échoue proprement (erreur applicative typée).
- **3 flow-backs obligatoires** (T224) : EXP-02A, EXP-02B, EXP-01 — sans quoi les specs se contredisent en lecture croisée (K-5).
- `implement` ne démarre qu'après `/speckit.analyze` sans divergence critique/élevée.

---

## Publication SDK 0.4.0 — PRÉPARÉE, HORS TÂCHES (go explicite de l'utilisateur requis)

Rien n'est tagué, poussé ni publié pendant la phase implement. Préalables bloquants : (1) tranche mergée sur `main` et `mvn clean test` verte sur `main` ; (2) **go explicite** de l'utilisateur (publication sortante) ; (3) `sdk/build.gradle.kts` **déjà** à 0.4.0 (ne pas re-bumper) ; (4) `release.sh` **inutilisé** (il produirait 0.5.0, C9).

```bash
cd api
git checkout main && git pull --ff-only origin main
git status --porcelain                    # doit être vide
git log --oneline origin/main..main       # fe600ae + 0e44766 + merge + régénération
git push origin main
git tag sdk-v0.4.0 <commit de la régénération T223>
git push origin sdk-v0.4.0
gh release create sdk-v0.4.0 --generate-notes   # déclenche sdk-publish.yml
```

Vérifications : `git ls-remote --tags origin sdk-v0.4.0`, `gh release view sdk-v0.4.0`, `gh run list --workflow=sdk-publish.yml --limit=1`. Le mobile (T231/T241) consomme ce tag via l'`includeBuild` existant (M1-b d'EXP-02B).

---

## Implémentation (branche `feat/exp-02c-rechercher-quiz-par-auteur`, 2026-12-07)

### Spike T0 — Keycloak 26.0.1 dev (T201, résultat)

Mesuré sur `http://localhost:8095`, royaume `plantaludum`, jeton `admin-cli` du royaume `master`, avec un utilisateur jetable `spike-t0` (créé, renommé par l'API admin, renommé en self-service par l'API de compte, supprimé).

| Question | Constat |
|---|---|
| État initial du royaume | `eventsEnabled=false`, `adminEventsEnabled=false` (les deux étaient **désactivés**) ; **`editUsernameAllowed=false`** : un `PUT /users/{id}` avec un nouveau `username` répond `400 {"field":"username","errorMessage":"error-user-attribute-read-only"}`. Activés pour le spike via `PUT /admin/realms/plantaludum/events/config` et `PUT /admin/realms/plantaludum {"editUsernameAllowed":true}`. |
| Format de `dateFrom` | **jour seulement** : `yyyy-MM-dd` accepté ; epoch ms ⇒ `400 {"error":"Invalid value for 'Date(From)', expected format is yyyy-MM-dd"}` ; une date-heure ISO est acceptée mais **tronquée au jour** (`…T23:59:59` renvoie les événements du jour). Dates en UTC (conteneur en UTC). ⇒ le client envoie le jour UTC de `curseur − recouvrement` **moins un jour** (garde de fuseau) puis **filtre côté client** sur `time` (epoch ms). |
| Ordre | du plus récent au plus ancien (`time` décroissant), sur `admin-events` comme sur `events`. |
| Pagination | `first`/`max` honorés (`first=1&max=1` renvoie le 2ᵉ élément) ; sans `max`, page par défaut (100 côté Keycloak). Le client pagine jusqu'à une page incomplète **ou** jusqu'au premier événement plus ancien que la borne (ordre décroissant). |
| Événement admin | `{"time":…, "operationType":"CREATE"\|"UPDATE"\|"DELETE", "resourceType":"USER", "resourcePath":"users/<id>"}` ; filtres `resourceTypes=USER` et `operationTypes=…` honorés. L'id se lit dans `resourcePath`. |
| Événement utilisateur | `{"time":…, "type":"UPDATE_PROFILE", "userId":"<id>", "details":{"updated_username":…, "previous_username":…, "context":"ACCOUNT"}}` ; `type` répété (`type=UPDATE_PROFILE&type=DELETE_ACCOUNT`) honoré. |
| Relecture d'état | `GET /users/{id}` ⇒ 200 + représentation ; compte supprimé ⇒ **`404 {"error":"User not found"}`**. |
| Scan | `GET /users?first=&max=&briefRepresentation=true` ⇒ tableau ; `GET /users/count` disponible. |
| Libellés console 26.0.1 (bundle `resources/master/admin/en`) | *Realm settings* → onglet *Events* → sous-onglets *User events settings* / *Admin events settings*, interrupteur *Save events*, bouton *Add saved types* (colonne *Event saved type*), *Include representation* ; *Realm settings* → *Login* → *Edit username* ; *Clients* → *Create client* → *Client type* / *Client ID* → *Capability config* : *Client authentication*, *Authentication flow* (*Standard flow*, *Direct access grants*, *Service accounts roles*) ; onglet *Service accounts roles* → *Assign role* → *Filter by clients* ; onglet *Credentials* → *Client Secret*. |

**Conséquence de design** : inchangé (événements = indices, puis relecture d'état). Le format jour de `dateFrom` est absorbé par le filtre client sur `time`. **Point utilisateur** : avec `editUsernameAllowed=false` (état d'origine du royaume dev), aucun renommage n'est possible ; seules les créations/suppressions de comptes sont à synchroniser — le guide le signale.

### Commits (branche `feat/exp-02c-rechercher-quiz-par-auteur`, non poussée)

| Sha | Message | Tâches |
|---|---|---|
| `1ff9279` | `docs(quiz): add EXP-02C spec, plan, checklist and tasks` | T200 |
| `8017831` | `feat(user): mirror keycloak profiles and sync them from jwt claims and keycloak admin` | T202–T209, T217–T218 (code) |
| `bbfbf9d` | `feat(quiz): search quizzes by author username and add includeAuthor` | T212–T215, T219 (garde quiz) |
| `20eda2d` | `feat(seed): demo author pool` | T210, T220 |
| `dd1fd86` | `feat(user): configure the keycloak profile sync` | T217 (config), T219 (anti-dérive unaccent) |
| `47564e3` | `chore(sdk): regenerate 0.4.0` | T223 |
| (ce commit) | `docs(user): keycloak sync guide, liquibase notes and EXP-02C flow-back` | T224 |

`fe600ae`/`0e44766` (main local, non poussés) inclus par la branche, non modifiés.

### Gates (commandes et chiffres réels)

| Commande | Résultat |
|---|---|
| `mvn -q -pl user,quiz,feed -am test` (baseline T200) | EXIT 0 |
| `mvn -Dkotlin.compiler.incremental=false -pl user -am clean test` (T211) | common 34, user-api 5, **user 73**, 0 échec |
| `mvn … -Dkotlin.compiler.daemon=false -pl quiz,feed -am clean test` (T216) | **quiz 101**, feed-api 2, **feed 10**, 0 échec |
| **`mvn … clean test` complet** (T221 + T222, copie hors IDE) | **405 tests, 0 échec** : common 34, user-api 5, user 73, taxon-api 2, observation-api 2, taxon 57, observation 51, quiz-api 2, quiz 101, feed-api 2, feed 10, **server 66** — `BUILD SUCCESS` (EXP-02B : 333) |
| `mvn … -pl quiz -am clean test` (après T223) | quiz **103** (dont `QuizContractDriftTest` 5), 0 échec |
| `./gradlew build` (`sdk/`) | EXIT 0 |
| `SKIP_FETCH=1 generate.sh && git diff --exit-code src specs` (après commit) | exit **0** |

**Outillage — cause trouvée des « incidents kotlin-ic »** : un serveur de langage Java de l'IDE (Eclipse JDT LS lancé par OpenIDEA) reconstruit l'espace de travail `api/` en parallèle, recopie les `.kt` comme ressources et efface les `.class` Kotlin de `target/classes` (`NoClassDefFoundError` sur des classes de `common` pendant la gate). Les gates finales ont tourné dans une **copie du dépôt hors espace surveillé** (`rsync` sans `target/`) avec `-Dkotlin.compiler.incremental=false -Dkotlin.compiler.daemon=false` ; procédure consignée dans `docs/modulith.md` §Troubleshooting. Les processus de l'IDE n'ont pas été touchés.

### Relance locale (T222)

- `mvn -N liquibase:update` (base dev) : `Run: 4, Previously run: 17` (`user-profile-1..4`).
- Seeds : `up --type prod` → SKIPPED (déjà appliqué) ; `replay quiz:demo-quizzes` → REPLAYED ; `up --type dev` → **APPLIED `user:demo-user-profiles`**. Base : 30 `USER_REGISTERED` (30 avec ligne miroir), 3 `EDITORIAL` (0).
- Instance **8081** de l'utilisateur (ancien code, PID 64309) **arrêtée** puis relancée depuis le jar de la branche (`java -jar server/target/server-1.0-SNAPSHOT.jar`, copie hors IDE) ; `/actuator/health` 200.
- Curls : `name=jane` → 4 quiz (`authorName` null sans le paramètre) ; `+includeAuthor=true` → `authorName=jane.doe` ×4 ; `name=elodie` → `élodie` ×4 ; `name=pres fleur` → « Les fleurs des prés » seul ; `name=plantaludum` → 0 ; feed `includeAuthor=true` → 30 communautaires nommés, 3 officiels null ; feed sans paramètre → null partout ; `jane`×`POPULARITY` et ×`PLANT_COUNT` → 4 résultats, ordre du tri demandé ; `type=EDITORIAL&includeAuthor=true` → 3, `authorName` null.
- `EXPLAIN` (`SET enable_seqscan = off`) : voir `docs/liquibase-notes.md` §« Measured EXPLAIN » — résolution d'auteurs par `Bitmap Index Scan on idx_user_profile_username_search` ; prédicat FTS OU auteur seul en `BitmapOr` (`idx_quiz_name_search` + `idx_quiz_author`) ; requête de page complète : le planificateur préfère `idx_quiz_visibility` puis filtre le OU (0,274 ms, écart au plan §D.5 expliqué par le coût, pas d'index manquant).

### Gate 5 manuelle (Keycloak dev 26.0.1)

Provisionnement selon le guide (étapes 1 à 5, via l'API admin) : événements utilisateur + admin activés, client confidentiel `plantaludum-sync`, compte de service, rôles `view-users` + `view-events` ; contrôle : `admin-events`/`events`/`users` → **200**, écriture `PUT users/{id}` → **403**. Secret passé par variable d'environnement au processus uniquement.

| Cas | Mesure |
|---|---|
| Démarrage | `catch-up active … poll every PT15S, full scan every PT6H` puis `full reconciliation done (seen 2, written 2, deleted 0)` |
| Renommage par l'admin (tiers) | miroir à jour en **13,8 s** (`source = KEYCLOAK`) |
| Renommage self-service (API de compte, `UPDATE_PROFILE`) | **14,9 s** |
| Jeton renouvelé (client `plantaludum-mobile`) | ligne à jour **avant la réponse** (`source = JWT`, 1,2 s après le renommage, sondage non dû) |
| Suppression du compte par l'admin | ligne supprimée en **6,0 s** (`catch-up applied 1 (… deleted 1)`) |
| Sans secret | `WARN profile sync: Keycloak catch-up inactive — no secret …`, démarrage OK |

État laissé sur le royaume dev : événements utilisateur/admin **activés**, client `plantaludum-sync` **présent** (setup du guide) ; `editUsernameAllowed` **restauré à `false`** ; *Direct access grants* de `plantaludum-mobile` **restauré à `false`** (activé temporairement pour obtenir un jeton applicatif) ; utilisateurs jetables `spike-t0` et `gate5-user` **supprimés**.

### Régénération SDK 0.4.0 (T223, rien de publié)

- Baseline `main@0e44766` (worktree jetable, API sur 8083 — 8080 occupé par `rtk-proxy`, `servers[0].url`/`BASE_URL` restaurés) : **diff vide**.
- Branche (API 8081) : diff restreint à `specs/api-docs.json` (description `name`, `includeAuthor` sur search et feed — booléen, défaut `false`, non requis —, `QuizDtoOut.authorName` string non requise), `FeedApi.kt` (+`includeAuthor`), `QuizzesApi.kt` (+`includeAuthor`, KDoc `name`), `QuizDtoOut.kt` (+`authorName: String? = null`). Aucun autre écart. README 0.4.0 (additif, `release.sh` à ne pas utiliser).

### Écarts au plan (consignés)

- **Commits regroupés** : les trois commits `user` prévus (miroir / sync / contrat) n'en font qu'un (`8017831`), et recherche + `includeAuthor` un seul (`bbfbf9d`) : le test SC-007b lie persistance et rattrapage, et `SearchQuizzesUseCase` porte les deux changements.
- `FullTextSearchTest` (common) est **unitaire** (forme du SQL) : `common` n'a pas Testcontainers ; le corpus réel (`jane.doe`, `marc_dupont`, `lea-fleurs`, `élodie`, jokers, terme vide) est vérifié sur PostgreSQL dans `UserProfilePersistenceAdapterArrowContractTest`.
- `GetUsernamesUseCase` et `FindUserIdsByNameUseCase` sont dans un seul fichier (`UserProfileQueriesUseCase.kt`).
- Ports entrants `RecordSeenUser` et `SyncUserProfiles` **publics** dans le module `user` (non dans `user-api`) : le converter JWT public doit les recevoir ; inaccessibles aux autres modules par Maven.
- Le WARN « catch-up inactive » apparaît aussi dans les commandes CLI `./seed` (la configuration est chargée, le scheduler non) : cosmétique.
- Constat hors périmètre, **à signaler** : un jeton Keycloak 26 « allégé » (ex. `admin-cli`, sans `email`/`given_name`) provoque un **500** dans `KeycloackJwtAuthenticationConverter` (cast `as String` existant, antérieur à EXP-02C).

### Retours de la review gate 3 (2026-12-08) — appliqués

**Retour 1 — commentaires de code sans référence de feature** (règle utilisateur : pas de `EXP-0x`, `PLANT-`, `T2xx`, section de plan, scénario ni tiret cadratin dans les commentaires de code ; défaut = pas de commentaire, sinon un pourquoi). Balayage de `git diff main..feat/exp-02c-rechercher-quiz-par-auteur` fichier par fichier : **59 corrections api** dans 43 fichiers (KDoc et commentaires réécrits en « pourquoi » avec connecteurs ; séparateurs `// --- EXP-02C ---`, KDoc de beans/tests qui paraphrasaient le nom et commentaires de fin de ligne `// EXP-02C` supprimés ; commentaires YAML du changelog `user-profile` réécrits, sommes de contrôle inchangées : `liquibase:validate` sur la base dev → « No validation errors found »). Commit `0dae7a2`. Contrôle final : aucune ligne de commentaire ajoutée par la tranche ne contient plus `EXP-0|PLANT-|T2xx|plan|§|Q[1-6]=|gate|spike|voie|motif|SC-|US|—`.

**Retour 2 — `.env` / `.env.example`** (commit `b6a9eea`) :
- Variables lues par le serveur : `SERVER_PORT` (désormais `server.port: ${SERVER_PORT:8080}`, parce qu'une clé lue depuis un fichier ne se lie pas à `server.port` par binding assoupli), `KEYCLOAK_BASE_URL`, `KEYCLOAK_SYNC_CLIENT_SECRET`. `MONGO_*` n'est lu que par le profil historique `dev-heroku` ; `dev/.env` sert à docker-compose seulement.
- Mécanisme natif, sans dépendance : `spring.config.import: optional:file:.env[.properties]` (répertoire courant) ; `spring-boot-maven-plugin` `workingDirectory = api/` pour que `spring-boot:run` lise `api/.env` comme `java -jar` et `./seed` ; les tests `server` (lancés depuis `api/server`) ne le lisent jamais ; une vraie variable d'environnement reste prioritaire.
- Livrables : `.env.example` committé (placeholders, un commentaire par variable) ; `api/.env` local créé (droits 600, `SERVER_PORT=8081`, `KEYCLOAK_BASE_URL`, secret réel de `plantaludum-sync`) ; `.env` déjà couvert par `.gitignore` l. 140, aucun `.env` tracké ; `docs/keycloak-profile-sync.md` étape 5 et dépannage mis à jour ; quickstart mobile §Prérequis mis à jour.
- Preuve : `java -jar` depuis un répertoire contenant seulement un `.env` (copie de `api/.env` avec `SERVER_PORT=8082`, 8081 étant occupé par l'instance de l'utilisateur), processus sans aucune variable `SERVER_PORT`/`KEYCLOAK_*` (`env -u`, vérifié par `ps eww`) : `Tomcat started on port 8082`, `profile sync: Keycloak catch-up active …`, `full reconciliation done (seen 1, written 0, deleted 0)`, `events_cursor` 06:00:28 → 10:44:15, health 200, `name=jane&includeAuthor=true` → 4 quiz `jane.doe`.
- Gate : `mvn clean install` (copie hors IDE) → **407 tests, 0 échec** (quiz 103, server 66) ; aucun démarrage `server` de test n'a lu de secret (« catch-up active » n'apparaît que dans `UserProfileSyncConfigTest`, qui le fournit volontairement).

### Clôture (2026-12-08)

- Gate 3 : merge et push validés par l'utilisateur ; `main` api `5a053bf`, mobile `26525ac`. Publication de `sdk-v0.4.0` **différée** (pas de tag, pas de release) jusqu'à la mise en place d'une pré-prod et au déploiement de l'application ; la procédure §Publication reste valable.
- Miroir mobile T241 : V1..V9 validées par l'utilisateur le 2026-12-08 (code relu, interfaces mobiles testées, synchronisation testée).
