# PLANT-66 — contrat sortant GBIF v1

Ce contrat est interne au backend. Base configurable de `GbifClientConfig`, HTTPS en production. Conserver le JSON explicite du `GbifDownloadAdapter`, comparer les arbres JSON, pas l’ordre des propriétés. [Preuves de forme et limites](../research.md). Les identifiants d’espèces ci-dessous sont des valeurs de fixture, pas une sélection à envoyer.

## Lot : corps de référence du POST `/occurrence/download/request`

```json
{
  "format": "DWCA",
  "sendNotification": false,
  "checklistKey": "7ddf754f-d193-4cc9-b351-99906754a03b",
  "predicate": {
    "type": "and",
    "predicates": [
      {"type":"equals","key":"BASIS_OF_RECORD","value":"HUMAN_OBSERVATION"},
      {"type":"in","key":"TAXON_KEY","values":["3BQFW","3W7ZK"],"checklistKey":"7ddf754f-d193-4cc9-b351-99906754a03b"},
      {"type":"equals","key":"MEDIA_TYPE","value":"StillImage"},
      {"type":"equals","key":"OCCURRENCE_STATUS","value":"PRESENT"},
      {"type":"in","key":"LICENSE","values":["CC0_1_0","CC_BY_4_0","CC_BY_NC_4_0"]}
    ]
  }
}
```

`GbifOccurrenceFilter` interne : sélection fermée `Root` (CLI existante, `equals` scalaire, Pl@ntNet par défaut) ou `Species` (liste CoL Plantae triée, unique, non vide, `in` même pour une entrée). Jamais la racine `P` en plus des espèces. `checklistKey` fixe les colonnes CoL de sortie **et** l’interprétation du filtre. Ni seuil, ni cible, ni limite, ni identifiant de quiz dans ce POST. **Aucun `DATASET_KEY` : tout dataset est accepté dès que `basisOfRecord=HUMAN_OBSERVATION`.** **Les demandes coordonnées d’une même fenêtre couvrent toutes les espèces candidates à soumettre retenues au gel, après application de la garde FR-005 (demande active ou récente selon le résultat et sa fenêtre) ; une espèce déjà couverte n’est pas redemandée et reste rattachée à sa demande ; aucune candidate à soumettre n’est omise et aucune espèce n’est comptée deux fois. Une partition technique en groupes disjoints n’est produite que si les limites GBIF ou le plafond local l’imposent. Une espèce seule au-delà des limites reste indivisible (`OVERSIZE` interne observable), sans POST de repli ni boucle, et n’est jamais présentée comme importée.** Le filtre `LICENSE` ne fait que réduire la demande source ; l’acceptation à l’import reste la validation média/occurrence existante. Compte Basic depuis la configuration existante, jamais dans l’archive de preuves ni les logs.

`GbifDownloadPort.count` : GET `/occurrence/search`, `limit=0`, mêmes valeurs et checklist, `taxonKey` et `license` répétés ; pour contenir la longueur des URL, sous-ensembles disjoints de 50 clés au plus, réduire sur 414. Cette subdivision de **diagnostic** ne change ni la couverture ni la partition éventuelle du POST. Somme prudente pour la garde de volume seulement ; zéro estimé ne dispense pas de demander le lot. Un 400 de clé isolable se diagnostique par subdivision des GET avant soumission ; ne jamais déduire « taxon inconnu » d’un compte nul.

