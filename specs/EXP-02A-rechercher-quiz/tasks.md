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

---

## Phase 6: Correctifs post-revue utilisateur — filtre `name` insensible aux accents (T100+, à implémenter)

> Les IDs de changeSets cités dans T100–T102 sont ceux de la première implémentation ; le mapping vers les changeSets consolidés (`quiz-3-search-extensions`, `quiz-4-quiz-name-unaccent-function`, `quiz-5-quiz-name-trgm-index`) figure dans « Nettoyage 2026-12-02 » en fin de fichier.

**Contexte** : l'utilisateur a revu l'implémentation et demandé « Utiliser unaccent dans la recherche » (2026-12-01). Contraintes : `quiz-3`/`quiz-4` sont **exécutés en dev** et interdits de modification ; changeSets **additifs** uniquement (nouveaux IDs `quiz-5+`) ; rollbacks **index → fonction → extension**, jamais `CASCADE` ; contrat HTTP **inchangé** (aucune régénération SDK) ; échappement des jokers **conservé** ; même politique de repli prod que `pg_trgm` (jamais bloquer un déploiement). Détail du plan : `plan.md` §Design E.

- [x] T100 [US-api4] [api] Ajouter le changeSet `quiz-5-unaccent-extension` dans `quiz/src/main/resources/db/changelog/quiz/db.changelog-quiz.yaml` : `sql: CREATE EXTENSION IF NOT EXISTS unaccent;` — rollback `DROP EXTENSION IF EXISTS unaccent;` (extension de confiance ≥ PG13, idempotent, appliqué par `mvn -N liquibase:update`, jamais au boot).
- [x] T101 [US-api4] [api] Ajouter le changeSet `quiz-6-unaccent-dictionary-function` : wrapper **IMMUTABLE** `plantaludum_unaccent(value text)` (LANGUAGE sql, STRICT, PARALLEL SAFE) appelant le dictionnaire **qualifié** `public.unaccent('public.unaccent'::regdictionary, value)` — rollback `DROP FUNCTION IF EXISTS plantaludum_unaccent(text);`. Documenter dans `docs/liquibase-notes.md` : le dictionnaire est **gelé** après création de l'index (le modifier exige de revoir l'index).
- [x] T102 [US-api4] [api] Ajouter le changeSet `quiz-7-quiz-name-trgm-unaccent-index` : `DROP INDEX IF EXISTS idx_quiz_name_trgm;` puis `CREATE INDEX idx_quiz_name_trgm ON quiz USING gin (plantaludum_unaccent(upper(name)) gin_trgm_ops);` — rollback qui **restaure l'expression d'avant correctif** (`upper(name) gin_trgm_ops`). Ne pas toucher `quiz-3`/`quiz-4`.
- [x] T103 [US-api4] [api] `quiz/src/main/kotlin/org/plantaludum/base/quiz/adapter/out/persistence/QuizPersistenceAdapter.kt` : déplacer le filtre `name` du Criteria vers une **pré-requête SQL brute** (motif déjà établi par `taxonId`) : `SELECT id FROM quiz WHERE plantaludum_unaccent(upper(name)) LIKE '%' || plantaludum_unaccent(upper(:pattern)) || '%'` avec `pattern = escapeLike(term)` ; ensemble vide → page vide sans toucher la requête principale ; sinon `where("id").in(nameQuizIds)` dans `buildCriteria` (le prédicat `where("name").like(...)` disparaît). L'authz, les autres filtres, le tri et la pagination restent inchangés ; `escapeLike` conservé tel quel.
- [x] T104 [US-api4] [api] Tests `QuizPersistenceAdapterArrowContractTest` : fixture « Espèces du jardin » ; `name=espece`/`ESPECES` → trouvé ; `name=pres` → « Flore des prés » trouvé ; terme accentué « espèce » → trouvé aussi ; jokers littéraux conservés avec accents (« 100% espèces ») ; absence de correspondance → `items` vide, `totalElements = 0`. Mettre à jour le test de migration : `pg_extension` contient `pg_trgm` **et** `unaccent`, la fonction wrapper existe, `pg_indexes` porte sur `plantaludum_unaccent(upper(name))` ; **les assertions d'échappement existantes restent inchangées**.
- [x] T105 [US-api4] [api] Vérification `EXPLAIN` **refaite sur la nouvelle expression** (base de mesure jetable ~200 000 lignes, même DDL, supprimée après) : terme sélectif → index trigram attendu ; terme non sélectif → seq scan légitime ; reconsigner la décision plans génériques dans le livrable de validation + `docs/liquibase-notes.md`.
- [x] T106 [US-api4] [api] Preuve de contrat intact : `git status --porcelain sdk/` vide ; `QuizSearchControllerTest`/`SearchQuizzesUseCaseTest` verts sans modification d'assertions ; `mvn -N liquibase:update` sur dev + vérifs SQL (`pg_extension`, fonction, `pg_indexes`, `EXPLAIN`).
- [x] T107 [US-api4] [api] Gate : `mvn -pl quiz -am test` puis **`mvn clean test`** depuis `api/` (caches `kotlin-ic` : `clean` exigé si une gate paraît trop rapide) ; commit `feat(quiz): make the name filter accent-insensitive with unaccent`.

