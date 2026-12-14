# Tasks: 009-creer-quiz-recherche-especes — Tranche API « Langue, recherche mots + fragments, médias progressifs »

**Input**: Design documents from `specs/009-creer-quiz-recherche-especes/`

**Prerequisites**: `spec.md` (**Approved**, Q1..Q12 du 2026-12-14 ; amendée par la checklist : FR-001 `feed-api`, FR-010 ordre de validation), `plan.md` (**Amended 2026-12-14**, approuvé par le lead puis amendé selon A-1..A-10, § Amendements), `checklists/requirements.md` (phase checklist du 2026-12-14 : 15 FR couvertes, A-1/A-2 majeures et A-3 tranchée intégrées au plan). Dépendance amont : REF-01/PLANT-64 **déjà mergée** (`main@b0d9182`, ids `String`, dernier changeset `taxon-7-search`, SDK GBIF 0.3.0 consommé). Aucune branche créée ici ; la branche `feat/009-creer-quiz-recherche-especes` part de `main` en phase implement. **Aucun merge ni push : l'accord de l'utilisateur est requis.**

**Feature**: tranche `api` de l'épic « Créer un Quiz » (Linear **PLANT-48** noms vernaculaires dans la langue, **PLANT-65** recherche + médias progressifs ; **PLANT-69** est mobile). Quatre chantiers serveur : (1) `LanguagePreference` dans `common` et `Accept-Language` sur cinq lectures (jamais `400`, `Vary`), remplacement de `preferredFrench()` ; (2) recherche combinée FTS `simple` + sous-chaîne trigram dans la langue + anglais, avec 2 changesets Liquibase (`taxon-8`, `taxon-9`) et mesure p95 ; (3) `basisOfRecord = HUMAN_OBSERVATION` (filtre serveur GBIF) ; (4) file à deux voies (recherche LIFO, détail FIFO), `previewStatus` sans attente ni appel GBIF dans la lecture, et lecture groupée `GET /api/v1/observations/taxa/previews`. Puis SDK **0.9.0** régénéré localement (`includeBuild`), **aucune release ni publication**, et trois docs.

**Tests**: `LanguagePreferenceTest` (property test), `VernacularNameSelectionTest`, `SearchTaxaUseCaseTest`, `FullTextSearchTest` (Testcontainers), `TaxonPersistenceAdapterArrowContractTest`, test du `TaxonBulkLoader`, `GetSearchPreviewsUseCaseTest`, `GetTaxaPreviewsUseCaseTest`, `MediaFillSchedulerTest`, `GetObservationsForTaxaUseCaseTest` (fake adapté), test MockEngine GBIF, `ObservationPreviewsTest` (nouveau), `TaxonSearchTest`/`TaxonGetTest`/`QuizDetailTest`/`QuizSearchTest`/`FeedTest` étendus, ArchUnit `common`/`taxon`/`observation`/`quiz`/`feed`.

**Repo tag**: chaque tâche porte `[api]` ; les tâches mobiles (**T539–T556**) vivent dans `mobile/specs/009-creer-quiz-recherche-especes/tasks.md`.

**Numérotation**: dernier ID réellement utilisé : **T518** (REF-01, qui occupait T448–T518). Cette tranche occupe **T519–T538** côté api, **T539–T556** côté mobile. **Aucun ID réutilisé.**

## Format: `[ID] [P?] [Story?] [api] Description`

