# Feature Specification: EXP-04 — Tranche API « Détail d'un quiz : consulter avant de s'engager »

**Feature Branch**: `feat/exp-04-detail-quiz` (à créer en phase implement — **aucune branche créée** à ce stade)

**Produit (ID stable)**: `EXP-04` (Linear **PLANT-46** « Voir le détail (simple) d'un quiz » + sa sous-tâche **PLANT-59** « Gestion de la récupération et du stockage des informations manquantes pour la Specie Card », traitées ensemble ; miroir `mobile/specs/006-detail-quiz/spec.md`). **Numérotation** : `EXP-04` est l'identifiant **déjà réservé** pour le détail de quiz par les specs antérieures des deux dépôts — `specs/001` FR-013 (« le tap NE DOIT PAS encore ouvrir l'écran de détail (EXP-04) »), `specs/EXP-02A-rechercher-quiz/spec.md` l. 221 (« détail de quiz et contrôle de visibilité de `GET /api/v1/quizzes/{id}` (dette EXP-04) »), `specs/EXP-05-quiz-favoris/spec.md` § Hors périmètre (« détail de quiz (EXP-04) ; partage par lien (EXP-04) »). Le slug `detail-quiz` reprend le nom de l'écran Figma (`890:4537` « Quiz Detail »).

**Created**: 2026-12-09 | **Updated**: 2026-12-09 (revue de spec par l'utilisateur intégrée — **décisions actées**, phase `/speckit.plan` — light)

**Status**: **Specified — décisions de l'utilisateur intégrées (2026-12-09)** ; plan : [plan.md](./plan.md) (en attente de revue par l'utilisateur, gate 2).

**Input**: Linear PLANT-46 — « En tant qu'utilisateur, je veux consulter le détail d'un quiz, afin de savoir à quoi m'attendre avant de m'engager dans une partie. » Critères : (1) un bouton permet de lancer le quiz directement depuis cet écran ; (2) si le quiz est un favori, l'état favori est visible et modifiable depuis cet écran. Notes : les noms des pays doivent apparaître dans la langue de l'utilisateur ; l'organe présent dans la SpecieCard de la maquette n'est pas encore stocké et défini, donc on ne l'affiche pas. Linear PLANT-59 (enfant de PLANT-46) — récupérer et stocker depuis l'API GBIF : observation **event hour** ; observation **more precise location name** (question explicite de l'utilisateur : « est-ce récupérable autre part que via les données GBIF avec decimal_latitude et decimal_longitude ? ») ; **institution code** (ex. iNaturalist) ; **URL de référence sur le site source** (ex. `https://www.inaturalist.org/observations/79620063`) ; et **supprimer la colonne `country`** de `observation` (redondante avec `country_code`).

> **Découpage** : (1) un **endpoint dédié** de lecture du détail (`GET /api/v1/quizzes/{id}/detail`), borné par la visibilité, ouvert aux anonymes ; (2) la **fermeture de la fuite de visibilité** de `GET /quizzes/{id}` ; (3) la **récupération à la demande (read-through) des médias GBIF** des espèces sans média, batchée et rythmée ; (4) PLANT-59 : stockage des champs d'occurrence (heure, localisation, institution, URL source) + SDK GBIF 0.2.0 + backfill. Le critère « favori visible et modifiable » n'exige **aucun changement serveur** (store local EXP-05 ; pas d'`isLiked` dans le payload, EXP-05 Q6=A — constante).

## Décisions actées (revue de spec de l'utilisateur, 2026-12-09)

| # | Sujet | Décision | Où |
|---|---|---|---|
| **D1** | Accès anonyme + scoping | Le détail est ouvert aux anonymes (`permitAll`) **avec** scoping : `GLOBAL` ∪ propres quiz ∪ `FRIEND` des amis ; `SYSTEM_GENERATED` réservé à son destinataire ; invisible ⇒ **404 `QUIZ_NOT_FOUND`** (existence non révélée). Jamais ouvert avant d'être borné. | FR-001, FR-002 |
| **D2** | Localisation précise | Champs **GBIF seuls** (précédence `locality` > `verbatimLocality` > `stateProvince`), affichés **en langue source**. **Pas** de reverse geocoding. | FR-009 |
| **D3** | Bouton « Lancer une partie » | Présent et actif, **placeholder** (« bientôt disponible »), un seul point de branchement `onPlayClick` pour l'épic Jeu. *(Sans effet serveur — miroir mobile.)* | mobile FR-007 |
| **D4** | Panneau « Informations » | Tap sur l'image bascule Default ↔ Information. *(Sans effet serveur — miroir mobile.)* | mobile FR-004 |
| **D5** | Images — **note de l'utilisateur (redirection de la Q2)** | Les images d'espèce sont des **médias d'observation**. L'API ne garde **que** les observations **avec média** (celles sans média ne l'intéressent pas : on fait tout pour ne jamais en avoir). **Endpoint dédié** au détail. **Jusqu'à 3 images par espèce** dans le détail (une espèce qui n'a que 1-2 médias en affiche 1-2 ; dégradation propre côté mobile). Espèce **sans média en base** ⇒ récupération **GBIF** de **N = 20** médias, **batchée/rythmée** pour ne pas se faire bloquer. *Remplace la Q2 du draft (« repli cache-only, aucun appel GBIF sur le chemin de lecture » — ANNULÉ).* | FR-003..FR-008 |
| **D6** | URL source | Colonne `source_url` **stockée** dès cette tranche, **non exposée** dans le détail (la maquette n'a pas de rangée). | FR-009 |
| **D7** | Backfill | Via la passe `./enrich media` existante + **une** exécution `--force` unique. | FR-012 |
| **D8** | Rangées absentes | Masquées une à une (motif EXP-01 NQ1=A). *(Mobile ; l'API envoie `null`, jamais une valeur inventée.)* | FR-009, mobile FR-004 |
| **D9** | Hors ligne | Détail d'un favori hors ligne : repli instantané EXP-05 (`speciesJson`), pas de nouvelle table Room. *(Mobile.)* | mobile FR-008 |
| **D10** | SDK | API SDK **0.6.0** additif (nouvel endpoint), **publication différée** (décision 0.5.0 debout) ; SDK GBIF **0.2.0** requis (prérequis api). | FR-013, FR-014 |

Décisions de **plan** tranchées par cette phase (contestables, voir `plan.md` § Choix contestables) : **hybride synchrone-borné / asynchrone** pour le remplissage GBIF (C-A1) ; **`GET /quizzes/{id}` conservé, borné, non déprécié, auth-only** (C-A2) ; **limiteur GBIF global** plutôt qu'un appel GBIF multi-`taxonKey` (C-A3) ; **n'interroger GBIF que pour des taxons enregistrés** (C-A4).

## Contexte

EXP-04 est la sixième tranche de l'épic « Explorer les Quiz » (EXP-01 feed, EXP-02A recherche FTS, EXP-02B filtres/tris, EXP-02C auteur, EXP-05 favoris). Trois spécificités :

1. **L'endpoint existant `GET /api/v1/quizzes/{id}` est squelettique et non borné** : `QuizController.getById` sert un `QuizDtoOut` **sans aucun enrichissement** (pas d'image, pas de nom vernaculaire, pas d'auteur nommé — `QuizMappers.kt` l. 20-23, maps vides par défaut) et **sans contrôle de visibilité** : `GetQuizWithIdQuery` ne porte pas de caller — un utilisateur authentifié qui devine un id lit le `PRIVATE` d'un tiers ou un `SYSTEM_GENERATED`. Dette documentée : `SecurityConfig.kt` l. 41 et `specs/EXP-02A` l. 221. Cette tranche la ferme (FR-001, FR-002).
2. **Les images d'une espèce sont des médias d'observation GBIF** (note de l'utilisateur) : la table `observation_media` est le seul stock. Le détail est donc **le premier chemin de lecture qui déclenche une récupération GBIF** (read-through batché, FR-004..FR-006) — contrairement à `includeTaxonPreview` (cache-only).
3. **PLANT-59 est le premier chantier qui étend les données stockées de l'occurrence GBIF** depuis la création du module `observation`. Vérifié en direct le 2026-12-09 sur l'occurrence iNaturalist citée par PLANT-59 (GBIF key `5153030374`) : la réponse de `/occurrence/search` **contient déjà** `eventTime: "10:59:13+02:00"`, `verbatimLocality: "Marroquina, 28030 Madrid, España"`, `stateProvince: "Comunidad de Madrid"`, `locality` (sur un record IFN : `"ISDES"`), `institutionCode: "iNaturalist"`, `references: "https://www.inaturalist.org/observations/79620063"`. **Réponse à la question de l'utilisateur : oui, sans reverse geocoding** — mais le **SDK GBIF local ne les expose pas** (`ignoreUnknownKeys = true` les jette silencieusement) ⇒ champs nouveaux requis côté `gbif-api-kotlin-sdk` (0.2.0).

## État des lieux (lecture seule, `api` `main@8c3c838` == origin, 2026-12-09 ; base de dev vérifiée le même jour)

Arbre propre : seuls `.specify/presets/` et `.specify/workflows/.cache/` sont non trackés (outillage préexistant, non touchés).

### A. L'endpoint de détail existant : `GET /api/v1/quizzes/{id}`

- **Contrat HTTP** — `QuizController.kt` l. 65-85 : `@GetMapping(V1QuizPaths.GET_QUIZ)` (`"/api/v1/quizzes/{id}"`), **sans `@PreAuthorize`** ⇒ règle `/api/**` → `authenticated()` (`SecurityConfig.kt` l. 46 ; seuls `GET /quizzes/search` l. 42 et `GET /feed` l. 45 sont `permitAll`). 200 `QuizDtoOut`, 404 `QUIZ_NOT_FOUND`.
- **Use case** — `GetQuizUseCase.kt` : 2 étapes (`LoadQuizStep` → `findQuizPort.findById`, `BuildQuizRetrievedStep` → `quiz.toDtoOut()`), **aucune notion de caller**.
- **Consommateurs** : aucun code mobile n'appelle `QuizzesApi.getQuiz` ; dans l'api, seul le contrôleur appelle `getQuizWithId` (+ un stub `TODO()` dans `QuizSearchControllerTest`). Le changement de contrat de la requête est donc local.
- **Règle de visibilité existante** : `Quiz.isVisibleTo(userId, friendIds)` (`Quiz.kt` l. 134, utilisée par le like) traite `SYSTEM_GENERATED` comme **jamais visible, même du destinataire** — incompatible avec D1 (« réservé à son destinataire ») : le détail a besoin d'une règle de **lecture** distincte (FR-001). `acceptedFriendIds` (`FriendIds.kt`) est la définition partagée d'« ami » ; la résolution paresseuse « seulement pour un FRIEND d'un autre auteur » est aujourd'hui privée à `LikeQuizUseCase` (`friendIdsNeededFor`).

### B. Le pattern d'enrichissement à réutiliser

`SearchQuizzesUseCase.kt` enrichit la page **après** `findQuizPort` : `fetchTaxa` (`taxonApi.getTaxaWithIds` → nom scientifique/vernaculaire FR ; **les taxons non enregistrés sont absents du résultat**), `fetchAuthorNames` (`userProfileApi.getUsernames`, USER_REGISTERED seulement). Tout est **best-effort**. Ports déjà câblés dans le module `quiz` ; le détail les appelle pour un seul quiz.

### C. Persistance quiz

`quiz_species (id, quiz_id, taxon_id)`, `quiz_species_observation (quiz_species_id, observation_id)` — **pas de FK vers `observation`** (un id épinglé peut être dangling : la lecture l'ignore). Les seeders n'écrivent **aucune** observation épinglée (vérifié : `quiz_species_observation` = **0 ligne** en base de dev).

### D. Module `observation` : état exact et **état réel de la base**

- **Schéma** (`db.changelog-observation.yaml`, `observation-1`/`observation-2`) : `observation` porte `event_date DATE`, `country TEXT` (nom anglais GBIF), `country_code`, `locality` (**jamais alimentée**), … ; `observation_media` porte l'attribution. **Aucun index** sur `observation.taxon_id` ni sur `observation_media.observation_id` (aucune FK n'en crée en PostgreSQL) — acceptable pour une lecture occasionnelle, **plus** pour un chemin de lecture par détail (voir FR-010).
- **Domaine** : `Observation.eventDate: LocalDate` (pas d'heure), `GbifReference(gbifId, datasetKey)` (pas d'institution ni d'URL), `Location(… country, countryCode, locality)`. L'adapter GBIF **jette** la partie heure de `eventDate`, ne mappe ni `locality`, ni `references` ; `LocalDate.now()` remplace une date absente (étrangeté préexistante, hors périmètre).
- **Ports publiés** (`observation-api`) : `ingestObservationsForTaxon`, `getImagesForTaxon` (read-through **sans garde anti-retry** : il ré-interroge GBIF à chaque appel tant que le cache a moins d'images que `limit`), `getPreviewImagesForTaxa` (cache-only), `refreshTaxonMedia` (gardé par `RefreshGuard` + `taxon_media_refresh`, TTL 30 j / 1 h après échec). `MediaDtoOut` est trop pauvre pour le panneau « Informations » ; **aucun port** ne sert « les observations de ces taxons / ces ids ».
- **Ingestion média-only — vérifié dans le code** : (1) `GbifOccurrenceClientAdapter.searchOccurrence(mediaType = ["StillImage"], license ∈ {CC0, CC_BY, CC_BY_NC}, occurrenceStatus = PRESENT)` ; (2) `Occurrence.toObservation` renvoie `null` si aucun média image ne se mappe ; (3) `IngestObservationsForTaxonUseCase` filtre `hasUsableMedia()` ; (4) `RefreshTaxonMediaUseCase` n'insère que `hasUsableMedia()`. **Un seul garde-fou manque** : rien n'empêche `ObservationEventPort.saveAll` de persister une observation sans média exploitable, et la passe C peut **dégrader** une licence (media rewrite) après coup.
- **Vérifié en base de dev (2026-12-09)** : **390 observations, 0 sans ligne `observation_media`**, 709 médias tous `STILL_IMAGE` ; **1 observation** (`id 201`, taxon 2913548) n'a **que** un média `ALL_RIGHTS_RESERVED` (non réutilisable — résidu de la réparation de licence C), 1 autre un média `UNKNOWN` (réutilisable : `allowsReuse() = type != ALL_RIGHTS_RESERVED`) ; **10 observations par taxon** (39 taxons) ; 31 lignes `taxon_media_refresh` (toutes `REFRESHED`). **44 taxons référencés par des quiz seedés, dont 5 sans aucune observation** : les ids **`1`, `2`, `3`, `4`** (absents de la table `taxon` — ids factices du seeder de démo) et **`5357013`** (*Lotus corniculatus*, enregistré, **jamais rafraîchi**, 7 quiz). ⚠️ Les ids 1..4 sont des **clés GBIF de règnes** (Animalia, Archaea, Bacteria, Chromista) : un read-through naïf ferait des recherches d'occurrences sur un règne entier ⇒ **FR-007**.
- **CLI `./enrich`** : `media` (A ∪ C), `--force`, `--pause-ms` (350 ms par défaut), `status` ; `EnrichmentTargets` sélectionne en SQL.

### E. SDK GBIF local : champs manquants confirmés (prérequis api)

`gbif-api-kotlin-sdk` **0.1.2** (dépôt frère `gbif-api-kotlin-sdk/`, consommé via `pom.xml` `gbif-api-kotlin-sdk-jvm`), déjà patché à la main (précédent `GbifDateInterval`). `Occurrence` **ne déclare pas** `eventTime`, `institutionCode`, `locality`, `verbatimLocality`, `stateProvince` (il déclare `references` et `countryCode`). Vérification live du 2026-12-09 (GBIF key `5153030374`, *Papaver rhoeas*) : tous présents dans la réponse réelle ; `eventTime` et `locality`/`verbatimLocality` sont **sparse** chez les jeux institutionnels → dégradation propre obligatoire (FR-009).

### F. Tests, docs, SDK

- Web (Testcontainers, `server/.../web/integration/quiz`) : `QuizSearchTest`, `QuizLikeTest`, `QuizPlayTest`. **Aucun test web pour `GET /quizzes/{id}`** : le premier épingle son contrat.
- `docs/roles-and-permissions.md` ne documente ni `GET /quizzes/{id}` ni ses règles ; `docs/enrichment.md` documente A/B/C, la garde et le top-up asynchrone vernaculaire (borné, single-flight — **le motif à réutiliser**).
- SDK api **0.5.0** (publication **différée**, décision utilisateur 2026-12-09, commit 8c3c838). Le nouvel endpoint est additif ⇒ **0.6.0**, publication différée de la même façon.
- Constitution : OpenAPI (`sdk/specs/api-docs.json`) et SDK (`api/sdk`) régénérés **ensemble** ; migrations avec **rollback documenté** ; gates ciblées avant `mvn test` global.

## Verdict de contrat API

| Besoin de l'écran (maquette `890:4537`/`912:5260`/`890:4758`) | État actuel | Verdict |
|---|---|---|
| Lire un quiz par id (nom, type, auteur nommé) borné par la visibilité | `GET /quizzes/{id}` existe, auth-only, **non borné**, squelettique | **Nouvel endpoint dédié** `GET /quizzes/{id}/detail` (D5) + **fermeture de la fuite** sur l'existant (FR-002) |
| Noms par espèce (vernaculaire/scientifique) | `taxon` = `null` sur le détail | Servis par le nouvel endpoint (`taxonApi`, best-effort) |
| **3 images par espèce** + panneau « Informations » (créateur, licence, pays, localisation, date+heure, institution) | `MediaDtoOut` pauvre ; aucun port ; cache parfois vide | **Nouveau port `getObservationsForTaxa`** (observation-api) : lecture + **read-through GBIF batché** + DTO riche |
| Compter les espèces | `species.size` | Côté client |
| État favori visible/modifiable | Couche like EXP-05 (main) | **Aucun changement serveur** |
| Bouton « Lancer une partie » | Pas de flux de jeu | **Aucun changement serveur** (mobile D3) |
| PLANT-59 heure / localisation / institution / URL source | Heure jetée ; `locality` jamais alimentée ; institution et `references` non mappés | **Colonnes** `event_time`, `institution_code`, `source_url` + alimentation de `locality` + SDK GBIF 0.2.0 |
| PLANT-59 supprimer `country` | alimentée, jamais lue ni exposée | **Drop column** (changeSet séparé, rollback documenté) ; `countryCode` seul (le mobile localise) |

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Consulter le détail d'un quiz (Priority: P1 — PLANT-46)

Un visiteur (connecté ou non) ouvre le détail : le quiz, ses espèces (nom vernaculaire/scientifique) et **jusqu'à 3 images par espèce**, chacune avec les informations de son observation. Un quiz invisible pour l'appelant n'est jamais révélé.

**Independent Test** : base dev ; `GET /api/v1/quizzes/{id}/detail` sur un quiz seedé `GLOBAL` : 200, chaque espèce enregistrée porte `scientificName`, `vernacularName?`, `observationsStatus = READY` et 3 observations avec `eventDate`, `countryCode`, image + attribution. Le même appel **sans jeton** : 200 si `GLOBAL`, 404 sinon.

**Acceptance Scenarios**:

1. **Given** un quiz `GLOBAL`, **When** `GET /quizzes/{id}/detail` anonyme, **Then** 200 enrichi (D1).
2. **Given** un quiz `PRIVATE` d'un tiers, un `UNLISTED` d'un non-propriétaire, un `SYSTEM_GENERATED` d'un autre destinataire, ou un `FRIEND` d'un non-ami, **When** le détail est demandé (même authentifié), **Then** **404 `QUIZ_NOT_FOUND`** ; l'auteur accède à son `PRIVATE`, un ami au `FRIEND` de son ami, le destinataire à son `SYSTEM_GENERATED`.
3. **Given** une espèce dont le taxon a ≥ 1 observation en base, **When** le détail est demandé, **Then** au plus **3** observations (épinglées d'abord, dans l'ordre de l'auteur ; puis cache, ordre stable), **une image réutilisable chacune**, sans appel GBIF.
4. **Given** une espèce enregistrée **sans aucune observation avec média** en base (ex. *Lotus corniculatus* 5357013), **When** le détail est demandé, **Then** un remplissage GBIF de **20** observations est déclenché (gardé, rythmé, single-flight) ; s'il aboutit dans le budget d'attente, l'espèce est `READY` avec ses 3 images dans la **même** réponse ; sinon `PENDING` (le remplissage continue en arrière-plan) et un appel ultérieur la trouve `READY`.
5. **Given** un taxon dont le dernier essai a répondu `NOTHING_AT_SOURCE` (ou un échec < 1 h), **When** le détail est demandé, **Then** **aucun** appel GBIF (garde) et l'espèce est `UNAVAILABLE`.
6. **Given** un id de taxon **non enregistré** (ids factices 1..4 du seeder), **When** le détail est demandé, **Then** **jamais** d'appel GBIF : l'espèce est listée sans noms, `UNAVAILABLE`.
7. **Given** un échec de `observationApi`, `taxonApi` ou `userProfileApi`, **Then** la réponse reste 200 avec la décoration manquante (`UNAVAILABLE`, noms `null`, `authorName` `null`) — jamais un 500 sur une décoration ; en revanche un échec de résolution des **amis** ou du chargement du quiz **échoue la requête** (jamais de repli permissif).
8. **Given** `GET /quizzes/{id}` (existant), **When** le quiz est invisible pour l'appelant, **Then** 404 `QUIZ_NOT_FOUND` — même règle que le détail ; la forme de la réponse 200 est inchangée.

### User Story 2 - Récupération GBIF à la demande, batchée (Priority: P1 — note de l'utilisateur)

Les observations d'une espèce sans média sont récupérées via GBIF **uniquement avec média**, **par lots rythmés**, sans jamais mettre l'API en risque d'être bloquée par GBIF.

**Independent Test** : vider `observation`/`taxon_media_refresh` pour 3 taxons enregistrés d'un même quiz, demander le détail : 3 appels GBIF **séquentiels espacés d'au moins 350 ms**, `limit = 20`, une seule exécution par taxon même sous 10 requêtes concurrentes (single-flight) ; une seconde demande immédiate : 0 appel GBIF.

**Acceptance Scenarios**:

1. **Given** k espèces sans média, **When** le détail est demandé, **Then** les k remplissages passent par une **file bornée** : ≤ 10 taxons par requête, appels GBIF **globalement espacés** (`min-interval` 350 ms) et en **concurrence 1**, single-flight par taxon.
2. **Given** 3 échecs GBIF consécutifs, **Then** un **disjoncteur** suspend tout nouveau remplissage 60 s (statut `UNAVAILABLE`, aucune attente côté lecteur) ; les observations déjà en cache restent servies.
3. **Given** un remplissage réussi, **Then** seules des observations **avec ≥ 1 image réutilisable** sont persistées (aucune **nouvelle** observation sans média ; toute réécriture qui laisserait une observation existante sans média est rejetée — **exception** documentée : `id 201`, conservée telle quelle).
4. **Given** la requête cliente annulée (retour arrière de l'utilisateur), **Then** le remplissage **continue** (propriété du scheduler, pas de la requête).
5. **Given** un taxon passé d'`UNAVAILABLE` à `READY` entre deux appels, **Then** l'ordre et le choix des 3 observations restent **stables** (ordre par `id` croissant, pas d'aléa).

### User Story 3 - Informations d'occurrence enrichies (Priority: P1 — PLANT-59)

Chaque observation stockée porte l'heure d'observation, une localisation précise, l'institution source et l'URL de référence ; la colonne `country` disparaît.

**Independent Test** : `./enrich media --taxon <id> --force` puis `select event_time, locality, institution_code, source_url from observation where taxon_id = <id>` ; `\d observation` ne montre plus `country`.

**Acceptance Scenarios**:

1. **Given** une occurrence iNaturalist (fixture de la réponse réelle du 2026-12-09), **When** ingestion, **Then** `event_time = 10:59:13` (heure locale, décalage retiré), `locality = "Marroquina, 28030 Madrid, España"`, `institution_code = "iNaturalist"`, `source_url = "https://www.inaturalist.org/observations/79620063"`.
2. **Given** une occurrence de jeu institutionnel **sans** `eventTime` ni `locality`, **Then** colonnes `NULL` — jamais d'échec, jamais de valeur inventée.
3. **Given** les 390 observations déjà en cache, **When** l'exécution unique `./enrich media --force`, **Then** les nouvelles colonnes sont remplies pour les records que GBIF ré-sert ; `./enrich status` expose les compteurs de complétude ; ré-exécution idempotente.
4. **Given** la migration, **Then** `country` n'existe plus (rollback testé : la colonne revient, nullable) ; aucun lecteur cassé.
5. **Given** le SDK GBIF 0.2.0, **Then** `eventTime`/`institutionCode`/`locality`/`verbatimLocality`/`stateProvince`/`occurrenceID` sont désérialisés (test contractuel sur la fixture réelle).
6. **Given** une observation servie, **Then** le DTO ne porte **pas** `sourceUrl` (D6) et porte `countryCode` (jamais un nom de pays localisé).

### User Story 4 - Favori visible et modifiable depuis le détail (Priority: P1 — critère PLANT-46.2, sans changement serveur)

**Acceptance Scenario** : **Given** la couche like publiée (EXP-05), **Then** zéro endpoint nouveau ou modifié pour le favori, et **pas d'`isLiked`** dans `QuizDetailDtoOut` (constante EXP-05 Q6=A) — la traçabilité est portée par la spec mobile.

## Requirements fonctionnels

### Visibilité et contrat

- **FR-001** *(D1)* : une règle de domaine **`Quiz.isReadableBy(callerId: String?, friendIds)`** DOIT borner toute lecture unitaire : `EditorialQuiz` → lisible ; `UserRegisteredQuiz` → `GLOBAL` ∪ `author == caller` ∪ (`FRIEND` ∧ auteur ∈ amis de `caller`) — `UNLISTED` et `PRIVATE` d'un tiers non lisibles ; `SystemGeneratedQuiz` → `assignedTo == caller`. Anonyme ⇒ `GLOBAL` + éditorial seulement. `Quiz.isVisibleTo` (like) reste **inchangée**. Invisible ⇒ **404 `QUIZ_NOT_FOUND`** (même code et même message qu'un id inconnu), jamais 403. Les amis ne sont résolus que si le quiz est un `FRIEND` d'un autre auteur (motif `friendIdsNeededFor`, extrait dans `FriendIds.kt` et partagé avec le like) ; un échec de résolution **échoue** la requête.
- **FR-002** *(fuite)* : `GET /api/v1/quizzes/{id}` (existant) DOIT appliquer FR-001 (`GetQuizWithIdQuery` gagne `callerId: String? = null` — le défaut anonyme est le plus restrictif). Il reste **auth-only** (`/api/**` → `authenticated()`, aucun changement de `SecurityConfig` pour lui), **non déprécié**, forme 200 inchangée. Le commentaire de `SecurityConfig` l. 41 est réécrit.
- **FR-003** *(D5)* : `GET /api/v1/quizzes/{id}/detail` (`operationId = getQuizDetail`, tag `quizzes`) DOIT être **`permitAll`** (matcher `GET /api/v1/quizzes/*/detail` précédant `/api/**`), **dans le même changeset de code** que le scoping et ses tests web, et renvoyer `QuizDetailDtoOut` : `id`, `name`, `type`, `visibility`, `authorName?` (USER_REGISTERED connu seulement ; **pas** de `author`/`assignedTo` ids), `createdAt`, `species[]` dans l'ordre du quiz. Chaque espèce : `taxonId`, `scientificName?`, `vernacularName?` (français, repli côté client), `observationsStatus ∈ {READY, PENDING, UNAVAILABLE}`, `observations[]` (≤ 3). Aucun paramètre de requête. Codes : 200 ; 404 (inconnu **ou** invisible) ; 5xx (erreur applicative — ex. résolution des amis, jamais 404). Anonymes et quiz `GLOBAL`/`EDITORIAL` ne résolvent jamais les amis (cas rare).
- **FR-004** *(D5, D6)* : `SpeciesObservationDtoOut` DOIT porter `id`, `image { url, attributionText, licenseType, creator?, rightsHolder? }` (**une** image réutilisable par observation — la première par ordre d'insertion), `eventDate`, `eventTime?` (`HH:mm:ss`, heure locale du lieu), `countryCode?`, `locality?`, `institutionCode?`. **`sourceUrl` n'est PAS exposé.** Pas de nom de pays localisé (GBIF ne donne que l'anglais — vérifié ; le mobile localise depuis `countryCode`).

### Sélection et récupération des médias (D5)

- **FR-005** : pour chaque espèce, le serveur DOIT servir **au plus 3 observations**, chacune avec ≥ 1 image **réutilisable** : d'abord les observations **épinglées** de l'espèce (ordre de l'auteur ; un id épinglé introuvable, d'un autre taxon ou sans image réutilisable est **omis silencieusement**), complétées jusqu'à 3 par les observations en cache du taxon (**ordre `id` croissant**, stable d'un appel à l'autre).
- **FR-006** *(read-through)* : une espèce **enregistrée** dont le nombre d'observations exploitables est **< `top-up-below`** (défaut **1** = « aucun média en base » ; réglable à 3 pour « compléter jusqu'à 3 ») DOIT déclencher une récupération GBIF de **20** observations (`observation.enrichment.detail.top-up-target`) via **`RefreshTaxonMediaUseCase`** (non forcé : `taxon_media_refresh` + `RefreshGuard`, TTL 30 j / 1 h après échec, s'appliquent) ; la requête GBIF est limitée à 20 résultats (le `MEDIA_TARGET = 300` de la passe CLI ne s'applique pas au chemin de lecture).
- **FR-007** : **aucun appel GBIF pour un taxon non enregistré** : le module `quiz` ne désigne comme remplissables que les taxons renvoyés par `taxonApi.getTaxaWithIds` ; si ce port échoue, **aucun** remplissage (fermé par défaut). *(Protège des ids factices 1..4 = clés de règnes.)*
- **FR-008** *(batch / anti-blocage)* : tout appel d'occurrences GBIF DOIT traverser un **limiteur global** (concurrence 1, **intervalle minimal 350 ms** — aligné sur `--pause-ms`, `observation.enrichment.detail.gbif-min-interval`) ; les remplissages passent par un **scheduler borné** (≤ 10 taxons par requête, file ≤ 50, **single-flight par taxon**, propriété du scheduler et non de la requête) ; un **disjoncteur** (3 échecs consécutifs ⇒ pause 60 s) évite de marteler un GBIF dégradé. Le détail attend les remplissages **au plus `wait-budget` (4 s)** : au-delà, réponse **partielle** (`PENDING`), le remplissage se poursuit. Le client re-sollicite le même endpoint (idempotent, cache-only) pour compléter.
- **FR-009** *(PLANT-59)* : l'ingestion DOIT mapper `eventTime` (à défaut l'heure de `eventDate` s'il est un datetime), `locality` = premier non-vide de `locality` > `verbatimLocality` > `stateProvince` (D2, langue source), `institutionCode`, `sourceUrl` = `references` (à défaut `occurrenceID`) **si http(s)** ; valeurs absentes ⇒ `NULL`. Le domaine (`Observation`, `GbifReference`, `Location`) reflète ces champs et **perd `country`**.
- **FR-010** *(schéma, rollback documenté)* : changeSet **`observation-3-occurrence-detail`** (additif) : `event_time TIME NULL`, `institution_code TEXT NULL`, `source_url TEXT NULL`, index `idx_observation_taxon_id` et `idx_observation_media_observation_id` — rollback : `dropIndex`/`dropColumn`. changeSet **`observation-4-drop-observation-country`** (séparé) : `DROP COLUMN country` — rollback : `ADD COLUMN country TEXT NULL` (**les valeurs ne sont pas restaurées** ; elles se re-créent par `./enrich media --force`).
- **FR-011** *(média-only, verrouillé)* : une observation ne DOIT être persistée que si elle porte ≥ 1 image **réutilisable**. Verrouillage en quatre couches : (1) filtre serveur GBIF `mediaType=StillImage` + licences (déjà en place) ; (2) `toObservation` rejette l'absence d'image (en place) ; (3) use cases d'ingestion/refresh filtrent `hasUsableMedia()` (en place) ; (4) **nouveau** : `saveAll` **et** `refreshAll` rejettent (erreur de workflow, aucune écriture partielle) toute observation sans média exploitable, avec test ArchUnit/unitaire. **Exception documentée** : l'observation `id 201` (existante, licence `ALL_RIGHTS_RESERVED`) est conservée telle quelle — jamais rejetée par la garde ; elle reste visible via le compteur `./enrich status`. `./enrich status` gagne un compteur `observations_without_displayable_media` (**1** aujourd'hui, `id 201`) ; son nettoyage n'est **pas** automatique (voir « Points ouverts »).
- **FR-012** *(D7 backfill)* : la passe `./enrich media` DOIT réécrire les nouvelles colonnes des occurrences **déjà connues** (même réponse GBIF, nouveau compteur `occurrencesDetailUpdated` dans l'événement) ; `EnrichmentTargets.mediaTargets()` gagne la cible **D** (« observation dont aucun des 4 nouveaux champs n'est rempli ») ; **une** exécution `./enrich media --force` suit la migration ; avant/après consignés dans `docs/enrichment.md` ; `./enrich status` expose la complétude.
- **FR-013** *(D10, SDK GBIF)* : le SDK GBIF DOIT exposer `eventTime`/`institutionCode`/`locality`/`verbatimLocality`/`stateProvince`/`occurrenceID` (nullable, additif — **six champs**) en **0.2.0**, documentés « présents dans la réponse réelle, absents de la spec OpenAPI officielle » ; `api/pom.xml` suit ; **aucune publication** n'est déclenchée par cette phase.
- **FR-014** *(D10, SDK api)* : OpenAPI (`sdk/specs/api-docs.json`) et SDK (`api/sdk`) DOIVENT être régénérés **ensemble** en **0.6.0** (additif : un endpoint, des DTO ; aucun modèle existant modifié) ; **publication GitHub Packages différée** (documentée dans le README du SDK) ; aucun `release.sh` n'est exécuté sans accord explicite.
- **FR-015** : l'enrichissement du détail est **best-effort** (taxon, auteur, observations) — cf. scénario US1.7 ; seuls le chargement du quiz et la résolution des amis sont bloquants.

## Hors périmètre

Bouton « Lancer une partie » côté serveur (épic Jeu) ; `isLiked` dans le payload (EXP-05 Q6=A) ; pagination du détail ; `UNLISTED` par lien (partage, à rouvrir) ; organe de la SpecieCard ; **exposition de `source_url`** (D6) ; reverse geocoding (D2) ; nom de pays localisé côté serveur ; suppression/édition de quiz ; « quiz récemment consultés » ; modification des 5 onglets ; appel GBIF multi-`taxonKey` (C-A3, rejeté) ; nettoyage automatique des observations sans média exploitable (point ouvert) ; mise en cache HTTP (`Cache-Control`) du détail.

## Flow-back prévu

- `docs/roles-and-permissions.md` : documenter `GET /quizzes/{id}` (auth-only, borné) et `GET /quizzes/{id}/detail` (**public**, groupe de visibilité, `SYSTEM_GENERATED` au destinataire) ; différence assumée avec la règle du like.
- `docs/enrichment.md` : chantier **D** (champs d'occurrence), **read-through du détail** (limiteur, scheduler, disjoncteur, propriétés `observation.enrichment.detail.*`), résultats du backfill unique, compteur `observations_without_displayable_media`.
- `docs/liquibase-notes.md` : `observation-3` / `observation-4` et leur rollback.
- `specs/EXP-02A-rechercher-quiz/spec.md` l. 221 : « dette EXP-04 » **éteinte** ; `specs/EXP-05-quiz-favoris/spec.md` § Hors périmètre : détail **livré** ; `SecurityConfig.kt` : commentaire l. 41.
- `sdk/README.md` : section « 0.6.0 — additive (EXP-04) ».

## Points ouverts (signalés au lead — non bloquants pour la revue du plan)

1. **Observation `id 201`** (aucun média réutilisable, résidu de C) : report seulement (compteur) ; suppression automatique non décidée (pourrait être épinglée par un quiz — aucune FK).
2. **`top-up-below = 1`** — **arbitré le 2026-12-09** : garder **1** (littéral de la note : « pas encore de média ») ; le texte produit dit désormais « jusqu'à 3 images par espèce » ; passer à 3 (« compléter jusqu'à 3 ») reste un simple réglage de propriété, sans code.
3. **Plafond de cache** `max-observations-per-taxon = 10` : un taxon rempli à la demande reçoit jusqu'à **20** observations (plafond propre au chemin de lecture, `top-up-target`) ; la passe CLI garde 10.

## Améliorations proposées aux descriptions Linear (signalées, non appliquées)

1. **PLANT-59** : répondre à la question de localisation — *vérifié le 2026-12-09 : GBIF sert `locality`/`verbatimLocality`/`stateProvince` ; aucun reverse geocoding ; champs absents du SDK local, ajoutés en 0.2.0*.
2. **PLANT-59** : `eventTime` et la localisation sont **sparse** chez GBIF (jeux institutionnels) → rangées absentes masquées ; renommer « References » en « URL source » (`source_url`, `references` est un mot réservé SQL).
3. **PLANT-46** : critère 1 — le flux de jeu n'existe pas : bouton présent et actif, action placeholder.
4. **PLANT-46** : l'icône d'app bar `97:2812` est hors périmètre ; seul le cœur est retenu.
5. **PLANT-46/59** : les observations épinglées sont **vides en dev** ; les images viennent du cache puis du **read-through GBIF** (note de l'utilisateur) ; documenter les ids factices 1..4 des seeders (taxons non enregistrés).

## Révision — flow-back REF-01 (2026-12-13, PLANT-64)

- Ids de taxon en **`String`** (Catalogue of Life) : `QuizDetailSpeciesDtoOut.taxonId`. `SpeciesImageDtoOut.creator` est retiré ; le crédit est `rightsHolder`, qui reprend le créateur quand la source ne nomme pas de titulaire.
- Le **read-through GBIF du détail est désactivé par défaut** (`observation.enrichment.detail.enabled: false`) : le cache est rempli par `./ingest gbif`, et une espèce sans observation en cache répond `UNAVAILABLE` sans appel GBIF. Réactivable par propriété, avec les mêmes règles qu'en EXP-04.
- Le détail lit une observation par son taxon exact **ou** par son espèce (`species_taxon_id`) : les photos d'une variété servent l'espèce.
- Détail : `specs/REF-01-referentiel-taxonomique-ingestion/`.

## Révision — flow-back 009 (2026-12-14, PLANT-48 / PLANT-65)

- Le détail sert le nom vernaculaire dans la langue de `Accept-Language` (repli anglais) et répond `Vary: Accept-Language`.
- La file de remplissage a deux voies : le détail (FIFO) passe après la recherche d'espèces, avec au plus 3 remplissages de recherche d'affilée devant lui. Le disjoncteur et l'intervalle GBIF sont désormais sous `observation.enrichment.media.*`.
- Les recherches d'occurrences ne demandent que `basisOfRecord = HUMAN_OBSERVATION`.
- Détail : `specs/009-creer-quiz-recherche-especes/`.
