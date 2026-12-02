# Specification Quality Checklist: EXP-02A — Tranche API « Support d'optimisation du filtrage par titre (pg_trgm) »

**Purpose**: Validate specification completeness and quality before proceeding to planning
**Created**: 2026-12-01
**Updated**: 2026-12-01 (clarify résolu : Q1=B ; tranche réécrite en optimisation sans contrat ; plan + tasks écrits)
**Feature**: [spec.md](../spec.md)
**Statut**: implémentée (2026-12-01) — spec validée, `plan.md`/`tasks.md` exécutés (T001–T040 puis correctifs T100–T110), gates vertes, flow-back consigné. **Remplace** le draft conditionnel « `query` + taxon-api + SDK 0.3.0 » (obsolète avec Q1=B).

## Content Quality

- [x] No implementation details (languages, frameworks, APIs)
- [x] Focused on user value and business needs
- [x] Written for non-technical stakeholders
- [x] All mandatory sections completed

## Requirement Completeness

- [x] No [NEEDS CLARIFICATION] markers / no open product decisions remain
- [x] Requirements are testable and unambiguous
- [x] Success criteria are measurable
- [x] Success criteria are technology-agnostic (no implementation details)
- [x] All acceptance scenarios are defined
- [x] Edge cases are identified
- [x] Scope is clearly bounded (zéro contrat ; périmètre = extension + index + échappement + vérification)
- [x] Dependencies and assumptions identified

## Feature Readiness

- [x] All functional requirements have clear acceptance criteria
- [x] User scenarios cover primary flows
- [x] Feature meets measurable outcomes defined in Success Criteria
- [x] No implementation details leak into specification

## Notes

- **Ancienne version obsolète** : le draft du kickoff supposait Q1=A (paramètre `query`, capacité `taxon-api`, SDK 0.3.0). Q1=B l'annule ; cette version est la **tranche retenue** : `pg_trgm` + index GIN trigram sur `quiz.name` + échappement des jokers, **sémantique inchangée**, **zéro changement de contrat**.
- **Interprétation de la note utilisateur** rendue explicite (« Postgres FTS » → `pg_trgm` sans `tsvector`, car un bascule FTS changerait la sémantique de correspondance du filtre existant) : visible dans spec.md (§Input, §Assumptions) et plan.md (§Design A, §Risques).
- **Risques documentés** : privilèges `CREATE EXTENSION` en production (repli FR-010), plans génériques des requêtes préparées vs extraction de trigrammes (décision lors de la vérification `EXPLAIN`), alignement de l'expression d'index sur le prédicat réellement émis (vérifié, pas supposé).
- **Échappement = changement de comportement assumé** (les jokers `%`/`_` étaient avant des jokers SQL, défaut traité ici) : consigné en spec (FR-002, §Assumptions) pour le flow-back, pas de dérive silencieuse.
- Chaîne : `specify` → `clarify` (résolu) → `plan` → `tasks` → auto-`analyze` (2026-12-01) → `implement` (2026-12-01, branche `feat/exp-02a-rechercher-quiz`).
- **Flow-back d'implémentation (correctifs post-revue, 2026-12-01)** : filtre `name` insensible aux accents via `unaccent` + wrapper IMMUTABLE `plantaludum_unaccent` (dictionnaire qualifié, `search_path` épinglé, dictionnaire **gelé** — documenté dans `docs/liquibase-notes.md`) ; prédicat et index réalignés sur `plantaludum_unaccent(upper(name))` (changeSets consolidés `quiz-3-search-extensions` / `quiz-4-quiz-name-unaccent-function` / `quiz-5-quiz-name-trgm-index`) ; pré-requête SQL brute avec `escapeLike` conservé ; EXPLAIN refait (sélectif → index, large → seq scan en plan custom, bitmap plus lent en plan générique) et décision plans génériques maintenue (acceptation MVP) ; `sdk/` byte-identique ; gates `mvn -pl quiz -am test` (58) et `mvn clean test` vertes.

## Correctifs post-revue utilisateur (2026-12-01 — implémentés)

- **« Utiliser unaccent dans la recherche »** : le filtre `name` devient **insensible aux accents** — nouveau **comportement attendu** (FR-012..FR-018), plus une limitation. Extension `unaccent` et `pg_trgm` (`quiz-3-search-extensions`) + wrapper IMMUTABLE `search_path` épinglé (`quiz-4-quiz-name-unaccent-function`) + prédicat en pré-requête SQL brute et index sur `plantaludum_unaccent(upper(name))` (`quiz-5-quiz-name-trgm-index`), changeSets consolidés le 2026-12-02 ; échappement des jokers conservé ; contrat HTTP inchangé ; tâches T100+.
- L'entrée « Out of scope : normalisation d'accents » de la spec est **retirée** (l'utilisateur l'a ordonnée) ; les specs mobiles (FR-008, edge cases, contrat, quickstart) sont mises à jour en miroir.
- Décisions de plan **contestables à la relecture** : wrapper IMMUTABLE avec dictionnaire qualifié (vs désaccentuation applicative) ; pré-requête `id IN` (vs réécriture native complète) ; gel du dictionnaire `unaccent` après création de l'index.

## Remplacement par le FTS natif (2026-12-02 — décision user, implémenté)

- **Directive user** : « Utilise le FTS natif de PostgreSQL… on aura de meilleurs résultats… Ne pas choisir de langue » → configuration **`simple`** (ni stemming ni mots vides). **Critère d'acceptation : « pres fleur » DOIT retourner « Les fleurs des prés ».** Encodé en **FR-019..FR-031** (recherche par mots, ET + préfixe, `ts_rank` + `created_at`, `pg_trgm` sorti du changelog, `unaccent` conservé, `%`/`_` inert, page vide sans mot valide) ; SC-009/010/011.
- Les FR-002/003/004/008/009/015/017/018 sont marquées **supersédées** en place (ère LIKE/trigram) ; FR-012/013/014 (unaccent, wrapper, repli identité) restent en vigueur.
- Décisions de plan **contestables à la relecture** : colonne **générée STOCKÉE** (vs index d'expression) ; tokenisation **en SQL** (vs applicative) ; branche **native** quand `name` est présent avec authz répliquée (vs pré-requête d'ids + Criteria sans pagination, qui chargerait toutes les entités correspondantes) ; deux instructions natives COUNT+page (vs fenêtre `COUNT(*) OVER()`) ; `ts_rank` poids par défaut (vs `ts_rank_cd`) ; `sort`/`direction` ignorés quand `name` est présent.
- Tâches **T140–T151** ; miroir mobile : T140–T150 dans `mobile/specs/002-rechercher-quiz/tasks.md` (Phase 12) — hors périmètre de cette tranche api.
- **Flow-back d'implémentation FTS (2026-12-02)** : changelog reconsolidé (`quiz-3-unaccent-extension` seul, `quiz-4` inchangé, `quiz-5-quiz-name-search-fts` colonne générée + GIN) ; dev réconciliée (rollback puis update, 13/13 vecteurs, re-run idempotent) ; branche SQL native (tsquery tokenisée en SQL, COUNT + page `ts_rank`/`created_at`/`id`, authz répliquée + défense en profondeur) ; `escapeLike` supprimé ; EXPLAIN 200k → `Bitmap Index Scan on idx_quiz_name_search` (custom et générique) ; tests adapter 17, quiz 61, `mvn clean test` vert ; `sdk/` byte-identique. Écart assumé : `name` vide/blanc/ponctuation → page vide (FR-025), supersède l'ancien « aucun filtrage ».
