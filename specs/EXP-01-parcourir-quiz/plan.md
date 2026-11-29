# Implementation Plan: EXP-01 — Tranche API « Parcourir les quiz disponibles »

**Branch**: `feat/exp-01-parcourir-quiz` | **Date**: 2026-11-29 | **Spec**: [spec.md](./spec.md)

**Input**: Feature specification from `specs/EXP-01-parcourir-quiz/spec.md`

**Note**: feature **transverse** `api` + `mobile`. Cette spec et ce plan ne couvrent que la tranche `api` (contrat de pagination, vernaculaire FR, seed éditorial, SDK). L'exécution est **API d'abord**, puis SDK publié, puis `mobile`.

## Summary

Le runtime de recherche (`GET /api/v1/quizzes/search`) et de flux (`GET /api/v1/feed`) renvoie **déjà** `PagedResult` (`items/page/size/totalElements/totalPages`), mais l'OpenAPI annonce `QuizDtoOut`/`FeedItemDtoOut` seuls : le SDK généré expose donc une forme fausse et le mobile ne peut pas paginer. EXP-01 corrige **le contrat annoncé**, pas le runtime : wrappers `QuizSearchPageDtoOut`/`FeedPageDtoOut`, `@Schema(implementation = …)` et régénération du SDK. Elle ajoute en parallèle le **nom vernaculaire français** (value object + table `taxon_vernacular_name` + ingestion GBIF best-effort + exposition dans `QuizTaxonDtoOut`), et un **seeder PROD éditorial** pour qu'un visiteur anonyme voie un catalogue `GLOBAL` non vide. Enfin, la constitution est corrigée en flow-back (ligne 43) et le SDK est régénéré, versionné, publié et contrôlé en dérive.

## Technical Context

**Language/Version**: Kotlin 2.3.21 / Java 21, Spring Boot 4.0.3, Maven multi-modules.

**Primary Dependencies**: Spring WebMVC + springdoc-openapi 3.0.2, Spring Data JDBC, Liquibase, Arrow 2.2.2, Kotest 6.1.4 / AssertK 0.28.1 / Testcontainers 2.0.3 / ArchUnit, `org.plantaludum.gbif:gbif-api-kotlin-sdk-jvm:0.1.2`, SDK Kotlin Multiplatform (Ktor 3.5.0) sous `sdk/`.

**Storage**: PostgreSQL; schéma Liquibase (`server/src/main/resources/db/changelog/db.changelog-master.yaml`), données par seeders CLI (`./seed`).

**Testing**: Kotest/AssertK (domaine, workflows, adapters), Testcontainers PostgreSQL (`SeederTestSupport`, `TaxonPersistenceAdapterArrowContractTest`), ArchUnit (`DependencyRuleTests` par module), tests web d'intégration dans `server/src/test/.../web/integration/`.

**Target Platform**: serveur API (Linux), SDK publié vers GitHub Packages pour Android/iOS.

**Project Type**: web-service (module de la racine `api/`) + bibliothèque publiée (`api/sdk`).

**Performance Goals**: aucune dégradation de latence de `search`/`getFeed` (ajout de champs seulement) ; ingestion GBIF hors chemin de lecture (uniquement à `registerTaxon`), avec timeouts client 5 s / 15 s ; le seed ne dépend pas de GBIF.

**Constraints**: ne pas modifier `PageQuery`/`PagedResult` ; ne pas éditer `sdk/specs/api-docs.json` à la main ; pas de dépendance d'implémentation inter-contextes ; migration additive avec rollback ; seed CLI-only, idempotent, `down()` exact ; SDK publié avant validation mobile.

**Scale/Scope**: 3 modules touchés (`taxon`/`taxon-api`, `quiz`/`quiz-api`, `feed`/`feed-api`) + `server` (tests, seeders) + `sdk` ; pages 20 par défaut, 100 max ; 3 quiz éditoriaux × 4 espèces.

