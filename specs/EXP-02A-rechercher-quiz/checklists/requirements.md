# Specification Quality Checklist: EXP-02A — Tranche API « Support d'optimisation du filtrage par titre (pg_trgm) »

**Purpose**: Validate specification completeness and quality before proceeding to planning
**Created**: 2026-12-01
**Updated**: 2026-12-01 (clarify résolu : Q1=B ; tranche réécrite en optimisation sans contrat ; plan + tasks écrits)
**Feature**: [spec.md](../spec.md)
**Statut**: spec validée ; `plan.md`, `tasks.md` écrits ; `implement` non lancé. **Remplace** le draft conditionnel « `query` + taxon-api + SDK 0.3.0 » (obsolète avec Q1=B).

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
- Chaîne : `specify` → `clarify` (résolu) → `plan` → `tasks` → auto-`analyze` (2026-12-01) ; `implement` **non lancé**.
