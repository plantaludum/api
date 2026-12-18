# PLANT-66 — validation après implémentation

Guide de preuves à produire, pas un compte rendu de tests exécutés. Depuis `api/`, Java 21, Maven avec accès aux dépendances du projet, Docker pour Testcontainers. PostgreSQL jetable migré par Liquibase, fixtures CoL Plantae et DWCA synthétiques, faux GBIF (transport Ktor ou serveur local sans accès extérieur), compte fictif, horloge contrôlée et barrières de synchronisation. Ne jamais utiliser un compte réel ni les commandes de demande de téléchargement. Démarrer avec les deux workers activés dans la composition web de test ; piloter les échéances sans dormir 30 jours.

## Témoin initial

- Base `e4199c4aea7964460f658f8bf89939e32dae6d07`, Java 21.0.10, Maven 3.9.15, Docker `desktop-linux`. Image utilisée : `postgres:17-alpine` (`sha256:29e645e20571728f22df398b9954bb6c1cefec390d99ed4e26308fc2f52d6a37`).
- Depuis la base exacte, un test temporaire dérivé de `BaseWebTest` (PostgreSQL jetable, migrations et sécurité fictive) a capturé `GET /v3/api-docs` avec `mvn -o -pl server -am -Dtest=OpenApiWitnessTest -Dsurefire.failIfNoSpecifiedTests=false test` sous ticket. Surefire : 1 test, aucun échec, aucune erreur ni omission.
- Dans les deux documents, `POST /api/v1/quizzes` porte `createQuiz`, annonce `201` et `400`, et référence transitivement huit schémas. La projection JSON de l’opération complète et des références transitives est identique au SDK versionné (SHA-256 `1975561ad0e847cea84b1a2b7ca603ade05e0e4c3ae587e782d345674c52f389` après tri des clés et indentation de deux espaces). Aucun écart préexistant sur cette projection.
- Après ajout des workers, `CreateQuizOpenApiContractTest` a reproduit la même projection et le même SHA-256. `OPENAPI_WITNESS=/chemin/local.json` permet de capturer le document du test sans modifier le SDK.

## Preuves ciblées après correction

Sur l’arbre de `1afea52`, Java 21.0.10, Maven 3.9.15, Docker `desktop-linux`,
`postgres:17-alpine`, GBIF simulé, exécuté :

```bash
mvn -o -fae -pl server -am \
  -Dtest=QuizTaxonsObservationsEnrichmentBatchIntegrationTest,QuizTaxonsObservationsEnrichmentFlowIntegrationTest,CreateQuizOpenApiContractTest,QuizPersistenceAdapterArrowContractTest,ObservationPersistenceAdapterArrowContractTest,GbifDownloadAdapterTest,DependencyRuleTests,DwcaImportIntegrationTest,TaxonObservationsEnrichmentRequestStoreIntegrationTest,TaxonObservationsEnrichmentMigrationTest,SpeciesCoverageTest \
  -Dsurefire.failIfNoSpecifiedTests=false clean test
```

Surefire : **140 tests, 0 échec, 0 erreur, 0 ignoré**. Les preuves comprennent le bail
outbox sur deux connexions et l’ACK bloqué jusqu’après expiration, le backoff 5–300 s,
l’admission distincte O/M, l’isolation du singleton `OVERSIZE`, la conservation de la
réservation après un échec d’une archive à clé connue, et un deuxième bloc en échec
sans annuler le premier bloc ni retarder l’autre membre. La reprise conserve l’ID et
les crédits ; la photo déjà interdite ne revient pas. Les barrières web couvrent le
lot qui aboutit pendant Search et la voie rapide qui atteint 20 pendant le POST.
L’historique vide ne réarme pas la soumission incertaine.

## Exécution

```bash
mvn -pl quiz -am test
mvn -pl observation -am test
mvn -pl server -am test
mvn test
```

