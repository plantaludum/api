# Enrichissement des observations de taxon

Un quiz Plantaludum montre des photos de plantes. Elles viennent d'observations de terrain copiées
dans notre base depuis [GBIF](https://www.gbif.org), le catalogue mondial ouvert de la
biodiversité. Pour une espèce commune, la base en contient des milliers. Pour une espèce rare, elle
en a parfois trois, parfois aucune, et le quiz montre toujours les mêmes images.

L'enrichissement corrige cela : **quand un quiz est créé, il complète en arrière-plan les espèces
pauvres en photos**. Le créateur du quiz n'attend rien, et une panne de GBIF ne peut pas empêcher un
quiz d'être créé.

## Vue d'ensemble

![Une demande passe par quatre étapes, puis par la voie rapide, la voie lot ou les deux](diagrams/taxon-observations-enrichment-flow.svg)

Chaque espèce du quiz est mesurée, puis suit une voie, les deux ou aucune :

- la **voie rapide** lit quelques pages de la recherche GBIF pour atteindre 20 photos ;
- la **voie lot** demande à GBIF une archive complète, commune à plusieurs espèces. Elle rapporte
  bien plus d'observations, mais GBIF met un temps variable à la préparer.

Tout l'avancement est dans PostgreSQL, jamais seulement en mémoire. Après un redémarrage, le travail
reprend donc au dernier point enregistré.

## Déclenchement et activation

**La création d'un quiz est le seul déclencheur.** Consulter ou jouer un quiz n'en lance aucun.
Seules les espèces sont traitées : un genre, une famille, une sous-espèce ou un identifiant inconnu
placé dans un quiz est ignoré sans erreur. Aucune route de l'API n'indique l'avancement : il se lit
dans les tables.

Le travail est fait par des tâches de fond du serveur web, désactivées par défaut. Pour les
démarrer, il faut `TAXON_OBSERVATIONS_ENRICHMENT_ENABLED=true`. Tant qu'elles sont arrêtées, les
demandes s'accumulent et seront traitées à l'activation. Elles ne tournent jamais avec le profil
Spring `cli`.

La voie lot exige aussi un compte GBIF (`GBIF_USERNAME`, `GBIF_PASSWORD`). Sans compte, elle échoue
avec le motif `ACCOUNT_MISSING`, mais la voie rapide fonctionne.

Ne confondez pas ce système avec le remplissage à la demande, qui cherche des images quand une
recherche affiche une espèce sans photo. Il a son propre suivi (`taxon_media_refresh`), que
l'enrichissement ne consulte jamais.

## Le parcours d'une demande

Suivons un exemple, dont les chiffres sont inventés. Camille crée un quiz avec deux espèces :

- la pâquerette : 2 400 observations et 3 100 photos en base ;
- le roi des Alpes : 6 observations et 8 photos.

### 1. Le quiz note son intention

La transaction qui enregistre le quiz écrit aussi une ligne dans une **boîte d'envoi**, une table qui
contient les demandes à transmettre. Le quiz et son intention existent donc ensemble ou pas du tout.
À ce stade, ni GBIF ni le module `observation` n'ont été appelés.

### 2. L'intention est livrée, une fois ou plus

Une tâche du module `quiz` lit la boîte d'envoi et appelle le module `observation` par son contrat
public, `TaxonObservationsEnrichmentApi.accept`. Elle n'efface la ligne qu'après un accusé de
réception. En cas d'échec, elle recommence après 5 s, puis 10 s, 20 s, jusqu'à un délai maximal de
5 minutes.

### 3. La demande est acceptée une seule fois

Si le serveur s'arrête entre l'accusé et l'effacement, la même demande arrivera deux fois. Le module
`observation` garde donc un **reçu** par demande. Si le reçu existe déjà, il répond « reçu » et ne
refait rien. Le reçu et la mise en attente des espèces sont écrits dans la même transaction.

### 4. Deux comptages choisissent les voies

Pour chaque espèce, le module compte ce que la base contient déjà. Seules comptent les photos
**réutilisables**, c'est-à-dire que leur licence permet d'afficher.

| Question | Seuil | Si oui | Pâquerette | Roi des Alpes |
|---|---|---|---|---|
| Moins de 20 photos ? | fixe | voie rapide | non | oui (8) |
| Moins de 100 observations avec photo ? | `observation-threshold` | voie lot | non | oui (6) |

La pâquerette n'a besoin de rien. Le roi des Alpes prend les deux voies.

La voie lot a une condition de plus, le **délai de garde** : une espèce déjà traitée par un lot n'est
pas redemandée avant 30 jours, ou 1 heure après un échec. Ensuite, c'est un nouveau quiz qui la
redemande : rien ne repart tout seul. La voie rapide n'a pas de délai de garde.

### 5a. La voie rapide complète jusqu'à 20 photos

La tâche lit une page de 100 résultats au plus, ajoute les photos qui manquent, puis recompte. S'il
en manque encore, elle lit la page suivante. Elle traite une seule espèce à la fois, tous serveurs
confondus, et espace ses recherches d'au moins 350 ms pour ménager GBIF.

Elle s'arrête dans l'un de ces états, visibles dans `species_enrichment.fast_state` :

| État | Pourquoi elle s'est arrêtée |
|---|---|
| `REACHED` | L'espèce a au moins 20 photos. |
| `EXHAUSTED` | GBIF n'a plus de résultat. |
| `LIMITED` | La recherche GBIF ne va pas au-delà de 100 000 résultats. |
| `FAILED` | Une lecture ou une écriture a échoué. Il n'y a pas de nouvel essai automatique. |

`READY` signifie « une page reste à lire » et `RUNNING` « en cours ». Après un arrêt, seul un nouveau
quiz contenant l'espèce relance la voie, si elle a toujours moins de 20 photos.

*Le roi des Alpes reçoit 12 photos et passe à `REACHED`.*

### 5b. La voie lot importe une archive complète

1. **Grouper.** Le système attend 60 s après la première espèce en attente. Les espèces de plusieurs
   quiz partent ainsi ensemble.
2. **Figer.** Il estime le volume auprès de GBIF, revérifie les conditions, puis fige la liste des
   espèces : c'est le **lot**. Si le volume dépasse 3 millions de lignes, les espèces en trop
   attendent le lot suivant. Une espèce qui dépasse ce plafond à elle seule est écartée
   (`OVERSIZE`).
3. **Demander.** Un seul appel `POST` demande l'archive. GBIF répond par une **clé**, qui permet
   ensuite de suivre et de retélécharger l'archive sans la redemander.
4. **Attendre.** L'état chez GBIF est lu toutes les 60 s jusqu'à ce que l'archive soit prête.
5. **Importer.** L'archive est téléchargée, puis importée espèce par espèce, en blocs de
   500 observations. Chaque bloc est enregistré avec sa position : après une coupure, l'import
   reprend au bloc suivant. Les observations nouvelles sont ajoutées, celles déjà connues sont mises
   à jour.

Chaque espèce reçoit ensuite son propre résultat (`gbif_batch_species.outcome`) :

| Résultat | Sens | Délai de garde |
|---|---|---|
| `REACHED` | La base compte au moins 1 000 observations avec photo. | 30 jours |
| `PARTIAL` | L'import est terminé, mais la base en compte moins de 1 000. | 30 jours |
| `EMPTY` | Rien d'utilisable : GBIF n'a rien, ou tout a été écarté. | 30 jours |
| `FAILED` | Erreur technique, refus de GBIF ou espèce inconnue de GBIF. | 1 heure (*) |
| `OVERSIZE` | Trop de données pour une archive. | 1 heure (*) |

(*) Sauf si le lot est arrêté en `ARCHIVE_HELD` : il garde alors l'espèce, comme expliqué dans
[La vie d'un lot](#la-vie-dun-lot).

*GBIF fournit 430 observations utilisables du roi des Alpes. La base en compte maintenant 430 : le
résultat est `PARTIAL`, avec un manque de 570. C'est une fin normale, GBIF n'en a pas davantage.*

### Ce qui est accepté ou écarté

Les deux voies demandent des observations humaines (`HUMAN_OBSERVATION`, donc ni herbier ni spécimen
conservé), avec photo, sous licence CC0, CC BY ou CC BY-NC. Elles contrôlent ensuite chaque photo,
car sa licence peut différer de celle de l'observation :

- CC0, CC BY, CC BY-NC, CC BY-SA et CC BY-NC-SA sont acceptées ;
- une licence interdisant les modifications (clause ND) ou non reconnue est écartée ;
- une photo qui ne déclare ni licence ni auteur est écartée : sa licence ne serait que celle de
  l'observation et personne ne pourrait être crédité. Avec un auteur, elle garde la licence de
  l'observation ; avec une licence, elle est acceptée même sans auteur. Ce refus n'entre pas dans le
  registre des interdictions permanentes ;
- une photo « tous droits réservés » est écartée. Quand c'est l'archive qui l'indique, ou qu'elle
  donne des droits contradictoires, la photo est aussi inscrite dans un registre d'interdictions
  permanentes.

Une observation n'est ajoutée que si au moins une de ses photos passe ces contrôles. Son statut peut
être `PRESENT` ou `DETECTED` : GBIF emploie les deux pour une présence, et n'en garder qu'un
écarterait des observations valides.

## Reprendre après un incident

### La règle générale : des baux

Une tâche qui commence un travail prend un **bail** : elle inscrit sur la ligne un jeton et une
échéance à 60 s, qu'elle repousse toutes les 20 s. Si le serveur s'arrête, le bail expire et un autre
serveur reprend le travail. Une tâche dont le bail est perdu ne peut plus rien enregistrer.

| Arrêt pendant... | À la reprise |
|---|---|
| la livraison de l'intention | Elle est relivrée. Le reçu évite de faire le travail deux fois. |
| une page de la voie rapide | La page est relue. Les photos déjà présentes ne sont pas dupliquées. |
| l'attente de l'archive | La même clé est relue. |
| l'import | L'archive est reprise après le dernier bloc enregistré. |
| **l'envoi du `POST`** | **Pas de nouvel envoi** : le lot devient `UNCERTAIN`. |

### La vie d'un lot

![États d'un lot : chemin normal, détours automatiques et arrêts](diagrams/taxon-observations-enrichment-batch.svg)

Le champ `gbif_batch.state` indique où en est le lot, et `gbif_batch.error` pourquoi il est arrêté.
Dans tous les cas ci-dessous, ne relancez jamais la demande à la main chez GBIF.

**`SUSPENDED` : GBIF ne répond plus, ou n'avance plus.** Le lot y passe après 5 lectures échouées de
suite ou 24 h sans progrès. La clé est connue, donc le système la relit seul après 15, 30, puis
toutes les 60 minutes. **L'opérateur attend**, sauf si `error` vaut `POLL_REFUSED_FINAL` : GBIF a
refusé la clé de façon répétée et les essais ont cessé. Il vérifie alors la clé, puis
[reprend le lot](#reprendre-un-lot-dont-la-clé-est-connue). Pendant ce temps, aucun nouveau lot ne
part pour ce compte GBIF.

**`UNCERTAIN` : le `POST` est parti, mais sa réponse est perdue.** GBIF a peut-être créé la demande.
Le système n'envoie **jamais de second `POST`** : un doublon occuperait la capacité du compte. Il
cherche plutôt la première demande dans l'historique du compte, toutes les 5 minutes environ. Une
correspondance unique lui rend la clé et le lot continue. Sinon, les espèces restent réservées à ce
lot, même si l'historique est vide : une absence ne prouve pas que GBIF n'a rien reçu. D'autres lots
ne peuvent partir que si l'historique ne montre aucun téléchargement en cours.

**L'opérateur a deux issues** :

- il retrouve la demande, vérifie qu'elle vient du même compte et n'appartient à aucun autre lot,
  puis remet le lot en `POLLING` avec cette clé ;
- il obtient de GBIF la **preuve** que rien n'a été créé, et s'assure qu'aucun ancien envoi n'est
  encore en vol. Il peut alors clore le lot en `FAILED` et remettre ses espèces en attente. Il
  consigne sa décision (`REARM_PROVEN_ABSENT`) et sa preuve dans les colonnes `operator_*`.

Sans l'une de ces certitudes, le lot reste `UNCERTAIN`. La voie rapide continue pour ses espèces.

**`ARCHIVE_HELD` : l'archive existe, mais l'import a échoué.** Le système a déjà essayé quatre fois,
ou l'archive dépasse une limite ou ne correspond pas à l'attendu. Les espèces non importées restent
réservées, sans limite de durée. **L'opérateur corrige la cause** (disque plein, limite de taille),
puis [reprend le lot](#reprendre-un-lot-dont-la-clé-est-connue).

**`FAILED` et `QUOTA` : rien à reprendre.** Après un `FAILED`, les espèces pourront être redemandées
au bout d'une heure, par un nouveau quiz. Après un `QUOTA` (GBIF reçoit trop de demandes), elles
repartent d'elles-mêmes dans un nouveau lot, après au moins 60 s.

`DIAGNOSING` ne demande aucune action : le système vérifie auprès de GBIF qu'une espèce absente de
l'archive existe bien.

#### Reprendre un lot dont la clé est connue

Cette opération se fait en SQL, car aucune route de l'API ne la propose. L'opérateur :

1. redémarre les serveurs avec les tâches désactivées et vérifie qu'aucun bail n'est valide ;
2. ouvre une transaction, prend le verrou `pg_advisory_xact_lock(661000)`, puis verrouille le lot et
   ses espèces ;
3. remet le lot en `POLLING` s'il était `SUSPENDED`, ou en `READY_TO_SAVE` s'il était `ARCHIVE_HELD`.
   Il efface `error`, `finished_at` et le bail, remet `attempts` à zéro et les dates
   `next_action_at` et `last_progress_at` à maintenant ;
4. rouvre les seules espèces en échec encore rattachées au lot : `outcome`, `reason` et `finished_at`
   à `NULL`, essais d'import à zéro ;
5. inscrit `RESUME_KNOWN_KEY`, son nom, la raison et la date dans les colonnes `operator_*`, puis
   valide et réactive les tâches.

Il conserve la clé, l'empreinte de l'archive et la position d'import, qui permettent de continuer sans
nouvelle demande. Une exception : si une espèce retombe en `ARCHIVE_MISMATCH` parce que notre
référentiel a changé depuis le premier essai, il efface aussi sa position (`last_gbif_id`), son
empreinte (`projection_sha256`) et ses compteurs, pour la réimporter depuis le début.

## Les tables

![Neuf tables d'enrichissement : le suivi des demandes, le suivi du travail et le registre des photos interdites](diagrams/taxon-observations-enrichment-tables.svg)

Neuf tables portent le système. Celles de gauche répondent à « qui a demandé quoi ? », celles de
droite à « où en est le travail ? ». Les modules ne lisent pas les tables les uns des autres, donc
aucune clé étrangère ne relie `quiz` à `observation`. Un trait marqué 1 et n relie une ligne à
plusieurs. « Permanente » signifie qu'aucune tâche ne supprime les lignes.

### Suivre la demande

#### `quiz_taxons_observations_enrichment_outbox`

La boîte d'envoi du module `quiz` : une ligne par demande pas encore livrée. Un quiz en a une pour sa
création et une par modification qui ajoute des espèces.

- **Utilité** : créer ou modifier un quiz sans dépendre du module `observation` ni de GBIF.
- **Écrite** à la création du quiz et à l'ajout d'espèces, **lue** par la tâche de livraison, effacée
  avec le quiz.
- **Durée de vie** : quelques secondes, ou jusqu'à l'activation des tâches.
- **Sans elle** : un arrêt juste après la création d'un quiz ferait perdre sa demande.

#### `taxon_observations_enrichment_request`

Le reçu d'une demande, identifiée par `trigger_type` et `source_id` : `QUIZ_CREATED` et l'identifiant
du quiz, ou `QUIZ_EDITED` et `<quiz_id>:<UUID>`, un par modification.
Un futur déclencheur utiliserait son propre `trigger_type`, sans nouvelle table.

- **Utilité** : reconnaître une demande livrée deux fois, même longtemps après.
- **Écrite** et **lue** à l'acceptation.
- **Durée de vie** : permanente.
- **Sans elle** : chaque relivraison relancerait du travail.

#### `taxon_observations_enrichment_request_species`

Les espèces d'une demande, même celles qui n'avaient besoin de rien. `awaiting_batch` indique celles
qui attendent encore un lot.

- **Utilité** : relier un quiz aux espèces réellement évaluées.
- **Écrite** à l'acceptation, **lue** et mise à jour quand un lot est figé ou refusé pour quota.
- **Durée de vie** : permanente.
- **Sans elle** : impossible de savoir quels quiz attendent une espèce.

#### `taxon_observations_enrichment_request_batch`

Le lien entre une espèce demandée et son lot. Si l'espèce est déjà dans un lot en cours, un nouveau
quiz s'y rattache au lieu de provoquer un autre téléchargement.

- **Utilité** : retrouver l'archive, donc la source à citer, derrière un quiz.
- **Écrite** à l'acceptation ou quand le lot est figé, **lue** après un refus pour quota et au
  diagnostic.
- **Durée de vie** : permanente, sauf si le lot finit en `QUOTA`.
- **Sans elle** : on ne saurait plus quel téléchargement a servi quel quiz.

### Suivre le travail

#### `species_enrichment`

L'état actuel d'une espèce : une seule ligne pour la voie rapide (`fast_*`) et la voie lot
(`batch_*`). C'est la première table à consulter.

- **Utilité** : coordonner les serveurs. Elle porte le bail de la voie rapide et le délai de garde
  (`batch_eligible_at`). Le compteur `batch_media_revision` avertit la voie rapide qu'un autre import
  a changé les photos pendant sa recherche ; elle relit alors la page.
- **Écrite** et **lue** par l'acceptation, les deux voies et les autres imports d'observations.
- **Durée de vie** : permanente, réécrite sur place. L'historique est dans `gbif_batch_species`.
- **Sans elle** : chaque quiz redemanderait tout, et deux serveurs pourraient traiter la même espèce.

#### `taxon_observations_enrichment_fast_diagnostic`

Les compteurs de la voie rapide par espèce : statuts reçus (`STATUS`) et motifs de rejet (`REJECT`).

- **Utilité** : distinguer « GBIF n'a rien » de « nous avons tout écarté ».
- **Écrite** par la voie rapide, **lue** au diagnostic.
- **Durée de vie** : jusqu'à la prochaine relance de la voie rapide pour l'espèce.
- **Sans elle** : une espèce restée sans photo serait inexpliquée.

#### `gbif_batch`

Un lot, donc un téléchargement GBIF : état, clé (`download_key`), DOI à citer, empreinte de
l'archive, dernière erreur et décisions d'opérateur.

- **Utilité** : ne demander l'archive qu'une fois et pouvoir y revenir. Des index uniques
  garantissent un seul lot en envoi ou en attente par compte, et un seul import à la fois.
- **Écrite** et **lue** par la voie lot, et par l'opérateur en cas d'arrêt.
- **Durée de vie** : permanente. Seul le ZIP est effacé, après un import réussi ou 7 jours après un
  échec.
- **Sans elle** : un redémarrage provoquerait une seconde demande, et la source serait perdue.

#### `gbif_batch_species`

Une espèce dans un lot : lignes reçues et ajoutées, position de l'import (`last_gbif_id`), résultat,
manque (`deficit`) et motifs de rejet.

- **Utilité** : juger et reprendre chaque espèce séparément. L'échec de l'une n'annule pas l'import
  des autres.
- **Écrite** quand le lot est figé puis pendant l'import, **lue** par l'import et au diagnostic.
- **Durée de vie** : permanente, sauf si le lot finit en `QUOTA`.
- **Sans elle** : une coupure obligerait à réimporter toute l'archive.

### Protéger les droits

#### `observation_media_permanent_denial`

Le registre des photos interdites, identifiées par `gbif_id` et `url`.

- **Utilité** : empêcher une photo refusée de revenir par un autre chemin, même si son observation
  n'est pas en base.
- **Écrite** par la voie lot et l'import en masse du projet, **lue** par tout ce qui enregistre des
  photos, voie rapide comprise.
- **Durée de vie** : permanente. Lever une interdiction demande un `DELETE` ciblé.
- **Sans elle** : la prochaine lecture de GBIF pourrait republier une photo interdite.

### Les tables voisines

Elles existent pour d'autres usages ; l'enrichissement les lit ou les complète.

| Table | Rôle ici |
|---|---|
| `observation`, `observation_media` | Le résultat : observations et photos. Elles servent aussi aux comptages. |
| `gbif_observation_dataset` | Les jeux de données GBIF d'où viennent les observations. |
| `taxon` (module `taxon`) | Dit si un identifiant est une espèce. Reçoit les sous-espèces manquantes. |

## Les décisions à connaître

**Deux voies plutôt qu'une.** La recherche GBIF répond tout de suite, mais par petites pages. Le
téléchargement couvre tout et fournit un DOI citable, mais il est lent et limité par compte. Chaque
voie a donc son objectif et son état, et l'arrêt de l'une ne bloque pas l'autre.

**Une archive pour plusieurs quiz.** Une archive par espèce pourrait demander dix téléchargements
pour un seul quiz. Le regroupement ménage la limite du compte. En contrepartie, une panne de
l'archive touche toutes les espèces du lot qui ne sont pas encore importées.

**La cible de 1 000 n'est pas un plafond.** `observation-target` sert seulement à calculer le manque
après l'import : 1 000 moins les observations avec photo présentes en base. L'import prend tout ce
qui est utilisable dans l'archive, même au-delà. Un manque ne relance rien à lui seul.

**Les sous-espèces comptent pour leur espèce.** GBIF classe souvent une photo à la sous-espèce, alors
qu'un quiz demande l'espèce. L'observation garde donc les deux : le taxon exact dans `taxon_id`,
l'espèce dans `species_taxon_id`. Si la sous-espèce manque dans notre référentiel, elle est créée
après confirmation par GBIF.

**Tous les jeux de données sont admis, au prix d'une garantie.** Se limiter au jeu *iNaturalist
Research-grade* assurait une identification confirmée par la communauté, mais privait les espèces
rares de beaucoup de photos. Toute observation humaine est maintenant acceptée : la fiabilité de
l'identification dépend du jeu d'origine, que `observation.dataset_id` permet de retrouver.

## Quand une espèce n'a rien reçu

Suivez l'ordre du parcours et arrêtez-vous à la première réponse anormale. Les requêtes ne modifient
rien.

**1. La demande est-elle arrivée ?**

```sql
SELECT attempts, next_attempt_at FROM quiz_taxons_observations_enrichment_outbox
WHERE quiz_id = '<quiz_id>';

SELECT r.accepted_at, s.species_id, s.awaiting_batch
FROM taxon_observations_enrichment_request r
LEFT JOIN taxon_observations_enrichment_request_species s USING (trigger_type, source_id)
WHERE r.source_id = '<quiz_id>' OR r.source_id LIKE '<quiz_id>:%';
```

- Encore dans la boîte d'envoi avec `attempts = 0` : les tâches sont probablement désactivées.
- Encore dans la boîte d'envoi avec `attempts` élevé : la livraison échoue, lisez le journal du
  serveur.
- Ni dans la boîte d'envoi ni dans les reçus : le quiz a été créé avant la mise en place du système.
- Reçu présent, mais espèce absente : l'identifiant n'est pas celui d'une espèce du référentiel.

**2. Qu'ont fait les deux voies ?**

```sql
SELECT fast_state, fast_added_media, batch_waiting_since, batch_id,
       batch_outcome, batch_reason, batch_eligible_at
FROM species_enrichment WHERE species_id = '<species_id>';
```

- `fast_state` vide : l'espèce avait déjà 20 photos.
- `batch_waiting_since` rempli : elle attend un lot. Si cela dure, un autre lot occupe sans doute le
  compte GBIF : cherchez un lot `POLLING`, `SUSPENDED` ou `UNCERTAIN`.
- `batch_id` rempli : elle est dans un lot en cours ou arrêté.
- `batch_eligible_at` dans le futur : elle est sous délai de garde.
- Toutes les colonnes `batch_*` vides : elle avait au moins 100 observations avec photo.

**3. Qu'a répondu GBIF, et qu'avons-nous écarté ?**

```sql
SELECT dimension, value, records FROM taxon_observations_enrichment_fast_diagnostic
WHERE species_id = '<species_id>';

SELECT b.id, b.state, b.error, b.download_key, b.doi, m.outcome, m.reason, m.source_count,
       m.importable_count, m.added_count, m.deficit, m.rejection_counts
FROM gbif_batch_species m JOIN gbif_batch b ON b.id = m.batch_id
WHERE m.species_id = '<species_id>' ORDER BY b.frozen_at DESC;
```

Si `state` est `UNCERTAIN`, `SUSPENDED` ou `ARCHIVE_HELD`, voir [La vie d'un lot](#la-vie-dun-lot).
Sinon, les motifs de rejet expliquent le résultat :

| Motif | L'observation a été écartée parce que... |
|---|---|
| `NO_REUSABLE_MEDIA` | aucune de ses photos n'est réutilisable |
| `OCCURRENCE_LICENSE` | sa propre licence n'est pas acceptée |
| `OCCURRENCE_STATUS` | elle n'est ni `PRESENT` ni `DETECTED` |
| `BASIS_OF_RECORD` | ce n'est pas une observation humaine |
| `EVENT_DATE`, `DATASET` | sa date ou son jeu de données est absent ou invalide |
| `TAXON_CONFLICT` | elle appartient à une autre espèce |
| `TAXON_NOT_CONFIRMED` | son taxon n'a pas pu être rattaché à l'espèce |
| `CONFLICTING_OCCURRENCE` | l'archive en donne des versions contradictoires |
| `MALFORMED_RECORD` | elle est illisible (voie rapide seulement) |

## Configuration

Les propriétés ont pour préfixe `observation.taxon-observations-enrichment`.

| Propriété | Défaut | Effet |
|---|---|---|
| `enabled` | `false` | Démarre les tâches (`TAXON_OBSERVATIONS_ENRICHMENT_ENABLED`). |
| `observation-threshold` | 100 | Sous ce nombre d'observations avec photo, l'espèce peut entrer dans un lot. |
| `observation-target` | 1 000 | Sert à calculer le manque. Ne limite pas l'import. |
| `archive-directory` | `var/taxon-observations-enrichment` | Dossier des archives. Partagé entre serveurs, il évite de retélécharger. |
| `max-archive-records` | 3 000 000 | Lignes par archive. La valeur par défaut est aussi le maximum permis. |
| `max-compressed-bytes`, `max-expanded-bytes` | 5 Gio, 50 Gio | Tailles maximales de l'archive, compressée puis décompressée. |

Les autres valeurs citées dans ce document (20 photos, 60 s, 350 ms, 30 jours) sont des constantes du
code.

Les diagrammes sont des fichiers SVG écrits à la main dans `docs/diagrams/` : ils se modifient
directement, sans outil de génération.
