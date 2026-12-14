# Feature Specification: REF-01-referentiel-taxonomique-ingestion — Nouveau référentiel taxonomique (Catalogue of Life) et système d'ingestion de données

**Feature Branch**: `feat/REF-01-referentiel-taxonomique-ingestion` (à créer en phase implement — **aucune branche créée** à ce stade)

**Produit (ID stable)**: `REF-01-referentiel-taxonomique-ingestion` (Q1=A — famille `REF-`, chantiers « référentiel & données ») — Linear **PLANT-64** « Nouveau référentiel taxonomique et système d'ingestion de données » (équipe PLANT, labels `API`, `XL`, jalon v1). Tâche **API** ; le mobile n'est concerné que par l'**adaptation mécanique** du contrat (Q4=A).

**Created**: 2026-12-12 | **Status**: **Approved** (review utilisateur 2026-12-12 ; Q1..Q10 puis arbitrages de plan A-1..A-4 tranchés le 2026-12-13, § Décisions clarify) | **Plan**: [plan.md](./plan.md)

**Input**: description Linear PLANT-64 (2026-12-12) : ingérer la taxonomie du *Catalogue of Life* (format ColDP, déjà récupérée sur Checklist Bank dataset 317037 filtré `taxonID=P`), changer de référentiel (supprimer `vernacular_lookup_at`, `gbif_nub_key`, `gbif_parent_key`, `gbif_accepted_key` ; utiliser les IDs de taxon COL ; supprimer la logique vernaculaire GBIF ; optimiser la classification), puis ingérer des occurrences **GBIF** (dataset Pl@ntNet, ~2,5 M occurrences) via des downloads filtrés `kingdom=Plantae` + `mediaType=StillImage` obligatoire, avec vérification de taille avant demande, ingestion partielle pour les tests, ingestion complète lancée par l'utilisateur lui-même. **Ne jamais lire les fichiers en entier**.

---

## Découpage (tranche unique, XL)

1. **Référentiel taxon** : migration du schéma `taxon` vers les IDs COL (types, colonnes supprimées/ajoutées, classification) + ingestion **ColDP en streaming** depuis l'archive locale `inputs/2026-11-20-catalogue-of-life-xr-plantae`.
2. **Occurrences** : tables `observation`/`observation_media` optimisées (dont suppression de `license_source_url`) + pipeline de **download GBIF filtré** (Pl@ntNet) et ingestion **DWCA en streaming**.
3. **Suppression de la logique vernaculaire GBIF** (`./enrich vernacular`, top-up read-path, ACL GBIF du module `taxon`) : les noms vernaculaires viennent désormais des jeux de données ingérés.
4. **Contrat API + SDK** : passage des `taxonId` de `Long` à `String` (IDs COL) sur les endpoints existants, retrait de `gbifReference` des DTO taxon, régénération OpenAPI + SDK (0.8.0, Q4=A).
5. **Transition des données de dev** : purge + reseed des taxons/quiz de démonstration sur le nouveau référentiel (Q4).
6. **Outil** : nouveau CLI `./ingest` (Q5=A), avec garde-fous volumétrie et ingestion partielle pour les tests.

Aucun de ces points n'est implémenté ici : la spec a été établie en lecture seule du code (`main@2023d3e` == origin).

## Contexte

Le lot 008 (`GET /api/v1/taxons/search`) a créé la recherche d'espèces **sur la base Plantaludum** — mais la base ne contient que les 32 taxons du seeder de dev : le référentiel est vide. PLANT-64 est le chantier data qui rend ce référentiel **réel** : ~406 000 espèces acceptées du Catalogue of Life (archive XR déjà téléchargée en local), et ~2,5 M occurrences Pl@ntNet avec images. C'est aussi une **correction d'urgence déguisée** : l'état des lieux (§ C) montre que la backbone GBIF a été **renumérotée** depuis l'alignement COL — les clés GBIF historiques du code et des seeders (ex. `5386231` = *Bellis perennis*) pointent désormais sur de **mauvais taxons** (vérifié : `5386231` = *Cacalia pilgeriana* aujourd'hui). Passer aux IDs COL n'est donc pas qu'un choix d'échelle, c'est le seul référentiel **stable**.

## État des lieux (lecture seule, `api` `main@2023d3e` == origin, 2026-12-12)

Arbre Git propre côté code : non trackés seulement `.specify/presets/`, `.specify/workflows/.cache/` (outillage préexistant, **préservés**) et `inputs/` (archive ColDP de l'utilisateur, **préservée** ; le dossier a été renommé en cours de session par l'utilisateur en `inputs/2026-11-20-catalogue-of-life-xr-plantae`).

### A. Schéma actuel (Liquibase + entités Spring Data JDBC — pas de JPA)

Persistance = **Spring Data JDBC** (agrégats `@Table`/`@MappedCollection`), migrations Liquibase par module, appliquées par `mvn -N liquibase:update` ou par les tests Testcontainers (`db.changelog-master.yaml`).