Attendu : `BUILD SUCCESS` pour chaque périmètre, vérifier dans les rapports Surefire les suites réellement lancées, notamment intégration PostgreSQL et `arch/DependencyRuleTests`. Un Docker absent avec tests ignorés ne valide pas les preuves. Écrire d’abord les scénarios qui échouent sur l’état initial, puis valider les parcours ciblés et enfin le réacteur transverse avant merge.

## Création et contrat — US1, FR-001/005/007, SC-001/002

- `quiz` : compléter `QuizPersistenceAdapterArrowContractTest`, couvrir avec `QuizPersistenceAdapterArrowContractTest` et `TaxonObservationsEnrichmentRequestStoreIntegrationTest` les vrais agrégats JDBC. Suspendre avant commit : une seconde connexion et le livreur ne voient aucune intention. Injecter une faute après chaque insert et au commit : ni agrégat, ni enfant, ni intention ; l’erreur est traduite hors transaction. Commit nominal → une intention avec sélection distincte ; arrêter avant livraison puis redémarrer. Rejet de validation, sélection abandonnée, aperçu, consultation et seed CLI → zéro intention de cette feature.
- `server` : `QuizTaxonsObservationsEnrichmentFlowIntegrationTest`, composition réelle et utilisateur authentifié. Bloquer les réponses GBIF par une barrière et vérifier le **201** et le corps habituel avant libération ; refaire avec workers arrêtés, compte absent et transport défaillant. Vérifier consultation, visibilité, épingles, absence de champ d’import. Comparer opération `createQuiz`, réponses et schémas référencés de l’OpenAPI produite au témoin avant changement et à `sdk/specs/api-docs.json` ; conserver `QuizContractDriftTest`. Aucun diff SDK/mobile attendu.
- Démarrer en profil CLI et vérifier zéro prise de bail. Dans `quiz` et `observation`, déclarer `.incoming("in.scheduling")` dans `DependencyRuleTests`, préserver confinement du registre à `adapter.out.module`/`config`, indépendance des adapters et des ports. Vérifier que le livreur ne dépend que du contrat publié et que les pilotes ne connaissent pas le JDBC.

## Couverture et regroupement — US1/2, FR-002/003/004/005/009, SC-001/003/006

Dans `observation`, `SpeciesCoverageTest` et `TaxonObservationsEnrichmentRequestStoreIntegrationTest` : mesurer sur le store réel selon [le modèle](data-model.md). Pl@ntNet + iNaturalist, média interdit, `UNKNOWN` historique, observation sans photo, exact = espèce, variété, genre, famille, clé absente. Une observation contenant trois photos distinctes et une URL répétée vaut **1/3** ; deux occurrences distinctes partageant la même URL comptent **1 média chacune** (identité couple occurrence + URL, sauf connaissance contraire du store). Aucun descendant transmis comme sélection ne déclenche un lot pour son ancêtre.

| Fixture | Résultat attendu |
|---|---|
| O=0, 99, 100, 101 ; M=O ; rapide retenue par barrière | Seuil 100 : lot 0 et 99 ; seuil 101 : aussi 100. Aucune prise du 101. |
| O/M=12/12, seuil 100 | Rapide et lot ; la voie rapide ne se substitue pas au lot. |
| O/M=12/12, seuil 10 | Rapide seule, gain maximal 8, aucun lot. |
| O/M=10/20, seuil 100 | Lot seul, zéro GET rapide. |
| O/M=30/30, seuil 100 | Lot seul, zéro GET rapide (exemple de lot seul cohérent). |
| Seuil 15, O/M=12/12 puis 20/20 avant gel | Relecture au gel : espèce retirée. Si une demande est déjà partie, aucun changement de corps. |
| Seuil 101, cible 25, O=30 | Éligible au lot malgré la cible plus basse. Cible atteinte après import ; ingestion non plafonnée. Zéro et valeurs négatives de chaque propriété refusés indépendamment, seuil sans plancher 20. |
| Espèce seule > 100 000 paramètres ou > 3 M lignes | `OVERSIZE` interne observable ; aucun POST supplémentaire, aucune boucle, voie rapide inchangée, espèce jamais comptée importée. |