**Checkpoint** : « espece » trouve « espèce » ; jokers toujours littéraux ; extension + wrapper + index réaligné présents sur toute base migrée ; `sdk/` byte-identique ; `mvn clean test` vert.

---

## Flow-back correctifs (après implémentation)

- [x] T110 [api] Cocher `specs/EXP-02A-rechercher-quiz/checklists/requirements.md` ; consigner les découvertes (rendu SQL final, EXPLAIN, repli éventuel) ; relecture manuelle spec ↔ plan ↔ tasks (le lead peut relancer un `/speckit.analyze` officiel).

---

## Implémentation des correctifs post-revue (2026-12-01)

- **T100–T102 (IDs consolidés le 2026-12-02, voir plus bas)** : changeSets `quiz-5-unaccent-extension` → `quiz-3-search-extensions`, `quiz-6-unaccent-dictionary-function` → `quiz-4-quiz-name-unaccent-function` (wrapper `plantaludum_unaccent`, `IMMUTABLE STRICT PARALLEL SAFE`, `SET search_path = pg_catalog, public`, dictionnaire qualifié `public.unaccent`), `quiz-7-quiz-name-trgm-unaccent-index` → `quiz-5-quiz-name-trgm-index` (index sur `plantaludum_unaccent(upper(name)) gin_trgm_ops`). Dictionnaire gelé documenté dans `docs/liquibase-notes.md`. **Rollback rejoué sur la base dev** (`rollbackCount=3`) : quiz-7 restaure l'index `upper(name)`, puis quiz-6 supprime la fonction, puis quiz-5 supprime l'extension — ordre index → fonction → extension, sans `CASCADE` ; `liquibase:update` les rétablit.
- **T103** : le filtre `name` passe en pré-requête SQL brute (`plantaludum_unaccent(upper(name)) LIKE '%' || plantaludum_unaccent(upper(:pattern)) || '%'`) avec `pattern = escapeLike(term)` ; ensemble vide → page vide sans requête principale ; sinon `where("id").in(nameQuizIds)`. Le prédicat Criteria `where("name").like(...)` a disparu ; authz, tri, pagination et autres filtres inchangés.
- **T104** : tests ajoutés — « espece »/« ESPECES » → « Espèces du jardin », « espèce » accentué → trouvé, « pres » → « Flore des prés », joker littéral `100%` conservé avec accents, absence de correspondance → page vide + `totalElements = 0`. Test de migration étendu : `pg_trgm` **et** `unaccent` présentes, `plantaludum_unaccent` `provolatile = 'i'`, index sur `plantaludum_unaccent(upper(name))`. Assertions d'échappement existantes inchangées.
- **T105 (EXPLAIN refait, base jetable 200 000 lignes, supprimée après)** : terme sélectif `%123457%` → `Bitmap Index Scan on idx_quiz_name_trgm` en plan custom **et** en plan générique forcé. Terme large `%e%` (100 % des lignes) → `Parallel Seq Scan` en plan literal, mais `Bitmap Index Scan` en plan générique forcé (724 ms contre 179 ms) : dégradation connue des plans génériques sur terme pathologique. **Décision maintenue : acceptation au volume MVP**, pas de `force_custom_plan` (le terme sélectif — cas réel — utilise l'index ; pgjdbc reste en plans custom jusqu'au `prepareThreshold`). À réévaluer si le catalogue grossit ou si des termes très larges deviennent fréquents.
- **T106** : `mvn -N liquibase:update` sur dev → changeSets appliqués ; vérifié : `unaccent 1.1`, fonction `IMMUTABLE` avec `search_path=pg_catalog, public`, index `plantaludum_unaccent(upper(name)) gin_trgm_ops`, `plantaludum_unaccent(upper('Espèces des prés')) = 'ESPECES DES PRES'`. Base dev toujours à 13 quiz. `git status --porcelain sdk/` vide.
- **T107** : `mvn -pl quiz -am test` vert (quiz **58 tests**) ; `mvn clean test` complet vert (voir rapport).
- **T110** : case cochée, checklist mise à jour, découvertes consignées (rendu SQL, EXPLAIN, dictionnaire gelé, repli privilèges).

