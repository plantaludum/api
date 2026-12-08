# Specification Quality Checklist: EXP-02C — Tranche API « Recherche de quiz par nom d'auteur + informations d'auteur optionnelles »

**Purpose**: Validate specification completeness and quality before proceeding to tasks
**Created**: 2026-12-07
**Updated**: 2026-12-07 (phase `speckit-checklist`, Spec Kit light — **vérification seule** : aucun fichier de `spec.md`/`plan.md` modifié, aucun code, aucune branche, aucun commit)
**Feature**: [spec.md](../spec.md)
**Plan**: [plan.md](../plan.md)
**Statut**: **Approved** (décisions gate 1 du 2026-12-06, Q1..Q6) ; `plan.md` écrit en phase `speckit.plan` ; **gate 2 approuvée le 2026-12-07** (amendements intégrés). La présente checklist consigne la couverture exigence → scénario → test planifié. **K-1, K-2, K-3, K-4, K-6 et K-7 ont été corrigés le 2026-12-07 par l'agent Plan** ; **K-5 (flow-backs amont) reste un point de clôture de fin de tranche** (voir §7).

## Content Quality

- [x] Focus sur le contrat observable et la sémantique (HTTP, FTS, visibilité, idempotence de la sync, versionnement SDK)
- [x] Toutes les sections obligatoires complétées (Décisions, État des lieux, User Scenarios, Edge Cases, FR, Key Entities, SC, Assumptions, Clarifications, Out of Scope, Traçabilité)
- [x] Décisions utilisateur Q1=A..Q6=A intégrées ; Q2=B et Q5=B — qui **inversent la recommandation A des drafts** — sont signalées comme telles (§Décisions actées, §Clarifications)
- [x] Aucun marqueur `[NEEDS CLARIFICATION]` ni décision produit ouverte
- [x] Exigences testables et non ambiguës ; l'ambiguïté de portée de FR-005 (**K-1**) a été levée le 2026-12-07 par l'agent Plan
- [x] Pas de détail d'implémentation hors des artefacts de livraison explicitement normés (changesets, `UserProfileApi`, `includeAuthor`, SDK) — assumé pour une tranche contractuelle
- [x] Périmètre borné (Out of Scope : recherche de personnes, autres attributs du miroir, webhook/SPI, filtres nouveaux, seed/migration au boot)

## Requirement Completeness

