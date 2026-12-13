# Feature Specification: EXP-01 — Tranche API « Parcourir les quiz disponibles »

**Feature Branch**: `feat/exp-01-parcourir-quiz`

**Produit (ID stable)**: `EXP-01` (partagé avec `mobile`, Notion et claude-mem)

**Created**: 2026-11-29

**Status**: Draft — clarify déjà résolu côté `mobile` (Q1–Q5, NQ1–NQ3) ; aucune question ouverte

**Input**: User description: « EXP-01 — Parcourir les quiz disponibles, tranche API. Le mobile (`mobile/specs/001-parcourir-quiz-disponibles/`) a besoin de trois prérequis serveur qu'il ne peut pas produire lui-même : (A) un contrat de liste paginée qui décrive l'enveloppe réellement renvoyée par le runtime, (B) le nom vernaculaire français de l'espèce représentée sur chaque carte, (C) un catalogue GLOBAL éditorial non vide pour un visiteur anonyme. Le tout doit être régénéré dans le SDK et publié avant la validation mobile. »

**Contexte**: EXP-01 est une feature **transverse** `api` + `mobile`. Cette spec couvre la **seule tranche API** (contrat, vernaculaire, seed, SDK). L'UI, le cache local Room, le TTL 30 jours et la borne LRU appartiennent à `mobile/specs/001-parcourir-quiz-disponibles/`.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Une liste paginée est annoncée telle qu'elle est servie (Priority: P1)

Un développeur mobile branche le défilement infini d'Explorer. Il génère le SDK depuis l'OpenAPI : `searchQuizzes` et `getFeed` doivent exposer une enveloppe de page (`items`, `page`, `size`, `totalElements`, `totalPages`) — exactement ce que le serveur renvoie déjà — et non un élément isolé.

**Why this priority**: sans enveloppe annoncée, le mobile ne peut connaître `totalPages`, donc ne peut pas savoir quand arrêter le défilement infini ni distinguer une page vide d'une erreur. C'est le prérequis n°1 de la liste.

**Independent Test**: régénérer le SDK depuis le serveur démarré, puis vérifier que `QuizzesApi.searchQuizzes` et `FeedApi.getFeed` renvoient `QuizSearchPageDtoOut` / `FeedPageDtoOut`, et que `GET /api/v1/quizzes/search?size=1` renvoie bien les cinq champs d'enveloppe.

**Acceptance Scenarios**:

1. **Given** l'API démarrée et un catalogue non vide, **When** on appelle `GET /api/v1/quizzes/search?page=0&size=20`, **Then** la réponse contient `items`, `page`, `size`, `totalElements`, `totalPages` avec `totalPages = ceil(totalElements / size)`.
2. **Given** une requête `size=500`, **When** la réponse est produite, **Then** `size` renvoyé vaut `100` (valeur clampée) et `page` renvoyé est la page sûre.
3. **Given** une requête `page` au-delà de la dernière page, **When** la réponse est produite, **Then** `items` est vide, `totalElements` et `totalPages` restent exacts, et aucune erreur n'est levée.
4. **Given** `GET /api/v1/feed`, **When** le SDK est régénéré, **Then** `getFeed` renvoie `FeedPageDtoOut` avec la même enveloppe et des `items` de type `FeedItemDtoOut`.
5. **Given** le snapshot OpenAPI commité, **When** on l'inspecte, **Then** les réponses 200 de `searchQuizzes` et `getFeed` référencent `QuizSearchPageDtoOut` et `FeedPageDtoOut`, plus `QuizDtoOut`/`FeedItemDtoOut` seuls.

---

### User Story 2 - Le nom vernaculaire français est exposé par le contrat quiz/feed (Priority: P1)

Un visiteur consulte une carte de quiz et lit « Pâquerette » à côté de « Bellis perennis L. ». L'API ingère le nom vernaculaire depuis GBIF au moment de l'enregistrement du taxon, le persiste, et l'expose dans `QuizTaxonDtoOut.vernacularName` (et dans le contrat taxon).

