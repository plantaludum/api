# Specification Quality Checklist: EXP-04 — Tranche API « Détail d'un quiz » (endpoint dédié, read-through GBIF, PLANT-59)

**Purpose**: Validate specification completeness and quality before proceeding to tasks
**Created**: 2026-12-09
**Updated**: 2026-12-09 (phase `speckit-checklist`, Spec Kit light — aucun code, aucune branche, aucun commit ; les `checklists/` sont écrits, puis les **amendements lead du 2026-12-09** sont appliqués à `spec.md`/`plan.md` : `occurrenceID` = 6ᵉ champ SDK, statut 5xx, garde média sur `refreshAll` + exception `id 201`, « jusqu'à 3 images »)
**Feature**: [spec.md](../spec.md)
**Plan**: [plan.md](../plan.md)
**Statut**: **Specified** (décisions D1..D10 de la revue de spec du 2026-12-09) ; plan arrêté à la **gate 2** (C-A1..C-A9) — `plan.md` porte encore « PROPOSÉ », attendu (A-8). La checklist consigne la couverture exigence → scénario → test planifié. **Les 4 écarts A-1..A-4 sont arbitrés par le lead le 2026-12-09 et leurs amendements appliqués à `spec.md`/`plan.md`** ; **4 notes restantes (A-5..A-8)** ; **aucun défaut bloquant pour `tasks`**.

## Content Quality

- [x] Focus sur le contrat observable (endpoint public borné, 404 non révélateur, DTO du détail, read-through GBIF borné, schéma et backfill) et sur les frontières de modules
- [x] Sections obligatoires complétées (Décisions D1..D10, Contexte, État des lieux, Verdict de contrat, User Scenarios US1..US4, FR-001..FR-015, Hors périmètre, Flow-back, Points ouverts) — **sans sections `Key Entities`, `Success Criteria` ni `Assumptions` numérotées** ; les critères d'acceptation des US en tiennent lieu (A-7)
- [x] Décisions utilisateur du 2026-12-09 (D1..D10) intégrées, y compris la note « les images d'espèce sont des médias d'observation » qui **annule explicitement** la Q2 du draft (« repli cache-only ») : la contradiction est écrite, pas masquée
- [x] Aucun marqueur `[NEEDS CLARIFICATION]` ; les points ouverts (observation `id 201`, `top-up-below` 1 vs 3, plafond 20 vs 10) sont explicitement signalés au lead (§Points ouverts) et non déguisés en certitudes
- [x] Exigences testables et non ambiguës ; les deux réserves de testabilité (statut d'un échec d'amis, fallback `occurrenceID`) sont **arbitrées et appliquées** (A-1, A-3)
- [x] Pas de détail d'implémentation hors des artefacts explicitement normés (nom de changeSet, propriétés `observation.enrichment.detail.*`, versions SDK) — assumé pour une tranche de contrat + schéma
- [x] Périmètre borné (Out of Scope : jeu, `isLiked`, pagination du détail, partage, organe, exposition de `source_url`, reverse geocoding, nom de pays localisé serveur, multi-`taxonKey`, nettoyage automatique de `id 201`, cache HTTP)
- [x] Aucun secret ni configuration locale dans `specs/`

## Requirement Completeness

- [x] **PLANT-46 — consulter le détail avant de s'engager** couvert : US1, FR-003/FR-004/FR-005, endpoint `GET /api/v1/quizzes/{id}/detail`
- [x] **PLANT-46.1 — lancer une partie depuis l'écran** couvert **par exclusion explicite** : D3, US4, « aucun changement serveur » (miroir mobile FR-007)
- [x] **PLANT-46.2 — favori visible et modifiable depuis l'écran** couvert **par exclusion explicite** : US4, « aucun endpoint nouveau, pas d'`isLiked` » (EXP-05 Q6=A ; miroir mobile FR-006)
- [x] **PLANT-59 — event hour** couvert : FR-009 (`eventTime`), US3 #1/#2/#5
- [x] **PLANT-59 — more precise location name** couvert : FR-009 (D2, précédence `locality` > `verbatimLocality` > `stateProvince`), US3 #1/#2 ; réponse à la question de l'utilisateur (« oui, sans reverse geocoding ») consignée au §Contexte
- [x] **PLANT-59 — institution code** couvert : FR-009 (`institutionCode`), US3 #1
- [x] **PLANT-59 — URL de référence** couvert : FR-009 (`sourceUrl` = `references`), stockée et **non exposée** (D6, US3 #6)
- [x] **PLANT-59 — supprimer `country`** couvert : FR-010 (`observation-4`), US3 #4, rollback documenté
- [x] **Fuite de visibilité de `GET /quizzes/{id}` fermée** couverte : FR-001/FR-002, US1 #2/#8, C-A2/C-A5
- [x] **Images = médias d'observation, 3 par espèce, read-through batché** couvert : D5, FR-005..FR-008, US1 #3/#4, US2
- [x] **Média-only verrouillé** couvert : FR-011, US2 #3 — garde `saveAll` **et** `refreshAll`, exception documentée `id 201` (arbitré lead 2026-12-09)
- [x] **Schéma + backfill unique** couverts : FR-010/FR-012, US3 #3/#4 ; avant/après consignés dans `docs/enrichment.md`
- [x] **Contrat + SDK solidaires** couverts : FR-013 (GBIF 0.2.0, **6 champs** dont `occurrenceID`) et FR-014 (api 0.6.0, publication différée)
- [x] **Best-effort vs bloquant** tranché : FR-015, US1 #7 (quiz et amis bloquants ; taxon/auteur/observations décoratifs)
- [x] Tests couverts : domaine, use cases, adapter GBIF, limiteur, scheduler, persistance, migration, web (`QuizDetailTest`), CLI, contrat, ArchUnit (plan §H)
- [x] Flow-backs identifiés (docs roles/enrichment/liquibase, EXP-02A l. 221, EXP-05, commentaire `SecurityConfig`, README SDK)

## Feature Readiness

- [x] Chaque FR a un scénario et/ou un test/gate planifié — matrice §1 ; FR-012 est `testable` (CLI + manuel), FR-013/FR-014 sont `traceable` (livraison externe/SDK)
- [x] Les scénarios couvrent les flux principaux (anonyme GLOBAL, 404 non révélateur, sélection de 3 observations, read-through froid, garde/disjoncteur, mapping PLANT-59, backfill)
- [x] Les invariants de constitution sont respectés (matrice §6), notamment : route jamais ouverte avant d'être bornée, code + migration déployés ensemble, contrat et SDK régénérés ensemble
- [x] Les flow-backs sont consignés côté api — exécution planifiée en fin de tranche (§5)
- [x] Les décisions D1..D10 et les choix C-A1..C-A9 sont reflétés sans contradiction résiduelle détectée hors A-5..A-8 (notes)
- [x] Le miroir mobile est cohérent (statuts `READY/PENDING/UNAVAILABLE`, `countryCode` seul, pas de `sourceUrl`, 3 relances 3 s, SDK 0.6.0)
- [x] Le plan couvre les risques (blocage GBIF, latence à froid, ids factices 1..4, drop de `country`, CI rouge sans SDK publié) — §Rollback et risques

## Phase checklist — vérification des exigences (2026-12-09)

### 0. Vocabulaire des statuts

| Statut | Sens |
|---|---|
| `covered` | au moins un scénario d'acceptation **et** au moins un test automatisé planifié nommé (plan §H) |
| `testable` | scénario présent, preuve planifiée **partielle** (diff de contrat, CLI) ou **manuelle** (gate, `./enrich status`, `EXPLAIN`) |
| `traceable` | pas de scénario direct ; exigence de livraison/documentation suivie par une gate, un diff ou un flow-back |

### 1. Matrice FR → décision → scénario → test planifié

| FR | Décision / défaut | Scénario(s) | Test / gate planifié | Statut |
|---|---|---|---|---|
| FR-001 | D1, C-A5 | US1 #1/#2/#8 | `QuizReadabilityTest` (type × visibilité × anonyme/auteur/ami/tiers/destinataire) ; `GetQuizDetailUseCaseTest` (404 identique inconnu/invisible, échec amis ⇒ erreur) ; `GetQuizUseCaseTest` adapté | **covered** |
| FR-002 | D1, C-A2 | US1 #8 | `GetQuizUseCaseTest` (scoping) ; `QuizDetailTest` (`GET /quizzes/{id}` : 401 anonyme, 404 invisible, 200 inchangé) ; non-régression `SecurityConfig` | **covered** |
| FR-003 | D1, D5, C-A2 | US1 #1/#2 ; US4 | `QuizDetailTest` (anonyme 200 `GLOBAL`, 404 sinon, **5xx = erreur applicative**, forme du DTO) ; `QuizContractDriftTest` (`getQuizDetail` sans paramètre) | **covered** |
| FR-004 | D5, D6, C-A7 | US1 #1 ; US3 #6 | `QuizDetailTest` (forme : `countryCode`, `eventTime`, `locality`, `institutionCode`, **pas de `sourceUrl`**) ; `QuizContractDriftTest` (absence de `sourceUrl`) | **covered** |
| FR-005 | D5, C-A7 | US1 #3 ; US2 #5 | `ObservationSelectionTest` (épinglées d'abord, omises si autre taxon/sans image, ordre `id` stable, plafond 3, une image par observation) | **covered** |
| FR-006 | D5, C-A1, C-A6 | US1 #4/#5 ; US2 #1/#4 | `GetObservationsForTaxaUseCaseTest` (chaud ⇒ 0 GBIF ; froid dans budget ⇒ `READY` ; budget dépassé ⇒ `PENDING` puis `READY`) ; `RefreshTaxonMediaUseCaseTest` (`fetchTarget`/`fetchPages`) | **covered** |
| FR-007 | D5, C-A4 | US1 #6 ; US2 #1 | `GetQuizDetailUseCaseTest` (taxon KO ⇒ noms `null` **et** `fetchable = ∅`) ; `GetObservationsForTaxaUseCaseTest` (non remplissable ⇒ jamais de fill) ; `QuizDetailTest` (taxon non enregistré ⇒ 0 appel) | **covered** |
| FR-008 | C-A1, C-A3 | US2 #1..#4 | `PacedGbifOccurrenceClientTest` (≥ 350 ms, concurrence 1) ; `MediaFillSchedulerTest` (single-flight, file 50, disjoncteur 3×60 s, poursuite après annulation, jamais `force`) ; `GetObservationsForTaxaUseCaseTest` (excédent > 10 ⇒ `PENDING`) | **covered** |
| FR-009 | D2, D6 | US3 #1/#2/#5 | `GbifOccurrenceClientAdapterTest` (fixtures iNaturalist/IFN/sparse : heure sans décalage, précédence `locality`, `sourceUrl` ← `references` puis `occurrenceID` http-only, rejet sans image) ; `ObservationPersistenceAdapter…Test` (aller-retour) | **covered** |
| FR-010 | — | US3 #3/#4 | test Liquibase (montée + `rollbackCount 2`) ; `ObservationPersistenceAdapter…Test` (plus de `country`) ; `docs/liquibase-notes.md` | **covered** |
| FR-011 | D5 | US2 #3 ; §État des lieux D | `ObservationPersistenceAdapter…Test` (`saveAll` **et** `refreshAll` rejettent sans média ; exception `id 201`) ; test de caractérisation couches 1-3 ; ArchUnit/unité | **covered** |
| FR-012 | D7, A-6 | US3 #3 | `EnrichCliTest` (cible **D**, compteurs `status`) ; `./enrich status` avant/après + `./enrich media --force` unique, consignés dans `docs/enrichment.md` | **testable** (CLI + manuel + doc) |
| FR-013 | D10, §3.1 | US3 #5 | dépôt `gbif-api-kotlin-sdk` : **6 champs** nullables (`eventTime`, `institutionCode`, `locality`, `verbatimLocality`, `stateProvince`, `occurrenceID`) + test de désérialisation sur fixture réelle ; `./gradlew test` ; bump `pom.xml` 0.1.2 → 0.2.0 ; publication = go explicite (§3.1) | **traceable** (dépôt externe + gate de publication) |
| FR-014 | D10 | US4 (indirect) | régénération solidaire `sdk/specs/api-docs.json` + `sdk/` (baseline diff vide, diff restreint), `QuizContractDriftTest` snapshot dans le même commit, `./gradlew build` ; **publication différée** | **traceable** (gate de régénération/publication) |
| FR-015 | D1, C-A1 | US1 #7 | `GetQuizDetailUseCaseTest` (taxon KO, observation KO, auteur seulement USER_REGISTERED) ; `QuizDetailTest` (décoration manquante ⇒ 200) | **covered** |

**Success criteria** : la spec EXP-04 ne définit **pas** de `SC-xxx` numérotés (A-7) ; les Acceptance Scenarios des US1..US4 en tiennent lieu et sont tous rattachés à une FR ci-dessus. Les US1/US2 sont `covered`, US3 est `covered` hors A-1, US4 est `traceable` (aucun changement serveur).

**Revue FR par FR (cohérence interne)** : FR-001 ↔ US1 #1/#2/#8 + plan §A.1 — `isReadableBy` distincte de `isVisibleTo` (like), `SYSTEM_GENERATED` au destinataire, amis seulement pour `FRIEND` d'un autre auteur. FR-002 ↔ US1 #8 + plan §A.3/§A.4 — requête porteuse de `callerId` (défaut anonyme le plus restrictif), endpoint inchangé auth-only. FR-003 ↔ US1 #1/#2 + plan §B — route `permitAll` **dans le même commit** que le scoping et `QuizDetailTest`, DTO sans ids d'auteur/destinataire. FR-004 ↔ US3 #6 + plan §B.1 — `sourceUrl` absent, `countryCode` seul. FR-005 ↔ US1 #3 + plan §C.2 — épinglées puis cache, stabilité. FR-006 ↔ US1 #4/#5 + plan §C.4/#C.5 — `top-up-below` (défaut 1), 20 résultats, garde 30 j/1 h. FR-007 ↔ US1 #6 + plan §B.3/§C.4 — `fetchableTaxonIds` = clés renvoyées par `taxonApi`, ∅ si échec. FR-008 ↔ US2 + plan §C.5/#C.6/#C.7 — limiteur global 350 ms/concurrence 1, scheduler ≤ 10/file 50/single-flight, disjoncteur, budget 4 s. FR-009 ↔ US3 #1/#2/#5 + plan §E.3 — heure locale sans décalage, précédence, http(s) seul. FR-010 ↔ US3 #4 + plan §E.1 — deux changeSets, rollback. FR-011 ↔ US2 #3 + plan §F.1 — quatre couches, `saveAll` **et** `refreshAll` gardés (exception `id 201`). FR-012 ↔ US3 #3 + plan §F.2/#F.3 — cible D, compteurs, `--force` unique. FR-013/FR-014 ↔ D10 + plan §E.0/§G — additif, publications différées. FR-015 ↔ US1 #7 + plan §B.3 — seuls quiz et amis bloquent.

### 2. Critères Linear

| Issue | Critère | Couverture API | Verdict |
|---|---|---|---|
| PLANT-46 | « consulter le détail d'un quiz avant de s'engager » | US1, FR-003/FR-004/FR-005 (endpoint dédié public borné, 3 observations/espèce) | couvert |
| PLANT-46 | critère 1 — « lancer le quiz depuis cet écran » | D3, US4 : **aucun changement serveur** (placeholder mobile) | couvert par exclusion explicite |
| PLANT-46 | critère 2 — « favori visible et modifiable depuis cet écran » | US4 : **aucun endpoint nouveau, pas d'`isLiked`** (EXP-05 Q6=A) | couvert par exclusion explicite |
| PLANT-46 | note — « noms des pays dans la langue de l'utilisateur » | FR-004 : `countryCode` seul, **localisation côté mobile** (GBIF ne donne que l'anglais) | couvert (partie serveur) |
| PLANT-46 | note — « l'organe de la SpecieCard n'est pas stocké/défini » | Hors périmètre, aucune colonne ni champ | couvert par exclusion |
| PLANT-59 | « observation event hour » | FR-009 (`eventTime`), US3 #1/#5 | couvert |
| PLANT-59 | « more precise location name » | FR-009 (D2), US3 #1/#2 ; question utilisateur tranchée au §Contexte | couvert |
| PLANT-59 | « institution code » | FR-009 (`institutionCode`), US3 #1 | couvert |
| PLANT-59 | « URL de référence sur le site source » | FR-009 stockée, D6 non exposée, US3 #6 | couvert (stockage seul) |
| PLANT-59 | « supprimer la colonne `country` » | FR-010 (`observation-4`), US3 #4 | couvert |

### 3. Décisions actées D1..D10 — reflètement et contradictions

| Décision | Où (api) | Contradiction ? |
|---|---|---|
| D1 — anonyme + scoping, 404 non révélateur, jamais ouvert avant d'être borné | §Décisions, FR-001/FR-002, US1 #1/#2/#8, plan §A/§D | aucune ; `SYSTEM_GENERATED` au destinataire est une **règle de lecture** distincte du like (C-A5, KDoc des deux fonctions) |
| D2 — localisation GBIF seule, langue source, pas de reverse geocoding | §Décisions, FR-009, US3 #1/#2, plan §E.3 | aucune |
| D3 — « Lancer une partie » placeholder | §Décisions (sans effet serveur), US4, miroir mobile FR-007 | aucune (hors api) |
| D4 — panneau Informations au tap image | §Décisions (sans effet serveur), miroir mobile FR-004 | aucune (hors api) |
| D5 — images = médias d'observation, endpoint dédié, jusqu'à 3/espèce, read-through N=20 batché | §Décisions, FR-003..FR-008, US1/US2, plan §B/§C | **arbitré (A-4)** : `top-up-below=1` conservé ; le texte produit dit désormais « jusqu'à 3 images par espèce » (1-2 si le taxon n'a que 1-2 médias) |
| D6 — `source_url` stockée, non exposée | §Décisions, FR-004/FR-009, US3 #6, plan §B.1 | aucune |
| D7 — backfill par `./enrich media` + une exécution `--force` | §Décisions, FR-012, US3 #3, plan §F | aucune ; **note A-6** sur la cible D et la complétude |
| D8 — rangées absentes masquées (mobile) | §Décisions, FR-009 (API envoie `null`), miroir mobile | aucune (hors api) |
| D9 — hors ligne = instantané EXP-05 (mobile) | §Décisions, miroir mobile FR-008 | aucune (hors api) |
| D10 — SDK api 0.6.0 différé, SDK GBIF 0.2.0 requis | §Décisions, FR-013/FR-014, plan §E.0/§G | aucune ; la **publication 0.2.0** est désormais autorisée par décision user (§3.1), ce qui supersède la lettre « aucune publication » de FR-013 |

