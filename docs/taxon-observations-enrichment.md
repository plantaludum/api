# Enrichissement des observations de taxon

Ce document explique comment Plantaludum ajoute des observations illustrées (photos GBIF) aux
espèces d'un quiz qui en ont trop peu : ce qui déclenche le travail, le parcours d'une demande,
les tables PostgreSQL qui le portent et les décisions de conception. Il s'adresse à un développeur
qui découvre le projet. L'exploitation (activation, reprise d'un lot bloqué, requêtes SQL de
l'opérateur) est dans [`enrichment.md`](enrichment.md) ; ici, on comprend.

Le code, les changesets Liquibase (`quiz-9-enrichment-outbox`, `observation-9-quiz-enrichment`,
`observation-10-dataset-id-int`) et `application.yml` font foi. Les raisons des choix viennent de
la [spec](../specs/010-enrichir-observations-taxons/spec.md).

## En bref

- **Le problème.** Un quiz montre des photos d'espèces. Une espèce rare n'en a que quelques-unes,
  voire aucune, dans le cache local d'observations.
- **La réponse.** Quand un quiz est créé, ses espèces peu illustrées sont complétées depuis
  [GBIF](https://www.gbif.org), sans que la création du quiz attende ni dépende de GBIF.
- **Deux voies indépendantes.** Une voie *rapide* (GBIF Occurrence Search, quelques pages, vise 20
  médias locaux par espèce) et une voie *lot* (GBIF Occurrence Download, une archive DwC-A
  partagée par toutes les espèces en attente, vise une couverture large).
- **Tout est durable.** Chaque étape écrit dans PostgreSQL ; un redémarrage reprend au dernier
  point validé. Aucune file en mémoire.
- **Pour déboguer.** Une espèce qui n'a rien reçu : voir
  [Quand une espèce n'a rien reçu](#quand-une-espèce-na-rien-reçu).

Ne pas confondre avec l'autre mécanisme décrit dans [`enrichment.md`](enrichment.md) : le
remplissage à la demande (recherche d'espèces, détail d'un quiz, CLI `./enrich`) passe par
`RefreshTaxonMediaUseCase` et la table `taxon_media_refresh`. Les deux mécanismes alimentent les
mêmes tables `observation` et `observation_media`, mais ne partagent aucune décision :
l'enrichissement décrit ici ne lit ni n'écrit `taxon_media_refresh`.

## Ce qui déclenche l'enrichissement

Aujourd'hui, un seul déclencheur : **la création d'un quiz enregistré** (`trigger_type =
QUIZ_CREATED`, `source_id` = identifiant du quiz). Rien ne se passe à la lecture, à l'aperçu d'une
recherche ni à l'abandon d'un formulaire.

Le point d'entrée est un contrat du module `observation-api`,
`TaxonObservationsEnrichmentApi.accept(TaxonObservationsEnrichmentCommand)` :

```kotlin
TaxonObservationsEnrichmentCommand(sourceId, taxonIds, triggerType = "QUIZ_CREATED")
```

La paire `(triggerType, sourceId)` est la clé d'idempotence ; `trigger_type` est un `varchar(32)`
libre, sans contrainte de valeurs. Un nouveau déclencheur (par exemple un import ou une action
d'administration) n'a donc pas besoin de nouvelle table : il choisit un `trigger_type`, un
`source_id` stable et appelle `accept`, de préférence derrière une boîte d'envoi comme celle du
quiz pour garantir que l'intention survit à un crash. Les routes de quiz n'exposent aucun statut
d'enrichissement.

Seules les **espèces** sont évaluées. Une clé qui n'est pas elle-même une espèce du référentiel
(genre, famille, sous-espèce, clé inconnue) est ignorée sans erreur.

## Les modules et l'activation

| Module | Rôle |
|---|---|
| `quiz` | Écrit l'intention dans sa boîte d'envoi, dans la transaction du quiz, puis la livre. Ne connaît ni GBIF ni les tables d'observation. |
| `observation` | Possède toute décision de couverture, la voie rapide, le lot, l'import et ses tables. |
| `taxon` | Résout le rang d'une clé (`resolveObservationTaxa`) et crée une sous-espèce absente (`ensureColSubspecies`). |

Les modules ne se lisent jamais l'un l'autre en SQL : le lien passe par le contrat
`TaxonObservationsEnrichmentApi` (module `observation-api`) et par les identifiants Catalogue of
Life, sans clé étrangère entre modules.

Les travailleurs (livreur du quiz, voie rapide, lot, import, purge des archives) ne démarrent que
dans le **serveur web** avec `TAXON_OBSERVATIONS_ENRICHMENT_ENABLED=true` (propriété
`observation.taxon-observations-enrichment.enabled`, `false` par défaut), et jamais avec le profil
`cli`. Désactivé, la création d'un quiz écrit quand même son intention dans la boîte d'envoi : elle
attend, sans bail, jusqu'à l'activation. Le lot a aussi besoin d'un compte GBIF technique
(`GBIF_USERNAME`, `GBIF_PASSWORD`) ; sans compte, les espèces en attente d'un lot sont closes
en échec `ACCOUNT_MISSING`, mais la voie rapide, qui n'authentifie pas, continue de fonctionner.

## Le parcours d'une demande

### De la création du quiz à la mise en file

![Séquence de la création d'un quiz à la mise en file des espèces](diagrams/taxon-observations-enrichment-request-flow.svg)

Source : [`diagrams/taxon-observations-enrichment-request-flow.puml`](diagrams/taxon-observations-enrichment-request-flow.puml).

1. **Une transaction, deux lignes.** L'adaptateur JDBC du quiz insère le quiz *et* une ligne de
   `quiz_taxons_observations_enrichment_outbox` (les `taxon_id` distincts du quiz). Aucun appel à
   GBIF ni au module `observation` n'a lieu dans cette transaction : une panne des travailleurs ne
   peut donc pas empêcher de créer un quiz.
2. **Livraison au moins une fois.** Le livreur du quiz (une passe par seconde) prend un bail de
   60 s sur une ligne due, le renouvelle toutes les 20 s et appelle `accept`. Sur échec, la ligne
   revient après 5 s, 10 s, 20 s... plafonné à 5 min, avec un avertissement dès 5 échecs. Il
   supprime la ligne seulement après l'acquittement.
3. **Reçu.** `accept` regarde d'abord si le reçu `(QUIZ_CREATED, quiz_id)` existe. Sinon, il résout
   les rangs hors transaction, ne garde que les espèces, puis ouvre une transaction qui insère le
   reçu (`ON CONFLICT DO NOTHING`). Seule la livraison qui insère le reçu poursuit ; un rejeu,
   même longtemps après, ne change rien.
4. **Deux mesures par espèce**, comptées dans la même transaction, sur le cache local, tous
   datasets confondus et sans limite de lecture :
   - **O** : nombre d'observations distinctes qui portent au moins un média réutilisable ;
   - **M** : nombre de médias réutilisables, comptés par couple (observation, URL).

   Un média est *réutilisable* s'il est de type `STILL_IMAGE` et si sa licence n'est ni
   `ALL_RIGHTS_RESERVED` ni `NO_DERIVATIVES`. Les anciennes lignes `UNKNOWN` comptent, selon la
   politique de lecture du cache historique. Ces mesures sont recalculées à chaque décision :
   aucune valeur n'est déduite d'un échantillon.
5. **Deux décisions indépendantes** :
   - `M < 20` : la voie rapide passe à `READY` (sauf si elle est déjà `READY` ou `RUNNING`) ;
   - `O < 100` : l'espèce est *candidate au lot*, et reçoit `batch_waiting_since` si elle n'a pas
     de lot actif et que la garde `batch_eligible_at` est échue.
6. **Traçabilité.** Les espèces retenues sont inscrites dans `..._request_species`, avec
   `awaiting_batch = true` tant qu'aucun lot ne les a prises, et dans `..._request_batch` si un
   lot non terminé les contient déjà.

Au seuil par défaut, `M < 20` implique presque toujours `O < 100` (candidature au lot), mais une
candidature ne garantit pas une nouvelle demande à GBIF : la garde et le dernier recomptage au gel
peuvent l'écarter. La garde ne bloque jamais la voie rapide.

### Les deux voies de travail

![Activité des deux voies : rapide et lot](diagrams/taxon-observations-enrichment-lanes.svg)

Source : [`diagrams/taxon-observations-enrichment-lanes.puml`](diagrams/taxon-observations-enrichment-lanes.puml).

#### Voie rapide : GBIF Occurrence Search

Objectif : donner quelques images à l'espèce en quelques secondes, pendant que le lot, lui, met du
temps. Cible **20 médias réutilisables** (`SpeciesCoverage.FAST_MEDIA_TARGET`, constante du code).

- Une seule espèce `RUNNING` pour tout le déploiement (index unique partiel), bail de 60 s,
  renouvelé toutes les 20 s, et au moins **350 ms** entre deux GET, tous réplicas confondus
  (`fast_last_get_at`, `fast_pace_until` en cas de `Retry-After`).
- Une **page** par tour : `taxonKey`, `checklistKey`, `mediaType=StillImage`,
  `occurrenceStatus=PRESENT`, `basisOfRecord=HUMAN_OBSERVATION`, trois licences d'occurrence
  (`CC0_1_0`, `CC_BY_4_0`, `CC_BY_NC_4_0`), `limit = min(100, 100000 − offset)`. L'offset brut est
  persisté (`fast_offset`) et plafonné à 100 000, limite de GBIF.
- À l'écriture, sous verrou court par espèce : au plus `max(0, 20 − M)` **nouvelles** images, dans
  l'ordre de la page ; jamais d'observation créée sans image ; sur conflit `gbif_id`, l'observation
  existante est conservée et ses médias absents sont complétés. Puis recomptage et avance de
  l'offset dans le même commit. Si le lot a écrit entre-temps (`batch_media_revision` a changé), la
  page périmée est écartée.
- Une réponse `DETECTED` est traitée comme `PRESENT` (voir [décisions](#décisions-structurantes)).

États de `species_enrichment.fast_state` :

| État | Sens |
|---|---|
| `READY` | Une page reste à lire (initial, ou entre deux pages). |
| `RUNNING` | Une instance tient le bail. |
| `REACHED` | Au moins 20 médias réutilisables. |
| `EXHAUSTED` | GBIF n'a plus de résultat pour cette espèce. |
| `LIMITED` | Offset 100 000 atteint. |
| `FAILED` | Erreur réseau, 429 ou écriture impossible : la voie s'arrête, sans relance. |
| `NULL` | Jamais demandée (la mesure `M` était déjà ≥ 20). |

Aucune relance automatique n'a lieu après `REACHED`, `EXHAUSTED`, `LIMITED` ou `FAILED` : seule la
création d'un nouveau quiz contenant l'espèce, si elle reste sous 20 médias, la remet en `READY`.
Le lot couvre de toute façon la même espèce.

#### Voie lot : GBIF Occurrence Download

Objectif : couvrir largement plusieurs espèces à la fois avec **une seule** demande de
téléchargement, citable par DOI.

1. **Fenêtre de regroupement de 60 s**, fixe, depuis la première espèce en attente : les espèces
   de plusieurs quiz rapprochés partent ensemble.
2. **Comptage** chez GBIF (hors transaction, 50 espèces par requête). Si le total dépasse le
   plafond configuré ou si une requête dépasserait 99 990 espèces, le lot est partitionné avant
   l'envoi en groupes disjoints, sans omission ni doublon. Une espèce seule au-delà du plafond finit
   `OVERSIZE` : pas de POST, pas de boucle, voie rapide intacte.
3. **Gel atomique**, sous verrou de coordination PostgreSQL : on retire les espèces devenues
   complètes, déjà actives ou sous garde ; on crée `gbif_batch` (`SUBMITTING`) et ses
   `gbif_batch_species` ; l'instant du gel définit l'instant logique de l'envoi. Ensemble vide : aucun
   POST. Une espèce arrivée après le gel attend le lot suivant.
4. **Un seul POST** par lot, jamais un second (voir [décisions](#décisions-structurantes)), avec au
   plus un lot `SUBMITTING` ou `POLLING` par compte GBIF (index unique partiel).
5. **Attente** (`POLLING`, une lecture toutes les 60 s), puis **téléchargement** du ZIP DwC-A dans
   un répertoire privé, `.part` puis déplacement atomique, contrôle de taille et d'empreinte
   SHA-256 (`READY_TO_SAVE`).
6. **Import** (`IMPORTING`, un seul à la fois pour tout le déploiement) : l'archive est lue en
   staging, chaque occurrence est rattachée à l'espèce du lot par le module `taxon`, puis fusionnée
   par espèce, par `gbif_id` croissant, en blocs de 500, avec le curseur `last_gbif_id` validé dans
   le même commit que le bloc. Une reprise recommence après le curseur.
7. **Issue par espèce**, puis état final du lot.

Le lot importe **tout** ce que l'archive contient d'exploitable pour chaque espèce, au-delà de la
cible : voir [la cible n'est pas un plafond](#la-cible-de-1-000-nest-pas-un-plafond).

Issues par espèce (`gbif_batch_species.outcome`, recopiées dans `species_enrichment.batch_outcome`) :

| Issue | Sens | Prochaine candidature (`batch_eligible_at`) |
|---|---|---|
| `REACHED` | Import terminé, au moins une ligne importable, manque local nul. | 30 jours |
| `PARTIAL` | Au moins une ligne importable mais manque local > 0 (`DEFICIT`) ; ou toutes déjà connues (`NO_NET_GAIN`). | 30 jours |
| `EMPTY` | Zéro ligne importable : `NO_SOURCE` (rien chez GBIF) ou `ALL_REJECTED` (tout écarté par nos filtres). | 30 jours |
| `FAILED` | Erreur technique, taxon distant introuvable, compte absent, refus, échec distant... | 1 heure |
| `OVERSIZE` | Espèce seule au-delà du plafond de lignes (`LIMIT`). | 1 heure si écartée avant envoi |

Les 30 jours et 1 heure sont des constantes du code (`batch_eligible_at` est écrit à la fin de
l'issue). Un lot `ARCHIVE_HELD` garde ses espèces réservées : ni l'expiration de la garde ni un
nouveau quiz ne les libèrent.

### États d'un lot

![États de gbif_batch](diagrams/taxon-observations-enrichment-batch-states.svg)

Source : [`diagrams/taxon-observations-enrichment-batch-states.puml`](diagrams/taxon-observations-enrichment-batch-states.puml).

| État | Sens | Qui le quitte |
|---|---|---|
| `SUBMITTING` | Gelé, POST en cours. Bail de 60 s. Seul état d'où part le POST, jamais ré-entré. | Le worker du lot. |
| `UNCERTAIN` | Le POST a peut-être atteint GBIF, mais on n'a pas la clé. Espèces réservées. | Rapprochement ou opérateur. |
| `POLLING` | Clé connue, GBIF prépare l'archive. | Le worker du lot. |
| `SUSPENDED` | Clé connue, mais lecture impossible depuis 5 essais ou 24 h sans progrès. | Reprend seul. |
| `READY_TO_SAVE` | Archive `SUCCEEDED` chez GBIF, à télécharger. | L'import. |
| `IMPORTING` | Téléchargement et fusion en cours. | L'import. |
| `DIAGNOSING` | Des espèces sans résultat sont vérifiées chez GBIF (`TAXON_UNVERIFIED`). | Le diagnostic. |
| `DONE` | Terminé ; le worker relit les métadonnées tant que le DOI manque. | Terminal. |
| `FAILED` | Échec sans archive à reprendre (compte absent, refus, échec distant). | Terminal. |
| `ARCHIVE_HELD` | Archive connue mais bloquée (plafond, empreinte, import en échec, espèce en échec). | Opérateur. |
| `QUOTA` | GBIF a refusé (420/429) : aucune demande créée. Les espèces repartent en attente. | Terminal (le lot est conservé en trace). |

Deux cas méritent d'être compris avant de lire un lot bloqué.

**`SUSPENDED`** (reprise automatique, aucun POST). Après 5 lectures consécutives en échec ou 24 h
sans changement de statut, le lot est suspendu mais conserve ses espèces et sa place de compte,
car le téléchargement chez GBIF peut exister. La même clé est relue après 15, 30 puis 60 minutes
(plafond), avec un jitter de 1 à 20 s et au moins `Retry-After`. Le délai est stocké
(`next_action_at`, `attempts`), donc un redémarrage ne le remet pas à zéro. `gbif_batch.error`
précise la cause (`POLL_UNAVAILABLE`, `POLL_STALLED`, `POLL_REFUSED`, `POLL_REFUSED_FINAL`) ; la
conduite à tenir pour chacune est dans
[`enrichment.md`](enrichment.md#lots-suspended--reprise-automatique).

**`UNCERTAIN`** (jamais de second POST). Un timeout, un 5xx ambigu, une clé illisible, un bail
perdu ou un redémarrage pendant `SUBMITTING` ne permettent pas de savoir si GBIF a créé la demande.
Le worker rapproche alors le lot de l'historique GBIF du compte (fenêtre, format, checklist,
prédicat normalisé) : une seule correspondance vérifiée rattache la clé existante. Zéro ou
plusieurs correspondances, ou un historique indisponible, laissent le lot `UNCERTAIN`, car
l'absence dans l'historique ne prouve pas l'absence de demande. Seul un opérateur, avec une preuve
positive et la neutralisation des anciens émetteurs, peut libérer les espèces. Voir
[`enrichment.md`](enrichment.md#soumission-uncertain) et
[`enrichment.md`](enrichment.md#transitions-opérateur-hors-api).

## Structure des tables

![Diagramme entité-relation des tables d'enrichissement](diagrams/taxon-observations-enrichment-tables.svg)

Source : [`diagrams/taxon-observations-enrichment-tables.puml`](diagrams/taxon-observations-enrichment-tables.puml).

Neuf tables portent le système : une dans le module `quiz` (bleu), huit dans le module
`observation` (vert). Les tables voisines (gris) existent pour d'autres raisons et sont seulement
lues ou complétées par l'enrichissement. Un trait plein est une clé étrangère ; un pointillé est un
lien logique **sans** clé étrangère (c'est le cas de tous les liens entre modules et des
identifiants Catalogue of Life).

| Table | Module | Une ligne, c'est... | Durée de vie |
|---|---|---|---|
| `quiz_taxons_observations_enrichment_outbox` | quiz | une intention de quiz pas encore confirmée | secondes, jusqu'à l'acquittement |
| `taxon_observations_enrichment_request` | observation | un reçu de demande | permanente |
| `taxon_observations_enrichment_request_species` | observation | une espèce visée par une demande | permanente |
| `taxon_observations_enrichment_request_batch` | observation | le lot qui sert une espèce d'une demande | permanente (sauf lot `QUOTA`) |
| `species_enrichment` | observation | l'état d'une espèce, pour chaque voie | permanente, réécrite sur place |
| `taxon_observations_enrichment_fast_diagnostic` | observation | un compteur de statut ou de rejet vu par la voie rapide | jusqu'à la remise en file de l'espèce |
| `gbif_batch` | observation | un téléchargement GBIF | permanente (l'archive ZIP, elle, est purgée) |
| `gbif_batch_species` | observation | une espèce dans un lot | permanente (sauf lot `QUOTA`) |
| `observation_media_permanent_denial` | observation | un média interdit à jamais | permanente |

Dans toutes les fiches ci-dessous, « permanente » veut dire qu'**aucun code ne supprime la ligne** :
les suppressions viennent des cascades de clés étrangères ou d'une intervention d'exploitation. Il
n'existe pas de purge programmée de ces tables.

### `quiz_taxons_observations_enrichment_outbox` (quiz)

- **Rôle.** Boîte d'envoi : une ligne par quiz créé dont le module `observation` n'a pas encore
  confirmé la réception. Colonnes : `quiz_id` (clé primaire, une intention par quiz),
  `taxon_ids varchar(32)[]` (1 à 10 identifiants distincts), `created_at`, `next_attempt_at`,
  `attempts`, `lease_token`/`lease_until` (jetons toujours posés ensemble).
- **Pourquoi elle existe.** Le quiz et l'intention de l'enrichir doivent naître ensemble ou pas du
  tout, sans que la création du quiz dépende d'un autre module ou de GBIF. Un écouteur après commit
  perdrait des créations entre le commit et son exécution ; appeler `observation` dans la
  transaction du quiz lierait la confirmation aux pannes de ce module.
- **Qui écrit, qui lit.** `QuizPersistenceAdapter` insère (dans la transaction du quiz) ;
  `QuizTaxonsObservationsEnrichmentOutboxAdapter` prend le bail, le renouvelle, reprogramme
  (`attempts`, `next_attempt_at`) et supprime. Seul le livreur du quiz la lit.
- **Durée de vie.** De la création du quiz à l'acquittement par `observation` : quelques secondes
  en régime normal. Si les travailleurs sont désactivés, la ligne attend sans bail
  (`attempts = 0`) ; si `accept` échoue, elle reste avec son délai croissant.
- **Sans elle.** Ou bien une création de quiz perdue pour l'enrichissement lors d'un crash entre
  commit et appel, ou bien une création de quiz qui échoue quand `observation` ou le stockage
  d'enrichissement est en panne.

### `taxon_observations_enrichment_request` (observation)

- **Rôle.** Reçu durable de « cette demande a été acceptée ». Clé primaire
  `(trigger_type, source_id)` ; colonne `accepted_at`.
- **Pourquoi elle existe.** La livraison est « au moins une fois » : un crash entre l'acquittement
  et la suppression de la ligne d'outbox provoque un rejeu, parfois très tard. Le reçu, inséré
  `ON CONFLICT DO NOTHING` dans la même transaction que la mise en file, rend ce rejeu
  inoffensif, même après expiration des gardes. Elle n'a pas de clé étrangère vers `quiz` : elle
  sert aussi d'autres déclencheurs.
- **Qui écrit, qui lit.** `TaxonObservationsEnrichmentRequestStoreAdapter.accept` écrit ;
  `hasReceipt` lit.
- **Durée de vie.** Permanente.
- **Sans elle.** Chaque rejeu remettrait les espèces en file : une nouvelle page de voie rapide et
  une nouvelle candidature au lot.

### `taxon_observations_enrichment_request_species` (observation)

- **Rôle.** Les espèces retenues par chaque demande. Clé `(trigger_type, source_id, species_id)` ;
  `awaiting_batch` vaut `true` tant qu'aucun lot n'a pris l'espèce pour cette demande.
- **Pourquoi elle existe.** Relier un quiz aux espèces effectivement évaluées (les non-espèces ont
  été ignorées) et savoir quelles demandes attendent encore un lot, y compris quand un lot repart
  en file après un refus de quota.
- **Qui écrit, qui lit.** `RequestStoreAdapter` insère à l'acceptation (`awaiting_batch` =
  l'espèce attend un lot) ; `TaxonObservationsEnrichmentBatchStoreAdapter` la met à `false` au gel et
  à `true` sur `QUOTA`. Suppression en cascade avec la demande ou l'espèce.
- **Durée de vie.** Permanente.
- **Sans elle.** On ne saurait plus quelles espèces un quiz a réellement fait traiter, ni quelles
  demandes sont encore en attente d'un téléchargement.

### `taxon_observations_enrichment_request_batch` (observation)

- **Rôle.** Pour chaque (demande, espèce), le ou les lots qui la servent. Clé
  `(trigger_type, source_id, species_id, batch_id)`, avec clés étrangères vers
  `request_species` et `gbif_batch_species`.
- **Pourquoi elle existe.** Une espèce déjà couverte par un lot actif n'est pas redemandée : la
  demande qui l'a re-citée s'y rattache. Cette table relie donc un quiz à la clé et au DOI de
  l'archive qui l'a servi, ce qui permet de citer la source.
- **Qui écrit, qui lit.** `RequestStoreAdapter` (rattachement à un lot non terminé à
  l'acceptation), `BatchStoreAdapter` (au gel). Suppression en cascade avec le membre de lot : un
  lot `QUOTA` supprime ses membres, donc ces liens, et remet `awaiting_batch` à `true`.
- **Durée de vie.** Permanente, sauf lot `QUOTA`.
- **Sans elle.** Impossible de dire quel téléchargement a servi quel quiz.

### `species_enrichment` (observation)

- **Rôle.** Une ligne par espèce déjà demandée, qui porte **l'état courant des deux voies**
  côte à côte. Clé `species_id`.
  - Voie rapide (`fast_*`) : `fast_state`, `fast_offset`, échéances (`fast_next_action_at`,
    `fast_last_get_at`, `fast_pace_until`), bail, et médias au début, à la fin et ajoutés.
  - Voie lot (`batch_*`) : `batch_waiting_since` (en attente d'un lot), `batch_estimate_after`
    (comptage à reprendre), `batch_id` (lot actif), dernière issue (`batch_outcome`,
    `batch_reason`, `batch_finished_at`), garde `batch_eligible_at`.
  - `batch_media_revision` : compteur incrémenté à chaque écriture de média pour cette espèce.
- **Pourquoi elle existe.** C'est le point de coordination par espèce : verrou de ligne pris dans
  l'ordre des clés (pas d'interblocage), index unique partiel (une seule voie rapide `RUNNING`),
  échéances persistées (cadence de 350 ms entre réplicas, reprise après redémarrage), garde de
  30 jours ou 1 heure, et `batch_media_revision`, qui permet de jeter une page de voie rapide
  calculée sur des médias devenus obsolètes.
- **Qui écrit, qui lit.** `RequestStoreAdapter` (mise en file), `FastFillStoreAdapter` (`fast_*`),
  `BatchStoreAdapter` et `TaxonObservationsEnrichmentDwcaMerger` (`batch_*`, issues).
  `batch_media_revision` est incrémenté aussi par le chargeur de `./ingest` et par
  `ObservationPersistenceAdapter`. Tous les travailleurs la lisent.
- **Durée de vie.** Permanente, une ligne par espèce ; les colonnes sont réécrites, il n'y a pas
  d'historique (l'historique vit dans `gbif_batch_species`).
- **Sans elle.** Plus de garde (chaque quiz relancerait voie rapide et lot), plus d'exclusion
  mutuelle ni de cadence entre réplicas, plus de reprise propre après redémarrage.

### `taxon_observations_enrichment_fast_diagnostic` (observation)

- **Rôle.** Par espèce, compteurs de ce que la voie rapide a reçu de GBIF. Clé
  `(species_id, dimension, value)`, colonne `records`. `dimension = STATUS` : statut d'occurrence
  brut reçu (y compris inconnu du SDK) ; `dimension = REJECT` : motif de rejet.
- **Pourquoi elle existe.** Un essai réel avait importé zéro observation parce que GBIF écrivait
  `DETECTED` là où on filtrait `PRESENT`, et rien ne permettait de le voir. Elle répond à : « la
  voie rapide a-t-elle reçu des résultats, et pourquoi les a-t-elle écartés ? »
- **Qui écrit, qui lit.** `FastFillStoreAdapter.apply` additionne ; `RequestStoreAdapter` la vide
  quand l'espèce est remise en file (hors `READY`/`RUNNING`). Lue par l'opérateur.
- **Durée de vie.** Jusqu'à la prochaine remise en file de la voie rapide pour cette espèce.
- **Sans elle.** Une espèce sans média après la voie rapide serait indiagnosticable : pas de
  résultat, tout rejeté, ou statut inattendu ?

### `gbif_batch` (observation)

- **Rôle.** Un téléchargement GBIF : instant du gel, sélection d'espèces (`species_ids`), empreinte
  du filtre (`filter_sha256`), seuil et cible figés, compte GBIF (`account_slot`, empreinte SHA-256
  du nom d'utilisateur), `state`, bail, `next_action_at`, `attempts`, `last_progress_at`, clé
  (`download_key`, unique), statut distant, lien, taille, total annoncé, DOI, empreinte du ZIP,
  `unattributed_count`, `error`, et les champs de décision d'opérateur (`operator_*`).
- **Pourquoi elle existe.** C'est ce qui rend le POST unique et le système reprenable : la clé
  connue permet de relire, retélécharger et réimporter sans redemander ; l'empreinte du filtre
  permet de rapprocher un POST incertain ; les index uniques garantissent un seul lot
  `SUBMITTING`/`POLLING` par compte et un seul `IMPORTING` ; le DOI rend l'archive citable, même
  quand le ZIP a été supprimé.
- **Qui écrit, qui lit.** `BatchStoreAdapter` (gel, bail, états), `Process…UseCase` (soumission,
  interrogation), `Import…UseCase` et le fusionneur DwC-A (import, issues), et l'opérateur via le
  SQL de [`enrichment.md`](enrichment.md#transitions-opérateur-hors-api).
- **Durée de vie.** Permanente : c'est la trace d'audit des téléchargements. Les archives ZIP sont
  purgées (au succès, 7 jours après un échec ou un blocage, 24 h pour un répertoire sans lot), pas
  les lignes. Les lots `QUOTA` ne sont pas purgés non plus : surveiller leur nombre.
- **Sans elle.** Un redémarrage ou un doute sur le POST aboutirait à une nouvelle demande, donc à
  des doublons et à du quota consommé ; plus de citation de la source.

### `gbif_batch_species` (observation)

- **Rôle.** Une espèce au sein d'un lot. Clé `(batch_id, species_id)` ; compteurs
  `initial_observations`, `source_count`, `importable_count`, `added_count`, `written_media` ;
  curseur `last_gbif_id` ; `projection_sha256` ; résultat (`final_observations`, `deficit`,
  `outcome`, `reason`, `finished_at`) ; reprises d'import ; `raw_status_counts` et
  `rejection_counts` (`jsonb`, statuts bruts reçus et motifs de rejet comptés à l'import).
- **Pourquoi elle existe.** La cible et l'issue sont évaluées **par espèce**, pas par lot : un
  échec ou un déficit ne frappe qu'une espèce. Elle porte le curseur de reprise, une empreinte pour
  refuser une reprise sur une archive ou une projection qui a changé, et le diagnostic de rejet. Un
  index unique partiel garantit qu'une espèce n'est membre que d'un lot non terminé.
- **Qui écrit, qui lit.** Le gel insère ; le fusionneur DwC-A met à jour compteurs, curseur et
  issue ; `BatchStoreAdapter` termine ou suspend les membres ; l'opérateur la lit.
- **Durée de vie.** Permanente, sauf pour un lot `QUOTA`, dont les membres sont supprimés
  (les espèces repartent en attente avec leur instant d'origine).
- **Sans elle.** Une seule issue pour tout le lot, pas de reprise au curseur, pas de réponse à
  « pourquoi cette espèce a-t-elle peu reçu ? ».

### `observation_media_permanent_denial` (observation)

- **Rôle.** Les couples `(gbif_id, url)` de médias refusés **définitivement** : droits réservés ou
  contradiction de droits entre l'occurrence et le média. Clé `(gbif_id, url)`.
- **Pourquoi elle existe.** Un média interdit ne doit jamais revenir par un autre écrivain (voie
  rapide, lot, `./ingest`) ou par une page ultérieure, même quand l'occurrence n'a aucune ligne
  `observation` locale pour porter l'interdiction.
- **Qui écrit, qui lit.** Le fusionneur DwC-A et `ObservationBulkLoader` (`./ingest`) écrivent. Ces
  deux écrivains, la voie rapide et `ObservationPersistenceAdapter` la lisent, sous le même verrou
  par `gbif_id` (256 groupes).
- **Durée de vie.** Permanente. La lever demande un `DELETE` d'exploitation ciblé sur
  `(gbif_id, url)`.
- **Sans elle.** Un média déjà refusé serait republié à la prochaine lecture de l'archive ou de la
  page ; un ancien binaire pourrait aussi le republier après un retour arrière.

### Tables voisines

| Table | Module | Lien avec l'enrichissement |
|---|---|---|
| `observation` | observation | Reçoit les occurrences. `taxon_id` = taxon exact (espèce ou sous-espèce), `species_taxon_id` = espèce, `gbif_id` unique, `dataset_id`. Source de la mesure **O**. |
| `observation_media` | observation | Reçoit les photos. `license_type` distingue `NO_DERIVATIVES`. Source de la mesure **M**. |
| `gbif_observation_dataset` | observation | Dictionnaire des datasets GBIF ; `id` est un `integer` depuis `observation-10-dataset-id-int`, car toute `HUMAN_OBSERVATION` de tout dataset est acceptée. |
| `taxon` | taxon | Référentiel Catalogue of Life. Sert à résoudre le rang d'une clé ; reçoit les sous-espèces créées. Aucun lien par clé étrangère. |
| `quiz_species` | quiz | Source des `taxon_ids` copiés dans l'outbox à la création. |
| `taxon_media_refresh` | observation | Garde de l'**autre** mécanisme (remplissage à la demande). Ne sert jamais à décider du lot ni de la voie rapide. |

## Décisions structurantes

Il n'existe pas de dossier d'ADR dans ce dépôt : les décisions sont consignées ici, avec leurs
raisons. Elles viennent de la [spec](../specs/010-enrichir-observations-taxons/spec.md) et de ses
documents de recherche et de modèle.

### Deux voies plutôt qu'une

*Décision.* Voie rapide (Occurrence Search) **et** voie lot (Occurrence Download), avec des états
séparés dans `species_enrichment`.

*Pourquoi.* Search répond tout de suite, mais ne lit que de petites pages espacées de 350 ms avec un
offset plafonné à 100 000 : bon pour donner une vingtaine d'images à un quiz qu'on vient de créer,
mauvais pour une couverture large. Download couvre tout, avec un DOI citable, mais il est
asynchrone (de quelques minutes à plus longtemps), authentifié et soumis à des quotas. Chacune a
donc un objectif et une mesure distincts (`M < 20` pour la rapide, `O < 100` pour le lot). Elles
ne se bloquent pas : un circuit ouvert, une garde ou une réservation `UNCERTAIN` d'une voie
n'arrête pas l'autre.

### Regrouper les demandes en lots

*Décision.* Un téléchargement **mutualisé** entre les quiz d'une même fenêtre de 60 s, au lieu d'un
téléchargement par espèce ou par quiz.

*Pourquoi.* GBIF limite les demandes simultanées par compte (la recherche de la spec relève 3
demandes incomplètes par compte, et le refus 420/429 existe). Un téléchargement par espèce ferait
jusqu'à 10 demandes et 10 DOI par quiz. Le regroupement réduit les demandes et les DOI ; la cible
reste évaluée **par espèce**. Un lot n'est partitionné que par nécessité technique (volume, nombre
de paramètres), jamais pour imposer un quota par espèce. Contrepartie : un échec commun (compte,
archive) frappe les membres non terminés d'un même lot.

### Jamais de second POST quand l'issue est incertaine

*Décision.* Le POST est émis une seule fois, depuis `SUBMITTING`, état qu'on ne ré-entre jamais.
Tout doute (timeout, 5xx, clé illisible, bail perdu, redémarrage) mène à `UNCERTAIN`.

*Pourquoi.* Entre l'envoi du POST et la mémorisation de la clé, il existe une fenêtre
irréductible : aucune garantie « exactement une fois » n'est possible sur le réseau. Un second POST
risquerait de créer un doublon, qui consomme du quota et occupe la place du compte. On rapproche
donc le lot de l'historique GBIF ; une seule correspondance vérifiée rattache la clé. L'absence de
résultat ne prouve pas l'absence de demande, donc elle ne libère jamais les espèces. Un nouvel envoi
est une décision d'opérateur, tracée (`operator_*`) et soumise à une preuve positive.

### Les sous-espèces sont rattachées à leur espèce

*Décision.* L'unité de couverture est l'**espèce**. Une observation GBIF classée à une sous-espèce
porte la sous-espèce dans `observation.taxon_id` et l'espèce dans `observation.species_taxon_id` ;
les mesures O et M regroupent les deux.

*Pourquoi.* Les quiz désignent des espèces, mais GBIF classe souvent une photo plus finement. Pour
que l'espèce recueille ces photos, une sous-espèce Catalogue of Life absente du référentiel local
est créée par `TaxonApi.ensureColSubspecies` (rang `subspecies`, parent = l'espèce, classification
copiée du parent, insertion idempotente `ON CONFLICT DO NOTHING`, sûre en concurrence), après
confirmation de GBIF. Un rattachement contradictoire (`TAXON_CONFLICT`) ou non confirmé
(`TAXON_NOT_CONFIRMED`) est rejeté et compté. À l'inverse, une clé de sous-espèce placée
directement dans un quiz n'est pas évaluée : seules les espèces le sont.

### Tous les datasets `HUMAN_OBSERVATION`, au prix de la qualité Research-grade

*Décision.* Les lots demandent toute occurrence `HUMAN_OBSERVATION` de n'importe quel dataset GBIF,
et non plus le seul dataset *iNaturalist Research-grade Observations*. La voie rapide, elle, n'a
jamais eu de restriction de dataset. Les lots déjà gelés sous l'ancien prédicat restent reconnus.

*Pourquoi, et ce que l'on perd.* Le filtre de dataset limitait la source d'images ; la spec
(FR-021) le lève pour élargir ce que l'on peut importer pour les espèces peu documentées. On perd
la garantie portée par ce dataset : ses occurrences sont des observations iNaturalist *Research-grade*,
dont l'identification a été confirmée par la communauté. Avec le filtre élargi, l'identification
d'une photo dépend du dataset d'origine et n'est plus garantie « Research-grade ». On garde ce qui
reste vérifiable : `basisOfRecord = HUMAN_OBSERVATION` (pas de planche d'herbier ni de spécimen
conservé), une licence acceptée, et la provenance (`observation.dataset_id` vers
`gbif_observation_dataset`, d'où l'élargissement de ce `id` en `integer`). La spec ne documente pas
d'autre motif ; si la qualité d'identification devient un sujet, c'est ce filtre qu'il faut
rétablir.

### `DETECTED` et `PRESENT` valent tous deux « présent »

*Décision.* Les deux valeurs d'`occurrenceStatus` sont une présence, dans l'import des lots comme
dans la voie rapide.

*Pourquoi.* Lors du premier essai réel, GBIF écrivait `DETECTED` là où le prédicat demandait
`PRESENT`, et zéro observation a été importée. Le prédicat de téléchargement reste `PRESENT` ;
l'écho de l'historique GBIF est normalisé (`DETECTED` lu comme `PRESENT`) pour que le
rapprochement d'un lot `UNCERTAIN` reconnaisse sa propre demande. Le statut brut reçu est conservé
(`raw_status_counts`, `fast_diagnostic`), même inconnu du SDK, et chaque rejet est compté par
motif et par espèce.

### La cible de 1 000 n'est pas un plafond

*Décision.* Deux seuils distincts, configurables sous `observation.taxon-observations-enrichment` :
`observation-threshold` (100) décide **si** une espèce candidate au lot, `observation-target`
(1 000) mesure le **manque** local. Elle ne limite rien.

*Vérification dans le code.* `observation-target` ne sert qu'à calculer
`deficit = max(0, cible − O_final)` après l'import (`SpeciesCoverage.deficit`, utilisé par le
fusionneur DwC-A et par le diagnostic). Rien ne tronque l'import à la cible : le lot importe tout
l'exploitable de l'archive, y compris au-delà de 1 000 observations pour une espèce, et le
plafond de lignes (`max-archive-records`, 3 000 000) borne l'archive entière, pas une espèce.
Conséquences : une espèce pour laquelle GBIF n'a que 300 observations utilisables finit `PARTIAL`
avec un manque de 700, sans erreur ; elle n'est pas redemandée avant 30 jours. Et `REACHED` veut
dire « import terminé et manque nul », pas « 1 000 lignes ajoutées » : un autre flux peut avoir
rempli le compteur local, ce que lit la couverture, pas l'issue.

### Intention durable, livraison au moins une fois, reçu idempotent

*Décision.* Le quiz écrit une intention dans sa transaction ; un livreur la transmet au moins une
fois ; un reçu côté `observation` neutralise les rejeux. Un acquittement signifie « enregistré
durablement », jamais « importé ».

*Pourquoi.* La création d'un quiz ne doit dépendre ni de GBIF ni d'un autre module, et ne doit
perdre aucune intention. Un broker ou une file générique n'ont pas été retenus ; le coût accepté est
une petite écriture locale supplémentaire.

### Concurrence et reprise par baux

*Décision.* Chaque travail verrouillé porte un jeton de bail aléatoire (60 s, renouvelé toutes les
20 s), pris par transaction courte `FOR UPDATE SKIP LOCKED` ; chaque transaction qui applique un
résultat revérifie le jeton et la validité sous verrou. Les verrous sont pris dans un ordre
constant (coordination du lot, ligne du lot, lignes d'espèces par clé) et jamais maintenus pendant
un appel HTTP, une attente ou une décompression. Après expiration d'un bail, un autre réplica
reprend ; `SUBMITTING` est l'exception (il mène à `UNCERTAIN`, voir plus haut).

## Quand une espèce n'a rien reçu

Les requêtes ci-dessous sont en lecture seule. Remplacer `<quiz_id>` et `<species_id>`.

| Question | Où regarder | Lecture |
|---|---|---|
| Les travailleurs sont-ils actifs ? | variable `TAXON_OBSERVATIONS_ENRICHMENT_ENABLED`, serveur web (pas le profil `cli`) | Désactivés : l'outbox grossit sans bail. |
| L'intention est-elle partie ? | `quiz_taxons_observations_enrichment_outbox` | Ligne présente : en attente ; `attempts` élevé = `accept` échoue (voir le journal). Absente : livrée, ou jamais créée. |
| La demande a-t-elle été reçue ? | `taxon_observations_enrichment_request` | Pas de reçu : pas encore livrée. |
| L'espèce a-t-elle été retenue ? | `..._request_species` | Pas de ligne : la clé n'est pas une espèce du référentiel (genre, sous-espèce, inconnue). |
| La voie rapide s'est-elle lancée ? | `species_enrichment.fast_state` | `NULL` : `M` était déjà ≥ 20. `FAILED`, `EXHAUSTED`, `LIMITED` : voir `fast_diagnostic`. |
| Le lot a-t-il pris l'espèce ? | `species_enrichment.batch_*` | Ni attente, ni lot, ni issue : `O ≥ 100` à la demande. `batch_eligible_at` dans le futur : sous garde. |
| Que dit le lot ? | `gbif_batch`, `gbif_batch_species` | État, `error`, issue, `reason`, `rejection_counts`. |

```sql
-- 1. L'intention est-elle encore dans la boîte d'envoi ?
SELECT quiz_id, attempts, next_attempt_at, lease_until
FROM quiz_taxons_observations_enrichment_outbox WHERE quiz_id = '<quiz_id>';

-- 2. Reçu et espèces retenues
SELECT r.accepted_at, s.species_id, s.awaiting_batch
FROM taxon_observations_enrichment_request r
LEFT JOIN taxon_observations_enrichment_request_species s USING (trigger_type, source_id)
WHERE r.trigger_type = 'QUIZ_CREATED' AND r.source_id = '<quiz_id>';

-- 3. Ce que le système mesure aujourd'hui pour l'espèce (O et M)
WITH matched AS (
  SELECT o.id FROM observation o WHERE o.taxon_id = '<species_id>' OR o.species_taxon_id = '<species_id>'
)
SELECT count(DISTINCT m.observation_id) AS o_observations,
       count(DISTINCT (m.observation_id, m.url)) AS m_media
FROM matched JOIN observation_media m ON m.observation_id = matched.id
 AND m.type = 'STILL_IMAGE' AND m.license_type NOT IN ('ALL_RIGHTS_RESERVED', 'NO_DERIVATIVES');

-- 4. État des deux voies pour l'espèce
SELECT fast_state, fast_offset, fast_initial_media, fast_final_media, fast_added_media,
       batch_waiting_since, batch_id, batch_outcome, batch_reason, batch_finished_at, batch_eligible_at
FROM species_enrichment WHERE species_id = '<species_id>';

-- 5. Ce que la voie rapide a reçu et écarté
SELECT dimension, value, records FROM taxon_observations_enrichment_fast_diagnostic
WHERE species_id = '<species_id>' ORDER BY dimension, records DESC;

-- 6. Les lots qui ont contenu l'espèce
SELECT b.id, b.state, b.error, b.download_key, b.doi, m.outcome, m.reason,
       m.source_count, m.importable_count, m.added_count, m.deficit,
       m.raw_status_counts, m.rejection_counts
FROM gbif_batch_species m JOIN gbif_batch b ON b.id = m.batch_id
WHERE m.species_id = '<species_id>' ORDER BY b.frozen_at DESC;
```

Lecture des motifs de rejet (`rejection_counts`, ou `dimension = 'REJECT'` pour la voie rapide) :

| Motif | Une occurrence est écartée parce que... |
|---|---|
| `OCCURRENCE_STATUS` | son statut n'est ni `PRESENT` ni `DETECTED` |
| `BASIS_OF_RECORD` | ce n'est pas une `HUMAN_OBSERVATION` |
| `DATASET` | la clé de dataset est absente ou n'est pas un UUID (ou, pour un ancien lot, n'est pas le dataset gelé) |
| `EVENT_DATE` | elle n'a pas de date exploitable |
| `OCCURRENCE_LICENSE` | sa licence d'occurrence n'est pas acceptée |
| `CONFLICTING_OCCURRENCE` | l'archive en donne des versions contradictoires (dataset, espèce, licence) |
| `NO_REUSABLE_MEDIA` | aucun média réutilisable (licence inconnue ou non acceptée, ND, URL non web) |
| `TAXON_CONFLICT` | elle est rattachée à une autre espèce que celle demandée |
| `TAXON_NOT_CONFIRMED` | sa sous-espèce n'a pas pu être confirmée auprès de GBIF |
| `MALFORMED_RECORD` | (voie rapide) la réponse est illisible |

Si l'espèce est dans un lot `UNCERTAIN`, `SUSPENDED` ou `ARCHIVE_HELD`, ne rien relancer à la main :
suivre [`enrichment.md`](enrichment.md#soumission-uncertain), la section sur les lots `SUSPENDED` et
[les transitions d'opérateur](enrichment.md#transitions-opérateur-hors-api).

## Configuration

| Propriété (préfixe `observation.taxon-observations-enrichment`) | Défaut | Rôle |
|---|---|---|
| `enabled` (`TAXON_OBSERVATIONS_ENRICHMENT_ENABLED`) | `false` | Démarre les travailleurs (serveur web uniquement). |
| `observation-threshold` | `100` | Une espèce sous ce nombre d'observations illustrées est candidate au lot. |
| `observation-target` | `1000` | Sert à calculer le manque local après import ; ne plafonne rien. |
| `archive-directory` | `var/taxon-observations-enrichment` | Répertoire privé des archives (un volume partagé permet de réutiliser un ZIP). |
| `max-archive-records` | `3000000` | Plafond de lignes d'occurrence d'une archive (borne 1 à 3 000 000). |
| `max-compressed-bytes` | 5 Gio | Taille maximale du ZIP. |
| `max-expanded-bytes` | 50 Gio | Taille maximale décompressée. |

Le compte GBIF vient de `GBIF_USERNAME` et `GBIF_PASSWORD` (`observation.ingest.gbif.*`), jamais
d'un fichier versionné. Les valeurs suivantes sont des **constantes du code**, non configurables :
cible de la voie rapide (20 médias), fenêtre de regroupement (60 s), bail (60 s, renouvelé toutes
les 20 s), cadence de la voie rapide (350 ms), plafond d'offset (100 000), plafond d'espèces d'un
lot (99 990), bloc d'import (500 occurrences par espèce), sonde du lot (60 s), seuil de suspension
(5 lectures ou 24 h), garde d'espèce (30 jours, 1 heure après échec). Ce sont des choix
d'exploitation initiaux, pas des promesses produit : le nombre de médias ou d'observations
obtenu dépend de ce que GBIF publie pour l'espèce.

## Pour aller plus loin

- [`enrichment.md`](enrichment.md) : activation et retour arrière, contrôles SQL, licences des
  photos, reprise d'un lot suspendu, procédure d'un lot `UNCERTAIN` ou `ARCHIVE_HELD`, limites
  connues, et le remplissage à la demande (`./enrich`).
- [`ingestion.md`](ingestion.md) : `./ingest`, qui charge le référentiel et le cache d'observations
  en masse et partage le chargeur et le registre d'interdictions.
- [`modulith.md`](modulith.md) : frontières entre modules et ArchUnit.
- [Spec](../specs/010-enrichir-observations-taxons/spec.md), [modèle de données et reprise](../specs/010-enrichir-observations-taxons/data-model.md), [recherche](../specs/010-enrichir-observations-taxons/research.md) :
  les raisons et les règles normatives.

### Régénérer les diagrammes

Les `.svg` sont versionnés à côté de leur source `.puml`, pour s'afficher sur GitHub et dans
l'éditeur sans plugin. Pour les régénérer en local (PlantUML et Graphviz, aucun service externe) :

```bash
cd api
plantuml -tsvg docs/diagrams/*.puml
```

## Historique du document

- 2026-12-18 : création. Remplace l'introduction de la section « enrichissement à la création d'un
  quiz » de `enrichment.md`, qui ne garde que l'exploitation.