**Why this priority**: le mobile ne doit jamais appeler GBIF en direct (constitution, surcharge GBIF). Sans ce champ dans le contrat, la carte de l'US1 mobile reste incomplète et EXP-01 ne peut pas être démontré.

**Independent Test**: enregistrer un taxon sans vernaculaire avec un GBIF accessible, puis lire ce taxon : `vernacularName` vaut le nom FRA (préféré si plusieurs). Enregistrer un taxon avec un `vernacularName` fourni : la valeur fournie est conservée et aucun appel GBIF n'est nécessaire. Avec GBIF indisponible, l'enregistrement réussit et `vernacularName` est nul.

**Acceptance Scenarios**:

1. **Given** un taxon GBIF ayant au moins un nom vernaculaire `fra`, **When** il est enregistré sans vernaculaire fourni, **Then** un nom FRA est persisté et exposé par `TaxonDtoOut` et `QuizTaxonDtoOut`.
2. **Given** plusieurs noms FRA dont un marqué `preferred=true`, **When** l'ingestion choisit, **Then** le nom préféré est retenu ; à défaut de préféré, un choix déterministe est fait et documenté.
3. **Given** un taxon sans nom FRA, **When** il est enregistré puis lu, **Then** `vernacularName` est nul et rien n'échoue (repli mobile = nom scientifique, NQ1).
4. **Given** GBIF injoignable ou en erreur, **When** un taxon est enregistré, **Then** l'enregistrement aboutit avec `vernacularName` nul et l'incident est journalisé (jamais bloquant).
5. **Given** un `QuizDtoOut` demandé avec `includeTaxon=true`, **When** l'espèce a un vernaculaire FR, **Then** `species[i].taxon.vernacularName` le porte.
6. **Given** un `vernacularName` fourni dans `TaxonDtoIn`, **When** il est vide ou blanc, **Then** la requête est rejetée en validation (400).

---

### User Story 3 - Un visiteur anonyme voit un catalogue éditorial non vide (Priority: P1)

Un visiteur non connecté ouvre Explorer. Le catalogue GLOBAL éditorial seedé lui fournit quelques quiz complets (≥ 4 espèces chacun), ordonnés de façon déterministe, sans qu'il ait besoin de créer un compte.

**Why this priority**: sans seed, la démonstration anonyme d'EXP-01 est vide et le critère « liste non vide pour un visiteur » n'est pas démontrable.

**Independent Test**: exécuter `./seed up --type prod --only quiz:editorial-quizzes` sur une base migrée, puis appeler `GET /api/v1/quizzes/search?size=5` sans en-tête d'autorisation : la réponse contient des quiz `visibility=GLOBAL`, `type=USER_REGISTERED`, chacun avec au moins 4 espèces.

**Acceptance Scenarios**:

1. **Given** une base migrée sans données, **When** le seeder PROD éditorial est appliqué, **Then** au moins 3 quiz `GLOBAL` `USER_REGISTERED` existent, chacun avec au moins 4 espèces (`MIN_SPECIES`).
2. **Given** le seeder appliqué, **When** un client anonyme appelle `search` ou `getFeed`, **Then** il reçoit ces quiz et aucun quiz privé, « amis » ou par lien direct.
3. **Given** le seeder déjà appliqué, **When** on relance `up`, **Then** rien n'est dupliqué (idempotence portée par l'identité déterministe + `seeder_history`).
4. **Given** le seeder appliqué, **When** on exécute `down` puis `replay`, **Then** `down` supprime exactement les quiz créés, et `replay` les restaure à l'identique.
5. **Given** deux exécutions sur deux environnements, **When** la liste anonyme est chargée, **Then** l'ordre relatif des quiz éditoriaux est identique (dates de création distinctes et fixes).

---

### User Story 4 - Le SDK régénéré est versionné, publié et sans dérive (Priority: P2)

Un développeur mobile déclare une version publiée du SDK qui contient l'enveloppe paginée et le vernaculaire. Le code généré correspond exactement au snapshot OpenAPI commité.

**Why this priority**: la constitution exige que le SDK publié précède la validation mobile et qu'aucun contrat ne soit édité à la main. Sans cette étape, le mobile consomme un contrat périmé.