### 3.1 Décisions hors spec à consigner (2026-12-09)

| Décision | Source | Effet sur cette tranche |
|---|---|---|
| **Publier le SDK GBIF 0.2.0** (push taggé `gbif-api-kotlin-sdk`, token `write:packages` fourni via carte sécurisée) | Décision user du 2026-12-09 | **Supersède** « aucune publication n'est déclenchée par cette phase » (FR-013, plan §E.0) et le risque « go explicite requis avant merge ». À exécuter au moment de l'implémentation ; l'API SDK 0.6.0 reste **non publié** |
| **GBIF API v2 publiée ; Species v1 déprécié au profit de Taxon v2** | Note user du 2026-12-09 ; vérification lead | **Occurrence reste v1** ⇒ le read-through et le patch des **6 champs** de FR-013 ne sont pas affectés. La migration `Species → Taxon v2` est un **chantier séparé** (issue à venir) ; `GbifVernacularNameClientAdapter` (module `taxon`, `species.model`) en dépendra, hors périmètre EXP-04 |
| « Lancer une partie » placeholder, tap image, hors ligne favori, rangées masquées | D3/D4/D8/D9 | Miroir mobile uniquement ; aucun changement api |

### 4. Choix de plan gate 2 (C-A1..C-A9) — arrêtés le 2026-12-09

