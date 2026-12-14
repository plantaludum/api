# Feature Specification: 008-creer-quiz-selection-especes — Tranche API « Sélectionner les espèces du quiz : recherche de taxons »

**Feature Branch**: `feat/008-creer-quiz-selection-especes` (à créer en phase implement — **aucune branche créée** à ce stade)

**Produit (ID stable)**: `008-creer-quiz-selection-especes` (**décidé, Q1** — remplace la proposition `008-selection-especes` ; identifiant commun aux deux dépôts, suite de l'épic « Créer un Quiz » dont `007-creer-quiz` fut la première tranche) — Linear **PLANT-35** « Sélectionner les espèces du quiz » (+ sous-tâche **PLANT-63** « Specie Card », volet purement mobile) ; miroir `mobile/specs/008-creer-quiz-selection-especes/spec.md`. **Hors lot** : les lectures existantes (feed, search quiz, détail, likes). La création de quiz (`POST /api/v1/quizzes`, épinglée par 007) n'évolue que d'**un plafond** `MAX_SPECIES = 10` (Q6=B — évolution assumée du contrat 007).

**Created**: 2026-12-11 | **Updated**: 2026-12-12

**Status**: **Approved** (2026-12-12) — décisions Q1..Q8 de l'utilisateur intégrées (§ Décisions clarify). Le plan est `plan.md`.

## Décisions clarify (utilisateur, 2026-12-12 — intégrées)

| Q | Décision | Effet sur la tranche API |
|---|---|---|
| Q1 | Id produit `008-creer-quiz-selection-especes` | renommage ; branche `feat/008-creer-quiz-selection-especes` (à créer en implement) |
| Q2 | **A** — recherche dans les taxons **enregistrés en base** ; catalogue enregistré seulement, **pas de GBIF live** | aucun appel GBIF dans la recherche ; aucun auto-enregistrement |
| Q3 | **A** — photos **dans la réponse** de recherche : ≤ 3, servies du cache, **aucun GBIF in-request** | `media` dans `TaxonSearchDtoOut` (FR-003) ; contrat `observation-api` à étendre (FR-006) |
| Q4 | **A** — écran de sélection plein écran | volet mobile |
| Q5 | **A** + note « Pour l'instant, pagination par 5 résultats » | `PagedResult`, `size` laissé au client (mobile = 5) ; défaut/clamp du `PageQuery` inchangés |
| Q6 | **B** — plafond de **10** espèces par quiz | `MAX_SPECIES = 10` au domaine `quiz`, **400** contractuel (FR-009) |
| Q7 | **A** — épinglage exclu | `observationIds` vides à la création ; contrat inchangé |
| Q8 | **B** + note : l'écran de sélection est un écran d'**ajout pur** ; il n'affiche pas les espèces déjà sélectionnées | **exclusion serveur** `excludeTaxonIds` (FR-001) |

**Input**: Linear PLANT-35 — « Un champ de recherche permet de trouver des espèces par nom » ; « Les résultats s'affichent sous forme de cartes avec 3 photos ». Volet serveur du lot : **un seul nouveau contrat de lecture** — chercher des taxons par nom (scientifique ou vernaculaire) et servir de quoi remplir les cartes (noms + photos). L'ajout au quiz lui-même est déjà servi : `POST /quizzes` prend `species: List<QuizSpeciesDtoIn(taxonId)>` (007 FR-001), inchangé.

> **Découpage** : (1) **un nouvel endpoint** `GET /api/v1/taxons/search` — le contrat n'existe à **aucun** étage (vérifié : contrôleur, ports in/out, OpenAPI publié `sdk/specs/api-docs.json`, SDK généré 0.6.0) ; (2) **aucune migration de schéma** — `taxon`, `taxon_vernacular_name`, `taxon_ancestor` et le cache média du contexte `observation` existent ; (3) **OpenAPI + SDK régénérés ensemble** et publiés en **0.7.0 avant la validation mobile** (constitution § Contrats) ; (4) la création de quiz reste **inchangée** : les `taxonId` sélectionnés partent tels quels dans `CreateQuizDtoIn`.

## Contexte

`007-creer-quiz` a épinglé le contrat complet de création ; le bouton « Ajouter une espèce » du mobile est un placeholder qui attend précisément ce lot. La chaîne manquante est la **recherche d'espèces**. Deux spécificités :

1. **Premier endpoint de lecture du contexte `taxon` destiné aux utilisateurs** : le module `taxon` n'expose aujourd'hui que `POST /api/v1/taxons` (admin) et `GET /api/v1/taxons/{id}` ; son port `TaxonApi` (getTaxonWithId, getTaxaWithIds, registerTaxon, refreshTaxonVernacularName) et son port out `FindTaxonPort` (findById, findByIds) n'ont **aucune recherche par nom**. La nouvelle lecture reste **dans le contexte `taxon`** — les taxons appartiennent à `taxon`, pas à `quiz` (constitution § Frontières ; le quiz consomme déjà `taxon-api`).
2. **Les « cartes avec 3 photos » ont déjà leur machinerie serveur** : le cache média GBIF du contexte `observation` sert déjà les ≤ 3 images par espèce de `GET /quizzes/{id}/detail` et le `preview` des cartes de quiz (`MediaDtoOut`) ; `GET /api/v1/observations/taxa/{taxonId}/images` fait du read-through GBIF. Il ne reste qu'à **exposer** ces médias dans la réponse de recherche (Q3=A, décidé) — **sans appeler GBIF dans la requête** (le préchauffage est le rôle d'`./enrich` et de l'ingest admin, pas d'une recherche interactive).

