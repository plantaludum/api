# Feature Specification: EXP-02C — Tranche API « Recherche de quiz par nom d'auteur + informations d'auteur optionnelles »

**Feature Branch**: `feat/exp-02c-rechercher-quiz-par-auteur` (à créer en phase implement — **aucune branche créée** à ce stade)

**Produit (ID stable)**: `EXP-02C` (Linear **PLANT-50** parent, **PLANT-52** tranche API ; miroir `mobile/specs/004-rechercher-quiz-par-auteur/spec.md`). L'identifiant continue la séquence `EXP-02A`/`EXP-02B` de l'épic « Explorer les Quiz » ; ce choix de numérotation est une décision de spécification, contestable à la relecture.

**Created**: 2026-12-06 | **Updated**: 2026-12-07 (décisions clarify gate 1 intégrées ; `plan.md` écrit)

**Status**: **Approved** — décisions utilisateur du **2026-12-06 (gate 1, Q1..Q6)** intégrées ci-dessous ; `plan.md` écrit en phase `speckit.plan` ; **gate 2 approuvée le 2026-12-07** (amendements intégrés) ; aucun code, aucune branche, aucun commit, aucune migration appliquée.

**Input**: Linear PLANT-50 / PLANT-52 — « En tant qu'utilisateur, je veux rechercher des quiz en écrivant le nom d'un auteur, afin de trouver rapidement les quiz créés par la communauté. » Critères : (1) prendre en compte le nom de l'auteur dans la recherche de quiz ; (2) voir l'auteur du quiz sur la carte si le quiz n'est pas un quiz système (maquette Figma, côté mobile) ; (3) ajouter un paramètre booléan dans l'API pour renvoyer les informations de l'auteur dans la réponse.

## Contexte