---

## Nettoyage 2026-12-02 — changeSets consolidés

- **Autorisation user** : branche non mergée → les cinq changeSets intermédiaires (`quiz-3-pg-trgm-extension`, `quiz-4-quiz-name-trgm-index`, `quiz-5-unaccent-extension`, `quiz-6-unaccent-dictionary-function`, `quiz-7-quiz-name-trgm-unaccent-index`) sont fusionnés en trois :
  - `quiz-3-search-extensions` : `pg_trgm` + `unaccent`, rollback des deux extensions ;
  - `quiz-4-quiz-name-unaccent-function` : wrapper `plantaludum_unaccent` (`IMMUTABLE`, `search_path` épinglé, dictionnaire qualifié), rollback `DROP FUNCTION` ;
  - `quiz-5-quiz-name-trgm-index` : index GIN sur `plantaludum_unaccent(upper(name))`, rollback `DROP INDEX`.
- **Base dev réconciliée** : rollback des 5 changeSets EXP-02A (ordre index → fonction → extensions, sans `CASCADE`), puis `mvn -N liquibase:update` du changelog consolidé ; vérifié : `pg_trgm` + `unaccent`, fonction `IMMUTABLE`, index sur `plantaludum_unaccent(upper(name))`, et la requête `pres` retourne « Les fleurs des prés ».
- **Tests de présence** : inchangés (ils assertent les objets, pas les IDs) ; `docs/liquibase-notes.md` aligné sur les nouveaux IDs.

---

## Diagnostic V12 (2026-12-02)

- **Retour user** : « Quand je tape "pres", le quiz "Les fleurs des prés" ne ressort pas. »
- **Verdict** : le code de la branche fonctionne (`name=pres` → « Les fleurs des prés » sur le port scratch 8082, SQL dev OK, trace JDBC `plantaludum_unaccent(upper(name)) LIKE ...`). L'instance 8081 exécute un **jar quiz du 29 novembre** depuis `~/.m2` et a démarré sans sa configuration de sécurité (401 sur les routes `permitAll`, `server/target/classes` vide). Aucun correctif de code.
- **Preuves et procédure de relance** : `specs/EXP-02A-rechercher-quiz/diagnostic-v12-unaccent.md` (procédure : `liquibase:update`, `mvn -DskipTests install`, puis `SERVER_PORT=8081 mvn -pl server spring-boot:run`).

---

## Phase 7: Remplacement par le FTS natif PostgreSQL (2026-12-02, décision user — T140+, à implémenter)