## État des lieux (lecture seule, `api` `main@740c610` == origin, 2026-12-11)

Arbre propre : seuls `.specify/presets/` et `.specify/workflows/.cache/` sont non trackés (outillage préexistant, non touchés).

### A. Le contexte `taxon` aujourd'hui

- **Web** : `TaxonController` — `registerTaxon` (POST `/api/v1/taxons`, `@PreAuthorize(HasRole.ADMIN)`, 200/409) et `getTaxon` (GET `/api/v1/taxons/{id}`, 200/404). **Aucune recherche** (`V1TaxonPaths` : 2 constantes seulement).
- **Ports in** (`taxon-api`) : `TaxonApi` = getTaxonWithId, getTaxaWithIds, registerTaxon, refreshTaxonVernacularName. Aucun query de recherche ; les commandes/query existants suivent le style `Query`/`Command` + events.
- **Port out** : `FindTaxonPort` = findById, findByIds — à étendre (ou port dédié) pour la recherche par nom.
- **Persistance** : `TaxonEntity` (table `taxon`) : `id` (= GBIF usage key), `scientificNameFull/Canonical/Authorship`, clés GBIF ; `taxon_ancestor` (key, name, rank) ; `taxon_vernacular_name` (**(taxon_id, language)** : name, **preferred**) — le vernaculaire préféré FR est déjà le concept servi par `TaxonDtoOut.vernacularName` (nullable, repli client sur le nom scientifique).
- **Domaine** : `Taxon`, `ScientificName`, `VernacularName`, `Lineage`, `TaxonRank` — hexagonal + Arrow (AGENTS.md), aucune exception dans les workflows.

### B. Le corpus recherchable (seeders — vérifié au code)