| Choix | Ancrage dans les FR / décisions | Verdict |
|---|---|---|
| C-A1 — remplissage hybride (attente bornée 4 s puis `PENDING`, travail poursuivi) | FR-006/FR-008, US1 #4, US2 #4 | cohérent ; effet de bord d'écriture sur lecture publique assumé (§D) |
| C-A2 — `GET /quizzes/{id}` conservé, borné, auth-only, non déprécié | FR-002, US1 #8 | cohérent |
| C-A3 — limiteur global + file par taxon, pas d'appel multi-`taxonKey` | FR-008, US2 #1 | cohérent ; **conséquence** : `getImagesForTaxon` (port existant, aujourd'hui non gardé) devient rythmé par le limiteur — changement de latence assumé, non énoncé dans la spec |
| C-A4 — GBIF seulement pour les taxons enregistrés (fermé si `taxonApi` échoue) | FR-007, US1 #6 | cohérent (protège les ids 1..4 = règnes) |
| C-A5 — règle de lecture distincte du like | FR-001, D1, US1 #2 | cohérent ; `isVisibleTo` inchangée |
| C-A6 — `top-up-below = 1` (littéral de la note) | FR-006 | cohérent ; **A-4 arbitré** : conservé, D5/FR alignés sur « jusqu'à 3 images par espèce » |
| C-A7 — 3 observations = 3 images (une image par observation) | FR-004/FR-005, US1 #3 | cohérent |
| C-A8 — heure locale sans décalage (`TIME`) | FR-009, US3 #1 | cohérent |
| C-A9 — autorisation dans la couche application, pas dans l'adapter SQL | FR-001/FR-002, plan §A | cohérent (un seul quiz) |

