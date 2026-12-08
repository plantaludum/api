# Implementation Plan: EXP-02A — Tranche API « Recherche par titre : FTS natif PostgreSQL »

**Branch**: `feat/exp-02a-rechercher-quiz` | **Date**: 2026-12-01 (amendé 2026-12-02 — remplacement FTS) | **Spec**: [spec.md](./spec.md)

**Input**: Feature specification from `specs/EXP-02A-rechercher-quiz/spec.md`

**Note**: tranche `api` de la feature EXP-02A, **sans changement de contrat** (Q1=B côté mobile). Le mobile consomme le paramètre `name` déjà exposé par le SDK **0.2.0** ; **aucune** régénération/publication SDK n'est requise. Cette tranche est **indépendante du mobile** et le remplace le draft obsolète du kickoff (« paramètre `query` + taxon-api + SDK 0.3.0 », annulé par Q1=B).

**Correctifs post-revue (2026-12-01, implémentés — T100+)** : l'utilisateur a demandé « Utiliser unaccent dans la recherche ». Détail au **§Design E** (extension `unaccent` + wrapper IMMUTABLE + réalignement index/prédicat sur `plantaludum_unaccent(upper(name))` + pré-requête SQL brute ; changeSets additifs consolidés `quiz-3..5`, contrat HTTP inchangé). Les §A–D ci-dessous décrivent l'état **implémenté** (échappement, `pg_trgm`, index `upper(name)`, EXPLAIN 200k, preuves) — ils ne sont pas à rejouer.

**Remplacement par le FTS natif (2026-12-02, décision user — T140+, IMPLÉMENTÉ)** : « Utilise le FTS natif de PostgreSQL… on aura de meilleurs résultats… Ne pas choisir de langue. » → recherche **par mots** (ET strict, préfixes, config `simple`), ordre **pertinence**, `unaccent` conservé, **`pg_trgm`/trigram quittent le changelog**. Détail au **§Design F** (changelog reconsolidé, branche SQL native, tests, EXPLAIN). Critère d'acceptation user : **« pres fleur » DOIT retourner « Les fleurs des prés »**. Contrat HTTP toujours inchangé.

## Summary

