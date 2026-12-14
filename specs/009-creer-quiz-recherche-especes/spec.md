# Feature Specification: 009-creer-quiz-recherche-especes — Tranche API « Recherche d'espèces : langue de l'utilisateur, plein texte + sous-chaîne, médias progressifs »

**Feature Branch**: `feat/009-creer-quiz-recherche-especes` (à créer en phase implement — **aucune branche créée**)

**Produit (ID stable)**: `009-creer-quiz-recherche-especes` (suite de l'épic « Créer un Quiz » après 007 et 008, même numéro dans les deux dépôts) — Linear **PLANT-48** « noms vernaculaires de toutes les langues », **PLANT-65** « recherche d'espèces », **PLANT-69** « UI/UX » (volet mobile seul) ; miroir `mobile/specs/009-creer-quiz-recherche-especes/spec.md`.

**Created**: 2026-12-13 | **Updated**: 2026-12-14 | **Status**: **Approved** (décisions utilisateur Q1..Q12 du 2026-12-14, intégrées ci-dessous ; amendée le 2026-12-14 par la checklist : FR-001 `feed-api`, FR-010 ordre de validation) | **Plan**: [plan.md](./plan.md)

**Input**: PLANT-48 — fournir les noms vernaculaires de n'importe quelle langue selon la langue préférée de l'utilisateur. PLANT-65 — recherche Postgres FTS sur le nom scientifique et les noms vernaculaires dans la langue de l'utilisateur (anglais si la langue n'est pas renseignée) ; médias GBIF récupérés pour les taxons sans média, envoyés après les données du taxon ; occurrences et médias persistés.

## Contexte

La recherche existe (008 : `GET /api/v1/taxons/search`) et le référentiel Catalogue of Life est ingéré (REF-01, **mergé** : `main` = `origin/main` = `b0d9182`, dictionnaire `gbif_observation_dataset` + `observation.dataset_id` compris). Trois écarts restent :

1. Les noms de **toutes les langues sont déjà stockés** ; seule l'exposition est figée sur le français.
2. La recherche est un `LIKE` substring (pg_trgm) sur le canonique et les noms `fra` : pas de recherche par mots, et aucune autre langue.
3. La recherche lit le cache média **sans jamais appeler GBIF**. Base de dev ingérée : **18 762 espèces** avec observations sur **406 467** (≈ 4,6 %) : la grande majorité des résultats n'a pas d'image.

PLANT-65 **renverse deux décisions antérieures** : 008 Q3 (« aucun GBIF in-request », conservé ici sur le chemin de requête mais complété par un remplissage en arrière-plan) et REF-01 Q10=B (read-through désactivé par défaut). Voir Q7.

## État des lieux (lecture seule, `main@b0d9182`, 2026-12-13, complété le 2026-12-14)

- **Vernaculaires** : `taxon_vernacular_name(taxon_id, language ISO 639-3, name, preferred, search_name)` ; au plus un `preferred` par (taxon, langue), choisi à l'ingestion ; `und` quand la source ne donne rien. Base de dev : 586 923 noms, 665 codes, tous à 3 lettres ; eng 121 867 noms / 60 696 taxons, zho 51 367, und 39 738, spa 29 461, rus 27 980, fra 27 930, deu 19 288. Codes divergents vérifiés : `nob` 7 862, `nno` 2 049, `nor` 248 ; `zho` 51 367, `yue` 20, **`cmn` absent** ; `msa` 739, `zsm` 6 ; `ind` 1 525.
- **Exposition** : `preferredFrench()` (`taxon/domain/Taxon.kt:81`) alimente `TaxonDtoOut` et `TaxonSearchDtoOut` ; `quiz` les relaie (feed via `QuizApi.searchQuizzes`, recherche de quiz, détail) par `TaxonApi.getTaxaWithIds`. Aucune lecture d'`Accept-Language`. La logique vernaculaire GBIF (dont la fenêtre de lookup élargie, `e3f0687`) a été **supprimée** par REF-01.
- **Recherche** : `SearchTaxaUseCase` → `TaxonPersistenceAdapter.search` (CTE `matching`, `rank = 'species'`, tri `lower(canonical), id`, `count(*) OVER ()`) ; index `taxon-7-search` : GIN trigram sur `taxon.search_name` et sur `taxon_vernacular_name.search_name WHERE language = 'fra'`. Motif écrit en littéral SQL (plan générique évité).
- **Précédent FTS** (EXP-02A) : `quiz.name_search` tsvector généré `'simple'` + `plantaludum_unaccent` + GIN ; tsquery construite en SQL (`FullTextSearch.tsQuerySql`) ; ET strict + préfixes ; pas de tolérance aux fautes.
- **Médias** : `GetCachedImagesForTaxaUseCase` (cache seul, sans port GBIF) ; `RefreshTaxonMediaUseCase` (GBIF → `observation`/`observation_media`, rattachement `species_taxon_id`, `dataset_id` par le dictionnaire, garde `taxon_media_refresh` 30 j / échec 1 h, licences réutilisables, `checklistKey` COL) ; `MediaFillScheduler` (une file, 1 remplissage à la fois, single-flight, file ≤ 50, disjoncteur ; activé par le seul réglage du détail) ; `PacedGbifOccurrenceClient` (350 ms) ; `GetObservationsForTaxaUseCase` (PLANT-46 : attente 4 s puis `PENDING`), désactivé par `observation.enrichment.detail.enabled=false`.
- **SDK GBIF** : l'API dépend de `gbif-api-kotlin-sdk-jvm` **0.3.0** (pas 0.2.0) ; `searchOccurrence(basisOfRecord: List<BasisOfRecordSearchOccurrence>?)` existe (filtre **côté GBIF**, valeur `HUMAN_OBSERVATION`) depuis la migration KMP, donc aussi en 0.2.0.
- **Ingestion** : `./ingest gbif` fait un upsert par `gbif_id` : des occurrences écrites à la demande ne créent pas de doublon.

