# Implementation Plan: EXP-02C — Tranche API « Recherche par nom d'auteur : miroir `user_profile` synchronisé avec Keycloak + `includeAuthor` »

**Branch**: `feat/exp-02c-rechercher-quiz-par-auteur` (à créer en implement — **aucune branche créée**) | **Date**: 2026-12-07 (phase `speckit.plan`, décisions clarify gate 1 du 2026-12-06 intégrées) | **Spec**: [spec.md](./spec.md) | **Miroir mobile**: `mobile/specs/004-rechercher-quiz-par-auteur/plan.md` | **Linear**: PLANT-50 (parent), PLANT-52 (API)

**Input**: `specs/EXP-02C-rechercher-quiz-par-auteur/spec.md` (Approved, gate 1).

## Summary

Le nom d'un auteur devient cherchable et affichable grâce à un **miroir local `user_profile`** (id Keycloak + `username`) possédé par le module `user`, tenu identique à Keycloak par **deux voies** : un upsert **immédiat** depuis les claims du JWT à chaque requête authentifiée, et un **rattrapage Keycloak admin** (événements → relecture d'état, + réconciliation complète) hors du chemin de lecture. Le module `quiz` consomme le miroir **uniquement** via un contrat `UserProfileApi` publié dans `user-api` : `findUserIdsByName` (FTS sur le miroir → ids d'auteurs) alimente un OU `author IN (…)` dans la clause FTS existante, **toujours ANDée** à l'authz ; `getUsernames` (lookup groupé, une requête par page) alimente `authorName` quand `includeAuthor=true` (search **et** feed). Aucune colonne n'est ajoutée à `quiz` ; les quiz éditoriaux n'ont pas de nom (Q5=B). OpenAPI + SDK sont régénérés ensemble et publiés en **0.4.0** (additif) par une procédure de tag manuelle (le script `release.sh` donnerait 0.5.0). Les seeders dev écrivent un pool d'auteurs démo (miroir + quiz).

## Technical Context

**Language/Version**: Kotlin 2.3.x / Java 21, Spring Boot 4, Maven multi-modules (modulith), threads virtuels activés.
**Primary Dependencies**: Spring `NamedParameterJdbcTemplate` (SQL natif du miroir), Spring `RestClient` (client Keycloak admin, pas de nouvelle dépendance), Spring scheduling (`@Scheduled`), Arrow, Liquibase, springdoc, générateur SDK. Aucun nouveau framework.
**Storage**: PostgreSQL 17 ; **DDL uniquement dans le module `user`** (nouvelle table `user_profile` + `user_profile_sync_state`) ; table `quiz` **inchangée**.
**Testing**: Kotest/AssertK/Testcontainers — contrats d'adapter SQL réel, tests de use case, `QuizSearchControllerTest`, `GetFeedUseCaseTest`, tests seeders `server/src/test/.../seeder/*`, ArchUnit ; serveur Keycloak **simulé** (MockWebServer/`MockRestServiceServer`) pour la sync.
**Performance Goals**: volume MVP (< 1 000 quiz, < 1 000 profils) ; `EXPLAIN` documenté au volume dev enrichi ; surcoût par requête authentifiée = un `get` en mémoire (cache d'évitement d'écriture).
**Constraints**: migration et seed jamais au boot ; contrat + SDK régénérés ensemble ; SDK publié avant validation mobile ; **Keycloak jamais dans le chemin de lecture** ; frontières de modules (`quiz` ↛ internals de `user`).

## Constitution Check

| Gate | Statut |
|---|---|
| Chaîne Spec Kit (specify → clarify → plan → checklist → tasks → analyze → implement) | PASS — clarify tranchée (gate 1) ; plan écrit ; **gate 2 approuvée le 2026-12-07** (amendements intégrés) |
| Frontières de modules (Maven + `*-api`, `adapter.out.module`, `config`) | PASS sous justification — nouvelle dépendance **quiz → user-api** déjà existante (`FriendshipApi`) ; le contrat est **enrichi** (`UserProfileApi`), jamais les internals de `user` ; décision d'architecture justifiée §D |
| ArchUnit | PASS sous condition — nouveaux paquets `user.adapter.out.keycloak`, `user.adapter.in.scheduler` respectent les règles existantes (adaptateurs indépendants, `application` sans dépendance vers `adapter`/`config`) ; les règles du paquet `seeders` (types = `Seeder`) respectées (§H) |
| Liquibase + rollback + compatibilité version déployée | PASS — changesets `user-profile-*` avec rollbacks sans CASCADE ; ordre de déploiement §I |
| Contrat OpenAPI + SDK solidaires, publication avant validation mobile | PASS — §G |
| Rupture de contrat ⇒ décision de versionnement | PASS — **additif** (champ nullable + paramètre optionnel), 0.3.0 non cassé ; enums tolérants déjà livrés |
| Seeders CLI-only (`./seed`), pas de boot | PASS — §H ; scheduler de sync désactivé en profil `cli` |
| Périmètre MVP (profil privé) | PASS sous réserve — le miroir ne porte que `username` ; aucun endpoint public de profil ; point gate 2 (C3) |
| Tests unitaires + intégration + ArchUnit ; gates par module puis `mvn test` | PASS — §J |
| Aucun secret dans `specs/`/dépôt | PASS — secret client Keycloak par variable d'environnement |

## Project Structure

### Documentation (this feature)
```text
specs/EXP-02C-rechercher-quiz-par-auteur/
├── spec.md          # Approved (gate 1)
└── plan.md          # ce fichier
```

### Source Code (impact)
```text
common/src/main/kotlin/org/plantaludum/common/
├── persistence/FullTextSearch.kt                 # NOUVEAU : source unique du SQL de tokenisation → tsquery
└── seeder/DemoIdentities.kt                      # NOUVEAU : pool d'auteurs démo (ids/usernames déterministes), partagé par 2 seeders

user-api/src/main/kotlin/org/plantaludum/base/user/application/port/in/
└── UserProfileApi.kt                             # NOUVEAU : contrat (queries/events/erreurs)

user/src/main/kotlin/org/plantaludum/base/user/
├── domain/UserProfile.kt                         # NOUVEAU : UserProfile(id: UserId, username: Username)
├── application/port/in/RecordSeenUser.kt         # NOUVEAU : port interne du module (voie JWT)
├── application/port/out/{UserProfilePort,KeycloakDirectoryPort,ProfileSyncStatePort}.kt   # NOUVEAUX
├── application/workflows/{RecordSeenUserUseCase,GetUsernamesUseCase,FindUserIdsByNameUseCase,CatchUpUserProfilesUseCase,ReconcileUserProfilesUseCase}.kt  # NOUVEAUX
├── adapter/in/keycloak/KeycloackJwtAuthenticationConverter.kt   # modifié : appelle RecordSeenUser (best-effort)
├── adapter/in/scheduler/UserProfileSyncScheduler.kt            # NOUVEAU (profil !cli, @ConditionalOnProperty)
├── adapter/out/persistence/{UserProfilePersistenceAdapter,ProfileSyncStateAdapter}.kt   # NOUVEAUX (SQL natif)
├── adapter/out/persistence/seeders/DemoUserProfilesSeeder.kt   # NOUVEAU (DEV, order 20)
├── adapter/out/keycloak/KeycloakAdminDirectory.kt              # NOUVEAU : client REST admin (token client_credentials)
├── adapter/out/module/LocalUserProfileApi.kt                   # NOUVEAU
├── config/{UserApiConfig,UserModuleAdapterConfig}.kt           # modifiés : enregistrement UserProfileApi
└── config/ProfileSyncProperties.kt                             # NOUVEAU
user/src/main/resources/db/changelog/user/db.changelog-user.yaml                    # + include
user/src/main/resources/db/changelog/user/db.changelog-user-profile.yaml            # NOUVEAU (changesets user-profile-1..4)

quiz-api/src/main/kotlin/org/plantaludum/base/quiz/application/port/in/
├── QuizDtos.kt                                   # QuizDtoOut + authorName: String? = null
└── QuizApi.kt                                    # SearchQuizzesQuery + includeAuthor: Boolean = false
quiz/src/main/kotlin/org/plantaludum/base/quiz/
├── application/port/out/QuizSearchCriteria.kt    # + authorIdsMatchingName: Set<String> = emptySet()
├── application/workflows/SearchQuizzesUseCase.kt # + UserProfileApi : résolution d'auteurs, enrichissement authorName
├── application/mappers/QuizMappers.kt            # toDtoOut(..., authorNames)
├── adapter/in/web/api/v1/QuizController.kt       # includeAuthor + descriptions name/includeAuthor
├── adapter/out/persistence/QuizPersistenceAdapter.kt   # clause OR author IN, ordre combiné, tokenisation via common
├── adapter/out/persistence/seeders/DemoQuizzesSeeder.kt # auteurs = DemoIdentities
└── config/QuizApiConfig.kt                       # injecte UserProfileApi dans SearchQuizzesUseCase
feed-api/…/FeedApi.kt (GetFeedQuery.includeAuthor), feed/…/GetFeedUseCase.kt, FeedController.kt   # relais includeAuthor
sdk/specs/api-docs.json, sdk/src/** (régénérés), sdk/README.md
docs/liquibase-notes.md, docs/keycloak-profile-sync.md (NOUVEAU), docs/seeders.md, application.yml (propriétés sync)
```

## Design

### A. Schéma du miroir (module `user`) — changesets

Fichier `db.changelog-user-profile.yaml`, inclus depuis `db.changelog-user.yaml` (motif `friendship`/`block`). Auteur de changeset : `celestin.besson`. **Aucun changeset ne touche `quiz`.**

| changeSet | Contenu | Rollback |
|---|---|---|
| `user-profile-1-unaccent` | `CREATE EXTENSION IF NOT EXISTS unaccent` + `CREATE OR REPLACE FUNCTION plantaludum_unaccent(text)` (**corps identique à `quiz-4`**, voir C6) | **vide, documenté** : la fonction/extension sont partagées avec `quiz-3/4` ; leurs rollbacks (`DROP FUNCTION` sans CASCADE) échouent tant que la colonne générée du miroir existe — protection voulue, ordre de rollback inverse documenté |
| `user-profile-2-user-profile` | table `user_profile` : `id VARCHAR(255) PK`, `username VARCHAR(255) NOT NULL`, `source VARCHAR(16) NOT NULL` (`JWT` \| `KEYCLOAK` \| `SEED`), `source_as_of TIMESTAMP NOT NULL`, `created_at`/`updated_at TIMESTAMP NOT NULL` ; colonne générée STOCKÉE `username_search tsvector GENERATED ALWAYS AS (to_tsvector('simple', regexp_replace(plantaludum_unaccent(username), '[^[:alnum:]]+', ' ', 'g'))) STORED` | `DROP TABLE IF EXISTS user_profile` |
| `user-profile-3-user-profile-fts-index` | `CREATE INDEX idx_user_profile_username_search ON user_profile USING gin (username_search)` | `DROP INDEX IF EXISTS …` |
| `user-profile-4-sync-state` | table `user_profile_sync_state` : `id SMALLINT PK CHECK (id = 1)`, `events_cursor TIMESTAMP NULL`, `last_full_scan_at TIMESTAMP NULL` ; ligne unique insérée | `DROP TABLE IF EXISTS user_profile_sync_state` |

Notes :
- **Tokenisation du vecteur** : `to_tsvector('simple', 'jane.doe')` tomberait sur le parseur « host/file » de PostgreSQL (un seul lexème `jane.doe`, donc `jane:*` ne matcherait pas) ; `regexp_replace(…, '[^[:alnum:]]+', ' ')` aligne le vecteur sur la tokenisation `[[:alnum:]]+` de la requête (`FullTextSearch`, §E). Test dédié (`jane.doe`, `marc_dupont`, `lea-fleurs`, `élodie`). Les titres de quiz ne sont **pas** modifiés (hors périmètre).
- `id` = sujet Keycloak (même valeur que `quiz.author`). Pas de FK (la table `quiz` n'a pas de FK vers l'auteur ; le miroir peut ne pas contenir tout auteur).
- Table de ~1 000 lignes : pas de réécriture problématique ; table neuve.
- Idempotence et rollbacks testés sur un conteneur dédié (motif EXP-02B A9) : `update` → `rollbackCount(4)` **sur le changelog `user` module-local uniquement** → état initial exact → `update`.

### B. Synchronisation avec Keycloak (point central, contestable C1)

**Honnêteté sur « temps réel »** : Keycloak ne pousse rien nativement (pas de webhook sortant natif). « Temps réel » est donc réalisé comme **cohérence bornée** : exacte et immédiate pour l'appelant, bornée par un intervalle court (défaut 15 s) pour les modifications par un tiers. C'est la garantie testée par SC-007.

**Voie 1 — JWT, immédiate (zéro dépendance externe)**
- `KeycloackJwtAuthenticationConverter` (adapter entrant) construit déjà `AuthenticatedUser` à **chaque requête portant un jeton** (y compris `permitAll` search/feed). Après construction, il appelle `RecordSeenUser.record(id, username, asOf = jwt.issuedAt)` (port entrant **interne** à `user`).
- `RecordSeenUserUseCase` (bloquant, threads virtuels) : cache mémoire borné (LRU 10 000 entrées, `id → username`) ; **hit identique ⇒ aucun accès DB** ; sinon un upsert conditionnel :
  ```sql
  INSERT INTO user_profile (id, username, source, source_as_of, created_at, updated_at)
  VALUES (:id, :username, 'JWT', :asOf, :now, :now)
  ON CONFLICT (id) DO UPDATE
    SET username = EXCLUDED.username, source = EXCLUDED.source,
        source_as_of = EXCLUDED.source_as_of, updated_at = EXCLUDED.updated_at
    WHERE user_profile.username IS DISTINCT FROM EXCLUDED.username
      AND user_profile.source_as_of <= EXCLUDED.source_as_of
  ```
- **Garde `source_as_of`** : un jeton encore valide mais **émis avant** un changement déjà intégré ne peut pas écraser une valeur plus récente (cas : renommement par un admin observé par la voie 2, puis requête avec l'ancien jeton). Les lignes `SEED` ont `source_as_of = epoch` (écrasables, jamais supprimées par la réconciliation). Dérive d'horloge API↔Keycloak : documentée (NTP).
- **Best-effort** : une exception DB est journalisée (WARN, métrique) et **n'échoue jamais** la requête d'authentification ; le cache n'est alimenté qu'après succès (la tentative suivante réessaie).
- Garantie : le créateur d'un quiz est enregistré par **sa propre requête `POST /api/v1/quizzes`** ⇒ pas de code dans `CreateQuiz`.

**Voie 2 — rattrapage Keycloak admin (tiers et absents), hors chemin de lecture**
- Adapter sortant `KeycloakAdminDirectory` (`RestClient`) : jeton `client_credentials` mis en cache jusqu'à expiration ; appels :
  - `GET /admin/realms/{realm}/admin-events?resourceTypes=USER&operationTypes=CREATE|UPDATE|DELETE&dateFrom=…&first=&max=` (modifications par un administrateur) ;
  - `GET /admin/realms/{realm}/events?type=UPDATE_PROFILE&type=DELETE_ACCOUNT&dateFrom=…` (modifications en self-service dans la console de compte — **nécessaires** : un auto-renommement fait hors API ne déclenche aucune requête avec jeton) ;
  - `GET /admin/realms/{realm}/users/{id}` (relecture d'état) et `GET …/users?first=&max=200&briefRepresentation=true` (scan).
- `CatchUpUserProfilesUseCase` (toutes les `events-poll-interval`, défaut **15 s**) : lit les événements depuis `events_cursor − events-overlap` (défaut 2 min, recouvrement : l'instant d'écriture d'un événement peut dépasser son `time`) ; extrait les **ids** concernés (indices uniquement) ; pour chacun, **relit l'état** : `200` ⇒ `upsert(source='KEYCLOAK', as_of = instant de réception de la réponse)` ; `404` ⇒ suppression de la ligne (sauf `SEED`). État lu plutôt que contenu d'événement : idempotent, indépendant de l'ordre, insensible aux doublons. Le curseur n'avance (monotone : `UPDATE … WHERE events_cursor < :new`) qu'après traitement réussi.
- `ReconcileUserProfilesUseCase` (au démarrage — asynchrone, après `ApplicationReadyEvent`, ne bloque pas le boot — puis toutes les `full-scan-interval`, défaut **6 h**) : scan paginé de tous les utilisateurs Keycloak ; upsert de chacun ; **suppression** des lignes non `SEED` absentes **uniquement si** le scan a abouti sans erreur **et** si la suppression retire ≤ 50 % des lignes non `SEED` (garde contre une réponse tronquée). Elle comble aussi les comptes jamais « vus » par l'API : c'est ce qui amène le miroir à **égalité d'ensemble** avec Keycloak.
- `UserProfileSyncScheduler` (`adapter.in.scheduler`, `@Profile("!cli")`, `@ConditionalOnProperty`) : `@Scheduled(fixedDelayString)` (pas de chevauchement sur une instance) ; multi-instance : upserts idempotents + curseur monotone ⇒ **pas de verrou requis** (double travail inoffensif).
- **Configuration** (`application.yml`, secrets par env) :
  ```yaml
  plantaludum.user.profile-sync:
    enabled: true
    keycloak: { base-url: ${KEYCLOAK_BASE_URL:http://localhost:8095}, realm: plantaludum, client-id: plantaludum-sync, client-secret: ${KEYCLOAK_SYNC_CLIENT_SECRET:} }
    events-poll-interval: PT15S
    events-overlap: PT2M
    full-scan-interval: PT6H
  ```
  `client-secret` vide ⇒ voie 2 désactivée, **WARN au démarrage**, jamais d'échec de boot (dev sans compte de service).
- **Prérequis Keycloak (hors dépôt, documentés dans `docs/keycloak-profile-sync.md`)** : événements admin activés (`adminEventsEnabled`) et événements utilisateur activés avec les types `UPDATE_PROFILE`, `DELETE_ACCOUNT` ; client confidentiel `plantaludum-sync` à compte de service avec les rôles `realm-management` : `view-users`, `view-events` ; secret fourni par l'environnement.
- **Spike T0 à faire avant implémentation** (Keycloak 26.0.1 du `docker-compose` dev) : format réellement accepté par `dateFrom` (date `yyyy-MM-dd` seule vs epoch ms — si jour seul, filtrage client par `time`), pagination des événements, représentation des `resourcePath`/`type`. Le design (indices → relecture d'état) y est insensible.

**Observabilité (nécessaire au guide §K)** : INFO au démarrage « rattrapage actif » (intervalles) ; WARN « rattrapage inactif : secret absent » ; INFO par réconciliation complète (vus, écrits, supprimés) ; INFO par sondage ayant appliqué au moins un changement ; WARN à chaque échec (cause, **jamais** le secret ni un jeton). `events_cursor` avance à **chaque sondage réussi, même sans événement**, ce qui en fait un témoin de vie.

**Limites assumées (documentées, mesurées)**
1. Modification par tiers : écart ≤ `events-poll-interval` + durée de traitement (≈ 15–20 s), **pas** un push ; réductible en tâche ultérieure par un SPI `EventListener` Keycloak (voir C1-B, non retenu).
2. Voie JWT : un renommement n'apparaît côté appelant qu'avec un **jeton renouvelé** (les claims sont figés à l'émission) ; la voie 2 couvre cet intervalle.
3. Garde d'horodatage : un jeton émis dans la fenêtre de lecture (ms) d'un snapshot peut être rejeté alors qu'il est plus frais ; le rattrapage suivant corrige.
4. Suppression : un jeton encore valide d'un compte supprimé peut ré-écrire sa ligne jusqu'à expiration ; la voie 2 la retire ensuite.
5. Sans compte de service ni événements Keycloak : seule la voie JWT s'applique (dégradation documentée, avertissement au démarrage).
6. Parité « d'ensemble » : garantie après la première réconciliation complète (démarrage), pas avant.

**Jamais dans le chemin de lecture** : le chemin `GET search/feed` ne touche que le miroir local (SQL) ; aucune de ces classes n'est atteignable depuis un workflow de lecture de `quiz` ; test d'architecture : `quiz` ne dépend d'aucun type `…user.adapter.out.keycloak`.

### C. Contrat inter-modules `user-api` → `quiz` (décision d'architecture, contestable C2)

```kotlin
// user-api : org.plantaludum.base.user.application.port.in.UserProfileApi.kt
data class GetUsernamesQuery(val userIds: Set<String>) : Query
data class FindUserIdsByNameQuery(val term: String, val limit: Int = FindUserIdsByNameQuery.DEFAULT_LIMIT) : Query  // DEFAULT_LIMIT = 500
data class UsernamesRetrievedEvent(val usernames: Map<String, String>) : AppEvent()          // id -> username ; absents = inconnus
data class UserIdsFoundEvent(val userIds: List<String>, val truncated: Boolean) : AppEvent()  // ordre (username, id) ; truncated = plafond atteint
interface UserProfileApi {
    suspend fun getUsernames(query: GetUsernamesQuery): Either<ApplicationError, UsernamesRetrievedEvent>
    suspend fun findUserIdsByName(query: FindUserIdsByNameQuery): Either<ApplicationError, UserIdsFoundEvent>
}
```
- Implémentation : `UserApiConfig` enregistre `UserProfileApi` dans `ModuleApiRegistry` (motif `FriendshipApi`) ; `LocalUserProfileApi` (`adapter.out.module`) et le bean dans `UserModuleAdapterConfig` ; `quiz` reçoit le bean par injection exactement comme `FriendshipApi`.
- **Pourquoi deux opérations de lecture sur ids plutôt qu'une jointure SQL entre modules** : (1) « chaque module Maven est une frontière » — joindre `user_profile` depuis le SQL de `quiz` ferait lire les tables d'un autre contexte, et figerait son schéma (`username_search`) dans `quiz` ; (2) précédent exact dans la base de code : les amis sont résolus par `FriendshipApi` puis injectés en `author IN (:friendAuthors)` ; (3) le contrat reste stable si le miroir change de forme (autre source, autre schéma) ; (4) coût : un aller-retour SQL supplémentaire (index GIN sur une table minuscule) — négligeable au volume MVP. **Contre-partie** : liste d'ids bornée (plafond 500, `truncated`) — voir limites.
- **Aucune opération d'écriture** dans le contrat (l'écriture du miroir est interne à `user`, voies JWT/rattrapage/seeder).
- `getUsernames` : `SELECT id, username FROM user_profile WHERE id IN (:ids)` — une requête par page ; `userIds` vide ⇒ résultat vide sans requête.
- **Échecs** : `findUserIdsByName` en échec ⇒ la recherche **échoue** (erreur applicative mappée) plutôt que de renvoyer silencieusement un sous-ensemble (même base de données que la requête principale : une panne ici est une panne globale) ; `getUsernames` en échec ⇒ **best-effort** (`authorName` null, motif `fetchTaxa`/previews) car pur enrichissement.
- Erreurs typées : `sealed interface UserProfileError : ApplicationError` (pas d'exception hors frontières, AGENTS.md).

### D. Recherche combinée titre OU auteur (module `quiz`)

1. `SearchQuizzesUseCase.execute` : après la résolution des amis, **si `name != null`** : `userProfileApi.findUserIdsByName(FindUserIdsByNameQuery(name))` → `QuizSearchCriteria.authorIdsMatchingName: Set<String>` (vide par défaut ; `truncated` ⇒ WARN journalisé). Le `UserProfileApi` est un nouveau paramètre du use case, câblé dans `QuizApiConfig`.
2. `QuizPersistenceAdapter.searchNative` — la tokenisation (`regexp_matches … '[[:alnum:]]+'`) passe par `FullTextSearch.tsQuerySql(":term")` (**source unique partagée** avec le miroir ; refactor neutre du code EXP-02A, couvert par ses tests ; contestable C7). `sqlFilter` :
   ```kotlin
   if (tsQuery != null) {
     var fts = "q.name_search @@ to_tsquery('simple', :tsQuery)"
     params["tsQuery"] = tsQuery
     if (criteria.authorIdsMatchingName.isNotEmpty()) {
       fts = "($fts OR q.author IN (:nameAuthors))"
       params["nameAuthors"] = criteria.authorIdsMatchingName
     }
     clauses += fts
   }
   // … filtres annexes inchangés …
   clauses += "($authorization)"   // TOUJOURS le dernier AND : la visibilité n'est jamais élargie
   ```
   Le OU est **confiné** dans la clause FTS ; `COUNT(*)`, la page d'ids et le rechargement utilisent le même `WHERE` ⇒ `totalElements` exact.
3. **Ordre sans `sort`** (contestable C5), seulement quand `authorIdsMatchingName` n'est pas vide (sinon SQL **identique** à EXP-02A) :
   ```sql
   ORDER BY (q.name_search @@ to_tsquery('simple', :tsQuery)) DESC,   -- titre d'abord
            ts_rank(q.name_search, to_tsquery('simple', :tsQuery)) DESC,
            q.created_at DESC, q.id ASC
   ```
   `false < true` en PostgreSQL ⇒ `DESC` place les correspondances titre avant les auteur-seul (rang 0) ; booléen **explicite** plutôt que de se reposer sur « un rang de correspondance est > 0 ». Ordre total (id en dernier). `sort` explicite : remplace la pertinence (inchangé).
4. **Authz × auteur** : le groupe d'autorisation est inchangé et ANDé ; un quiz PRIVATE d'un auteur correspondant n'est jamais listé pour un tiers (test croisé §J) ; le rechargement par ids de page ré-applique `authorizationCriteria` (défense en profondeur inchangée).
5. **`EXPLAIN` attendu** (volume dev enrichi ≥ 33 quiz) : au volume MVP le planificateur peut préférer un `Seq Scan` — comportement acceptable ; la preuve d'utilisabilité des index est faite avec `SET enable_seqscan = off` : `BitmapOr` de `Bitmap Index Scan on idx_quiz_name_search` et `Bitmap Index Scan on idx_quiz_author` (`author = ANY(…)`), puis `Bitmap Heap Scan` avec le filtre d'authz ; résolution des auteurs : `Bitmap Index Scan on idx_user_profile_username_search`. Résultats consignés dans `docs/liquibase-notes.md` ; aucun nouvel index sur `quiz`.

### E. `includeAuthor` / `authorName` (search + feed)

1. `quiz-api` : `SearchQuizzesQuery.includeAuthor: Boolean = false` ; `QuizDtoOut.authorName: String? = null` (**dernier paramètre**, défaut null ⇒ aucun appelant existant ne casse) avec `@get:Schema(description = "Username of the quiz author; only when includeAuthor=true and the author is a registered user; null otherwise (official or system quizzes, unknown author).", nullable = true)`.
2. `QuizController.search` : `@RequestParam(required = false, defaultValue = "false") includeAuthor` + `@Parameter(description=…)` (valeur = `username`, défaut, cas null) ; description de `name` mise à jour (« title **or author username** »). `feed-api` : `GetFeedQuery.includeAuthor` ; `FeedController` ajoute le paramètre ; `GetFeedUseCase.FetchLatestQuizzesStep` le relaie vers `SearchQuizzesQuery` — **seul point d'implémentation** pour les deux endpoints.
3. `SearchQuizzesUseCase` : si `includeAuthor` : `ids = page.items.filterIsInstance<UserRegisteredQuiz>().map { it.author.value }.distinct()` → **un** `getUsernames(ids)` (best-effort) → `toDtoOut(previews, taxa, authorNames)`. `EditorialQuiz` et `SystemGeneratedQuiz` ⇒ `authorName = null` par construction du mapper (Q5=B ; l'auteur éditorial n'est jamais interrogé). Sans `includeAuthor` : **aucun appel au miroir**.
4. Ni l'ordre, ni `totalElements`, ni les permissions ne dépendent de `includeAuthor` (appliqué après la requête de page).

### F. Création de quiz

Inchangée. L'invariant « un auteur communautaire créé après la feature a une ligne miroir » est une conséquence de la voie JWT (le `POST` est authentifié). Aucune modification de `CreateQuizCommand`, ni de la table `quiz`, ni de `EditorialQuizzesSeeder`.

### G. OpenAPI + SDK 0.4.0

1. Préalable : `git status --porcelain sdk/` vide ; **baseline sur `main` d'abord (diff vide)** avant toute modification (motif EXP-02B A2).
2. Régénération solidaire : `mvn -DskipTests install` avant relance, API locale sur le port attendu par `sdk/scripts/generate.sh`, `sdk/scripts/generate.sh` ; diff **restreint** : `includeAuthor` (search + feed, défaut false), `QuizDtoOut.authorName` (nullable), descriptions `name`/`includeAuthor`. Tout autre écart = arrêt et analyse. Test anti-dérive : `QuizContractDriftTest` étendu (`includeAuthor`/`authorName` présents dans `sdk/specs/api-docs.json`).
3. **Version** : `sdk/build.gradle.kts` porte **déjà `0.4.0`** (commit `0e44766`, non poussé, avec `fe600ae` ; tags existants : `sdk-v0.2.0`, `sdk-v0.3.0`). Aucun bump manuel de plus. **Ne pas lancer `sdk/scripts/release.sh minor`** : il lit `0.4.0`, produit **0.5.0**, committe, pousse `HEAD` et un tag `sdk-v0.5.0`. Procédure de publication retenue (**sous go explicite de l'utilisateur**, publication sortante) : après merge de la tranche sur `main` (qui inclut les commits de bump et la régénération) → vérifier `git log origin/main..main` → `git push origin main` → `git tag sdk-v0.4.0 <commit de la régénération>` → `git push origin sdk-v0.4.0` → `gh release create sdk-v0.4.0 --generate-notes` (le workflow `sdk-publish.yml` publie l'artifact). Évolution optionnelle (dette, hors tranche) : option `release.sh --current` pour publier la version déjà bumpée (C9).
4. README SDK : changelog 0.4.0 — **additif** ; client 0.3.0 non cassé (champ nullable, enums tolérants).
5. Publication **avant** la validation mobile (constitution) ; la validation mobile consomme le tag via l'`includeBuild` existant (checkout `sdk-v0.4.0` dans `api/`), comme pour 0.3.0.

### H. Seeders dev

1. **`common` : `DemoIdentities`** (`org.plantaludum.common.seeder`) : `AUTHOR_COUNT = 8`, `fun authorId(n: Int): String = UUID.nameUUIDFromBytes("demo-author:$n".toByteArray()).toString()`, `val authorUsernames = listOf("instelce", "élodie", "jane.doe", "marc_dupont", "lea-fleurs", "botaniste75", "camille", "pierre")` (accent, points, underscore, tiret — démonstration des scénarios US1.3/1.4). Placé dans `common` (type non-`Seeder`, donc hors du paquet `seeders` contraint par ArchUnit, motif `EditorialAuthor.kt` d'EXP-02B) : les deux seeders partagent **le pool sans dépendre l'un de l'autre** (contestable C8).
2. **`user:demo-user-profiles`** (`DemoUserProfilesSeeder`, DEV, `order = 20`, paquet `user.adapter.out.persistence.seeders`) : upsert des 8 lignes `(authorId(n), username)` avec `source = 'SEED'`, `source_as_of = epoch` ; `down` supprime exactement ces 8 ids. Idempotent. Les lignes `SEED` ne sont jamais supprimées par la réconciliation.
3. **`DemoQuizzesSeeder`** : `author = DemoIdentities.authorId(index % AUTHOR_COUNT)` (au lieu de `UuidGenerator.nextId()`) ⇒ 3–4 quiz par auteur ; ids de quiz **inchangés** ; `./seed replay quiz:demo-quizzes` documenté (les lignes existantes ont des auteurs aléatoires) puis `./seed up --type dev` pour `user:demo-user-profiles`. `down` quiz→user : ordre inverse de `order` déjà géré par le runner.
4. `EditorialQuizzesSeeder` : **inchangé**.
5. Tests : `DemoUserProfilesSeederTest` (8 lignes, `up`/`down` idempotents, `down` ne supprime pas une ligne `JWT` étrangère), `DemoQuizzesSeederTest` étendu (auteurs du pool, répartition), test `server` de cohérence : pour chaque quiz démo, l'auteur existe dans le miroir après `up` complet.
6. `docs/seeders.md` : nouveau seeder + `replay`.

### I. Déploiement, migration et rollback

- **Ordre** : (1) déployer l'API ; (2) `mvn -N liquibase:update` (changesets `user-profile-*`) ; (3) provisionner côté Keycloak événements + client de sync (variable `KEYCLOAK_SYNC_CLIENT_SECRET`) ; (4) la réconciliation de démarrage peuple le miroir. Rollback : `rollbackCount 4` (changelog `user` seul) puis ancienne API.
- **Fenêtre transitoire** (motif EXP-02B A11) : nouvelle API avant migration ⇒ la voie JWT échoue en best-effort (WARN, aucune requête perdue) mais `name=…` échoue (table absente) tant que la migration n'est pas passée : **déployer l'API puis migrer dans la même fenêtre** ; documenté dans `docs/liquibase-notes.md`.
- **Ancienne API sur base migrée** : sans effet (table additionnelle ignorée).
- Dépendance de changelog : `user-profile-1` redéfinit `plantaludum_unaccent` en `CREATE OR REPLACE` (tests de module `user` isolés : le changelog `quiz` n'est pas sur leur chemin) ; le master l'exécute après `quiz-4` ⇒ no-op.

### K. Guide de mise en place `docs/keycloak-profile-sync.md` (livrable explicite — exigence gate 2, FR-013)

Guide **pas à pas**, en français, suivable sans lire le code. Libellés de console à **vérifier sur Keycloak 26.0.1** pendant la rédaction (spike T0). Plan du document :

0. **À quoi ça sert** : les deux voies (jeton, immédiate ; rattrapage, 15 s) et ce qui marche sans configuration. Prérequis : accès administrateur au royaume `plantaludum` (dev : `http://localhost:8095`), migration `user-profile-*` passée.
1. **Activer les événements** — *Realm settings → Events* : dans *User events settings*, activer *Save events* et vérifier que les types `UPDATE_PROFILE` et `DELETE_ACCOUNT` sont enregistrés ; dans *Admin events settings*, activer *Save events*. Enregistrer les deux.
2. **Créer le client** — *Clients → Create client* : type OpenID Connect, Client ID `plantaludum-sync` ; *Client authentication* activé (client confidentiel) ; flux *Standard* et *Direct access grants* désactivés.
3. **Activer le compte de service** — dans les flux d'authentification du client, cocher *Service accounts roles* ; enregistrer.
4. **Donner les rôles** — onglet *Service accounts roles → Assign role*, filtrer par client : `realm-management` → `view-users` et `view-events`, **et aucun rôle d'écriture**.
5. **Fournir le secret** — onglet *Credentials* du client : copier le secret dans la variable d'environnement `KEYCLOAK_SYNC_CLIENT_SECRET` (et `KEYCLOAK_BASE_URL` hors dev), en local avant de lancer le serveur, en production dans la configuration de la plateforme ; **jamais** dans le dépôt. Redémarrer l'API.
6. **Vérifier que la sync tourne** :
   - droits : commandes `curl` fournies (jeton `client_credentials`, puis `GET …/admin-events?max=1`, `…/events?max=1`, `…/users?max=1` ⇒ 200) ;
   - **logs** : message « rattrapage actif », puis résumé de la réconciliation de démarrage ; aucun WARN `profile sync` répété ;
   - **santé** : `GET /actuator/health` ⇒ `UP` confirme que l'API tourne, **pas** que la sync tourne ; l'état de la sync se lit dans `SELECT events_cursor, last_full_scan_at FROM user_profile_sync_state;` (`events_cursor` doit avancer toutes les 15 s environ) ;
   - test de bout en bout : renommer un compte de test par la console admin, puis par la console de compte ; `user_profile` suit en 15 à 20 s.
7. **Dépannage** : 401 (secret ou client), 403 (rôle manquant), événements vides (étape 1), miroir figé (logs, curseur).
8. **Limites assumées** : écart de 15 à 20 s pour une modification par un tiers (pas de push) ; côté appelant, immédiat après renouvellement du jeton ; **sans compte de service**, dégradation propre (démarrage OK, WARN, voie jeton seule, recherche par nom fonctionnelle sur le miroir, fraîcheur réduite) ; les autres limites de §B.

## Rollback et risques

| Risque | Mitigation |
|---|---|
| « Temps réel » compris comme push | Limites §B explicites ; SC-007 mesurable ; alternative SPI documentée (C1) |
| Jeton périmé écrase une valeur récente | garde `source_as_of ≤ iat` + test à horloge injectée |
| Réponse Keycloak tronquée ⇒ suppressions massives | suppression seulement sur scan complet + garde 50 % + `SEED` exclu |
| Keycloak indisponible | hors chemin de lecture ; sync idempotente et rattrapante ; WARN |
| Secret client Keycloak | variable d'environnement, jamais dans le dépôt ; vide ⇒ voie JWT seule |
| Liste d'ids d'auteurs très grande | plafond 500 + `truncated` + WARN ; sans effet à l'échelle MVP (C2) |
| Dérive de tokenisation titre ↔ miroir | `FullTextSearch` source unique + test à corpus commun |
| Dérive de `plantaludum_unaccent` (2 changelogs) | test anti-dérive : corps identiques (C6) |
| Fuite de visibilité via la recherche par auteur | OU confiné dans la clause FTS, authz dernier AND, tests croisés |
| Écriture DB dans le thread d'authentification | cache d'évitement d'écriture ; best-effort ; threads virtuels |
| Release SDK qui produit 0.5.0 | procédure manuelle §G ; mention dans le README SDK |

## Complexity Tracking

| Ajout | Pourquoi | Alternative plus simple rejetée |
|---|---|---|
| Miroir `user_profile` + sync à deux voies | **décision utilisateur Q2=B** (parité avec Keycloak) | dénormalisation `quiz.author_name` (proposition A du draft, rejetée par l'utilisateur) |
| Contrat `UserProfileApi` (2 lectures) | frontière de modules (§C) | jointure SQL `quiz ⋈ user_profile` (couplage de schéma entre contextes) |
| Relecture d'état plutôt que contenu d'événements | idempotence, indépendance de l'ordre | appliquer le payload des événements (fragile, dépend de `includeRepresentation`) |
| `source_as_of` | éviter l'écrasement par jeton périmé | dernier-écrit-gagne (corruption silencieuse) |
| `FullTextSearch` partagé | une seule tokenisation pour titre et auteur | SQL dupliqué dans deux modules |
| `DemoIdentities` dans `common` | seeders de deux modules sans dépendance croisée | seeder `quiz` écrivant dans `user_profile` (viole la frontière) ou API d'écriture exposée à tous |

## Gates

1. Par lot : `mvn -pl user -am test` → `mvn -pl quiz -am test` → `mvn -pl feed -am test` → `mvn -pl server test` (seeders, ArchUnit global).
2. Avant commit final de la tranche : **`mvn clean test`** complet depuis `api/` (leçon EXP-02A : `kotlin-ic` peut masquer une erreur).
3. Relance locale : `mvn -DskipTests install`, relance du serveur, `curl` health, `mvn -N liquibase:update`, `./seed up --type prod`, `./seed replay quiz:demo-quizzes`, `./seed up --type dev`, curls : `name=<username du pool>`, `name=…&includeAuthor=true`, `feed?includeAuthor=true`, `EXPLAIN` (§D.5).
4. Régénération SDK : diff restreint (§G.2) ; `./gradlew build` dans `sdk/`.
5. Validation sync (manuelle, Keycloak dev) : renommer un compte par la console admin → le miroir suit en ≤ 15 s ; renommer par la console de compte → idem ; requête avec jeton renouvelé → immédiat.

### J. Plan de tests

**Unitaires** : `RecordSeenUserUseCase` (cache : pas d'écriture si inchangé ; écriture si changé ; erreur DB avalée + journal ; garde d'horodatage avec `Clock` injectée) ; `CatchUpUserProfilesUseCase` (événements → ids → relecture ; 200 ⇒ upsert ; 404 ⇒ suppression ; `SEED` préservé ; curseur monotone et avancé seulement après succès ; doublons/ordre quelconque) ; `ReconcileUserProfilesUseCase` (insertion des absents, correction des divergents, suppression conditionnée : scan complet **et** ≤ 50 % ; scan interrompu ⇒ aucune suppression) ; `FullTextSearch` (corpus : accents, `%_!`, ponctuation, mot vide) ; mapper `toDtoOut` (`authorName` : `UserRegisteredQuiz` avec/sans nom, `EditorialQuiz` ⇒ null, `SystemGeneratedQuiz` ⇒ null) ; `SearchQuizzesUseCase` (sans `name` ⇒ pas d'appel `findUserIdsByName` ; sans `includeAuthor` ⇒ pas d'appel `getUsernames` ; échec de résolution ⇒ erreur ; échec d'enrichissement ⇒ noms null).

**Intégration (Testcontainers, SQL réel)** : *miroir* `UserProfilePersistenceAdapterArrowContractTest` (upsert conditionnel ; FTS : `jane.doe` trouvé par `jane`/`doe`/`jane doe`/`jane.doe`, `élodie`↔`elodie`, préfixe, ET multi-mots ; `getUsernames` groupé ; plafond/`truncated` ; ordre `(username, id)`) ; *migration* classe dédiée (update → `rollbackCount(4)` module-local → état exact → update ; table `quiz` inchangée vérifiée) ; *quiz* `QuizPersistenceAdapterArrowContractTest` étendu : **OR titre/auteur, unions exactes, `totalElements` exact, ordre titre-d'abord, pages stables**, **authz × nom d'auteur** (anonyme = GLOBAL seul ; PRIVATE d'un auteur correspondant : invisible aux tiers, visible à l'auteur ; FRIEND : visible aux amis seulement ; `author=<id>` + `name` ; `type`, `taxonId`, tri explicite combinés) ; **`name=<auteur>` × `sort=POPULARITY`** et **`name=<auteur>` × `sort=PLANT_COUNT`** (union exacte titre ∪ auteur, `totalElements` exact, ordre du tri demandé respecté et non celui de la pertinence, authz inchangée) ; SQL **identique** à EXP-02A quand `authorIdsMatchingName` est vide (non-régression « pres fleur ») ; *Keycloak simulé* `KeycloakAdminDirectoryTest` (token, pagination, erreurs 401/5xx, 404) + test d'intégration de bout en bout : rename par tiers ⇒ miroir à jour en ≤ intervalle (SC-007b) ; *web* `QuizSearchControllerTest`/`FeedControllerTest` : `includeAuthor` true/false × search/feed, défaut false, `authorName` absent/null sans le paramètre, `EDITORIAL` ⇒ null ; *seeders* (§H.5).

**Architecture** : ArchUnit `user` (nouveaux paquets, `adapter.out.keycloak` indépendant de `adapter.out.persistence`, `application` sans dépendance vers `adapter`) ; test « `quiz` n'importe aucun type de `user` hors `user-api` » (déjà imposé par Maven, ajouté en garde-fou) ; anti-dérive contrat (OpenAPI régénéré contient `includeAuthor`/`authorName`) ; anti-dérive `plantaludum_unaccent` (corps `quiz-4` == `user-profile-1`).

**Dégradation (comportements verrouillés)** :
- (a) **Sans compte de service** (`client-secret` vide) : le démarrage réussit, un WARN est journalisé, la voie 2 est inactive (aucun appel à l'API admin) ; la recherche par nom **reste fonctionnelle** sur le miroir local (voie JWT et lignes existantes) — seule la fraîcheur est dégradée.
- (b) **Fenêtre transitoire, table `user_profile` absente** (API déployée avant la migration) : voie JWT et scheduler en best-effort (WARN, aucune requête d'authentification perdue, aucun crash) ; la recherche avec `name` échoue proprement (erreur applicative typée, comportement C10 assumé).

**Hors automatisation** : gate 5 (Keycloak dev réel) ; `EXPLAIN` consigné.

## Stratégie de branches et commits

Branche `feat/exp-02c-rechercher-quiz-par-auteur` (api). Commits conventionnels séparés : `feat(user): mirror keycloak profiles in user_profile` ; `feat(user): sync the profile mirror from jwt claims and keycloak admin` ; `feat(user): publish UserProfileApi` ; `feat(quiz): search quizzes by author username` ; `feat(quiz): add includeAuthor and authorName` ; `feat(seed): demo author pool` ; `chore(sdk): regenerate 0.4.0` ; `docs(user): keycloak sync and liquibase notes`. Aucun commit sans gate verte ; aucun commit en phase plan ; **les commits locaux `fe600ae`/`0e44766` ne sont ni réécrits ni poussés par la tranche** (poussés uniquement au go de publication, §G.3).

## Ordre d'exécution

0. **T0 spike** Keycloak admin/events (format `dateFrom`, pagination) sur l'instance dev 26.0.1.
1. **A + `FullTextSearch` + contrat `UserProfileApi` + voie JWT + seeders user** → gate `user`.
2. **D + E** (recherche combinée, `includeAuthor`, feed) → gates `quiz`, `feed`.
3. **Voie 2** (client Keycloak, rattrapage, réconciliation, scheduler) → gate `user` ; gate 5 manuelle.
4. **H** (seeder quiz) → gate `server` ; relance locale + `EXPLAIN`.
5. `mvn clean test` complet.
6. **G** (régénération SDK) → build SDK ; **publication 0.4.0 sous go explicite** avant la validation mobile.
7. Flow-back documentaire.

## Flow-back documentaire (clôture obligatoire de la tranche)

- `specs/EXP-02A-rechercher-quiz/` (spec/plan) : la décision « titre seul » est **élargie** — `name` = titre **ou** `username` d'auteur ; tokenisation partagée via `FullTextSearch` ; la note « recherche multi-champs rejetée » visait titre + espèces.
- `specs/EXP-02B-filtrer-trier-quiz/` : mention que `QuizDtoOut` expose désormais `authorName` (sur demande) ; l'invariant « aucun nom d'auteur exposé » est levé.
- `specs/EXP-01-parcourir-quiz/` : enveloppe et permissions inchangées ; les quiz du feed peuvent porter `authorName` (sur demande). Le volet mobile (`mobile/specs/001-parcourir-quiz-disponibles/` : carte enrichie + cache v3) est porté par le flow-back du plan mobile, également obligatoire.
- `QuizController.kt` + OpenAPI + SDK : description `name` mise à jour (régénérée).
- `docs/liquibase-notes.md` : `user-profile-1..4`, rollbacks, ordre de déploiement, fenêtre transitoire, `EXPLAIN` ; `docs/keycloak-profile-sync.md` (nouveau, **livrable explicite exigé à la gate 2** : guide de mise en place pas à pas selon §K, incluant la procédure de gate 5) ; `docs/seeders.md` ; `docs/modulith.md` (contrat `UserProfileApi`) ; `docs/roles-and-permissions.md` si pertinent.
- `specs/EXP-02C-…/` : résultats (`EXPLAIN`, diff SDK, mesure SC-007), écarts éventuels.

## Choix contestables (gate 2)

- **C1 — Mécanisme de synchronisation « temps réel »** *(le plus structurant)*. **Retenu (A)** : voie JWT immédiate + rattrapage par sondage des événements Keycloak (15 s) + réconciliation complète (6 h) — aucun artefact à déployer dans Keycloak, mais **écart borné, pas un push**, et prérequis de configuration Keycloak (événements + compte de service). **B** : SPI `EventListenerProvider` poussant vers un endpoint interne de l'API — vrai temps réel (sub-seconde), mais exige un JAR Java dans Keycloak (dossier `providers/` déjà monté en dev), un secret partagé et un endpoint non-public sécurisé, et couple les déploiements. **C** : voie JWT seule — plus simple, mais laisse stale tout compte qui ne se connecte pas (viole l'exigence de parité). Recommandation : A pour la v1, B comme évolution si 15 s est jugé insuffisant. **Décision actée (gate 2, 2026-12-07) : A approuvé (rattrapage 15 s), avec un guide de mise en place pas à pas (§K, FR-013).**
- **C2 — Forme du contrat** : résolution d'ids (`findUserIdsByName`) + lookup groupé (`getUsernames`) vs jointure SQL cross-module vs port « chercher les quiz de ces auteurs ». Plafond **500** ids : arbitraire (seuil MVP) ; au-delà, troncature journalisée (alternative : erreur ou liste complète non bornée).
- **C3 — Périmètre du miroir** : `username` seul (minimisation, profil privé) vs « mêmes données » élargies (prénom/nom/e-mail). Aucune de ces données n'est cherchée ni affichée.
- **C4 — Suppression de compte** : la ligne miroir est supprimée ⇒ les quiz de l'auteur perdent leur nom (anonymisation de fait) ; alternative : conserver le dernier `username`.
- **C5 — Expression de l'ordre combiné** : booléen explicite `(name_search @@ q) DESC` avant `ts_rank` (retenu) vs s'appuyer sur `ts_rank = 0` des auteur-seul vs `setweight` d'un vecteur composite.
- **C6 — `plantaludum_unaccent` redéfinie dans `user`** (`CREATE OR REPLACE`, corps identique, test anti-dérive) vs changelog `common` partagé (touche des changesets existants) vs précondition + ordre du master (casse les tests de module isolés).
- **C7 — Refactor `FullTextSearch` dans `common`** (touche le code EXP-02A, neutre, couvert) vs dupliquer le SQL de tokenisation.
- **C8 — Pool d'auteurs démo dans `common` (`DemoIdentities`)** vs seeder `quiz` appelant une API d'écriture de profil vs duplication du littéral + test.
- **C9 — Publication du SDK** : tag manuel `sdk-v0.4.0` sur le commit de régénération (retenu) ; `release.sh minor` produirait 0.5.0 ; modifier `release.sh` est hors tranche.
- **C10 — Échec de la résolution d'auteurs** : la recherche échoue (retenu) vs dégradation silencieuse sur le titre seul.
- **C11 — Garde `source_as_of`** : horodatage de réception de la lecture Keycloak (sur-déclare la fraîcheur de quelques ms, retenu) vs horodatage de début de requête (risque d'écrasement).
- **C12 — Intervalle de réconciliation complète (6 h) et garde de suppression (50 %)** : valeurs de départ, configurables.
- **C13 — Conservation des commits de bump locaux** : la tranche les suppose présents sur `main` et ne les modifie pas ; ils seront poussés avec le merge, au go de publication.

## Relu pour établir ce plan

`api/AGENTS.md`, `.specify/memory/constitution.md` (api, mobile), `specs/EXP-02B-filtrer-trier-quiz/plan.md` et `spec.md` (en-tête), `mobile/specs/003-filtrer-trier-quiz/plan.md`, code : `QuizPersistenceAdapter` (search/searchNative/sqlFilter/orderBy), `SearchQuizzesUseCase`, `QuizSearchCriteria`, `QuizController` (paramètres), `GetFeedUseCase`, `FeedController`, `DemoQuizzesSeeder`, `Seeder`, `SecurityConfig`, `KeycloackJwtAuthenticationConverter`, `AuthenticatedUser`, `FriendshipApi`/`LocalFriendshipApi`/`UserApiConfig`/`UserModuleAdapterConfig`, changelogs `quiz-3..6` et `user`, `docs/liquibase-notes.md` (sections EXP-02A), `sdk/scripts/release.sh`, `sdk/build.gradle.kts`, tags et `git log origin/main..main`, `dev/docker-compose.yaml` (Keycloak 26.0.1), harnais de tests Liquibase (`user` charge son seul changelog). **Non vérifié dans ce plan** (couvert par T0) : comportement exact des API événements Keycloak 26.0.1.
