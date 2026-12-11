# Implementation Plan: 007-creer-quiz — Tranche API « Créer un quiz » (épinglage + documentation)

**Branch**: `feat/007-creer-quiz` (à créer en implement, depuis `main@4310cb7`) | **Date**: 2026-12-11 | **Statut**: **Approuvé le 2026-12-11** | **Spec**: [spec.md](./spec.md) | **Miroir**: `mobile/specs/007-creer-quiz/plan.md`

**Input**: `specs/007-creer-quiz/spec.md` (Approved, décisions D1..D6 du 2026-12-11).

## Summary

`POST /api/v1/quizzes` porte déjà tout le contrat. La tranche **n'écrit aucun code de production** : (1) un test web `QuizCreateTest` qui fige le contrat actuel, dont « mes quiz, toutes visibilités » via `search?author=` ; (2) la documentation du `POST` ; (3) une note de flow-back dans EXP-02C. Aucun endpoint, DTO, migration, SDK ni publication.

## Technical Context

**Language/Version**: Kotlin 2.3.21 / Java 21, Spring Boot 4, Maven multi-modules.
**Testing**: JUnit + AssertK + RestAssured + Testcontainers PostgreSQL (`server`, `BaseWebTest`, `FakeJwtDecoder`) ; motif `QuizSearchTest` / `QuizLikeTest`.
**Storage**: inchangé.
**Constraints**: contrat inchangé (FR-001) ; Docker requis pour les tests web.
**Scale/Scope**: 1 fichier de test nouveau, 2 fichiers de documentation modifiés.

## Constitution Check

| Gate | Statut |
|---|---|
| Chaîne Spec Kit | PASS — specify + décisions ; plan écrit ; checklist, tasks, analyze à suivre |
| Couches et frontières, ArchUnit | PASS — aucun code de production |
| Liquibase | PASS — aucun changeSet |
| Contrat OpenAPI + SDK | PASS — rien ne bouge ; SDK 0.6.0 expose déjà `createQuiz` |
| Permissions, erreurs précisées | PASS — spec §A, documentées (FR-003) |
| Tests | PASS — §Tests, §Gates |
| Périmètre MVP | PASS — création privée par défaut (côté client) ; Amis non exposé |

## Couverture des FR

| FR | Comment |
|---|---|
| FR-001 contrat inchangé | aucun fichier de `src/main` touché |
| FR-002 tests web | `QuizCreateTest` cas 1 à 8 — FR-004 est le cas 8, FR-002 (h) est replié sur le cas 1 |
| FR-003 docs | section « Creating a quiz » dans `docs/roles-and-permissions.md` |
| FR-004 « Créés » | `QuizCreateTest` cas 8 |
| FR-005 SDK | aucune régénération |
| FR-006 invariants | `MIN_SPECIES`, absence de `type`, auteur par JWT : inchangés, figés par les cas 1 et 3 |

## Fichiers touchés

```text
server/src/test/kotlin/org/plantaludum/base/web/integration/quiz/QuizCreateTest.kt   # NOUVEAU
docs/roles-and-permissions.md                                                       # + section POST /api/v1/quizzes
specs/EXP-02C-rechercher-quiz-par-auteur/spec.md                                     # + note croisée (author = caller + PRIVATE)
specs/007-creer-quiz/{spec,plan}.md
```

## Tests (`QuizCreateTest`)

Un helper local `body(name, visibility, species)` ; sujets de jeton propres à chaque cas (base partagée entre classes).

| # | Cas | Attendu |
|---|---|---|
| 1 | Payload valide, rôle `USER`, `PRIVATE`, 4 espèces dans un ordre non trié ; **aucun champ `author` dans le corps** (l'auteur vient du jeton) | `201` ; `type = USER_REGISTERED` ; `author` = sujet du jeton ; `assignedTo` **présent et `null`** (constaté au premier run : la réponse du `POST` n'applique pas `NON_NULL`) ; `species[].taxonId` dans l'ordre envoyé ; `createdAt == updatedAt` |
| 1 bis | Même payload + un champ `author` étranger (sonde T392, retenue) | `201` ; le champ est ignoré, `author` = sujet du jeton |
| 2 | `name = ""` | `400` |
| 3 | 3 espèces | `400`, message « at least 4 species » |
| 4 | `visibility = "NOPE"` | `400` |
| 5 | Les trois erreurs à la fois | `400` (statut seul : pas d'accumulation) |
| 6 | Sans jeton | `401` |
| 7 | Jeton sans rôle `USER` (précédent `QuizLikeTest`) | `403` |
| 8 | Un auteur crée un `GLOBAL` et un `PRIVATE` ; `search?author=<lui>` par l'auteur, par un tiers, puis anonyme | auteur : les deux ; tiers et anonyme : le `GLOBAL` seul |

Les `taxonId` factices (absents de `taxon`) servent dans tous les cas valides : l'invariant US1.5 est couvert par le cas 1, sans test dédié.

Non repris ici car déjà couverts : détail `404` d'un `PRIVATE` tiers (`QuizDetailTest`), like refusé (`QuizLikeTest`). Non figé volontairement : l'acceptation d'un nom blanc (documentée, pas à graver dans un test).

Aucun test unitaire nouveau. `CreateQuizUseCaseTest` couvre la création valide, `< 4` espèces et la visibilité inconnue, **pas** le nom vide : le 400 nom vide n'est prouvé que par le cas 2 web (checklist A-1).

## Documentation (FR-003)

Section dans `docs/roles-and-permissions.md` (en anglais, comme le fichier) : `POST /api/v1/quizzes`, rôle `USER` ; `401` anonyme, `403` sans rôle ; `400` pour nom vide, visibilité inconnue ou moins de 4 espèces (première erreur seulement) ; nom blanc accepté ; pas de longueur max ni d'unicité du nom ; taxons et observations non vérifiés ; seul `USER_REGISTERED` est créable, auteur issu du jeton ; visibilité : `GLOBAL` visible de tous, `PRIVATE` de l'auteur seul, `FRIEND`/`UNLISTED` selon la règle de lecture déjà décrite.

## Gates

1. `mvn -pl quiz -am test`.
2. `mvn -pl server -am test` (Testcontainers ; inclut `QuizCreateTest` et la non-régression des tests web).
3. Avant merge : `mvn clean test` depuis `api/` si le cache incrémental Kotlin est douteux.

## Branche et commits

`feat/007-creer-quiz`. Commits : `test(quiz): pin the quiz creation contract` ; `docs(quiz): document the quiz creation endpoint`. `git add` par chemins explicites : `.specify/presets/` et `.specify/workflows/.cache/` (non suivis, préexistants) ne sont pas embarqués.

## Risques

| Risque | Mitigation |
|---|---|
| Un test révèle un écart avec la spec (constats sur le nom blanc et l'absence d'accumulation faits par lecture du code, non exécutés) | le test fige le comportement observé ; flow-back dans la spec ; tout changement de code de production repasse par l'utilisateur |
| Base Testcontainers partagée | sujets de jeton uniques, assertions sur les ids créés |

## Hors périmètre

Code de production ; sélection d'espèces et validation des taxons (PLANT-35) ; brouillon ; longueur max et unicité du nom ; rejet du nom blanc ; accumulation des erreurs ; édition/suppression ; SDK et publication ; écran « Créés » (épic Profil).