- **DEV** : `DemoQuizzesSeeder` enregistre **32 taxons GBIF réels** (Bellis perennis, Papaver rhoeas, Taraxacum officinale…) via `TaxonApi.registerTaxon`, **sans vernaculaire fourni** → l'enregistrement enrichit best-effort depuis GBIF (`TaxonVernacularNameEnrichedEvent`) ; les 30 quiz démo y référencent 4..10 espèces. La recherche par nom vernaculaire en DEV dépend donc de l'enrichissement déjà passé (pas déterministe en test — les tests enregistreront leurs taxons via le POST admin, avec vernaculaire fourni).
- **PROD** : `EditorialQuizzesSeeder` enregistre **8 taxons avec vernaculaire FR** (« Hépatique à trois lobes », « Coucou », « Bleuet »…), complets sans GBIF.
- **Préchauffage** : `./enrich` (server, `EnrichmentTargets`) cible les taxons sans observation/nom FR ; `POST /observations/taxa/{id}/ingest` (admin) force le remplissage. Le cache média est rempli **pour les taxons utilisés par des quiz**, pas pour tous : certaines cartes de recherche n'auront pas (encore) de photos — c'est un état de données, pas un défaut de contrat.
- **Invariant 007 à préserver** : les `taxonId` d'un quiz ne sont **pas vérifiés** à la création (ids factices des tests feed). La recherche porte sur les taxons **enregistrés** ; aucune validation d'existence n'est ajoutée à la création (007 l'a exclue — casserait les seeders).

### C. Les médias (photos) existent déjà

- `GET /api/v1/observations/taxa/{taxonId}/images` : read-through GBIF, `limit` (défaut 12), toujours 200 (taxon inconnu → liste vide, jamais 404), authentifié par la règle `/api/**`.
- `MediaDtoOut` (`observation-api`) : url, type, title?, attributionText, licenseType, allowsReuse — la forme déjà consommée par le mobile (preview des cartes de quiz, images du détail).
- Le détail quiz sert **≤ 3 observations par espèce, choisies par l'API** (`QuizDetailDtoOut`) — le mobile ne sélectionne ni ne complète jamais les images : la règle de choix « 3 » est serveur.

### D. Sécurité, OpenAPI, SDK, docs, dépendances

