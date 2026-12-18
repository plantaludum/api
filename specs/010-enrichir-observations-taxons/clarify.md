# Clarify — Enrichir les taxons à la création d’un quiz (PLANT-66)

**Statut** : **arbitrages du lead intégrés dans [spec.md](spec.md) le 2026-12-14**, puis **écarts documentaires B-1/B-2 et précisions A-1 à A-5 réconciliés le même jour** (spec normative amendée, plan, recherche, modèle, contrat et validation alignés à la marge). Ce fichier reste la trace de l’analyse,
des preuves et des recommandations ; les recommandations non retenues sont signalées comme telles.
**Date** : 2026-12-14 · **Feature** : [spec.md](spec.md) · **Ticket** : [PLANT-66](https://linear.app/celestin-besson/issue/PLANT-66/telechargement-doccurrences-et-medias-pour-les-taxa-qui-nont-pas-peu)

## Décisions du lead (intégrées)

**Précision à la passation Tasks :** dans la trace historique ci-dessous, pour la demande GBIF, lire « toutes les espèces éligibles » comme « toutes les candidates à soumettre après le garde FR-005 au gel ». Le seuil FR-002 n’établit que la candidature. La formule historique « toujours le lot » ne signifie pas un nouveau téléchargement sous garde. [Spec amendée (C1 et U1)](spec.md#clarifications).

| Question | Décision |
|---|---|
| Q1 seuil | observations locales distinctes **avec au moins une image réutilisable**, **toutes sources**, **espèces seules** |
| Q2 cible | **1 000 configurable sur le compteur local après import** ; importer l’exploitable même sous la cible ; volumes source/importable/ajouts nets distincts |
| Q3 disponibilité | **parcours actuel**, **aucun statut ni indice d’import** |
| Q4 demandes | **demande mutualisée** entre plusieurs créations, prédicat groupé de **toutes les espèces éligibles** couvertes par les demandes coordonnées d’une même fenêtre, **partition technique seulement sous limite** (sans omission ni doublon, `OVERSIZE` interne pour une espèce seule indivisible), **dédoublonnage** et **coordination**, cible **par espèce**, **aucun quota par espèce imposé à GBIF** (remplace la recommandation A de ce brouillon) |
| Q5 rang | **espèces seules** ; genres et familles exclus (option C, différente de la recommandation A) |
| Voie rapide | espèce sous **20 médias** → jusqu’à **20 médias** par **GBIF Occurrence Search**, avant le lot, sans attente, meilleur effort, sans indicateur |

Conséquences dans la spec : FR-002, FR-003, FR-004, FR-005, FR-007 réécrits ; **FR-008** (voie rapide) et **FR-009**
(compteurs médias/observations distincts) ajoutés ; US1, US2 et US3, cas limites, SC-001 à SC-006 et Assumptions mis à
jour. Les sections §2 à §6 ci-dessous gardent l’analyse d’origine et les preuves.

**Sources consultées (lecture seule)** : `spec.md`, `checklists/requirements.md`, `.specify/memory/constitution.md`,
`.opencode/commands/speckit.clarify.md`, Linear PLANT-66 et PLANT-72 (aucun commentaire sur les deux),
`docs/ingestion.md`, `docs/enrichment.md`, le code `observation` / `taxon` / `quiz`, `server/src/main/resources/application.yml`,
la documentation GBIF (`techdocs.gbif.org`, OpenAPI occurrence, registre des datasets) et le SDK généré du dépôt.

**Périmètre de l’étape** : vérifier que Q1–Q3 du brouillon ont un effet observable et que leurs options tiennent les
contraintes du dépôt, ajouter les seules questions déterminantes manquantes, proposer une conception fonctionnelle.
Ces vérifications sont faites et les décisions du lead sont intégrées dans `spec.md` ; aucun code, aucune branche,
aucun commit, aucun téléchargement GBIF réel.

---

## 1. Faits de dépôt qui commandent les arbitrages

| # | Fait vérifié | Preuve |
|---|---|---|
| F1 | Le seuil du ticket se mesure avec `countByTaxonId` : `count(*) FROM observation WHERE taxon_id = :id OR species_taxon_id = :id`, **sans condition de média ni de dataset**. Méthode interne, aucun compteur exposé par l’API. | `observation/.../persistence/ObservationPersistenceAdapter.kt:61-68` ; `application/workflows/RefreshTaxonMediaUseCase.kt:57` |
| F2 | Le store **refuse** d’écrire une observation sans image affichable (`hasUsableMedia` = au moins une image dont la licence autorise la réutilisation). Tous les chemins d’écriture appliquent la règle : upsert, refresh, import DWCA (filtre licence à la lecture). | `ObservationPersistenceAdapter.kt:165-179` ; `ImportDwcaUseCase.kt:199-201` ; `Observation.kt:81` |
| F3 | « Réutilisable » = `STILL_IMAGE` et `license_type <> 'ALL_RIGHTS_RESERVED'` ; `UNKNOWN` compte donc comme réutilisable. Même règle en Kotlin (`License.allowsReuse`) et en SQL. | `License.kt:14` ; `ObservationPersistenceAdapter.kt:239-243` |
| F4 | L’ingestion configurée ne charge **qu’un dataset** : Pl@ntNet `7a3679ef-5582-4aaa-81f0-8c2545cafc81`. Aucun chargement iNaturalist n’existe aujourd’hui ; le dataset est mémorisé par observation (`dataset_id` → `gbif_observation_dataset`). | `server/src/main/resources/application.yml:76` ; `observation-7-gbif-dataset-dictionary` |
| F5 | L’API de téléchargement GBIF **n’a pas de paramètre de volume** : le prédicat sélectionne, l’archive contient tout ce qui correspond. Le compte préalable sert seulement de garde (`max-records`, 3 M) ; il n’est pas une cible. | `GbifDownloadAdapter.kt:122-150` ; `GbifDownloadUseCase.kt:31-43` |
| F6 | Le prédicat actuel est **mono-taxon** (`equals TAXON_KEY` sur un `rootTaxonKey` unique) et fixe le dataset, `MEDIA_TYPE=StillImage`, `OCCURRENCE_STATUS=PRESENT` et la liste de licences. Un prédicat multi-taxons est exprimable côté recherche (`taxonKey = listOf(...)`) mais exigerait de changer le port. | `GbifDownloadPort.kt` ; `GbifDownloadAdapter.kt:127-133` ; `GbifOccurrenceClientAdapter.kt:45` |
| F7 | Un quiz couvre **4 à 10 espèces** (`MIN_SPECIES`/`MAX_SPECIES`). Une création peut donc rendre éligibles jusqu’à 10 espèces. | `quiz/.../domain/Quiz.kt:14,20` |
| F8 | La recherche de taxons **ne rend que le rang `species`** : le référentiel contient aussi genres, familles et groupes non classés, mais la requête les exclut (`WHERE t.rank = 'species'`). Le formulaire ne peut donc pas sélectionner un genre ; seul un identifiant non-espèce transmis directement à l’API de création peut arriver. La création de quiz, elle, ne valide pas le rang. | `TaxonPersistenceAdapter.kt:244-274` ; `TaxonDtos.kt:15-19` ; `CreateQuizUseCase.kt:67-78` |
| F9 | `species_taxon_id` est l’**espèce** de l’occurrence, vide au-dessus du rang espèce. Le compteur F1 ne remonte donc pas les descendants d’un genre. | `docs/ingestion.md:117-120` ; `observation-5-col-taxon-id` |
| F10 | Il n’existe **aucune règle de disponibilité de quiz** : le domaine ne connaît que `visibility`, et le jeu ne lit aucune image. Les états `PENDING`/`UNAVAILABLE` existent seulement par espèce, sur le détail, et le remplissage à la lecture du **détail** est désactivé depuis REF-01 (le remplissage de la **recherche**, lui, reste actif). | `Quiz.kt` ; `ObservationDtos.kt:28-49` ; `application.yml:52-54,64-66` ; `docs/enrichment.md:142-146` |
| F11 | Le plafond de cache `max-observations-per-taxon: 10` ne s’applique qu’au chemin **recherche d’occurrences** (`RefreshTaxonMediaUseCase`). L’import DWCA n’a aucun plafond par taxon, seulement un `--limit` global. | `application.yml:45` ; `RefreshTaxonMediaUseCase.kt:94` ; `ImportDwcaUseCase.kt:50-90` |
| F12 | La garde anti-réessai est partagée et persistée : `taxon_media_refresh` (taxon, dernier essai, dernier résultat), 30 j pour un résultat normal, 1 h pour `FAILED`. | `common/enrichment/RefreshGuard.kt` ; `observation-2-media-refresh-state` ; `docs/enrichment.md:54-70` |
| F13 | Le seul ordonnanceur existant (`MediaFillScheduler`) est **en mémoire** : après redémarrage, les taxons en attente sont perdus. Aucun `@Scheduled` dans le dépôt. | `docs/enrichment.md:193-206,16` |
| F14 | Chaque téléchargement GBIF porte son propre **DOI** et doit être cité ; il exige un compte (`GBIF_USERNAME`/`GBIF_PASSWORD`). | `docs/ingestion.md:101-103,157-159` |
| F15 | PLANT-72 (système de queue) est en Backlog, sans commentaire ni relation bloquante. | Linear PLANT-72 |

---

## 2. Les trois arbitrages du brouillon

### Q1 — Quelles observations locales comptent pour le seuil ?

**Effet observable** : le jeu de taxons déclenchés à la création (US1.1, SC-001) et donc le nombre de téléchargements.
**Constat qui change la lecture** : avec F2, une observation locale stockée porte **toujours** au moins une image
réutilisable. A et B ne peuvent donc diverger que sur les lignes antérieures à la règle (une seule en dev, `id 201`,
`docs/enrichment.md:133-136`). **A ≈ B en pratique** ; le seul écart réellement observable est le **périmètre dataset**
(B vs C), pas la présence d’image.

| Option (texte du brouillon) | Effet mesuré sur la base actuelle | Contraintes |
|---|---|---|
| A — toutes, tous datasets | Équivaut à B (F2) ; réutilise `countByTaxonId` tel quel | Aucune rupture ; mais mesure un compteur interne qui ne dit rien de la couverture d’images si la règle F2 évolue |
| B — au moins une image réutilisable, tous datasets *(retenue)* | Même ensemble que A aujourd’hui ; coût = une requête de comptage avec le prédicat `REUSABLE_IMAGE` (déjà écrit) | Aucune rupture ; robuste si une future voie d’écriture stocke sans média |
| C — iNaturalist avec image réutilisable | **≈ 0 aujourd’hui** (F4 : le cache local est Pl@ntNet) → **tous** les taxons déclenchent ; après un premier import, seules les lignes iNaturalist comptent, donc un taxon déjà couvert par 500 images Pl@ntNet re-télécharge | Mesure la couverture de la *source cible*, pas celle de l’app |

**Recommandation (retenue : B)** : le choix porte explicitement sur le périmètre dataset, pas sur la présence d’image.
*Décision du lead : observations avec au moins une image réutilisable, **toutes sources** — voir FR-002 et Clarifications
de `spec.md`.* L’option C, écartée, aurait mesuré la couverture de la source cible au prix de re-téléchargements de
taxons déjà illustrés par Pl@ntNet.
**Point de vigilance** : la formulation « compteur existant » de A est exacte (F1) mais ce compteur n’est pas exposé.

---

### Q2 — Que signifie la cible par espèce, et que faire en cas de déficit ?

**Effet observable** : le nombre d’occurrences importées par espèce, la distinction « cible atteinte / partiel / vide »
(US2.3, SC-003) et la consommation du quota GBIF.
**Constat qui change la lecture** : la cible **ne peut pas être un paramètre du téléchargement** (F5). Le seul volume
pilotable est (a) le prédicat, (b) la décision de demander ou non, (c) ce qu’on importe de l’archive. « Au moins 1 000 »
est donc un **objectif de résultat**, pas une requête.

| Option | Ce que ça veut dire concrètement | Contraintes |
|---|---|---|
| A — viser ≥ volume configuré quand la source en a, importer l’exploitable sinon *(retenue)* | Un téléchargement par espèce, tout ce qui correspond ; en déficit, on importe et on **compte le déficit**. Aucune boucle : la garde F12 borne la relance | Compatible avec l’existant (F5, F12) ; ne promet pas 1 000 lignes utiles |
| B — ne demander que si le compte filtré estimé atteint la cible | Compte préalable (déjà présent, F5) puis refus ; **exclut les taxons rares** qui ont pourtant des images ; l’estimation ne prédit pas la taille après filtres d’import | Techniquement gratuit (le compte existe) mais contredit l’intention du ticket (« taxa qui n’ont pas / peu de média ») |
| C — mesurer la cible en **nouvelles** observations exploitables | Suit le gain net ; exige une politique d’arrêt quand la source est épuisée ou les licences incompatibles ; un taxon déjà à 900 lignes doit encore en gagner 1 000 | Aucune garantie atteignable ; double la cible pour un taxon déjà partiellement couvert |

**Sémantique retenue pour A** : trois volumes **distincts et affichés
séparément** — `sourceCount` (occurrences renvoyées par GBIF), `importableCount` (retenues après référentiel, date,
licence, dédoublonnage), `addedCount` (nouvelles lignes). « Cible atteinte » = le **compteur local retenu en Q1** atteint
la cible après import ; « partiel » = `addedCount > 0` et compteur < cible ; « vide » = `importableCount = 0` ; « échec »
= téléchargement ou import en erreur. Aucun filtre n’est assoupli en déficit.
**Contrainte à rappeler au plan** : le plafond de 10 observations par taxon (F11) ne s’applique pas au chemin DWCA ; la
cible de 1 000 n’est donc pas bloquée par construction, mais le commentaire « garder le cache petit » de
`application.yml` devra être révisé.

---

### Q3 — Quel état du quiz après confirmation, quand des images manquent ?

**Effet observable** : présence ou non d’un état d’attente visible côté mobile et contrat d’API.
**Constat** : aucune notion de quiz jouable/indisponible n’existe (F10). Les états `PENDING`/`UNAVAILABLE` existent par
espèce sur le détail, avec une mécanique de relecture (3 essais à 3 s), mais le remplissage à la lecture du détail est
désactivé depuis REF-01 (seul celui de la recherche reste actif). Les options ne sont donc pas symétriques : B réutilise
une mécanique existante mais éteinte sur ce chemin, C crée une règle neuve.

| Option | Effet | Contraintes |
|---|---|---|
| A — parcours et disponibilité inchangés *(retenue)* | Aucun changement de contrat, aucun SDK, aucun mobile ; les nouvelles images apparaissent à la lecture | Respecte F10 et le périmètre MVP ; ne rend pas l’attente visible |
| B — signaler « enrichissement en cours » sans bloquer | Ajoute un état lisible (par espèce ou par quiz) et un suivi des issues partielles/échecs | Mécanique existante réutilisable (F10) mais **désactivée** ; suppose de rouvrir le remplissage à la lecture ou d’exposer un état d’enrichissement → contrat + SDK + mobile |
| C — différer l’accès au jeu jusqu’à un minimum d’images | Introduit une règle de disponibilité neuve | Contredit « créer normalement » (US1) ; rend des quiz durablement injouables pour les taxons rares (F5, F8) ; nouveau champ de contrat |

**Recommandation (retenue : A)** : B est une amélioration ultérieure légitime (elle a déjà son vocabulaire) ; C est à écarter
tant que la source ne garantit aucun volume.

---

## 3. Questions déterminantes ajoutées

### Q4 — Une demande GBIF par espèce éligible, ou une seule demande groupée et mutualisée ?

**Question** : à la création, Plantaludum doit-il demander à GBIF **un téléchargement par espèce** sous le seuil, ou **une
seule demande** dont le prédicat couvre toutes les espèces éligibles ?
**Pourquoi c’est déterminant** : cela fixe le nombre de demandes GBIF (jusqu’à 10 par création, F7), le nombre de DOI à
conserver (F14), la granularité des échecs et la possibilité de dédoublonner deux créations rapprochées (US2.2). Le
ticket dit « pour chacun des taxons » ; le prédicat actuel est mono-taxon (F6), donc l’option groupée est un changement
de port.

| Option | Description | Conséquences |
|---|---|---|
| A | Un téléchargement par espèce éligible, prédicat mono-espèce | « ≥ 1 000 par espèce » reste vérifiable ; échec et reprise isolés par espèce ; coût : jusqu’à 10 demandes et 10 DOI par création |
| B | Un téléchargement groupé (liste de `TAXON_KEY`) par création | Une demande, un DOI, une archive ; mais un échec frappe toutes les espèces du lot, et deux créations rapprochées se recouvrent sans clé de dédoublonnage évidente |
| C *(retenue)* | Un téléchargement groupé **mutualisé entre plusieurs créations**, avec dédoublonnage des espèces et coordination du traitement | Moins de demandes et de DOI, cible évaluée par espèce sur le compteur local ; impose une clé de regroupement stable (ensemble d’espèces) et une politique de fusion d’archives |

**Recommandation (non retenue)** : **A**. *Décision du lead : mutualisation d’une demande GBIF entre plusieurs
créations, prédicat groupé de toutes les espèces éligibles (demandes coordonnées d’une même fenêtre, partition technique
seulement sous limite avec `OVERSIZE` interne), dédoublonnage et coordination, cible toujours par espèce,
sans quota par espèce imposé à GBIF — voir FR-003/FR-005 et Clarifications de `spec.md`. La cible par espèce est
désormais évaluée localement après import, pas comme un quota de la demande.*

---

### Q5 — Pour un taxon de rang supérieur (genre, famille), le seuil et la cible comptent-ils ses descendants ?

**Question** : quand le taxon retenu est un genre ou une famille, les observations de ses espèces comptent-elles pour
son seuil et sa cible ?
**Pourquoi c’est déterminant** : la correction de F8 change la lecture. Le formulaire **ne propose déjà que des espèces** ;
un genre ne peut arriver que par un appel direct à l’API, et la création ne valide pas le rang
(`CreateQuizUseCase.kt:67`). La question n’est donc pas « comment mesurer un genre » mais « que faire d’un identifiant
non-espèce ». Le laisser passer produirait un compteur (`taxon_id`/`species_taxon_id`, F9) qui ne remonte jamais les
espèces du genre : un import réussi, un seuil inatteignable, et une relance bornée par la garde.

| Option | Description | Conséquences |
|---|---|---|
| A | Compter le taxon **et tous ses descendants** | Cohérent avec ce que GBIF renvoie pour ce taxon, mais ouvre la mesure des rangs supérieurs et un ajout de contrat dans `taxon-api` ; ne concerne aucun parcours réel aujourd’hui |
| B | Garder le comptage exact actuel (`taxon_id` ou `species_taxon_id`) sans écarter les identifiants non-espèce | Un genre reste sous le seuil après import et **re-télécharge** à chaque création, sans jamais améliorer ses images |
| C | Réserver l’enrichissement aux taxons de rang espèce | Aligne la règle sur ce que le formulaire propose déjà ; un identifiant non-espèce est ignoré, sans erreur ni indicateur ; la résolution du rang existe déjà (`TaxonApi.resolveObservationTaxa`) |

**Recommandation (non retenue)** : **A**. *Décision du lead : **C**, espèces seules ; un genre ou une famille n’est
jamais enrichi, sans erreur ni indicateur — voir FR-002, US1.3 et Out of Scope de `spec.md`. La recherche ne rendant
déjà que des espèces, la règle ne change rien au parcours du formulaire.*

---

## 4. Conception fonctionnelle (intégrée à `spec.md`, modalités au Plan)

Couvre succès, échec et reprises ; volontairement au niveau comportement, sans choix d’implémentation.

**Déclenchement** — sur une création **enregistrée** uniquement (US1). Les espèces distinctes du quiz sont transmises au
contexte `observation` par un port publié. Aucun déclenchement pour un aperçu, une création rejetée ou une lecture.

**Sélection** — pour chaque **espèce** (jamais un genre ni une famille) : compteur local d’observations avec image
réutilisable, tous datasets ; éligible au lot si **strictement** inférieur au seuil (100). L’espèce est ensuite filtrée
par la garde (F12) : jamais tentée, ou dernier essai hors délai (30 j ; 1 h après échec). Le compteur de **médias** est
distinct et commande la voie rapide (moins de 20 médias).

**Dédoublonnage et coordination** — les espèces éligibles de plusieurs créations sont regroupées : une même demande GBIF
sert plusieurs créations, une espèce n’apparaît qu’une fois et n’est pas redemandée tant qu’une demande la couvrant est en
cours ou récente (US2.2). Une espèce arrivée après l’envoi rejoint une demande ultérieure.

**Téléchargement** — prédicat groupé : dataset iNaturalist, `checklistKey` Catalogue de la vie, **`in` sur `TAXON_KEY`**
avec toutes les espèces éligibles au moment de l’envoi, règne Plantae, `MEDIA_TYPE = StillImage`,
`OCCURRENCE_STATUS = PRESENT`, licences réutilisables existantes (F3). Une **partition technique** en groupes disjoints
n’est admise que si les limites GBIF ou le plafond local l’imposent : aucun groupe n’omet ni ne duplique une espèce, une
espèce seule indivisible reste en **`OVERSIZE` interne** observable, sans boucle automatique ni impact sur la voie rapide,
et aucune espèce omise n’est présentée comme importée. Aucun quota par espèce n’est demandé à GBIF
(F5) ; la cible de 1 000 est évaluée localement après import. La demande, son statut, son DOI et ses compteurs sont
conservés (F14).

**Voie rapide** — pour une espèce sous 20 médias réutilisables, GBIF Occurrence Search ramène jusqu’à 20 médias, en
arrière-plan, avant ou pendant le lot, sans attente dans la création (FR-008). Mêmes règles de source que la recherche
existante (Plantae, `StillImage`, licences réutilisables, observation humaine). Meilleur effort : arrêt à la cible ou à
l’épuisement de la source, sans erreur visible, sans boucle, sans indicateur. Les compteurs médias/observations restent
distincts (FR-009).

**Ingestion** — l’archive passe par le chemin DWCA existant, borné à ce téléchargement : mêmes filtres qu’aujourd’hui
(référentiel, date exploitable, licence, image fixe), upsert idempotent sur l’identité GBIF, conservation des
identifiants d’observation épinglés. Les médias importés deviennent candidats des parcours de lecture existants (US2.5).

**Issues par espèce** (vocabulaire partagé `RefreshOutcome`, plus `targetReached` et les trois volumes) :

| Issue | Condition | Suite |
|---|---|---|
| Cible atteinte | compteur local d’observations ≥ cible après import | rien ; l’espèce sort du seuil |
| Partiel | `addedCount > 0` et compteur < cible | déficit enregistré, pas de nouvel essai avant la garde |
| Source vide | `importableCount = 0` | `NOTHING_AT_SOURCE`, retry après le délai normal |
| Échec | demande, attente, téléchargement ou import en erreur | `FAILED`, retry après 1 h ; le circuit breaker existant protège GBIF |
| Ignoré | garde récente, demande déjà en cours, espèce non éligible | aucun appel réseau |

**Garanties** — la création renvoie son résultat habituel sans attendre GBIF (SC-002) ; un échec de téléchargement
n’annule pas le quiz et n’affecte pas les autres espèces ; aucune exception ne remonte au chemin de création ; aucun
statut ni indice d’import n’est exposé (Q3).

**Reprises** — l’état du job est persisté (espèce, demande, statut, compteurs, dernier essai), pas seulement en mémoire
(F13) : après redémarrage, une demande `SUCCEEDED` non importée est importée, une demande en cours est reprise par son
statut, un `FAILED` attend la garde. L’import étant idempotent, rejouer ne duplique rien — y compris quand la voie rapide
a déjà écrit certaines occurrences du lot.

**Observabilité** — compteurs par issue, espèces ciblées, demandes émises, lignes importées, médias, déficits ; journal
par espèce ; commande d’état en lecture seule (même famille que `./enrich status`).

**Hors périmètre de cette conception** : la file mutualisée de PLANT-72 (non bloquante, F15) ; genres et familles (Q5) ;
tout changement de contrat HTTP, SDK ou mobile (Q3).

---

## 5. Matrice d’effet observable

| Question | Ce qui change selon la réponse | Cas d’acceptation impacté | Décision retenue |
|---|---|---|---|
| Q1 | Ensemble des espèces déclenchées (US1.1), nombre de demandes | SC-001 | image réutilisable, toutes sources |
| Q2 | Volumes importés, distinction atteint/partiel/vide | US2.3, SC-003 | cible locale après import |
| Q3 | Contrat et écrans (aucun / état d’attente / blocage) | US1.4, US3.4, SC-002 | parcours inchangé |
| Q4 | Nombre de demandes et de DOI, granularité des échecs | US2.1, US2.2, SC-004 | demande mutualisée |
| Q5 | Traitement d’un identifiant non-espèce, risque de boucle | US1.3, SC-001 | espèces seules |
| Voie rapide | Délai de première image visible, volume de médias | US3.1–5, SC-005 | 20 médias, meilleur effort |

Aucune question ne porte sur une méthode d’implémentation, une comparaison de stack ou un découpage de tâches : ces
points restent au plan (voir §6).

---

## 6. Renvoyé au plan (hors Clarify)

- Forme exacte du déclenchement inter-contextes (consommateur de `QuizCreatedEvent` côté `observation` vs appel de port
  depuis `quiz`) et respect des frontières Maven.
- Vérification du rang espèce à partir des identifiants reçus (`TaxonApi.resolveObservationTaxa`) pour écarter un
  identifiant non-espèce sans erreur (Q5).
- Clé de mutualisation de la demande : ensemble trié des espèces éligibles, fenêtre de regroupement, jointure d’une
  espèce arrivée après l’envoi (FR-003, FR-005), forme exacte du prédicat `in` (réserve de forme documentée ci-dessus).
- Persistance du job (nouvelle table ou extension de `taxon_media_refresh`), migration Liquibase et rollback.
- Ordonnanceur : réutiliser `MediaFillScheduler` ou un exécuteur dédié, avec état persistant (F13).
- Voie rapide : pagination (300 par page, offset plafonné à 100 000), levée ou adaptation du plafond de 10 observations
  par taxon (F11), coordination avec le lot pour éviter les doublons, cadence d’appel.
- Politique de conservation des archives et des DOI ; purge après import.
- Révision du commentaire et de la valeur de `max-observations-per-taxon` (F11) si la cible de 1 000 s’applique.
- Quotas GBIF par compte (concurrence, cadence) : à chiffrer avant implémentation.

---

## 7. Décisions obtenues du lead (intégrées dans `spec.md`)

1. **Q1** — seuil **100 configurable**, compté sur les **observations locales avec au moins une image réutilisable,
   toutes sources**, **espèces seules**.
2. **Q2** — cible **1 000 configurable** évaluée sur le **compteur local après import** ; importer tout l’exploitable
   même sous la cible ; volumes `sourceCount` / `importableCount` / `addedCount` puis `deficit` distincts.
3. **Q3** — **parcours actuel inchangé**, **aucun statut ni indice d’import** côté utilisateur.
4. **Q4** — **demande GBIF mutualisée** entre plusieurs créations, prédicat groupé de **toutes les espèces éligibles**
   couvertes par les demandes coordonnées d’une même fenêtre, dataset iNaturalist et `StillImage`, **partition technique
   seulement sous limite** avec `OVERSIZE` interne, **dédoublonnage** et **coordination**, cible **par espèce**, **aucun
   quota par espèce imposé à GBIF**.
5. **Q5** — **espèces seules** ; un identifiant de genre ou de famille, qui ne peut venir que d’un appel direct à l’API,
   est ignoré sans erreur. *Ajout de cette passe : la recherche ne rend déjà que des espèces (F8 corrigé).*
6. **Voie rapide** — espèce sous **20 médias** → jusqu’à **20 médias** via **GBIF Occurrence Search**, en arrière-plan,
   avant ou pendant le lot ; meilleur effort, sans indicateur, sans garantie de disponibilité immédiate.

Précision issue de la correction de F8, **corrigée le 2026-12-14** : les deux conditions sont **indépendantes**. Au seuil par
défaut, moins de 20 médias implique moins de 20 observations illustrées, donc un compte sous le seuil de 100 : la voie
rapide accompagne alors le lot si ses critères sont réunis. Avec un seuil inférieur à 20, la voie rapide peut s’exécuter
seule : au seuil 10, **12 observations / 12 médias** ne déclenchent aucun lot. L’exemple de lot seul cohérent est
**30 observations / 30 médias** ; l’ancien exemple 99/30 est retiré, car il n’est pas réalisable avec une observation
illustrée par au moins une image et l’identité média par occurrence.

Aucune question ne reste ouverte : la spec amendée le 2026-12-14 est réconciliée avec le plan et les autres artefacts ; les modalités listées en §6 restent au Plan.