**Contexte** : REVENu de décision user — « Utilise le FTS natif de PostgreSQL pour effectuer la recherche, on aura de meilleurs résultats, même si c'est que sur le champ titre, la recherche sera plus précise. Actuellement, si je recherche "pres fleur" le quiz "Les fleurs des prés" ne ressort pas. Ne pas choisir de langue (ex : 'french', 'english') dans la création des vecteurs. » Critère d'acceptation : **« pres fleur » DOIT retourner « Les fleurs des prés »**. Décisions fixées : **ET** tous les mots + **préfixe par mot** ; ordre **pertinence** (`ts_rank` DESC) puis `created_at` DESC ; **tolérance aux fautes NON** (`pg_trgm` et l'index trigram quittent le changelog consolidé) ; **`unaccent` conservé** (V12 acquis). Contrat HTTP inchangé (`sdk/` byte-identique). Détail : `plan.md` §Design F ; état vérifié + alternatives rejetées : `~/.claude-mem/deliverables/plantaludum/exp02a-fts-plan.md`.

- [x] T140 [US-api5] [api] Reconsolider le changelog `quiz/src/main/resources/db/changelog/quiz/db.changelog-quiz.yaml` : `quiz-3-unaccent-extension` (**`pg_trgm` supprimé** ; `CREATE EXTENSION IF NOT EXISTS unaccent` seul, rollback `DROP EXTENSION IF EXISTS`) ; `quiz-4-quiz-name-unaccent-function` **inchangé** (wrapper IMMUTABLE, dictionnaire qualifié gelé) ; **`quiz-5-quiz-name-search-fts`** nouveau : `ALTER TABLE quiz ADD COLUMN name_search tsvector GENERATED ALWAYS AS (to_tsvector('simple', plantaludum_unaccent(name))) STORED;` + `CREATE INDEX idx_quiz_name_search ON quiz USING gin (name_search);` — rollback `DROP INDEX IF EXISTS idx_quiz_name_search;` puis `ALTER TABLE quiz DROP COLUMN IF EXISTS name_search;`. Jamais `CASCADE` ; ordre de rollback global index+colonne → fonction → extension. La colonne générée est la décision plan retenue (toujours synchrone avec `name`, prédicat trivial, `EXPLAIN` lisible ; alternative rejetée : index d'expression, qui exige de répéter l'expression dans chaque requête).
- [x] T141 [US-api5] [api] Réconcilier la base dev : rollback des changeSets **actuels** (`liquibase:rollback -Dliquibase.rollbackCount=3` — `quiz-5-quiz-name-trgm-index`, `quiz-4`, `quiz-3-search-extensions`) puis `mvn -N liquibase:update` sur le changelog reconsolidé ; vérifs SQL : `pg_extension` = `unaccent` **seul**, `idx_quiz_name_trgm` **absent**, colonne `name_search` présente, `idx_quiz_name_search` GIN présent, `to_tsvector('simple', plantaludum_unaccent('Les fleurs des prés'))` contient les lexèmes `'pres'`/`'fleur'` (vérification manuelle du critère user).
- [x] T142 [US-api5] [api] `quiz/src/main/kotlin/org/plantaludum/base/quiz/adapter/out/persistence/QuizPersistenceAdapter.kt` : quand `criteria.name` est présent, exécuter la **branche SQL native** — (a) construire la `tsquery` **en SQL** : `SELECT COALESCE(string_agg(m[1] || ':*', ' & '), '') FROM regexp_matches(lower(plantaludum_unaccent(:term)), '[[:alnum:]]+', 'g') AS m` (tokens purement alphanumériques → anti-injection par construction ; `%`/`_`/ponctuation **inert**, plus d'échappement) ; (b) résultat vide → **page vide documentée** (`items` vide, `totalElements = 0`) ; (c) `SELECT COUNT(*)` natif avec le `WHERE` complet (tsquery + authz répliquée + filtres annexes + `taxonId`) → `totalElements` exact ; (d) `SELECT id … ORDER BY ts_rank(name_search, to_tsquery('simple', :q)) DESC, created_at DESC, id ASC LIMIT :limit OFFSET :offset` → ids de la page (ordre total, pages stables) ; (e) charger les entités par `jdbcAggregateOperations.findAll(id IN (ids de page) + authz)` (**défense en profondeur**) puis **réordonner en mémoire** sur l'ordre des ids ; (f) `sort`/`direction` ignorés quand `name` est présent (l'ordre de pertinence prime). **[EXP-02B, 2026-12-02 — Q6=C] : ce point est remplacé ; la branche FTS honore désormais un `sort` explicite, `sort` est nullable sans défaut (pertinence seulement quand il est absent). Voir `specs/EXP-02B-filtrer-trier-quiz/`.** Le chemin **sans** `name` (feed, autres filtres) reste Criteria inchangé.
- [x] T143 [US-api5] [api] Supprimer du chemin FTS ce qui n'a plus de raison d'être : la pré-requête `LIKE '%' || plantaludum_unaccent(upper(:pattern)) || '%'` et **`escapeLike`** (consigné en flow-back : il ne servait que le prédicat `LIKE`, supprimé ; `%`/`_` deviennent inert par tokenisation, plus littéraux).
- [x] T144 [US-api5] [api] Tests `QuizPersistenceAdapterArrowContractTest` : **critère user** « pres fleur » → « Les fleurs des prés » ; « pres » seul → trouvé ; accents (« espece » → « Espèces ») ; casse ; **ET strict** (un titre ne contenant qu'un des mots n'est PAS retourné) ; **préfixe** (« fleur » → « fleurs », « de » → « des ») ; **aucun mot valide** (`%_!` → page vide, `totalElements = 0`) ; **ordre** (pertinence avant récence : un titre « plus dense » bat un titre plus récent ; départage `created_at` ; clé finale `id`) ; pagination stable sur l'ordre de pertinence (page 0/1 sans doublon) ; **authz × `name`** (anonyme = GLOBAL uniquement ; connecté = GLOBAL + propres + FRIEND d'amis) ; `taxonId` + `name` combinés. Remplacer les tests de l'ère LIKE : « 100% fleurs » est trouvé par « 100 fleurs » **et** par « 100% fleurs » (ponctuation du titre neutralisée par le FTS aussi).
- [x] T145 [US-api5] [api] Test de migration mis à jour : `pg_extension` = `unaccent` **seul** (plus `pg_trgm`), fonction `plantaludum_unaccent` présente, colonne `name_search` générée, `idx_quiz_name_search` (GIN) présent, **aucun** `idx_quiz_name_trgm`. Puis `EXPLAIN` sur le chemin FTS (base de mesure jetable ~200 000 lignes, supprimée après) : `name_search @@ to_tsquery('simple', 'pres:* & fleur:*')` → `Bitmap Index Scan on idx_quiz_name_search` attendu ; plan consigné (livrable + notes).
- [x] T146 [US-api5] [api] Mettre à jour `docs/liquibase-notes.md` (tâche d'implémentation — le fichier n'est pas sous `specs/` et n'est pas édité par le plan de révision) : dictionnaire `unaccent` **gelé** (inchangé), **repli identité** si l'extension est refusée (la recherche par mots reste fonctionnelle, casse-insensible ; seuls les accents ne sont plus ignorés), **FTS = noyau PostgreSQL** (aucune extension supplémentaire), colonne générée (réécriture de table à la migration), retrait des notes `pg_trgm`/trigram (historique archivé).
- [x] T147 [US-api5] [api] Preuve de contrat intact : `git status --porcelain sdk/` vide ; `QuizSearchControllerTest`/`SearchQuizzesUseCaseTest` verts sans modification d'assertions (le paramètre `name` du contrat HTTP ne change pas — seule sa **sémantique** devient par mots, documentée en spec).
- [x] T148 [US-api5] [api] Gates : `mvn -pl quiz -am test` puis **`mvn clean test`** complet depuis `api/` (piège `kotlin-ic` : `clean` exigé si une gate paraît trop rapide) ; commit `feat(quiz): replace the name filter with native postgres full-text search`.
- [x] T149 [US-api5] [api] Relance de validation de l'instance locale : **`mvn -DskipTests install`** puis relance du serveur et curl health AVANT tout scénario (leçon du `diagnostic-v12-unaccent.md` : l'instance 8081 servait un jar `~/.m2` du 29 novembre — cause du faux V12 précédent).
- [ ] T150 [US-api5] [mobile-docs] Quickstart mobile (DOCS SEULEMENT, aucun code mobile) : réécrire **V12** sur le critère user — « pres fleur » → « Les fleurs des prés » ; « pres » seul → toujours trouvé ; mettre à jour les blocs de vérification SQL/curl du quickstart (FTS : `to_tsvector`/`ts_rank`/`EXPLAIN` GIN) ; rappeler la procédure de relance 8081 (`mvn -DskipTests install`, cf. diagnostic). Miroir : `mobile/specs/002-rechercher-quiz/tasks.md` T150.

**Checkpoint** : « pres fleur » retourne « Les fleurs des prés » (critère user) ; `%`/`_` inert par tokenisation ; ordre pertinence + départage récence, pages stables ; `pg_trgm` et l'index trigram absents du changelog ; `unaccent` seul en base ; `sdk/` byte-identique ; `mvn clean test` vert.

---

## Flow-back remplacement FTS (après implémentation)

- [x] T151 [api] Cocher les checklists ; consigner le SQL final, l'`EXPLAIN` FTS, la réconciliation dev et les replis éventuels ; relecture manuelle spec ↔ plan ↔ tasks — plus aucune attente « sous-chaîne » ni « trigram » vivante (le lead peut relancer un `/speckit.analyze` officiel).

---

## Implémentation du remplacement FTS (2026-12-02)

- **T140** : changelog reconsolidé — `quiz-3-unaccent-extension` (`unaccent` seul, `pg_trgm` retiré), `quiz-4-quiz-name-unaccent-function` inchangé, `quiz-5-quiz-name-search-fts` : `ALTER TABLE quiz ADD COLUMN name_search tsvector GENERATED ALWAYS AS (to_tsvector('simple', plantaludum_unaccent(name))) STORED;` + `CREATE INDEX idx_quiz_name_search ON quiz USING gin (name_search);` (rollback index puis colonne).
- **T141** : dev réconciliée — `liquibase:rollback -Dliquibase.rollbackCount=3` (quiz-5 trigram, quiz-4, quiz-3) puis `liquibase:update`. Vérifié : `pg_extension` = `unaccent` seul, `idx_quiz_name_trgm` absent, colonne `name_search` présente et peuplée (**13/13**), index `idx_quiz_name_search` GIN, vecteur `'des':3 'fleurs':2 'les':1 'pres':4` pour « Les fleurs des prés » ; re-run = 0 changeSet rejoué.
- **T142** : branche SQL native dans `QuizPersistenceAdapter.searchByFullText` — tsquery via `regexp_matches(lower(plantaludum_unaccent(:term)), '[[:alnum:]]+', 'g')` + `string_agg(m[1] || ':*', ' & ')`, `to_tsquery('simple', :tsQuery)` lié ; `COUNT(*)` natif ; page `ORDER BY ts_rank(...) DESC, created_at DESC, id ASC LIMIT/OFFSET` ; entités rechargées par `id IN (page)` + authz Criteria (défense en profondeur) puis réordonnées ; `sort`/`direction` ignorés quand `name` est présent *(remplacé par EXP-02B : tri explicite honoré)* ; chemin sans `name` inchangé.
- **T143** : `escapeLike` et la pré-requête `LIKE` supprimés — plus aucun usage de `LIKE` dans l'adapter (vérifié par grep) ; `%`/`_`/ponctuation inert par tokenisation, terme sans mot → page vide (`totalElements = 0`).
- **T144** : tests remplacés/ajoutés (17 tests adapter) — « pres fleur » → « Les fleurs des prés », « pres » seul, ET strict, préfixes (`fleur`, `de`), accents/casse, ponctuation inerte (`100 fleurs` **et** `100% fleurs` retrouvent les deux titres), `%_!` → page vide, ordre pertinence > récence > id, pagination stable (5 items, pages 0/1/2 sans doublon), authz × name (anonyme = GLOBAL seul ; connecté = GLOBAL + propre + FRIEND d'ami), `taxonId` + `name`.
- **T145** : test de migration — `pg_extension` = `unaccent` seul, fonction `IMMUTABLE`, colonne `name_search` `GENERATED ALWAYS`, index GIN `idx_quiz_name_search`, `idx_quiz_name_trgm` absent. EXPLAIN (base jetable 200 000 lignes, supprimée) : `Bitmap Index Scan on idx_quiz_name_search` pour terme sélectif et terme large (40 000 lignes), en plan literal, custom et générique forcé.
- **T146** : `docs/liquibase-notes.md` réécrit pour le FTS — dictionnaire gelé, repli identité, FTS = noyau PostgreSQL, colonne générée = réécriture de table, notes trigram archivées/supprimées.
- **T147** : `git status --porcelain sdk/` vide ; `QuizSearchControllerTest`/`SearchQuizzesUseCaseTest` verts sans modification d'assertions.
- **T148** : `mvn -pl quiz -am test` vert (quiz **61 tests**) ; `mvn clean test` complet vert (voir rapport) ; commit `feat(quiz): replace the name filter with native postgres full-text search`.
- **T149** : `mvn -DskipTests install` puis instance scratch servie depuis `~/.m2` (le chemin exact de l'instance utilisateur) : health 200 et `name=pres` → « Les fleurs des prés », `name=pres fleur` → idem, `name=%25_!` → page vide ; instance arrêtée après vérification. 8081 non touchée.
- **T151** : tâches cochées, checklist mise à jour, écart consigné — `name` vide/blanc/ponctuation → **page vide** (FR-025), supersède l'ancien scénario « aucun filtrage ».