### 5. Flow-backs

| Flow-back | Consigné côté nouvel artefact (api) | État du document amont |
|---|---|---|
| `docs/roles-and-permissions.md` : `GET /quizzes/{id}` (auth-only, borné) et `GET /quizzes/{id}/detail` (public, groupe de visibilité, `SYSTEM_GENERATED` au destinataire) | spec §Flow-back, plan §Ordre d'exécution | **non appliqué** : le doc ne documente aucun des deux aujourd'hui |
| `docs/enrichment.md` : chantier D, read-through du détail (limiteur, scheduler, disjoncteur, propriétés), avant/après du backfill, compteur `observations_without_displayable_media` | FR-012, plan §F.4 | **non appliqué** : le doc documente A/B/C et le top-up vernaculaire, pas le détail |
| `docs/liquibase-notes.md` : `observation-3`/`observation-4`, ordre de déploiement et rollback | FR-010, plan §E.1 | **non appliqué** |
| `specs/EXP-02A-rechercher-quiz/spec.md` l. 221 : dette EXP-04 éteinte | spec §Flow-back | **non appliqué** : la dette est encore écrite |
| `specs/EXP-05-quiz-favoris/spec.md` § Hors périmètre : détail livré | spec §Flow-back | **non appliqué** |
| `SecurityConfig.kt` l. 41 : commentaire « bounded since EXP-04 » | FR-002, plan §A.4 | **non appliqué** : le commentaire dit encore « deliberately NOT opened » |
| `sdk/README.md` : section « 0.6.0 — additive (EXP-04) », publication différée | FR-014, plan §G.4 | **non appliqué** |

