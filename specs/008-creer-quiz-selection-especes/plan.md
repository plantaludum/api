# Implementation Plan: 008-creer-quiz-selection-especes — Tranche API « Rechercher des taxons » + plafond `MAX_SPECIES`

**Branch**: `feat/008-creer-quiz-selection-especes` (à créer en implement, depuis `main`) | **Date**: 2026-12-12 | **Statut**: **Approved (review utilisateur 2026-12-12, décisions t2/t6/t8 verrouillées)** | **Spec**: [spec.md](./spec.md) (Approved 2026-12-12) | **Miroir**: `mobile/specs/008-creer-quiz-selection-especes/plan.md`

**Input**: `spec.md` + décisions Q1..Q8 du 2026-12-12 (PLANT-35 ; PLANT-63 est purement mobile).

## Summary

Deux changements serveur, **aucune migration** :

1. **Nouvelle lecture** `GET /api/v1/taxons/search` dans le contexte `taxon` : `q` (≥ 2), `page`/`size`, **`excludeTaxonIds`** ; matching nom canonique + vernaculaire préféré FR (ILIKE + `plantaludum_unaccent`), tri canonique asc, `PagedResult<TaxonSearchDtoOut>` avec ≤ 3 `MediaDtoOut` du **cache** observation (nouveau port cache-seul d'`observation-api`, aucun GBIF).
2. **Plafond** `MAX_SPECIES = 10` au domaine `quiz` (complément de `MIN_SPECIES`), `400` documenté et testé — **évolution du contrat épinglé par 007**.

Puis régénération OpenAPI + SDK **0.7.0** (consommé par `includeBuild`, **aucune release GitHub**).

## Technical Context

**Language/Version**: Kotlin 2.3.21 / Java 21, Spring Boot 4, Maven multi-modules, Arrow (`Either`/`Raise`).
**Storage**: PostgreSQL ; tables `taxon`, `taxon_vernacular_name` (existantes) ; fonction `plantaludum_unaccent(text)` existante (changeset `quiz-4`, drift test).
**Testing**: JUnit + AssertK ; adapter `TaxonPersistenceAdapterArrowContractTest` (motif Testcontainers) ; web `server` (`BaseWebTest`, `QuizSearchTest`) ; ArchUnit `DependencyRuleTests` par module.
**Constraints**: aucune exception dans workflows/domaine ; pas d'import d'implémentation inter-modules ; Docker requis pour les tests d'adapter/web.
**Scale/Scope**: ~12 fichiers de production, ~6 de test, 3 de doc/spec.

## Constitution / AGENTS.md Check

| Gate | Statut |
|---|---|
| Chaîne Spec Kit | PASS — specify + clarify intégrés ; plan écrit ; checklist, tasks, analyze à suivre |
| Frontières de modules | PASS **avec décision explicite** — `taxon → observation-api` : arête Maven **préexistante** (`taxon/pom.xml`, `ObservationIngestionAdapter`) ; ajout d'un **port in cache-seul** côté `observation-api` consommé par un port out `TaxonMediaPort` de `taxon` ; aucun import de `observation` |
| Couches hexagonales | PASS — voir §Design ; web → port in → workflow → port out → adapter |
| Liquibase | PASS — aucun changeSet (voir §Perf : pas d'index, ~40 lignes) |
| Contrat OpenAPI + SDK | PASS — régénérés ensemble, 0.7.0 |
| Permissions | PASS — `authenticated()` hérité, aucune ligne `SecurityConfig` |
| Tests | PASS — §Tests, §Gates |

## Décision : mécanisme d'exclusion (Q8)

**Retenu : paramètre serveur `excludeTaxonIds`** (liste répétée), appliqué en SQL (`AND t.id NOT IN (:excluded)`) **avant** `LIMIT/OFFSET` et `COUNT`.

| Option | Verdict |
|---|---|
| Filtrage local mobile | **Écarté** — pages de 5 incomplètes (jusqu'à 0 résultat visible sur une page non vide), `totalElements`/`hasMore` faux, load-more trompeur |
| `excludeTaxonIds` GET (retenu) | pagination et total exacts ; au plus 9 ids (le brouillon max 10 — à 10 l'entrée est bloquée) ⇒ URL courte ; stateless |
| `POST /taxons/search` avec corps | Écarté — lecture non idempotente en apparence, hors motif quiz search, cache HTTP impossible |
| État serveur (brouillon) | Écarté — aucun brouillon serveur, YAGNI |

Contrat : `excludeTaxonIds` ⇒ ≤ 10 valeurs (`> MAX_SPECIES` ⇒ `400`), valeurs non numériques ⇒ `400`, ids inconnus ignorés, liste vide ou absente ≡ pas d'exclusion. `totalElements` = total **après** exclusion.

## Couverture des FR

| FR | Comment | § |
|---|---|---|
| FR-001 endpoint, `excludeTaxonIds` | `TaxonController.searchTaxa`, `SearchTaxaQuery`, workflow | A, B, C |
| FR-002 matching | `TaxonPersistenceAdapter.search` (ILIKE unaccent) | D |
| FR-003 DTO + media ≤ 3 | `TaxonSearchDtoOut`, `TaxonMediaPort`, `GetCachedImagesForTaxaQuery` | A, E |
| FR-004 tests | `TaxonSearchTest` + unitaires + adapter | Tests |
| FR-005 SDK | régénération 0.7.0 | G |
| FR-006 architecture | ports, ArchUnit, `docs/modulith.md` | E, F |
| FR-007 docs | `docs/roles-and-permissions.md` | H |
| FR-008 invariants | non-régression `QuizCreateTest` + tests existants | Tests |
| FR-009 plafond | `Quiz.kt`, `QuizCreateTest` étendu | I |

## Fichiers touchés

```text
# taxon-api
taxon-api/.../port/in/TaxonDtos.kt              # + TaxonSearchDtoOut seul (DTO du contrat web) ; TaxonApi NON modifiée (t8=A)
taxon/.../application/port/in/{SearchTaxaPort,SearchTaxaQuery}.kt  # NOUVEAU, internes au contexte (Query, TaxaSearchedEvent, MAX_EXCLUDED)
# observation-api
observation-api/.../port/in/ObservationDtos.kt # + GetCachedImagesForTaxaQuery, CachedImagesRetrievedEvent
observation-api/.../port/in/ObservationApi.kt  # + getCachedImagesForTaxa (cache seul, batch)
# observation (implémentation du nouveau port)
observation/.../application/workflows/GetCachedImagesForTaxaUseCase.kt   # NOUVEAU
observation/.../adapter/out/module/LocalObservationApi.kt (ou équivalent) # + délégation
observation/.../adapter/out/persistence/*                                  # requête « ≤ N médias réutilisables par taxon » (réutilise la règle de choix du détail)
# taxon
taxon/.../application/port/out/FindTaxonPort.kt           # + search(criteria): PagedResult<Taxon>
taxon/.../application/port/out/TaxonSearchCriteria.kt     # NOUVEAU (term, excludedIds, PageQuery)
taxon/.../application/port/out/TaxonMediaPort.kt          # NOUVEAU (cache-seul)
taxon/.../application/workflows/SearchTaxaUseCase.kt      # NOUVEAU
taxon/.../adapter/out/persistence/{TaxonRepository,TaxonPersistenceAdapter}.kt  # requête native paginée
taxon/.../adapter/out/module/ObservationMediaAdapter.kt   # NOUVEAU (ModuleApiRegistry.require(ObservationApi))
taxon/.../adapter/in/web/V1TaxonPaths.kt + api/v1/TaxonController.kt             # GET /search
taxon/.../config/*                                         # câblage
# quiz
quiz/.../domain/Quiz.kt                                    # + MAX_SPECIES = 10, ensure max
# tests
taxon/src/test/.../application/workflows/SearchTaxaUseCaseTest.kt                 # NOUVEAU
taxon/src/test/.../adapter/out/persistence/TaxonPersistenceAdapterArrowContractTest.kt  # + search
taxon/src/test/.../arch/DependencyRuleTests.kt             # renforcé
observation/src/test/...                                   # use case + adapter du nouveau port
quiz/src/test/...                                          # CreateQuizUseCaseTest (+ max), domaine
server/src/test/.../web/integration/taxon/TaxonSearchTest.kt   # NOUVEAU
server/src/test/.../web/integration/quiz/QuizCreateTest.kt     # ÉTENDU (cas 3 bis : 10 ⇒ 201, 11 ⇒ 400)
# docs / contrat
docs/roles-and-permissions.md ; docs/modulith.md
sdk/specs/api-docs.json + code généré (régénérés) ; version SDK 0.7.0
specs/007-creer-quiz/{spec,plan}.md  # notes croisées (plafond)
```

> Les noms exacts de fichiers d'`observation` (adapter module, persistance) sont relevés par lecture (Serena) à l'étape 1 de l'implement, sans décision d'architecture associée — le motif de `getPreviewImagesForTaxa` est le gabarit : même requête, `perTaxon = 3` au lieu de 1, même règle « média réutilisable ».

## Design

### A. Contrats `taxon-api` (FR-001, FR-003)

- (port in interne `taxon`, t8=A) `SearchTaxaQuery(term: String, excludedTaxonIds: Set<Long>, page: PageQuery) : Query` ; `TaxaSearchedEvent(result: PagedResult<TaxonSearchDtoOut>) : AppEvent`.
- `TaxonSearchDtoOut(id, scientificName, scientificNameFull, vernacularName?, classification: ClassificationDtoOut, media: List<MediaDtoOut>)` — schéma OpenAPI annoté (`@Schema`), `vernacularName` nullable documenté.
- Erreurs : validation du terme (`trim`, ≥ 2) et de `excludedTaxonIds` (≤ `MAX_SPECIES`) dans le workflow via `Raise<ValidationErrors>` → `ValidationApplicationError` (⇒ 400), motif `SearchQuizzesUseCase`.
- **Décision t8=A (utilisateur, 2026-12-12) : `TaxonApi` n'est PAS étendue.** La recherche reste un port in **interne au contexte `taxon`** (`SearchTaxaPort`), exposé par le web seul (`TaxonController`) ; `taxon-api` ne porte que les DTO nécessaires au contrat web (`TaxonSearchDtoOut`). L'extension de `TaxonApi` restera facile plus tard si un autre module devient consommateur.

### B. Workflow `SearchTaxaUseCase` (couche application)

1. Valider `term` (trim, ≥ 2) et `excludedTaxonIds` (≤ 10) — `either {}` + `zipOrAccumulate`.
2. `FindTaxonPort.search(TaxonSearchCriteria(term, excluded, page))` → `PagedResult<Taxon>`.
3. `TaxonMediaPort.cachedImagesFor(ids, perTaxon = 3)` — **un seul appel batch** ; une erreur du port média **dégrade** en `media = []` (log), jamais en 5xx : la recherche reste utile sans photos (décision de plan, verrouillée : cohérent avec « état de données, pas défaut de contrat »).
4. Mapper vers `TaxonSearchDtoOut` (réutiliser le mapper de `TaxonDtoOut`, y compris `ClassificationDtoOut`). Aucune exception ; `Either<ApplicationError, TaxaSearchedEvent>`.

### C. Adapter web (FR-001)

`V1TaxonPaths.SEARCH = "$BASE/search"` ; `GET /api/v1/taxons/search` — `@RequestParam q` (obligatoire), `page`/`size` (défauts/clamp du `PageQuery`, motif `QuizController.search`), `@RequestParam(required = false) excludeTaxonIds: List<Long>?` ; `operationId = searchTaxons` ; réponses OpenAPI 200 (`PagedResult` **annoncé** : `@Schema` explicite — leçon EXP-01), 400, 401. **Aucune annotation `@PreAuthorize`** ; **aucune** ligne `SecurityConfig` (anonyme ⇒ 401 par `/api/**`). L'ordre des routes : `/search` ne doit pas être capturé par `/{id}` (path littéral prioritaire en Spring — test dédié).

### D. Persistance (FR-002) — pas de migration

Requête native paginée dans `TaxonRepository`/`TaxonPersistenceAdapter` :

```sql
SELECT DISTINCT t.* FROM taxon t
LEFT JOIN taxon_vernacular_name v ON v.taxon_id = t.id AND v.language = 'fr' AND v.preferred
WHERE (plantaludum_unaccent(lower(t.scientific_name_canonical)) LIKE :pattern
    OR plantaludum_unaccent(lower(v.name)) LIKE :pattern)
  AND t.id NOT IN (:excluded)       -- omis si vide
ORDER BY lower(t.scientific_name_canonical), t.id   -- tri canonique asc, départage stable
LIMIT :size OFFSET :offset
```

- `pattern = %<terme échappé>%` : **échapper `%`, `_`, `\`** (précédent `FullTextSearch` : les jokers LIKE restent inertes) — test dédié.
- `COUNT` jumelé avec le même filtre (même WHERE) ; `totalElements` après exclusion.
- Pas d'index (≈ 40 lignes, constitution FR-002) ; seuil de ré-examen documenté : > ~10 000 taxons ⇒ lot dédié (trigram/FTS).
- Les noms de colonnes sont relevés sur `TaxonEntity` (Serena) à l'étape 1 de l'implement, avant écriture du SQL.

### E. Médias cache-seul (Q3=A, FR-003/FR-006)

- Nouveau port in **`observation-api`** `getCachedImagesForTaxa(GetCachedImagesForTaxaQuery(taxonIds, perTaxon = 3))` → `Map<Long, List<MediaDtoOut>>` ; implémentation `observation` : même règle de média « réutilisable » et même ordre que `getObservationsForTaxa` (pinned vide, **cache par id asc**, ≤ 3) **sans** read-through ni écriture (contrat KDoc explicite : « jamais GBIF »).
- Port out `TaxonMediaPort` (taxon, `application.port.out`) + `ObservationMediaAdapter` (`adapter.out.module`, `ModuleApiRegistry.require(ObservationApi::class)` — motif exact de `ObservationIngestionAdapter`). Traduction `MediaDtoOut` du contrat (déjà utilisé tel quel par `quiz-api`).
- **Pourquoi pas `getObservationsForTaxa`** : peut écrire le cache et appeler GBIF (backfill) — interdit en requête interactive ; **pourquoi pas `getPreviewImagesForTaxa`** : 1 image/taxon seulement.

### F. Architecture (ArchUnit, FR-006)

- `taxon/arch/DependencyRuleTests` : l'adapter `ObservationMediaAdapter` ne dépend que de `observation-api` ; `application.workflows` ne dépend d'aucun adapter ; renforcer : **aucune classe `taxon` n'importe `org.plantaludum.base.observation.(domain|application.workflows|adapter)`** (sinon règle déjà couverte — vérifier).
- `observation/arch` : nouveau use case dans `application.workflows`, conforme aux règles existantes.
- `docs/modulith.md` : mention de la lecture cache-seul `taxon → observation-api`.

### G. OpenAPI + SDK 0.7.0 (FR-005)

Régénération `sdk/specs/api-docs.json` et code généré **ensemble** (`./sdk/scripts/…` du dépôt — commande exacte à lire dans `sdk/README.md` à l'implement) ; vérifier : `TaxaApi.searchTaxons(q, page, size, excludeTaxonIds)`, `PagedResultTaxonSearchDtoOut` (enveloppe annoncée), `CreateQuizDtoIn.species` avec la contrainte `maxItems` si exprimée. Version `0.7.0` dans le projet SDK. **Aucun tag ni release GitHub** (décision utilisateur : app non déployée) ; le mobile consomme via `includeBuild("../api/sdk")`.

### H. Docs (FR-007)

`docs/roles-and-permissions.md` : section `GET /api/v1/taxons/search` (authentifié, 401 anonyme, 400, matching, `excludeTaxonIds`, `media` ≤ 3 du cache, page vide jamais 404) + mise à jour de « Creating a quiz » (4..10 espèces, 400 au-delà).

### I. Plafond `MAX_SPECIES = 10` (FR-009, Q6=B)

`Quiz.kt` : `internal const val MAX_SPECIES = 10` ; `newQuizData` : second `ensure(species.size <= MAX_SPECIES)` avec message « A quiz must cover at most $MAX_SPECIES species, got N ». Le `400` existant (`ValidationApplicationError` de `CreateQuizUseCase`) s'applique sans nouveau code. **Décision t2=A (utilisateur, 2026-12-12) : le plafond s'applique à la création ET à la relecture** (un seul site, `newQuizData`, symétrique de `MIN_SPECIES`). Conséquence : `newQuizData` est aussi appelé par `QuizPersistenceAdapter` (l. ~358/387) — un quiz persisté > 10 espèces échouerait à la relecture. **Étape 0 explicite, avant toute implémentation** : vérification de données `SELECT quiz_id, count(*) FROM quiz_species GROUP BY 1 HAVING count(*) > 10` (DEV ; seeders : max 10, éditorial : 4 ⇒ **attendu : 0 ligne**). Si la requête ressort des lignes, l'implémentation **s'arrête** et la question est remontée à l'utilisateur (aucune bascule silencieuse vers une vérification création-seule). Documenter KDoc : pourquoi 10 (décision produit 2026-12-12, aligné sur le seeder démo).

## Tests

| Niveau | Fichier | Cas |
|---|---|---|
| Domaine/workflow quiz | `CreateQuizUseCaseTest` (+ test domaine `Quiz`) | 10 espèces OK ; 11 ⇒ `ValidationErrors` (« at most 10 ») ; 4 OK ; 3 ⇒ min inchangé |
| Web quiz | `QuizCreateTest` **étendu** | cas 3 bis : 10 ⇒ `201` ; 11 ⇒ `400` message « at most 10 species » ; reste inchangé (non-régression FR-008) |
| Workflow taxon | `SearchTaxaUseCaseTest` | terme < 2 / blanc ⇒ validation ; > 10 `excluded` ⇒ validation ; page vide ; média ≤ 3 jointure par id ; **port média en erreur ⇒ résultats sans media** ; ordre conservé |
| Adapter persistance | `TaxonPersistenceAdapterArrowContractTest` (+ search) | canonique / vernaculaire préféré FR (non préféré et autre langue **non** matchés) ; accents + casse ; substring ; échappement `%` `_` ; exclusion avant pagination (page 0 = 5 hors exclus, `totalElements` après exclusion) ; tri canonique asc stable ; `OFFSET` |
| Observation | tests du nouveau use case/adapter | ≤ 3 par taxon, cache seul (**aucun appel au port GBIF** : fake GBIF qui échoue si invoqué), taxon sans média absent ; média non réutilisable écarté |
| ArchUnit | `taxon`, `observation` | renforcés (§F) |
| Web server | `TaxonSearchTest` (motif `QuizSearchTest`) | (a) scientifique ; (b) vernaculaire FR ; (c) accents/casse « PAQUERETTE » ; (d) 400 q vide / 1 car. / `excludeTaxonIds` non numérique / > 10 ; (e) 401 anonyme ; (f) pagination `size=5`, clamp, `totalPages` ; (g) `media` ≤ 3 (taxon avec ≥ 4 médias ⇒ 3 ; 1 média ⇒ 1 ; aucun ⇒ `[]`) ; (h) terme inconnu ⇒ 200 page vide ; (i) tri stable ; **(j) exclusion** : `excludeTaxonIds=a,b` retire a,b, remplit la page de 5 avec les suivants, `totalElements` correct ; (k) `/taxons/search` non capturé par `/{id}` ; (l) GBIF jamais appelé (fake GBIF sans interaction) |
| Non-régression | suite `server` | `GET /taxons/{id}`, `POST /taxons` (admin), quiz detail/search/feed inchangés |

Taxons de test enregistrés via `POST /taxons` admin, vernaculaire fourni ; médias du cache posés via le chemin d'ingest/fixture existant des tests observation (comme `QuizDetailTest`).

## Risques

| Risque | Mitigation |
|---|---|
| `MAX_SPECIES` dans `newQuizData` rend illisible un quiz existant > 10 | étape 0 : vérification de données (§I) — attendu 0 quiz > 10 ; sinon arrêt et remontée à l'utilisateur |
| Contrat 007 « aucun maximum » levé : consommateurs du SDK 0.6.0 non plafonnés | mobile non déployé ; note de flow-back 007 ; `QuizCreateTest` étendu |
| Faux positifs LIKE (jokers) | échappement + test |
| `excludeTaxonIds` long / mal formé | bornage ≤ 10, 400 documenté |
| Cartes sans photos (cache froid) | `media: []` assumé ; pré-chauffage `./enrich`/ingest hors lot |
| Arête `taxon → observation` perçue comme nouvelle | déjà présente ; ArchUnit + `modulith.md` |
| Seeders DEV : vernaculaire FR best-effort ⇒ recherches vernaculaires non déterministes en DEV manuel | tests déterministes via POST admin |
| Le port média en échec masque un problème | log WARN + test ; dégradation silencieuse côté client uniquement |

## Étape 0 (préalable à toute implémentation)

Vérification de données §I : **0 quiz avec plus de 10 espèces en base** (DEV). Résultat consigné dans le flow-back avant d'ouvrir la branche d'implémentation.

## Gates

0. Étape 0 passée (0 ligne).
1. `mvn -pl taxon -am test`, `mvn -pl observation -am test`, `mvn -pl quiz -am test` (incl. ArchUnit).
2. `mvn -pl server -am test` (Testcontainers : `TaxonSearchTest`, `QuizCreateTest` étendu, non-régression).
3. Régénération SDK ; `git diff` du seul `sdk/` cohérent avec le contrat ; build du SDK OK.
4. Gate de données §I (0 quiz > 10 espèces).
5. Aucune migration Liquibase, aucune ligne `SecurityConfig`, aucun tag/release.

## Addendum — revue d'implémentation (utilisateur, 2026-12-12) — statut Approved maintenu

- §A/§B/§E : `SearchTaxaUseCase` demande `cachedImagesFor(ids, perTaxon = 1)` et expose `previewMedia` (première image de la sélection du détail) au lieu d'une liste ≤ 3. `GetCachedImagesForTaxaQuery` (contrat `observation-api`) garde son paramètre `perTaxon` ; le port reste cache-seul.
- §Tests : `SearchTaxaUseCaseTest` (première image, `null` sans média, appel batch avec `perTaxon = 1`), `TaxonSearchTest` (g) « un `previewMedia` par taxon, `null` sans cache, plus de champ `media` ».
- §G : SDK régénéré, version 0.7.0 conservée, aucune release ni tag.
- La modal de confirmation de suppression est mobile seulement.
