# Data Model — EXP-02B Filtrer et trier les quiz (tranche API)

**Date**: 2026-12-02 | Phase `speckit-plan` | **Statut : Approved** (Q4 = nouvelle valeur `QuizType.EDITORIAL` ; la colonne `quiz.origin` du draft est **abandonnée**).

## 1. Schéma — aucun DDL, un changeSet de données

`quiz.type VARCHAR(20) NOT NULL` n'a pas de contrainte CHECK : `EDITORIAL` (9 caractères) tient tel quel. Changesets existants : `quiz-1`, `quiz-2-search-indexes`, `quiz-3-unaccent-extension`, `quiz-4-quiz-name-unaccent-function`, `quiz-5-quiz-name-search-fts` → prochain : **`quiz-6-editorial-quiz-type`**.

```yaml
- changeSet:
    id: quiz-6-editorial-quiz-type
    author: celestin.besson
    comment: >
      EXP-02B: official Plantaludum quizzes get their own QuizType. The literal is
      UUID.nameUUIDFromBytes("plantaludum:editorial-author") (EditorialQuizzesSeeder),
      pinned by EditorialAuthorDriftTest.
    changes:
      - sql:
          sql: >
            UPDATE quiz SET type = 'EDITORIAL'
            WHERE type = 'USER_REGISTERED'
              AND author = '438bc830-df5e-3c75-baad-be64b1f08d1e'
              AND visibility = 'GLOBAL';
    rollback:
      - sql:
          sql: UPDATE quiz SET type = 'USER_REGISTERED' WHERE type = 'EDITORIAL';
```