Deux créations valides à 30 s d’intervalle avec espèces candidates `{A,B}` et `{B,C}` plus témoins couverts : après 60 s un POST pour `{A,B,C}`. À l’instant suivant, `{B,D}` → seulement D dans le prochain lot. Ajouter une espèce sous le seuil déjà couverte par une demande active ou récente : elle est absente du nouveau corps, n’est pas redemandée et reste rattachée à sa demande, sans omission des autres candidates à soumettre. Refaire avec deux connexions concurrentes, ACK perdu, réception dupliquée, bail expiré et réveil tardif du premier worker : un seul envoi, aucune écriture du jeton périmé. Vérifier les gardes par résultat à 30 j (succès, partiel, vide) et 1 h (échec certain) juste avant et à l’échéance, sans remise en file spontanée ; seule une nouvelle création redemande après échéance. Un succès d’aperçu `009` ne vaut pas succès du lot.

## Recherche et indépendance — US3, FR-006/008/009, SC-004/005/006

Avec 12/12 au seuil 100, placer l’espèce sous garde récente, puis refaire avec une réservation `UNCERTAIN` : elle demeure candidate FR-002 ; aucun nouveau POST, mais Search peut apporter jusqu’à huit nouveaux médias, sans influencer le maintien de la garde de lot.

Compléter `GbifOccurrenceClientAdapterTest`, `PacedGbifOccurrenceClientTest`, ajouter `FillTaxonObservationsEnrichmentUseCaseTest`. Vérifier [les paramètres](contracts/gbif.md) et les bornes, puis :

- M=0, 20 photos sur 20 observations → 20 malgré le plafond historique de 10 ; M=12 → 8 nouveaux médias au maximum ; M=19 + une observation à trois photos → 20 ; M=20 ou 25 → zéro GET rapide. Page entièrement filtrée, doublons sur plusieurs pages puis gain après la troisième ; vérifier offsets bruts, fin pauvre, limite technique et 429 sans relance.
- Maintenir le POST ou le flux DWCA bloqué : observer les images rapides dans les lectures avant libération. Inverser les barrières : Search lent ou suspendu, lot finalisé et visible. Répondre ensuite avec une page obsolète, vérifier absence d’écrasement. Faire concourir les deux voies sur le même `gbif_id`, puis sur des espèces disjointes ; pas de doublon, verrou global ni attente réseau sous transaction. Conserver le fonctionnement du refresh et de l’aperçu existants.

## Lot et reprise — US2, FR-003 à 006, SC-003/004

