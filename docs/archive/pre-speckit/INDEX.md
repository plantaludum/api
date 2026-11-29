# Archive pré-Spec Kit — `api`

Ces documents sont **non normatifs** depuis l'adoption de Spec Kit (2026-11-29).
La matière normative vit dans `specs/NNN-*/` et `.specify/memory/constitution.md`.

Les documents d'architecture courants (`docs/modulith.md`, `docs/domains/`,
`docs/roles-and-permissions.md`, `docs/seeders.md`, `docs/liquibase-notes.md`) restent
en place : ils décrivent le code réel.

| Fichier | Date | Statut d'origine | Devenir dans Spec Kit |
|---|---|---|---|
| `specs/2026-07-03-taxon-module-design.md` | 2026-07-03 | design appliqué | règles `taxon`/`taxon-api` ; `VernacularName` explicitement hors périmètre |
| `specs/2026-07-04-observation-module-design.md` | 2026-07-04 | design appliqué | cache de métadonnées médias, ingestion eager+lazy ; contraint `ESP-*` |
| `specs/2026-07-04-user-module-cleanup-design.md` | 2026-07-04 | design appliqué | `HasRole` dans `user-api`, annotations côté `user` |
| `specs/2026-07-05-user-social-slice-design.md` | 2026-07-05 | design appliqué | amis/blocages ; profil public absent → hors MVP |
| `specs/2026-07-06-quiz-play-records-slice-design.md` | 2026-07-06 | design appliqué | partie terminale, score client, progression par quiz ; socle `JOU-04` |
| `specs/2026-07-08-seeder-system-design.md` | 2026-07-08 | design appliqué | seeders DEV/PROD ; hors features produit |
| `plans/2026-07-08-seeder-system.md` | 2026-07-08 | plan d'implémentation appliqué | n'entre pas dans une spec |
| `superpowers/specs/2026-07-11-quiz-search-design.md` | 2026-07-11 | implémenté (SDD) | `PagedResult`/`PageQuery`, authz de visibilité, tri stable ; socle `EXP-01` |
| `superpowers/plans/2026-07-11-quiz-search.md` | 2026-07-11 | plan d'implémentation appliqué | n'entre pas dans une spec |
| `superpowers/specs/2026-07-14-user-feed-design.md` | 2026-07-14 | implémenté | contexte `feed`, v1 read-through sans table ; socle `EXP-01` |

Synthèse des décisions extraites : `~/.claude-mem/deliverables/plantaludum/harvest-bmad-superpowers.md`.