- **Idempotent** : rejouer ne change rien (prédicat `type = 'USER_REGISTERED'`) ; base vierge → 0 ligne, le seeder écrit ensuite `EDITORIAL`.
- **Rollback** : exact tant qu'aucun `EDITORIAL` n'a été créé autrement que par le seeder (vrai par construction : l'API ne crée que du `USER_REGISTERED`).
- **Compatibilité version déployée** (constitution) : l'API actuelle (`main@eda69bd`) **ne lit pas** `EDITORIAL` (`QuizType.valueOf`) ⇒ déployer l'API EXP-02B **avant** d'appliquer `quiz-6` ; rollback : `liquibase rollbackCount 1` **avant** de redéployer l'ancienne API.
- **Index** : aucun ajouté (agrégats sans index `quiz_species.quiz_id` / `quiz_game.quiz_id`, `EXPLAIN` documenté ; index = évolution sur mesure).

## 2. Domaine et types

| Élément | Avant | Après |
|---|---|---|
| `QuizType` (`quiz-api/.../QuizDtos.kt`) | `USER_REGISTERED`, `SYSTEM_GENERATED` | + **`EDITORIAL`** ; `@Schema` : « USER_REGISTERED: created by a player (community). EDITORIAL: official Plantaludum quiz, always GLOBAL. SYSTEM_GENERATED: personal quiz generated for one user, never listed. » |
| Domaine `Quiz.kt` (sealed) | `UserRegisteredQuiz(author)`, `SystemGeneratedQuiz(assignedTo)` | + **`EditorialQuiz(author)`** : `of(...)` sans paramètre de visibilité, force `QuizVisibility.GLOBAL` ; réhydratation d'une ligne `EDITORIAL` non GLOBAL ⇒ `ValidationError` |
| `QuizMappers.toDtoOut` | `when` sur 2 sous-types | 3 sous-types ; `author` exposé pour `EditorialQuiz` (inchangé vs aujourd'hui) |
| `QuizPersistenceAdapter.toRegisteredQuiz` | `when (QuizType.valueOf(type))` 2 branches | 3 branches (compilation exhaustive) |
| `QuizSortField` (`QuizApi.kt`) | `NAME, CREATED_AT` | + **`POPULARITY, PLANT_COUNT`** |
| `SearchQuizzesQuery.sort` / `QuizSearchCriteria.sort` | `QuizSortField = CREATED_AT` | **`QuizSortField? = null`** |
| `QuizController.search` `sort` | `defaultValue = "CREATED_AT"` | `required = false`, pas de défaut ; description de la règle d'absence |

`CreateQuizDtoIn` ne porte pas de type : un utilisateur ne peut créer qu'un `USER_REGISTERED` (invariant inchangé).

## 3. Métrique de popularité (composant isolé — note utilisateur Q2)

```kotlin
// quiz/src/main/kotlin/org/plantaludum/base/quiz/adapter/out/persistence/ranking/QuizPopularityMetric.kt
/** Defines what "popular" means, as SQL yielding one (quiz_id, score) row per scored quiz. */
internal fun interface QuizPopularityMetric {
    /** A SELECT with exactly two columns, `quiz_id` and `score`; quizzes absent from it score 0. */
    fun scoreSql(): String
}

/** v1 (EXP-02B, Q2=A): completed games only — ABANDONED is ignored, like quiz_progression.times_played. */
internal class CompletedGamesPopularity : QuizPopularityMetric {
    override fun scoreSql() =
        "SELECT quiz_id, COUNT(*) AS score FROM quiz_game WHERE status = 'COMPLETED' GROUP BY quiz_id"
}
```

- Câblé dans `QuizPersistenceConfig` (`@Bean fun quizPopularityMetric(): QuizPopularityMetric = CompletedGamesPopularity()`) et injecté dans `QuizPersistenceAdapter`.
- **Extension future documentée** : favoris (`quiz_like`) ou composite = nouvelle implémentation (ex. `SELECT quiz_id, SUM(w) …` UNION des deux sources) + changement du bean ; aucune autre modification (adapter, contrat, mobile).
- Pas de paramètre utilisateur : le SQL est constant, aucune injection possible.
- `PLANT_COUNT` n'a pas de stratégie (définition stable) : `SELECT quiz_id, COUNT(DISTINCT taxon_id) AS score FROM quiz_species GROUP BY quiz_id`.

## 4. Sémantique des tris

```text
name absent, sort absent       : created_at DESC, id ASC                         (Criteria — inchangé)
name absent, sort NAME|CREATED_AT : <col> <dir>, id ASC                           (Criteria — inchangé)
name absent, sort POPULARITY|PLANT_COUNT : COALESCE(m.score,0) <dir>, created_at <dir>, id ASC   (SQL natif)
name présent, sort absent      : ts_rank DESC, created_at DESC, id ASC           (SQL natif — EXP-02A inchangé)
name présent, sort présent     : <expr> <dir>, created_at <dir>, id ASC          (SQL natif — Q6=C)
   <expr> : NAME → q.name ; CREATED_AT → q.created_at (le départage date est alors redondant, inoffensif) ;
            POPULARITY → COALESCE(pop.score,0) ; PLANT_COUNT → COALESCE(pc.score,0)
```

- Le départage `created_at` **suit la direction** (D2) ; `id ASC` est toujours la clé finale → ordre total.
- **Garantie** : ordre total déterministe à données figées ; pas d'instantané : un compteur qui change entre deux pages peut faire glisser un quiz (D1, assumé v1 ; le mobile dédoublonne).
- `PLANT_COUNT` n'est jamais restreint par `taxonId` (le filtre `taxonId` reste un `id IN (SELECT …)` séparé).

### Esquisse SQL (branche native unifiée)

```sql
-- page
SELECT q.id
FROM quiz q
LEFT JOIN (<metricSql>) m ON m.quiz_id = q.id          -- seulement pour POPULARITY / PLANT_COUNT
WHERE <filtres partagés sur q.*>                        -- name_search @@ …, type, visibility, author, dates, taxonId
  AND (<authz>)
ORDER BY <expr> <dir>, q.created_at <dir>, q.id ASC
LIMIT :limit OFFSET :offset;

-- total (pas de jointure : le tri ne filtre rien)
SELECT COUNT(*) FROM quiz q WHERE <filtres partagés> AND (<authz>);
-- puis rechargement défense en profondeur : id IN (page) + authorizationCriteria, réordonné en mémoire
```

`<dir>` n'est jamais interpolé depuis l'entrée brute : il vient de `SortDirection` (enum) ; `<expr>` vient d'un `when (QuizSortField)` ; `<metricSql>` d'un bean interne.

## 5. Contrat — `GET /api/v1/quizzes/search` (0.2.0 → 0.3.0)

| Élément | 0.2.0 | 0.3.0 |
|---|---|---|
| `type` | `USER_REGISTERED \| SYSTEM_GENERATED` | + `EDITORIAL` (description des 3 sens) |
| `sort` | `NAME \| CREATED_AT`, défaut `CREATED_AT` | `NAME \| CREATED_AT \| POPULARITY \| PLANT_COUNT`, **sans défaut** |
| `direction` | défaut `DESC` | inchangé |
| `name` (description) | « Case-insensitive substring match » (faux) | « Word-based full-text match (prefixes, accent- and case-insensitive); ranked by relevance unless `sort` is given » |
| `QuizDtoOut.type` | 2 valeurs | 3 valeurs — **rupture de lecture pour SDK 0.2.0** |
| `GET /api/v1/feed` | — | paramètres/enveloppe inchangés ; items peuvent être `EDITORIAL` |

## 6. Données dev après seeder enrichi (cible de validation)

| Élément | Cible |
|---|---|
| Quiz démo (`demo-quizzes`) | **30**, `created_at = base − i heures` (distincts), 4 à 10 espèces (pool de 33 taxons), noms faker |
| + éditoriaux (PROD seed en dev) | 3 `EDITORIAL` ⇒ 33 quiz ≥ 2 pages de 20 |
| Parties (`demo-quiz-games`, nouveau) | ~ 120 parties réparties non uniformément (ex. distribution décroissante sur 15 quiz, 0 sur les autres, ~ 20 % `ABANDONED`), sur 5 joueurs synthétiques, via `UserQuizGameApi.recordUserQuizGame` (progression cohérente) |
| Favoris (`demo-quiz-likes`, optionnel) | quelques likes via `UserQuizLikeApi` — non utilisés par v1 |

## 7. Ce qui ne bouge pas

- Chemin Criteria sans `name` pour `NAME`/`CREATED_AT`/absent : byte-identique.
- Tokenisation FTS, `unaccent`, colonne `name_search`, index GIN (EXP-02A).
- `QuizSearchPageDtoOut`, champs de `QuizDtoOut`, endpoints joueur (`quiz-games`, `quiz-likes`, `quiz-progression`), `GetFeedUseCase`.
