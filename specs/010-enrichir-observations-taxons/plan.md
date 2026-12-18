# Implementation Plan: PLANT-66 — Enrichir les taxons à la création d’un quiz

**Feature** : `010-enrichir-observations-taxons` · **Branche de travail** : `feat/plant-66-quiz-enrichment` · **Base API** : `e4199c4` · **Entrée** : [spec.md](spec.md), [clarify.md](clarify.md)

## Résumé

La transaction qui crée le quiz enregistre aussi une intention locale durable. Après commit, un livreur la transmet à `observation` par un contrat interne idempotent. Aucun comptage, contrôle taxonomique ou appel GBIF supplémentaire sur le chemin HTTP. `observation` lance deux traitements indépendants :

- **Rapide** : sous 20 médias réutilisables, viser **20 au total** par Occurrence Search, toutes sources admises par la recherche existante. Au mieux, par pages, sans boucle de relance.
- **Lot** : mutualiser sur 60 s les espèces de plusieurs créations sous le seuil local strict de **100 observations illustrées**. Revalider au gel après la garde FR-005 (les espèces déjà couvertes ne sont pas redemandées), demander un DWCA iNaturalist pour l’ensemble des candidates à soumettre retenues, importer tout ce qui est exploitable et mesurer par espèce le déficit local par rapport à **1 000 observations**. Aucun volume garanti ni quota envoyé à GBIF. Une partition technique en groupes disjoints sans omission n’est admise que si les limites GBIF ou le plafond local l’imposent ; une espèce seule indivisible reste en `OVERSIZE` interne, sans boucle et sans impact sur la voie rapide.

## Contexte technique et contraintes

API Kotlin 2.3.21 / Java 21 / Spring Boot 4.0.3, Maven, Arrow, coroutines, Spring Data JDBC, PostgreSQL, Liquibase, Ktor et SDK GBIF JVM 0.3.0 existants. Serveur web et CLI partagent la composition ; seuls les serveurs web prêts démarrent les travaux. Kotest, AssertK, ArchUnit, Testcontainers PostgreSQL et transport simulé. Pas de nouvelle infrastructure.

4–10 sélections par création ; trafic multi-instance, arrivées concurrentes et archives potentiellement beaucoup plus grandes que la cible. Une seule intention insérée par création, accès groupés aux compteurs, staging SQL, mémoire bornée par page/bloc. Confirmer le quiz avant tout résultat distant, y compris si GBIF est indisponible. Aucune nouvelle attente côté formulaire, aucun statut technique dans les réponses, aucune modification de visibilité, d’épingles ni de sélection des images.

Dans `server/src/main/resources/application.yml`, propriétés proposées `observation.taxon-observations-enrichment.observation-threshold=100` et `observation.taxon-observations-enrichment.observation-target=1000`, entiers positifs indépendants, validation au démarrage, ni ordre imposé ni plancher de 20. Figer les valeurs du lot pour la mesure et la reprise. La cible rapide de 20 est fixe. Le commentaire du plafond existant `max-observations-per-taxon: 10` doit préciser sa portée (refresh courant seulement), pas changer sa valeur. Dataset et règles de `./ingest gbif` inchangés.

## Constitution Check

Références : API 1.0.1, mobile 1.0.0, `AGENTS.md`, `.opencode/commands/speckit.plan.md`. Contrôle de conception, pas une déclaration de conformité du futur code.

| Porte | Avant recherche | Après conception |
|---|---|---|
| I–II, priorité et chaîne | Specify et Clarify disponibles, spec normative | Plan phases 0–1 seulement. Checklist, tâches et analyse sans critique/élevée avant implémentation. |
| III–IV, conformité | Prévoir preuves distinctes | [Validation](quickstart.md), revue du diff, réconciliation des écarts et nouvelle analyse obligatoires avant clôture. |
| V–VI, pilotage et MVP | PLANT-66, PLANT-72 lié, périmètre API | Aucune donnée privée dans les artefacts, aucun changement MVP, cache ou parcours. |
| Isolation et dépendances | `quiz` consomme déjà `observation-api`, `observation` consomme `taxon-api` | Même graphe Maven, ports et registre locaux ; aucune table partagée entre contextes, aucun appel direct d’implémentation. |
| Schéma et exploitation | PostgreSQL/Liquibase, CLI hors boot | Ajouts compatibles, reprise et rollback dans [data-model.md](data-model.md). |
| Contrats et mobile | Q3, aucun nouveau besoin HTTP | Comparaison OpenAPI et tests de réponse ; ni SDK à republier ni modification mobile. |
| Tests | Ciblés et transverses requis | Tests de transaction, contrat GBIF, concurrence réelle, données et ArchUnit puis `mvn test` prévus. |