**Independent Test**: régénérer depuis le snapshot (`SKIP_FETCH=1`) et vérifier que l'arbre généré est inchangé (`git diff --exit-code`) ; vérifier que la version publiée est disponible dans GitHub Packages.

**Acceptance Scenarios**:

1. **Given** l'API démarrée avec le contrat corrigé, **When** on lance `sdk/scripts/generate.sh`, **Then** `sdk/specs/api-docs.json` et les modèles/APIs générés contiennent `QuizSearchPageDtoOut`, `FeedPageDtoOut` et `vernacularName`.
2. **Given** l'arbre généré commité, **When** on relance `SKIP_FETCH=1 sdk/scripts/generate.sh`, **Then** `git diff --exit-code` ne montre aucune différence (pas de dérive).
3. **Given** un changement de forme de réponse (élément → enveloppe), **When** la version est choisie, **Then** elle est **majeure de contrat** pour le SDK (0.1.0 → 0.2.0) et documentée comme telle.
4. **Given** la version publiée, **When** le mobile déclare la dépendance, **Then** la version déclarée est celle publiée, pas une version locale `includeBuild`.

---

### Edge Cases

- **Page au-delà de la dernière** : `items` vide, enveloppe exacte, HTTP 200 — pas 404.
- **`size` hors bornes** (0, négatif, > 100) : clampé à `1..100` ; `totalPages` calculé avec la taille effective.
- **`totalElements = 0`** : `totalPages = 0`, `items` vide.
- **Taxon GBIF sans nom `fra`** : `vernacularName` nul, aucune carte cassée.
- **Plusieurs noms `fra`** : `preferred` prioritaire, sinon choix déterministe (ordre stable du fournisseur), une seule valeur persistée par taxon et par langue.
- **Nom vernaculaire vide/blanc fourni** : rejet en validation, pas de ligne vide en base.
- **GBIF indisponible, lent ou en erreur** : enregistrement du taxon non bloqué, vernaculaire nul, journalisation.
- **Taxon déjà enregistré** : le seeder tolère `TaxonAlreadyExistError` et continue.
- **Quiz seedé avec moins de 4 espèces** : non lisible (le domaine applique `MIN_SPECIES` à la reconstruction) → interdit par le seeder, pas un cas d'affichage.
- **Quiz `SYSTEM_GENERATED`** : jamais listés (contrat actuel) ; ne pas les attendre côté mobile.
- **Migration taxon-2 sur base existante** : table additive, aucune donnée existante invalidée ; rollback documenté.
- **SDK non régénéré** : détecté par le contrôle de dérive, pas par une correction manuelle du JSON.

## Requirements *(mandatory)*

### Functional Requirements

**A — Contrat de pagination**

- **FR-001**: Le système DOIT déclarer et renvoyer, pour `GET /api/v1/quizzes/search`, `QuizSearchPageDtoOut` = `items: List<QuizDtoOut>`, `page: Int`, `size: Int`, `totalElements: Long`, `totalPages: Int`.
- **FR-002**: Le système DOIT déclarer et renvoyer, pour `GET /api/v1/feed`, `FeedPageDtoOut` = `items: List<FeedItemDtoOut>`, `page`, `size`, `totalElements`, `totalPages`.
- **FR-003**: Les DTO d'enveloppe DOIVENT être des types concrets et nommés (jamais un type générique) afin que le contrat publié décrive la page et non l'élément seul.
- **FR-004**: `page` et `size` renvoyés DOIVENT être les valeurs clampées (`page ≥ 0`, `1 ≤ size ≤ 100`), et `totalPages = ceil(totalElements / size)` avec `totalPages = 0` quand `size = 0`.
- **FR-005**: Le **runtime de pagination** (`PageQuery`/`PagedResult`) NE DOIT PAS être modifié : le correctif porte sur le contrat annoncé et le SDK, pas sur le comportement.

**B — Nom vernaculaire français**