- Étendre `GbifDownloadAdapterTest` et `GbifDownloadUseCaseTest` : comparer au [JSON de référence](contracts/gbif.md), inclure singleton, doublons, ordre, CLI racine inchangée. Simuler 420/429 avec délai, 400 isolable, compte refusé, dépassement global/espèce, **partition technique sans omission ni doublon, espèce seule indivisible en `OVERSIZE` sans POST supplémentaire ni boucle**, variation du précompte, état inconnu, lien différé, DOI tardif, ZIP incomplet, disque plein, taxon CoL 404 et archive backbone. Vérifier le nombre de POST par groupe, les échéances et la poursuite des autres membres.
- `TaxonObservationsEnrichmentRequestStoreIntegrationTest` et `ProcessTaxonObservationsEnrichmentDownloadUseCaseTest` : redémarrer avant POST, après acceptation distante avant sauvegarde de la clé, pendant `RUNNING`, après `SUCCEEDED`, puis après un bloc commité. En soumission incertaine simuler 0, 1, 2 rapprochements : seul l’unique vérifié autorise le rattachement ; à 0 ou 2, une absence dans l’historique ne vaut pas preuve d’absence, le renvoi ambigu reste bloqué par défaut, les réservations sont conservées, aucun second POST ni réarmement aveugle ; une levée par opérateur exige une preuve positive et une décision tracée. Même clé après perte du fichier, refus de reprise sur empreinte divergente. Vérifier purge `.part` et ZIP, conservation DOI et attribution.
- Étendre `DwcaImportIntegrationTest` : archive avec plusieurs membres, répétition d’un GBIF ID à cheval sur deux blocs, source étrangère, variété, date invalide, son, vidéo, URL invalide, licence média interdite sur occurrence autorisée et crédits de repli. Injecter un échec au deuxième bloc d’une espèce et terminer les autres. Rejouer : mêmes IDs d’observation épinglés, crédits et provenance, aucune URL dupliquée par occurrence, compteurs identiques à un import sans interruption. Contrôler les candidates sans confondre candidate à soumettre et première image rendue.
- Mesurer séparément : 990 locales + 15 nouvelles (seuil de test 1 001) → 1 005, atteint ; 32 exploitables nouvelles sur base vide → partiel, déficit 968 ; zéro ligne → vide ; toutes rejetées → vide avec source non nulle ; 32 connues seulement → partiel sans gain ; 8 déjà ajoutées par Search sur 32 exploitables → 24 ajouts du lot, 32 locales. Une cible déjà satisfaite par la voie rapide avec un import de lot vide reste **`EMPTY` pour le lot**, la couverture locale étant satisfaite séparément. Une licence d’occurrence admise avec média interdit reste rejetée ; une licence hors des trois filtres du POST n’est pas demandée, sans élargir ni restreindre la validation média/occurrence existante. Un import interrompu reste en reprise ou en échec, pas en succès. Vérifier compteurs par espèce et non somme d’archive.
- Sur base jetable, migration depuis le schéma précédent puis retour arrière après drainage selon [data-model.md](data-model.md) ; vérifier intégrité des quiz, médias et historiques existants.

Pour le cas `UNCERTAIN`, vérifier aussi l’intervention sur faux transport : historique vide seul ou ancienne tentative encore en vol → ni réarmement ni POST, même après expiration des fenêtres ordinaires ; preuve positive suffisante qu’aucune demande n’a été créée et émetteurs précédents neutralisés → seul l’opérateur peut autoriser le réarmement, avec preuve, décision et acteur tracés. L’association d’une clé unique vérifiée ne provoque jamais un POST supplémentaire.

## Preuves finales (T031)

Java 21.0.10, Maven 3.9.15, Docker `desktop-linux`, `postgres:17-alpine`, GBIF simulé (transport Ktor et serveur local), compte fictif. Surefire : 0 échec, 0 erreur, 0 ignoré.

| Commande | SHA | Résultat |
|---|---|---|
| `mvn -o -fae test` (réacteur complet, 13 modules) | `d05a18f` | BUILD SUCCESS, 812 tests |
| `mvn -o -pl server -am test` | `63ad028` puis suites ajoutées incluses dans le réacteur | 150 tests au dernier passage dédié |
| `mvn -o -pl observation -am test` | `4a618bd`, puis inclus dans le réacteur | incluse dans le total ci-dessus |

Le réacteur complet à `d05a18f` couvre les suites `quiz`, `observation` et `server` : ArchUnit, PostgreSQL (migration et rollback avec données, atomicité, baux sur deux connexions, regroupement, reprise, import DWCA par blocs, voie rapide), contrat HTTP et import. `CreateQuizOpenApiContractTest` (opération, réponses, schémas référencés et sécurité) et `QuizContractDriftTest` passent. Aucun fichier `sdk/` ni `mobile/` n’est modifié par la branche ; aucun Gradle ni publication SDK n’a été nécessaire.