**Résultat** : portes de conception satisfaites sans dérogation. Au seuil par défaut, la voie rapide implique une candidature au lot ; la revalidation et la garde décident séparément si elle donne lieu à une nouvelle demande. La voie rapide s’exécute seule à 12/12 au seuil 10, ou lorsqu’un lot est sous garde à seuil 100. Le cas 30/30 hors garde illustre le lot seul. Voir [recherche](research.md) et [validation](quickstart.md).

## Structure de la feature

`specs/010-enrichir-observations-taxons/` : [recherche et preuves](research.md), [données et transitions](data-model.md), [contrat GBIF](contracts/gbif.md), [validation reproductible](quickstart.md). Les règles de reprise et la définition des compteurs sont centralisées dans le modèle.

### Carte des responsabilités futures

Chemins Kotlin relatifs à `<module>/src/main/kotlin/org/plantaludum/base/<contexte>/`, contexte `observation` pour `observation-api`. Les noms nouveaux sont internes sauf le contrat inter-module :

| Zone | Point d’évolution et responsabilité |
|---|---|
| `observation-api` | Nouveau `application/port/in/TaxonObservationsEnrichmentApi.kt` : `suspend fun accept(command: TaxonObservationsEnrichmentCommand): Either<ApplicationError, TaxonObservationsEnrichmentAcceptedEvent>`. Commande `quizId: String`, `taxonIds: List<String>` ; événement d’acquittement `quizId` seul. Aucune route. |
| `quiz` | `adapter/out/persistence/QuizPersistenceAdapter.kt`, `config/QuizPersistenceConfig.kt` : atomicité agrégat + intention. Nouveau `QuizTaxonsObservationsEnrichmentOutboxAdapter` en persistance, port sortant de livraison vers `adapter/out/module/QuizTaxonsObservationsEnrichmentAdapter` consommant le contrat publié. `application/workflows/DeliverQuizTaxonsObservationsEnrichmentUseCase` orchestre la livraison, piloté via port entrant. |
| `observation` | `config/ObservationApiConfig.kt`, `ObservationModuleAdapterConfig.kt` et `adapter/out/module/LocalTaxonObservationsEnrichmentApi.kt` : enregistrement et délégation par `ModuleApiRegistry` comme `LocalObservationApi`. `application/workflows/AcceptTaxonObservationsEnrichmentUseCase` résout le rang via `TaxonResolutionPort`, consomme la réception et programme les voies. |
| `observation` | `domain/SpeciesCoverage.kt`, `domain/EnrichmentOutcome.kt` : mesures, déficit et issues. `application/port/out/EnrichmentStorePort.kt` et `adapter/out/persistence/EnrichmentStoreAdapter.kt` : réception, couverture, gardes, baux et transitions atomiques. Factoriser le prédicat SQL avec `ObservationPersistenceAdapter` à l’intérieur de la persistance. |
| `observation` | `application/workflows/FillTaxonObservationsEnrichmentUseCase` : une page par passage ; `GbifOccurrenceClientPort`, `adapter/out/gbif/{GbifOccurrenceClientAdapter,PacedGbifOccurrenceClient}.kt`, `application/workflows/SpeciesAttachment.kt` et écriture incrémentale protégée côté persistance. |
| `observation` | `application/workflows/ProcessTaxonObservationsEnrichmentDownloadUseCase` : préparer, soumettre, suivre, sauvegarder et reprendre selon l’état. `GbifDownloadPort`, `adapter/out/gbif/GbifDownloadAdapter.kt`, `config/ObservationImportConfig.kt` : sélection groupée, **partition technique seulement sous limite** avec `OVERSIZE` interne, erreurs typées, statuts et rapprochement. Garder `GbifDownloadUseCase` comme façade CLI. |
| `observation` | `application/workflows/ImportDwcaUseCase.kt`, ports `DwcaSourcePort` et `ObservationBulkLoadPort`, `adapter/out/dwca/DwcaZipReader.kt`, `adapter/out/persistence/ObservationBulkLoader.kt` : réutiliser lecture, projection et fusion, ajouter le mode lot interne et ses compteurs transactionnels. Aucun adapter n’en appelle un autre. |
| `quiz`, `observation` | Dans chaque `config/TaxonObservationsEnrichmentConfig.kt` (observation) ou `config/QuizTaxonsObservationsEnrichmentConfig.kt` (quiz), câbler `adapter/in/scheduling` vers les ports entrants. Propriétés dans la config, valeurs immuables injectées. Dans `src/main/resources/db/changelog/<contexte>/db.changelog-<contexte>.yaml` : migrations additives respectives. |
| `server`, documentation | `PlantaludumApplication.kt` distingue déjà le lancement web du builder sous profil `cli` : conditionner les workers au mode servlet et hors profil `cli` dans leurs configs. `docs/modulith.md`, `docs/ingestion.md`, `docs/enrichment.md` : propriété, configuration, SQL de suivi en lecture seule, résolution d’incertitude, conservation et citation. |