### 6. Invariants de constitution

| Invariant | Où | Verdict |
|---|---|---|
| Chaîne Spec Kit (`specify → clarify → plan → checklist → tasks → analyze → implement`) | Statut spec/plan ; checklist avant `tasks.md` (non créé) | **respecté** |
| Frontières Maven : `quiz` ne voit `observation`/`taxon`/`user` que par leurs `*-api` | FR-003/FR-004/FR-015, plan §Constitution Check ; `quiz/pom.xml` dépend déjà de `observation-api`/`taxon-api`/`user-api` | **respecté** |
| Règle de lecture dans le **domaine** `quiz`, read-through/scheduler/limiteur dans `observation` | FR-001, plan §A/§C | **respecté** |
| ArchUnit : nouveau paquet `observation.adapter.out.async` déclaré ; `quiz` n'importe aucune implémentation | plan §H ; `DependencyRuleTests` existants | **respecté sous réserve** d'ajouter le paquet aux règles de couches |
| **Route jamais ouverte avant d'être bornée** : `permitAll` commité avec le scoping et `QuizDetailTest` | FR-003, plan §B.2/§Ordre d'exécution | **respecté** (ordre §A avant §B) |
| **Code + migration déployés ensemble** (le drop de `country` casse l'ancienne API) | FR-010, plan §E.1/§Rollback | **respecté** ; rollback = `rollbackCount 1` puis ancien code |
| Liquibase : additif et destructif en changeSets séparés, rollback documenté | FR-010, plan §E.1 | **respecté** |
| Contrat OpenAPI + SDK régénérés **ensemble**, aucune publication sans go | FR-014, plan §G | **respecté** ; API SDK 0.6.0 non publié |
| GBIF 0.2.0 : publication désormais autorisée (go user) mais hors de la phase checklist | FR-013, §3.1 | **respecté** (à exécuter en implémentation) |
| Permissions et erreurs précisées (401 auth-only existant, 404 non révélateur) | FR-001..FR-003, plan §A/§D | **respecté** |
| Tests ciblés par contexte puis `mvn clean test` | plan §Gates | **respecté** |
| Aucun code, commit, branche, migration en phase checklist | cette checklist | **respecté** |

### 7. Couverture des tests planifiés — points non couverts

- [x] Domaine : lisibilité (matrice complète), sélection des 3 observations — plan §H
- [x] Use cases : 404 identique, amis seulement `FRIEND`, taxon/observation KO, auteur USER_REGISTERED, ordre des espèces — plan §H
- [x] Adapter GBIF : fixtures réelles (iNaturalist, IFN, sparse), heure sans décalage, précédence, `sourceUrl` http-only — plan §H
- [x] Limiteur (temps virtuel) et scheduler (single-flight, file, disjoncteur, annulation, jamais `force`) — plan §H
- [x] Persistance (Testcontainers) : nouveaux champs, plus de `country`, `saveAll` rejette sans média, `findByTaxonIds`/`findByIds` — plan §H
- [x] Migration : montée et `rollbackCount 2` — plan §H
- [x] Web : **premier** test du détail (`QuizDetailTest`), `GET /quizzes/{id}` 401/404/200, GBIF stubbé (0 appel pour taxon non enregistré) — plan §H
- [x] CLI : cible D, compteurs `status` — plan §H
- [x] Contrat : `getQuizDetail` sans paramètre, enum à 3 valeurs, **absence de `sourceUrl`** — plan §G.3/§H
- [x] **Garde média sur `refreshAll`** + exception `id 201` : planifiée dans `ObservationPersistenceAdapter…Test` (A-2 arbitré)
- [x] **Fallback `occurrenceID` rendu testable** : ajouté comme 6ᵉ champ SDK en 0.2.0 (A-1 arbitré)
- [ ] **Publication SDK GBIF 0.2.0 non automatisable** : gate manuelle (go user obtenu, §3.1)
- [ ] **Aucun test de performance** : le plan s'appuie sur l'index et l'`EXPLAIN` manuel (gate 4) ; volume MVP

### 8. Défauts constatés

- **A-1 — Moyenne — ARBITRÉ (lead, 2026-12-09) — `occurrenceID` devient le 6ᵉ champ du SDK GBIF 0.2.0.** FR-009 exige `sourceUrl = references` **à défaut `occurrenceID`** ; vérifié que `occurrenceID` est absent de la spec OpenAPI locale (`gbif-api-kotlin-sdk/specs/occurrence.json`, 127 propriétés) et du modèle généré, et que FR-013 n'ajoutait que 5 champs — le fallback ne pouvait jamais s'exécuter. **Décision** : ajouter `occurrenceID: String?` (même nature que les 5 autres : présent dans la réponse réelle du 2026-12-09, absent de la spec officielle, précédent `GbifDateInterval`). FR-013 passe à **6 champs**, le fallback devient opérant. **Appliqué** : `spec.md` FR-013 + US3 #5 ; `plan.md` §E.0.
- **A-2 — Moyenne — ARBITRÉ (lead, 2026-12-09) — la garde média s'applique aussi à `refreshAll`, exception `id 201`.** FR-011/US2 #3 promettaient « aucune observation sans média, jamais », mais seule la couche `saveAll` était gardée ; `RefreshTaxonMediaUseCase.applyRefresh` réécrit les lignes **existantes** via `observationEventPort.refreshAll(...)` (`RefreshTaxonMediaUseCase.kt` l. 136), hors garde. **Décision** : `refreshAll` rejette toute réécriture qui laisserait une observation sans média exploitable (`WorkflowValidationError`, aucune écriture partielle) ; **exception documentée** : `id 201` (licence `ALL_RIGHTS_RESERVED`) est conservée telle quelle, jamais rejetée, visible via `./enrich status`. La mécanique fine (skip vs erreur) relève de `tasks`/`implement`. **Appliqué** : `spec.md` FR-011 + US2 #3 ; `plan.md` §F.1 + §H.
- **A-3 — Faible — ARBITRÉ (lead, 2026-12-09) — un échec applicatif est un 5xx, jamais un 404.** FR-003 n'énumérait que 200/404 alors qu'un échec de résolution des amis est **bloquant** (FR-015, US1 #7). **Décision** : 200 ; 404 (inconnu **ou** invisible) ; **5xx** (erreur applicative, ex. résolution des amis) — cohérent avec le like (« jamais de repli permissif ») ; un 404 maquillerait une panne en « quiz introuvable ». Anonymes et quiz `GLOBAL`/`EDITORIAL` ne résolvent jamais les amis (cas rare). **Appliqué** : `spec.md` FR-003 ; `plan.md` §B.2 + §H.
- **A-4 — Faible — ARBITRÉ (lead, 2026-12-09) — `top-up-below = 1` conservé, texte produit « jusqu'à 3 images ».** D5 promettait « 3 images par espèce » (l. 23, l. 11), alors que FR-006 ne déclenche GBIF que sous `top-up-below = 1` : une espèce avec 1-2 médias en cache n'affiche que 1-2 images. **Décision** : garder **1** (littéral de la note « pas encore de média ») ; la propriété reste le levier pour passer à 3 sans code ; D5/FR alignés sur « **jusqu'à 3 images par espèce** » (1-2 médias ⇒ 1-2 images, dégradation propre côté mobile). **Appliqué** : `spec.md` D5 + §Points ouverts #2 ; `plan.md` C-A6 inchangé ; miroir mobile `spec.md` D5.
- **A-5 — Info — US2 #5 « ordre par `id` croissant » vs épinglées d'abord.** US2 #5 exige que l'ordre et le choix des 3 observations « restent stables (ordre par `id` croissant, pas d'aléa) » (l. 123), alors que FR-005 et US1 #3 placent les observations **épinglées d'abord, dans l'ordre de l'auteur**, puis le cache par `id` (l. 155, l. 104). La stabilité est réelle, mais la formulation « ordre par `id` croissant » est trop générale. Lieu : `spec.md` US2 #5 vs FR-005. **Rapporté (non corrigé)**.
- **A-6 — Info — cible D de FR-012 indiscernable de « source sparse ».** FR-012/plan §F.3 définissent la cible D comme « observation dont les 4 champs sont **tous** NULL ». Une observation réellement sparse chez GBIF reste tous-NULL après un rafraîchissement réussi : elle demeure dans la cible D et `observations_without_detail` ne peut pas atteindre 0. Les écritures sont idempotentes (US3 #3), mais un futur `./enrich media --force` **re-interrogera** ces lignes. Une seule exécution `--force` dans cette tranche rend l'impact nul ; la sémantique du compteur doit être documentée. Lieu : `spec.md` FR-012, `plan.md` §F.3/§F.4. **Rapporté (non corrigé)**.
- **A-7 — Info — pas de `Success Criteria`, `Key Entities` ni `Assumptions` numérotés.** La spec EXP-04 suit un template allégé (les Acceptance Scenarios des US font office de critères) ; c'est assumé pour une tranche de contrat, mais les checklists antérieures s'appuyaient sur des `SC-xxx` pour la traçabilité. Lieu : `spec.md` (sections absentes). **Rapporté (non corrigé)** — aucune incidence sur les FR.
- **A-8 — Info — ligne Statut de `plan.md` encore « PROPOSÉ — en attente de revue (gate 2) ».** La gate 2 est passée (plan arrêté) ; la ligne n'a pas été mise à jour. Attendu en phase checklist (aucune modification de `plan.md` autorisée). Lieu : `plan.md` l. 3. **Rapporté (non corrigé)** — à corriger en `tasks`/`implement`.

### 9. Ce qui a été lu pour vérifier

- `api/specs/EXP-04-detail-quiz/spec.md` (191 l.) et `plan.md` (248 l.), intégralement.
- `mobile/specs/006-detail-quiz/spec.md` (160 l.) et `plan.md` (184 l.), intégralement (miroir D1..D9, FR-001..FR-014, statuts, hors ligne, SDK 0.6.0, i18n).
- Checklists de convention : `api/specs/EXP-02B-filtrer-trier-quiz/checklists/requirements.md`, `api/specs/EXP-05-quiz-favoris/checklists/requirements.md`, `mobile/specs/005-quiz-favoris/checklists/requirements.md`.
- Specs amont citées : `api/specs/EXP-02A-rechercher-quiz/spec.md` l. 221, `api/specs/EXP-05-quiz-favoris/spec.md` § Hors périmètre, `mobile/specs/001-parcourir-quiz-disponibles/spec.md` FR-013 (l. 141).
- Code recoupé en lecture seule : `quiz/domain/Quiz.kt` (`isVisibleTo` l. 134-141, `SystemGeneratedQuiz -> false`) ; `quiz/application/workflows/FriendIds.kt` (`acceptedFriendIds` seul ; `friendIdsNeededFor` encore privé à `LikeQuizUseCase`) ; `quiz/application/workflows/GetQuizUseCase.kt` (aucun caller) ; `quiz/adapter/in/web/api/v1/QuizController.kt` l. 81-85 (`getById` sans `@PreAuthorize`) ; `server/.../config/SecurityConfig.kt` l. 41-45 (commentaire « deliberately NOT opened », `search`/`feed` seuls `permitAll`) ; `observation/domain/Observation.kt` (`ObservationFields` l. 9, `eventDate: LocalDate`) ; `observation/domain/Location.kt` (`country`) ; `observation/domain/GbifReference.kt` (`gbifId`/`datasetKey` seuls) ; `observation/application/workflows/GetImagesForTaxonUseCase.kt` (read-through non gardé, l. 36-45) ; `observation/application/workflows/RefreshTaxonMediaUseCase.kt` (`saveAll(newOnes)` l. 114, `refreshAll(...withMedia...)` l. 136) ; `ObservationPersistenceAdapter.kt` l. 155 (`country = location.country`) ; `observation/adapter/out/gbif/GbifOccurrenceClientAdapter.kt` (mapping, filtre `StillImage`, licences) ; `observation/.../GbifPagination.kt` ; `observation/.../ObservationEnrichmentProperties` ; `server/.../enrich/EnrichmentTargets.kt` + `EnrichCommand.kt` (`--force`, `--pause-ms`) ; `observation/.../db.changelog-observation.yaml` (`observation-1`/`-2`, pas d'index) ; `server/src/main/resources/application.yml` (TTL 30 j/1 h, `max-observations-per-taxon: 10`) ; `quiz-api/.../QuizApi.kt` + `QuizDtos.kt` + `quiz/.../QuizMappers.kt` (DTO squelette) ; `docs/enrichment.md` (chantiers A/B/C, top-up) ; `docs/roles-and-permissions.md` (aucune mention des deux endpoints) ; `pom.xml` l. 319-321 (GBIF SDK `0.1.2`) ; `sdk/build.gradle.kts` l. 9 (`0.5.0`) ; dépôt `gbif-api-kotlin-sdk` (`specs/occurrence.json` : `stateProvince`/`references`/`countryCode` présents, **`occurrenceID`/`eventTime`/`institutionCode`/`locality`/`verbatimLocality` absents** ; `Occurrence.kt` l. 392/437/554 ; précédent `GbifDateInterval` ; `scripts/generate.sh`/`postprocess.py`/`fix_specs.py`).
- `server/src/test/.../web/integration/quiz/` : `QuizSearchTest`, `QuizLikeTest`, `QuizPlayTest` (aucun `QuizDetailTest`).

## Notes

- Vérification faite par lecture croisée spec ↔ plan ↔ miroir mobile ↔ specs amont ↔ code. Aucun code, aucune branche, aucun commit ; seuls `spec.md`/`plan.md` (**amendements lead du 2026-12-09**) et les `checklists/` ont été modifiés.
- FR-012, FR-013 et FR-014 sont `testable`/`traceable` par nature (CLI, dépôt externe, régénération SDK) ; ce ne sont pas des FR sans preuve.
- Le contrat est cohérent de bout en bout avec le miroir mobile : 404 non révélateur, statuts `READY/PENDING/UNAVAILABLE`, 3 observations maximum, `countryCode` seul, `sourceUrl` absent, relances 3 × 3 s, SDK 0.6.0 via `includeBuild`.
- **Aucune décision restante avant `tasks`** : A-1..A-4 sont arbitrés et appliqués (2026-12-09) ; A-5..A-8 sont des notes de formulation ou de forme. Restent à trancher en `tasks`/`implement` : la mécanique fine de la garde `refreshAll` (skip vs erreur, hors exception `id 201`), l'ordre d'exécution §A→§B et les flow-backs documentaires.
- La publication du SDK GBIF 0.2.0 est **autorisée** par la décision user du 2026-12-09 (§3.1) ; l'API SDK 0.6.0 reste **non publié**. La note GBIF v2 / Taxon v2 ne modifie pas cette tranche (Occurrence reste v1).