`GET /api/v1/quizzes/search` filtre déjà par titre via `name` (sous-chaîne insensible à la casse), mais (1) les jokers `%`/`_` saisis sont interpolés tels quels dans le motif `LIKE` — ils agissent donc comme des jokers SQL au lieu d'être du texte littéral — et (2) la colonne `quiz.name` n'a **aucun index** exploitable pour un motif `%terme%`. Cette tranche corrige la dette (échappement des jokers dans l'adapter) et installe le support indexé demandé par la note utilisateur : extension **`pg_trgm`** + index **GIN trigram** sur l'expression de titre, **sémantique de correspondance inchangée** (pas de `tsvector`, qui changerait la sémantique en mots/stemming). Deux changeSets Liquibase additifs, idempotents, avec rollback documenté (index **avant** extension), appliqués par la commande de migration existante (`mvn -N liquibase:update`), jamais au boot. L'OpenAPI (`sdk/specs/api-docs.json`) et l'arbre `sdk/src` restent **intacts** : aucun changement de contrat, aucune régénération.

## Technical Context

**Language/Version**: Kotlin 2.3.21 / Java 21, Spring Boot 4, Maven multi-modules.

**Primary Dependencies**: Spring Data JDBC (Criteria → rendu `UPPER(name) LIKE UPPER(?)` pour `ignoreCase`, vérifié), Liquibase (changelog `quiz/src/main/resources/db/changelog/quiz/db.changelog-quiz.yaml`), PostgreSQL 17 (dev `docker-compose` ; Testcontainers pour les tests).

**Storage**: PostgreSQL ; **aucune migration de données** — deux changeSets additifs (extension + index) ; aucune ligne modifiée.

**Testing**: `QuizPersistenceAdapterArrowContractTest` (Testcontainers, applique le changelog quiz au conteneur → couvre implicitement la création d'extension), `QuizSearchControllerTest`, `SearchQuizzesUseCaseTest` (doivent rester verts sans modification d'assertions).

**Target Platform**: serveur API (Linux) ; la base de production doit autoriser `CREATE EXTENSION pg_trgm` (extension de confiance depuis PostgreSQL 13).

**Project Type**: web-service (module `quiz` de la racine `api/`).

**Performance Goals**: filtrage par titre indexé quand le volume le justifie ; aucune dégradation de latence de `search` ; le comportement à petit volume (parcours séquentiel choisi par le planner) est **normal et documenté**, pas un échec.

**Constraints**: contrat inchangé (aucune régénération SDK) ; sémantique `name` inchangée (sous-chaîne, casse ignorée) ; migrations **jamais au boot** (commande `mvn -N liquibase:update`) ; rollback sans `CASCADE` ; aucun autre module touché (l'échappement vit dans `adapter.out.persistence`).

**Scale/Scope**: module `quiz` uniquement : 2 changeSets, 1 helper privé, ~4 tests. Volume actuel du catalogue : petit (MVP) — l'index est un investissement, pas un correctif de latence immédiat.

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Gate | Statut |
|---|---|
| I. Sources normatives ; priorité constitution → spec → plan → tâches → code | PASS — l'échappement (comportement changé) est consigné en spec FR-002 pour éviter toute dérive silencieuse |
| II. Chaîne Spec Kit (specify → clarify → plan → checklist → tasks → analyze → implement) | PASS — clarify résolu (Q1=B) ; plan + tasks produits ; `implement` non lancé |
| III. `analyze` = cohérence des artefacts | PASS — les preuves restent tests + revue de diff + flow-back |
| IV. Flow-back obligatoire | PASS — décision EXPLAIN/plan générique et éventuel repli privilèges consignés à l'implémentation |
| V. Mémoire et pilotage, ID produit stable, aucun secret | PASS — `EXP-02A` réutilisé ; aucun secret dans `specs/` |
| VI. Périmètre MVP | PASS — aucune gamification/classement/FSRS ; optimisation de lecture seule |
| Frontières de modules (pas de dépendance d'implémentation inter-contextes) | PASS — tout reste dans `quiz` ; aucune jointure vers `taxon` (Q1=B : recherche titre seul) |
| Couches (`adapter.out.persistence` pour le motif `LIKE`) | PASS — l'échappement vit dans l'adapter, seul lieu de construction du motif |
| Persistance : Liquibase + rollback documenté, **pas d'exécution au boot** | PASS — changeSets additifs avec rollback ; commande existante `mvn -N liquibase:update` |
| Contrats OpenAPI et SDK régénérés **quand le contrat change** | PASS — le contrat ne change pas : aucune régénération ; `sdk/` prouvé intact (SC-004) |
| Tests : unitaires, intégration, ArchUnit ; gates ciblées puis `mvn test` | PASS — voir §Gates |

**Re-check après Phase 1** : à effectuer à l'implémentation ; aucun gate ne doit régresser.

## Project Structure

### Documentation (this feature)

```text
specs/EXP-02A-rechercher-quiz/
├── spec.md                     # cette spec (tranche sans contrat)
├── plan.md                     # ce fichier
├── checklists/requirements.md  # cochée après clarify
└── tasks.md                    # /speckit.tasks — tag [api]
```

### Source Code (repository root)

```text
quiz/src/main/resources/db/changelog/quiz/db.changelog-quiz.yaml          # quiz-3..5 (extensions, wrapper, index)
quiz/src/main/kotlin/org/plantaludum/base/quiz/adapter/out/persistence/QuizPersistenceAdapter.kt   # escapeLike
quiz/src/test/kotlin/org/plantaludum/base/quiz/adapter/out/persistence/QuizPersistenceAdapterArrowContractTest.kt

docs/liquibase-notes.md                                                   # repli privilèges + procédure (addition)
sdk/                                                                      # INTACT — aucune régénération (preuve SC-004)
```

**Structure Decision**: tout reste dans le module `quiz` existant ; aucun nouveau module, aucun nouveau package. Le SQL d'extension est un changeSet `sql` (pas de tag Liquibase dédié pour `CREATE EXTENSION` en version communautaire), le index GIN utilise un `sql` brut pour porter l'expression `upper(name) gin_trgm_ops` que `createIndex` XML ne décrit pas proprement.

## Design

### A. Échappement des jokers `%`/`_` (correctif de dette — premier livrable)

1. `QuizPersistenceAdapter.buildCriteria` : `criteria.name?.let { predicates += where("name").like("%${escapeLike(it)}%").ignoreCase(true) }`.
2. `escapeLike(term)` : `\` → `\\`, puis `%` → `\%`, `_` → `\_`. L'échappement `LIKE` **par défaut** de PostgreSQL (barre oblique inverse) s'applique au paramètre lié : aucune clause `ESCAPE`, aucun SQL brut, le Criteria reste tel quel.
3. L'échappement vit dans l'adapter : contrôleur, use case, `QuizSearchCriteria` et contrat inchangés. Le mobile envoie le terme brut (encodage HTTP standard).
4. **Comportement changé assumé** (spec FR-002 + Assumptions) : avant, `%`/`_` agissaient comme des jokers — défaut jamais spécifié ; après, ils sont littéraux. Un terme sans caractère spécial donne les mêmes résultats qu'avant : c'est ce que prouvent les tests existants laissés verts sans modification.
5. Tests (`QuizPersistenceAdapterArrowContractTest`) : littéral `%` (quiz « 100% fleurs »), littéral `_`, `\` sans erreur SQL, sémantique casse/sous-chaîne conservée.

### B. Extension `pg_trgm` + index GIN trigram (changeSets additifs)

1. **ChangeSet `quiz-3-pg-trgm-extension`** :
   ```yaml
   - changeSet:
       id: quiz-3-pg-trgm-extension
       author: celestin.besson
       changes:
         - sql:
             sql: CREATE EXTENSION IF NOT EXISTS pg_trgm;
       rollback:
         - sql:
             sql: DROP EXTENSION IF EXISTS pg_trgm;
   ```
2. **ChangeSet `quiz-4-quiz-name-trgm-index`** (postérieur — l'index dépend de l'opclass fournie par l'extension) :
   ```yaml
   - changeSet:
       id: quiz-4-quiz-name-trgm-index
       author: celestin.besson
       changes:
         - sql:
             sql: CREATE INDEX IF NOT EXISTS idx_quiz_name_trgm ON quiz USING gin (upper(name) gin_trgm_ops);
       rollback:
         - sql:
             sql: DROP INDEX IF EXISTS idx_quiz_name_trgm;
   ```
3. **Pourquoi un `sql` brut et non `createIndex` XML** : l'index porte sur une **expression** (`upper(name)`) avec une **opclass** (`gin_trgm_ops`) — le descripteur XML `createIndex` de Liquibase ne décrit pas proprement ce couple ; un `sql` versionné lisible est plus fidèle et se relit dans le diff.
4. **Pourquoi `upper(name)`** : le prédicat réellement émis par Spring Data pour `ignoreCase` a été **tracé** à l'implémentation : `UPPER("quiz"."name") LIKE UPPER(?)` (et non `LOWER`, comme supposé au plan). L'expression d'index doit être **identique** au membre gauche du `LIKE` pour être candidate ; l'index porte donc sur `upper(name) gin_trgm_ops`. Exigence FR-004 respectée : vérifié, pas supposé.
5. **Ordre des rollbacks** : Liquibase déroule les rollbacks en ordre inverse → l'index tombe **avant** l'extension ; jamais de `DROP EXTENSION … CASCADE`. Idempotence par `IF NOT EXISTS` + historique Liquibase.
6. **Privilèges** : dev/Testcontainers — l'utilisateur (`plantaludum` / utilisateur du conteneur) est superuser → OK. `pg_trgm` est une extension **de confiance** depuis PostgreSQL 13 : le propriétaire de la base suffit sur un Postgres standard. Production : si `CREATE EXTENSION` est refusé, **repli explicite** (spec FR-010) — échappement conservé (il ne dépend pas de l'extension), changeSets extension/index non appliqués, parcours séquentiel assumé au volume MVP ; la tranche ne bloque jamais un déploiement pour un index.
7. **Tests** : dans `QuizPersistenceAdapterArrowContractTest` (qui applique déjà `db.changelog-quiz.yaml` au conteneur), un test vérifie après migrations : `SELECT extname FROM pg_extension WHERE extname='pg_trgm'` → 1 ligne, et l'index `idx_quiz_name_trgm` présent dans `pg_indexes`. Ce test prouve en même temps que la migration est applicable par un utilisateur non privilégié de Testcontainers (l'utilisateur du conteneur) — et sert de garde de régression.

### C. Vérification `EXPLAIN` et limite des requêtes préparées

1. Sur la base dev peuplée (seed + volume), capturer le plan de la requête paramétrée réelle. Sur une **petite** table, un parcours séquentiel est le choix **normal** du planner : ce n'est pas un échec de l'index (documenté dans le livrable de validation, SC-006).
2. **Limite connue** : un motif `LIKE` **paramétré** ne permet pas toujours l'extraction des trigrammes au moment de la planification. **Mesure faite** (base jetable de 200 000 lignes, même DDL, supprimée après) :
   - terme sélectif (`%123457%`, une correspondance) : `Bitmap Index Scan on idx_quiz_name_trgm`, **en plan custom et en plan générique forcé** (`plan_cache_mode = force_generic_plan`) ;
   - terme non sélectif (`%flore%`, 40 000 correspondances) : `Parallel Seq Scan` pour le `COUNT`, `Index Scan Backward using idx_quiz_created_at` pour la page triée — choix légitime du planner (l'index trigram ne paierait pas).
   **Décision : (a) accepter** au volume MVP — pas de `SET LOCAL plan_cache_mode = force_custom_plan` : aucune dégradation mesurée, et le coût d'une transaction explicite autour de la recherche n'est pas justifié. La décision est consignée (flow-back) et pourra être réévaluée si un plan réellement dégradé apparaît en production.
3. Aucune indexation de `taxon.scientific_name_full` / `taxon_vernacular_name.name` : Q1=B limite la recherche au titre ; ces index attendront une tranche non planifiée (et une décision de contrat).

### D. Non-régression de contrat (preuve)

1. Aucune régénération SDK n'est lancée ; `git status --porcelain sdk/` doit rester **vide** après la tranche (SC-004).
2. `sdk/specs/api-docs.json` inchangé ; `QuizSearchControllerTest` et `SearchQuizzesUseCaseTest` restent verts **sans modification de leurs assertions d'origine** (SC-002).
3. Documentation : consigner le repli « privilèges refusés » et la décision EXPLAIN dans `docs/liquibase-notes.md` (addition) et dans le livrable de validation mobile.

### E. Correctif post-revue — filtre `name` insensible aux accents (`unaccent`) (T100+, **implémenté**)

> Décision utilisateur du 2026-12-01 : « Utiliser unaccent dans la recherche » — « espece » DOIT trouver « espèce ». Décisions de plan ci-dessous, **contestables à la relecture** ; chaque tranche garde le contrat HTTP inchangé.

1. **Extensions** — changeSet consolidé **`quiz-3-search-extensions`** :
   `sql: CREATE EXTENSION IF NOT EXISTS pg_trgm;` et `CREATE EXTENSION IF NOT EXISTS unaccent;` — rollback `DROP EXTENSION IF EXISTS unaccent;` puis `DROP EXTENSION IF EXISTS pg_trgm;`. Extension **de confiance** (≥ PG13) : le propriétaire de base suffit ; même politique de repli prod que `pg_trgm` (FR-010 : jamais bloquer un déploiement, échappement conservé, parcours séquentiel assumé).
2. **Wrapper IMMUTABLE** — changeSet **`quiz-4-quiz-name-unaccent-function`** : `unaccent` est **STABLE**, donc non indexable tel quel ; contournement standard :
   ```sql
   CREATE OR REPLACE FUNCTION plantaludum_unaccent(value text)
   RETURNS text
   LANGUAGE sql
   IMMUTABLE STRICT PARALLEL SAFE
   AS $$
     SELECT public.unaccent('public.unaccent'::regdictionary, value)
   $$;
   ```
   rollback `DROP FUNCTION IF EXISTS plantaludum_unaccent(text);`. **Décision plan** : dictionnaire **qualifié** (`'public.unaccent'::regdictionary`) pour ne pas dépendre du `search_path` au moment de l'appel ; conséquence documentée : le dictionnaire ne doit plus être modifié sans revoir l'index (à écrire dans `docs/liquibase-notes.md`). Alternative rejetée : désaccentuation côté application (deux définitions de « désaccentué », risque de divergence colonne/terme).
3. **Prédicat → pré-requête SQL brute** (le Criteria Spring Data ne peut pas exprimer d'appel de fonction) : dans `QuizPersistenceAdapter.search`, le filtre `name` suit le **motif déjà établi par `taxonId`** :
   ```kotlin
   val nameQuizIds: Set<String>? = criteria.name?.let { term ->
       workflowBoundary {
           namedParameterJdbcTemplate.queryForList(
               "SELECT id FROM quiz WHERE plantaludum_unaccent(upper(name)) LIKE '%' || plantaludum_unaccent(upper(:pattern)) || '%'",
               mapOf("pattern" to escapeLike(term)),
               String::class.java,
           ).filterNotNull().toSet()
       }
   }
   ```
   puis, comme pour `taxonId` : ensemble vide → `PagedResult.of(emptyList(), …)` sans toucher la requête principale ; sinon `predicates += where("id").in(nameQuizIds)` dans `buildCriteria` (le prédicat Criteria `where("name").like(...)` **disparaît**). L'**échappement des jokers est conservé** (`escapeLike` avant liaison ; les `%`/`_` ajoutés autour par concaténation SQL restent des jokers). Le terme est désaccentué **du même côté que la colonne** (les deux dans le SQL) — une seule définition de « désaccentué ». `totalElements` reste exact (comptage principal avec `id IN` + authz inchangée). Alternative rejetée : réécriture native complète de la requête de recherche (refactor large, mélange avec l'authz Criteria).
4. **Index** — changeSet consolidé **`quiz-5-quiz-name-trgm-index`** :
   ```sql
   CREATE INDEX IF NOT EXISTS idx_quiz_name_trgm ON quiz USING gin (plantaludum_unaccent(upper(name)) gin_trgm_ops);
   ```
   rollback : `DROP INDEX IF EXISTS idx_quiz_name_trgm;` ; ordre global des rollbacks : **index → fonction → extensions**, jamais `CASCADE`.
5. **Tests** (`QuizPersistenceAdapterArrowContractTest`) : fixture « Espèces du jardin » ; `name=espece`/`ESPECES` → trouvé, `name=pres` → « Flore des prés » trouvé ; terme accentué « espèce » → trouvé aussi ; jokers littéraux **conservés avec accents** (ex. terme « 100% espèces ») ; absence de correspondance → page vide et `totalElements = 0` ; test de migration mis à jour : `pg_extension` contient `pg_trgm` **et** `unaccent`, la fonction wrapper existe, l'index porte sur `plantaludum_unaccent(upper(name))` (les assertions d'échappement restent inchangées).
6. **EXPLAIN refait sur la nouvelle expression** (jeu de mesure 200 000 lignes jetable, comme la première passe) : terme sélectif → index trigram attendu ; terme non sélectif → seq scan légitime ; reconsigner la décision plans génériques. **Piège connu** : `mvn clean` exigé avant de croire une gate trop rapide (caches `kotlin-ic`).
7. **Preuve de contrat intact (identique à D)** : `git status --porcelain sdk/` vide ; tests web/use case verts sans modification d'assertions ; documentation du wrapper et du dictionnaire gelé dans `docs/liquibase-notes.md`.

## Rollback et risques

| Risque | Mitigation |
|---|---|
| `CREATE EXTENSION` refusé en production (privilèges) | Repli documenté (FR-010) : échappement conservé, changeSets non appliqués, seq scan assumé au volume MVP ; jamais bloquer un déploiement pour un index |
| Index non utilisé (plans génériques des prepared statements) | Vérification `EXPLAIN` + décision consignée (acceptation recommandée ou `force_custom_plan` local) — §C |
| Expression d'index désalignée du prédicat rendu | Le SQL émis est **vérifié** (trace dev) avant de figer l'expression ; ajustement documenté (FR-004) |
| `DROP EXTENSION` avec dépendances | Ordre des changeSets : rollback index **avant** extension ; pas de `CASCADE` ; note « extension partagée ? » à re-vérifier au rollback |
| Correctif `unaccent` : dictionnaire modifié après création de l'index | Le wrapper IMMUTABLE suppose un dictionnaire gelé : consigné dans `docs/liquibase-notes.md` ; toute modification du dictionnaire exige de revoir l'index |
| Correctif `unaccent` : fonction wrapper non créée (privilèges) | Les changeSets `quiz-3..5` échouent et la pré-requête casse (elle appelle la fonction) : le repli documenté consiste à créer `plantaludum_unaccent` en **fonction identité** (sans extension) pour conserver la recherche sans désaccentuation (voir `docs/liquibase-notes.md`) ; jamais bloquer un déploiement sans ce choix explicite |
| Correctif `unaccent` : grand ensemble de correspondances (pré-requête `id IN`) | Compromis déjà documenté pour `taxonId` dans l'adapter (« swap pour EXISTS si l'ensemble grandit ») ; à réévaluer à l'échelle, pas au volume MVP |
| Échappement perçu comme un changement de contrat | Le contrat public ne change pas (paramètre, réponse, permissions identiques) ; seul un **défaut** (jokers SQL) est corrigé ; consigné en spec + tests |
| Régression de sémantique | Les tests existants restent verts **sans modification d'assertion** ; nouveaux tests ne font qu'ajouter des cas |
| Petit volume → planner en seq scan | Comportement normal, documenté dans la vérification ; l'index est un investissement d'échelle |

## Complexity Tracking

| Violation / complexité | Pourquoi | Alternative rejetée |
|---|---|---|
| ChangeSets `sql` bruts (pas de `createIndex`/`createExtension` XML) | `CREATE EXTENSION` n'a pas de descripteur Liquibase communautaire ; l'index porte sur une expression + opclass (`upper(name) gin_trgm_ops`) que le XML ne décrit pas proprement | `createIndex` XML : expression/opclass non représentables fidèlement ; `modularization`/Liquibase Pro : dépendance inutile |
| Index sur **expression** `upper(name)` | Le prédicat rendu par Spring Data (`ignoreCase`) porte sur `UPPER(name)` ; l'expression doit matcher | Index sur `name` seul : jamais candidat pour `UPPER(name) LIKE …` ; ou remplacer le prédicat par `ILIKE` en SQL brut : refactor plus large de l'adapter pour un gain équivalent |
| Échappement = changement de comportement d'un paramètre publié | `%`/`_` agissaient comme des jokers SQL (défaut jamais spécifié) ; la correction est minimale et testée | Laisser le défaut : un terme contenant `%` fausse les résultats |
| Vérification de performance manuelle plutôt que test automatisé | Un test `EXPLAIN` serait faux sur petite table (le planner choisit légitimement le seq scan) ; la vérification documentée est honnête | Un test automatisé d'usage d'index : flaky et trompeur à petit volume |

## Gates

| Étape | Commande |
|---|---|
| Module quiz (échappement + changeSets + tests) | `mvn -pl quiz -am test` |
| Correctif `unaccent` (T100+) | `mvn -pl quiz -am test` — **`mvn clean` exigé** si la gate paraît trop rapide (caches `kotlin-ic`) |
| Migration dev (correctif) | `mvn -N liquibase:update` puis vérifs SQL (`pg_extension` : `pg_trgm` **et** `unaccent` ; fonction wrapper ; `pg_indexes` : expression `plantaludum_unaccent(upper(name))` ; `EXPLAIN` refait) |
| **Remplacement FTS (T140+)** | `mvn -pl quiz -am test` puis **`mvn clean test`** complet (piège `kotlin-ic`) ; **réconciliation dev** : rollback des changeSets actuels (3) puis `mvn -N liquibase:update`, vérifs SQL (`pg_extension` = `unaccent` **seul** ; colonne `name_search` ; `idx_quiz_name_search` GIN ; **aucun** `idx_quiz_name_trgm`) |
| Avant merge | `mvn clean test` depuis `api/` |
| Contrat intact | `git status --porcelain sdk/` vide |
| Relance 8081 (validation) | `mvn -DskipTests install` puis relance + curl health (leçon diagnostic V12 : jar `~/.m2` périmé) |
| Cohérence | relecture manuelle spec ↔ plan ↔ tasks après les correctifs (pas de CLI ici) ; `/speckit.analyze` officiel à la discrétion du lead |

## Ordre d'exécution

**Implémenté (2026-12-01)** :

1. **A** — échappement des jokers (helper + tests + gate `quiz`).
2. **B** — changeSets extension + index (migrations + test de présence).
3. **C** — migration dev, `EXPLAIN` (200k), décision plans génériques consignée.
4. **D** — preuve de contrat intact ; `mvn clean test` ; documentation du repli.

**Correctifs post-revue (T100+, implémentés)** :

5. **E.1** — changeSet `quiz-3-search-extensions` (`pg_trgm` + `unaccent`) puis `quiz-4-quiz-name-unaccent-function` (wrapper IMMUTABLE).
6. **E.2** — changeSet `quiz-5-quiz-name-trgm-index` (index sur `plantaludum_unaccent(upper(name))`).
7. **E.3** — prédicat `name` en pré-requête SQL brute (escapeLike conservé) + tests accents/jokers.
8. **E.4** — `EXPLAIN` refait + reconsignation ; preuve de contrat intact ; `mvn clean test`.

**Remplacement FTS natif (T140+, à implémenter — décision user 2026-12-02)** :

9. **F.1** — reconsolidation du changelog : `quiz-3-unaccent-extension` (`pg_trgm` quitte) → `quiz-4` (fonction, inchangée) → `quiz-5-quiz-name-search-fts` (colonne générée `name_search` + GIN) ; réconciliation dev (rollback 3 changeSets actuels puis update).
10. **F.2** — branche SQL native quand `name` est présent : `tsquery` construite en SQL (tokenisation + préfixes + ET), authz/filtres répliqués, `COUNT` + page `LIMIT/OFFSET` ordonnée par `ts_rank DESC, created_at DESC, id ASC`, entités rechargées par ids de page et réordonnées ; `escapeLike` disparaît de ce chemin.
11. **F.3** — tests (critère user « pres fleur », accents, ET, préfixes, aucun mot valide, ordre, authz×name, migration sans trigram) ; `EXPLAIN` FTS ; `mvn clean test` ; `sdk/` byte-identique ; quickstart mobile V12 réécrit (T150).
12. `mobile` consomme `name` via le SDK 0.2.0 (hors de cette spec, aucun couplage).

## Décisions produit (miroir mobile, 2026-12-01 puis 2026-12-02)

- **Q1=B** : recherche **titre seul** via `name` → aucun changement de contrat ; le draft « `query` + taxon-api + SDK 0.3.0 » est **retiré**.
- **Note utilisateur** (« Postgres FTS / pg_trgm / index optimisé », 2026-12-01) : `pg_trgm` + index GIN trigram sur `quiz.name` + échappement des jokers ; sémantique : sous-chaîne insensible à la casse.
- **Correctif post-revue (2026-12-01)** : « Utiliser unaccent dans la recherche » → sémantique étendue : sous-chaîne insensible à la casse **et aux accents** ; contrat HTTP inchangé.
- **REVENu de décision (2026-12-02)** : « Utilise le FTS natif de PostgreSQL… Ne pas choisir de langue » → recherche **par mots** (ET strict, préfixes, config `simple` sans stemming ni mots vides), ordre **pertinence** (`ts_rank` DESC, `created_at` DESC départage), **pas de tolérance aux fautes** (`pg_trgm` quitte le changelog), **`unaccent` conservé** dans le vecteur ; contrat HTTP inchangé. Critère d'acceptation : « pres fleur » DOIT retourner « Les fleurs des prés ».
- Q3/Q5/Q6 (debounce, cache, filtres) : **portés par `mobile`**, aucun impact API.

### Résultats d'implémentation du correctif E (2026-12-01)

- **Migrations dev** : `quiz-3-search-extensions`, `quiz-4-quiz-name-unaccent-function`, `quiz-5-quiz-name-trgm-index` EXECUTED via `mvn -N liquibase:update` (changeSets consolidés le 2026-12-02 après rollback des cinq changeSets intermédiaires). Vérifié : `unaccent 1.1`, `plantaludum_unaccent` `provolatile = 'i'` avec `proconfig = {search_path=pg_catalog, public}`, index `idx_quiz_name_trgm` sur `plantaludum_unaccent(upper(name)) gin_trgm_ops`. `plantaludum_unaccent(upper('Espèces des prés')) = 'ESPECES DES PRES'`.
- **EXPLAIN (base jetable 200 000 lignes, supprimée après)** :
  - terme sélectif `%123457%` → `Bitmap Index Scan on idx_quiz_name_trgm` (plan literal **et** plan générique forcé) ;
  - terme large `%e%` (100 % des lignes) → `Parallel Seq Scan` en plan literal ; en plan générique forcé, `Bitmap Index Scan` à 724 ms contre 179 ms. Dégradation des plans génériques sur terme pathologique.
  - **Décision** : acceptation au volume MVP, pas de `force_custom_plan` (terme sélectif indexé, plans custom par défaut tant que pgjdbc n'a pas atteint son `prepareThreshold`) ; à réévaluer à l'échelle.
- **Gate** : `mvn clean test` vert (302 tests + 3 ajoutés = 305, 0 échec) ; `sdk/` byte-identique.

## Design F — Remplacement par le FTS natif PostgreSQL (2026-12-02, décision user — T140+, **implémenté**)

> **REVENu de décision user** : « Utilise le FTS natif de PostgreSQL pour effectuer la recherche, on aura de meilleurs résultats, même si c'est que sur le champ titre, la recherche sera plus précise. Actuellement, si je recherche "pres fleur" le quiz "Les fleurs des prés" ne ressort pas. Ne pas choisir de langue (ex : 'french', 'english') dans la création des vecteurs. » Critère d'acceptation : **« pres fleur » DOIT retourner « Les fleurs des prés »**. Décisions user fixées : **ET** tous les mots + **préfixe par mot** ; ordre **pertinence** (`ts_rank` DESC) puis `created_at` DESC ; **pas de tolérance aux fautes** (`pg_trgm`/index trigram quittent le changelog) ; **`unaccent` conservé** (V12 acquis). Contrat HTTP **inchangé** (`sdk/` byte-identique). Décisions de plan ci-dessous, **contestables à la relecture**.

### F.1 Changelog reconsolidé (reconsolidation autorisée par l'utilisateur, branche non mergée)

1. **`quiz-3-unaccent-extension`** : `CREATE EXTENSION IF NOT EXISTS unaccent;` — rollback `DROP EXTENSION IF EXISTS unaccent;`. **`pg_trgm` quitte le changelog** (plus d'usage). Extension de confiance ≥ PG13 ; jamais au boot.
2. **`quiz-4-quiz-name-unaccent-function`** : **inchangé** (wrapper IMMUTABLE `plantaludum_unaccent`, dictionnaire qualifié, `search_path` épinglé — dictionnaire **gelé**). Conservé tel quel car la colonne générée dépend de lui.
3. **`quiz-5-quiz-name-search-fts`** (nouveau, remplace l'index trigram) :
   ```sql
   ALTER TABLE quiz ADD COLUMN name_search tsvector
     GENERATED ALWAYS AS (to_tsvector('simple', plantaludum_unaccent(name))) STORED;
   CREATE INDEX idx_quiz_name_search ON quiz USING gin (name_search);
   ```
   rollback : `DROP INDEX IF EXISTS idx_quiz_name_search;` puis `ALTER TABLE quiz DROP COLUMN IF EXISTS name_search;` (l'index tombe avec la colonne ; l'ordre explicite index-avant-colonne garde l'histoire de rollback lisible). **Jamais `CASCADE`** ; ordre global : `quiz-5` (index+colonne) → `quiz-4` (fonction) → `quiz-3` (extension).
4. **Réconciliation dev** : `liquibase:rollback` des changeSets **actuels** (`quiz-5-quiz-name-trgm-index`, `quiz-4`, `quiz-3-search-extensions` — 3 changeSets) puis `mvn -N liquibase:update` sur le changelog reconsolidé ; vérifs : `pg_extension` = `unaccent` seul (plus `pg_trgm`), colonne `name_search` présente, `idx_quiz_name_search` présent, `idx_quiz_name_trgm` **absent**.
5. **Pourquoi une colonne générée STOCKÉE et pas un index d'expression** (décision plan, contestable) : les deux fonctions sont IMMUTABLE (les deux formes sont légales), mais la colonne générée garde le vecteur **toujours synchronisé** avec `name`, rend le prédicat trivial (`name_search @@ tsquery`), lisible dans `EXPLAIN`, et évite de répéter l'expression dans chaque requête (dérive). Coût assumé : l'`ALTER TABLE` **réécrit la table** (catalogue MVP petit, branche non mergée, reconsolidation autorisée). `upper()` quitte la chaîne : le FTS normalise la casse ; `unaccent` reste (décision user).
6. **Repli prod** : si `unaccent` est refusé, `plantaludum_unaccent` est créée comme **fonction identité** IMMUTABLE (repli documenté) → recherche par mots fonctionnelle, casse-insensible ; seuls les accents ne sont plus ignorés sur cet environnement. **Le FTS est un noyau PostgreSQL : aucune extension supplémentaire n'est requise.** `docs/liquibase-notes.md` à mettre à jour par l'implémentation (tâche T146) : dictionnaire gelé, repli identité, colonne générée (réécriture de table), retrait des notes `pg_trgm`.

### F.2 Prédicat : branche SQL native quand `name` est présent

1. **Construction de la `tsquery` en SQL depuis le terme brut** (anti-injection par construction — jamais de concaténation de texte utilisateur vers la syntaxe tsquery) :
   ```sql
   SELECT COALESCE(string_agg(m[1] || ':*', ' & '), '')
   FROM regexp_matches(lower(plantaludum_unaccent(:term)), '[[:alnum:]]+', 'g') AS m
   ```
   → « pres fleur » donne `'pres:* & fleur:*'`. Tokens **purement alphanumériques** : aucun métacaractère tsquery ne peut provenir du terme ; `%`/`_`/ponctuation sont **éliminés par la tokenisation** (inerts — plus d'échappement, `escapeLike` **disparaît** de ce chemin, consigné). Résultat vide (aucun mot valide) → **page vide documentée** (`items` vide, `totalElements = 0`) sans toucher la requête principale.
   *Alternative rejetée* : `plainto_tsquery` (ET mais **sans préfixe** `:*`) ; `websearch_to_tsquery` (autorise OR/négation, contraire à l'ET strict retenu) ; tokenisation applicative (exigerait une désaccentuation en Kotlin → seconde définition de « désaccentué »).
2. **Match** : `to_tsquery('simple', :q)` avec **paramètre lié** — la config `'simple'` en **constante littérale** (forme deux arguments IMMUTABLE ; la forme un argument dépend de `default_text_search_config` et est STABLE). Prédicat : `name_search @@ to_tsquery('simple', :q)`.
3. **Filtres + authz en SQL natif** (branche `name` uniquement — le chemin Criteria sans `name` reste inchangé) : `WHERE name_search @@ … AND (visibility = 'GLOBAL' OR author = :caller OR (visibility = 'FRIEND' AND author IN (:friends)))` plus les filtres annexes présents (`visibility`, `type`, `authorId`, `createdAfter`/`createdBefore`, `taxonId` via `id IN (SELECT quiz_id FROM quiz_species WHERE taxon_id = :taxonId)`). L'authz **duplique** `authorizationCriteria` (même fichier, même auteur de sens) — dérive couverte par tests croisés (T144) et par le rechargement défense-en-profondeur ci-dessous.
4. **Deux instructions natives** (décision plan, contestable — vs fenêtre `COUNT(*) OVER()` qui ne donne plus le total quand la page est vide) :
   - `SELECT COUNT(*) FROM quiz WHERE <where>` → `totalElements` exact (authz appliquée) ;
   - `SELECT id FROM quiz WHERE <where> ORDER BY ts_rank(name_search, to_tsquery('simple', :q)) DESC, created_at DESC, id ASC LIMIT :limit OFFSET :offset` → ids de la page, **ordre total déterministe** (pages stables, aucun doublon/perte).
5. **Chargement des entités de la page** : `jdbcAggregateOperations.findAll(where("id").in(pageIds) + authz)` (machinerie existante, authz re-appliquée en **défense en profondeur**, coût nul), puis **réordonnancement en mémoire** sur l'ordre des ids de la page (n ≤ 20).
6. **Ordre vs paramètres `sort`/`direction`** (décision user : pertinence d'abord) : quand `name` est présent, l'ordre de pertinence **prime** et `sort`/`direction` sont ignorés ; sans `name`, le chemin Criteria actuel (et le feed) est inchangé. `ts_rank` avec poids par défaut (alternative rejetée : `ts_rank_cd`, densité de couverture sans besoin).
7. **Alternative architecturale rejetée** : pré-requête ordonnée d'ids + requête Criteria **sans pagination** + tri/réordonnancement mémoire → chargerait **toutes** les entités correspondantes (le jeu de mesure du correctif E avait un terme à 40 000 correspondances) ; autre rejet : tri par pertinence dans le `Sort` Spring Data — le Criteria ne peut pas exprimer `ts_rank`.

### F.3 Tests, EXPLAIN, gates

- Tests (`QuizPersistenceAdapterArrowContractTest`) : **critère user** « pres fleur » → « Les fleurs des prés » ; « pres » seul → trouvé ; accents (« espece » → « Espèces ») ; casse ; **ET strict** (un titre avec un seul des mots n'est PAS retourné) ; **préfixe** (« fleur » → « fleurs », « de » → « des ») ; **aucun mot valide** (`%_!` → page vide, `totalElements = 0`) ; **ordre** (pertinence avant récence : fixture où un titre plus « dense » bat un titre plus récent ; départage `created_at` ; clé finale `id`) ; pagination stable sur l'ordre de pertinence (pages 0/1 sans doublon) ; authz × `name` (anonyme = GLOBAL uniquement ; connecté = GLOBAL + propres + FRIEND d'amis) ; `taxonId` + `name` combinés. Les tests de l'ère LIKE (jokers littéraux, index trigram) sont **remplacés** : « 100% fleurs » est trouvé par « 100 fleurs » **et** par « 100% fleurs » (la ponctuation du titre est aussi neutralisée par le FTS).
- Migration (Testcontainers, le test applique déjà le changelog) : `pg_extension` = `unaccent` **seul** ; fonction `plantaludum_unaccent` présente ; colonne `name_search` générée ; `idx_quiz_name_search` (GIN) présent ; **aucun** `idx_quiz_name_trgm`, **aucun** `pg_trgm`.
- `EXPLAIN` sur le chemin FTS : `name_search @@ to_tsquery(...)` → `Bitmap Index Scan on idx_quiz_name_search` attendu sur un jeu réaliste ; le plan est consigné (tâche T145) — le cas « plans génériques » de l'ère trigram ne se pose plus de la même façon (`to_tsquery` avec paramètre lié reste planifiable, le GIN sert l'opérateur `@@`).
- Gates : `mvn -pl quiz -am test` puis **`mvn clean test`** complet (piège `kotlin-ic` : `clean` exigé si une gate paraît trop rapide — faux vert déjà rencontré) ; `git status --porcelain sdk/` vide (contrat inchangé).
- **Relance 8081 en validation** (leçon du diagnostic V12) : l'instance périmée servait un jar `~/.m2` du 29 novembre → procédure `mvn -DskipTests install` puis relance, vérification curl health avant tout scénario (rappel consigné dans le quickstart mobile).

### Résultats d'implémentation FTS (2026-12-02)

- **Changelog** : `quiz-3-unaccent-extension` (unaccent seul, `pg_trgm` retiré), `quiz-4-quiz-name-unaccent-function` (inchangé), `quiz-5-quiz-name-search-fts` (colonne générée `name_search` + index GIN `idx_quiz_name_search`). Dev réconciliée : rollback des 3 changeSets précédents puis update ; `pg_extension` = `unaccent` seul, 13/13 lignes avec vecteur, `idx_quiz_name_search` présent, `idx_quiz_name_trgm`/`pg_trgm` absents ; re-run de `liquibase:update` = 0 changeSet rejoué.
- **Critère user sur dev** : `name_search @@ to_tsquery('simple','pres:* & fleur:*')` → « Les fleurs des prés » ; « pres » seul → idem.
- **EXPLAIN (base jetable 200 000 lignes, supprimée après)** : terme sélectif (`123457:*`) et terme large (`fleur:*`, 40 000 lignes) → `Bitmap Index Scan on idx_quiz_name_search`, en plan literal, custom et générique forcé. Aucun plan dégradé.
- **Code** : branche SQL native quand `name` est présent (tsquery construite en SQL, COUNT + page `LIMIT/OFFSET` ordonnés `ts_rank DESC, created_at DESC, id ASC`, entités rechargées avec authz en défense en profondeur puis réordonnées) ; chemin sans `name` inchangé ; `escapeLike` supprimé.
- **Gates** : `mvn -pl quiz -am test` vert (quiz 61) ; `mvn clean test` vert (voir rapport).


## Révision — flow-back EXP-02C (2026-12-07, PLANT-50/PLANT-52)

- La décision Q1=B « titre seul » est **élargie** par une décision produit nouvelle (PLANT-50, Q1=A d'EXP-02C) : `name` est une recherche **titre OU `username` de l'auteur**. Chaque mot doit être présent (préfixe) dans le titre, **ou** chaque mot dans le `username` (ET au sein d'un champ, OU entre champs) ; casse et accents ignorés comme ici. Les quiz officiels n'ont pas de nom d'auteur.
- La note « recherche multi-champs rejetée » ci-dessus visait **titre + espèces** ; elle reste valable pour les espèces.
- Ordre sans `sort` : correspondances titre d'abord (`ts_rank`), puis correspondances auteur seul par `created_at DESC, id ASC`. Sans auteur correspondant, le SQL est identique à celui de cette spec (« pres fleur » inchangé, testé).
- La tokenisation SQL de cette tranche est désormais la **source unique** `common.persistence.FullTextSearch`, partagée avec le miroir des profils (refactor neutre).
- Détail : `specs/EXP-02C-rechercher-quiz-par-auteur/` (spec, plan, tasks).