- **FR-006**: `TaxonDtoIn` et `TaxonDtoOut` DOIVENT porter `vernacularName: String?` ; un `vernacularName` fourni DOIT être validé (non blanc).
- **FR-007**: `QuizTaxonDtoOut` DOIT porter `vernacularName: String?`, alimenté par le taxon ; il vaut `null` quand aucun nom FR n'est connu (repli mobile = nom scientifique, NQ1).
- **FR-008**: Le domaine `taxon` DOIT modéliser le vernaculaire comme un value object (`VernacularName(name, language, preferred)`) porté par `Taxon.vernacularNames`, avec validation à la construction.
- **FR-009**: Le schéma DOIT ajouter la table `taxon_vernacular_name` via un changeSet `taxon-2` (colonnes `taxon_id`, `language`, `name`, `preferred`, PK `(taxon_id, language)`, FK CASCADE vers `taxon`), avec **rollback documenté** et compatible avec la version déployée (table additive).
- **FR-010**: L'ingestion DOIT appeler GBIF `species.species.getNameUsageVernacularNames(usageKey)` (SDK `gbif-api-kotlin-sdk` 0.1.2), filtrer la langue `fra`, préférer `preferred=true`, et persister **au plus un** nom par taxon et par langue pour EXP-01.
- **FR-011**: L'ingestion DOIT être **best-effort et jamais bloquante** : toute panne GBIF donne `vernacularName = null`, journalisée, sans faire échouer `registerTaxon`.
- **FR-012**: Un `vernacularName` déjà fourni dans `TaxonDtoIn` DOIT être conservé et NE DOIT PAS déclencher d'appel GBIF (le seed est ainsi reproductible hors ligne).
- **FR-013**: `GetTaxonUseCase` (unitaire et batch) DOIT exposer la valeur FR préférée du taxon.
- **FR-014**: Les frontières `taxon` DOIVENT rester conformes : le client GBIF vit dans `adapter.out.gbif`, le port dans `application.port.out`, le câblage dans `config`; la règle ArchUnit `out.gbif` DOIT être ajoutée.

**C — Catalogue éditorial**

- **FR-015**: Un seeder `quiz:editorial-quizzes` DOIT exister : `SeederType.PROD`, `order = 40`, `USER_REGISTERED`, `visibility = GLOBAL`, auteur UUID fixe (non référencé par une FK), ids déterministes, `down()` exact, taxons enregistrés via `TaxonApi` en tolérant `TaxonAlreadyExistError`.
- **FR-016**: Chaque quiz seedé DOIT contenir **au moins 4 espèces** (`MIN_SPECIES`), avec des dates de création distinctes et fixes pour un ordre déterministe.
- **FR-017**: Le seeder DOIT rester CLI-only, sans exécution au boot, et être idempotent (identité déterministe + `seeder_history`).
- **FR-018**: Les taxons seedés DOIVENT porter un `vernacularName` FR fourni, afin que la carte soit complète sans dépendre de GBIF à l'exécution du seed.

**D — SDK**

- **FR-019**: `sdk/specs/api-docs.json` et les sources générées DOIVENT être régénérés ensemble via `sdk/scripts/generate.sh`, sans édition manuelle.
- **FR-020**: Le SDK DOIT être reconstruit, versionné et publié ; la version publiée DOIT être déclarée comme référence pour la validation mobile.
- **FR-021**: Un contrôle de dérive DOIT permettre de prouver que la régénération depuis le snapshot ne produit aucune différence (`SKIP_FETCH=1` + `git diff --exit-code`).

**E — Permissions et flow-back**

- **FR-022**: Les permissions existantes DOIVENT rester inchangées : `GET /api/v1/quizzes/search` et `GET /api/v1/feed` en `permitAll`; anonyme = `GLOBAL` uniquement; connecté = `GLOBAL` + ses quiz + `FRIEND` des amis acceptés.
- **FR-023**: La constitution `api` DOIT être corrigée en **flow-back** : l'affirmation « l'existant n'a pas d'enveloppe de pagination » est fausse (le runtime renvoie `PagedResult`; l'écart est dans l'OpenAPI/le SDK), avec bump de version et date de modification.

### Key Entities