- **[P]**: parallélisable (fichiers différents, pas de dépendance bloquante)
- **[Story]**: US1 (noms dans ma langue), US2 (mots + fragments), US3 (noms d'abord, images ensuite)
- **Chemins**: relatifs à `api/`
- **Gate de lot** : `mvn <module ciblé> -am test` d'abord, `mvn test` étendu en clôture (constitution §Tests) ; un commit par lot vert, `git add` par chemins explicites.
- Les cases restent **non cochées** : cette phase `tasks` n'écrit ni code, ni test, ni branche, ni commit.

**Hors périmètre rappelé** : aucune tâche de release, de tag ou de publication du SDK (app non déployée ; `includeBuild` local uniquement) ; aucun merge ni push ; aucun ajout de table ou de colonne dans `observation`.

## Couverture FR → tâches

| FR | Tâches |
|---|---|
| FR-001 `Accept-Language` sur 5 lectures, `Vary`, OpenAPI, traversée `feed-api` | T520, T521, T522, T523, T536 |
| FR-002 BCP 47 → ISO 639-3, équivalences avant `isO3Language` | T520 |
| FR-003 repli demandée → `eng` → `null`, `preferred` puis alphabétique, `und` jamais | T520, T521, T523 |
| FR-004 recherche combinée mots + fragment, union, pas de similarité | T525, T526, T527 |
| FR-005 périmètre canonique + langues demandées + anglais | T521, T526, T527 |
| FR-006 invariants 008 (`q` ≥ 2, page/size, ≤ 10 exclus, espèces seules, 400/401, tri) | T526, T527, T535, T538 |
| FR-007 migrations `taxon-8`/`taxon-9`, rollback, `TaxonBulkLoader` | T524, T538 |
| FR-008 `previewStatus`, aucune I/O GBIF ni attente dans la recherche | T533, T535 |
| FR-009 mise en file de la page servie, réglage `search.enabled` | T530, T531, T532, T533 |
| FR-010 lecture groupée, `1..20`, aucun GBIF ni enqueue | T534 |
| FR-011 file à voies : LIFO recherche, remplacement, anti-famine, limiteur/single-flight/disjoncteur | T530, T531, T532 |
| FR-012 persistance via le refresh existant, `top-up-target` 20, aucune table/colonne | T531 (non-régression), T538 |
| FR-013 `basisOfRecord = HUMAN_OBSERVATION` | T529 |
| FR-014 OpenAPI + SDK 0.9.0 régénérés ensemble, `includeBuild`, aucune release | T536, T547 (mobile) |
| FR-015 tests + 3 docs | T523–T535, T537, T538 |

## Constats de la checklist intégrés

| Constat | Traitement en tâches |
|---|---|
| **A-1** (majeure, casse de compilation) | T530 : `MediaFillPort.request(taxonIds, lane: FillLane)` sans défaut ; `GetObservationsForTaxaUseCase.kt` passe `FillLane.Detail`, son fake de test implémente la nouvelle signature et `isInFlight`. |
| **A-2** (majeure, contrat manquant) | T522 : `feed-api/.../FeedDtos.kt` — `GetFeedQuery.language: LanguagePreference = DEFAULT` (un champ, `FeedApi.getFeed` garde sa signature), relais par `GetFeedUseCase`. |
| **A-3** (contradiction OQ5/§F) | T532 : OQ5 fait foi — `breaker-failures`/`breaker-cooldown`/`gbif-min-interval` déplacés de `detail` vers `media`, valeurs inchangées (3 / 60 s / 350 ms) ; clés obsolètes supprimées, y compris dans les `application.yml` de test. |
| **A-4** (faisabilité, tokenisation) | T525 : `FullTextSearch.tokensSql` produit les tokens **une fois en SQL** avec la même expression que les colonnes indexées ; T526 assemble tsquery et `LIKE` en Kotlin depuis la même liste ; T527 asserte la parité et l'usage des index. |
| **A-5** (ordre des règles) | T520 : table d'équivalences consultée **avant** `isO3Language` ; `cmn`/`yue`/`zsm` gardés comme filet de test. |
| **A-6** (couverture `Vary`) | T523 : une assertion `Vary: Accept-Language` **par endpoint** (search/getById taxon, search/detail quiz, feed). |
| **A-7** (fixture multilingue) | T523 : `TaxonSearchTest.insertTaxon` paramétré par `language` (défaut `fra`) ou helper `insertVernacular`. |
| **A-8** (cas `400` de la lecture groupée) | T534 : ordre `trim` → retrait des vides → dédup → borne `1..20` ; `?taxonIds=`, `?taxonIds=%20`, 21 ids distincts ⇒ `400` ; 21 valeurs dont 2 doublons ⇒ `200`. |
| **A-9** (preuve p95) | T528 : `dev/bench-taxon-search.sh` **versionné**, commande + taille de base + chiffres par cas consignés dans le flow-back ; pas de script local non reproductible. |
| **A-10** (forme) | En-tête du plan aligné en `Amended 2026-12-14` ; `analyze` final en T538. |

---

## Phase 1: Setup

- [x] T519 [api] **Préalable de tranche** : vérifier `git status --porcelain` (seuls `.specify/`, `specs/009-…/` non trackés — **jamais indexés** ; aucun fichier non commité de l'utilisateur à toucher), puis créer `feat/009-creer-quiz-recherche-especes` depuis `main@b0d9182`. Committer `specs/009-creer-quiz-recherche-especes/` (spec, plan, checklist, ce fichier) par chemins explicites. Baseline : `mvn -q -pl common,taxon,observation,quiz,feed -am test`. Vérifier : `git status --porcelain sdk/` **vide** (SDK byte-identique au départ) ; `taxon-8-search-fts`/`taxon-9-search-trgm-all-languages` **libres** (dernier changeset : `taxon-7-search`) ; arête `taxon → observation-api` préexistante, **aucune nouvelle arête Maven** ; aucun changelog touché ici. *(plan §Constitution/§Gates ; FR-005/FR-006/FR-007)*

**Checkpoint** : branche créée depuis `main`, baseline verte, SDK byte-identique, périmètre « 2 changesets, zéro table observation, zéro release » confirmé.

---

## Phase 2: Langue de l'utilisateur (US1, Priority P1) 🎯

**Goal** : la même préférence de langue servie partout, sans jamais produire de `400` sur l'en-tête.

- [x] T520 [US1] [api] **Objet valeur `common`** (NOUVEAU) : `common/.../types/LanguagePreference.kt` — `languages` ordonnés, dédoublonnés, **terminés par `eng`**, jamais `und`, ≤ 3 langues demandées + `eng` ; `fromAcceptLanguage(header)` **totale** (`Locale.LanguageRange.parse`, q décroissant, `q=0`/`*` ignorés, entrée illisible ⇒ `DEFAULT = [eng]`) ; **table d'équivalences consultée en premier** (**A-5**) : `nb`/`nob → [nob, nor]`, `nn`/`nno → [nno, nor]`, `no`/`nor → [nor, nob]`, `cmn → [zho]`, `yue → [yue, zho]`, `zsm → [zsm, msa]`, `ms`/`msa → [msa, zsm]`, `zh`/`zho → [zho]`, puis `isO3Language` (région/écriture ignorées) ; `MissingResourceException`/vide ⇒ langue ignorée ; `of(vararg iso3)` pour les tests. `common/.../web/AcceptLanguage.kt` (NOUVEAU) — constante d'en-tête + `ResponseEntity.BodyBuilder.varyByLanguage()`. `LanguagePreferenceTest` : q-values, `*`, `q=0`, illisible/vide ⇒ `[eng]`, `nb`/`no`/`nn`, `zh-Hans-CN`, `cmn`, `yue`, `ms`, `he`/`iw`, plafond 3 + `eng`, `und` exclu, **property test « ne lève jamais »**. Aucune dépendance `org.springframework..` dans `LanguagePreference` (règle ArchUnit H). Gate : `mvn -pl common -am test`. *(plan §A ; FR-001/FR-002/FR-003 ; A-5)*

- [x] T521 [US1] [api] **Chantier langue côté `taxon`** : `taxon/.../domain/Taxon.kt` — `List<VernacularName>.displayNameIn(preference)` remplace `preferredFrench()` (`preferred` puis premier par nom, sinon `null`, `und` jamais) ; `VernacularName.FRENCH` conservé pour le seul `POST /taxons`. Persistance : `frenchNames()` → `namesIn(taxonIds, languages)` (`WHERE language IN (:languages)`) appelé avec `preference.languages`. Contrats internes : `SearchTaxaQuery` porte la préférence ; `GetTaxonWithIdQuery`/`GetTaxaWithIdsQuery` (`taxon-api`) prennent un paramètre par défaut `LanguagePreference.DEFAULT` (seeders et `TaxonResolutionAdapter` inchangés). Workflows `GetTaxonUseCase`/`SearchTaxaUseCase`/`TaxonDtoMappers` relaient la préférence ; `TaxonDtoOut.vernacularName`/`TaxonSearchDtoOut.vernacularName` gardent leur nom avec KDoc `@Schema` « première langue demandée qui en a un, sinon anglais, sinon null ». `TaxonController` (`search`, `get`) : `@RequestHeader(ACCEPT_LANGUAGE, required = false)` + `@Parameter`, réponses `varyByLanguage()`. `VernacularNameSelectionTest` : langue 1 → 2 → `eng` → `null`, `preferred` puis alphabétique. Gate : `mvn -pl taxon -am test`. *(plan §A/§B ; FR-001/FR-003/FR-005 ; H)*

- [x] T522 [US1] [api] **Chantier langue côté `quiz` et `feed`** : `quiz-api` (`SearchQuizzesQuery`, `GetQuizDetailQuery`), `quiz/.../workflows/{GetQuizDetailUseCase,SearchQuizzesUseCase}.kt` passent la préférence à `taxonApi.getTaxaWithIds` ; `QuizController` (`detail`, `search`) lit l'en-tête et répond `varyByLanguage()`. **`feed-api/.../FeedDtos.kt` (A-2)** : `GetFeedQuery` gagne `language: LanguagePreference = LanguagePreference.DEFAULT` (champ, pas second paramètre — `FeedApi.getFeed` garde sa signature) ; `feed/.../GetFeedUseCase.kt` relaie vers `SearchQuizzesQuery(language = …)` ; `FeedController` lit l'en-tête et répond `varyByLanguage()`. Aucune classe hors `adapter.in.web` n'appelle `fromAcceptLanguage`. Gate : `mvn -pl quiz,feed -am test`. *(plan §A/§B/§H ; FR-001 ; A-2)*

- [x] T523 [US1] [api] **Tests web de la langue** : étendre `TaxonSearchTest`, `TaxonGetTest`, `QuizDetailTest`, `QuizSearchTest`, `FeedTest` — `Accept-Language: de-DE` ⇒ nom allemand ; absent / illisible / `*` / langue inconnue ⇒ anglais, **jamais `400`** ; `it` sans nom italien ⇒ anglais ; `nb-NO`/`zh-Hans-CN`/`ms-MY` ⇒ `nob`/`nor`, `zho`, `msa` ; le même nom sur les cinq lectures. **A-6** : une assertion `Vary: Accept-Language` **par endpoint**. **A-7** : `insertTaxon` paramétré par `language` (défaut `fra`) ou helper `insertVernacular(taxonId, language, name, preferred)`. `ArchUnit` : `common` sans Spring, `adapter.in.web` seul lecteur de l'en-tête, quiz/feed sans import `taxon` hors `taxon-api`/`common`. Gate : `mvn -pl server -am test -Dtest=TaxonSearchTest,TaxonGetTest,QuizDetailTest,QuizSearchTest,FeedTest -Dsurefire.failIfNoSpecifiedTests=false`. *(plan §Tests/§H ; FR-001/FR-002/FR-003/FR-015 ; A-6/A-7)*

**Checkpoint** : cinq endpoints servent le même nom dans la langue, `Vary` asserté partout, aucun `400` sur un en-tête illisible, ArchUnit vert.

---

## Phase 3: Recherche combinée (US2, Priority P1) 🎯

**Goal** : « quelicot » ⇒ Coquelicot et « pres fleur » ⇒ Fleur des prés, en moins de 300 ms p95, sans tolérance aux fautes.

- [x] T524 [US2] [api] ⚠ **`taxon-8-search-fts` et `taxon-9-search-trgm-all-languages`** (`taxon/.../db.changelog-taxon.yaml`) : `taxon.search_vector` et `taxon_vernacular_name.search_vector` **générés** (`to_tsvector('simple', regexp_replace(plantaludum_unaccent(lower(...)), '[^[:alnum:]]+', ' ', 'g'))`, expression répétée — une colonne générée ne lit pas `search_name`) ; `idx_taxon_search_vector` GIN partiel `WHERE rank = 'species'` ; `idx_taxon_vernacular_name_search_vector` GIN **toutes langues** ; `idx_taxon_vernacular_name_search_name` GIN trigram **toutes langues** remplace `idx_taxon_vernacular_name_search_name_fra` (supprimé) ; `idx_taxon_search_name` inchangé. Rollbacks ordonnés (`taxon-9` recrée l'index `fra`, `taxon-8` dépose index puis colonnes). Compatibilité `TaxonBulkLoader` : index secondaires relus dans `pg_indexes`, déposés/recréés au chargement initial **sans changement de code** (définition partielle comprise) ; surcoût des colonnes générées mesuré par `./ingest coldp` sur base vide. Tests : migration update → rollback → update sur Testcontainers, drift `plantaludum_unaccent`, test du loader (3 nouveaux index présents, `search_vector` rempli). Gate 3 de la constitution. Gate : `mvn -pl taxon -am test`. *(plan §C.1 ; FR-004/FR-007 ; A-9)*

- [x] T525 [P] [US2] [api] **Tokenisation unique (A-4)** : `common/.../persistence/FullTextSearch.kt` — nouvelle `tokensSql(termParam)` : `SELECT COALESCE(array_agg(m[1] ORDER BY ord), '{}') FROM regexp_matches(lower(plantaludum_unaccent(:term)), '[[:alnum:]]+', 'g') WITH ORDINALITY AS r(m, ord)` ; mêmes `VECTOR_TOKEN_SEPARATOR`/`QUERY_TOKEN` et même repli que `tsQuerySql`, qui **reste inchangée** pour `quiz`/`user`. `FullTextSearchTest` (Testcontainers) : parité tokens ↔ lexèmes stockés (`é`, `ß`, `ł`, apostrophe, tiret, CJK, cyrillique), ponctuation seule ⇒ tableau vide. Un aller-retour SQL déjà présent en 008. Gate : `mvn -pl common -am test`. *(plan §C.2 ; FR-004 ; A-4)*

- [x] T526 [US2] [api] **Requête de recherche** : `TaxonPersistenceAdapter.search` réécrit selon §C.2 — exécuter `tokensSql`, recevoir `List<String>`, assembler en Kotlin la tsquery `tok1:* & tok2:*` et les motifs `'%tok%'` (tokens alphanumériques, échappement conservé par défense). **Chemin fragment actif ssi un token a ≥ 3 caractères** ; sinon FTS préfixe seul. Quand le fragment est actif il **contient** le FTS ⇒ une seule branche indexée par source de noms, pas de `BitmapOr` (union dédoublonnée par taxon équivalente). Prédicats sur canonique `t` et vernaculaire `v` avec `v.language IN (:languages)` (canonique + ≤ 3 langues + **`eng`**, jamais `und`). Paliers `0` nom = terme ; `1` préfixe du nom ; `2` `search_vector @@ tsq` ; `3` fragment seul ; `DISTINCT ON (id)` puis tri `tier, len, lower(canonical), id`, `count(*) OVER ()`, exclusion avant pagination, `LIMIT/OFFSET`. Motifs, tsquery et langues **en littéraux SQL** ; aucun `ts_rank`, aucune similarité. **Aucun token ⇒ page vide sans autre requête** (US2.6). `TaxonSearchCriteria` mis à jour ; `SearchTaxaUseCase` inchangé hors tri. Gate : `mvn -pl taxon -am test`. *(plan §C.2/§C.3 ; FR-004/FR-005/FR-006)*

- [x] T527 [US2] [api] **Tests de la recherche** : `TaxonPersistenceAdapterArrowContractTest` — **`quelicot` ⇒ Coquelicot** (SC-004), `pres fleur`, `papav rho`, accents et ordre des mots, nom `deu` trouvé seulement avec `deu`, taxon sans `deu` trouvé par `eng`, `co` ⇒ début de mot seulement (pas de fragment au milieu), paliers et longueur, ponctuation ⇒ page vide, exclusion avant pagination (`totalElements` post-exclusion), `und` jamais interrogé, CJK en début de nom. **`EXPLAIN (ANALYZE, BUFFERS)` sous `SET enable_seqscan = off`** contenant `idx_taxon_search_name`, `idx_taxon_vernacular_name_search_name` et `idx_taxon_vernacular_name_search_vector` (A-4/A-9). Non-régression `SearchTaxaUseCaseTest` (invariants 008). Gate : `mvn -pl taxon -am test -Dtest=TaxonPersistenceAdapterArrowContractTest,SearchTaxaUseCaseTest -Dsurefire.failIfNoSpecifiedTests=false`. *(plan §Tests ; FR-004/FR-005/FR-006/FR-015 ; A-4/A-9)*

- [x] T528 [US2] [api] **Mesure de performance (gate 4, A-9)** : créer `dev/bench-taxon-search.sh` **versionné** — `EXPLAIN (ANALYZE, BUFFERS)` à froid puis à chaud, puis 200 requêtes HTTP par cas ; termes `co`, `pa`, `ro`, `coq`, `quelicot`, `papav rho`, `pres fleur`, `rose`, `虞美人`, `кот` × `fr`/`de`/`en`/`zh` × `includePreview` on/off. Consigner commande, taille de base et chiffres par cas dans le flow-back. **SC-001** : p95 ≤ 300 ms par cas ; **SC-002** : 5 taxons froids, GBIF réel, état final ≤ 6 s après la réponse. Si p95 > 300 ms, appliquer les paliers de repli §C.4 **dans l'ordre** (`btree_gin` composites, puis btree `text_pattern_ops` pour les 2 caractères vernaculaires, puis remonter à l'utilisateur — ne jamais dégrader `totalElements` sans décision). Aucune mesure sur la base de dev sans script versionné. *(plan §C.4/§Gates ; FR-004 ; SC-001/SC-002 ; A-9)*

**Checkpoint** : les cas signatures passent, les trois index sont prouvés par le plan d'exécution, la mesure p95 est rejouable et consignée.

---

## Phase 4: Source des images (FR-013, Priority P2) — indépendante, peut démarrer dès T519

- [x] T529 [P] [US3] [api] **`basisOfRecord = HUMAN_OBSERVATION`** : `observation/.../adapter/out/gbif/GbifOccurrenceClientAdapter.kt` — `fetchObservations` passe `basisOfRecord = listOf(SearchingOccurrencesApi.BasisOfRecordSearchOccurrence.HUMAN_OBSERVATION)` au `searchOccurrence` du SDK 0.3.0 (filtre **serveur** GBIF, aucun coût applicatif, aucune page perdue). S'applique à tous les remplissages (recherche, détail, `./enrich`) via l'adapter partagé. Garde-fou : lire `Occurrence.basisOfRecord` au mapping et écarter toute occurrence d'un autre type (défense si GBIF ignore le filtre). `./ingest gbif` (Pl@ntNet, `DATASET_KEY`) inchangé. Test MockEngine existant étendu : paramètre envoyé + `PRESERVED_SPECIMEN` écartée. Gate : `mvn -pl observation -am test`. *(plan §G ; FR-013 ; OQ3/OQ4)*

**Checkpoint** : une seule règle de source d'images, vérifiée sur la requête sortante et sur le garde-fou.

---

## Phase 5: File à voies, previews et lecture groupée (US3, Priority P1) 🎯

**Goal** : les noms répondent immédiatement ; les images suivent via une lecture groupée sans GBIF, avec une file qui ne détourne pas le détail.

- [x] T530 [US3] [api] ⚠ **Contrat de la file (A-1)** : `observation/.../application/port/out/MediaFillPort.kt` — `request(taxonIds, lane: FillLane)` **sans valeur par défaut** et `isInFlight(taxonId)` ; `sealed interface FillLane { data class Search(val requesterKey: String); data object Detail }` dans `application.port.out`. Adapter tous les appelants/implémentations : `GetObservationsForTaxaUseCase.kt` passe `FillLane.Detail` (**fichier ajouté au plan par A-1**), le nouveau `GetSearchPreviewsUseCase` passe `FillLane.Search`, `MediaFillScheduler` implémente la signature, et `GetObservationsForTaxaUseCaseTest.kt` (**fichier ajouté par A-1**) met à jour son fake (nouvelle signature + `isInFlight`). `MediaRefreshStatePort.findAll(ids)` (nouvelle méthode) et `MediaRefreshStateAdapter.findAll`. Aucune exception métier, Arrow (`Either`/`Raise`). Gate : `mvn -pl observation -am test` — **cette tâche lève la casse de compilationsignalée en A-1**. *(plan §D/§F ; FR-009/FR-011 ; A-1)*

- [x] T531 [US3] [api] **`MediaFillScheduler` à deux voies** (`adapter.out.async`) : unique worker lisant deux voies. `Search(requesterKey)` = **LIFO par lot** (dernier terme d'abord, ordre de la page dans le lot), capacité `search.max-queue` (30), éviction des plus anciens en attente (`Skipped("evicted")`) ; un nouveau lot du même `requesterKey` retire ses éléments en attente **non partagés** (`Skipped("superseded")`), l'élément en cours jamais interrompu. `Detail` = FIFO, capacité `detail.max-queue` (50), pleine ⇒ refus. Anti-famine : après `search.burst` (3) remplissages recherche consécutifs, un détail en attente passe. Inchangés : single-flight par taxon (ticket partagé garde le lot le plus récent et la réunion des `requesterKey`), disjoncteur commun, `PacedGbifOccurrenceClient` 350 ms, garde non forcée. Paramètres par voie : recherche `top-up-target 20`/`fetch-pages 1`, détail inchangé (2 pages). `RefreshTaxonMediaUseCase` **inchangé** (observation, observation_media, `dataset_id` via le dictionnaire, `species_taxon_id`, `taxon_media_refresh`, `maxNewObservations = fetchTarget`, upsert `./ingest gbif` par `gbif_id`). `MediaFillSchedulerTest` : LIFO, `superseded`, éviction, anti-famine 3:1, single-flight entre voies, disjoncteur partagé, voie détail coupée sans effet sur la recherche. Gate : `mvn -pl observation -am test`. *(plan §F ; FR-009/FR-011/FR-012 ; A-1)*

- [x] T532 [US3] [api] **Configuration (A-3 / OQ5 acceptée)** : `ObservationEnrichmentProperties` — déplacer `gbif-min-interval`, `breaker-failures`, `breaker-cooldown` de `detail` vers `media` (sous `observation.enrichment.media.*`), **valeurs inchangées** 350 ms / 3 / 60 s ; `detail` ne garde que `enabled`, `top-up-target`, `top-up-below`, `wait-budget`, `max-taxa-per-request`, `max-queue` ; ajouter `search` (`enabled: true`, `top-up-target: 20`, `fetch-pages: 1`, `max-queue: 30`, `burst: 3`). `server/src/main/resources/application.yml` et les `application.yml` de test qui posent les anciennes clés ; `ObservationApiConfig` lit `media.gbifMinInterval` et `media.breaker*`. Anciennes clés `detail.breaker-*`/`detail.gbif-min-interval` **supprimées** (app non déployée). Test de liaison : défauts 350 ms / 3 / 60 s. Gate : `mvn -pl observation -am test` puis `mvn -pl server -am test -Dtest=ApplicationYamlTest -Dsurefire.failIfNoSpecifiedTests=false`. *(plan §F ; FR-009/FR-011 ; A-3)*

- [x] T533 [US3] [api] **`GetSearchPreviewsUseCase` (observation)** : `observation-api/.../port/in/{ObservationApi,ObservationDtos}.kt` — `GetSearchPreviewsQuery(taxonIds, requesterKey)`, `SearchPreviewsRetrievedEvent(byTaxon: Map<String, TaxonPreviewDto>)`, `TaxonPreviewDto(status: ObservationsAvailability, media: MediaDtoOut?)`, `ObservationApi.getSearchPreviews` (KDoc : **n'attend jamais, n'appelle jamais GBIF dans l'appel, peut mettre en file**). Workflow : (1) cache `findDisplayCandidates(ids, perTaxon = 1)` ⇒ `READY` ; (2) `search.enabled` faux ⇒ `UNAVAILABLE` ; (3) garde lue **en lot** (`findAll`) + `RefreshGuard.isDue` (30 j / échec 1 h) ⇒ `UNAVAILABLE`, rien en file ; (4) `mediaFillPort.request(ids, FillLane.Search(requesterKey))` : `Skipped` ⇒ `UNAVAILABLE`, sinon `PENDING`. **Aucune attente du ticket.** `GetSearchPreviewsUseCaseTest` : ces quatre chemins, PENDING sans attente. Gate : `mvn -pl observation -am test`. *(plan §D ; FR-008/FR-009 ; A-1)*

- [x] T534 [US3] [api] **Lecture groupée `GET /api/v1/observations/taxa/previews`** : `V1ObservationPaths.GET_TAXA_PREVIEWS`, `operationId = getTaxaPreviews`, `taxonIds` répété, `401` anonyme (aucune ligne `SecurityConfig`, aucun `permitAll`). `GetTaxaPreviewsUseCase` (port in interne, exposé par le web seul) : cache ⇒ `READY` ; sinon `isInFlight` ⇒ `PENDING` ; sinon `UNAVAILABLE` (id inconnu compris) ; **aucune mise en file ni appel GBIF**. Validation **dans cet ordre (A-8)** : trim → retrait des vides → dédup (première occurrence) → borne **1..20 sur la liste dédupliquée** ⇒ `400` sinon ; réponse `List<TaxonPreviewDtoOut(taxonId, previewStatus, previewMedia?)>` dans l'ordre de première apparition ; pas de `Accept-Language`. `ObservationPreviewsTest` (nouveau) : `401` ; `400` pour `?taxonIds=` (vide), `?taxonIds=%20` (blanc), 21 ids distincts ; `200` pour 21 valeurs dont 2 doublons ; ordre ; id inconnu ⇒ `UNAVAILABLE` ; **fake GBIF qui échoue si appelé**. Câblage `LocalObservationApi`. Gate : `mvn -pl server -am test -Dtest=ObservationPreviewsTest -Dsurefire.failIfNoSpecifiedTests=false`. *(plan §E ; FR-010 ; A-8)*

- [x] T535 [US3] [api] **`previewStatus` dans la recherche `taxon`** : `TaxonMediaPort.searchPreviews(ids, requesterKey)` et `ObservationMediaAdapter` (arête `taxon → observation-api` existante, aucun import d'implémentation) ; `TaxonSearchDtoOut.previewStatus: ObservationsAvailability` non nul (vocabulaire partagé). `SearchTaxaUseCase` : `includePreview=false` ⇒ **aucun appel au port**, `previewStatus = UNAVAILABLE`, `previewMedia = null` ; erreur du port ⇒ même dégradation + `WARN` (règle 008, jamais 5xx). `requesterKey` = id de l'utilisateur authentifié (`@CurrentUser`), opaque pour `observation`. `SearchTaxaUseCaseTest` étendu : port non appelé, statuts relayés, dégradation, préférence transmise. `TaxonSearchTest` étendu : statuts, **GBIF factice lent (3 s) ⇒ recherche < 1 s et items `PENDING`**, puis `READY` via la lecture groupée de T534, **seconde recherche sans appel GBIF**, GBIF en panne ⇒ `200` puis `UNAVAILABLE`, `401` anonyme. Gate : `mvn -pl taxon -am test` puis `mvn -pl server -am test -Dtest=TaxonSearchTest -Dsurefire.failIfNoSpecifiedTests=false`. *(plan §D/§Tests ; FR-006/FR-008/FR-009/FR-015)*

**Checkpoint** : recherche < 1 s avec GBIF lent, lecture groupée sans GBIF, file prioritaire sans affamer le détail, nouveaux index prouvés.

---

## Phase 6: Contrat, docs et clôture

- [x] T536 [P] [api] **OpenAPI + SDK 0.9.0 (gate 5)** : lancer l'API en local puis `sdk/scripts/generate.sh` — `api-docs.json` et code régénérés **ensemble**. Vérifier `TaxaApi.searchTaxons(q, page, size, excludeTaxonIds, includePreview, acceptLanguage?)`, `ObservationsApi.getTaxaPreviews(taxonIds)`, `ObservationsAvailability` partagé, en-tête optionnel sur feed/quiz, `400`/`401` documentés. Version **0.9.0** (propriété `releaseVersion`, convention 008 : littéral de non-publication inchangé + section README), consommée par le mobile via `includeBuild` (T547). **Aucun tag, aucune release, aucun `scripts/release.sh`.** Gate : `cd sdk && ./gradlew build` + `git status --porcelain` limité à `sdk/` + `git diff sdk/` cohérent. *(plan §I ; FR-001/FR-010/FR-014 ; A-2)*

- [x] T537 [P] [api] **Documentation et flow-backs** : `docs/roles-and-permissions.md` ( nouvel endpoint `/observations/taxa/previews` authentifié, `Accept-Language`/`Vary`, `400` ids) ; `docs/enrichment.md` (deux voies, réglages `search.*`, `media.*`, `basisOfRecord`, garde, file en mémoire perdue au redémarrage) ; `docs/modulith.md` (`LanguagePreference` dans `common`, lecture `taxon → observation-api` élargie aux previews, arête **préexistante**). Flow-backs : `specs/008-creer-quiz-selection-especes/` (préview cache seul, `ILIKE`/`fra`, tri canonique), `specs/REF-01-…/` (Q6 exposition FR seule, Q10 read-through off), `specs/EXP-04-detail-quiz/` (noms dans la langue demandée). Noter le couplage des défauts `includePreview=true` / toggle mobile (M-9), et que **rien n'est publié ni déployé**. Preuve : lecture du diff (gate 6). *(plan §J/§Flow-back ; FR-015)*

- [x] T538 [api] **Gates de tranche et clôture** : (1) modules ciblés `mvn -pl common,taxon,observation,quiz,feed -am test` (ArchUnit inclus) ; (2) `mvn -pl server -am test` (Testcontainers), puis `mvn test` depuis `api/` (feature transverse, constitution §Tests) ; (3) Liquibase `update` puis `rollback` des 2 changesets sur Testcontainers + drift `plantaludum_unaccent` ; (4) mesure p95/SC-002 de T528 ; (5) SDK 0.9.0 de T536, aucun tag ; (6) revue du diff + flow-back (T537) + `/speckit.analyze` sans divergence critique/élevée. Vérifier `git diff --stat` : aucun fichier `taxon-api/` modifié hors ajout de paramètres, **aucune ligne `SecurityConfig`**, aucune table/colonne `observation`, fichiers de production limités à la liste du plan, aucun fichier non commité de l'utilisateur touché. Consigner §Implémentation (commits + SHAs, chiffres réels, écarts) et cocher la checklist. Commits proposés (par chemins explicites, `.specify/presets/` et `.specify/workflows/.cache/` jamais indexés). **Merge/push uniquement après le go de l'utilisateur ; aucun ici.** *(plan §Gates ; constitution II/IV ; FR-015)*

**Checkpoint final** : gates vertes et consignées, SDK régénéré sans release, docs et flow-backs à jour, `main` intact jusqu'au merge décidé.

---

## Dependencies & Execution Order

- **Phase 1 (T519)** d'abord : sans branche ni baseline, les gates ne sont pas interprétables.
- **Phase 2** : T520 → T521 → T522 → T523. T520 est indépendant ; T521 consomme T520 ; T522 consomme T521 (préférence dans les queries) et peut démarrer dès T520 pour le câblage quiz/feed ; T523 après T520–T522.
- **Phase 3** : T524 (migrations) et T525 (tokens) indépendants, peuvent démarrer après T519 ; T526 après T524 **et** T525 ; T527 après T526 ; T528 après T524 et T527 (mesure sur la base ingérée).
- **Phase 4 (T529)** indépendante de T520–T528 : `[P]`, peut se jouer en parallèle, mais **avant T531** (le scheduler partagé doit utiliser l'adapter à jour).
- **Phase 5** : T530 en premier (contrat `FillLane`, lève la casse A-1) → T531 ; T532 `[P]` après T530 ; T533 après T530 ; T534 après T533 ; T535 après T533 **et** T526 (le DTO de recherche porte `previewStatus`). T531/T532/T533/T534 forment un seul lot observation cohérent.
- **Phase 6** : T536 après T522, T534 et T535 (le OpenAPI doit porter la langue et les previews) ; T537 `[P]` dès que le contrat est figé ; **T538 en dernier**, après toutes les gates intermédiaires.
- **Ordre respecté** : langue → recherche → `basisOfRecord` → file/previews → SDK 0.9.0 → docs, puis gates.

## Implementation Strategy

- **Chaîne de dépendance stricte** : `LanguagePreference` (common) → queries → web ; `tokensSql` (SQL, une seule source) → assemblage Kotlin → index ; `FillLane` (contrat) → scheduler → use cases → web. Ne pas court-circuiter un étage.
- **Aucune I/O GBIF dans une lecture** : ni `SearchTaxaUseCase`, ni `GetTaxaPreviewsUseCase` ; le fake GBIF qui échoue si appelé est la preuve, pas une option.
- **Migration additive et réversible** : `taxon-8`/`taxon-9` avec rollback testé ; le bulk loader doit rester inchangé (les index sont relus dans `pg_indexes`).
- **Configuration sans compatibilité** : OQ5 appliquée, anciennes clés supprimées (app non déployée) — ne pas « garder les deux » par prudence.
- **Un commit vert par lot** : `common`, `taxon`, `observation`, `quiz`/`feed`, recherche, contrat/docs ; `git add` par chemins explicites, jamais `.specify/presets/` ni `.specify/workflows/.cache/`.
- **Le SDK reste local** : 0.9.0 régénéré ensemble, consommé en `includeBuild`, sans release ni tag ; le mobile démarre ses tâches M5/M6 seulement après T536.

## Notes

- **Aucune release, aucun tag, aucun déploiement** : décision Q/hors-périmètre, identique à 007/008/REF-01 pour le SDK API (contrairement au SDK GBIF 0.3.0 publié par l'utilisateur en REF-01).
- **Pas de table ni de colonne `observation`** : FR-012 réutilise `RefreshTaxonMediaUseCase` tel quel ; le remplissage est une nouvelle **voie**, pas une nouvelle persistance.
- **`ts_rank` écarté** : config `simple`, noms courts — la longueur du nom est le signal déterministe du tri (US2.5).
- **Union dédoublonnée** : le fragment contient le FTS dès qu'il est actif (les lexèmes sont des sous-chaînes du nom replié) ; une seule branche indexée, pas de `BitmapOr`, résultat identique à l'union (§C.2).
- **File en mémoire** : perdue au redémarrage ⇒ statuts `UNAVAILABLE` jusqu'à la recherche suivante ; documenté en T537, non corrigé ici.
- **Défauts couplés (mobile M-9)** : `includePreview=true` ici, toggle « Photo » actif par défaut côté app ; le repository mobile envoie toujours `includePreview` explicitement. Tout changement de l'un est noté dans les deux flow-backs.
- **Blocage iOS hors lot** : `iosSimulatorArm64Test` est bloqué côté mobile par `gbifOccurrenceTest` (appel GBIF réel, chaîne TLS renouvelée le 2026-11-29 rejetée par iOS 26.5) ; décision de déblocage en cours côté lead — aucun correctif GBIF dans cette tranche API.
- Cette phase n'écrit **que** ce `tasks.md` ; aucune branche, aucun commit, aucune implémentation, aucune issue Linear modifiée.

---

## Implémentation (2026-12-14)

Branche `feat/009-creer-quiz-recherche-especes` depuis `main@b0d9182`, non poussée, non mergée.

| Tâches | Commit |
|---|---|
| T519 | `6c36bef` |
| T520 | `1078f16` |
| T521 | `6787f8c` |
| T522 | `3301f13` |
| T523 | `3ea742c` |
| T524 | `50ed9d8`, `59af1c9` |
| T525 | `74a6976` |
| T526, T527 | `992cf15` |
| T529 | `790fa77` |
| T530–T532 | `5cbdf76` |
| T533, T534 | `8e9948e` |
| T535 | `62cef7a` |
| T536 | `e679d56` |
| T528 | `d955b63` |
| T537 | `53fab9b` |
| T538 | `ade260e` et le commit de clôture |

Gates : `mvn -B clean test` depuis `api/` = **721 tests, 0 échec, 0 ignoré** (common 50, user-api 5, user 75, taxon-api 2, observation-api 2, taxon 108, observation 159, quiz-api 2, quiz 164, feed-api 2, feed 12, server 140), ArchUnit et Testcontainers compris ; baseline avant changement : 443 tests sur `common`, `taxon`, `observation`, `quiz`, `feed` et leurs dépendances. Migration et rollback de `taxon-8`/`taxon-9` testés. SDK : `./gradlew build` vert, aucun tag. Écarts et chiffres : `plan.md` § Implémentation.

`analyze` : revue manuelle de cohérence constitution / spec / plan / tâches après flow-back, sans divergence critique ni élevée.