## Verdict de contrat API

| Besoin | État actuel | Verdict |
|---|---|---|
| Langue de l'utilisateur | absente | **Ajouter** l'en-tête `Accept-Language` sur les lectures qui servent un nom vernaculaire (Q1) |
| Repli de langue | FR seul, sinon `null` | **Changer** : langue demandée → anglais → `null` (Q2) |
| Recherche dans la langue | `LIKE` sur canonique + `fra` | **Combiner** FTS natif (mots, préfixes) **et** sous-chaîne trigram (infixe), même chemin et même enveloppe (Q3, Q5) |
| Données du taxon sans attendre les médias | `previewMedia` cache seul | **Étendre** : `previewStatus` sur chaque item (Q6) |
| Médias livrés ensuite | inexistant | **Créer** une lecture groupée des previews, sans appel GBIF (Q6) |
| Persistance occurrences + médias | existe (refresh) | **Réutiliser** ; aucune table nouvelle |
| Afficher ou non les previews | inexistant | **Ajouter** un paramètre `includePreview` (défaut `true`) (Q10) |

## User Scenarios & Testing

### User Story 1 — Noms dans ma langue (P1, PLANT-48)

**Independent Test** : un taxon avec noms `fra`, `eng`, `deu` ; `Accept-Language: de-DE` → nom allemand ; sans en-tête → anglais ; `it` sans nom italien → anglais ; taxon sans nom (ou seulement `und`) → `vernacularName: null`.