- **Sécurité** (`SecurityConfig.kt`) : GET `/quizzes/search`, `/quizzes/*/detail`, `/feed` → `permitAll` ; le reste `/api/**` → `authenticated()`. Un `GET /taxons/search` hériterait d'**authenticated** sans ligne nouvelle (l'endpoint ne sert que le flux de création, connecté ; lecture non sensible).
- **OpenAPI publié** (`sdk/specs/api-docs.json`) : **aucun path de recherche de taxons** (vérifié : seuls `/taxons` POST et `/taxons/{id}` GET). SDK généré 0.6.0 : `TaxaApi` = getTaxon + registerTaxon ; `ObservationsApi.getTaxonImages` publié mais **jamais appelé** par le mobile.
- **Dépendances cross-module déjà installées** : `quiz-api`/`quiz` dépendent de `taxon-api` **et** de `observation-api` (`MediaDtoOut` dans `QuizSpeciesDtoOut`). **Correction (plan)** : `taxon` déclare déjà `observation-api` (`taxon/pom.xml`, `ObservationIngestionAdapter`) — l'arête Maven existe ; servir les médias n'y ajoute qu'un port de lecture (Q3, FR-006).
- **Docs** : `docs/roles-and-permissions.md` (mis à jour par 007) documente les endpoints quiz — rien sur un search taxons (flow-back à l'implement).

## Verdict de contrat API

| Besoin du lot (PLANT-35) | État actuel (vérifié) | Verdict |
|---|---|---|
| Rechercher des espèces par nom (vernaculaire ou scientifique) | **N'existe à aucun étage** (web, ports, OpenAPI, SDK) | **À créer** : `GET /api/v1/taxons/search` (FR-001/FR-002) |
| Résultats sous forme de cartes avec (≤) 3 photos | Machinerie média existante (cache `observation`, `MediaDtoOut`, règle « 3 choisis par l'API » du détail) | **À exposer dans la réponse** (Q3=A décidé, FR-003) via un port cache-seul d'`observation-api` à ajouter (FR-006) |
| Ajouter les espèces sélectionnées au quiz | `POST /quizzes` épinglé par 007 (`species: List<QuizSpeciesDtoIn(taxonId)>`) | **Seul le plafond change** (FR-009) ; reste inchangé (FR-008) |
| Plafond d'espèces par quiz | Aucun `MAX_SPECIES` au domaine (min 4 seul) | **À créer** : `MAX_SPECIES = 10`, 400 (Q6=B, FR-009) — évolution du contrat 007 |
| Exclusion des espèces déjà choisies | Absente | **À créer** : `excludeTaxonIds` (Q8, FR-001) |
| Vérification d'existence des taxons à la création | Absente (invariant seeders, 007 Hors périmètre) | **Hors périmètre confirmé** |
| Épinglage d'observations (`observationIds`) | Champ libre non vérifié (007 point ouvert n°3) | **Hors périmètre** (Q7=A) |
| SDK mobile | 0.6.0 consommé (`TaxaApi` sans recherche) | Régénération + publication **0.7.0** avant validation mobile (FR-005) |

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Trouver des espèces par nom (Priority: P1 — PLANT-35, critère 1)

**Independent Test** : taxons de test enregistrés via `POST /taxons` (admin, vernaculaire fourni — déterministe, sans dépendance à l'enrichissement) ; `GET /api/v1/taxons/search?q=pavot` renvoie les correspondants scientifiques et vernaculaires ; `?q=PAQUERETTE` (casse/accents) trouve « Pâquerette » ; `?q=` → 400.

**Acceptance Scenarios**:

1. **Given** des taxons enregistrés (nom scientifique + vernaculaire préféré FR), **When** `GET /taxons/search?q=<terme>`, **Then** `200` `PagedResult` des taxons dont le nom scientifique canonique **ou** le vernaculaire préféré FR correspond, insensible à la casse et aux accents.
2. **Given** `q=pavot`, **Then** les taxons dont le canonique **ou** le vernaculaire contient « pavot » apparaissent (préfixe et substrat).
3. **Given** `q=PAQUERETTE` (majuscules, sans accent), **Then** le taxon « Pâquerette » apparaît (précédent EXP-02A : l'accent ne doit pas casser la recherche).
4. **Given** `q` vide/blanc ou < 2 caractères, **When** GET, **Then** `400` `ValidationApplicationError` (paramètre obligatoire, motif quiz search).
5. **Given** un terme sans correspondant, **Then** `200` page vide (`items: []`, `totalElements: 0`) — jamais 404.
6. **Given** `page`/`size`, **Then** pagination au motif `PagedResult` (items, page, size, totalElements, totalPages), tailles bornées (clamp du `PageQuery` quiz search).

### User Story 2 - Servir les cartes (Priority: P1 — PLANT-35, critère 2)

**Independent Test** : un taxon du pool avec observations en cache → sa ligne porte ≤ 3 `MediaDtoOut` ; un taxon sans média → `media` vide ; aucun appel GBIF n'est émis pendant la recherche.

**Acceptance Scenarios**:

1. **Given** un taxon avec ≥ 3 médias en cache, **Then** `media` porte exactement 3 entrées (même règle de sélection que le détail quiz — le choix des images reste serveur).
2. **Given** un taxon avec 1-2 médias, **Then** `media` les porte tous (jamais complété artificiellement).
3. **Given** un taxon sans média en cache, **Then** `media: []` ; **aucun appel GBIF dans la requête** (pas de read-through dans le search — le préchauffage est le rôle d'`./enrich`/ingest ; le mobile affiche son placeholder).
4. **Given** deux recherches successives du même terme, **Then** ordre stable (proposition : nom scientifique canonique asc — aucun scoring).

### User Story 3 - Accès et périmètre de sécurité (Priority: P2)

1. **Given** un appelant authentifié (sans rôle particulier — lecture taxon non limitée au rôle USER, comme `GET /taxons/{id}`), **When** GET, **Then** `200`.
2. **Given** un anonyme, **When** GET, **Then** `401` (règle `/api/**` existante — **aucune** ligne `permitAll` nouvelle ; le mobile n'appelle cet endpoint que depuis le formulaire de création, connecté).

## Requirements fonctionnels

- **FR-001** *(nouveau contrat)* : `GET /api/v1/taxons/search` DOIT exposer la recherche : paramètres `q` (obligatoire, trim, longueur minimale 2), `page`/`size` (motif `PageQuery` du quiz search : clamp + défauts ; le mobile demande `size=5`), **`excludeTaxonIds`** (optionnel, liste d'ids répétée `?excludeTaxonIds=1&excludeTaxonIds=2`, **borné à `MAX_SPECIES` valeurs** — au-delà ⇒ `400` ; ids inconnus ignorés) : les taxons listés sont **exclus du résultat avant pagination et avant calcul de `totalElements`** (Q8) ; `operationId = searchTaxons` ; réponse `200 PagedResult<TaxonSearchDtoOut>` ; `400` `ValidationApplicationError` si `q` invalide ; anonyme ⇒ `401` par la règle existante (aucune entrée `permitAll`) ; aucun rôle dédié (lecture authentifiée, comme `GET /taxons/{id}`).
- **FR-002** *(matching)* : la recherche DOIT matcher le nom scientifique **canonique** et le vernaculaire **préféré FR** (`taxon_vernacular_name.preferred`), insensible à la casse et aux accents, en préfixe et substrat. Implémentation laissée au plan sur le corpus actuel (ordre de grandeur : 40 lignes — un `ILIKE` unaccent suffit ; une FTS/tsvector dédiée serait surdimensionnée), mais l'**insensibilité aux accents est exigée** (précédent EXP-02A : « pres » devait trouver « prés »). Tri par défaut défini et stable (proposition : nom scientifique canonique asc).
- **FR-003** *(DTO de réponse)* : `TaxonSearchDtoOut` DOIT porter : `id`, `scientificName` (canonique), `scientificNameFull`, `vernacularName` (préféré FR, nullable — même sémantique que `TaxonDtoOut`), `classification` (réutiliser `ClassificationDtoOut`), `media: List<MediaDtoOut>` (**≤ 3**, servis depuis le cache observation **uniquement** via un contrat `observation-api` cache-seul, aucun appel GBIF dans la requête). Pas de champ hors noms, classification et médias (payload de carte).
- **FR-004** *(tests web — le vrai chantier)* : un **`TaxonSearchTest`** (server, Testcontainers, motif `QuizSearchTest`) DOIT épingler : (a) matching scientifique ; (b) matching vernaculaire préféré FR ; (c) insensibilité accents/casse ; (d) `400` q vide et q < 2 ; (e) `401` anonyme ; (f) pagination (page/size/totalElements, clamp) ; (g) `media` ≤ 3 depuis le cache — taxon avec médias, taxon sans (`media: []`) ; (h) page vide sur terme inconnu (jamais 404) ; (i) tri stable. Taxons de test enregistrés via `POST /taxons` admin avec vernaculaire fourni (déterministes, sans dépendance à l'enrichissement best-effort). Tests unitaires du workflow au motif `taxon` existant (`GetTaxonUseCaseTest`).
- **FR-005** *(SDK/OpenAPI)* : `sdk/specs/api-docs.json` et le code généré (`api/sdk`) DOIVENT être **régénérés ensemble** (constitution § Contrats) ; le SDK est publié en **0.7.0 avant la validation mobile** ; `TaxaApi.searchTaxons` expose l'opération (`PagedResult` annoncée dans l'OpenAPI — leçon EXP-01 : l'enveloppe de page fait partie du contrat publié).
- **FR-006** *(architecture)* : la recherche reste **dans le contexte `taxon`** : nouveau `SearchTaxaQuery` (port in, style Query + event) + extension du port out (`FindTaxonPort` ou port dédié) + requête du `TaxonPersistenceAdapter` ; **justification de la dépendance (Q3=A)** : `taxon` déclare **déjà** `observation-api` (`taxon/pom.xml`, `ObservationIngestionAdapter` — pré-chauffage à l'enregistrement), donc **aucune nouvelle arête Maven** ; ce lot ajoute un second usage, **en lecture**, via un **nouveau port in cache-seul d'`observation-api`** (`GetCachedImagesForTaxaQuery(taxonIds, perTaxon = 3)`, batch, jamais de top-up GBIF — la requête existante `getPreviewImagesForTaxa` ne rend qu'**1** image, `getObservationsForTaxa` peut écrire/appeler GBIF) consommé par un **port out** `TaxonMediaPort` de `taxon` et son adapter `adapter.out.module` (motif `ObservationIngestionAdapter`, `ModuleApiRegistry.require`) — **jamais d'import d'implémentation `observation`** ; les règles ArchUnit sont conservées/renforcées en conséquence ; workflows en Arrow (`Either`/`Raise`), aucune exception métier (AGENTS.md).
- **FR-009** *(plafond — Q6=B, évolution du contrat 007)* : le domaine `quiz` DOIT porter `MAX_SPECIES = 10` (`internal const val`, complément de `MIN_SPECIES = 4`, même site `Quiz.newQuizData`) ; `POST /api/v1/quizzes` avec > 10 espèces ⇒ **`400` `ValidationApplicationError`**, message « A quiz must cover at most 10 species, got N » ; l'OpenAPI de `CreateQuizDtoIn.species` DOIT annoncer `maxItems`/description cohérents (région SDK régénérée). **Ceci modifie le contrat épinglé par 007** (007 : « aucun maximum ») : `QuizCreateTest` est **étendu** (cas 3 bis : 10 ⇒ 201 ; 11 ⇒ 400) et la note est reportée dans `specs/007-creer-quiz/`. Les seeders (`DemoQuizzesSeeder` : 4..10 ; `EditorialQuizzesSeeder` : 4) restent conformes ; **risque de réhydratation** : `newQuizData` sert aussi à relire la base (`QuizPersistenceAdapter`) — un quiz persisté à > 10 espèces deviendrait illisible ; gate de données au plan.
- **FR-007** *(docs)* : `docs/roles-and-permissions.md` DOIT documenter `GET /api/v1/taxons/search` : authentifié (401 anonyme), 400 (q), matching (scientifique + vernaculaire préféré FR, accents), `excludeTaxonIds`, `media` ≤ 3 depuis le cache, page vide jamais 404 ; plafond 10 espèces (400) dans la section « Creating a quiz ».
- **FR-008** *(invariants protégés)* : `POST /api/v1/quizzes` (007 FR-001), `GET /taxons/{id}`, `GET /observations/taxa/{id}/images`, la validation **laxiste** des `taxonId` à la création, `MIN_SPECIES = 4` restent **inchangés** ; **aucune migration Liquibase** ; le seul changement de la création est `MAX_SPECIES` (FR-009) ; aucun nouvel état de seeder.

## Hors périmètre

Recherche live GBIF proxifiée et auto-enregistrement de taxons à la sélection (Q2=B/C du miroir — décision produit séparée : qui peut agrandir le catalogue) ; validation d'existence des taxons à la création de quiz (007) ; épinglage d'observations (Q7=A — `observationIds` vides) ; recherche par classification/famille, filtres, tri exposition ; FTS/tsvector dédiée si l'ILIKE unaccent suffit ; `permitAll` anonyme ; mutation de taxons (`registerTaxon` reste admin) ; paramètre `includeMedia=false` ; tout changement à feed/search/détail/like/play ; UI mobile (miroir mobile).

## Points ouverts (non bloquants — tranchés au plan)

1. **Mécanisme d'exclusion (Q8)** : **tranché au plan** — exclusion **serveur** par `excludeTaxonIds` (un filtrage local casserait la pagination par 5 : pages de moins de 5, `totalElements` faux, load-more trompeur). Alternative écartée : `POST /taxons/search` avec corps (non idiomatique pour une lecture, hors motif quiz search).
2. **q minimal = 2** (maintenu, seuil EXP-02A).
3. **Tri par défaut** : nom scientifique canonique asc (aucun scoring dans ce lot).
4. **`media` toujours servis** (un seul consommateur : les cartes).
5. **Réhydratation vs `MAX_SPECIES`** : voir FR-009 et plan (gate de données).

## Flow-back prévu

- `docs/roles-and-permissions.md` : section `GET /api/v1/taxons/search` (FR-007).
- `specs/007-creer-quiz/` : le point ouvert n°3 (observationIds non vérifiés) reste ouvert et confirmé (Q7=A) ; le placeholder mobile « Ajouter une espèce » est résolu par ce lot.
- `docs/modulith.md` : la lecture cache-seul `taxon → observation-api` (arête Maven préexistante, nouveau port) est mentionnée.
- `specs/007-creer-quiz/` : note croisée — **plafond `MAX_SPECIES = 10` introduit par 008** (contrat 007 « aucun maximum » levé).
- Rien d'autre : `POST /quizzes` et les lectures existantes ne bougent pas.

## Améliorations proposées aux descriptions Linear (signalées, non appliquées)

1. **PLANT-35** : préciser que la recherche porte sur le **catalogue enregistré** (Q2=A) et reformuler « cartes avec 3 photos » en « jusqu'à 3 photos » (réalité des données).
2. **PLANT-63** : proposer une description fonctionnelle de la carte (aujourd'hui un lien seul) — voir miroir mobile, même formulation.

## Addendum — revue d'implémentation (utilisateur, 2026-12-12) — statut Approved maintenu

1. **Un seul média preview par taxon** : `TaxonSearchDtoOut.media: List<MediaDtoOut>` (≤ 3) est remplacé par **`previewMedia: MediaDtoOut?`** (un seul média, `null` si le cache n'en a pas). La règle de choix reste celle du détail de quiz (même cache, même sélection, première image ; GBIF jamais appelé). FR-003, US2 #1..#3 et FR-004 (g) se lisent désormais « au plus 1 média ». Le reste du contrat (`q` ≥ 2, pagination, `excludeTaxonIds`, tri, 400/401) est inchangé. SDK régénéré, toujours 0.7.0, non publié.
2. **Modal de confirmation avant suppression** (volet mobile uniquement, voir miroir) : aucun effet sur l'API.

## Révision — flow-back REF-01 (2026-12-13, PLANT-64)

- `GET /api/v1/taxons/search` garde sa **forme** (chemin, `q` ≥ 2, `page`/`size`, `excludeTaxonIds` ≤ 10, tri, `TaxonSearchPageDtoOut`, 400/401) : c'est le sens de « contractuellement identique » (A-5). Ses **résultats sont resserrés aux espèces** (`rank = 'species'`) du référentiel Catalogue of Life, qui remplace le « catalogue enregistré » de Q2=A.
- Les ids de taxon sont des **ids Catalogue of Life** (`String`, ex. `3W7ZK`) : `TaxonSearchDtoOut.id`, `excludeTaxonIds` (une valeur hors format répond `400 VALIDATION_ERROR`), `QuizSpeciesDtoIn.taxonId`. SDK api **0.8.0**, non publié (consommé par `includeBuild`).
- Les noms vernaculaires viennent de l'import ColDP (toutes langues ; la recherche lit `fra`), plus de GBIF.
- Détail : `specs/REF-01-referentiel-taxonomique-ingestion/`.

## Révision — flow-back 009 (2026-12-14, PLANT-48 / PLANT-65)

- FR-002 (matching) est remplacée : `GET /api/v1/taxons/search` cherche par mots et par fragment, sur le canonique, les langues de `Accept-Language` et l'anglais ; le tri est par qualité de correspondance, puis longueur du nom, canonique et id (plus le seul tri canonique).
- La preview n'est plus « cache seul sans suite » : chaque item porte `previewStatus`, un remplissage GBIF en arrière-plan est mis en file pour les taxons sans image, et `GET /api/v1/observations/taxa/previews` sert la suite. La requête de recherche n'attend toujours pas GBIF. `includePreview=false` ne lit et ne demande rien.
- Défauts couplés : `includePreview=true` côté api, toggle « Photo » actif par défaut côté mobile ; le mobile envoie toujours `includePreview`. Tout changement de l'un est noté dans les deux dépôts.
- SDK api 0.9.0, non publié et rien n'est déployé. Détail : `specs/009-creer-quiz-recherche-especes/`.