Pour une clé rejetée isolément ou une espèce sans ligne attribuable, [OpenAPI taxon](https://techdocs.gbif.org/openapi/taxon) : GET `/v2/taxon/{datasetKey}/{taxonKey}` avec le **checklist CoL** comme dataset, directement dans l’adapter GBIF de téléchargement pour diagnostiquer le filtre distant. 404 confirmé → `FAILED/TAXON_NOT_FOUND` pour cette espèce seule ; 200 valide sans occurrence → `EMPTY`, invalidité du filtre → `FAILED/INVALID_FILTER`. Défaillance de diagnostic : conserver les volumes connus et le motif `TAXON_UNVERIFIED`, reprendre le diagnostic seul. Aucun remplacement du référentiel local, aucune écriture dans `taxon`.

`request` : 201 + clé texte non vide. Pas de rejeu HTTP automatique. `status` : GET `/occurrence/download/{key}` ; contrôler la clé, conserver statut brut, `totalRecords`, `size`, `doi`, `downloadLink`. `PREPARING/RUNNING` → attendre ; `SUCCEEDED` → `save` en streaming, sous la même clé ; `FAILED/KILLED/CANCELLED/FILE_ERASED` → échec motivé. Statut intermédiaire inconnu, lien ou DOI différé : relire les métadonnées, jamais une nouvelle demande. Une absence persistante de DOI est une alerte de citation à résoudre par clé, pas une raison de refaire l’import. GET authentifié `/occurrence/download/user/{user}` paginé pour rapprocher les soumissions incertaines : seule une correspondance unique vérifiée rattache la clé ; une absence dans les résultats ou dans cet historique ne prouve pas l’absence de demande chez GBIF. Par défaut, le renvoi ambigu reste bloqué faute de preuve positive suffisante, sans second POST ni réarmement aveugle ; toute levée est une intervention opérateur documentée et tracée. [Transitions](../data-model.md).

Le rapprochement compare compte, intervalle, format, checklist et prédicat normalisé. L’intervalle va de 5 min avant le gel à 6 min après (60 s d’envoi plus 5 min de décalage d’horloge) ; il reste très inférieur au délai d’1 h avant qu’une espèce puisse être redemandée. Zéro ou plusieurs correspondances laissent `UNCERTAIN` et les réservations en place, sans TTL. Pour lever le blocage en vue d’un réarmement, l’opérateur doit neutraliser toute ancienne tentative encore en vol, établir par une preuve positive suffisante qu’aucune demande n’a été créée, puis tracer preuve, décision et acteur. L’historique seul ne peut servir qu’au rapprochement ; un résultat négatif ne permet jamais de réarmer.

## Rapide : GET `/occurrence/search`

Le critère rapide reste `M < 20`, y compris si l’espèce est sous garde FR-005 ou réservée dans un lot `UNCERTAIN`.

`taxonKey` = une espèce CoL, même `checklistKey`, `mediaType=StillImage`, `occurrenceStatus=PRESENT` (GBIF répond `DETECTED` pour ces mêmes occurrences ; le SDK ne connaît que `PRESENT` et `ABSENT`, donc le statut est lu dans le JSON brut), `basisOfRecord=HUMAN_OBSERVATION`, mêmes trois `license` répétées, **aucun `datasetKey`**. `limit=min(100,100000-offset)` ; partir de zéro, avancer du nombre brut de résultats reçus. Arrêt à 20 médias locaux, `endOfRecords`, page brute vide, borne GBIF ou erreur. Une page entièrement rejetée après mapping n’est pas une fin. Ne pas traiter une réponse invalide comme une page vide. Compter la borne technique comme arrêt limité, pas comme preuve d’épuisement.

Étendre `GbifOccurrenceClientPort` et son décorateur `PacedGbifOccurrenceClient` avec une page contenant les observations mappées, le nombre brut et l’indicateur de fin. Conserver le chemin de liste des consommateurs actuels. `GbifOccurrenceClientAdapter` réutilise le mapping CoL, date, provenance, photographie et `LicenseType.parse` ; pour PLANT-66 exiger explicitement l’image fixe, URL web, statut et base conformes, identifiant GBIF et provenance dataset. Ne pas transformer un son, une vidéo ou un type absent en photo. Appliquer le rattachement de `SpeciesAttachment` (exact CoL puis espèce demandée si exact inconnu dans cette recherche mono-espèce) ; exclure toute autre espèce résolue.

## Erreurs et tests contractuels

Conserver à la frontière le type de défaillance (quota et `Retry-After`, refus certain, transport incertain, métadonnées, flux, import) au lieu d’analyser un texte `ServerError`. Propager l’annulation de coroutine. Faux transport Ktor : vérifier corps, paramètres répétés, encodage, absence de secret journalisé, séquence de statuts et nombre de POST. Pas d’appel GBIF dans les tests. La politique de retry du téléchargement ne doit pas envelopper le POST ni Search rapide.

Le lien d’archive peut rediriger : au plus trois redirections sont suivies, chacune vers un hôte GBIF (ou l’origine configurée) en HTTPS, sans identifiants. Le POST ne suit aucune redirection.

`LICENSE` (DWCA) et `license` (Search) portent sur l’occurrence, selon la [référence GBIF](https://techdocs.gbif.org/openapi/occurrence.json). La licence photo provient de `multimedia.txt` ou de `media[].license` : GBIF [autorise qu’elle diffère](https://techdocs.gbif.org/en/data-publishing/multimedia-publishing#choose-a-license). Aucun filtre distant ne remplace le contrôle local de FR-006.

## Statuts, rejets et sous-espèces (correction du 2026-12-18)

- **Présence** : `DETECTED` et `PRESENT` sont tous deux une présence, dans le DWCA et dans Search. Tout autre statut est rejeté et compté ; le statut brut reçu est conservé même s’il est inconnu du SDK.
- **Sous-espèces** : une ligne dont `taxonKey` = `acceptedTaxonKey`, de rang `SUBSPECIES`, avec `speciesKey` = une espèce demandée et un taxon absent localement est confirmée par GET `/v2/taxon/{checklist}/{key}` (id, checklist, parent = l’espèce, rang `SUBSPECIES`, statut `ACCEPTED`). Confirmée : création par `TaxonApi.ensureColSubspecies`. Sinon : rejet `TAXON_NOT_CONFIRMED` ; rattachement contradictoire : `TAXON_CONFLICT`. Aucun POST n’est lié à cette vérification.