- [x] **Critère PLANT-50.1 (nom d'auteur dans la recherche)** couvert : US1 #1..#11, FR-001/FR-005/FR-006
- [x] **Critère PLANT-50.3 / PLANT-52 (paramètre booléen d'informations d'auteur)** couvert : US2 #1..#7, FR-007/FR-008
- [x] **Critère PLANT-50.2 côté API (nom disponible pour la carte)** couvert : US2 + US4, FR-008 (la carte elle-même est PLANT-51/mobile)
- [x] **Q2=B / Q3=A (miroir `user_profile`, valeur = `username`)** couvert : US3 #1..#10, FR-002/FR-003/FR-004, SC-007
- [x] **Q5=B (aucun backfill, `EDITORIAL` sans nom)** couvert : US1 #10, US4 #1/#2, FR-009
- [x] **« Temps réel » Q2=B** traduit en garantie mesurable (FR-003, SC-007) et limites assumées (§Contexte, plan §B) — « ≤ 15 s » **approuvé par l'utilisateur à la gate 2** (2026-12-07, plan C1)
- [x] **Frontière `quiz` → `user-api`** normée (FR-004) et testée par ArchUnit (plan §J)
- [x] **Seeders dev démontrables** couverts : US-T #1..#3, FR-011
- [x] **Contrat + SDK solidaires** couverts : US2 #5/#6, FR-010, plan §G
- [x] Success criteria mesurables (SC-001..SC-007)
- [x] Scénarios d'acceptation définis (US1 11, US2 7, US3 10, US4 3, US-T 3)
- [x] Edge cases identifiés (auteur sans miroir, jeton périmé, suppression + jeton valide, faux positifs, terme générique plafonné, fenêtre de déploiement, `plantaludum_unaccent` entre deux changelogs)
- [x] Dependencies/assumptions identifiées (pré-lancement sans backfill, périmètre `username` seul, Keycloak 26.0.1, compte de service hors dépôt, additivité 0.4.0)

## Feature Readiness

- [x] Chaque FR a un scénario et/ou un test/gate planifié — matrice §1 ; seules FR-010 et FR-013 sont des exigences de livraison/documentation (statut `traceable`)
- [x] Les scénarios couvrent les flux principaux (recherche combinée, enrichissement, parité Keycloak, officiels/générés, seeders)
- [x] Les invariants de constitution sont respectés (matrice §5)
- [x] Les flow-backs sont consignés **côté api** (EXP-02A élargie, EXP-02B complétée) — exécution restant planifiée en fin de tranche (§4, K-5)
- [x] Les décisions Q1..Q6 sont reflétées sans contradiction résiduelle détectée en substance (réserves de formulation K-1, K-3, K-4 **corrigées le 2026-12-07 par l'agent Plan** ; K-5 flow-backs reste une clôture de fin de tranche)

## Phase checklist — vérification des exigences (2026-12-07)

### 0. Vocabulaire des statuts

| Statut | Sens |
|---|---|
| `covered` | au moins un scénario d'acceptation **et** au moins un test planifié nommé (plan §J) |
| `testable` | scénario présent, preuve planifiée **partielle** (test simulé) ou **manuelle** (gate, `EXPLAIN`, diff) |
| `traceable` | pas de scénario direct ; exigence de livraison/documentation suivie par une gate ou un flow-back |

### 1. Matrice FR → décision → scénario → test planifié

| FR | Décision / défaut | Scénario(s) | Test / gate planifié | Statut |
|---|---|---|---|---|
| FR-001 | Q1=A (FTS titre OU auteur) | US1 #1..#5, #10, #11 | `QuizPersistenceAdapterArrowContractTest` étendu (OR, unions exactes, préfixe, casse, accents, ET multi-mots) ; `FullTextSearchTest` ; non-régression « pres fleur » | **covered** |
| FR-002 | Q2=B, Q3=A | US3 #1, US4 #1 | test migration dédié (table, colonne générée, index, rollback, idempotence) ; `UserProfilePersistenceAdapterArrowContractTest` | **covered** |
| FR-003 | Q2=B (« temps réel ») | US3 #1..#10 ; SC-007 | `RecordSeenUserUseCaseTest` (cache, garde `source_as_of`) ; `CatchUpUserProfilesUseCaseTest` ; `ReconcileUserProfilesUseCaseTest` ; `KeycloakAdminDirectoryTest` ; intégration rename ≤ intervalle | **covered** — K-7 corrigé le 2026-12-07 par l'agent Plan (tests de dégradation planifiés pour US3 #7 et la fenêtre « table absente ») |
| FR-004 | frontière de modules | US2 #4, US1 | `UserProfileApi` contract tests ; ArchUnit « `quiz` n'importe aucun type de `user` hors `user-api` » | **covered** |
| FR-005 | Q1=A, Q2=B | US1 #1..#5, #7, #11 | adapter étendu (OR confiné, authz dernier AND, `totalElements` exact) ; SQL identique à EXP-02A sans auteur ; `name=<auteur>` × `sort=POPULARITY` / `PLANT_COUNT` (union, total, ordre du tri) | **covered** — K-1 corrigé (OR auteur actif sous tri d'agrégat) |
| FR-006 | Q1=A | US1 #6 | adapter : ordre titre d'abord, départages `created_at DESC, id ASC`, pages stables ; `sort` explicite | **covered** |
| FR-007 | Q4=A | US2 #1, #2, #5, #7 | `QuizSearchControllerTest`, `FeedControllerTest` (défaut false, search + feed) | **covered** |
| FR-008 | Q4=A, Q5=B | US2 #1..#4, #7 | mapper `toDtoOut` (USER_REGISTERED / EDITORIAL / SYSTEM_GENERATED) ; web tests ; `getUsernames` groupé | **covered** |
| FR-009 | Q5=B | US1 #10, US4 #1, #2 | test migration « `quiz` inchangée » ; mapper `EDITORIAL ⇒ null` ; absence de backfill vérifiée | **covered** |
| FR-010 | Q4=A | US2 #5, #6 ; SC-004 | régénération solidaire + diff restreint + `QuizContractDriftTest` ; publication `sdk-v0.4.0` (gate sortante, plan §G) | **traceable** (livraison) |
| FR-011 | seeders dev | US-T #1..#3 | `DemoUserProfilesSeederTest` ; `DemoQuizzesSeederTest` étendu ; test de cohérence `server` ; `up`/`down` idempotents | **covered** |
| FR-012 | méta-exigence de tests | couvre FR-001..FR-011 | plan §J exhaustif (unitaires, Testcontainers, web, seeders, ArchUnit, anti-dérive) | **covered** |
| FR-013 | documentation (exigence gate 2) | — | plan §K (guide pas à pas `keycloak-profile-sync` : événements, client, compte de service, rôles, secret, vérification, limites) + plan §Flow-back/§I (`liquibase-notes`, `seeders`, `modulith`) ; vérification manuelle (guide suivi sur le Keycloak dev) | **traceable** (doc-only, livrable explicite) |

**Success criteria** : SC-001 `covered` (US1 + adapter/authz croisés) ; SC-002 `covered` (US2 + web tests) ; SC-003 `covered` (US4 #1 + test migration/rollback) ; SC-004 `traceable` (gate de publication) ; SC-005 `traceable` (gates Maven) ; SC-006 `testable` (`EXPLAIN` consigné + seeders) ; SC-007 `testable` (a/b par tests avec Keycloak simulé ; c par test unitaire de réconciliation — pas de mesure sur Keycloak réel).

### 2. Critères Linear

| Issue | Critère | Couverture API | Verdict |
|---|---|---|---|
| PLANT-50 | « prendre en compte le nom de l'auteur dans la recherche » | US1, FR-001/FR-005/FR-006 | couvert |
| PLANT-50 | « ajouter un paramètre booléen dans l'API pour les informations de l'auteur » | US2, FR-007/FR-008 | couvert |
| PLANT-50 | « voir l'auteur sur la carte si non système » | US2/US4 côté API (`authorName`, null pour `SYSTEM_GENERATED`/`EDITORIAL`) ; rendu carte = PLANT-51 | couvert (part API) |
| PLANT-52 | « paramètre booléen pour renvoyer les infos de l'auteur » | FR-007 (search + feed), FR-008 (`authorName` plat), SC-002 | couvert |

### 3. Décisions gate 1 — reflètement et contradictions

| Décision | Où (api) | Contradiction ? |
|---|---|---|
| Q1=A — `name` = titre OU `username` | §Décisions, FR-001/FR-005/FR-006, US1, plan §D, §Flow-back | aucune (ambiguïté de formulation FR-001, résolue par sa seconde moitié et US1 #5 — non bloquant) |
| Q2=B — miroir `user_profile` | §Décisions, FR-002/003/004, US3, plan §A/§B/§C ; « proposition A du draft » explicitement rejetée | aucune ; **limites assumées** (15 s tiers, `username` seul) approuvées à la gate 2 (plan C1/C3) |
| Q3=A — `username` | FR-002, US1 #1, plan §A/§H | aucune |
| Q4=A — `includeAuthor` false + `authorName` plat + SDK 0.4.0 | FR-007/FR-008/FR-010, US2, plan §E/§G | aucune |
| Q5=B — badge « Officiel » sans nom, aucun backfill | §Décisions, FR-009, US1 #10, US4, plan §F (« `EditorialQuizzesSeeder` inchangé ») | aucune ; l'ancien changeset de backfill est explicitement abandonné |
| Q6=A — (mobile) nom brut + icône | §Décisions (aucun impact API), §Traçabilité | aucune |

### 4. Flow-backs

| Flow-back | Consigné côté nouvel artefact (api) | État du document amont |
|---|---|---|
| EXP-02A « titre seul » élargi | spec §Traçabilité + plan §Flow-back + plan §D (tokenisation partagée) | **non encore appliqué** : `EXP-02A-rechercher-quiz/spec.md` porte toujours Q1=B « titre seul » (l. 202, 219) — exécution prévue « fin de tranche » (**K-5**) |
| EXP-02B « aucun nom d'auteur exposé » complété par `authorName` | spec §Traçabilité + plan §Flow-back | **non encore appliqué** : le « nom d'auteur » figure encore dans l'Out of Scope d'EXP-02B (`spec.md` l. 154) (**K-5**) |
| EXP-01 (enveloppe/permissions) | spec §Traçabilité + plan §Flow-back | **repris au plan §Flow-back le 2026-12-07 par l'agent Plan** (**K-6 corrigé**) |
| Docs (`liquibase-notes`, `keycloak-profile-sync`, `seeders`, `modulith`) | FR-013 + plan §K/§Flow-back | prévus (fichiers non encore créés — normal en phase plan) |

### 5. Invariants de constitution

| Invariant | Où | Verdict |
|---|---|---|
| Liquibase **jamais au boot** (Spring Boot 4 sans autoconfig ; `mvn -N liquibase:update`) | FR-002, SC-003, plan §A/§I ; recoupé `docs/liquibase-notes.md` l. 8-37 et `application.yml` (change-log inerte) | **respecté** |
| Rollbacks **sans CASCADE** | FR-002, SC-003, plan §A (`user-profile-1` rollback vide documenté ; protection d'ordre) | **respecté** |
| Seeders CLI-only, pas au boot | FR-011, plan §H ; ordre 20 avant `demo-quizzes` (30), `down` inversé | **respecté** |
| Frontières de modules Maven (`*-api`, `adapter.out.module`, `config`) | FR-004, plan §C ; précédent `FriendshipApi` recoupé dans `user-api` | **respecté** |
| OpenAPI + SDK régénérés **ensemble**, SDK publié **avant** validation mobile | FR-010, SC-004, plan §G ; publication sous go explicite | **respecté** (procédure manuelle, `release.sh` écarté — C9) |
| Aucun secret dans `specs/`/dépôt | FR-003, plan §B (`client-secret` par variable d'environnement) | **respecté** |
| ArchUnit conservé/renforcé | plan §Constitution Check + §J | **respecté** |

### 6. Couverture des tests planifiés — points non couverts

- [x] Miroir : upsert conditionnel, garde d'horodatage, cache, tokenisation des séparateurs — plan §J
- [x] Rattrapage : événements → relecture d'état, 404 ⇒ suppression, scan incomplet, garde 50 %, curseur monotone — plan §J
- [x] Recherche : OR titre/auteur, préfixe, casse, accents, ET multi-mots, ordre, pages, `totalElements` — plan §J
- [x] Authz × nom d'auteur (anonyme, PRIVATE, FRIEND, auteur, combinaisons `type`/`taxonId`/`sort`) — plan §J
- [x] `includeAuthor` true/false × search/feed ; `EDITORIAL`/`SYSTEM_GENERATED` ⇒ null ; pas de lecture miroir si false — plan §J
- [x] Migration/rollback/idempotence + `quiz` inchangée ; ArchUnit ; anti-dérive OpenAPI et `plantaludum_unaccent` — plan §J
- [x] `name=auteur` × tri d'agrégat (`POPULARITY`/`PLANT_COUNT`) : test croisé ajouté au plan — **K-1 corrigé le 2026-12-07 par l'agent Plan**
- [x] US3 #7 (configuration admin absente ⇒ boot OK + WARN + voie JWT seule) et fenêtre « table `user_profile` absente » : tests de dégradation ajoutés au plan — **K-7 corrigé le 2026-12-07 par l'agent Plan**

### 7. Défauts constatés — état après corrections du 2026-12-07

- **K-1 — Moyenne — portée de FR-005 ambiguë sur les tris d'agrégat.** FR-005 impose le OU `author IN (…)` dans la clause FTS puis termine par « les chemins sans `name` (Criteria) et les **tris d'agrégat restent inchangés** ». Le plan (§D.2/§D.4) applique bien la branche auteur aux tris d'agrégat (le `sqlFilter` est partagé) ; la formulation de la FR peut être lue comme « pas de branche auteur sous tri d'agrégat ». Aucun test planifié ne verrouille `name=auteur × sort=POPULARITY|PLANT_COUNT`. Lieu : `spec.md` §FR-005 (l. 168), `plan.md` §J (l. 277). Action suggérée (lead) : préciser que « inchangés » porte sur l'`ORDER BY` d'agrégat, et ajouter le test croisé. → **Corrigé le 2026-12-07 par l'agent Plan** (formulation de FR-005 précisée, test croisé agrégat ajouté au plan §J).
- **K-2 — Faible — traçabilité SC-007 mal référencée.** US-T et FR-011 se disent « rattachés à SC-007 », mais SC-007 est la **parité Keycloak** ; le critère de seeder est **SC-006** (qui cite lui-même « SC-007 d'EXP-02B »). La couverture réelle de FR-011 (US-T + tests §H.5) n'est pas en cause. Lieu : `spec.md` l. 134, 174 (cf. SC-006 l. 195, SC-007 l. 196). → **Corrigé le 2026-12-07 par l'agent Plan** (renvoi vers SC-006).
- **K-3 — Faible — état des lieux feed imprécis.** « items = `QuizDtoOut` tel quel » : le feed renvoie `FeedItemDtoOut(type=QUIZ, quiz=QuizDtoOut)` (vérifié `feed-api/.../FeedDtos.kt` l. 17-20, `GetFeedUseCase.kt` l. 84). Aucun impact sur les FR ni sur le plan (l'enrichissement reste dans `SearchQuizzesUseCase`), mais la phrase induit en erreur sur la forme du contrat. Lieu : `spec.md` §État des lieux (l. 55). → **Corrigé le 2026-12-07 par l'agent Plan** (forme du feed rectifiée).
- **K-4 — Faible — US4 #2 mélange `EDITORIAL` et `SYSTEM_GENERATED`.** « `authorName` est null (l'auteur éditorial et `assigned_to` ne fuient pas) » : un quiz `SYSTEM_GENERATED` n'a pas d'auteur éditorial (son `author` est NULL ; `assigned_to` le remplace), l'auteur éditorial concerne `EDITORIAL`. US2 #3 et US4 #1 couvrent correctement les deux cas ; seule la parenthèse est confuse. Lieu : `spec.md` l. 129. → **Corrigé le 2026-12-07 par l'agent Plan** (les deux cas sont distingués).
- **K-5 — Faible (process) — flow-backs amont non encore appliqués.** EXP-02A (api et mobile 002) porte toujours « titre seul » et mobile 003 porte toujours FR-016/US4 #8 « pas de nom d'auteur » ; l'exécution est planifiée en fin de tranche (api plan §Flow-back, mobile plan §Flow-back) et la checklist mobile 003 cite encore FR-016 comme couverte. Tant que ce n'est pas fait, la lecture croisée des specs est contradictoire. **Ce n'est pas un défaut du plan** (étape tracée) : **toujours ouvert, point de clôture de fin de tranche** (inchangé au 2026-12-07).
- **K-6 — Faible — liste de flow-backs non alignée spec ↔ plan.** La spec §Traçabilité (l. 231) inclut `specs/EXP-01-parcourir-quiz/` (enveloppe/permissions) ; le plan §Flow-back (l. 298-304) ne le reprend pas. À trancher (le feed gagne un paramètre ⇒ EXP-01 est probablement concernée). → **Corrigé le 2026-12-07 par l'agent Plan** (EXP-01 repris au plan §Flow-back).
- **K-7 — Faible — chemins de dégradation sans test.** US3 #7 (absence de compte de service ⇒ démarrage sans échec + WARN + voie JWT seule) et le comportement du scheduler/réconciliation de démarrage pendant la fenêtre « API déployée, table `user_profile` absente » (plan §I, l. 234) ne sont couverts ni par FR-012 ni par §J ; SC-007(c) n'est mesuré que sur un scan simulé. Preuve attendue : test de configuration (secret vide) + test « table absente ⇒ WARN, pas de crash ». → **Corrigé le 2026-12-07 par l'agent Plan** (tests de dégradation ajoutés au plan §J).
- **Info — FR-001, première phrase.** « chaque mot … dans le titre **ou** dans le `username` » pourrait se lire comme un ET multi-champs ; la seconde moitié de la FR et US1 #5 fixent le contraire (ET au sein d'un champ, OU entre champs), conformément au plan §D.2. Aucune action requise, mention pour la revue de spec.

### 8. Ce qui a été lu pour vérifier

- `api/specs/EXP-02C-rechercher-quiz-par-auteur/spec.md` (234 l.) et `plan.md` (324 l.), intégralement.
- `mobile/specs/004-rechercher-quiz-par-auteur/spec.md` (176 l.) et `plan.md` (192 l.), intégralement (miroir des décisions, flow-backs, SDK, i18n).
- Specs antérieures citées : `api/specs/EXP-02A-rechercher-quiz/spec.md` (Q1=B, l. 202/219), `api/specs/EXP-02B-filtrer-trier-quiz/spec.md` (Out of Scope « nom d'auteur », l. 154), `mobile/specs/002-rechercher-quiz/spec.md` (Q1=B « titre seul »), `mobile/specs/003-filtrer-trier-quiz/spec.md` (FR-016 l. 142, US4 #8 l. 108, Clarifications l. 194).
- Checklists de convention : `api/specs/EXP-02B-filtrer-trier-quiz/checklists/requirements.md`, `mobile/specs/003-filtrer-trier-quiz/checklists/requirements.md`.
- Constitutions : `api/.specify/memory/constitution.md` (l. 25-54), `mobile/.specify/memory/constitution.md` (l. 25-57), `api/AGENTS.md`.
- Issues Linear **PLANT-50**, **PLANT-52** (critères lus) et **PLANT-51** (miroir mobile).
- Code recoupé en lecture seule : `QuizPersistenceAdapter` (tokenisation `lower(plantaludum_unaccent(:term))` + `regexp_matches '[[:alnum:]]+'`, l. 121-195), `QuizDtos.kt` (`author: String?`), `KeycloackJwtAuthenticationConverter` (`preferred_username`, `Jwt` disponible), `Quiz.kt` (`UserRegisteredQuiz`/`EditorialQuiz`/`SystemGeneratedQuiz`), `FriendshipApi` (motif du contrat `user-api`), `feed-api/FeedDtos.kt` + `GetFeedUseCase`, changelogs `user` (`friendship`/`block`) et master (ordre `quiz` → `user`), `application.yml` + `docs/liquibase-notes.md` (Liquibase inerte au boot, Spring Boot 4), `DemoQuizzesSeeder` (`UuidGenerator.nextId()`), `EditorialQuizzesSeeder` (3 quiz), `common/seeder/Seeder` (ordre), `sdk/build.gradle.kts` (`0.4.0`), `mobile/gradle/libs.versions.toml` (`0.3.0`), `PlantaludumDatabase` (v2), schéma Room `2.json`, `QuizEntity`, `QuizMapper`, `QuizCacheMapper`.

## Notes

- Vérification faite par lecture croisée spec ↔ plan ↔ spec mobile ↔ issues Linear ↔ constitution ↔ code (lecture seule). Aucun fichier hors `checklists/` écrit ; aucun commit, aucune branche.
- Les FR-010 et FR-013 sont `traceable` par nature : FR-010 est une gate de livraison (régénération + publication), FR-013 une exigence documentaire. Ce ne sont pas des FR sans preuve.
- Points soumis à la gate 2, plan approuvé le 2026-12-07 (consignés au plan, non des défauts) : mécanisme de sync et borne 15 s (C1, **approuvé le 2026-12-07**), périmètre `username` seul (C3), plafond 500 ids (C2), ordre combiné (C5), `plantaludum_unaccent` (C6), procédure de tag SDK (C9).
- **Corrections du 2026-12-07 (agent Plan)** : K-1, K-2, K-3, K-4, K-6 et K-7 corrigés en place dans `spec.md`/`plan.md`. **K-5** (flow-backs EXP-02A/EXP-02B/EXP-01 non encore appliqués en amont) reste un point de clôture de fin de tranche ; il ne remet pas en cause le plan.

## Clôture implement (2026-12-07/08)

- **K-5 fermé** : flow-backs appliqués — `specs/EXP-02A-rechercher-quiz/spec.md` + `plan.md` (§Révision EXP-02C : `name` = titre OU `username`), `specs/EXP-02B-filtrer-trier-quiz/spec.md` (Out of Scope annoté + §Révision : `authorName` sur demande), `specs/EXP-01-parcourir-quiz/spec.md` (§Révision : `includeAuthor` sur le feed). Docs : `docs/keycloak-profile-sync.md` (FR-013), `docs/liquibase-notes.md`, `docs/seeders.md`, `docs/modulith.md`.
- Preuves des FR/SC : `tasks.md` §Implémentation (gates, curls, EXPLAIN, gate 5, diff SDK).