- **Quiz** : quiz `USER_REGISTERED` ou `SYSTEM_GENERATED`, visibilité `GLOBAL|UNLISTED|FRIEND|PRIVATE`, auteur, espèces (≥ `MIN_SPECIES = 4`), `createdAt`/`updatedAt` (tri par défaut `createdAt DESC`).
- **QuizSpecies / QuizTaxonDtoOut** : entrée d'espèce d'un quiz ; `taxon` porte `id`, `scientificName`, `classification`, **`vernacularName`**.
- **Taxon** : taxon de référence GBIF (id = usage key), nom scientifique, lignée, référence GBIF, **`vernacularNames`**.
- **VernacularName** : value object `name`, `language` (ISO 639-3), `preferred`; au plus une entrée FR par taxon en EXP-01.
- **Enveloppe de page** : `items`, `page`, `size`, `totalElements`, `totalPages` — forme unique des réponses de liste.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: Le SDK régénéré expose `QuizSearchPageDtoOut` et `FeedPageDtoOut` : `searchQuizzes` et `getFeed` renvoient l'enveloppe, et `totalPages` y figure.
- **SC-002**: Sans en-tête d'autorisation, `GET /api/v1/quizzes/search?size=5` renvoie `items` non vide après seed, et **100 %** des quiz reçus sont `visibility=GLOBAL`.
- **SC-003**: **100 %** des quiz seedés sont lisibles (aucun filtré par `MIN_SPECIES`) et leur ordre relatif est identique sur deux environnements.
- **SC-004**: **100 %** des espèces seedées exposent un `vernacularName` FR non nul ; un taxon sans nom FR expose `null` sans erreur.
- **SC-005**: `mvn -pl taxon,quiz,feed -am test` et `mvn -pl server test` sont verts ; `mvn test` vert avant merge.
- **SC-006**: Le contrôle de dérive SDK produit **0** différence sur l'arbre généré.
- **SC-007**: `/speckit.analyze` ne relève **aucune** divergence critique ou élevée entre constitution, spec, plan et tâches.

## Clarifications

### Session 2026-11-29 — héritées de `mobile`, aucune question ouverte côté API

- **Q1 (pagination)** → défilement infini côté mobile ; l'API fournit `page`, `size`, `totalPages` (US1).
- **Q2 (vernaculaire)** → requis dès EXP-01 ; source GBIF `getNameUsageVernacularNames`, langue `fra`, `preferred` prioritaire (US2).
- **Q3 (jour 1 anonyme)** → seed de quiz `GLOBAL` éditoriaux (US3).
- **Q4/Q5 (favoris, tap)** → hors périmètre API.
- **NQ1** → repli = nom scientifique ; l'API renvoie `null` quand le FR manque.
- **NQ2** → TTL 30 j, serve stale, refresh à l'usage, purge logout : **mobile**, aucun impact API.
- **NQ3** → cache de toutes les métadonnées taxon + LRU configurable : **mobile** ; l'API expose les champs (`vernacularName`, `classification`, aperçu média).
- **Nouvelle question réglée ici** : « un ou plusieurs noms par taxon ? » → **un seul par taxon et par langue en EXP-01** (PK `(taxon_id, language)`), révision possible par une spec ultérieure.

## Assumptions