| Table | Colonnes clés | Remarques |
|---|---|---|
| `taxon` | `id` BIGINT **PK = GBIF usage key** (clé naturelle, jamais auto-générée), `scientific_name_full/canonical/authorship`, `gbif_nub_key`, `gbif_parent_key`, `gbif_accepted_key`, `vernacular_lookup_at` + `vernacular_lookup_outcome` (taxon-3, anti-retry vernaculaire) | **Toutes les colonnes GBIF + les 2 colonnes de lookup sont visées par PLANT-64.** NB : la description Linear cite `vernacular_lookup_at` deux fois ; la vraie seconde colonne est `vernacular_lookup_outcome`. |
| `taxon_ancestor` | `taxon_id` (FK CASCADE), `key` BIGINT, `name`, `rank` VARCHAR(20) ; **PK (taxon_id, rank)** | Classification aplatie : **un ancêtre par rang**, le taxon lui-même inclus (le seeder range l'espèce dans son propre lineage). Pas de FK sur `key`. |
| `taxon_vernacular_name` | `taxon_id`, `language` VARCHAR(10), `name`, `preferred` ; **PK (taxon_id, language)** | **Une seule ligne par (taxon, langue)** — règle EXP-01 ; l'API n'expose que le français (`preferredFrench()` : préféré sinon premier). |
| `observation` | `id` BIGSERVAL, `taxon_id` BIGINT (**aucune FK vers `taxon`, voulu** : observation ne couple pas au schéma du contexte taxon), `gbif_id` BIGINT **UNIQUE**, `dataset_key`, `event_date` NOT NULL, `event_time` (observation-3), `recorded_by`, `decimal_latitude/longitude`, `geodetic_datum`, `coordinate_uncertainty_in_meters`, `country_code`, `locality`, `identified_by`, `date_identified`, `verification_status` NOT NULL, `remarks`, `institution_code`, `source_url` (stocké, jamais exposé) ; `country` **supprimée** (observation-4) ; index `idx_observation_taxon_id` | Aucune de ces colonnes n'est exposée en dehors de : date/heure/pays/localité/institution (panneau détail EXP-04) et médias. |
| `observation_media` | `id`, `observation_id` FK CASCADE, `type` NOT NULL, `url` NOT NULL, `format`, `title`, `creator`, `source`, `license_type` NOT NULL, `license_rights_holder`, `license_attribution_required` NOT NULL, `license_source_url`, `created_date` ; index `idx_observation_media_observation_id` | **`license_source_url` visée par PLANT-64.** |
| `taxon_media_refresh` | `taxon_id` PK, `last_attempt_at/outcome`, compteurs | État opérationnel du cache média (garde anti-retry) — hors périmètre de suppression. |
| `quiz_species` | `id`, `quiz_id` FK, `taxon_id` BIGINT ; index `idx_quiz_species_taxon_id` | **Aucune FK vers `taxon`** : ids factices tolérés (invariant 007). Le type change avec le référentiel (Q4). |

Domaines : `taxon` = `Taxon`/`ScientificName`/`Lineage` (rangs uniques triés, un `TaxonRef` par rang)/`TaxonRank` (enum 10 valeurs : KINGDOM..FORM)/`GbifReference` (usageKey, nubKey, parentKey, acceptedKey)/`VernacularName`. `observation` = `Observation`/`CachedObservation`/`MediaItem`/`License` (`LicenseType` + `allowsReuse` : CC0, CC_BY, CC_BY_NC, CC_BY_SA, CC_BY_NC_SA réutilisables)/`VerificationStatus`.

### B. Ce que `./enrich` fait exactement (docs/enrichment.md + code)

CLI picocli (`server/src/main/kotlin/org/plantaludum/base/server/enrich/`), wrapper `./enrich` → `java -jar server-*.jar enrich …`, mêmes prérequis que `./seed` (schéma déjà migré). Trois sous-commandes :

- `status` : compteurs SQL read-only (`EnrichmentTargets`) — taxons sans observation, médias à licence inconnue, taxons sans nom FR, observations sans détail ;
- `media` (chantiers A + C + D) : par taxon, **une passe GBIF** (`PacedGbifOccurrenceClient`, 350 ms, concurrence 1 ; filtres `mediaType=StillImage`, `license` CC0/CC_BY/CC_BY_NC, `occurrenceStatus=PRESENT`, `taxonKey = <id du taxon>`) ajoute ≤ 10 observations manquantes, répare les licences, remplit event_time/locality/institution_code/source_url ; garde anti-retry (30 j / 1 h) ; **cible A restreinte aux taxons enregistrés** (les ids 1..4 = clés de règnes GBIF des seeders ne sont pas des taxons) ;
- `vernacular` (chantier B) : lookup du nom FR sur GBIF (`fra`, préféré d'abord), **jamais d'écrasement** d'un nom existant, persisté par `TaxonVernacularNameEnrichedEvent`, état dans `vernacular_lookup_at/outcome`.

Enfin, le **read-path top-up** (`GetTaxonUseCase.executeBatch` → `VernacularNameTopUpAdapter`) relance best-effort le lookup vernaculaire pour ≤ 3 taxons sans nom FR par batch de lecture (feed/search quiz). **Toute cette logique vernaculaire GBIF est visée par PLANT-64** (les noms viendront de l'ingestion) : use case, port, adapter, client GBIF du module `taxon`, colonnes d'état, top-up.

### C. Consommateurs du référentiel (qui casse si l'ID change)

| Consommateur | Usage des IDs taxon | Impact du passage COL |
|---|---|---|
| `CreateQuizUseCase` (POST `/quizzes`) | `QuizSpeciesDtoIn.taxonId` **Long, aucune validation d'existence** (invariant 007 : ids factices tolérés) | type → String (contrat + persistance) |
| `SearchQuizzesUseCase` + `GetQuizDetailUseCase` (search/feed/détail) | `taxonApi.getTaxaWithIds` best-effort ; **`fetchableTaxonIds` = taxons réellement enregistrés** (aucun appel GBIF pour un taxon non enregistré) ; `QuizTaxonDtoOut`/`QuizDetailSpeciesDtoOut.taxonId` | type → String ; la règle « enregistrés seuls remplissables » reste |
| `RecordUserQuizGameUseCase` | `speciesTaxonIds` du quiz joué | type → String |
| `SearchTaxaUseCase` (008, `GET /taxons/search`) | ILIKE unaccent (`plantaludum_unaccent`) sur `scientific_name_canonical` + noms FR, tri `lower(canonical), id`, exclusion `NOT IN`, `PagedResult` ; previews cache-seul | type → String (`excludeTaxonIds`), SQL inchangé sinon |
| `RegisterTaxonUseCase` (POST `/taxons`, admin) | id = `usageKey` fourni ; **enrichissement vernaculaire GBIF à l'enregistrement** ; préchauffage observations best-effort | enrichissement vernaculaire **supprimé** (FR-004) ; préchauffage conservé adapté checklistKey ; `GbifReferenceDtoIn/Out` à retirer (Q4) |
| Seeders `DemoQuizzesSeeder` (32 taxons GBIF réels, ids 1..4 factices ailleurs) + `EditorialQuizzesSeeder` | `TaxonApi.registerTaxon` avec lineage GBIF | **à reconstruire sur le référentiel COL** (Q4 : purge + reseed) |
| `ObservationApi` (ingest admin, read-through détail, preview/cached images) | `taxonId` = clé GBIF passée à `taxonKey` | `taxonKey` = ID COL **+ `checklistKey` COL** (§ E, découverte clé) |

### D. Contrat publié (OpenAPI `sdk/specs/api-docs.json`, SDK 0.7.0)

Paths : `/api/v1/taxons` (POST), `/taxons/{id}` (GET), `/taxons/search` (GET, `excludeTaxonIds: List<Long>`), `/observations/taxa/{taxonId}/images`, `/observations/taxa/{taxonId}/ingest`, `/quizzes`, `/quizzes/search`, `/quizzes/{id}`, `/quizzes/{id}/detail`, `/feed`, + user/friends/games/likes/progression. Les **ids de taxon apparaissent comme `Long`** dans : `TaxonDtoOut.id`, `QuizSpeciesDtoIn/Out.taxonId`, `QuizDetailSpeciesDtoOut.taxonId`, `QuizTaxonDtoOut.id`, `RegisterTaxonResponse.id`. `TaxonDtoOut` expose en plus `gbifReference` (usageKey/nubKey/parentKey/acceptedKey) — surface admin seulement, **jamais consommée par le mobile** (le mobile reçoit les taxons via les DTO quiz). `ClassificationDtoOut` (6 noms kingdom..genus nullables) est identique au mobile et **peut rester inchangée**.

### E. Sources externes — étude (fetch de documentation et API uniquement, **aucun gros téléchargement**)

#### E.1 L'archive ColDP est déjà en local (mesuré, jamais chargée en mémoire)

`inputs/2026-11-20-catalogue-of-life-xr-plantae/` = téléchargement Checklist Bank **dataset 317037** filtré `taxonID=P` (vérifié via l'API ChecklistBank : « Catalogue of Life », alias **COL26.11 XR**, Extended Release du 2026-11-20 construite sur la Base Release 2026-11-11, origin `xrelease`, DOI 10.48580/dgzzc, **licence « cc by »** ; « The Extended Release is the current taxonomic framework used by GBIF »). L'archive est **pré-filtrée Plantae** (le kingdom Plantae y a l'usage ID **`P`**, parent `CS5HF` = Eukaryota) — mais le filtrage Plantae **paramétrable reste requis** pour d'autres règnes/datasets futurs.

| Fichier | Taille | Lignes | Contenu |
|---|---|---|---|
| `NameUsage.tsv` | 769 Mo | **1 928 516** lignes de données (+ en-tête) | Entité fusionnée ColDP 1.2 (Taxon+Synonym+Name). Colonnes clés : `col:ID` (ID COL alphanumérique, ex. `3W7ZK` = *Bellis perennis*), `col:parentID`, `col:status` (accepted 709 792 ; synonym 1 139 320 ; ambiguous synonym 75 326 ; provisionally accepted 3 369 ; misapplied 709), `col:scientificName`, `col:authorship`, `col:rank` (verbatim : species 1 177 838, variety 307 061, subspecies 99 530, form 59 886, genus 48 893, **unranked 216 367**, « section botany », « species aggregate », « lusus », « proles »…), **classification dénormalisée par ligne** (`col:kingdom/phylum/class/order/family/genus/…` = noms), `col:extinct`, `clb:merged`. **406 467 espèces acceptées.** |
| `VernacularName.tsv` | 44 Mo | **587 601** | `col:taxonID`, `col:sourceID`, `col:name`, `col:transliteration`, `col:language` (ISO 639-3), `col:preferred` (**vide sur 100 % des lignes de cette archive** — mesuré), `col:country`, `col:area`. **français (`fra`) : 27 969 lignes / 17 733 taxons distincts.** |
| `Media.tsv` | **148 o (vide)** | 0 (en-tête seul) | **COL n'apporte aucune image** : les médias viendront exclusivement des occurrences GBIF. |
| `Distribution.tsv` | 93 Mo | 1 419 852 | Non requis par l'API (hors périmètre). |
| `NameRelation.tsv` | 22 Mo | 614 457 | Relations nomenclaturales (basionymes, synonymes) — non requis v1. |
| `Reference.tsv`/`reference.bib`/`reference.jsonl` | 188 + 126 + 145 Mo | ~1,1 M | Références bibliographiques — **non requis** (l'API n'expose aucune citation de source). |
| `TypeMaterial.tsv`, `TaxonProperty.tsv`, `SpeciesEstimate.tsv`, `SpeciesInteraction.tsv`, `TaxonConceptRelation.tsv` | 6,5 Mo / 1,2 Mo / ~0 / ~0 / ~0 | — | Non requis. |
| `source/` | 1 052 petits YAML | — | Provenance des sources intégrées par le XR (ex. `1140.yaml` = « Checklist of Ferns and Lycophytes of the World »). Inutile à l'ingestion. |

Format (github.com/CatalogueOfLife/coldp) : TSV UTF-8 **sans quoting**, échappement `\t`/`\n`/`\r`/`\` par backslash ; en-tête `col:…` ; **« parentID is the preferred way of exchanging a hierarchy and takes precedence over any classification given in the denormalized fields »** ; `NameUsage.ID` vaut à la fois taxonID et nameID ; pour un synonyme, `parentID` pointe le taxon accepté.

#### E.2 GBIF × Catalogue of Life — vérifié en live le 2026-12-12

1. **La backbone GBIF a été renumérotée** lors de l'alignement COL. `GET /v1/species/5386231` renvoie désormais *Cacalia pilgeriana* (synonyme de *Parasenecio pilgerianus*) ; ***Bellis perennis* = backbone key 3117424** (`/v1/species/match?name=Bellis perennis`). Les 32 clés GBIF des seeders actuels pointent donc sur des taxons qui ne sont plus les bons — les données existantes ne sont pas « migrables » par simple renommage.
2. **Les IDs COL s'interrogent côté GBIF avec le paramètre `checklistKey`** : `GET /v1/occurrence/search?taxonKey=3W7ZK&checklistKey=7ddf754f-d193-4cc9-b351-99906754a03b` → **1 362 857 occurrences** ; sans `checklistKey` → **0**. Le dataset `7ddf754f-d193-4cc9-b351-99906754a03b` est le **Catalogue of Life** dans le registre GBIF. La doc des downloads est explicite : « **If no `checklistKey` is supplied the obsolete GBIF Backbone Taxonomy will be used** ». La formulation de l'issue (« on peut toujours interroger l'API du GBIF avec les ID du Catalogue of Life, ex. `/occurrence/search?taxonKey=97H4` ») est donc **vraie en substance mais incomplète littéralement** : l'ID COL seul renvoie 0 ; il faut `&checklistKey=<COL>`. Chaque enregistrement d'occurrence porte d'ailleurs désormais **deux classifications** (bloc `classifications[<datasetKey>]` : COL avec IDs string `P`, `3W7ZK`…, et backbone avec entiers).
3. **Downloads GBIF** (auth : compte GBIF, username/mot de passe) :
   - **Predicate download API** (`POST /v1/occurrence/download/request`, formats `SIMPLE_CSV`, `DWCA`, `SPECIES_LIST`, `FASTA_ARCHIVE`) : prédicats `and`/`equals`/`in` avec **`TAXON_KEY` + `checklistKey` COL** pour filtrer par IDs COL ; le `checklistKey` de la requête choisit aussi la taxonomie **de sortie** (`taxonKey`/`scientificName`… du fichier = IDs COL). Format **DWCA** = zip contenant `occurrence.txt` (interprété), **`multimedia.txt`** (images : URL, licence, créateur…), `verbatim.txt`, `meta.xml`, `rights.txt`, `citations.txt`. Statut via `GET /v1/occurrence/download/{key}` jusqu'à `SUCCEEDED`, puis téléchargement du zip.
   - **SQL download API** (`SQL_TSV_ZIP`, doc liée par l'issue) : `SELECT … FROM occurrence WHERE …`, filtres et sortie alignés COL — **mais vérifié sur le schéma live (`/v1/occurrence/download/describe/sql`) : aucune colonne média** (seulement `mediatype` ; pas d'URL d'image). **Un download SQL ne peut pas transporter les images** → il ne peut pas servir l'ingestion Pl@ntNet (média obligatoire). Le SQL download reste pertinent pour des agrégats/comptages sans médias.
4. **Dataset Pl@ntNet** (`7a3679ef-5582-4aaa-81f0-8c2545cafc81`, version 1.9, licence dataset CC-BY 4.0,observations citoyennes déjà filtrées à la source : images sous licence CC, géolocalisées, score d'identification au-dessus d'un seuil) : **2 592 699 occurrences** (vérifié via `/v1/dataset/…` et `/v1/occurrence/count?datasetKey=…`). **Les filtres exigés (`kingdom=Plantae` + `mediaType=StillImage`) sont vérifiés en live comme des no-op sur ce dataset** : `search?datasetKey=…&kingdom=Plantae&mediaType=StillImage&limit=0` → 2 592 699 = total. La taille annoncée (899,7 Mo compressé / 4 Go décompressé) est cohérente avec un DWCA incluant `multimedia.txt` ; le **check de taille avant demande** reste la règle pour se protéger des autres datasets futurs.
5. **Comptage préalable (check de taille)** : `GET /v1/occurrence/count` **refuse `mediaType`** (400, vérifié) ; le compteur fiable est `GET /v1/occurrence/search?…&limit=0` (champ `count`). Le statut du download expose ensuite la taille réelle (`size`) et le nombre de records (`totalRecords`).
6. **SDK GBIF externe** (`org.plantaludum.gbif.sdk` 0.2.0, `gbif-api-kotlin-sdk`) : `searchOccurrence(taxonKey: List<Int>…)` — **typé Int et sans `checklistKey` visible côté appelant** ; il faudra vérifier/regénérer le SDK (les downloads predicate ne sont pas couverts non plus). La note « Occurrence v1 » du mémoire reste vraie ; l'ajout `checklistKey` est un paramètre de query, à confirmer à l'implement.

### F. Incohérences relevées dans la description Linear PLANT-64 (à corriger au flow-back)

1. `vernacular_lookup_at` citée **deux fois** ; les colonnes réelles à supprimer sont `vernacular_lookup_at` **et** `vernacular_lookup_outcome` (changelog `taxon-3`).
2. « familly » (typo) pour family.
3. L'exemple `/occurrence/search?taxonKey=97H4` ne fonctionne **qu'avec** `&checklistKey=7ddf754f-d193-4cc9-b351-99906754a03b` (cf. E.2.2) — sinon 0 résultat.
4. La doc « API SQL Downloads » liée ne peut **pas** livrer les médias (E.2.3) : le pipeline occurrences doit passer par le **predicate download format DWCA** ; le SQL download reste utile pour des contrôles/comptages.
5. Les clés GBIF actuelles de la base (et des seeders) sont **périmées** de toute façon (backbone renumérotée, E.2.1) — la « transition » n'est donc pas une conversion d'IDs mais une **reconstruction** (Q4).
6. `country` (colonne) n'existe plus depuis `observation-4` ; la liste des colonnes à supprimer côté observation doit partir du schéma réel (§ A).

## Verdict de contrat API

| Élément | État actuel (vérifié) | Verdict |
|---|---|---|
| Endpoints taxons (`POST /taxons`, `GET /taxons/{id}`, `GET /taxons/search`) | présents, ids `Long` | **Conservés, ids → `String`** (IDs COL, alphanumériques URL-safe) ; `excludeTaxonIds` → `List<String>` ; contrat de pagination/erreurs inchangé |
| `TaxonDtoOut.gbifReference` (+ `GbifReferenceDtoIn/Out`) | exposé (surface admin ; jamais consommé par le mobile) | **Retiré** (clés backbone périmées ; Q4=A) |
| `MediaDtoOut.title`, `SpeciesImageDtoOut.creator` | exposés ; `title` jamais lu par l'UI mobile, `creator` recopié mais jamais affiché | **Retirés** (conséquence de Q7 : colonnes supprimées) ; le crédit reste `attributionText` + `rightsHolder`, alimenté à l'écriture par `rightsHolder ?: creator` |
| `ClassificationDtoOut` (kingdom..genus) | consommé par le mobile | **Inchangé** (6 noms nullables) |
| `QuizSpeciesDtoIn/Out.taxonId`, `QuizDetailSpeciesDtoOut.taxonId`, `QuizTaxonDtoOut.id` | `Long` partout | **type → `String`** ; aucune sémantique nouvelle (pas de validation d'existence ajoutée, invariant 007 conservé) |
| `GET /observations/taxa/{taxonId}/images`, `POST …/ingest` | présents | **Conservés**, id → `String`, GBIF appelé avec `taxonKey=<COL>` + `checklistKey` COL |
| `TaxonApi.refreshTaxonVernacularName` (port in `taxon-api`) + top-up read-path | logique vernaculaire GBIF | **Supprimés** (FR-004) — `taxon-api` perd un port ; `taxon` perd sa dépendance GBIF entière |
| `POST /taxons` (admin `registerTaxon`) | enrichit le vernaculaire via GBIF à l'enregistrement | Conservé adapté : **aucun appel GBIF vernaculaire** ; lineage COL ; préchauffage observations conservé (checklistKey) |
| OpenAPI + SDK générés | 0.7.0 | Régénérés **ensemble** ; **0.8.0** (Q4=A, rupture mineure en 0.x), consommé par `includeBuild` ; **aucune release publiée** (application non déployée) |
| Seeders dev (quiz démo + taxons) | taxons GBIF réels, ids 1..4 factices | **Purge + reseed sur COL** (Q4) |

## User Scenarios & Testing

### User Story 1 — Chercher une vraie espèce (Priority: P1)

En tant qu'utilisateur connecté qui crée un quiz, je cherche « coquelicot » (ou « papaver ») dans la sélection d'espèces et j'obtiens de vraies espèces du Catalogue of Life — des centaines de milliers, pas 32 taxons de dev — avec leur nom scientifique, leur nom vernaculaire FR quand il existe, leur classification (family « Papaveraceae »…) et une photo de carte.

**Why this priority** : c'est la raison d'être du chantier — le référentiel réel rend 008 utilisable ; sans lui, la sélection d'espèces reste un catalogue vide.

**Independent Test** : base ingérée (ColDP + occurrences), `GET /api/v1/taxons/search?q=coquelicot` renvoie *Papaver rhoeas* avec vernaculaire et preview ; `q=pres` (partiel, unaccent) renvoie des résultats.

**Acceptance Scenarios** :

1. **Given** le référentiel COL ingéré (Plantae), **When** `q=coquelicot`, **Then** 200, `PagedResult` non vide, chaque item a `id` string COL, `scientificName`, `vernacularName` FR (nullable), `classification`, `previewMedia` quand le cache a une image.
2. **Given** un taxon sans nom FR (la majorité : 17 733 taxons avec nom FR sur 406 467 espèces), **When** recherche par nom scientifique, **Then** l'item est trouvé et `vernacularName = null` (repli client sur le nom scientifique — règle EXP-01 inchangée).
3. **Given** la recherche taxons existante (008), **When** ingestion faite, **Then** latence p95 ≤ 300 ms (index adapté à ~710 k lignes, FR-007).

### User Story 2 — Voir des photos réelles partout (Priority: P1)

En tant que joueur, chaque espèce d'un quiz affiche des photos d'observations réelles (Pl@ntNet) dans les cartes (feed, search, sélection) et dans le panneau de détail (date, heure, pays, localité, institution) — servies depuis la base, sans dépendre d'un appel GBIF en requête.

**Why this priority** : les médias obligatoires (`mediaType=StillImage`) sont la matière première du jeu ; le read-through EXP-04 ne doit plus être le seul fournisseur.

**Independent Test** : après ingestion Pl@ntNet (partielle pour les tests), `GET /quizzes/{id}/detail` sur un quiz dont les espèces ont des occurrences servies → status `READY` et ≤ 3 observations par espèce avec image, date, pays.

**Acceptance Scenarios** :

1. **Given** des occurrences Pl@ntNet ingérées pour le taxon, **When** lecture du détail, **Then** ≤ 3 observations par espèce (pinned d'abord, puis cache par id croissant — règle EXP-04 inchangée), chacune avec 1 image réutilisable et ses crédits.
2. **Given** une espèce sans occurrence locale et la configuration par défaut (read-through **désactivé**, Q10=B), **When** lecture du détail, **Then** l'espèce est `UNAVAILABLE` sans appel GBIF ; avec `observation.enrichment.detail.enabled=true`, le remplissage en arrière-plan reprend (adapté `checklistKey`, garde/budget/breaker inchangés).
3. **Given** le quiz démo reseedé, **When** affichage du feed, **Then** previews servies du cache uniquement.

### User Story 3 — Ingestion opérationnelle (Priority: P1, opérateur = l'utilisateur)

En tant qu'opérateur, je peuple la base en lançant moi-même des CLI : ingestion ColDP depuis le dossier local, demande (ou reprise) du download GBIF filtré, ingestion DWCA — en streaming ligne à ligne, avec compteurs, `--dry-run`, `--limit`, et ré-exécution idempotente. **Aucun fichier n'est jamais chargé en mémoire entière.**

**Why this priority** : c'est le « système d'ingestion » demandé, pensé pour de gros volumes et rejouable.

**Independent Test** : `./ingest coldp --limit 5000` puis `--limit 5000` à nouveau → compteurs, 0 doublon ; `./ingest gbif status` affiche le count live (2 592 699) et l'estimation ; `./ingest gbif from-zip <zip> --limit 1000` ingère 1000 occurrences.

**Acceptance Scenarios** :

1. **Given** l'archive ColDP locale, **When** `./ingest coldp --path inputs/2026-11-20-catalogue-of-life-xr-plantae --dry-run`, **Then** compteurs attendus (1 928 516 lignes de données lues, en-tête exclu, 709 792 usages retenus, 27 969 noms FR) sans aucune écriture.
2. **Given** `--limit N`, **Then** seules N lignes valides sont traitées (test à petit volume).
3. **Given** une exécution complète puis une relance, **Then** idempotence (upserts par clé naturelle / troncature-regonisation), 0 conflit.
4. **Given** une demande de download, **When** le compteur préalable dépasse le seuil configuré, **Then** refus explicite sauf `--force` (check de taille **avant** la demande).
5. **Given** l'ingestion complète lancée par l'opérateur, **Then** mémoire résidente constante (streaming + batches), exécution traçable (compteurs par étape).

### Edge Cases

- Ligne TSV malformée / rang inconnu / ID dupliqué → ligne **sauté et comptée**, jamais un échec global (même philosophie que l'ACL GBIF actuelle).
- Occurrence dont l'ID COL (`taxonkey` du DWCA, sortie alignée COL) n'existe pas dans le référentiel ingéré → **sautée et comptée** (le référentiel reste la référence).
- Médias à l'ingestion massive : le download filtre la licence de l'**enregistrement** (CC0/CC_BY/CC_BY_NC, Q9=A) ; chaque **média** est ensuite écrit seulement si sa licence est CC0, CC_BY, CC_BY_NC, CC_BY_SA ou CC_BY_NC_SA (A-1 ; `ALL_RIGHTS_RESERVED` et licence inconnue écartés). La règle de non-dégradation du refresh reste inchangée.
- Rangs verbatim exotiques (« unranked », « lusus », « section botany ») → stockés tels quels (`rank` string), la classification exposée reste les 6 rangs linnéens.
- L'archive est déjà filtrée Plantae : le paramètre `kingdom`/`taxonID` racine reste appliqué (défaut `Plantae`/`P`) pour les futurs règnes.
- Vernaculaire : plusieurs noms par (taxon, langue) → tous conservés (Q6=C), un seul `preferred` choisi par règle déterministe à l'ingestion ; doublons exacts dédoublonnés ; langue vide (38 689 lignes) stockée `und`.
- Download GBIF indisponible / erreur d'auth → échec propre avec message, exit ≠ 0 (réutilisable en cron, comme `./enrich`).

## Requirements

### Functional Requirements

- **FR-001** : Le système DOIT ingérer le référentiel ColDP (archive locale, chemin **paramétrable**) en **streaming ligne à ligne** — jamais de lecture complète en mémoire ; usages `accepted` seulement, **tous rangs** (Q2=A : 709 792 usages dont 406 467 espèces), filtre **Plantae paramétrable** (défaut), avec `parent_id` COL, classification dénormalisée par ligne, et noms vernaculaires de **toutes les langues** (Q6=C) avec un drapeau `preferred` déterministe par (taxon, langue).
- **FR-002** : L'identité d'un taxon DOIT devenir son **ID Catalogue of Life** (VARCHAR, ex. `3W7ZK`) ; les colonnes `gbif_nub_key`, `gbif_parent_key`, `gbif_accepted_key`, `vernacular_lookup_at`, `vernacular_lookup_outcome` DOIVENT être supprimées (migrations documentant rollback et déploiement simultané code+migration, comme `observation-4`).
- **FR-003** : La classification DOIT être lisible sans jointure pour les 6 rangs exposés (`ClassificationDtoOut` inchangée) : **une seule table `taxon`** + `parent_id` + colonnes dénormalisées `kingdom..genus` (Q3=A) ; un taxon dont le rang est l'un des six porte aussi son propre nom dans la colonne de ce rang ; la table `taxon_ancestor` est **supprimée**.
- **FR-004** : Toute la logique vernaculaire GBIF DOIT être supprimée : `./enrich vernacular`, `RefreshTaxonVernacularNameUseCase`, `GbifVernacularNamePort` + adapter, client GBIF du module `taxon` (`TaxonGbifConfig`), top-up read-path (`VernacularNameTopUpAdapter`), enrichissement à l'enregistrement, colonnes d'état. Les noms vernaculaires proviennent des jeux de données ingérés (ColDP aujourd'hui).
- **FR-005** : Le pipeline occurrences DOIT utiliser le **predicate download GBIF** format `DWCA` (Q8=A) : `checklistKey` COL en sortie et dans les filtres ; prédicats `datasetKey` Pl@ntNet, `TAXON_KEY = P` (racine Plantae COL, paramétrable), `MEDIA_TYPE = StillImage`, `OCCURRENCE_STATUS = PRESENT`, `LICENSE ∈ {CC0, CC_BY, CC_BY_NC}` (Q9=A) ; vérification du volume **avant** la demande (`search limit=0`, seuil configurable, `--force`) ; suivi jusqu'à `SUCCEEDED` ; ingestion **streaming** de `occurrence.txt` + `multimedia.txt` ; un zip déjà téléchargé est accepté (`from-zip`). Aucun média non réutilisable n'est écrit ; médias acceptés : CC0, CC_BY, CC_BY_NC, CC_BY_SA, CC_BY_NC_SA (A-1, `License.allowsReuse`). `taxonKey` du DWCA porte l'ID COL (confirmé). Chaque observation est rattachée au **taxon exact** (`taxon_id`) et à son **espèce** (`species_taxon_id`, résolue par `parent_id` après le référentiel) (A-4). Le download SQL n'est pas retenu (aucune colonne média).
- **FR-006** : `observation` DOIT perdre `identified_by`, `date_identified`, `remarks`, `geodetic_datum`, `coordinate_uncertainty_in_meters`, `verification_status` et conserver `recorded_by`, `decimal_latitude/longitude`, `dataset_key`, `event_date/time`, `country_code`, `locality`, `institution_code`, `source_url` ; `observation_media` DOIT perdre `format`, `title`, `source`, `creator`, `license_attribution_required`, `license_source_url` et conserver `created_date`, `type`, `url`, `license_type`, `license_rights_holder` (Q7 slim modifié). `observation` gagne `species_taxon_id` (A-4) ; les lectures par espèce (détail quiz, images, previews) s'appuient sur l'index `(species_taxon_id, id)`. `taxon_media_refresh` est conservé.
- **FR-007** : La recherche de taxons (008) DOIT rester contractuellement identique (mêmes paths, **espèces seules** — `rank = 'species'`, A-3 —, enveloppe `PagedResult`, tri, exclusion, ILIKE unaccent) et DOIT tenir la charge sur ~710 k usages : index approprié (trigram `pg_trgm` sur les colonnes unaccented si le seq scan ne tient plus), pagination inchangée.
- **FR-008** : Tous les appels GBIF occurrences restants (read-through détail, top-up `/images`, ingest admin, préchauffage à l'enregistrement, `./enrich media`) DOIVENT passer `taxonKey = <ID COL>` **avec** `checklistKey` = dataset COL (paramétrable), via le **SDK GBIF 0.3.0** (`taxonKey` `String`, A-2 ; publication par l'utilisateur). Le read-through du détail quiz est **désactivé par défaut** (`observation.enrichment.detail.enabled=false`, Q10=B), code et garde-fous conservés.
- **FR-009** : Un **nouveau CLI `./ingest`** (Q5=A ; `coldp`, `gbif status|request|from-zip`, mêmes prérequis que `./seed`) DOIT offrir `--dry-run`, `--limit`, chemins paramétrables, compteurs par étape, exit ≠ 0 en échec et idempotence ; les écritures passent par les modules (ports dédiés), sans SQL croisé. `./enrich` reste pour le catch-up média (chantiers A/C/D) ; `./enrich vernacular` est **supprimé**.
- **FR-010** : OpenAPI et SDK DOIVENT être régénérés ensemble en **0.8.0** (rupture assumée, Q4=A : ids `String`, retrait de `gbifReference`), consommé par `includeBuild`. **Aucune publication/release.**
- **FR-011** : Les données de dev liées aux taxons (taxons, observations, quiz, parties, likes, progression) DOIVENT être purgées et reseedées sur le référentiel COL (Q4=A) : les seeders résolvent leurs espèces par **nom canonique** contre le référentiel ingéré (32 espèces démo + 8 éditoriales ; vérifié : 40/40 résolues de façon unique). Les comptes et relations utilisateurs sont conservés. La règle « seuls les taxons enregistrés sont remplissables » reste.
- **FR-012** : Stratégie de test (Q8/Q9) : mapper unitaire sur lignes synthétiques ; intégration Testcontainers sur **mini-archives** (ColDP et DWCA générés de quelques centaines de lignes) ; CLI `--limit` pour fumiger sur les archives réelles ; tests de contrat (ids string) et ArchUnit inchangés/renforcés.

*Toutes les clarifications sont tranchées (§ Décisions clarify).*

### Key Entities (après chantier)

```
taxon (
  id VARCHAR(32) PK,                       -- ID COL, clé naturelle ('3W7ZK') ; max observé 14 caractères
  scientific_name_full TEXT NOT NULL,
  scientific_name_canonical TEXT NOT NULL,
  scientific_name_authorship TEXT,
  rank VARCHAR(64) NOT NULL,               -- rang verbatim ColDP
  status VARCHAR(30) NOT NULL,             -- 'accepted' (v1, extensible)
  parent_id VARCHAR(32) NULL REFERENCES taxon(id),  -- plus proche ancêtre accepté
  kingdom TEXT, phylum TEXT, clazz TEXT, "order" TEXT, family TEXT, genus TEXT,
  search_name TEXT GENERATED (plantaludum_unaccent(lower(scientific_name_canonical)))
)   -- supprimés : gbif_nub_key, gbif_parent_key, gbif_accepted_key,
    --             vernacular_lookup_at, vernacular_lookup_outcome ; table taxon_ancestor supprimée

taxon_vernacular_name (taxon_id, language, name, preferred,
  search_name TEXT GENERATED (plantaludum_unaccent(lower(name))))
  -- PK (taxon_id, language, name) ; au plus un preferred par (taxon, langue) ; langue vide = 'und'

observation (
  id BIGSERIAL PK, taxon_id VARCHAR(32) NOT NULL,            -- taxon exact ; index (taxon_id, id)
  species_taxon_id VARCHAR(32) NULL,        -- espèce (A-4) ; index (species_taxon_id, id) ; NULL au-dessus de l'espèce
  gbif_id BIGINT UNIQUE NOT NULL,
  dataset_key TEXT, event_date DATE NOT NULL, event_time TIME, recorded_by TEXT,
  decimal_latitude DOUBLE, decimal_longitude DOUBLE,
  country_code TEXT, locality TEXT, institution_code TEXT, source_url TEXT
)

observation_media (
  id BIGSERIAL PK, observation_id FK CASCADE, type VARCHAR(30), url TEXT NOT NULL,
  license_type VARCHAR(30) NOT NULL, license_rights_holder TEXT, created_date DATE
)

quiz_species.taxon_id, quiz_game_error.correct_taxon_id / answered_taxon_id,
taxon_media_refresh.taxon_id : BIGINT → VARCHAR(32)      -- pas de FK (invariant 007 conservé)
```

Index secondaires (GIN trigram de recherche, `taxon(parent_id)`, `observation(taxon_id, id)`, `observation(species_taxon_id, id)`, `observation_media(observation_id)`) : déclarés par Liquibase, **déposés puis recréés** par l'ingestion lors d'un chargement initial (plan § Performance).

## Contraintes de volume (mesurées, cf. État des lieux § E)

| Flux | Volume | Contrainte de conception |
|---|---|---|
| NameUsage.tsv | 769 Mo, 1 928 516 lignes de données (709 792 accepted dont 406 467 espèces) | streaming + batches 5–10 k ; une seule passe (classification dénormalisée portée par chaque ligne) ; mémoire ∝ index léger des IDs si parcours d'ancêtres requis |
| VernacularName.tsv | 44 Mo, 587 600 lignes, 666 codes langue (27 969 `fra`) | streaming, toutes langues (Q6=C) |
| DWCA Pl@ntNet | ~900 Mo zip / ~4 Go décompressés ; 2 592 699 occurrences + médias | streaming du zip (occurrence.txt + multimedia.txt joint par `gbifID`) ; inserts massifs (COPY ou multi-rows batchés) ; index différés ; `--limit` pour tests |
| Base cible | ~710 k taxons + ~587 k noms vernaculaires + ~2,6 M observations + ~3,4 M médias (≈ 1,3 par occurrence, sondage) | Postgres 17 ; recherche unaccent indexée ; lectures d'observations **bornées par taxon** |

Cibles de performance (success criteria mesurables) :
- **SC-001** : `GET /taxons/search?q=coquelicot` renvoie *Papaver rhoeas* (avec vernaculaire FR) sur base ingérée.
- **SC-002** : recherche taxons p95 ≤ 300 ms sur ~710 k usages.
- **SC-003** : ingestion ColDP complète (les 3 fichiers utiles) ≤ 60 min en local.
- **SC-004** : ingestion DWCA complète ≤ 6 h ; mémoire CLI constante ≤ 1 Go.
- **SC-005** : relance complète → 0 doublon, 0 conflit (idempotence).
- **SC-006** : `./enrich status` (adapté) et les compteurs d'ingestion affichent des états cohérents sur la base pleine.
- **SC-007** : détail de quiz et cartes de recherche lisent au plus N observations par espèce, quel que soit le nombre ingéré (p95 ≤ 300 ms base pleine).

## Stratégie de test

1. **Unitaire** : mappers ColDP (lignes synthétiques : accepted/synonym, rangs verbatim, champs vides, échappement TSV) ; mappers DWCA (occurrence + média, licences, valeurs absentes) ; règle `preferred` déterministe ; domaines adaptés (`Classification` à la place de `Lineage`, `TaxonId` string).
2. **Intégration (Testcontainers, Liquibase appliqué par les tests)** : mini-archive ColDP générée (≈ 200 usages en chaîne + 50 vernaculaires) → ingestion → recherche/lecture contraintes ; mini-DWCA généré (≈ 100 occurrences + médias) → ingestion → détail quiz `READY` ; migrations destructives vérifiées en rollback documenté.
3. **Fumigation réelle** : `./ingest coldp --path inputs/2026-11-20-catalogue-of-life-xr-plantae --limit 5000` ; `./ingest gbif from-zip <zip> --limit 1000` — **l'ingestion complète est lancée par l'utilisateur lui-même**, jamais par l'agent.
4. **Contrat** : ids `String` dans l'OpenAPI généré ; tests serveur existants migrés (ids string) ; ArchUnit : le module `taxon` ne dépend plus d'aucun GBIF après FR-004 (règle à ajouter).

## Décisions clarify (review utilisateur 2026-12-12 — spec APPROUVÉE)

| Q | Décision | Effet |
|---|---|---|
| Q1 | **A** — `REF-01-referentiel-taxonomique-ingestion` | dossier inchangé |
| Q2 | **A** — usages `accepted` seulement, **tous rangs** | 709 792 taxons (406 467 espèces) ; `status` conservé pour extension |
| Q3 | **A** — **une table** `taxon` + `parent_id` + colonnes `kingdom..genus` | `taxon_ancestor` supprimée |
| Q4 | **A** — **rupture assumée** : ids `String` (COL), `gbifReference` retiré, OpenAPI + SDK **0.8.0** ensemble (`includeBuild`, aucune release), mobile = adaptation mécanique, données de dev **purgées et reseedées** (résolution par nom canonique, pas de table de mapping) | FR-002, FR-010, FR-011 |
| Q5 | **A** — nouveau CLI **`./ingest`** (`coldp`, `gbif status\|request\|from-zip` ; `--dry-run`, `--limit`, compteurs, idempotence) ; `./enrich` conservé pour le catch-up média ; `./enrich vernacular` supprimé | FR-009 |
| Q6 | **C** — **toutes les langues**, PK `(taxon_id, language, name)`. Note utilisateur : « L'application est vouée à être utilisée partout dans le monde, il est donc important de proposer des noms vernaculaires dans toutes les langues. » Exposition FR seule en v1 | `preferred` déterministe à l'ingestion ; recherche filtrée `language='fra'` |
| Q7 | **Slim, modifié par l'utilisateur** — `observation` : supprimer `identified_by`, `date_identified`, `remarks`, `geodetic_datum`, `coordinate_uncertainty_in_meters`, `verification_status` ; **garder `recorded_by`** et le reste. `observation_media` : supprimer `format`, `title`, `source`, `license_attribution_required`, `license_source_url` **et `creator`** (redondant avec `license_rights_holder`) ; **garder `created_date`** | FR-006 ; `MediaDtoOut.title` et `SpeciesImageDtoOut.creator` retirés du contrat |
| Q8 | **A** — predicate download `DWCA` + `checklistKey` COL ; count avant demande, seuil, `--force` ; poll ; streaming ; `from-zip` | FR-005 |
| Q9 | **A** — licences réutilisables (CC0/CC_BY/CC_BY_NC) en prédicat de download + refus d'écrire un média non réutilisable ; tests par `--limit` | FR-005 |
| Q10 | **B** — read-through GBIF **désactivé par défaut** (`observation.enrichment.detail.enabled=false`), code conservé, appels adaptés `checklistKey` | FR-008 |

### Arbitrages du plan (2026-12-13 — plan APPROUVÉ)

| # | Décision | Effet |
|---|---|---|
| A-1 | **a** — médias SA / NC-SA acceptés (CC0, CC_BY, CC_BY_NC, CC_BY_SA, CC_BY_NC_SA) ; filtre Q9 au niveau enregistrement | FR-005 |
| A-2 | **b** — SDK GBIF **0.3.0** publié (tag signé par l'utilisateur) ; SDK API en `includeBuild` 0.8.0 sans release | FR-008 |
| A-3 | **a** — « Espèces seules pour l'instant » dans la recherche | FR-007 |
| A-4 | « Rattacher les occurrences identifiées sous l'espèce, à la fois à l'espèce mais également au taxon exact » : `taxon_id` + `species_taxon_id` | FR-005, FR-006, Key Entities |

Confirmation utilisateur : en `DWCA` sous taxonomie COL, l'ID COL du taxon est dans la colonne `taxonKey`.

## Constats de plan (2026-12-12, vérifiés)

1. **Images Pl@ntNet en CC BY-SA** : sur un échantillon live de 300 occurrences, l'enregistrement est CC BY 4.0 et les 396 médias portent « Auteur (cc-by-sa) ». Un refus média limité à CC0/BY/BY-NC ne garderait **aucune** image ; la règle média est donc `License.allowsReuse()` du domaine (inclut SA) — confirmé (A-1).
2. Le SDK GBIF 0.2.0 type `taxonKey` en `List<Int>` : les IDs COL alphanumériques n'y passent pas (A-2 : SDK 0.3.0).
3. La correction au § A (« rien de supprimé n'est exposé ») : `MediaDtoOut.title` et `SpeciesImageDtoOut.creator` **étaient** exposés.
4. 989 usages acceptés ont un parent non accepté (988 `provisionally accepted`) ou hors archive (racine `P`) : `parent_id` = plus proche ancêtre accepté, `NULL` pour la racine.
5. Les lignes de rang genre/famille/… n'ont pas leur propre colonne de classification remplie dans `NameUsage.tsv` : l'ingestion la complète avec leur nom.
6. Les lectures d'observations actuelles chargent **toutes** les observations d'un taxon : à borner avant toute ingestion massive (FR/SC-007).

## Assumptions

- L'utilisateur lance lui-même les ingestions complètes (ColDP entier, download + DWCA Pl@ntNet entier) ; l'agent ne télécharge ni ne lit jamais ces volumes en entiers.
- Un compte GBIF (username/mot de passe) est requis pour les downloads ; il sera fourni par configuration locale/env — **aucun secret dans les specs, `.specify/`, Linear ou claude-mem** (constitution § V).
- L'archive locale `inputs/2026-11-20-catalogue-of-life-xr-plantae` est la source ColDP de référence pour ce chantier ; tout futur règne/dataset passera par le même pipeline paramétrable.
- Aucune donnée réelle n'existe en base à préserver (dev seulement) ; l'application n'est pas déployée ; **aucune publication de SDK** depuis la phase specify.
- La recherche d'espèces reste restreinte aux taxons **enregistrés en base** (décision 008 Q2=A) : « enregistrés » devient « ingérés du référentiel COL », au rang `species` (A-3).
- SDK GBIF externe (`gbif-api-kotlin-sdk` 0.2.0) : vérifié en phase plan — `checklistKey` existe, `taxonKey` reste typé `Int` ; SDK **0.3.0** à publier (plan § G0).

## References

- Issue Linear : PLANT-64 (équipe PLANT, labels API/XL).
- Archive locale : `inputs/2026-11-20-catalogue-of-life-xr-plantae` (Checklist Bank dataset 317037, COL26.11 XR, taxonID=P).
- ColDP 1.2 : https://github.com/CatalogueOfLife/coldp (spec NameUsage/VernacularName/Media ; parentID > champs dénormalisés).
- GBIF : predicate downloads https://techdocs.gbif.org/en/data-use/api-downloads (`checklistKey` COL, formats DWCA) ; formats https://techdocs.gbif.org/en/data-use/download-formats (`multimedia.txt`) ; SQL downloads https://techdocs.gbif.org/en/data-use/api-sql-downloads (pas de colonnes médias — vérifié) ; dataset Pl@ntNet https://www.gbif.org/fr/dataset/7a3679ef-5582-4aaa-81f0-8c2545cafc81.
- Docs internes : `docs/enrichment.md`, `docs/seeders.md`, `docs/liquibase-notes.md`, `AGENTS.md`, `.specify/memory/constitution.md` (v1.0.1), `docs/modulith.md`.

## Révision — flow-back d'implémentation (2026-12-13)

Points de § F, tels que l'implémentation les règle (la description Linear PLANT-64 n'est pas modifiée par l'agent : correction proposée à l'utilisateur) :

1. `vernacular_lookup_at` **et** `vernacular_lookup_outcome` disparaissent avec la reconstruction de `taxon` (`taxon-4-col-referential`) ; aucune autre colonne vernaculaire ne survit sur `taxon`.
2. « familly » se lit `family` (colonne `family` de la classification dénormalisée).
3. Tout appel GBIF par `taxonKey` porte `checklistKey=7ddf754f-d193-4cc9-b351-99906754a03b` (`observation.gbif.checklist-key`), lecture d'API comme download (FR-008, FR-005).
4. Le pipeline d'occurrences passe par le **predicate download `DWCA`** (`./ingest gbif request`) ; le SQL download n'est pas utilisé.
5. Pas de conversion d'ids : `taxon-4`, `observation-5` et `quiz-7` purgent et le référentiel est reconstruit par `./ingest coldp` ; les seeders résolvent leurs espèces par nom canonique (FR-011).
6. Les colonnes retirées côté observation partent du schéma réel (`observation-6-slim`), sans `country` (déjà supprimée par `observation-4`).

Compte (A-6) : `NameUsage.tsv` = **1 928 516** lignes de données, en-tête exclu (corrigé ci-dessus).

Recherche (A-5) : FR-007 « contractuellement identique » = **forme** inchangée (chemin, paramètres, `TaxonSearchPageDtoOut`, tri, exclusion), **résultats resserrés aux espèces** (`rank = 'species'`) ; ids en `String`.

Mobile ↔ api : le mobile consomme le SDK api **0.8.0** (ids `String`) par `includeBuild`, sans release ; Room passe en v5 (`MIGRATION_4_5`).

## Révision — flow-back 009 (2026-12-14, PLANT-48 / PLANT-65)

- Q6 (« exposition FR seule ») est levée : le nom vernaculaire servi suit `Accept-Language`, avec repli anglais, sur la recherche, `GET /taxons/{id}`, le feed, la recherche et le détail de quiz.
- FR-007 (recherche `ILIKE` sur canonique + `fra`) est remplacée par la recherche combinée mots + fragment ; l'index trigram partiel `fra` est remplacé par un index toutes langues (`taxon-8`, `taxon-9`).
- Q10=B (read-through désactivé) reste vrai pour le **détail** ; la recherche d'espèces a sa propre voie de remplissage, active par défaut (`observation.enrichment.search.enabled`).
- Détail : `specs/009-creer-quiz-recherche-especes/`.
