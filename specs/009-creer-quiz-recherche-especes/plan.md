# Implementation Plan: 009-creer-quiz-recherche-especes — Tranche API « Langue de l'utilisateur, recherche mots + fragments, médias progressifs »

**Branch**: `feat/009-creer-quiz-recherche-especes` (à créer en implement, depuis `main`) | **Date**: 2026-12-14 | **Statut**: **Amended 2026-12-14** (approuvé par le lead, puis amendé selon `checklists/requirements.md` A-1..A-10, § Amendements) | **Spec**: [spec.md](./spec.md) (Approved 2026-12-14) | **Miroir**: `mobile/specs/009-creer-quiz-recherche-especes/plan.md`

**Input**: `spec.md` + décisions Q1..Q12 du 2026-12-14 (PLANT-48, PLANT-65 ; PLANT-69 est mobile).

## Summary

Quatre chantiers serveur, **deux changesets Liquibase**, SDK **0.9.0** (sans release) :

1. **Langue (PLANT-48)** : objet valeur `LanguagePreference` dans `common` (parse d'`Accept-Language`, BCP 47 → ISO 639-3, équivalences, repli `eng` intégré) ; transmis par les queries de `taxon-api` et `quiz-api` ; `preferredFrench()` remplacé par `displayNameIn(preference)` ; `Vary: Accept-Language`.
2. **Recherche combinée (Q5)** : union dédoublonnée d'une correspondance **par mots** (FTS `simple`, préfixes, ET) et d'une correspondance **par fragment** (trigram `LIKE`, chaque mot ≥ 1 fragment du même nom, active si un mot ≥ 3 caractères), sur canonique + langues demandées + anglais ; tri par paliers. Nouveaux `tsvector` générés + GIN ; trigram vernaculaire étendu à toutes les langues.
3. **Previews progressives (Q6–Q8)** : `previewStatus` par item, mise en file des taxons de la page sans image (sans attente), lecture groupée `GET /observations/taxa/previews` sans GBIF ; `MediaFillScheduler` à deux voies (recherche prioritaire, LIFO, remplacement par utilisateur ; détail FIFO).
4. **Source d'images (Q9)** : `basisOfRecord = HUMAN_OBSERVATION` dans l'adapter GBIF (paramètre natif du SDK 0.3.0, filtre serveur GBIF, coût nul).

## Technical Context

**Language/Version**: Kotlin 2.3.21 / Java 21, Spring Boot 4, Maven multi-modules, Arrow (`Either`/`Raise`).
**Storage**: PostgreSQL 17 (`en_US.utf8` : `pg_trgm` et `[[:alnum:]]` couvrent cyrillique et CJK, vérifié) ; `taxon`, `taxon_vernacular_name` (586 923 noms, 665 langues), `taxon_media_refresh`, `observation*`.
**Dependencies**: `gbif-api-kotlin-sdk-jvm` **0.3.0** (le brief citait 0.2.0 : `basisOfRecord` est présent dans les deux).
**Testing**: JUnit + AssertK, Testcontainers (`BaseWebTest`), ArchUnit `DependencyRuleTests` par module, fakes GBIF.
**Constraints**: aucune exception dans domaine/workflows ; aucun import d'implémentation inter-modules ; aucun appel GBIF ni attente dans une requête de lecture.
**Scale/Scope**: ~30 fichiers de production (5 modules + `common`), ~15 de test, 2 changesets, 3 docs.

## Constitution / AGENTS.md Check

| Gate | Statut |
|---|---|
| Chaîne Spec Kit | PASS — specify + clarify (Q1..Q12 tranchées) ; plan ; checklist, tasks, analyze à suivre |
| Frontières de modules | PASS **avec décision explicite** — `LanguagePreference` dans `common` (noyau partagé déjà dépendu par tous les modules ; évite une arête `feed → taxon-api`) ; `taxon → observation-api` existante ; aucune nouvelle arête Maven |
| Couches hexagonales | PASS — parse d'en-tête en `adapter.in.web` → objet valeur → port in → workflow → port out ; règles de choix du nom et d'équivalence des langues en domaine ; SQL en `adapter.out.persistence` ; file en `adapter.out.async` derrière `MediaFillPort` |
| ArchUnit | PASS — renforcé (§H) |
| Liquibase | PASS — `taxon-8-search-fts`, `taxon-9-search-trgm-all-languages`, rollbacks documentés ; compatibles `TaxonBulkLoader` (§C) |
| Contrat OpenAPI + SDK | PASS — régénérés ensemble, 0.9.0, aucune release (app non déployée) |
| Permissions | PASS — nouvel endpoint authentifié par `/api/**`, aucune ligne `SecurityConfig` |
| Tests | PASS — §Tests, §Gates |

## Couverture des FR

| FR | Comment | § |
|---|---|---|
| FR-001 Accept-Language partout | `LanguagePreference` + controllers taxon/quiz/feed + queries | A |
| FR-002 codes | `LanguagePreference.fromAcceptLanguage` (équivalences) | A |
| FR-003 repli | `List<VernacularName>.displayNameIn(pref)` | A, B |
| FR-004/005 combinaison, périmètre | SQL §C.2 | C |
| FR-006 invariants 008 | `SearchTaxaUseCase` inchangé hors tri | C |
| FR-007 migration | §C.1 | C |
| FR-008 previewStatus | `TaxonSearchDtoOut.previewStatus` | D |
| FR-009 remplissage | `GetSearchPreviewsUseCase` (observation) | D |
| FR-010 lecture groupée | `GetTaxaPreviewsUseCase` + `ObservationController` | E |
| FR-011 file | `MediaFillScheduler` à voies | F |
| FR-012 persistance | `RefreshTaxonMediaUseCase` inchangé | F |
| FR-013 source | `GbifOccurrenceClientAdapter` | G |
| FR-014 contrat | §I | I |
| FR-015 tests/docs | §Tests, §J | — |

## Design

### A. Préférence de langue (PLANT-48, FR-001..003)

**Où se fait la correspondance BCP 47 → ISO 639-3 : dans l'API seule.** Le mobile envoie le tag brut ; une seule table d'équivalences, testée une fois, servant aussi tout autre client.

- `common/.../types/LanguagePreference.kt` (pur Kotlin + `java.util.Locale`, aucune dépendance Spring) :
  - `class LanguagePreference private constructor(val languages: List<String>)` — codes ISO 639-3 ordonnés, dédoublonnés, **contenant toujours `eng`** (ajouté en fin, ou gardé au rang demandé quand l'en-tête le cite, FR-003), jamais `und`, au plus 3 langues demandées + `eng`.
  - `companion fun fromAcceptLanguage(header: String?): LanguagePreference` — **totale, ne lève jamais** : `Locale.LanguageRange.parse` (q décroissant, `q=0` et `*` ignorés), entrée illisible ⇒ `DEFAULT` (= `[eng]`). Pour chaque sous-étiquette primaire, **dans cet ordre** (A-5) :
    1. **table d'équivalences explicite d'abord**, indexée par le code reçu (2 ou 3 lettres) — un code comme `cmn`, `yue` ou `zsm` y est résolu avant tout appel au JDK, qui ne pourra donc jamais l'écarter ;
    2. sinon `Locale.forLanguageTag(tag).isO3Language` (gère `nb`→`nob`, `no`→`nor`, `nn`→`nno`, `zh`→`zho`, `ms`→`msa`, `he`/`iw`→`heb`, `id`/`in`→`ind`, code à 3 lettres conservé), puis la table appliquée au code ISO obtenu ;
    3. `MissingResourceException` ou résultat vide ⇒ langue ignorée.
  - Équivalences (table du domaine, vérifiée sur les données du 2026-12-14) : `nb`/`nob → [nob, nor]`, `nn`/`nno → [nno, nor]`, `no`/`nor → [nor, nob]`, `cmn → [zho]`, `yue → [yue, zho]`, `zsm → [zsm, msa]`, `ms`/`msa → [msa, zsm]`, `zh`/`zho → [zho]`. `LanguagePreferenceTest` garde les cas `cmn`, `yue`, `zsm` comme filet.
  - `DEFAULT`, `of(vararg iso3)` pour les tests et les appels internes.
- `common/.../web/AcceptLanguage.kt` : constante de nom d'en-tête + extension `ResponseEntity.BodyBuilder.varyByLanguage()` (`Vary: Accept-Language`).
- **Domaine taxon** : `List<VernacularName>.displayNameIn(preference)` remplace `preferredFrench()` : pour chaque langue de la préférence, le `preferred`, sinon le premier par nom ; sinon `null`. `VernacularName.FRENCH` reste pour le seul `POST /taxons` admin.
- **Persistance taxon** : `frenchNames()` → `namesIn(taxonIds, languages)` (`WHERE language IN (:languages)`), appelé avec `preference.languages`.
- **Contrats** (paramètre par défaut `LanguagePreference.DEFAULT` : les appelants internes — seeders, `TaxonResolutionAdapter` — sont inchangés) : `GetTaxonWithIdQuery`, `GetTaxaWithIdsQuery` (`taxon-api`), `SearchTaxaQuery` (interne), `SearchQuizzesQuery`, `GetQuizDetailQuery` (`quiz-api`), `GetFeedQuery` (**`feed-api`**, `FeedDtos.kt` : champ `language: LanguagePreference = LanguagePreference.DEFAULT` — un champ plutôt qu'un second paramètre, `FeedApi.getFeed` garde sa signature) que `GetFeedUseCase` relaie à `SearchQuizzesQuery` (A-2).
- **Web** : `@RequestHeader(ACCEPT_LANGUAGE, required = false) acceptLanguage: String?` + `@Parameter` OpenAPI (« jamais 400 ») sur `TaxonController` (`search`, `get`), `QuizController` (`detail`, `search`), `FeedController` ; réponses `varyByLanguage()`.

### B. Exposition

`TaxonDtoOut.vernacularName` et `TaxonSearchDtoOut.vernacularName` : même champ, KDoc/`@Schema` « dans la première langue demandée qui en a un, sinon anglais, sinon null ». `GetQuizDetailUseCase` et `SearchQuizzesUseCase` passent la préférence à `taxonApi.getTaxaWithIds` (motif existant : les workflows `quiz` appellent `TaxonApi` directement — non modifié dans ce lot).

### C. Recherche combinée (Q5, FR-004..007)

#### C.1 Indexation multilingue

| Objet | Définition | Rôle |
|---|---|---|
| `taxon.search_vector` (nouveau, `taxon-8`) | `tsvector GENERATED ALWAYS AS (to_tsvector('simple', regexp_replace(plantaludum_unaccent(lower(scientific_name_canonical)), '[^[:alnum:]]+', ' ', 'g'))) STORED` — une colonne générée ne peut pas lire `search_name`, d'où l'expression répétée | mots du canonique |
| `idx_taxon_search_vector` | `GIN (search_vector) WHERE rank = 'species'` (partiel : la recherche ne sert que des espèces ; 406 k / 494 k) | préfixes |
| `taxon_vernacular_name.search_vector` (nouveau) | même expression sur `name` | mots des noms |
| `idx_taxon_vernacular_name_search_vector` | `GIN (search_vector)` **toutes langues** ; la langue est filtrée en recheck (une GIN partielle par langue ne passe pas à 665 langues) | préfixes |
| `idx_taxon_vernacular_name_search_name` (`taxon-9`) | `GIN (search_name gin_trgm_ops)` **toutes langues** ; remplace `idx_taxon_vernacular_name_search_name_fra` (supprimé) | fragments |
| `idx_taxon_search_name` | inchangé (trigram canonique) | fragments |

Tokenisation identique des deux côtés (`FullTextSearch.VECTOR_TOKEN_SEPARATOR` / `QUERY_TOKEN`). Coût estimé : ~25–40 Mo de colonnes + ~40–60 Mo d'index (mesure en implement).

**`TaxonBulkLoader`** : les nouveaux index sont des index secondaires de `taxon`/`taxon_vernacular_name` ; ils sont relus dans `pg_indexes` (définition partielle `WHERE` comprise), déposés et recréés au chargement initial **sans changement de code**. Les colonnes générées sont calculées à l'`INSERT` du merge : surcoût de `to_tsvector` sur ~1 M lignes à mesurer (`./ingest coldp` sur base vide) ; un chargement ultérieur garde les index (mises à jour GIN `fastupdate`). Test : le test du loader vérifie la présence des 3 nouveaux index après un chargement initial.

**Rollback** : `taxon-9` recrée l'index partiel `fra` puis dépose le toutes-langues ; `taxon-8` dépose index puis colonnes. Compatibilité : additif pour le code 008 (rien ne lit les nouvelles colonnes), app non déployée.

#### C.2 Requête

1. `TaxonSearchTerm` inchangé (≥ 2). **Production des tokens (A-4)** : le chemin fragment a besoin des tokens un par un (un `LIKE` littéral par token), ce que `tsQuerySql` ne rend pas (une seule chaîne tsquery). Nouvelle fonction partagée `FullTextSearch.tokensSql(termParam)` dans `common/.../persistence/FullTextSearch.kt` : `SELECT COALESCE(array_agg(m[1] ORDER BY ord), '{}') FROM regexp_matches(lower(plantaludum_unaccent(:term)), '[[:alnum:]]+', 'g') WITH ORDINALITY AS r(m, ord)` — même repli `plantaludum_unaccent(lower())` et même `QUERY_TOKEN` que `tsQuerySql` et que les colonnes stockées. L'adapter exécute **cette seule requête** (aller-retour déjà présent en 008 pour replier le motif), reçoit `List<String>` et construit en Kotlin, à partir de **la même liste** :
   - la tsquery `tok1:* & tok2:*` (même forme que `tsQuerySql`, qui reste inchangée pour `quiz` et `user`) ;
   - les motifs `'%tok%'` des `LIKE` (tokens alphanumériques : aucun `%`, `_`, `\` ni `'` possible ; échappement conservé par défense).
   La règle « une seule source de tokenisation » tient : le découpage et le repli d'accents restent faits **en SQL, une seule fois**, par la même expression que le côté indexé ; Kotlin ne fait qu'assembler. `LIKE ALL (ARRAY(…))` est écarté : un `ScalarArrayOpExpr` en `ALL` n'est pas servi par l'opclasse GIN trigram. Tests : parité tokens ↔ lexèmes stockés (`é`, `ß`, `ł`, apostrophe, tiret, CJK, cyrillique) dans `FullTextSearchTest` (Testcontainers) ; plan d'exécution sous `SET enable_seqscan = off` contenant `idx_taxon_search_name`, `idx_taxon_vernacular_name_search_name` et `idx_taxon_vernacular_name_search_vector` (`TaxonPersistenceAdapterArrowContractTest`). **Aucun token ⇒ page vide** sans autre requête (US2.6).
2. **Chemin fragment actif ssi un token a ≥ 3 caractères** (seuil où pg_trgm extrait un trigramme ; un fragment de 2 caractères au milieu des mots serait bruité et non indexable — spec US2.3).
3. Prédicat par source de noms (canonique `t`, vernaculaire `v` avec `v.language IN (:languages)`) :
   - fragment actif : `search_name LIKE '%tok1%' AND search_name LIKE '%tok2%' …` (trigram, index bitmap ANDés) ;
   - sinon : `search_vector @@ tsq` (GIN préfixe).
   **Pourquoi pas les deux en `OR`** : tout nom qui satisfait la tsquery préfixe contient chaque token comme sous-chaîne de `search_name` (les lexèmes sont des sous-chaînes du nom replié). Dès que le chemin fragment est actif, il **contient** le chemin FTS : l'union se réduit au prédicat fragment, et le FTS ne sert plus qu'au palier de tri. Sinon, seul le FTS s'applique. Une seule branche indexée par source, pas de `BitmapOr`, même résultat que l'union « fusion avec dédupe ». Le repli « fragment seulement si le FTS est vide » est écarté : `pres fleur` et `quelicot` donneraient des sémantiques différentes selon le terme, et `count` changerait de nature.
4. Paliers calculés par ligne de nom (`:folded` = terme replié, espaces normalisés) :
   `0` nom = terme ; `1` nom commence par le terme ; `2` `search_vector @@ tsq` ; `3` fragment seul.
5. ```sql
   WITH names AS (
     SELECT t.id, <palier> AS tier, length(t.search_name) AS len FROM taxon t
      WHERE t.rank = 'species' AND <prédicat t>
     UNION ALL
     SELECT v.taxon_id, <palier>, length(v.search_name) FROM taxon_vernacular_name v
       JOIN taxon t ON t.id = v.taxon_id AND t.rank = 'species'
      WHERE v.language IN (<langues>) AND <prédicat v>
   ), best AS (
     SELECT DISTINCT ON (id) id, tier, len FROM names ORDER BY id, tier, len
   )
   SELECT b.id, count(*) OVER () AS total FROM best b JOIN taxon t ON t.id = b.id
    [WHERE b.id NOT IN (:excluded)]
    ORDER BY b.tier, b.len, lower(t.scientific_name_canonical), b.id LIMIT :size OFFSET :offset
   ```
   Motifs, tsquery et langues **écrits en littéraux SQL** (motif 008 : un plan générique lit tout l'index pour un terme court). Les langues sont des codes ISO validés par `LanguagePreference` (regex `[a-z]{3}`), la tsquery ne contient que des tokens alphanumériques. `ts_rank` n'est **pas** utilisé (noms courts, config `simple` : aucun signal utile ; la longueur du nom est déterministe et explicite — spec US2.5 mise à jour).
6. Le comptage hors page reste celui de 008 (requête `count` seule quand la page est vide au-delà de la première).

#### C.3 Couverture des langues du chemin fragment

Même périmètre que le FTS (canonique + langues demandées + `eng`), sur **toutes** les langues grâce à l'index trigram non partiel : le recheck filtre la langue après la recherche par trigrammes, très sélective dès 3 caractères. Mesure à chaud sans index (2026-12-14, base de dev) : `deu+eng LIKE '%quelicot%'` en seq scan 59 ms ; FTS `co:*` calculé à la volée 292 ms ⇒ les index de §C.1 sont nécessaires.

#### C.4 Performance (SC-001 : p95 ≤ 300 ms)

Mesure en implement (pas de création d'index sur la base de dev pendant le plan) : script **versionné** `dev/bench-taxon-search.sh` (tâche dédiée en `tasks` ; A-9 — la preuve de SC-001 doit être rejouable : le flow-back consigne la commande, la taille de base et les chiffres par cas) — `EXPLAIN (ANALYZE, BUFFERS)` à froid puis à chaud, puis 200 requêtes HTTP par cas ; termes `co`, `pa`, `ro`, `coq`, `quelicot`, `papav rho`, `pres fleur`, `rose`, `虞美人`, `кот` × `fr`, `de`, `en`, `zh` × `includePreview` on/off. Paliers de repli, dans l'ordre, si p95 > 300 ms :
1. `btree_gin` + GIN composites `(language, search_vector)` et `(language, search_name gin_trgm_ops)` pour filtrer la langue dans l'index ;
2. plafonner le palier « 2 caractères » au début du **nom entier** pour les vernaculaires (index btree `text_pattern_ops` sur `(language, search_name)`) ;
3. remonter à l'utilisateur (ne pas dégrader `totalElements` sans décision).

### D. `previewStatus` et remplissage pendant la recherche (FR-008, FR-009, Q7, Q8)

- `observation-api` : `GetSearchPreviewsQuery(taxonIds: List<String>, requesterKey: String)` → `SearchPreviewsRetrievedEvent(byTaxon: Map<String, TaxonPreviewDto>)`, `TaxonPreviewDto(status: ObservationsAvailability, media: MediaDtoOut?)` ; méthode `ObservationApi.getSearchPreviews` (KDoc : « n'attend jamais, n'appelle jamais GBIF dans l'appel ; peut mettre en file »).
- `observation/application/workflows/GetSearchPreviewsUseCase` :
  1. cache (`findDisplayCandidates(ids, perTaxon = 1)`, même sélection que 008) ⇒ `READY` ;
  2. sans image : réglage `search.enabled` faux ⇒ `UNAVAILABLE` ;
  3. garde lue **en lot** (`MediaRefreshStatePort.findAll(ids)`, nouvelle méthode) + `RefreshGuard.isDue` (TTL 30 j / échec 1 h) : sous garde ⇒ `UNAVAILABLE`, rien en file ;
  4. sinon `mediaFillPort.request(ids, FillLane.Search(requesterKey))` : ticket `Skipped` (disjoncteur, file refusée) ⇒ `UNAVAILABLE`, sinon `PENDING`. **Aucune attente** du ticket.
- `taxon` : `TaxonMediaPort.searchPreviews(ids, requesterKey)` (adapter `ObservationMediaAdapter`) ; `SearchTaxaUseCase` : `includePreview=false` ⇒ aucun appel, `previewStatus = UNAVAILABLE`, `previewMedia = null` ; erreur du port ⇒ même dégradation + `WARN` (règle 008). `requesterKey` = id de l'utilisateur authentifié (`@CurrentUser`), opaque pour `observation`.
- `TaxonSearchDtoOut` : `previewStatus: ObservationsAvailability` (non nul, schéma partagé avec le détail).

### E. Lecture groupée `GET /api/v1/observations/taxa/previews` (FR-010, Q6)

- `V1ObservationPaths.GET_TAXA_PREVIEWS = "$V1/observations/taxa/previews"`, `operationId = getTaxaPreviews`, `taxonIds` répété, `401` anonyme. Validation dans le workflow, **dans cet ordre** (A-8) : (1) valeurs `trim` ; (2) valeurs vides retirées — le binding Spring rend `?taxonIds=` comme une liste à un élément vide ; (3) déduplication en gardant la première occurrence ; (4) borne **1..20 sur la liste dédupliquée** ⇒ sinon `400`. Ainsi `?taxonIds=` (vide), `?taxonIds=%20` (blanc) et 21 ids distincts ⇒ `400` ; 21 valeurs dont 2 doublons ⇒ `200`. Réponse : `List<TaxonPreviewDtoOut(taxonId, previewStatus, previewMedia?)>` dans l'ordre de première apparition.
- `GetTaxaPreviewsUseCase` (port in interne `observation`, exposé par le web seul) : cache ⇒ `READY` ; sinon `mediaFillPort.isInFlight(id)` ⇒ `PENDING` ; sinon `UNAVAILABLE` (id inconnu compris). **Aucune** mise en file ni appel GBIF (fake GBIF qui échoue s'il est appelé dans les tests). Pas de `Accept-Language` (aucun nom servi).

### F. File de remplissage à voies (FR-011, FR-012)

`MediaFillScheduler` (adapter `adapter.out.async`, port `MediaFillPort`) passe d'une suite de coroutines `async` à **un worker unique** lisant deux voies :

| Voie | Ordre | Capacité | Remplacement |
|---|---|---|---|
| `Search(requesterKey)` | **LIFO par lot** (le dernier terme d'abord, ordre de la page dans le lot) | `search.max-queue` (30) ; pleine ⇒ **éviction** des plus anciens en attente (`Skipped("evicted")`) | un nouveau lot d'un même `requesterKey` retire ses éléments en attente **non partagés** (`Skipped("superseded")`) — l'élément en cours n'est jamais interrompu |
| `Detail` | FIFO | `detail.max-queue` (50) ; pleine ⇒ refus | aucun |

- Anti-famine : après `search.burst` (3) remplissages recherche consécutifs, un remplissage détail en attente passe.
- Inchangés : single-flight par taxon (un ticket partagé garde le lot le plus récent et la réunion des `requesterKey`), disjoncteur commun (GBIF est commun), `PacedGbifOccurrenceClient` 350 ms, garde non forcée.
- Paramètres par voie (`fetchTarget`, `fetchPages`, `enabled`) : recherche `top-up-target 20`, `fetch-pages 1` (cible SC-002 : 5 × ~0,5–1 s) ; détail inchangé (2 pages).
- Signature du port (A-1) : `MediaFillPort.request(taxonIds, lane: FillLane)` **sans valeur par défaut** (choix explicite de la voie à chaque appel, vérifié par le compilateur) ; `sealed interface FillLane { data class Search(val requesterKey: String); data object Detail }` dans `application.port.out`. Appelants et implémentations à adapter : `GetObservationsForTaxaUseCase.kt` (l. 55, passe `FillLane.Detail`), le nouveau `GetSearchPreviewsUseCase` (`FillLane.Search`), `MediaFillScheduler`, et le fake de `GetObservationsForTaxaUseCaseTest.kt` (l. 49, implémente la nouvelle signature et `isInFlight`).
- `isInFlight(taxonId)` pour §E. Un taxon retiré (`superseded`/`evicted`) n'a aucune garde écrite : une nouvelle recherche le remet en file.
- Persistance : `RefreshTaxonMediaUseCase` **inchangé** — `observation`, `observation_media`, `dataset_id` (dictionnaire), `species_taxon_id`, `taxon_media_refresh` ; `maxNewObservations = fetchTarget` ; upsert `./ingest gbif` par `gbif_id`. Aucune table ni colonne.
- Configuration (`ObservationEnrichmentProperties`, `application.yml`). **OQ5 acceptée (A-3)** : le disjoncteur et l'intervalle GBIF, communs aux deux voies, passent de `detail` à `media`, **valeurs inchangées** (3 / 60 s / 350 ms) :
  ```yaml
  observation.enrichment:
    media:
      guard-ttl: 30d
      failed-retry-ttl: 1h
      max-observations-per-taxon: 10
      gbif-min-interval: 350ms     # déplacé depuis detail
      breaker-failures: 3          # déplacé depuis detail
      breaker-cooldown: 60s        # déplacé depuis detail
    detail:                        # enabled, top-up-target, top-up-below, wait-budget, max-taxa-per-request, max-queue
      enabled: false
    search:
      enabled: true
      top-up-target: 20
      fetch-pages: 1
      max-queue: 30
      burst: 3
  ```
  `detail.enabled` ne coupe plus que la voie détail. `ObservationApiConfig` lit `media.gbifMinInterval` pour `PacedGbifOccurrenceClient` et `media.breaker*` pour le scheduler. Les anciennes clés `detail.breaker-*`/`detail.gbif-min-interval` sont supprimées (app non déployée, aucune compatibilité de configuration à garder) ; les `application.yml` de test qui les posent sont mis à jour.

### G. Observations humaines seules (FR-013, Q9)

`GbifOccurrenceClientAdapter.fetchObservations` ajoute `basisOfRecord = listOf(SearchingOccurrencesApi.BasisOfRecordSearchOccurrence.HUMAN_OBSERVATION)` : paramètre natif de `searchOccurrence` (SDK 0.3.0, sérialisé en `basisOfRecord=HUMAN_OBSERVATION`), filtre **côté GBIF** — aucun filtre applicatif, aucune page perdue. S'applique à tous les remplissages à la demande (recherche, détail, `./enrich`), qui partagent l'adapter : une seule règle de source d'images. Garde-fou : `Occurrence.basisOfRecord` lu dans le mapping, une occurrence d'un autre type est écartée (défense si GBIF ignore le filtre) ; test MockEngine sur le paramètre envoyé. `./ingest gbif` (Pl@ntNet, `DATASET_KEY`) inchangé.

### H. Architecture (ArchUnit)

- `common` : `LanguagePreference` sans dépendance `org.springframework..` (nouvelle règle dans les tests d'architecture de `common` ou de `server` si `common` n'en a pas).
- `taxon` : le domaine reçoit une `LanguagePreference` déjà construite (le parse reste dans `common`, appelé par `adapter.in.web`) ; nouvelle règle « `adapter.in.web` seul lit l'en-tête » (aucune classe hors `adapter.in.web` n'appelle `fromAcceptLanguage`) ; règle existante « aucun import `observation.(domain|application.workflows|adapter)` » conservée.
- `observation` : `adapter.in.web` → `application.port.in` seulement ; `GetSearchPreviewsUseCase`/`GetTaxaPreviewsUseCase` dans `application.workflows` sans dépendre de `adapter..` ; `MediaFillScheduler` reste seul implémenteur de `MediaFillPort`.
- `quiz`, `feed` : controllers sans import de `taxon` hors `taxon-api`/`common`.

### I. OpenAPI + SDK 0.9.0

`./sdk/scripts/generate.sh` : `api-docs.json` + code régénérés ensemble ; vérifier `TaxaApi.searchTaxons(q, page, size, excludeTaxonIds, includePreview, acceptLanguage?)`, `ObservationsApi.getTaxaPreviews(taxonIds)`, `ObservationsAvailability` généré en un enum par modèle (§Implémentation, écart 3), en-tête optionnel sur feed/quiz. Version `0.9.0` (propriété `releaseVersion` du lot 008). **Aucun tag ni release.**

### J. Docs

`docs/roles-and-permissions.md` (nouvel endpoint, `Accept-Language`), `docs/enrichment.md` (voies, réglages `search.*`, `basisOfRecord`), `docs/modulith.md` (`LanguagePreference` dans `common`, lecture `taxon → observation-api` élargie).

## Fichiers touchés

```text
common/.../types/LanguagePreference.kt            # NOUVEAU
common/.../web/AcceptLanguage.kt                  # NOUVEAU (Vary)
common/.../persistence/FullTextSearch.kt          # + tokensSql (A-4) ; tsQuerySql inchangée
taxon-api/.../port/in/TaxonApi.kt, TaxonDtos.kt   # queries + préférence, KDoc vernacularName
taxon/.../domain/Taxon.kt (displayNameIn), VernacularName.kt
taxon/.../application/port/in/{SearchTaxaQuery,TaxonSearchDtos}.kt   # includePreview, preference, previewStatus
taxon/.../application/port/out/{TaxonSearchCriteria,TaxonMediaPort}.kt
taxon/.../application/workflows/{SearchTaxaUseCase,GetTaxonUseCase,TaxonDtoMappers}.kt
taxon/.../adapter/out/persistence/TaxonPersistenceAdapter.kt          # namesIn, requête §C.2
taxon/.../adapter/out/module/{ObservationMediaAdapter,LocalTaxonApi}.kt
taxon/.../adapter/in/web/api/v1/TaxonController.kt
taxon/src/main/resources/db/changelog/taxon/db.changelog-taxon.yaml  # taxon-8, taxon-9
observation-api/.../port/in/{ObservationApi,ObservationDtos}.kt      # getSearchPreviews, TaxonPreviewDto
observation/.../application/workflows/{GetSearchPreviewsUseCase,GetTaxaPreviewsUseCase}.kt   # NOUVEAUX
observation/.../application/port/out/{MediaFillPort,MediaRefreshStatePort}.kt               # FillLane, isInFlight, findAll
observation/.../application/workflows/GetObservationsForTaxaUseCase.kt                      # request(…, FillLane.Detail) (A-1)
observation/src/test/.../application/workflows/GetObservationsForTaxaUseCaseTest.kt         # fake MediaFillPort : nouvelle signature + isInFlight (A-1)
observation/.../adapter/out/async/MediaFillScheduler.kt                                     # worker à voies
observation/.../adapter/out/persistence/MediaRefreshStateAdapter.kt                          # findAll
observation/.../adapter/out/gbif/GbifOccurrenceClientAdapter.kt                              # basisOfRecord
observation/.../adapter/in/web/{V1ObservationPaths,api/v1/ObservationController}.kt
observation/.../adapter/out/module/LocalObservationApi.kt
observation/.../config/{ObservationEnrichmentProperties,ObservationApiConfig}.kt
quiz-api/.../ (SearchQuizzesQuery, GetQuizDetailQuery)   quiz/.../workflows/{GetQuizDetailUseCase,SearchQuizzesUseCase}.kt, QuizController.kt
feed-api/.../FeedDtos.kt                                 # GetFeedQuery + language: LanguagePreference = DEFAULT (A-2) ; FeedApi.getFeed inchangée
feed/.../ (GetFeedUseCase → SearchQuizzesQuery(language), FeedController.kt)
server/src/main/resources/application.yml                # observation.enrichment.search + breaker/intervalle sous media (A-3)
observation/src/test/resources/application.yml, server/src/test/resources/*.yml  # clés déplacées, si posées (A-3)
server/src/test/.../web/integration/taxon/TaxonSearchTest.kt   # insertTaxon(…, language) / insertVernacular (A-7)
dev/bench-taxon-search.sh                                # NOUVEAU, versionné (A-9)
sdk/ (régénéré, 0.9.0)   docs/*.md
```

## Tests

| Niveau | Fichier | Cas |
|---|---|---|
| Unitaire common | `LanguagePreferenceTest` | q-values, région/écriture ignorées, `*`, `q=0`, illisible ⇒ `[eng]`, vide ⇒ `[eng]`, `nb`/`no`/`nn`, `zh-Hans-CN`, `cmn`, `yue`, `ms`, `he`/`iw`, plafond 3 + `eng`, `und` exclu, jamais d'exception (property test sur chaînes aléatoires) |
| Domaine taxon | `VernacularNameSelectionTest` | langue 1 → 2 → `eng` → `null` ; `preferred` puis alphabétique ; `und` jamais |
| Workflow taxon | `SearchTaxaUseCaseTest` | `includePreview=false` ⇒ port non appelé, `UNAVAILABLE` ; statuts relayés ; port en erreur ⇒ dégradé ; préférence transmise |
| Adapter taxon | `TaxonPersistenceAdapterArrowContractTest` | **`quelicot` ⇒ Coquelicot** ; `pres fleur` ; `papav rho` ; accents ; nom `deu` trouvé seulement avec `deu` ; taxon sans `deu` trouvé par `eng` ; `co` ⇒ début de mot seulement (pas « taco… » au milieu) ; paliers et longueur ; ponctuation ⇒ vide ; exclusion avant pagination ; `und` jamais interrogé ; CJK début de nom |
| Bulk loader | test existant étendu | 3 nouveaux index présents après chargement initial ; `search_vector` rempli |
| Observation | `GetSearchPreviewsUseCaseTest`, `GetTaxaPreviewsUseCaseTest`, `MediaFillSchedulerTest` | cache ⇒ READY ; garde ⇒ UNAVAILABLE sans file ; disjoncteur/refus ⇒ UNAVAILABLE ; file ⇒ PENDING sans attente ; lecture : en vol ⇒ PENDING, inconnu ⇒ UNAVAILABLE, **fake GBIF qui échoue si appelé** ; LIFO, remplacement par `requesterKey`, éviction, anti-famine 3:1, single-flight entre voies, disjoncteur partagé, voie détail coupée n'affecte pas la recherche |
| Adapter GBIF | test MockEngine existant étendu | `basisOfRecord=HUMAN_OBSERVATION` envoyé ; occurrence `PRESERVED_SPECIMEN` écartée |
| ArchUnit | `common`/`taxon`/`observation`/`quiz`/`feed` | §H |
| Common (Testcontainers) | `FullTextSearchTest` (étendu) | `tokensSql` : parité avec les lexèmes stockés (`é`, `ß`, `ł`, apostrophe, tiret, CJK, cyrillique) ; ponctuation seule ⇒ tableau vide (A-4) |
| Observation (non-régression) | `GetObservationsForTaxaUseCaseTest` (fake adapté) | demandes en voie `Detail` ; comportement PLANT-46 inchangé (A-1) |
| Config | test de liaison `ObservationEnrichmentProperties` | `media.gbif-min-interval`, `media.breaker-*` lus ; défauts 350 ms / 3 / 60 s (A-3) |
| Web server | `TaxonSearchTest` étendu, `TaxonGetTest`, `ObservationPreviewsTest` (nouveau), `QuizDetailTest`, `QuizSearchTest`, `FeedTest` étendus | `Accept-Language` `de-DE`/absent/illisible (jamais 400)/`it` ⇒ eng ; même nom sur feed, recherche, détail, `GET /taxons/{id}` ; `previewStatus` ; `includePreview=false` ; GBIF factice lent (3 s) : recherche < 1 s et PENDING, puis READY par la lecture groupée, seconde recherche sans appel GBIF ; GBIF en panne ⇒ 200 puis UNAVAILABLE |
| Web — `Vary` (A-6) | une assertion `Vary: Accept-Language` **par endpoint** | `TaxonController.search` (`TaxonSearchTest`), `TaxonController.getById` (`TaxonGetTest`), `QuizController.search` (`QuizSearchTest`), `QuizController.detail` (`QuizDetailTest`), `FeedController.getFeed` (`FeedTest`) |
| Web — fixture (A-7) | `TaxonSearchTest` | `insertTaxon` écrit `'fra'` en dur (l. 60-68) : paramètre `language` (défaut `fra`) ou helper `insertVernacular(taxonId, language, name, preferred)`, sur le modèle d'`addVernacular` de l'adapter test ; requis pour `de-DE`, `zho`, « sans `deu`, trouvé par `eng` » |
| Web — previews (A-8) | `ObservationPreviewsTest` | `401` anonyme ; `400` pour `?taxonIds=` (vide), `?taxonIds=%20` (blanc) et 21 ids distincts ; `200` pour 21 valeurs dont 2 doublons ; ordre de première apparition ; id inconnu ⇒ `UNAVAILABLE` |
| Non-régression | suite `server` | 008 (exclusion, pagination, `400`/`401`), quiz create, détail PLANT-46 |

## Risques

| Risque | Mitigation |
|---|---|
| p95 > 300 ms (préfixe 2 car., plusieurs langues, `count`) | index partiel espèces ; littéraux SQL ; paliers de repli §C.4 ; mesure gate 4 |
| Ingestion plus lente (colonnes générées) | mesure `./ingest coldp` sur base vide en implement ; index déjà déposés/recréés |
| File en mémoire perdue au redémarrage | statut `UNAVAILABLE`, prochaine recherche remet en file ; documenté |
| Rafales multi-utilisateurs | LIFO + remplacement + éviction ; disjoncteur ; débit GBIF inchangé |
| `basisOfRecord` réduit le stock d'images (espèces rares) | décision Q9 assumée ; `UNAVAILABLE` |
| En-tête Darwin par défaut (iOS) limité aux langues de l'app | le mobile pose l'en-tête explicitement (plan mobile) |
| Paramètre `acceptLanguage` dans les signatures du SDK | optionnel ; le mobile le laisse nul et un plugin le pose |

## Gates

1. `mvn -pl common -am test`, `mvn -pl taxon -am test`, `mvn -pl observation -am test`, `mvn -pl quiz -am test`, `mvn -pl feed -am test` (ArchUnit inclus).
2. `mvn -pl server -am test` (Testcontainers), puis `mvn test` (feature transverse).
3. Liquibase : `update` puis `rollback` des 2 changesets sur base Testcontainers ; drift test `plantaludum_unaccent` vert.
4. **Mesure p95** (§C.4) consignée dans le flow-back : ≤ 300 ms par cas ; mesure SC-002 (≤ 6 s) avec GBIF réel sur 5 taxons froids.
5. SDK 0.9.0 régénéré, `git diff sdk/` cohérent ; aucun tag ni release.
6. Revue du diff + flow-back (008, REF-01, EXP-04) + `analyze` final.

## Open questions (avec recommandation)

| # | Question | Recommandation |
|---|---|---|
| OQ1 | Un mot de 2 caractères au milieu d'un nom (`co` dans « taco ») doit-il être trouvé ? | **Non** (seuil 3, US2.3) : non indexable, bruité ; FTS préfixe pour 2 caractères |
| OQ2 | Tolérance aux fautes par similarité (`coquelicoq`) ? | **Hors lot** ; si voulue plus tard, `word_similarity` sur le même index trigram, en palier 4 |
| OQ3 | `basisOfRecord` sur tous les remplissages (recherche, détail, `./enrich`) ou recherche seule ? | **Tous** (une règle de source d'images, même adapter) |
| OQ4 | Purger les images de spécimens déjà en cache ? | **Non** (pas de colonne `basis_of_record` ; stock actuel venu de Pl@ntNet) |
| OQ5 | Déplacer disjoncteur et intervalle de `detail` vers `media` dans la config ? | **Acceptée** (lead, 2026-12-14) : appliquée en §F, valeurs inchangées |
| OQ6 | Supprimer `idx_taxon_vernacular_name_search_name_fra` (remplacé) ? | **Oui** (taxon-9), rollback le recrée |

## Ordre des chantiers

1. **A1** `common` `LanguagePreference` (+ tests) — indépendant.
2. **A2** taxon : domaine, persistance `namesIn`, `TaxonApi` + controllers ; puis quiz, feed.
3. **C** migrations + requête combinée (+ mesure p95 en local sur la base ingérée).
4. **G** `basisOfRecord` — indépendant, petit.
5. **F** scheduler à voies, puis **D** (`getSearchPreviews`) et **E** (lecture groupée).
6. **I** SDK 0.9.0 ⇒ débloque le mobile ; **J** docs ; gates.

## Note de couplage avec le mobile (M-9)

`includePreview` vaut `true` par défaut côté API, comme le toggle « Photo » côté mobile. Le mobile envoie toujours `includePreview` explicitement (`true` ou `false`) : les deux défauts restent alignés mais ne dépendent pas l'un de l'autre. Tout changement d'un des deux défauts est noté dans le flow-back des deux dépôts.

## Amendements

**2026-12-14 — checklist `checklists/requirements.md`** :
- A-1 : `FillLane` sans défaut ; `GetObservationsForTaxaUseCase` et son fake de test ajoutés (§F, fichiers, tests).
- A-2 : `GetFeedQuery` (`feed-api/FeedDtos.kt`) porte la préférence (§A, fichiers ; spec FR-001).
- A-3 : OQ5 appliquée, disjoncteur et intervalle sous `media` (§F, fichiers, tests).
- A-4 : tokens produits une fois en SQL par `FullTextSearch.tokensSql`, tsquery et `LIKE` assemblés en Kotlin depuis la même liste (§C.2, tests).
- A-5 : table d'équivalences consultée avant `isO3Language` (§A).
- A-6 : assertion `Vary` par endpoint (tests).
- A-7 : fixture `TaxonSearchTest` multilingue (tests, fichiers).
- A-8 : ordre trim → retrait des vides → dédup → borne 1..20, cas `400` figés (§E, tests).
- A-9 : script p95 versionné (§C.4, fichiers).
- A-10 : en-tête de statut.

## Implémentation (flow-back du 2026-12-14)

Écarts entre le plan et le code, tous repris ci-dessus ou dans la spec quand ils changent un comportement :

1. **`eng` au rang demandé** (§A) : FR-003 (« première langue demandée ») prime sur « terminés par `eng` ». `en, fr` ⇒ `[eng, fra]`.
2. **Parse de l'en-tête élément par élément** : `Locale.LanguageRange.parse` ajoute des alias IANA (`nn` ⇒ `no-nyn`), qui donnaient du bokmål à un lecteur nynorsk. Seule la première plage de chaque élément est gardée, puis triée par qualité.
3. **`ObservationsAvailability` non partagé dans le SDK** (§D/§I) : springdoc ignore `enumAsRef` sur la propriété ; le poser sur l'enum renommerait `QuizDetailSpeciesDtoOut.ObservationsStatus`, que le mobile référence. Le SDK a donc `TaxonSearchDtoOut.PreviewStatus`, `TaxonPreviewDtoOut.PreviewStatus` et `QuizDetailSpeciesDtoOut.ObservationsStatus`, mêmes valeurs.
4. **Page vide** : `SearchTaxaUseCase` appelle quand même `searchPreviews` (avec `includePreview=true`), et `GetSearchPreviewsUseCase` appelle `request` même sans rien à remplir, pour que les remplissages du terme abandonné cèdent la place (FR-011).
5. **Lecture groupée** : la file est lue avant le cache, pour qu'un remplissage qui finit entre les deux lectures donne `PENDING` et non `UNAVAILABLE` définitif.
6. **Garde-fou `basisOfRecord`** : une occurrence sans `basisOfRecord` est gardée ; seul un autre type est écarté.
7. **Tests existants modifiés par le changement de comportement** : sans `Accept-Language` le nom servi est anglais (tests web et adapter passent `fr`), le tri suit la qualité puis la longueur du nom, `%`/`_` ne sont plus des caractères littéraux (séparateurs), et `QuizContractDriftTest` accepte l'en-tête optionnel du détail.
8. **Tests serveur** : `server/src/test/resources/application.yml` coupe `search.enabled`, pour qu'aucun test n'appelle le vrai GBIF ; les tests qui le stubbent l'activent.
9. **Fichiers hors liste** : `GetTaxaPreviewsPort.kt`, `PreviewImages.kt` (sélection partagée), `VaryAssertions.kt`.
10. **Ordre** : T528 joué après T535, car la mesure fait varier `includePreview`.

### Mesures

- **SC-001** (`dev/bench-taxon-search.sh`, copie de la base de dev migrée, 494 095 taxa, 406 467 espèces, 586 923 noms, 1 710 MB ; 200 requêtes par cas, page de 20, GBIF remplacé par un stub) : **pire p95 236 ms** (`co`/fr, ≈ 23 800 résultats), 0 cas sur 80 au-dessus de 300 ms. Aucun palier de repli §C.4. `EXPLAIN` : 1re exécution au plus 295 ms, 2de au plus 210 ms (cache non vidé avant la mesure).
- **SC-002** (GBIF réel, page de 5) : `fritillaria`, 5 espèces jamais demandées, toutes finales **2,5 s** après la réponse ; `pinguicula` 4 en 2,8 s, `gentiana` 4 en 2,2 s, `soldanella` 3 en 1,4 s. 0 remplissage en échec.
- **Ingestion** (`./ingest coldp` sur base vide) : 66 s avec et sans `taxon-8`/`taxon-9` ; `taxon` 180 → 213 MB, `taxon_vernacular_name` 85 → 161 MB (index compris).
- **Migration** d'une base de la taille du dev : environ 2 min.

La base de dev elle-même n'a **pas** été migrée : `mvn -N liquibase:update` reste à lancer avant d'y démarrer cette version.