EXP-02C est une feature **transverse** `api` + `mobile`. Cette tranche API porte les trois fondations du critère PLANT-50 : la **sémantique de recherche** (le nom d'auteur devient cherchable), la **source du nom** (inexistante côté API aujourd'hui : le nom d'un utilisateur ne vit que dans Keycloak, hors de portée du module `quiz`) et le **paramètre booléan d'enrichissement** de la réponse (PLANT-52). La carte mobile (PLANT-51) consomme le résultat via le SDK régénéré.

Rappel PLANT-11 : les quiz `SYSTEM_GENERATED` n'ont **jamais** d'auteur (`quiz.author` NULL, `assigned_to` porté à la place) et ne sont **jamais listés** par la recherche (l'authz porte sur `author`). Les quiz `EDITORIAL` (officiels) ont un auteur éditorial synthétique **sans compte** : par la décision Q5=B ils **n'ont pas de nom** (badge « Officiel » côté mobile). « Voir l'auteur si le quiz n'est pas un quiz système » se réduit donc, côté API, aux quiz `USER_REGISTERED`.

**Exigence forte de l'utilisateur (Q2=B)** : « la synchronisation avec Keycloak doit être en temps réel, c'est-à-dire que les données de la base de données plantaludum doivent être les mêmes que celles de la base keycloak. » Keycloak n'a pas de push natif ; la spec traduit l'exigence en une garantie **mesurable** (voir FR-003 et §Limites assumées) et le plan en documente honnêtement le mécanisme et ses limites.

## Décisions actées (gate 1 — utilisateur, 2026-12-06)

| # | Décision | Effet API |
|---|---|---|
| Q1=A | `name` devient une FTS **combinée titre OU auteur** | un seul champ de recherche côté client, aucun nouveau paramètre ; sémantique `name` élargie et documentée (EXP-02A restait sur le titre seul — flow-back) |
| Q2=B | **Miroir local `user_profile`** (module `user`) — *remplace la proposition A du draft (dénormalisation `quiz.author_name`)* | table + changesets dans le module `user` ; synchronisation « temps réel » avec Keycloak ; recherche FTS sur le miroir ; `authorName` résolu par lookup groupé local ; Keycloak **jamais** dans le chemin de lecture ; aucune colonne ajoutée à `quiz` |
| Q3=A | La valeur cherchée/affichée = **`username`** (pseudonyme) | seul champ miroir fonctionnel ; cohérent avec l'écran Profil et le MVP « profil privé » |
| Q4=A | **`includeAuthor`** (défaut `false`) sur `GET /api/v1/quizzes/search` **et** `GET /api/v1/feed` ; champ plat **`authorName: String?`** sur `QuizDtoOut` | convention `includeTaxon`/`includeTaxonPreview` ; OpenAPI + SDK régénérés ensemble → **0.4.0** (tag `sdk-v0.4.0`), montée **additive**, publiée **avant** la validation mobile ; les 2 commits de bump locaux (`fe600ae`, `0e44766`, non poussés) sont pris en compte, **non touchés** |
| Q5=B | **Badge « Officiel » sans nom** — *remplace la proposition A du draft (`author_name = 'Plantaludum'`)* | **aucun backfill** ; `EDITORIAL` ⇒ `authorName` null ; « plantaludum » n'est **pas** cherchable par nom d'auteur ; le changeset de backfill du draft est **abandonné** |
| Q6=A | (mobile) nom brut + icône `circle-user-round` | aucun impact API |

## État des lieux (lecture seule, `main@0e44766`, 2026-12-06 — relu le 2026-12-07)

### Recherche (EXP-01 + EXP-02A + EXP-02B, toutes mergées sur `main`)

- `GET /api/v1/quizzes/search` (`QuizController.search`) : `permitAll` (anonyme = GLOBAL), paramètres `name`, `visibility`, `type`, `author` (filtre **exact par id**), `taxonId`, `createdAfter/Before`, `sort` (optionnel sans défaut), `direction` (défaut DESC), `page`, `size`, `includeTaxonPreview` (défaut false), `includeTaxon` (défaut false). Les deux booléans d'enrichissement sont le **précédent de nommage** pour `includeAuthor`.
- FTS titre (EXP-02A) : colonne générée `quiz.name_search` (`to_tsvector('simple', plantaludum_unaccent(name))` STOCKÉE) + index GIN `idx_quiz_name_search` (changeSets `quiz-3`/`quiz-4`/`quiz-5`) ; `tsquery` construite **en SQL** (tokenisation `[[:alnum:]]+`, `string_agg(token || ':*', ' & ')`), ET strict + préfixes, config `simple`, `unaccent` conservé.
- Adapter (`QuizPersistenceAdapter.search`/`searchNative`) : branche SQL **native** quand `name` est présent ou tri d'agrégat ; `sqlFilter` est la **source unique** des filtres natifs ; authz obligatoire `(GLOBAL OR author = caller OR (FRIEND AND author IN amis))` TOUJOURS ANDée — **un nouveau filtre ne doit jamais élargir la visibilité** ; ordre sans `sort` : `ts_rank DESC, created_at DESC, id ASC` ; rechargement défense en profondeur par ids de page. Précédent de résolution inter-modules : `friendIds` résolus par le use case via `FriendshipApi` (user-api) puis `author IN (:friendAuthors)` dans le SQL de `quiz`.
- `QuizSearchCriteria` (port out) : le critère `authorId` (filtre exact) **existe déjà** (« Mes quiz » côté mobile).

### Auteur : stockage actuel

- `quiz.author VARCHAR(255)` **nullable, sans clé étrangère** : id utilisateur (sujet Keycloak) pour `USER_REGISTERED`, auteur éditorial `438bc830-df5e-3c75-baad-be64b1f08d1e` pour `EDITORIAL`, NULL pour `SYSTEM_GENERATED`. Index `idx_quiz_author`.
- **`QuizDtoOut` expose déjà `author: String?` (l'id), jamais le nom.**

### Le nom d'un utilisateur : Keycloak uniquement, aucun miroir local (état avant EXP-02C)

- Le module `user` ne persiste **aucune ligne utilisateur** : `db.changelog-user.yaml` n'inclut que `friendship` et `block`. Tables `user_friendship`, `user_block` (préfixe `user_`).
- Les noms arrivent par les **claims du JWT de l'appelant** uniquement (`KeycloackJwtAuthenticationConverter` : `preferred_username`, `given_name`, `family_name` → `AuthenticatedUser`), converti **à chaque requête portant un jeton**, y compris sur les routes `permitAll` search/feed (le resource server traite tout jeton présent).
- Conséquence : l'API ne peut ni afficher ni chercher le nom de l'auteur d'un quiz communautaire (un tiers). Le miroir de cette tranche comble ce manque.
- Seeders : `DemoQuizzesSeeder` (DEV) écrit `author = UuidGenerator.nextId()` — UUID **aléatoires sans compte Keycloak** ; `EditorialQuizzesSeeder` (PROD) écrit l'auteur éditorial synthétique. Aucun nom n'existe en dev : le seeder dev doit écrire aussi les lignes du miroir.

### Feed et SDK

- `GET /api/v1/feed` est un **read-through sur `searchQuizzes`** (`GetFeedUseCase.FetchLatestQuizzesStep`, `sort=CREATED_AT DESC`) ; items = `FeedItemDtoOut(type = QUIZ, quiz = QuizDtoOut)`, le `QuizDtoOut` y étant embarqué tel quel. **Un seul point d'implémentation** pour l'enrichissement auteur sur les deux endpoints.
- SDK : **0.3.0 publié** (tag `sdk-v0.3.0`) ; `sdk/build.gradle.kts` porte déjà `0.4.0` — **main local ahead 2 sur origin/main** (`fe600ae` fix du script de release, `0e44766` bump 0.4.0), **non poussés, à signaler au lead**. Les enums du SDK sont désormais tolérants (`UNKNOWN_DEFAULT_OPEN_API`, commit `b97f6c6`, dette C-A4 d'EXP-02B soldée). **Piège de publication** : `sdk/scripts/release.sh` *incrémente* la version lue (0.4.0 → 0.5.0 pour `minor`) et pousse `HEAD` ; il ne doit **pas** être utilisé tel quel pour 0.4.0 (voir plan §SDK).
- `git status` api : seuls `.specify/presets/`, `.specify/workflows/.cache/` et `specs/EXP-02C-…` non trackés (laissés ainsi).

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Rechercher des quiz par le nom de leur auteur (Priority: P1 — critère PLANT-50.1)

Un utilisateur tape un nom d'auteur dans la recherche de quiz ; les quiz **visibles pour lui** dont l'auteur porte ce `username` sont retournés, dans l'ordre de pertinence établi par EXP-02A/02B (titre d'abord).

**Why this priority**: critère 1 de PLANT-50 ; seul **changement de comportement** de la recherche.

**Independent Test**: base dev avec les seeders enrichis (profils miroir déterministes) ; `GET /api/v1/quizzes/search?name=<username>` retourne exactement les quiz visibles de cet auteur ; `?name=pres fleur` retourne toujours « Les fleurs des prés » (critère EXP-02A inchangé).

**Acceptance Scenarios**:

1. **Given** un quiz communautaire visible dont l'auteur a `username = 'instelce'` dans le miroir, **When** `name=instelce` est appelé, **Then** le quiz est retourné ; un quiz d'un autre auteur ne l'est pas.
2. **Given** `name=instel`, **When** la recherche s'exécute, **Then** le quiz est retourné (préfixe par mot, comme le titre).
3. **Given** un auteur `Élodie` (miroir) et `name=elodie` ou `ELODIE`, **When** la recherche s'exécute, **Then** il correspond (casse et accents ignorés, `unaccent` partagé).
4. **Given** un `username` à séparateurs (`jane.doe`, `marc_dupont`, `lea-fleurs`), **When** `name` vaut `jane`, `doe`, `jane doe`, `jane.doe`, **Then** il correspond dans tous les cas (la tokenisation du vecteur miroir est alignée sur celle de la requête — `[[:alnum:]]+`).
5. **Given** un terme dont les mots matchent le titre **et** un auteur, **When** la recherche s'exécute, **Then** les deux ensembles sont retournés (OU entre champs, ET strict entre mots **au sein d'un même champ**).
6. **Given** l'ordre sans `sort`, **When** des quiz matchent le titre et d'autres l'auteur seulement, **Then** les correspondances **titre** arrivent d'abord (pertinence `ts_rank(name_search)` décroissante), puis les correspondances auteur-seul par `created_at DESC, id ASC` ; ordre total déterministe, pages stables.
7. **Given** un quiz PRIVATE d'un auteur correspondant au terme, **When** un autre utilisateur (non ami) cherche ce nom, **Then** le quiz n'est **jamais** retourné (l'authz ANDée prime) ; l'auteur lui-même le retrouve ; un quiz FRIEND est retourné aux seuls amis.
8. **Given** `name=…` combiné à `type`, `sort`, `taxonId`, `author`, **When** la recherche s'exécute, **Then** tous les filtres s'appliquent (ET) et le tri explicite est honoré (EXP-02B inchangé) ; `totalElements` est exact.
9. **Given** un auteur **sans ligne miroir** (jamais vu, ou compte supprimé), **When** la recherche par nom s'exécute, **Then** ses quiz ne sont pas retournés par le nom (ils restent trouvables par titre) — dégradation documentée.
10. **Given** `name=plantaludum`, **When** la recherche s'exécute, **Then** les quiz `EDITORIAL` ne sont **pas** retournés *par le nom d'auteur* (Q5=B ; seul un titre qui contiendrait le mot les retournerait).
11. **Given** un terme qui ne correspond à aucun auteur du miroir, **When** la recherche s'exécute, **Then** la branche auteur est omise et le comportement est strictement celui d'EXP-02A (titre seul).

### User Story 2 - Paramètre booléan d'enrichissement auteur (Priority: P1 — critère PLANT-50.3, PLANT-52)

Un client demande explicitement les informations d'auteur : chaque quiz de la réponse porte en plus le `username` de son auteur, quand il est connu ; sans le paramètre, la réponse est strictement celle d'aujourd'hui.

**Why this priority**: critère 3 de PLANT-50 ; seul ajout de **contrat** de la tranche.

**Independent Test**: `GET /api/v1/quizzes/search?includeAuthor=true` (et `GET /api/v1/feed?includeAuthor=true`) : chaque item `USER_REGISTERED` du jeu dev enrichi porte `authorName` non null ; sans le paramètre, `authorName` est null/absent partout et la réponse est comparable à celle d'EXP-02B hormis le nouveau champ.

**Acceptance Scenarios**:

1. **Given** `includeAuthor=true`, **When** la réponse est inspectée (search **et** feed), **Then** chaque `QuizDtoOut` `USER_REGISTERED` porte `authorName: String?` = `username` du miroir (null si aucune ligne miroir).
2. **Given** `includeAuthor` absent (défaut false), **When** la réponse est inspectée, **Then** `authorName` est null sur tous les items et **aucune lecture du miroir n'a lieu** ; aucun autre champ ne change.
3. **Given** un quiz `EDITORIAL` (ou tout quiz non `USER_REGISTERED`), **When** `includeAuthor=true`, **Then** `authorName` est null (Q5=B) ; `author` reste l'auteur éditorial.
4. **Given** une page de N quiz, **When** `includeAuthor=true`, **Then** les noms sont résolus par **une seule requête groupée** (`id IN (…)`) sur le miroir — jamais de N+1, **jamais d'appel à Keycloak**.
5. **Given** le contrat publié, **When** l'OpenAPI et le SDK sont inspectés, **Then** ils décrivent `includeAuthor` (search + feed, défaut false) et `authorName` (nullable) ; le SDK est régénéré **ensemble** et publié en **0.4.0** (tag `sdk-v0.4.0`) **avant** la validation mobile.
6. **Given** un client SDK **0.3.0** existant, **When** il appelle l'API déployée sans `includeAuthor`, **Then** il désérialise sans erreur (champ nullable absent, `ignoreUnknownKeys`) — montée **additive**.
7. **Given** `includeAuthor=true` avec tri d'agrégat ou filtres, **When** la recherche s'exécute, **Then** l'enrichissement ne change ni l'ordre, ni `totalElements`, ni les permissions.

### User Story 3 - Le miroir des profils reste identique à Keycloak (Priority: P1 — exigence Q2=B)

Le module `user` maintient `user_profile` (id Keycloak + `username`) de sorte que, **en régime établi**, chaque ligne du miroir porte exactement la valeur courante dans Keycloak.

**Why this priority**: exigence forte de l'utilisateur ; condition de justesse de la recherche et de l'affichage.

**Independent Test**: (a) une requête authentifiée d'un utilisateur dont le miroir est absent ou périmé met le miroir à jour **avant** la fin de la requête ; (b) un renommement par un tiers (admin Keycloak) est reflété dans le miroir en moins de l'intervalle de rattrapage configuré (défaut 15 s) ; (c) une réconciliation complète ramène le miroir à l'état de Keycloak.

**Acceptance Scenarios**:

1. **Given** un utilisateur authentifié dont la ligne miroir est absente, **When** n'importe quelle requête portant son jeton atteint l'API (y compris `permitAll` search/feed avec jeton), **Then** la ligne `(id = sub, username = preferred_username)` est écrite avant la réponse (upsert immédiat, zéro dépendance externe).
2. **Given** un utilisateur qui change son `username` et dont le **nouveau jeton** est présenté, **When** sa première requête arrive, **Then** le miroir porte le nouveau nom avant la réponse ; ses quiz sont aussitôt cherchables/affichés sous le nouveau nom.
3. **Given** un jeton **encore valide mais émis avant** un renommement déjà intégré au miroir, **When** il est présenté, **Then** il **n'écrase pas** la valeur plus récente (garde `source_as_of ≤ iat`).
4. **Given** un renommement effectué par un **tiers** dans Keycloak (console admin), **When** l'intervalle de rattrapage s'écoule, **Then** le miroir est mis à jour à partir de l'**état lu** de l'utilisateur (`GET /users/{id}`), pas du contenu de l'événement.
5. **Given** un compte supprimé dans Keycloak, **When** le rattrapage ou la réconciliation complète le détecte, **Then** la ligne miroir est supprimée (ses quiz perdent leur nom ; aucune erreur).
6. **Given** Keycloak (API admin) indisponible, **When** les routes de lecture search/feed sont appelées, **Then** elles fonctionnent sans changement (Keycloak n'est jamais dans le chemin de lecture) ; la sync reprend et se rattrape au retour (idempotent).
7. **Given** la configuration d'accès admin absente (dev sans compte de service), **When** l'API démarre, **Then** seule la voie JWT est active, un avertissement est consigné, aucun échec de démarrage.
8. **Given** une réconciliation complète, **When** elle s'exécute, **Then** elle insère les comptes absents du miroir, corrige les noms divergents et supprime les lignes absentes de Keycloak — sauf les lignes `SEED` (dev) — et **n'effectue aucune suppression** si le scan est incomplet ou si elle supprimerait plus de 50 % des lignes non `SEED`.
9. **Given** deux instances de l'API, **When** elles tournent ensemble, **Then** les opérations de sync sont idempotentes (upsert, curseur monotone) ; aucun verrou n'est requis (un double travail est inoffensif).
10. **Given** un utilisateur qui change son `username` depuis la console de compte Keycloak (self-service) puis ne rappelle pas l'API, **When** l'intervalle de rattrapage s'écoule, **Then** le miroir porte le nouveau nom (les événements utilisateur `UPDATE_PROFILE` sont interrogés au même titre que les événements administrateur).

### User Story 4 - Le quiz officiel n'a pas de nom ; le généré reste absent (Priority: P2 — Q5=B)

**Independent Test**: après seed PROD/DEV : tout quiz `EDITORIAL` lu avec `includeAuthor=true` porte `authorName` null ; aucun quiz `SYSTEM_GENERATED` n'est listé (inchangé) ; aucune migration ne modifie la table `quiz`.

**Acceptance Scenarios**:

1. **Given** la migration de la tranche, **When** elle s'applique, **Then** la table `quiz` est **inchangée** (aucun backfill, aucune colonne) ; seules des tables du module `user` apparaissent.
2. **Given** un quiz `SYSTEM_GENERATED`, **When** n'importe quel endpoint est appelé, **Then** `authorName` est null et `assigned_to` ne fuit pas à travers lui.
3. **Given** `POST /api/v1/quizzes`, **When** un utilisateur crée un quiz, **Then** aucune entrée de contrat ne change ; le créateur a nécessairement été enregistré dans le miroir par **sa propre requête authentifiée** (voie JWT) — l'invariant « un auteur communautaire créé après la feature a une ligne miroir » découle de FR-003, sans code dans `CreateQuiz`.
4. **Given** un quiz `EDITORIAL`, **When** `includeAuthor=true`, **Then** `authorName` est null : aucun nom n'est jamais exposé et l'auteur éditorial n'est jamais interrogé dans le miroir.

### User Story T - Seeders dev : des auteurs démontrables (technique interne, Priority: P2)

**Why this priority**: sans profils miroir en dev (les UUID d'auteurs démo n'ont aucun compte Keycloak), ni la recherche par auteur ni la carte ne sont démontrables ; rattachée à SC-006 (même motif que la User Story T d'EXP-02B).

**Independent Test**: `./seed up --type dev` puis `./seed replay …` : les 30 quiz démo référencent un pool d'auteurs déterministes dont les lignes miroir existent ; `?name=<username>` retourne exactement leurs quiz ; `up`/`down` idempotents.

**Acceptance Scenarios**:

1. **Given** une base dev, **When** `./seed up --type dev` s'exécute, **Then** un seeder du module `user` écrit les lignes miroir (usernames déterministes, `source = SEED`) du pool d'auteurs démo, et `DemoQuizzesSeeder` assigne ces auteurs (ids déterministes) aux 30 quiz ; la recherche par un `username` du pool retourne exactement ses quiz (authz GLOBAL respectée).
2. **Given** un seed appliqué, **When** `up` puis `down` sont rejoués, **Then** les deux restent idempotents (ids déterministes inchangés) ; `down` du seeder `user` ne supprime que les lignes qu'il a écrites.
3. **Given** le pool, **When** il est inspecté, **Then** il contient au moins un `username` accentué/à séparateur (démo des scénarios US1.3/1.4) et au moins un auteur à plusieurs quiz.

### Edge Cases

- **Auteur sans ligne miroir** (quiz antérieurs à la feature dont l'auteur n'est jamais revenu, compte supprimé) : quiz trouvables par titre ; `authorName` null ; aucune erreur. Le rattrapage (réconciliation complète) comble les comptes existants dans Keycloak.
- **Jeton périmé** : le jeton d'accès porte les claims à la date `iat` ; un renommement n'est visible par la voie JWT qu'après renouvellement du jeton (durée de vie Keycloak, typiquement minutes) — c'est pourquoi la voie de rattrapage existe pour l'appelant comme pour les tiers.
- **Suppression + jeton encore valide** : la ligne peut être ré-écrite par le jeton de l'utilisateur supprimé jusqu'à son expiration, puis retirée par le rattrapage suivant (écart borné, documenté).
- **Faux positifs autorisés** : un auteur nommé « Fleur » ressort pour `name=fleur` (multi-champs assumé, Q1=A) ; départage par la pertinence titre d'abord.
- **`name` sans mot valide** : page vide documentée (FR-025 EXP-02A inchangée).
- **Anonyme** : recherche par auteur fonctionne sur les seuls quiz GLOBAL (authz inchangée).
- **`author` (id) et recherche par nom coexistent** : filtre exact inchangé ; le matching par nom est un OU **dans** la clause FTS, ANDée à l'authz — jamais élargissante.
- **Terme très générique** (`a`) : la résolution d'auteurs est **plafonnée** (500 ids, trié par `username` puis `id` pour un ordre déterministe) ; dépassement ⇒ journalisé et branche auteur tronquée (voir plan C2) ; sans effet à l'échelle MVP (< 1 000 profils).
- **Réécriture de table** : aucune sur `quiz` (la table `quiz` n'est pas modifiée) ; la table miroir est neuve.
- **Ancienne API + base migrée / nouvelle API + base non migrée** : la table miroir absente fait échouer la branche auteur ⇒ ordre de déploiement API d'abord puis `mvn -N liquibase:update` (motif EXP-02B A11, documenté dans `docs/liquibase-notes.md`).
- **`plantaludum_unaccent`** : définie par `quiz-4` ; le changelog `user` ne peut pas dépendre du changelog `quiz` (tests de module isolés) ⇒ redéfinition idempotente côté `user` (voir plan C6).

## Requirements *(mandatory)*

> Les FR reflètent les décisions **actées** Q1..Q6 (gate 1). Les choix de conception « plan » sont tranchés dans `plan.md` et listés comme contestables pour la gate 2.

### Functional Requirements

- **FR-001** *(Q1=A)* : Le paramètre `name` DOIT être une recherche par mots combinée **titre OU auteur** : chaque mot du terme doit être présent en préfixe dans le titre **ou** dans le `username` de l'auteur ; ET strict des mots au sein d'un champ, OU entre les champs ; casse et accents ignorés (config `simple`, `plantaludum_unaccent`, tokenisation SQL — inchangés d'EXP-02A).
- **FR-002** *(Q2=B, Q3=A)* : Le module `user` DOIT persister un **miroir des profils** `user_profile` : id (sujet Keycloak, clé primaire) et `username` (valeur cherchée **et** affichée), plus les colonnes de provenance (`source`, `source_as_of`) et d'audit ; une colonne générée STOCKÉE `username_search` (`to_tsvector('simple', …)` sur le `username` désaccentué et normalisé en mots) + un index **GIN** `idx_user_profile_username_search` servent la FTS. Changesets Liquibase **dans le module `user`**, idempotents, exécutés par `mvn -N liquibase:update`, **jamais au boot**, rollbacks documentés **sans CASCADE** ; la table `quiz` n'est pas modifiée.
- **FR-003** *(Q2=B — exigence « temps réel »)* : Le miroir DOIT être tenu identique à Keycloak par **deux voies complémentaires** : (1) **voie JWT, immédiate** — chaque requête authentifiée upsert `(sub, preferred_username)` avant la réponse (évitement d'écriture en mémoire si inchangé ; garde `source_as_of ≤ iat` contre les jetons périmés) ; (2) **voie de rattrapage Keycloak admin, bornée dans le temps** — interrogation périodique des événements Keycloak (administrateur `USER` + utilisateur `UPDATE_PROFILE`/`DELETE_ACCOUNT`, utilisés comme simples indices) **puis relecture de l'état** de chaque utilisateur concerné, plus une **réconciliation complète** (démarrage + périodique) ; hors du chemin de lecture, désactivable par configuration. L'écart maximal toléré (« temps réel » mesuré) est l'intervalle de rattrapage (défaut **15 s**, configurable) pour les modifications par tiers, **zéro** pour l'appelant après renouvellement de son jeton. Aucun secret dans `specs/`, `.specify/` ni le dépôt (variables d'environnement).
- **FR-004** *(frontière de modules)* : Le module `user` DOIT publier dans `user-api` un contrat `UserProfileApi` ; le module `quiz` le consomme **exclusivement** par ce contrat (jamais les tables ni les classes internes de `user`). Opérations : `getUsernames(ids) → Map<id, username>` (lookup groupé) et `findUserIdsByName(term) → ids` (FTS sur le miroir, plafonné). Aucune opération d'écriture n'est exposée aux autres modules.
- **FR-005** : La clause FTS de `sqlFilter` DOIT devenir `(q.name_search @@ tsquery OR q.author IN (:authorIdsMatchingName))` — la branche `OR author IN` n'existe que si le miroir a retourné au moins un id — toujours ANDée au groupe d'autorisation obligatoire et aux filtres annexes ; le OU auteur **reste actif avec un tri explicite, y compris `sort=POPULARITY` et `sort=PLANT_COUNT`** (l'ordre du tri demandé s'applique, authz inchangée) ; seuls les chemins **sans `name`** (Criteria, tris d'agrégat sans recherche) restent inchangés ; `totalElements` exact sur le même `WHERE`.
- **FR-006** : L'ordre sans `sort` DOIT rester un ordre total déterministe : correspondances titre d'abord (`(name_search @@ tsquery) DESC`, puis `ts_rank(name_search, tsquery) DESC`), correspondances auteur-seul ensuite ; départage `created_at DESC, id ASC` ; un `sort` explicite continue de **remplacer** la pertinence (EXP-02B FR-006 inchangée).
- **FR-007** *(Q4=A)* : Un paramètre booléan **`includeAuthor`** (défaut `false`) DOIT exister sur `GET /api/v1/quizzes/search` **et** `GET /api/v1/feed` ; sa description OpenAPI DOIT préciser la valeur (`username`), le défaut et les cas null.
- **FR-008** *(Q4=A, Q5=B)* : Quand `includeAuthor=true`, chaque `QuizDtoOut` DOIT porter un champ plat **`authorName: String?`** — `username` du miroir pour un quiz `USER_REGISTERED` dont l'auteur est dans le miroir ; **null** pour `EDITORIAL`, `SYSTEM_GENERATED`, auteur inconnu ou paramètre absent ; `author` (id) reste inchangé ; **aucun autre champ ne change**. La résolution se fait par **une requête groupée par page** sur le miroir ; Keycloak n'intervient **jamais** dans le chemin de lecture.
- **FR-009** *(Q5=B)* : **Aucun backfill** du nom des quiz éditoriaux ; `EDITORIAL` n'a pas de nom ; le terme « plantaludum » n'est pas cherchable par nom d'auteur ; la table `quiz` et `EditorialQuizzesSeeder` ne changent pas.
- **FR-010** : OpenAPI (`sdk/specs/api-docs.json`) et SDK (`api/sdk`) DOIVENT être régénérés **ensemble** et publiés en **0.4.0** (tag `sdk-v0.4.0`) avant la validation mobile ; le README du SDK documente la nature **additive** de la montée (champ nullable + paramètres optionnels ; client 0.3.0 non cassé). La procédure de publication tient compte des deux commits de bump locaux existants (plan §SDK) et n'utilise pas `release.sh` tel quel.
- **FR-011** *(seeders dev)* : Un seeder DEV du module `user` (`user:demo-user-profiles`) DOIT écrire les lignes miroir d'un pool d'auteurs démo (ids et usernames déterministes) ; `DemoQuizzesSeeder` DOIT assigner ces auteurs aux 30 quiz ; `up`/`down` idempotents (ids inchangés) ; rattaché à SC-006.
- **FR-012** : Les tests DOIVENT couvrir : miroir (upsert, garde `source_as_of`, évitement d'écriture, tokenisation des séparateurs) ; rattrapage Keycloak (client simulé : événements → relecture d'état, suppression, scan incomplet sans suppression, garde 50 %) ; contrat `UserProfileApi` ; recherche par nom d'auteur (exact, préfixe, casse, accents, ET multi-mots) ; combinée titre/auteur (OU entre champs, unions exactes) ; **authz × nom d'auteur** (anonyme = GLOBAL seulement ; PRIVATE d'un auteur correspondant invisible aux tiers, visible à l'auteur ; FRIEND entre amis — tests croisés) ; ordre (titre d'abord, départages, pages stables) ; `includeAuthor` true/false × search/feed ; `EDITORIAL`/`SYSTEM_GENERATED` → null ; migration (table, colonne générée, index, rollbacks, idempotence — Testcontainers) ; ArchUnit (quiz ne dépend que de `user-api`) ; anti-dérive (`includeAuthor`/`authorName` dans l'OpenAPI régénéré ; corps de `plantaludum_unaccent` identiques entre changelogs) ; `EXPLAIN` documenté du chemin combiné.
- **FR-013** : `docs/liquibase-notes.md` DOIT être mis à jour (flow-back) : tables du miroir, redéfinition idempotente de `plantaludum_unaccent` côté `user`, rollbacks, ordre de déploiement API/base. **Livrable explicite (exigence utilisateur, gate 2 : « Détaille dans la documentation la mise en place de la synchronisation de manière claire »)** : `docs/keycloak-profile-sync.md` DOIT être un **guide de mise en place pas à pas**, suivable sans lire le code — (1) activer dans la console Keycloak les événements administrateur **et** les événements utilisateur (`UPDATE_PROFILE`, `DELETE_ACCOUNT`) ; (2) créer le client confidentiel `plantaludum-sync` ; (3) activer son compte de service ; (4) lui attribuer les rôles `realm-management` `view-users` et `view-events` ; (5) fournir `KEYCLOAK_SYNC_CLIENT_SECRET` ; (6) vérifier que la synchronisation tourne (logs, santé) ; (7) limites assumées (écart de 15 à 20 s pour une modification par un tiers, dégradation propre sans compte de service).

### Key Entities

- **`user_profile`** (nouveau, module `user`) : miroir `(id, username, username_search, source, source_as_of, created_at, updated_at)` ; id = sujet Keycloak = valeur de `quiz.author` pour les quiz communautaires.
- **`user_profile_sync_state`** (nouveau, module `user`) : curseur du rattrapage (dernier instant d'événements traité, dernière réconciliation complète).
- **`UserProfileApi`** (nouveau, `user-api`) : contrat de lecture `getUsernames` / `findUserIdsByName`.
- **`includeAuthor`** : booléan d'enrichissement, défaut false, search + feed.
- **`authorName`** : champ plat nullable de `QuizDtoOut` ; complément de `author` (id), jamais un remplacement.
- **Auteur éditorial** : `438bc830-df5e-3c75-baad-be64b1f08d1e` (inchangé), sans nom (Q5=B).
- **Pertinence combinée** : titre d'abord (`ts_rank`), puis auteur-seul par récence — ordre total, pages stables.

## Success Criteria *(mandatory)*

- **SC-001**: 100 % des exécutions de test : la recherche par nom d'auteur retourne exactement les quiz visibles de cet auteur (authz ANDée, jamais élargie) ; « pres fleur » retourne toujours « Les fleurs des prés » (EXP-02A inchangé).
- **SC-002**: `includeAuthor=true` sur search **et** feed renvoie `authorName` pour 100 % des quiz communautaires du jeu dev enrichi ; `false`/absent ⇒ null partout, aucun autre changement de réponse, aucune requête miroir.
- **SC-003**: Sur toute base migrée : `user_profile`, `idx_user_profile_username_search`, `user_profile_sync_state` existent ; **`quiz` inchangée** ; rollbacks testés sans CASCADE ; migration par commande, jamais au boot.
- **SC-004**: OpenAPI + SDK régénérés solidairement, **0.4.0** taguée et publiée avant validation mobile ; montée additive documentée (client 0.3.0 non cassé).
- **SC-005**: `mvn -pl user -am test`, `mvn -pl quiz -am test`, `mvn -pl feed -am test`, `mvn -pl server test`, puis `mvn clean test` verts.
- **SC-006**: `EXPLAIN` documenté (GIN `name_search` + `idx_quiz_author` servis, GIN du miroir pour la résolution) ; seeders enrichis rendent recherche par auteur et pagination démontrables (SC-007 d'EXP-02B toujours tenu).
- **SC-007** *(exigence « temps réel »)*: **parité mesurée** — (a) voie JWT : 0 s d'écart après renouvellement du jeton ; (b) voie de rattrapage : écart ≤ intervalle configuré (15 s) dans le test d'intégration avec Keycloak simulé ; (c) après réconciliation complète : 100 % des comptes Keycloak présents dans le miroir avec le même `username`, 0 ligne non `SEED` en trop.

## Assumptions

- **Pré-lancement** : aucun quiz communautaire réel en production (seul `EditorialQuizzesSeeder` est PROD) → aucun backfill de quiz ; le miroir se peuple par la voie JWT et par la réconciliation complète.
- **Le miroir ne porte que `username`** (donnée minimale nécessaire à la recherche et à l'affichage, Q3=A) — ni e-mail, ni prénom/nom ; « mêmes données » s'entend sur ce périmètre (point contestable gate 2).
- **Keycloak 26.0.1** (docker-compose dev) : API admin REST ; événements administrateur activables par royaume ; compte de service `client_credentials` à rôles `view-users` + `view-events` (prérequis de déploiement hors dépôt, documenté ; tant qu'il n'est pas fourni, la voie JWT seule s'applique).
- **Rupture évitée** : champ plat nullable + paramètres optionnels ⇒ 0.4.0 additive ; seul consommateur connu du SDK : l'application mobile.
- **Décisions de plan (contestables, gate 2)** : mécanisme de synchronisation et ses limites ; forme du contrat `UserProfileApi` (résolution d'ids vs jointure) ; plafond de 500 ids ; garde `source_as_of` ; ordre combiné ; redéfinition de `plantaludum_unaccent` dans `user` ; pool d'auteurs démo partagé via `common` ; procédure de tag SDK — voir `plan.md` §Choix contestables.

## Clarifications

### Session 2026-12-06 — gate 1 (décisions utilisateur consignées, toutes questions répondues)

- **Q1 — Sémantique de la recherche auteur** : **répondue A** — `name` existant devient FTS combinée **titre OU auteur**.
- **Q2 — Source du nom côté API** : **répondue B** (*différent de la recommandation A du draft*) — **miroir local `user_profile`** dans le module `user`. Note de l'utilisateur, exigence forte : « la synchronisation avec Keycloak doit être en temps réel, c'est à dire que les données de la base de données plantaludum doivent être les mêmes que celle de la base keycloak. » → FR-002/FR-003/FR-004/SC-007 ; mécanisme détaillé et limites dans `plan.md`.
- **Q3 — Valeur du « nom »** : **répondue A** — `username` (pseudonyme).
- **Q4 — Paramètre et forme de réponse** : **répondue A** — `includeAuthor` (défaut false) sur search + feed ; `authorName: String?` plat ; SDK 0.4.0 additif.
- **Q5 — Quiz officiels** : **répondue B** (*différent de la recommandation A du draft*) — badge « Officiel » côté mobile, **pas de nom**, pas de backfill, « plantaludum » non cherchable.
- **Q6 — Libellé carte** : **répondue A** (mobile) — nom brut + icône, sans préfixe ; sans impact API.

### Session 2026-12-07 — gate 2 (review du plan : approuvé avec amendements)

- **Mécanisme de synchronisation (G2-B / plan C1)** : **approuvé** — rattrapage à 15 s, avec exigence de documentation renforcée : « Détaille dans la documentation la mise en place de la synchronisation de manière claire. » → FR-013.

## Out of Scope

- Recherche de **personnes** (segment « Personnes » du mobile) : endpoint users, profil public.
- Miroir d'autres attributs (e-mail, prénom, nom, avatar) ; endpoint public exposant le miroir.
- Webhook/SPI Keycloak (push) — alternative documentée au plan, **non retenue** pour la v1 (point gate 2).
- Nouveau paramètre de filtre exact par nom (l'`author` par **id** existe déjà) ; recherche par nom sur `assigned_to`.
- Index/vecteurs sur les tables `taxon` ; instantané de pagination ; exécution de migration ou de seed au boot ; modification des paramètres/ordre/permissions existants (hors l'élargissement documenté de `name`).
- Landing EXP-02B (terminé, PLANT-47 Done) ; les deux commits de bump 0.4.0 locaux ; `.specify` non tracké — non touchés.

## Traçabilité

- Spec mobile miroir : `mobile/specs/004-rechercher-quiz-par-auteur/spec.md` (PLANT-51 — carte, badge, cache Room, i18n, SDK 0.4.0).
- Plan : `./plan.md` (cette tranche).
- Issues Linear : **PLANT-50** (parent), **PLANT-51** (mobile), **PLANT-52** (API) — équipe PLANT.
- Specs antérieures et **flow-backs à exécuter en fin de tranche** : `specs/EXP-02A-rechercher-quiz/` (la décision « titre seul » est **élargie** : `name` = titre OU auteur ; la note « recherche multi-champs rejetée » d'EXP-02A visait titre + espèces — le nom d'auteur est une décision produit nouvelle PLANT-50) ; `specs/EXP-01-parcourir-quiz/` (enveloppe/permissions) ; `specs/EXP-02B-filtrer-trier-quiz/` (tris/`sort` optionnel/`EDITORIAL` ; son statut « aucun nom d'auteur exposé » est complété par `authorName`).
- Maquette Figma v3 (guide, pas interface finale) : page `0:1` Maquette, composant « Quiz Card », variante **`Style=Full` (97:3036)** — ligne auteur = icône `circle-user-round` + nom (mobile).
- Constitution : `.specify/memory/constitution.md` (Liquibase + rollbacks, jamais au boot ; OpenAPI+SDK régénérés ensemble ; SDK publié avant validation mobile ; frontières de modules ; tests/flow-back).
- claude-mem : observations des phases specify/clarify/plan.

## Révision — flow-back EXP-05 (2026-12-09, PLANT-18/PLANT-53)

- `liked=true` se combine à la recherche par titre ou auteur (`name`) et à `includeAuthor` ; l'ordre reste alors `LIKED_AT DESC` (il prime sur la pertinence). `authorName` et la règle « officiel sans nom » sont inchangés.
- Détail : `specs/EXP-05-quiz-favoris/`.

## Révision — note croisée 007-creer-quiz (2026-12-11, PLANT-30)

- Le filtre `author=<caller>` est la référence de contrat du futur onglet « Créés » du profil : l'appelant y voit tous ses quiz, toutes visibilités (y compris `PRIVATE`) ; un tiers et un anonyme n'y voient que les `GLOBAL`.
- EXP-02C couvrait `author=` au niveau adapter ; `QuizCreateTest` (cas « the author search returns every quiz of the caller… ») en ajoute la preuve web. Aucune FR, aucun scénario ni aucune décision d'EXP-02C ne change.
- Détail : `specs/007-creer-quiz/` (FR-004).
