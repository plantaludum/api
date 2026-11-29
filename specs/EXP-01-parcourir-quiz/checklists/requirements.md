# Specification Quality Checklist: EXP-01 — Tranche API « Parcourir les quiz disponibles »

**Purpose**: Validate specification completeness and quality before proceeding to planning
**Created**: 2026-11-29
**Updated**: 2026-11-29 (prérequis API isolés de la spec mobile ; flow-back constitution cadré)
**Feature**: [spec.md](../spec.md)

## Content Quality

- [x] Pas de détail d'implémentation dans les exigences fonctionnelles (les chemins et types sont dans le plan et les tâches)
- [x] Centrée sur la valeur : un consommateur peut paginer, lire un nom vernaculaire, voir un catalogue anonyme
- [x] Périmètre explicite : tranche `api` uniquement, `NQ2`/`NQ3` renvoyés au mobile
- [x] Toutes les sections obligatoires complétées

## Requirement Completeness

- [x] Aucun marqueur de clarification non résolue (clarify hérité du mobile, Q1–Q5 + NQ1–NQ3)
- [x] Exigences testables et non ambiguës (chaque FR a un scénario ou un test nommé dans le plan)
- [x] Critères de succès mesurables et vérifiables par commande
- [x] Cas limites identifiés (page hors bornes, `size=0`, GBIF indisponible, plusieurs noms FRA, taxon existant, quiz < 4 espèces)
- [x] Périmètre borné (Out of Scope explicite : détail, favoris, jeu, cache, UI)
- [x] Dépendances et hypothèses identifiées (SDK 0.1.2, Postgres migré, API démarrée, GitHub Packages)

## Feature Readiness

- [x] Chaque exigence fonctionnelle a une couverture de tâche (`tasks.md` §Coverage)
- [x] Les scénarios couvrent les flux primaires (contrat, vernaculaire, seed, SDK)
- [x] Aucune exigence n'impose une modification du runtime de pagination
- [x] Aucun secret ni configuration locale dans `specs/` ou `.specify/`

## Notes

- Le constat P1 de l'analyze mobile (absence de spec EXP-01 côté `api`) est résolu par cette spec, son plan et ses tâches.
- La constitution `api` ligne 43 est factuellement fausse (« l'existant n'a pas d'enveloppe de pagination ») : le runtime renvoie `PagedResult`, l'écart est dans l'OpenAPI et le SDK. Correction prévue en flow-back (FR-023, T017).
- `MIN_SPECIES = 4` est appliqué à la reconstruction du domaine : un quiz seedé avec moins de 4 espèces devient illisible — d'où l'exigence FR-016.
- Ambiguïté résiduelle assumée : « au plus un nom vernaculaire par taxon et par langue » est une décision EXP-01 (PK `(taxon_id, language)`), pas une contrainte GBIF ; documentée en Assumptions.
