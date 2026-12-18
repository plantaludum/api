# Feature Specification: Enrichir les taxons à la création d’un quiz

**Feature Branch**: non créée à l’étape Specify  
**Created**: 2026-12-14  
**Status**: Amendée et réconciliée le 2026-12-14 — précision C1 du lead (candidates FR-002, candidates à soumettre FR-003 après garde FR-005) et traitement fail-closed de `UNCERTAIN` (U1) intégrés ; plan, recherche, modèle, contrat GBIF, tâches et validation alignés ; prête pour l’implémentation après `/speckit.analyze` sans divergence critique ou élevée.  
**Input**: [PLANT-66](https://linear.app/celestin-besson/issue/PLANT-66/telechargement-doccurrences-et-medias-pour-les-taxa-qui-nont-pas-peu), version du 14 décembre 2026 à 20:20 UTC, complété par les arbitrages du lead du 14 décembre 2026 (voir Clarifications).

## User Scenarios & Testing *(mandatory)*

### User Story 1 — Créer un quiz même si ses espèces ont peu d’images (Priority: P1)

En tant que créateur, je peux enregistrer mon quiz normalement ; Plantaludum cherche à enrichir ensuite les espèces peu documentées pour offrir davantage d’images dans les usages qui les lisent.

**Why this priority** : l’enrichissement améliore la couverture sans ajouter une étape au formulaire.

**Independent Test** : soumettre un quiz valide avec des espèces de couvertures différentes pendant que GBIF ne répond pas.

**Acceptance Scenarios**:

1. **Étant donné** quatre espèces sélectionnées — une espèce avec 0 observation, une espèce avec 99 observations portant chacune une image réutilisable, une espèce avec 100 et une espèce avec 101 — **quand** le quiz est créé au seuil par défaut de 100, **alors** seules les deux premières sont candidates. Avec un seuil de 101, la troisième l’est également ; la quatrième reste exclue.
2. **Étant donné** une espèce dont une partie des observations locales ne porte pas d’image réutilisable (ligne héritée), **quand** son compteur est évalué, **alors** seules les observations portant au moins une image réutilisable comptent, tous datasets confondus.
3. **Étant donné** un quiz qui cite l’espèce *Bellis perennis* et, par un appel direct à l’API, l’identifiant du genre *Bellis*, tous deux sous le seuil, **quand** le quiz est créé, **alors** seule l’espèce est retenue ; l’identifiant de genre ne déclenche rien, ne produit ni erreur ni indicateur et ne remonte pas comme un échec. La recherche d’espèces du formulaire ne propose déjà que des espèces.
4. **Étant donné** un quiz valide et un téléchargement lent ou indisponible, **quand** la création est confirmée, **alors** elle renvoie son résultat habituel sans attendre GBIF ; l’issue du traitement n’annule pas le quiz et aucun statut ni indice d’import n’est ajouté pour l’utilisateur.
5. **Étant donné** une sélection encore dans le formulaire, une création abandonnée ou un enregistrement refusé, **quand** aucun quiz n’est créé, **alors** aucun enrichissement PLANT-66 n’est déclenché. Les aperçus de recherche existants restent indépendants.

### User Story 2 — Obtenir des images réutilisables pour chaque espèce candidate à soumettre (Priority: P1)

En tant que joueur, je bénéficie des nouvelles observations illustrées après ingestion, dans le respect des règles d’affichage et d’attribution existantes.

**Why this priority** : le nombre de lignes d’une archive n’améliore pas à lui seul la couverture d’images.

**Independent Test** : traiter un résultat simulé comprenant plusieurs espèces candidates à soumettre, des médias inutilisables et des observations déjà connues, puis mesurer la cible par espèce.

**Acceptance Scenarios**:

1. **Étant donné** trois espèces sous le seuil sans garde active et une quatrième au-dessus, **quand** la fenêtre est gelée, **alors** les demandes coordonnées contiennent exactement ces trois espèces et respectent le dataset iNaturalist, le règne Plantae et le type `StillImage`. Si l’une des trois est déjà couverte au gel, seules les deux autres sont soumises.
2. **Étant donné** deux créations de quiz rapprochées citant la même espèce, **quand** les traitements convergent, **alors** l’espèce n’apparaît qu’une fois dans les demandes coordonnées, n’est pas demandée deux fois, y compris lorsqu’une demande active ou récente la couvre déjà, et le résultat des autres espèces reste indépendant.
3. **Étant donné** une cible configurée de 1 000 et une source ne réunissant que 32 occurrences exploitables pour une espèce, **quand** le traitement aboutit, **alors** l’insuffisance reste distincte d’une cible atteinte et d’un échec ; aucun filtre n’est assoupli et aucun nouvel essai n’est déclenché hors des règles de reprise.
4. **Étant donné** des occurrences déjà présentes, des images réutilisables avec attribution et des lignes ne portant que du son, une vidéo ou des images interdites par la politique existante, **quand** l’archive est ingérée, **alors** les lignes recevables sont rattachées à la bonne espèce avec leur provenance et leurs attributions, sans créer de doublons ; les autres ne sont pas ajoutées comme observations enrichies.
5. **Étant donné** un import terminé avec de nouvelles observations recevables, **quand** les parcours existants consultent les images de l’espèce, **alors** ces observations font partie des candidates, sous réserve des limites, licences et sélections d’images existantes.
6. **Étant donné** une interruption pendant l’import et une reprise ultérieure, **quand** le traitement reprend, **alors** les occurrences déjà écrites ne sont pas dupliquées et l’issue des autres espèces n’est pas modifiée.

### User Story 3 — Voir quelques images sans attendre l’import du lot (Priority: P2)

En tant que joueur, je vois rapidement quelques images pour une espèce qui n’en avait presque pas, sans attendre qu’un lot complet soit téléchargé et importé.

**Why this priority** : la voie rapide rend visible tôt une partie de la valeur, sans changer le parcours ni bloquer la création.

**Independent Test** : créer un quiz citant une espèce à 12 médias pendant qu’un import de lot est simulé en attente, et vérifier que des médias apparaissent sans que la création ait attendu.

**Acceptance Scenarios**:

1. **Étant donné** une espèce avec 12 médias réutilisables locaux et une cible de 20, **quand** la création est confirmée, **alors** la voie rapide interroge GBIF Occurrence Search en arrière-plan et s’arrête à 20 médias ou à l’épuisement de la source ; la création ne l’attend pas.
2. **Étant donné** une espèce avec 25 médias réutilisables locaux, **quand** la création est confirmée, **alors** la voie rapide ne fait aucun appel.
3. **Étant donné** une occurrence portant trois images réutilisables, **quand** elle est retenue, **alors** elle compte pour une observation et pour trois médias.
4. **Étant donné** une source pauvre ou indisponible pour cette espèce, **quand** la voie rapide s’exécute, **alors** elle s’arrête sans erreur visible, l’import du lot continue et rien n’indique l’import à l’utilisateur.
5. **Étant donné** des médias ajoutés par la voie rapide puis un lot important les mêmes occurrences, **quand** le lot est importé, **alors** aucune observation ni aucun média n’est dupliqué.

### Edge Cases

- Zéro observation locale et zéro correspondance distante sont deux états distincts ; un résultat d’import vide n’est ni une panne ni une cible atteinte. Un résultat d’import vide reste distinct de la satisfaction du compteur local par un autre flux (voie rapide ou imports antérieurs) : cette satisfaction peut rendre la cible atteinte sans qu’aucune ligne ne vienne du lot, et l’issue vide est conservée séparément.
- Une occurrence peut porter plusieurs médias : elle compte une fois comme observation, chaque média compte une fois. L’identité d’un média appliquée par le modèle existant est le couple **(occurrence source, URL)** : une même URL répétée dans une occurrence ne compte qu’une fois, tandis qu’une URL identique portée par deux occurrences distinctes compte pour chacune, sauf connaissance contraire prouvée du store. Une ligne rattachée à la fois à l’espèce exacte et à son espèce ne compte pas deux fois. Le rattachement existant des infraspécifiques est conservé.
- Les deux conditions sont indépendantes : la voie rapide est évaluée sur `M < 20`, sans condition de seuil O ni de garde du lot. Au seuil par défaut, `M < 20` implique une candidature au lot (`O ≤ M < 100`) ; la garde FR-005 peut cependant écarter cette espèce d’une nouvelle demande, sans bloquer la voie rapide. **30 observations et 30 médias** au seuil 100, hors garde, donnent un lot seul ; **12 observations et 12 médias** au seuil 10 donnent une voie rapide seule.
- Une espèce ajoutée après l’envoi d’une demande n’entre jamais dans cette demande ; elle rejoint une demande ultérieure.
- Le compte annoncé par GBIF peut évoluer entre la recherche et la génération de l’archive ; une archive suffisamment grande peut donner moins de nouvelles observations après contrôle d’import et déduplication.
- Si une espèce est introuvable dans la taxonomie GBIF retenue, si la demande échoue, ou si l’archive ne peut être importée, l’issue est identifiable pour cette espèce ; les autres espèces et la création du quiz restent indépendantes.
- Un identifiant de genre ou de famille, qui ne peut arriver que par un appel direct à l’API, n’est jamais enrichi et ne produit ni erreur ni indicateur.
- Une source proposant moins de 20 médias pour une espèce arrête la voie rapide sans boucle de reprise et sans indicateur.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001** : Une création effectivement enregistrée DOIT déclencher l’évaluation de chaque espèce sélectionnée distincte. Une création rejetée, un simple aperçu et la consultation d’un quiz existant ne déclenchent pas ce traitement. (US1.1–5)
- **FR-002** : Le seuil de déclenchement DOIT être configurable, avec **100** par défaut. Seules les espèces dont le compte est **strictement inférieur** sont **candidates** à l’enrichissement. La détection des candidates relève du seul seuil et du rang ; l’admission à une demande dépend ensuite de la garde FR-005 (FR-003). Le compte est le nombre d’**observations locales distinctes de cette espèce portant au moins une image réutilisable**, **tous datasets confondus** ; une observation sans image réutilisable n’est pas comptée. Seuls les taxons de **rang espèce** peuvent être candidats : un genre ou une famille ne déclenche jamais l’enrichissement, y compris lorsqu’un identifiant non-espèce arrive par un appel direct à l’API. Le seuil et la cible (FR-004) sont configurés indépendamment ; chaque valeur est un **entier strictement positif** — zéro et négatif refusés au démarrage — et le seuil n’a **aucun plancher de 20**. (US1.1–3)
- **FR-003** : La sélection d’occurrences à enrichir DOIT être définie pour l’ensemble des **espèces candidates réellement à soumettre** au moment du gel de la fenêtre, après application de la garde de FR-005, parmi les occurrences **`HUMAN_OBSERVATION`** de tout dataset GBIF (voir FR-021). Les **demandes coordonnées d’une même fenêtre de regroupement** DOIVENT couvrir **toutes les espèces candidates à soumettre** — toutes issues du référentiel Plantae, ce qui borne la demande à ce règne — et exiger au moins un média de type **StillImage**. Une espèce déjà couverte par une demande active ou récente au sens de FR-005 n’est pas redemandée et reste rattachée à la demande qui la couvre ; aucune candidate à soumettre n’est omise et aucune espèce n’est comptée deux fois. Une **partition technique** en groupes disjoints n’est admise que lorsque les limites de GBIF ou le plafond local l’imposent ; les groupes restent **sans omission ni doublon**, et une espèce seule indivisible au-delà des limites donne l’état interne **`OVERSIZE`**, observable en exploitation, **sans boucle automatique**, sans impact sur la voie rapide et sans qu’aucune espèce omise soit présentée comme importée. La restriction iNaturalist est propre aux téléchargements de PLANT-66. Aucun quota par espèce n’est imposé à GBIF : l’archive contient ce que le prédicat sélectionne, et la cible reste évaluée **par espèce**. (US2.1)
- **FR-004** : Le volume cible DOIT être configurable indépendamment du seuil, avec **1 000 observations par espèce** par défaut. La cible est évaluée **par espèce, sur le compteur local d’observations après import** ; elle n’est jamais un paramètre de la demande GBIF. En cas de déficit, Plantaludum importe tout ce qui est exploitable et enregistre le déficit : une cible non atteinte reste distincte d’une cible atteinte, d’un résultat vide et d’un échec, et n’est jamais présentée comme atteinte. Aucun filtre n’est assoupli pour combler un déficit. La cible suit la même validation que le seuil : **entier strictement positif**, indépendant, sans plancher de 20. (US2.3)
- **FR-005** : La demande distante, l’obtention des résultats et l’ingestion DOIVENT se dérouler en arrière-plan, sans retarder la confirmation d’une création valide. L’issue par espèce DOIT distinguer cible atteinte, résultat partiel, résultat vide, échec et dépassement technique indivisible (`OVERSIZE` interne). Une demande GBIF peut servir plusieurs créations. Une espèce déjà prise en charge par un lot actif, ou sous garde après sa fin (30 jours après succès, partiel ou vide ; 1 heure après échec certain), ne DOIT PAS être redemandée. Elle reste candidate au sens de FR-002 si sous le seuil, mais n’est pas à soumettre. L’expiration seule ne remet rien en file : une nouvelle création est requise. Une arrivée après le gel rejoint un lot ultérieur ou le traitement existant de son espèce, sans modifier le corps gelé. Une soumission `UNCERTAIN` conserve la réservation sans échéance libératoire. Le rapprochement peut reprendre sur clé vérifiée ; aucun second POST automatique. Seule une intervention opérateur tracée, sur preuve positive suffisante qu’aucune demande n’a été créée, peut autoriser le réarmement ; l’absence dans l’historique GBIF ne constitue pas cette preuve. (US1.4, US2.2, US2.6) Une demande connue dont le suivi est suspendu par une indisponibilité de GBIF DOIT reprendre seule, avec des délais croissants et bornés, sans nouvelle demande ; un refus définitif reste soumis à une intervention opérateur.
- **FR-006** : L’ingestion DOIT préserver le rattachement à l’espèce, l’identité de l’occurrence source, sa provenance et les crédits. `license` dans Search et `LICENSE` dans le prédicat DWCA filtrent les **occurrences** ; `mediaType` / `MEDIA_TYPE` ne sélectionnent qu’un type de média. L’application DOIT contrôler la licence de la **photo** séparément : CC0, CC BY, CC BY-NC, CC BY-SA et CC BY-NC-SA sont admissibles ; une licence ND explicite est refusée et ne peut ni être assimilée à la licence de base ni être remplacée par celle de l’occurrence. Le repli sur la licence d’occurrence ne vaut que pour une photo sans licence déclarée, et seulement si elle nomme un auteur (titulaire des droits ou créateur, un texte vide ou blanc ne comptant pas) : une photo qui ne déclare ni licence ni auteur est refusée, par les deux voies, sans inscription au registre des interdictions permanentes ; elle compte parmi les rejets de l’occurrence (`NO_REUSABLE_MEDIA` si elle n’a plus d’autre photo) et n’est pas refusée par `./ingest` ni par le remplissage à la demande. Une nouvelle occurrence nécessite au moins une image fixe admissible. Les interdictions permanentes existantes (tous droits réservés et contradictions) restent sans expiration. Une photo historiquement classée sous une licence de base n’est reclassée qu’à partir d’une preuve source pour le couple occurrence et URL ; aucune purge ou reclassification globale. (US2.4–5)
- **FR-007** : Les règles de sélection et de confirmation du formulaire, le parcours et la disponibilité des quiz restent inchangés. Aucun statut, badge ni indice d’import n’est ajouté côté utilisateur. Les aperçus et remplissages existants restent indépendants. (US1.4–5, US3.4)
- **FR-008** : Pour une espèce dont le compte de **médias réutilisables locaux est strictement inférieur à 20**, Plantaludum DOIT récupérer jusqu’à **20 médias** par **GBIF Occurrence Search**, en arrière-plan et sans attente dans la création, afin de rendre quelques images disponibles avant l’import du lot. La voie rapide est un **meilleur effort** : elle s’arrête à la cible ou à l’épuisement de la source, sans erreur visible, sans boucle de reprise et sans garantie de disponibilité immédiate. Elle ne bloque ni la création ni l’import du lot. (US3.1–5)
- **FR-009** : Les compteurs d’**observations** et de **médias** sont distincts : une observation peut porter plusieurs médias réutilisables, un média ne compte qu’une fois — identité appliquée par le modèle existant : couple **(occurrence source, URL)**, sauf connaissance contraire prouvée du store —, et chaque seuil est mesuré sur son propre compteur — le seuil (100) et la cible (1 000) en observations, la voie rapide en médias (20). (US1.2, US3.3)

### Key Entities

- **Quiz créé** : sélection de taxons enregistrée et confirmée suivant les règles de création existantes.
- **Couverture d’une espèce** : nombre d’observations locales distinctes portant au moins une image réutilisable, comptées au regard du seuil configurable.
- **Enrichissement par espèce** : cible configurable et issue observable ; volumes canoniques `sourceCount` (retenus par la source), `importableCount` (exploitables après contrôle), `addedCount` (nouvellement ajoutés par le traitement) et `deficit` (manque par rapport à la cible), utilisés tels quels dans le plan, le modèle, les issues et les tests.
- **Occurrence illustrée** : observation identifiable chez GBIF, rattachée à l’espèce et au dataset, avec au moins une image fixe réutilisable et son attribution.
- **Média réutilisable** : image fixe dont la licence autorise le réaffichage, avec son attribution ; plusieurs médias peuvent appartenir à une même occurrence, identifiés par le couple (occurrence source, URL).
- **Demande GBIF mutualisée** : demandes coordonnées d’une même fenêtre couvrant les espèces candidates à soumettre retenues au gel de la fenêtre, après application de la garde FR-005 (les espèces déjà couvertes ne sont pas redemandées), avec leur clé, leur statut, leur DOI et les espèces qu’elles couvrent ; une partition technique en groupes disjoints sans omission n’est admise que si les limites l’imposent, avec `OVERSIZE` interne pour une espèce seule indivisible.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001** : Sur les jeux d’acceptation, 100 % des espèces sélectionnées sous le seuil configuré sont détectées candidates et aucune espèce au seuil ou au-dessus ne l’est. Au gel, chaque candidate à soumettre figure exactement une fois dans les demandes coordonnées ; toute candidate hors garde qui ne peut être soumise (par exemple `OVERSIZE` ou taxon distant absent) a une issue explicite. Aucune espèce sous garde n’est redemandée. Aucun genre ni famille n’est candidat, même transmis directement à l’API ; aucun enrichissement ne part après une création rejetée.
- **SC-002** : Dans les scénarios de lenteur et de panne GBIF, 100 % des créations par ailleurs valides peuvent être confirmées avant tout résultat d’enrichissement, et aucune réponse ni aucun écran n’expose de statut d’import.
- **SC-003** : Dans les essais multi-espèces, la cible est évaluée pour chacune sur son compteur local après import. Les cas simulés « cible déjà satisfaite par un autre flux », « 32 importables sur 1 000 » et « aucun résultat d’import » sont distingués ; un résultat d’import vide n’est jamais présenté comme une cible atteinte.
- **SC-004** : Sur les jeux d’import et de reprise, 100 % des nouvelles occurrences sont conformes aux filtres d’origine et portent une image réutilisable avec ses informations d’attribution ; zéro doublon d’occurrence est créé et toute occurrence acceptée apparaît parmi les candidates de la bonne espèce à la lecture.
- **SC-005** : Sur les jeux de voie rapide, une espèce sous 20 médias termine à 20 médias ou au maximum de la source sans retarder la création ; une espèce à 20 médias ou plus n’est pas interrogée ; aucun indicateur d’import n’est affiché.
- **SC-006** : Sur un jeu comprenant des occurrences multi-médias, le compte de médias est supérieur au compte d’observations, chaque média n’est compté qu’une fois selon l’identité (occurrence source, URL) et les deux cibles sont évaluées sur leur propre compteur.

## Clarifications

### Session 2026-12-14 — arbitrages du lead, intégrés

- **Q1 — compteur du seuil** : **observations locales distinctes avec au moins une image réutilisable, toutes sources**, et **espèces seules** (genres et familles exclus). *Constat de dépôt : le store refuse déjà toute observation sans image réutilisable ; le choix porte donc sur le périmètre dataset, et « toutes sources » retient Pl@ntNet comme iNaturalist.*
- **Q2 — cible** : **1 000 observations configurable, évaluée sur le compteur local après import** ; importer tout ce qui est exploitable même sous la cible ; distinguer `sourceCount` (volume source), `importableCount` (volume importable) et `addedCount` (ajouts nets), puis `deficit` ; un déficit n’est jamais une cible atteinte. *La demande GBIF n’a pas de paramètre de volume : la cible est un objectif de résultat.*
- **Q3 — disponibilité** : **parcours actuel inchangé**, **aucun statut ni indice d’import** côté utilisateur.
- **Q4 — demandes GBIF** : **une demande mutualisée** peut servir **plusieurs créations de quiz** ; le prédicat groupé inclut **toutes les espèces candidates à soumettre après la garde FR-005** (une espèce déjà couverte n’est pas redemandée), couvertes par les **demandes coordonnées d’une même fenêtre**, et respecte le dataset et `StillImage` (le règne Plantae étant assuré par les identifiants retenus) ; une **partition technique** en groupes disjoints n’est admise que si les limites l’imposent, sans omission ni doublon, avec `OVERSIZE` interne pour une espèce seule indivisible ; les espèces sont **dédoublonnées** et le traitement **coordonné** ; la **cible reste par espèce** ; **aucun quota par espèce n’est imposé à GBIF**.
- **Q5 — rang** : **espèces seules** ; un genre ou une famille n’est jamais enrichi. *Constat de dépôt : la recherche d’espèces ne rend déjà que le rang `species` (`TaxonPersistenceAdapter.kt:244,274`), donc la sélection du formulaire ne peut pas produire autre chose ; la règle ne sert qu’à écarter un identifiant non-espèce arrivé par un appel direct à l’API.*
- **Voie rapide (ajout du lead)** : pour une espèce sous **20 médias**, récupérer jusqu’à **20 médias** via **GBIF Occurrence Search**, avant l’import du lot, sans attente dans la création ; meilleur effort, sans indicateur, sans garantie de disponibilité immédiate.
- **Correction documentaire du 2026-12-14** : les conditions de la voie rapide et du lot sont **indépendantes** ; au seuil par défaut, la voie rapide implique une candidature au lot, sans garantir une nouvelle demande. L’exemple de lot seul cohérent est **30 observations / 30 médias**, hors garde ; la **partition technique** avec état interne `OVERSIZE` est autorisée **sous limite**. Voir §Edge Cases, FR-003 et la [trace Clarify](clarify.md).
- **Précision C1 du lead (2026-12-14)** : FR-002 détecte les **candidates** par le seul couple `O < seuil` et rang espèce ; FR-003 couvre les **candidates réellement à soumettre** après application de la garde FR-005 (demande active ou récente selon le résultat et sa fenêtre : 30 jours après succès, partiel ou vide ; 1 heure après échec certain) ; une espèce déjà couverte **n’est pas redemandée** et reste rattachée à sa demande. La voie rapide reste **indépendante** et le **dédoublonnage** est approuvé.
- **Précision U1 du lead (2026-12-14)** : en soumission incertaine, l’absence dans les résultats ou l’historique GBIF **ne prouve jamais** l’absence de demande ; par défaut, le renvoi ambigu reste **bloqué** faute de preuve positive suffisante, sans second POST ni **réarmement aveugle**, avec **intervention opérateur documentée et tracée**.

### Capacités GBIF vérifiées (documentation)

- **Prédicat groupé** : `in` accepte plusieurs valeurs pour un même champ et **plusieurs taxonomies via `checklistKey`** ; `or` existe, mais la documentation recommande `in` pour plusieurs valeurs d’un même champ (taxons, pays). Référence : GBIF, *API Downloads — Occurrence download predicates* (`techdocs.gbif.org/en/data-use/api-downloads`).
- **Recherche avec images** : `mediaType` est répétable et accepte `StillImage` ; `taxonKey`, `datasetKey` et `license` acceptent plusieurs valeurs ; `limit` est plafonné à 300 et `offset` à 100 000. Références : OpenAPI GBIF *Searching occurrences* (paramètres `mediaType`, `limit`, `offset`) et SDK généré du dépôt (`SearchingOccurrencesApi.kt:2388,2453-2454,2548`).
- **Téléchargements** : création asynchrone authentifiée, clé, statut `SUCCEEDED`, lien et DOI ; `DWCA` disponible. Référence : GBIF, *API Downloads*.
- **Dataset** : la restriction à `50c9509d-22c7-4a22-a47d-8c48425ef4a7` (*iNaturalist Research-grade Observations*) est levée le 2026-12-18 (FR-021) ; ce dataset reste celui des demandes déjà gelées.
- **Réserve de forme à trancher au Plan** : la documentation GBIF illustre `in` sur `TAXON_KEY` avec `"value"` en tableau et `checklistKey`, mais avec `"values"` sur les champs non taxonomiques, tandis que le schéma OpenAPI de `in` du SDK expose `values`. La forme exacte du prédicat groupé sera vérifiée au Plan, sans téléchargement réel.

## Assumptions

- La recherche d’espèces et ses aperçus de la feature `009` continuent à fonctionner indépendamment. Le nouveau déclencheur est la création confirmée.
- L’enrichissement alimente le fonds partagé d’observations d’une espèce. Il ne remplace pas automatiquement les images épinglées, ne change pas la visibilité du quiz et ne modifie pas les règles existantes de choix des images.
- Le volume et la disponibilité des résultats dépendent de GBIF, des droits des médias et de leur exploitabilité. La présence d’un média indexé n’est pas une garantie d’accès à son fichier.
- La voie rapide suit les règles de source de la recherche d’occurrences existante : Plantae via le référentiel, `StillImage`, licences réutilisables, observation humaine ; la restriction de dataset de FR-003 vise les téléchargements, pas cette recherche.
- Les 20 médias sont une **cible exploitable**, pas une garantie : un catalogue pauvre arrête la voie rapide sans erreur.
- Le plafond actuel de 10 nouvelles observations par taxon (chemin de recherche et refresh) ne s’applique pas à la pagination propre de la voie rapide ; le Plan en précise la portée sans modifier sa valeur ni le comportement des usages existants.
- L’ensemble des espèces d’une demande est celui des **candidates à soumettre retenues au gel, après application de la garde FR-005**, avant l’envoi ; une espèce arrivée plus tard rejoint une demande ultérieure.
- [PLANT-72](https://linear.app/celestin-besson/issue/PLANT-72/systeme-de-queue) est lié dans Linear, sans relation bloquante ni commentaire. PLANT-66 exige un traitement en arrière-plan ; la file mutualisée reste une décision d’implémentation, hors de cette spec.

## Reporté au Plan

La spec fixe les résultats ; les modalités restent au Plan : mécanisme de coordination et fenêtre de regroupement des espèces, clé et cycle de vie de la demande, **partition technique du prédicat groupé et exploitation de `OVERSIZE` si les limites l’imposent**, persistance de l’état et reprise après redémarrage, ordonnanceur, quotas et temporisation GBIF, volume et rétention des archives, stockage et citation des DOI, forme exacte du prédicat groupé, et portée du plafond de 10 observations existant sans changement de comportement. Aucun changement de contrat HTTP, de SDK ni de mobile n’est attendu.

## Out of Scope

- Enrichissement des genres et des familles (décision Q5).
- Tout statut, badge, écran ou indicateur d’import côté utilisateur (décision Q3).
- File de messages mutualisée de PLANT-72.
- Modification des règles de sélection d’images, de visibilité des quiz ou du parcours de création.
- Changement de contrat d’API, de SDK ou de mobile.

## Corrections après l’essai GBIF (2026-12-18)

L’essai réel (lot `0006517-261214114630708`, cinq espèces) a importé zéro observation : GBIF écrit `DETECTED` là où le prédicat disait `PRESENT`. Décisions validées :

- **FR-020 — présence** : `DETECTED` et `PRESENT` sont une présence, dans le téléchargement et dans la recherche rapide. Le statut brut reçu est conservé, même inconnu du SDK, et chaque rejet est compté par motif et par espèce (`gbif_batch_species`, `taxon_observations_enrichment_fast_diagnostic`).
- **FR-021 — datasets** : plus de restriction au dataset iNaturalist ; toute occurrence `HUMAN_OBSERVATION` est acceptée. La provenance du dataset est conservée (identifiants `integer`). Les demandes déjà gelées sous l’ancien prédicat restent reconnues.
- **FR-022 — sous-espèces** : une sous-espèce CoL absente localement est créée par l’API du module `taxon` après confirmation de GBIF (clé, nom, rang, parent). L’observation porte la sous-espèce (`taxon_id`) et l’espèce (`species_taxon_id`). Un rattachement contradictoire ou non confirmé est rejeté et compté. L’opération est idempotente et sûre en concurrence.
- **FR-023 — traçabilité** : une demande est identifiée par `(trigger_type, source_id)` ; ses espèces visées et les lots qui les servent sont reliés (`…_request_species`, `…_request_batch`).
- **FR-024 — noms** : `TaxonObservationsEnrichment*` côté `observation`, `QuizTaxonsObservationsEnrichment*` côté `quiz`.
- La politique photo (CC0, BY, BY-NC, BY-SA, BY-NC-SA acceptées ; ND refusé sans repli ; photo sans licence ni auteur refusée pour les deux voies de l’enrichissement ; ARR et contradictions refusés définitivement) est inchangée.