### Ordonnancement et exploitation

Au signal de disponibilité du serveur, démarrer des boucles de coroutine supervisées à cycle de vie Spring, séparées pour livraison, rapide, coordination distante et import ; arrêt coopératif et libération conditionnelle des baux. Réveil toutes les secondes si inactif pour livraison et rapide, toutes les 5 s pour lot/import ; l’échéance durable commande les appels. Ne pas occuper une connexion pendant le polling. Encadrer les IO bloquantes, isoler la capacité du transfert long du client Search et réserver du pool JDBC à la création et à la résolution pendant le staging. Propager `CancellationException`, traiter les `Either` et traduire les erreurs d’infrastructure aux frontières.

Journaux structurés par clé de lot, espèce, phase, issue et volumes ; suivi SQL des attentes, âge, baux expirés, déficits, refus, erreurs, clés incertaines et DOI manquants. Pas de métrique à cardinalité par utilisateur ni de payload de quiz dans les logs. Aucune action opérateur via l’API utilisateur.

## Complexity Tracking

Pas de dérogation. La double écriture locale intention/réception évite le couplage transactionnel inter-module ; l’historique par membre conserve la preuve d’ajouts nets après un crash. Le coût résiduel est du stockage de métadonnées et une résolution opérateur en cas de POST indécidable. La voie rapide et la consultation ne dépendent pas de cette résolution.

## Reprise automatique des lots suspendus

Un lot `SUSPENDED` a une clé connue : la voie du lot le réclame à l’échéance persistée et relit cette clé, sans POST ni migration. Les délais (15, 30, 60 min) bornent la charge à une lecture par heure pendant une panne longue. Un refus répété reste à l’opérateur. Règles dans [data-model](data-model.md).

## Validation des licences photo

Le décodage de la licence distingue ND avant de reconnaître les familles autorisées. Les deux transports GBIF et les imports DWCA utilisent ce décodage ; la sélection SQL et le domaine écartent les photos explicitement ND. Une preuve relue à la source permet d’écarter la photo correspondante sans effacer l’observation ni ses épingles. Les libellés historiques sont conservés sans preuve, et le registre des interdictions permanentes reste distinct de la validation de la licence du jour. T036–T038 couvrent Implement et ses validations ; T039 correspond à la revue humaine.

## Corrections après l’essai GBIF (2026-12-18)

| Sujet | Réalisation |
|---|---|
| Présence | `GbifOccurrenceClientAdapter` lit `occurrenceStatus` dans le JSON brut (`DETECTED` ou `PRESENT`), compte statuts et rejets par page ; `TaxonObservationsEnrichmentDwcaMerger` accepte les deux statuts et calcule un diagnostic par espèce. |
| Datasets | `GbifOccurrenceFilter.datasetKey` devient optionnel, `humanObservationsOnly` ajoute `BASIS_OF_RECORD`. `LEGACY_ENRICHMENT_DATASET` fait reconnaître l’empreinte des lots déjà gelés ; `PRESENT`↔`DETECTED` est aussi toléré dans l’écho de l’historique GBIF. Changeset `observation-10-dataset-id-int`. |
| Sous-espèces | `TaxonApi.ensureColSubspecies` (module `taxon`), port `TaxonResolutionPort.ensureSubspecies`, confirmation par `GbifDownloadAdapter.confirmSubspecies`, dans l’import DWCA et dans la voie rapide (`FillTaxonObservationsEnrichmentUseCase`). |
| Provenance | `TaxonObservationsEnrichmentCommand(sourceId, taxonIds, triggerType)` ; tables `…_request`, `…_request_species`, `…_request_batch`. |
| Noms | Voir [data-model](data-model.md). Les identifiants Liquibase des changesets déjà appliqués sont conservés. |
| Transition locale | `docs/specs/plant-66-transition-essai.sql`, éprouvé sur une copie de la base d’essai ; voir `docs/enrichment.md`. |