- **Clarify hérité du mobile** (aucune question ouverte côté API) : NQ1 = repli sur le nom scientifique ; NQ2 = TTL 30 jours, serve stale, rafraîchissement à l'usage, purge à la déconnexion ; NQ3 = cache de toutes les métadonnées taxon + borne LRU configurable. **NQ2 et NQ3 sont entièrement portés par `mobile`** ; l'API ne fait que fournir les champs nécessaires (`vernacularName`, `classification`, aperçu média) et ne gère aucun cache local.
- **Un seul nom vernaculaire par taxon et par langue en EXP-01** : le changeSet clé `(taxon_id, language)` matérialise cette décision ; passer à plusieurs noms par langue demandera un nouveau changeSet et une nouvelle spec.
- **Taxons de référence partagés** : `down()` du seeder supprime les quiz qu'il a créés mais laisse les taxons (données de référence sans API de suppression), comme le fait déjà `quiz:demo-quizzes`.
- **Un client GBIF par module** : `taxon` déclare son propre bean `GbifClient` (configuration `taxon.gbif`) plutôt que de réutiliser celui d'`observation`, pour ne pas créer de dépendance d'implémentation inter-contextes.
- **Auteur éditorial sans FK** : la colonne `quiz.author` n'a pas de FK ; un UUID fixe suffit, aucun utilisateur n'est créé.
- **Pas de changement de runtime de pagination** : `PagedResult` reste tel quel ; seul le contrat annoncé (annotations Springdoc) et le SDK changent.
- **Version SDK 0.2.0** : le passage d'un élément à une enveloppe est une rupture de forme de réponse ; la version est choisie explicitement, pas régénérée silencieusement.
- **Décision archivée révisée** : `docs/archive/pre-speckit/specs/2026-07-03-taxon-module-design.md` déclarait `VernacularName` hors périmètre. Ce document est **non normatif** (constitution I) ; EXP-01 le révise explicitement.
- **Environnement** : l'exécution du seeder et la génération du SDK exigent une base migrée (Postgres) et l'API démarrée ; ne peuvent pas être prouvées hors de cet environnement.

## Out of Scope

- Détail d'un quiz (EXP-04), recherche/filtres, favoris (EXP-05), jeu, mode hors ligne complet.
- Cache local, TTL, LRU, états d'écran, i18n, UI : **mobile**.
- Contrôle de visibilité sur `GET /api/v1/quizzes/{id}` (dette connue, hors EXP-01).
- Génération de quiz système, relations Amis (existantes, non modifiées), classement, FSRS, gamification.

## Traçabilité

- Spec mobile de référence : `mobile/specs/001-parcourir-quiz-disponibles/spec.md` (US1, US5, FR-003, FR-011, FR-012, NQ1–NQ3).
- Contrat de référence mobile : `mobile/specs/001-parcourir-quiz-disponibles/contracts/api-contract.md`.
- Prérequis API détaillés : `mobile/specs/001-parcourir-quiz-disponibles/plan.md` §« Prérequis API ».
- Constitution : `.specify/memory/constitution.md` (I, II, III, IV, V, VI + « Contrats OpenAPI et SDK »).


## Révision — flow-back EXP-02C (2026-12-07, PLANT-50/PLANT-52)

- Enveloppe `PagedResult`, permissions et ordre du feed **inchangés**. `GET /api/v1/feed` accepte un booléen optionnel **`includeAuthor`** (défaut `false`) ; avec `true`, les `QuizDtoOut` embarqués portent `authorName` (null pour les quiz officiels et inconnus). Le feed reste un read-through de la recherche : un seul point d'enrichissement. Le volet mobile (carte enrichie, cache v3) est porté par `mobile/specs/001-parcourir-quiz-disponibles/`.

## Révision — flow-back EXP-05 (2026-12-09, PLANT-18/PLANT-53)

- Le feed (`GET /api/v1/feed`) est **inchangé** : aucun `isLiked`, aucune action serveur nouvelle. Les favoris (EXP-05) sont servis par les endpoints like existants et par `search?liked=true` ; le cœur des cartes est porté par le mobile.
- Détail : `specs/EXP-05-quiz-favoris/`.

## Révision — flow-back REF-01 (2026-12-13, PLANT-64)

- Les ids de taxon du feed et de la recherche de quiz (`QuizSpeciesDtoOut.taxonId`, `QuizTaxonDtoOut.id`, filtre `taxonId`) sont des **ids Catalogue of Life** (`String`). SDK api **0.8.0**, non publié ; le cache mobile passe en Room v5 (`MIGRATION_4_5` vide le cache des taxons et des quiz).
- Le nom vernaculaire affiché vient du référentiel ingéré (`./ingest coldp`) ; le complément vernaculaire GBIF à la lecture est **supprimé**.
- `MediaDtoOut.title` est retiré du contrat ; le crédit reste `attributionText`.
- Détail : `specs/REF-01-referentiel-taxonomique-ingestion/`.