**Décisions produit héritées (miroir mobile)**: **NQ1=A** repli = nom scientifique ; **NQ2=A** TTL 30 j / serve stale / refresh à l'usage / purge logout — **porté par `mobile`** ; **NQ3=C** cache de toutes les métadonnées taxon + LRU configurable — **porté par `mobile`**. L'API fournit les champs, pas le cache.

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Gate | Statut |
|---|---|
| I. Sources versionnées et normatives ; priorité constitution → spec → plan → tâches → code | PASS — la correction de la constitution est un flow-back explicite (FR-023), pas une spec ignorée |
| II. Chaîne Spec Kit dans l'ordre (specify → clarify → plan → checklist → tasks → analyze → implement) | PASS — clarify hérité du mobile (aucune question ouverte) ; checklist et tasks produits ; `implement` **non** lancé |
| III. `analyze` = cohérence des artefacts, pas conformité du code | PASS — les preuves de conformité restent tests + revue de diff + flow-back |
| IV. Flow-back obligatoire | PASS — constitution ligne 43 corrigée + version bump ; contrat/SDK régénérés ensemble |
| V. Mémoire et pilotage, ID produit stable, aucun secret | PASS — `EXP-01` réutilisé ; aucun secret dans `specs/` |
| VI. Périmètre MVP (cache consultation seul, profil privé, création privée) | PASS — ni classement, ni FSRS, ni gamification, ni partage ; relations Amis existantes non modifiées |
| Frontières : chaque module Maven est une frontière, échanges via `*-api` et `adapter.out.module` | PASS — `quiz` consomme `TaxonDtoOut` via `taxon-api` ; le client GBIF reste interne à `taxon` |
| Couches : `domain`, `application.workflows`, `port.in/out`, `adapter.in.web`, `adapter.out.persistence`, `adapter.out.module`, `config` | PASS — `adapter.out.gbif` ajouté et déclaré dans ArchUnit |
| Persistance : Liquibase + rollback documenté ; seeders CLI-only | PASS — changeSet `taxon-2` additif avec rollback ; seeder PROD `order=40`, sans exécution au boot |
| Contrats OpenAPI et SDK régénérés ensemble ; rupture = décision de versionnement | PASS — wrapper + régénération ; bump SDK 0.1.0 → **0.2.0** documenté |
| Tests : unitaires, intégration, ArchUnit ; gates ciblés puis `mvn test` | PASS — voir §Gates |
| Aucun secret / configuration locale dans `specs/` ou `.specify/` | PASS |

**Re-check après Phase 1** : PASS — aucun gate n'a régressé ; `adapter.out.gbif` est bien déclaré dans les règles ArchUnit (tâche T026) et le changeSet reste additif. Seule conséquence assumée : un second bean `GbifClient` dans `taxon` (voir Complexity Tracking).

## Project Structure

### Documentation (this feature)

```text
specs/EXP-01-parcourir-quiz/
├── spec.md                     # cette spec (tranche API)
├── plan.md                     # ce fichier
├── checklists/requirements.md  # qualité de la spec (chaîne Spec Kit)
└── tasks.md                    # /speckit.tasks — tag [api] sur chaque tâche
```

> Le contrat de référence n'est **pas** dupliqué ici : la source de vérité du contrat est `sdk/specs/api-docs.json`, régénéré depuis le serveur. Le détail des formes de réponse est dans `spec.md` §Requirements et dans le contrat mobile (`mobile/specs/001-parcourir-quiz-disponibles/contracts/api-contract.md`).

### Source Code (repository root)

```text
quiz-api/src/main/kotlin/org/plantaludum/base/quiz/application/port/in/QuizDtos.kt
feed-api/src/main/kotlin/org/plantaludum/base/feed/application/port/in/FeedDtos.kt
taxon-api/src/main/kotlin/org/plantaludum/base/taxon/application/port/in/TaxonDtos.kt

quiz/src/main/kotlin/org/plantaludum/base/quiz/adapter/in/web/api/v1/QuizController.kt
quiz/src/main/kotlin/org/plantaludum/base/quiz/application/mappers/QuizMappers.kt
quiz/src/main/kotlin/org/plantaludum/base/quiz/adapter/out/persistence/seeders/EditorialQuizzesSeeder.kt   # nouveau
feed/src/main/kotlin/org/plantaludum/base/feed/adapter/in/web/api/v1/FeedController.kt
feed/src/main/kotlin/org/plantaludum/base/feed/application/mappers/FeedMappers.kt                        # nouveau (mapping enveloppe)

taxon/src/main/kotlin/org/plantaludum/base/taxon/domain/VernacularName.kt                                # nouveau
taxon/src/main/kotlin/org/plantaludum/base/taxon/domain/Taxon.kt
taxon/src/main/kotlin/org/plantaludum/base/taxon/adapter/out/persistence/TaxonEntity.kt
taxon/src/main/kotlin/org/plantaludum/base/taxon/adapter/out/persistence/TaxonPersistenceAdapter.kt
taxon/src/main/kotlin/org/plantaludum/base/taxon/adapter/out/gbif/GbifVernacularNameClientAdapter.kt     # nouveau
taxon/src/main/kotlin/org/plantaludum/base/taxon/application/port/out/GbifVernacularNamePort.kt          # nouveau
taxon/src/main/kotlin/org/plantaludum/base/taxon/application/workflows/RegisterTaxonUseCase.kt
taxon/src/main/kotlin/org/plantaludum/base/taxon/application/workflows/GetTaxonUseCase.kt
taxon/src/main/kotlin/org/plantaludum/base/taxon/config/TaxonGbifConfig.kt                               # nouveau
taxon/src/main/resources/db/changelog/taxon/db.changelog-taxon.yaml

server/src/test/kotlin/org/plantaludum/base/web/integration/{quiz,feed,taxon}/…
server/src/test/kotlin/org/plantaludum/base/server/seeder/EditorialQuizzesSeederTest.kt                  # nouveau

sdk/scripts/generate.sh · sdk/specs/api-docs.json · sdk/build.gradle.kts
.github/workflows/sdk-publish.yml

.specify/memory/constitution.md                                                                          # flow-back ligne 43
```

