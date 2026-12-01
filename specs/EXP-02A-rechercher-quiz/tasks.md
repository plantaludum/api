# Tasks: EXP-02A — Tranche API « Support d'optimisation du filtrage par titre (pg_trgm) »

**Input**: Design documents from `specs/EXP-02A-rechercher-quiz/`

**Prerequisites**: `spec.md`, `plan.md`, `checklists/requirements.md`

**Feature**: tranche `api` de EXP-02A, **sans changement de contrat** (Q1=B). Ordre imposé : **échappement des jokers → extension + index → vérification EXPLAIN → preuve de contrat intact**. Le mobile démarre indépendamment (SDK 0.2.0 déjà publié), hors de ce fichier.

**Tests**: inclus (la constitution exige unitaires, intégration et ArchUnit ; gates ciblées puis globales).

**Repo tag**: chaque tâche porte `[api]` (les tâches `[mobile]` vivent dans `mobile/specs/002-rechercher-quiz/tasks.md`).

## Format: `[ID] [P?] [Story?] [api] Description`

- **[P]**: parallélisable (fichiers différents, pas de dépendance bloquante)
- **[Story]**: US-api1 (jokers littéraux), US-api2 (extension + index), US-api3 (vérification + contrat intact)
- **Chemins** : relatifs à `api/`

---

## Phase 1: Setup

- [x] T001 [api] Créer la branche `feat/exp-02a-rechercher-quiz` depuis `main` (arbre propre), committer `specs/EXP-02A-rechercher-quiz/`, et établir la baseline : `mvn -q -pl quiz -am test`.
- [x] T002 [api] Vérifier le point d'insertion : `quiz/src/main/resources/db/changelog/quiz/db.changelog-quiz.yaml` (dernier changeSet : `quiz-2-search-indexes`) et `QuizPersistenceAdapter.buildCriteria` (filtre `name`, ligne ~91) ; aucun autre module ne doit être touché.

**Checkpoint** : baseline verte, point d'insertion identifié.

---

## Phase 2: A. Échappement des jokers (US-api1, Priority P1) 🎯