Les tests dédiés aux trois défauts de la revue finale sont `DwcaImportIntegrationTest` (licences contradictoires, interdiction entre espèces, bloc CLI de 12 000 occurrences), `TaxonObservationsEnrichmentRequestStoreIntegrationTest` (course lecture/interdiction sur deux connexions) et `QuizTaxonsObservationsEnrichmentBatchIntegrationTest`.

Revue indépendante : une revue neuve de `e4199c4..1f77d3d` n’a trouvé aucun défaut critique de code ; ses trois conditions (exécution à HEAD, export de la table des interdictions avec rollback testé, réconciliation des tâches) sont traitées à `d05a18f`.

## Analyse finale (`/speckit.analyze`)

Contrôle croisé de `spec.md`, `plan.md`, `tasks.md`, `data-model.md` et `contracts/gbif.md` : 9 FR et 6 SC tous référencés par au moins une tâche et une preuve ; 32 tâches sur 32 cochées ; aucun écart de contrat ouvert. Les écarts de noms de fichiers et les décisions d'activation sont consignés dans `tasks.md` (flow-back) et `docs/enrichment.md`.

## Clôture après correction des risques moyens

`mvn -o -fae test` sur l'arbre de `7416720` (Java 21, `postgres:17-alpine`, GBIF simulé) : BUILD SUCCESS, 842 tests, 0 échec, 0 erreur, 0 ignoré. Seul ce fichier change ensuite. Cinq relectures indépendantes en lecture seule ; la cinquième ne relève aucun défaut critique ni important. Ses mineurs figurent dans les limites connues de `docs/enrichment.md`.

## Reprise automatique après panne GBIF

`mvn -pl observation -am test` : `TaxonObservationsEnrichmentBatchResumeIntegrationTest` simule une panne de dix sondes (1, 2, 4, 8, 15, 30 puis 60 min), vérifie qu’aucune lecture ne part entre deux échéances, puis la reprise vers `READY_TO_SAVE` sans aucun POST.

Les témoins de FR-006 couvrent les variantes BY-ND et BY-NC-ND, les cinq licences admises, le refus d’une photo sans licence ni auteur (avec auteur, elle garde la licence de l’occurrence ; avec licence et sans auteur, elle est conservée), Search sous licence d’occurrence compatible, le DWCA quiz et `./ingest`, et la réévaluation d’une photo déjà stockée. Vérifier la stabilité de l’identifiant d’observation, l’exclusion de la photo au comptage et à la lecture, et l’absence d’interdiction permanente pour un ND isolé. Un doublon ND dont la ligne tronquée a perdu son crédit reste non affichable sans entrer au registre permanent. Un refresh peut conserver une nouvelle preuve ND même si aucune photo n’est affichable.

Preuve Implement : le réacteur `mvn -o -fae -Dkotlin.compiler.incremental=false -Dmaven.repo.local=<dépôt-isolé> test` passe sous Java 21 avec PostgreSQL jetable et GBIF simulé : **862 tests, 0 échec, 0 erreur, 0 ignoré**. Les deux régressions ci-dessus échouaient avant correction dans la suite ciblée (53 tests). La revue humaine du diff reste ouverte (T039).

## Après l’essai GBIF (2026-12-18)

Tests ajoutés : `DwcaImportIntegrationTest` (`DETECTED`, multi-dataset avec rejets comptés, création unique d’une sous-espèce), `GbifEnrichmentPageTest` (statuts bruts et motifs), `FillTaxonObservationsEnrichmentUseCaseTest` (sous-espèce confirmée, conflit, non confirmée), `ProcessTaxonObservationsEnrichmentDownloadUseCaseTest` (ancien prédicat reconnu), `TaxonPersistenceAdapterArrowContractTest` (création concurrente), `TaxonObservationsEnrichmentMigrationTest` (type `dataset_id`).

Transition d’une base d’essai déjà migrée : voir `docs/enrichment.md`, section « Transition de la base d’essai PLANT-66 ».