**Structure Decision**: la feature reste dans les modules existants ; aucun nouveau module Maven. La seule nouvelle zone d'adapters est `taxon/adapter/out/gbif`, symétrique de `observation/adapter/out/gbif`, déclarée dans les règles ArchUnit du contexte.

## Design

### A. Contrat de pagination (runtime inchangé)

1. `quiz-api` : `data class QuizSearchPageDtoOut(val items: List<QuizDtoOut>, val page: Int, val size: Int, val totalElements: Long, val totalPages: Int)` avec `@Schema` par champ (mêmes descriptions que le contrat mobile). `feed-api` : `FeedPageDtoOut` identique avec `items: List<FeedItemDtoOut>`.
2. Mapping : `internal fun PagedResult<QuizDtoOut>.toPageDtoOut()` dans `quiz/application/mappers/QuizMappers.kt` ; `PagedResult<FeedItemDtoOut>.toPageDtoOut()` dans un `FeedMappers.kt` nouveau (le module `feed` n'a pas encore de mappers).
3. Controllers : `ResponseEntity.ok(it.result.toPageDtoOut())` et `@ApiResponse(200, content = [Content(schema = Schema(implementation = …PageDtoOut::class))])`. **Aucun** changement de `PageQuery`, `PagedResult`, ni des workflows.
4. Pourquoi un wrapper : Springdoc ne résout pas un type générique (`PagedResult<T>`) à travers `ResponseEntity<*>` ; un type concret et nommé est stable dans le SDK généré et se lit dans le diff.
5. Tests : `QuizSearchControllerTest` (assertion sur le type et les valeurs d'enveloppe, cas `size=500` → `size` effectif 100) ; nouveau `FeedControllerTest` (stub `FeedApi`) ; `server/.../feed/FeedTest` étendu (`items`, `totalElements`, `totalPages`) et `QuizTest`/équivalent search étendu.

### B. Nom vernaculaire français

1. **Contrat** : `TaxonDtoIn.vernacularName: String?` (validé non blanc si présent) et `TaxonDtoOut.vernacularName: String?`; `QuizTaxonDtoOut.vernacularName: String?`.
2. **Domaine** : `VernacularName` en value object immuable (`name`, `language`, `preferred`) avec validation à la construction ; `TaxonFields.vernacularNames: List<VernacularName>` (défaut `emptyList()` pour ne pas casser les fixtures existantes). `RegisteredTaxon` reste le seul constructeur public.
3. **Persistance** : `TaxonEntity.@MappedCollection(idColumn = "taxon_id") vernacularNames: Set<TaxonVernacularNameRecord>` sur `taxon_vernacular_name`, avec `@Id` sur `language` (PK composite `(taxon_id, language)`), la FK `taxon_id` étant portée par `idColumn`. Mapping aller/retour dans `TaxonPersistenceAdapter` (`toEntity`, `toRegisteredTaxon`).
4. **Migration** : changeSet `taxon-2-vernacular-names` (createTable + PK + FK CASCADE + index sur `language`), **rollback** `dropTable taxon_vernacular_name`. Additif : les lignes `taxon` existantes restent valides, `vernacularNames` vide.
5. **Ingestion GBIF** : port `GbifVernacularNamePort.findPreferredFrenchName(usageKey: Long): Either<WorkflowError, String?>`, adapter `GbifVernacularNameClientAdapter` appelant `gbifClient.species.species.getNameUsageVernacularNames(usageKey.toInt(), Pageable(), limit = 20)`, filtre `language == VernacularName.Language.FRA`, tri `preferred` puis ordre stable du fournisseur, `null` si aucun. Timeout/erreur → `ServerError` traduit en `null` par le use case + log `warn`. Usage key hors plage `Int` → `null` + log (aucun échec).
6. **Orchestration** : dans `RegisterTaxonUseCase`, après validation du DTO : si `dto.vernacularName == null`, appeler le port et **enrichir** le DTO avant `TaxonRegisteredEvent` ; ne jamais faire échouer l'enregistrement. Si `vernacularName` est fourni, aucun appel GBIF.
7. **Lecture** : `GetTaxonUseCase.toDtoOut()` expose le nom FR préféré (sinon premier FR, sinon `null`) ; `QuizMappers.toQuizTaxonDtoOut()` transmet la valeur.
8. **Câblage** : `TaxonGbifConfig` (properties `taxon.gbif.*`, bean `GbifClient` `destroyMethod = "close"`, bean adapter), ajout de `gbif-api-kotlin-sdk-jvm` + `kotlinx-serialization-json-jvm` au `taxon/pom.xml` (même précaution que `observation`).
9. **ArchUnit** : ajouter `.outgoing("out.gbif")` dans `taxon/src/test/.../arch/DependencyRuleTests.kt`; vérifier qu'aucune classe de `domain`/`workflows` ne dépend de l'adaptateur (port uniquement).
10. **Tests** : `VernacularNameTest` (validation), `RegisteredTaxonTest` (round-trip du VO), `TaxonPersistenceAdapterArrowContractTest` (migration + insertion/lecture des noms), `RegisterTaxonUseCaseTest` (enrichissement, fourni → pas d'appel, GBIF en erreur → succès + `null`), `GetTaxonUseCaseTest` (préféré FR), `TaxonTest` (web : champ présent/absent, 400 si blanc), `GbifVernacularNameClientAdapterTest` (Ktor MockEngine : filtre `fra`, `preferred`, réponse vide, HTTP 500), `SearchQuizzesUseCaseTest` (propagation vers `QuizTaxonDtoOut`).

### C. Seeder éditorial

1. `EditorialQuizzesSeeder` (`quiz/adapter/out/persistence/seeders/`) : `module = "quiz"`, `name = "editorial-quizzes"`, `type = PROD`, `order = 40`.
2. Contenu : pool fixe de 8 taxons réels (usage keys + noms scientifiques + familles + genres + **`vernacularName` FR**), 3 quiz de 4 espèces chacun ; `require(speciesPerQuiz >= MIN_SPECIES)` et pool ≥ 2 × `speciesPerQuiz` pour des compositions distinctes.
3. Ids déterministes : `UUID.nameUUIDFromBytes("quiz:editorial-quizzes:$index")` ; ids de quiz stables → `down()` supprime exactement ces 3 lignes (cascade `quiz_species`).
4. Auteur : `UUID.nameUUIDFromBytes("plantaludum:editorial-author")` en constante privée (colonne sans FK, aucun utilisateur créé).
5. Dates : base fixe `2026-01-01T12:00` + `index` minutes → `createdAt` distincts, ordre `CREATED_AT DESC` reproductible sur tout environnement, et quiz éditoriaux plus anciens que les quiz utilisateurs.
6. Taxons : `TaxonApi.registerTaxon` pour chaque taxon du pool avec `vernacularName` fourni (donc **aucun appel GBIF**), en tolérant `TaxonAlreadyExistError`, en échouant sur toute autre erreur.
7. Insertion : `JdbcAggregateOperations.insert(QuizEntity(...))` comme `DemoQuizzesSeeder` (auteur factice assumé, documenté en KDoc), ou via `UserRegisteredQuiz.of` si l'on veut l'invariant explicite — le seeder retient la voie entité + `require` sur `MIN_SPECIES` pour rester aligné sur le seeder existant.
8. Test : `server/src/test/.../seeder/EditorialQuizzesSeederTest` via `SeederTestSupport` (up → 3 quiz + 12 espèces, tous `GLOBAL`/`USER_REGISTERED`, ≥ 4 espèces ; down → 0 quiz ; replay → 3 ; idempotence).
9. Exécution : `./seed up --type prod --only quiz:editorial-quizzes` (Postgres migré requis), puis vérification anonyme.

### D. SDK

1. Démarrer l'API, lancer `sdk/scripts/generate.sh` → `sdk/specs/api-docs.json` + `sdk/src/commonMain/.../{api,model}`.
2. Vérifier dans le diff : `QuizSearchPageDtoOut`, `FeedPageDtoOut`, `QuizTaxonDtoOut.vernacularName`, `TaxonDtoIn/Out.vernacularName`; `QuizzesApi.searchQuizzes`/`FeedApi.getFeed` retournent l'enveloppe.
3. Version : 0.1.0 → **0.2.0** (rupture de forme de réponse), publiée par le workflow existant (tag `sdk-v0.2.0` ou `workflow_dispatch` avec `version=0.2.0`), artefacts dans GitHub Packages. Aucune édition manuelle.
4. Contrôle de dérive : `SKIP_FETCH=1 sdk/scripts/generate.sh` puis `git diff --exit-code sdk/src sdk/specs` (commande documentée dans `sdk/README.md` ou le plan de tâches) ; option CI dédiée si le lead la veut.
5. Flow-back : consigner la version publiée dans `spec.md` §Assumptions (déjà 0.2.0) et la déclarer au mobile.

## Rollback et risques

| Risque | Mitigation |
|---|---|
| Le wrapper duplique l'enveloppe et dérive de `PagedResult` | mapping unique par module + test d'égalité des cinq champs ; aucun calcul dupliqué (`totalPages` relayé) |
| Ingestion GBIF ralentit/échoue en masse | best-effort, timeouts, log warn, jamais bloquant ; seed fournit la valeur (aucun appel) |
| Table `taxon_vernacular_name` mal rollbackée | rollback `dropTable` explicite ; changeSet additif testé sur base migrée |
| Seeder non idempotent / down inexact | ids déterministes + test `up/down/replay` ; `down()` ne touche que ces 3 ids |
| SDK publié mais mobile sur une version locale | version publiée déclarée et vérifiée en validation finale |
| Dérive silencieuse du contrat | contrôle `SKIP_FETCH=1` + `git diff --exit-code` |

## Complexity Tracking

| Violation / complexité | Pourquoi | Alternative rejetée |
|---|---|---|
| Wrapper DTO (`QuizSearchPageDtoOut`/`FeedPageDtoOut`) en plus de `PagedResult` | Springdoc ne résout pas `PagedResult<T>` via `ResponseEntity<*>` ; un type concret rend le contrat et le SDK stables | `@Schema(implementation = PagedResult::class)` → générique non résolu, `items` non typé dans le SDK |
| Second bean `GbifClient` dans `taxon` | isolation des modules : réutiliser le bean d'`observation` créerait une dépendance d'implémentation interdite | Déplacer le client dans `common` → dépendance GBIF imposée à tous les modules |
| Une seule valeur vernaculaire par taxon et par langue | `PK (taxon_id, language)` suffit à EXP-01 et garde le mapping simple ; le mobile n'affiche qu'un nom | Table multi-lignes sans clé stable → ordre non déterministe et mapping `@MappedCollection` ambigu |
| Seeder PROD (premier du dépôt) | un visiteur anonyme doit voir un catalogue non vide | Laisser Explorer vide pour un visiteur : EXP-01 non démontrable |
| Ingestion GBIF dans `registerTaxon` (chemin d'écriture) | la donnée doit être disponible à la lecture sans appel GBIF côté mobile | Ingestion à la lecture → latence et appels GBIF en cascade sur `search` |

## Gates

| Étape | Commande |
|---|---|
| Domaine + persistance taxon | `mvn -pl taxon -am test` |
| Contrat quiz + seeder | `mvn -pl quiz -am test` |
| Contrat feed | `mvn -pl feed -am test` |
| Intégration web + seed | `mvn -pl server test` |
| Avant merge | `mvn test` depuis `api/` |
| SDK | `sdk/scripts/generate.sh` puis `SKIP_FETCH=1 sdk/scripts/generate.sh` + `git diff --exit-code sdk/src sdk/specs` |
| Seed | `./seed up --type prod --only quiz:editorial-quizzes` puis `GET /api/v1/quizzes/search?size=5` sans auth |
| Cohérence | `/speckit.analyze` (après tasks), re-run après flow-back |

## Ordre d'exécution

1. **A** — contrat de pagination (spec + contrôleurs + tests + flow-back constitution).
2. **B** — vernaculaire (domaine → migration → persistance → GBIF → workflows → contrat quiz → tests).
3. **C** — seeder éditorial (+ test + exécution).
4. **D** — SDK régénéré, versionné, publié, dérive contrôlée.
5. `mobile` consomme le SDK publié (hors de cette spec).

## Décisions produit (miroir mobile)

- **NQ1=A** : repli du vernaculaire = **nom scientifique** ; l'API renvoie `null`, le mobile applique le repli.
- **NQ2=A** : TTL 30 jours, serve stale, refresh à l'usage, purge à la déconnexion — **mobile**.
- **NQ3=C** : cache de **toutes** les métadonnées taxon, LRU configurable — **mobile**.
- **Runtime `PagedResult` non modifié** : le correctif est dans l'OpenAPI et le SDK.