**Goal** : `%`, `_` et `\` dans `name` sont du texte littéral ; sémantique sous-chaîne/casse inchangée.

- [x] T010 [US-api1] [api] `quiz/src/main/kotlin/org/plantaludum/base/quiz/adapter/out/persistence/QuizPersistenceAdapter.kt` : helper privé `escapeLike` (`\` → `\\`, `%` → `\%`, `_` → `\_`) et motif `"%<échappé>%"` dans `buildCriteria` (échappement `LIKE` par défaut de PostgreSQL ; aucune clause `ESCAPE` ; contrôleur, use case et contrat inchangés).
- [x] T011 [US-api1] [api] Étendre `quiz/src/test/kotlin/org/plantaludum/base/quiz/adapter/out/persistence/QuizPersistenceAdapterArrowContractTest.kt` : quiz « 100% fleurs » trouvé par `name=100% fleurs` (littéral) et introuvable via un joker ; `_` littéral ; `\` sans erreur SQL ; le test existant « casse ignorée » reste vert **sans modification d'assertion**.
- [x] T012 [US-api1] [api] Gate : `mvn -pl quiz -am test` ; commit `fix(quiz): treat like wildcards in the name filter as literal text`.

**Checkpoint** : la dette des jokers est corrigée ; aucune régression de sémantique.

---

## Phase 3: B. Extension `pg_trgm` + index GIN trigram (US-api2, Priority P1)

**Goal** : le filtrage par titre est indexé ; migrations idempotentes, réversibles, jamais au boot.

- [x] T020 [US-api2] [api] Ajouter le changeSet `quiz-3-pg-trgm-extension` dans `quiz/src/main/resources/db/changelog/quiz/db.changelog-quiz.yaml` : `sql: CREATE EXTENSION IF NOT EXISTS pg_trgm;` — rollback `DROP EXTENSION IF EXISTS pg_trgm;` (idempotent ; appliqué par `mvn -N liquibase:update`, jamais au boot).
- [x] T021 [US-api2] [api] Ajouter le changeSet `quiz-4-quiz-name-trgm-index` (postérieur à `quiz-3`) : `sql: CREATE INDEX IF NOT EXISTS idx_quiz_name_trgm ON quiz USING gin (upper(name) gin_trgm_ops);` (expression alignée sur le rendu réel, voir T022) — rollback `DROP INDEX IF EXISTS idx_quiz_name_trgm;`. L'ordre des changeSets garantit le rollback **index avant extension** (pas de `CASCADE`).
- [x] T022 [US-api2] [api] **Vérifier le SQL réellement rendu** par Spring Data pour le filtre `name` (`ignoreCase` → attendu `LOWER(name) LIKE LOWER(?)`) via une trace sur la base dev, et aligner l'expression d'index si le rendu diffère (exigence FR-004 : alignement vérifié, pas supposé ; consigner la vérification).
- [x] T023 [US-api2] [api] Test de présence dans `QuizPersistenceAdapterArrowContractTest` (le test applique déjà le changelog au conteneur) : `pg_extension` contient `pg_trgm` **et** `pg_indexes` contient `idx_quiz_name_trgm` après migrations — garde de régression de la migration.
- [x] T024 [US-api2] [api] Gate : `mvn -pl quiz -am test` ; commit `feat(quiz): install pg_trgm and add a trigram index on quiz name`.

**Checkpoint** : migration applicable et prouvée par test ; extension + index en place sur toute base migrée.

---

## Phase 4: C. Vérification EXPLAIN + D. contrat intact (US-api3, Priority P2)

**Goal** : le gain est mesuré et consigné ; le contrat est prouvé inchangé.

- [x] T030 [US-api3] [api] Appliquer la migration sur la base dev (`mvn -N liquibase:update`) ; vérifier `pg_extension`/`pg_indexes` ; capturer `EXPLAIN` de la requête paramétrée sur un jeu peuplé (seed + volume) ; **trancher la décision plans génériques** (acceptation au volume MVP recommandée, ou `SET LOCAL plan_cache_mode = force_custom_plan` local à la recherche) et consigner le résultat (flow-back / livrable de validation).
- [x] T031 [P] [US-api3] [api] Documenter le repli « privilèges refusés » (échappement conservé, changeSets extension/index non appliqués, seq scan assumé au volume MVP) dans `docs/liquibase-notes.md` — **addition**, pas de réécriture.
- [x] T032 [US-api3] [api] Preuve de contrat intact : `git status --porcelain sdk/` **vide** (aucune régénération) ; `QuizSearchControllerTest`/`SearchQuizzesUseCaseTest` verts sans modification d'assertions d'origine.
- [x] T033 [US-api3] [api] Gate transverse : `mvn test` depuis `api/`.

**Checkpoint** : tranche prête — jokers littéraux, extension + index, EXPLAIN consigné, contrat inchangé, `mvn test` vert.

---

## Phase 5: Flow-back (après validation du lead)

- [x] T040 [api] Cocher `specs/EXP-02A-rechercher-quiz/checklists/requirements.md` ; consigner dans la spec/le plan toute découverte d'implémentation (rendu SQL effectif, décision plans génériques, repli privilèges) ; re-run `/speckit.analyze` (0 divergence critique/élevée attendue).

---

## Dependencies & Execution Order

- **Phase 1** : immédiat (branche + baseline ; specs commitées avec T001).
- **Phase 2 → 3 → 4** : séquentiel (l'index dépend de l'extension ; la vérification dépend des deux ; la preuve de contrat est finale).
- **Phase 5** : après validation du lead ; jamais avant `mvn test` vert.
- **Parallèle** : T011 (tests échappement) ∥ T020/T021 (changeSets) — fichiers différents ; T031 ∥ T030.
- **Couplage mobile** : aucun — le mobile consomme `name` via le SDK 0.2.0 déjà publié ; les deux tranches se valident séparément et l'ordre des commits n'est qu'une convention de livraison (dette corrigée avant la validation mobile qui enverra des jokers).

## Implementation Strategy

- **MVP First** : livrer A (échappement) dès que `mvn -pl quiz -am test` est vert — c'est le seul **comportement** livré ; B (extension + index) suit immédiatement mais ne bloque jamais un déploiement (repli FR-010).
- **Incremental Delivery** : chaque phase laisse sa gate verte ; le contrat est prouvé intact à chaque étape (`sdk/` inchangé).
- Aucun merge sans tests du périmètre + revue de diff + flow-back + `/speckit.analyze` propre ; push **sans merge** (décision au lead).

## Notes

- **Aucune** régénération/publication SDK : `sdk/` doit rester byte-identique (T032) ; la version de référence reste **0.2.0**.
- La sémantique de `name` ne change pas (sous-chaîne, casse ignorée, **accents non normalisés**) ; seul le traitement des jokers est corrigé (T010) — c'est un changement de comportement **consigné en spec** (FR-002), pas une dérive silencieuse.
- Le SQL des changeSets est **brut** (`sql:`) : `CREATE EXTENSION` n'a pas de descripteur Liquibase communautaire, et l'index porte sur une expression + opclass que `createIndex` XML ne représente pas fidèlement.
- À petit volume, un parcours séquentiel choisi par le planner est **normal** — la valeur de l'index se mesure à l'échelle ; la vérification `EXPLAIN` documente ce fait au lieu de le masquer.
- `implement` ne démarre qu'après validation lead et `/speckit.analyze` sans divergence critique/élevée.

---

## Implémentation (2026-12-01)

- **T001** : branche `feat/exp-02a-rechercher-quiz` créée depuis `main` (`e3f0687`), specs commitées (`68ab3f9`). La première baseline a échoué sur un cache Kotlin incrémental périmé (`quiz-api/target/classes` vide alors que `target/kotlin-ic` se croyait à jour) : `rm -rf quiz-api/target/kotlin-ic` puis relance → vert. Aucune régression de code.
- **T010–T012** : `escapeLike` dans `QuizPersistenceAdapter` (`\` → `\\`, `%` → `\%`, `_` → `\_`), motif `"%<échappé>%"` ; contrôleur, use case et contrat inchangés. 3 tests ajoutés (`%`, `_`, `\`) ; le test « casse ignorée » existant reste vert sans modification. Commit `978b673`.
- **T020–T024** : changeSets `quiz-3-pg-trgm-extension` et `quiz-4-quiz-name-trgm-index` (SQL brut, `IF NOT EXISTS`, rollback index puis extension, sans `CASCADE`). Commit `5a35ff9`. **Rollback rejoué sur la base dev** (`liquibase:rollback -Dliquibase.rollbackCount=2`) : l'index tombe avant l'extension, les deux disparaissent (`pg_extension` = 0, `pg_indexes` = 0), puis `liquibase:update` les rétablit — aucun `CASCADE` nécessaire.
- **T022 (vérification, pas supposition)** : la trace du prepared statement émis par Spring Data donne
  `SELECT COUNT(1) FROM "quiz" WHERE UPPER("quiz"."name") LIKE UPPER(?) AND ("quiz"."visibility" = ?)`
  — c'est **`UPPER`**, pas `LOWER`. L'index est donc créé sur `upper(name) gin_trgm_ops` (et non `lower(name)` comme supposé au plan) ; le test T023 vérifie `using gin` + `upper(name)` dans `pg_indexes`.
- **T030 (EXPLAIN)** : migration appliquée sur la base dev (`mvn -N liquibase:update`) → `pg_trgm 1.6` présente, `idx_quiz_name_trgm` présente. Sur les 13 quiz dev, `Seq Scan` (normal à ce volume). Sur une base de mesure jetable (200 000 lignes, même DDL, supprimée après) : terme sélectif → `Bitmap Index Scan on idx_quiz_name_trgm` (custom **et** generic plan) ; terme non sélectif (40 000 correspondances) → `Parallel Seq Scan`, choix légitime. **Décision plans génériques : acceptation au volume MVP**, pas de `plan_cache_mode = force_custom_plan` (le plan générique force-generic utilise quand même l'index trigram pour un terme sélectif).
- **T031** : repli « privilèges refusés » documenté dans `docs/liquibase-notes.md` (addition).
- **T032** : `git status --porcelain sdk/` vide ; `git diff main -- sdk/` vide — aucune régénération.
- **T033** : `mvn clean test` complet vert — **302 tests, 0 échec, 0 erreur** (common 27, user-api 5, user 35, taxon-api 2, observation-api 2, taxon 57, observation 51, quiz-api 2, quiz 55, feed-api 2, feed 8, server 56). Un premier `mvn test` non-clean avait produit un faux vert (user/observation/feed/server à 0 test, `target/classes` vide alors que `kotlin-ic` se croyait à jour) : `mvn clean test` a été exigé avant de croire au résultat.