1. **Given** `Accept-Language: fr-CH, fr;q=0.9, en;q=0.8`, **Then** les langues sont essayées par qualité décroissante, la région et l'écriture sont ignorées.
2. **Given** un en-tête absent, illisible, `*` ou de langue inconnue, **Then** anglais, **jamais `400`**.
3. **Given** la même langue sur le feed, la recherche de quiz, le détail de quiz, `GET /taxons/{id}` et `GET /taxons/search`, **Then** le même nom est servi partout.
4. **Given** `nb-NO` (ou `no`, `nn`), `zh-Hans-CN` (ou `cmn`), `ms-MY`, **Then** les noms `nob`/`nor`, `zho`, `msa` sont servis (table d'équivalences du plan).

### User Story 2 — Trouver une espèce par mots ou par fragment (P1, PLANT-65)

**Independent Test** : `q=quelicot` trouve « Coquelicot » (fragment au milieu d'un mot) ; `q=pres fleur` trouve « Fleur des prés » (accents, ordre des mots, préfixes) ; `q=papav rho` trouve *Papaver rhoeas* ; un nom allemand n'est trouvé qu'avec l'allemand demandé ; un taxon sans nom allemand mais avec un nom anglais est trouvé par ce nom anglais avec l'allemand demandé.

1. **Given** plusieurs mots, **Then** tous doivent correspondre (ET) dans **un même nom** : soit chacun comme début de mot (FTS), soit chacun comme fragment (sous-chaîne).
2. **Given** `q=quelicot`, **Then** « Coquelicot » est trouvé : la recherche par fragment complète la recherche par mots (Q5), dès qu'un mot du terme fait au moins 3 caractères.
3. **Given** un terme dont tous les mots font moins de 3 caractères (`co`, `pa rh`), **Then** seule la recherche par début de mot s'applique (un fragment de 2 caractères n'est pas recherché au milieu des mots).
4. **Given** un taxon sans nom dans la langue demandée mais avec un nom anglais, **Then** il est trouvable par ce nom anglais (Q3). Les noms anglais sont toujours interrogés, en plus de la langue demandée.
5. **Given** des résultats, **Then** tri : un nom égal au terme, puis un nom commençant par le terme, puis tous les mots en début de mot, puis fragment seul ; à rang égal, le nom correspondant le plus court, puis canonique et id.
6. **Given** un terme sans mot exploitable (ponctuation seule), **Then** page vide `200`.

### User Story 3 — Voir les noms tout de suite, les images ensuite (P1, PLANT-65)

**Independent Test** : avec un client GBIF factice lent (3 s), la recherche répond sans attendre, les items sans image sont `PENDING` ; la lecture groupée les rend `READY` avec média ; une seconde recherche les sert directement de la base sans appel GBIF.

1. **Given** un item sans image en cache, hors garde, **Then** `previewStatus: PENDING` et un remplissage est mis en file.
2. **Given** un item avec image, **Then** `READY` et `previewMedia`.
3. **Given** un taxon encore sous garde (tentative récente, quel qu'en soit le résultat), remplissage désactivé, disjoncteur ouvert ou mise en file refusée, **Then** `UNAVAILABLE`, aucun appel.
4. **Given** GBIF en panne, **Then** la recherche répond `200` avec ses noms ; les items finissent `UNAVAILABLE`.
5. **Given** `includePreview=false`, **Then** ni lecture média, ni mise en file ; `previewMedia: null`, `previewStatus: UNAVAILABLE`.
6. **Given** un utilisateur qui change de terme, **Then** les remplissages encore en attente de son terme précédent cèdent la place à ceux du nouveau terme (Q7, FR-011).

## Requirements fonctionnels

- **FR-001** *(langue)* : les endpoints qui servent un nom vernaculaire (`GET /taxons/search`, `GET /taxons/{id}`, feed, recherche de quiz, détail de quiz) DOIVENT lire `Accept-Language` (BCP 47, liste pondérée), le documenter dans l'OpenAPI et répondre `Vary: Accept-Language`. La préférence entre dans le domaine comme objet valeur du noyau partagé (`common`) et traverse les modules par les queries (`taxon-api`, `quiz-api`, **`feed-api`** — `GetFeedQuery`) ; le module `feed` la transmet à `quiz`, et `quiz` à `taxon`.
- **FR-002** *(correspondance des codes)* : BCP 47 → ISO 639-3 tel que stocké, **côté API seulement** ; région et écriture ignorées en v1 ; équivalences explicites `nb`/`no`/`nn` ↔ `nob`/`nor`/`nno`, `zh`/`cmn` → `zho`, `yue` → `yue` puis `zho`, `ms`/`zsm` ↔ `msa` (données vérifiées, § État des lieux).
- **FR-003** *(repli)* : première langue demandée disposant d'un nom → `eng` → `null`. Dans une langue : le nom `preferred`, sinon le premier par ordre alphabétique. `und` n'est jamais servi. `preferredFrench()` est remplacé. Le champ `vernacularName` garde son nom et sa forme. L'anglais est toujours dans la préférence : en dernier, ou au rang demandé quand l'en-tête le cite (`en, fr` sert d'abord l'anglais) (flow-back implement).
- **FR-004** *(recherche combinée, Q5)* : la recherche DOIT combiner deux correspondances sur le même périmètre de noms (FR-005) :
  - **par mots** : FTS natif Postgres (config `simple`, repli d'accents existant, `tsvector` générés + GIN), tsquery construite en SQL par `FullTextSearch` (aucune syntaxe utilisateur), ET strict, préfixes ;
  - **par fragment** : sous-chaîne trigram (`pg_trgm`, `LIKE` sur `search_name`), chaque mot du terme étant un fragment du même nom ; active dès qu'un mot a au moins 3 caractères.
  Le résultat est l'**union dédoublonnée par taxon**, triée selon US2.5. Pas de tolérance aux fautes par similarité (`%`, `word_similarity`).
- **FR-005** *(périmètre des noms)* : le nom canonique, les noms des langues demandées (au plus 3 après équivalences) et **tous les noms anglais** (Q3). `und` n'est pas interrogé.
- **FR-006** *(invariants 008)* : `q` ≥ 2, `page`/`size`, `excludeTaxonIds` ≤ 10, espèces seules, `TaxonSearchPageDtoOut`, `400`/`401` inchangés ; tri remplacé (US2.5).
- **FR-007** *(migration)* : nouveaux changesets Liquibase dans `taxon`, avec rollback ; l'index trigram partiel `fra` est remplacé par un index trigram toutes langues ; les nouveaux index restent dans le périmètre de dépose/recréation de `TaxonBulkLoader` (lus depuis `pg_indexes`).
- **FR-008** *(statut)* : `TaxonSearchDtoOut` gagne `previewStatus` (`READY` / `PENDING` / `UNAVAILABLE`, vocabulaire `ObservationsAvailability`). La requête de recherche n'appelle **jamais** GBIF et n'attend aucun remplissage.
- **FR-009** *(remplissage)* : pour les seuls taxons de la page servie sans image (Q8), la recherche demande un remplissage en arrière-plan via un port d'`observation-api` (arête `taxon → observation-api` existante). Réglage propre `observation.enrichment.search.enabled` (défaut `true`) ; le détail de quiz reste désactivé.
- **FR-010** *(lecture groupée)* : `GET /api/v1/observations/taxa/previews?taxonIds=…` (authentifié ; valeurs vides ou blanches retirées, doublons retirés, puis 1..20 ids distincts, `400` sinon) rend `{taxonId, previewStatus, previewMedia}` depuis le cache et l'état de la file. Elle ne déclenche **aucun** appel GBIF ni mise en file ; id inconnu → `UNAVAILABLE`.
- **FR-011** *(file)* : le limiteur (1 appel à la fois, 350 ms), le single-flight et le disjoncteur sont conservés. La file DOIT servir en premier la recherche la plus récente, retirer les remplissages en attente d'un terme abandonné par le même utilisateur, et ne pas affamer les autres consommateurs (détail de quiz).
- **FR-012** *(persistance)* : le remplissage DOIT passer par le refresh existant (au plus `top-up-target` = 20 observations par taxon) : `observation` (dont `dataset_id` via le dictionnaire, `species_taxon_id`), `observation_media`, garde `taxon_media_refresh`. Aucune table ni colonne nouvelle dans `observation`.
- **FR-013** *(source des images, Q9)* : les recherches GBIF d'occurrences DOIVENT ne demander que `basisOfRecord = HUMAN_OBSERVATION` (filtre serveur GBIF du SDK 0.3.0, aucun coût applicatif) ; planches d'herbier et spécimens exclus.
- **FR-014** *(contrat)* : OpenAPI et SDK API régénérés ensemble (0.9.0), consommés par le mobile via `includeBuild`.
- **FR-015** *(tests et docs)* : Testcontainers (langues et replis, mots/fragments/accents/préfixes/ET, « quelicot », rang, pagination, statuts, aucune I/O GBIF dans la requête, GBIF factice lent ou en panne, `401`, `400`, en-tête illisible jamais `400`), unitaires (préférence de langue, choix du nom, file), ArchUnit conservés et renforcés ; `docs/roles-and-permissions.md`, `docs/enrichment.md`, `docs/modulith.md`.

## Success Criteria

- **SC-001** : recherche p95 ≤ 300 ms sur la base ingérée (~494 k taxons, ~587 k noms), termes de 2 caractères inclus, `includePreview` actif ou non, en `fra`, `deu`, `eng` et `zho`.
- **SC-002** : page de 5 taxons sans image, GBIF nominal : tous en état final en ≤ 6 s après la réponse de recherche.
- **SC-003** : une seconde recherche identique n'émet aucun appel GBIF.
- **SC-004** : `q=quelicot` trouve « Coquelicot » avec `Accept-Language: fr`.

## Hors périmètre

Ingestion ou traduction de nouveaux noms vernaculaires ; segmentation des langues sans espaces (chinois, japonais, thaï : début du nom ou fragment de 3 caractères ou plus seulement) ; tolérance aux fautes par similarité (fautes de frappe : « coquelicoq ») ; recherche par synonymes ou par famille ; SSE/WebSocket ; réactivation du read-through du détail de quiz ; purge ou plafond global du cache média ; purge des images de spécimens déjà en cache ; stockage serveur d'une préférence de langue dans le profil ; publication d'une release du SDK API.

## Risques et dépendances

- **Performance** : préfixes de 2 caractères + fragment + `count(*)` sur ~494 k taxons et ~587 k noms, plusieurs langues ; mesure p95 en implement, repli prévu au plan.
- **CJK** : un fragment de moins de 3 caractères n'est cherché qu'en début de nom.
- **GBIF** : débit global partagé ; une rafale de recherches allonge les `PENDING`.
- **File en mémoire** : perdue au redémarrage, les statuts retombent à `UNAVAILABLE` jusqu'à la recherche suivante.
- **Dépendances** : REF-01/PLANT-64 déjà mergé ; le mobile dépend de ce contrat.

## Questions clarify (communes aux deux dépôts) — **tranchées le 2026-12-14**

| Q | Question | Décision retenue | Écartée(s) |
|---|---|---|---|
| Q1 | Transport de la langue | **Tranché A** — `Accept-Language` ; repli langue demandée → anglais → `null` ; jamais de `400` sur l'en-tête | B — query param `lang` |
| Q2 | Repli anglais : quand ? | **Tranché A** — langue absente **ou** nom manquant dans la langue | B — seulement langue absente |
| Q3 | Noms interrogés | **Tranché** — scientifique + langue demandée + **noms anglais** (un taxon sans nom dans la langue reste trouvable par son nom anglais) | langue seule ; toutes les langues |
| Q4 | Portée de PLANT-48 | **Tranché A** — feed, recherche de quiz, détail de quiz, `GET /taxons/{id}`, recherche d'espèces ; mobile : invalidation des noms en cache (Room 30 j + snapshot favoris) | B — recherche d'espèces seule |
| Q5 | Le FTS remplace-t-il le `LIKE` ? | **Tranché : non, combinaison** — FTS (mots, préfixes) **+** sous-chaîne trigram, union dédoublonnée ; « quelicot » DOIT trouver « coquelicot » (FR-004) | FTS seul (perte de l'infixe) |
| Q6 | Livraison des images | **Tranché A** — `previewStatus` + lecture groupée relancée par le mobile ; pas de SSE ni de rejeu de la recherche | B — rejeu ; C — SSE |
| Q7 | GBIF à la demande | **Tranché A** — pendant la recherche, mise en file pour chaque taxon de la page servie sans média ; occurrences et médias persistés ; réglage dédié actif par défaut | B — recherche et détail |
| Q8 | « Taxon sans média » : lesquels ? | **Tranché A** — ceux de la page servie | B — précharger la page suivante |
| Q9 | Quelles images GBIF accepter ? | **Tranché A** — observations humaines seules (`basisOfRecord = HUMAN_OBSERVATION`, filtre serveur GBIF) | B — planches d'herbier comprises |
| Q10 | Toggle preview coupé | **Tranché A** — `includePreview=false` : ni lecture média ni appel GBIF ; toggle mémorisé (DataStore mobile) | B — préremplir quand même |
| Q11 | Photos par carte | **Tranché A** — 1 photo (décision 008 gardée) | B — galerie de 3 |
| Q12 | En-tête | **Tranché A** — voir miroir mobile (search bar seule, indicateur fin, « quiz complet » près de la barre d'action) | — |

## Flow-back prévu

`specs/008-creer-quiz-selection-especes/` (préview cache seul, FR-002 `ILIKE`, tri canonique), `specs/REF-01-…/` (FR-007 recherche, Q6 « exposition FR seule », Q10), `specs/EXP-04-detail-quiz/` (noms dans la langue demandée).

## Améliorations proposées aux descriptions Linear (signalées, non appliquées)

- **PLANT-48** : préciser le repli, les écrans concernés, et que les données multilingues sont déjà en base ; l'`expect/actual` seul ne suffit pas, l'API doit changer.
- **PLANT-65** : « si la langue n'est pas renseignée » → couvrir aussi le nom manquant ; dire que seules les images de la page affichée sont demandées à GBIF ; « FTS » → « FTS + fragment » (Q5).
- **PLANT-69** : ses deux premiers points doublent PLANT-65 ; les garder dans un seul ticket.
