# Checklist qualité des exigences API: Enrichir les taxons à la création d’un quiz

**Purpose**: Revue de qualité des exigences API de PLANT-66 (complétude, clarté, cohérence, couverture, mesurabilité) et contrôle de non-contradiction entre la spec, le plan, le contrat GBIF et le modèle de données. Ce n’est pas une checklist de tests d’implémentation.
**Created**: 2026-12-14
**Feature**: [spec.md](../spec.md) · [plan.md](../plan.md) · [contrat GBIF](../contracts/gbif.md) · [modèle de données](../data-model.md) · [quickstart](../quickstart.md)
**Focus**: exigences API, décisions validées Q1–Q5 et voie rapide, cas critiques de reprise et de concurrence.
**Profondeur / audience**: Standard, relecteur PR avant `/speckit.tasks`.

**Note**: Cette checklist est générée par `/speckit.checklist` à partir du contexte de la feature.
**Review Ownership**: Cette checklist est un artefact de revue des exigences détenu par le relecteur. Marquer un item `[x]` uniquement lorsque le relecteur juge le critère de qualité satisfait.
**Marker Semantics**: `[x]` signifie que le critère de qualité des exigences a été revu et satisfait. Cela ne signifie pas que l’implémentation est terminée.

## Décisions validées et périmètre

- [x] CHK001 - Traçabilité : Q1 → FR-002/SC-001 ; Q2 → FR-004/SC-003 ; Q3 → FR-007/SC-002 ; Q4 → FR-003/005, SC-001 (couverture) et SC-004 (filtres) ; Q5 → FR-002/SC-001 ; rapide → FR-008/009, SC-005/006. Le [plan §Résumé](../plan.md) et le [contrat §Lot/§Rapide](../contracts/gbif.md) appliquent ces décisions.
- [x] CHK002 - Espèces seules : [spec US1.3, FR-002 et Q5](../spec.md) ignore le genre, même transmis directement ; [modèle §De la création à l’éligibilité](../data-model.md) résout le rang avant O/M, donc avant seuil, cible, lot ou rapide. [Recherche §Population](../research.md) vérifie que `map[id] == id` écarte aussi le descendant sélectionné.
- [x] CHK003 - [FR-002/003](../spec.md) et [modèle §De la création à l’éligibilité](../data-model.md) : O tous datasets ; [contrat §Lot/§Rapide](../contracts/gbif.md) : iNaturalist uniquement pour le lot, aucun `datasetKey` en Search.
- [x] CHK004 - [FR-008, US3.1/4](../spec.md) : cible locale totale 20, meilleur effort et invisible ; [modèle §Voie rapide](../data-model.md) précise `max(0,20−M)` et fin sans boucle.
- [x] CHK005 - [Spec §Out of Scope](../spec.md), [plan §Constitution Check/§Carte](../plan.md) et [contrat §Introduction](../contracts/gbif.md) : aucun genre/famille enrichi, contrat backend interne uniquement, pas de file PLANT-72 ni de changement HTTP/SDK/mobile.

## Déclenchement et deux voies

- [x] CHK006 - [FR-001/US1.5](../spec.md) excluent abandon, rejet, aperçu et consultation ; [quickstart §Création](../quickstart.md) ajoute seed. Le [modèle §Propriété/§Éligibilité](../data-model.md) fixe le point `QuizCreatedEvent`, la sélection distincte et un seul gagnant par réception ; les seeders quiz actuels insèrent directement (`EditorialQuizzesSeeder.kt:117`, `DemoQuizzesSeeder.kt:126`).
- [x] CHK007 - [Modèle §Éligibilité, 1–2](../data-model.md) : même datasource, transaction unique, erreur traduite après rollback ; la panne du stockage local fait échouer la sauvegarde, le worker ne voit que le commit.
- [x] CHK008 - [Plan §Carte](../plan.md) : signature `TaxonObservationsEnrichmentApi` interne, commande ID + sélection, ACK ID seul ; [modèle §Propriété/§Éligibilité](../data-model.md) : clés distinctes, ACK durable, aucun FK ni accès SQL inter-contexte.
- [x] CHK009 - [Modèle §Voie rapide](../data-model.md) : circuit ouvert sans effet dans les deux sens ; [quickstart §Recherche](../quickstart.md) inverse les barrières pour prouver que Search et lot progressent indépendamment. FR-008/US3.4 ne lient ni leur succès ni leur disponibilité.

## Seuils, compteurs et indépendance

- [x] CHK010 - [FR-002](../spec.md) et [modèle §Éligibilité, 2–4](../data-model.md) : O distinct, réutilisable, tous datasets, espèces seules, `< seuil` ; exact/parent sans double comptage.
- [x] CHK011 - [FR-004/009](../spec.md) et [plan §Contexte](../plan.md) : compteur local O par espèce après import, cible indépendante 1 000, figée pour la reprise.
- [x] CHK012 - [FR-009 et Edge Cases](../spec.md) séparent O/M ; [modèle §Éligibilité, 3](../data-model.md) les calcule par observation et par paire ID d’observation/URL.
- [x] CHK013 - [Modèle §Éligibilité, 3](../data-model.md) et [quickstart §Couverture](../quickstart.md) font compter la même URL une fois dans une occurrence, séparément dans deux occurrences ; fixture 1/3 pour trois URLs propres.
- [x] CHK014 - [FR-002/004/008/009](../spec.md) fixent trois grandeurs distinctes ; [quickstart §Couverture](../quickstart.md) exerce les voies seules ou ensemble et une cible d’O inférieure au seuil.
- [x] CHK015 - [FR-002/004](../spec.md) et [plan §Contexte](../plan.md) : 100/1 000, entiers strictement positifs, zéro/négatif refusés au démarrage, ni plancher de 20 ni ordre requis. [Quickstart §Couverture](../quickstart.md) vérifie le cas cible < seuil.
- [x] CHK016 - [Spec §Edge Cases et Clarifications](../spec.md) : lot seul 30/30, rapide seule 12/12 au seuil 10 ; implication limitée au seuil par défaut et à l’évaluation initiale selon [recherche §Population](../research.md).
- [x] CHK017 - [Spec §Assumptions](../spec.md), [modèle §Voie rapide](../data-model.md), [quickstart §Recherche](../quickstart.md) : plafond 10 et pagination historique conservés ; la fixture 20 photos sur 20 observations et le gain après la troisième page vérifient le chemin indépendant.

## Sélection et contrat GBIF

- [x] CHK018 - [FR-003/Q4](../spec.md), [contrat §Lot](../contracts/gbif.md) et [modèle §Mutualisation](../data-model.md) : set trié unique Plantae au gel, iNaturalist, `StillImage`, un ou plusieurs groupes coordonnés, aucune cible envoyée.
- [x] CHK019 - L’arbre [contrat §Lot](../contracts/gbif.md) utilise `values` et le checklist aux deux niveaux. [Recherche §Prédicat](../research.md) explique l’écart d’exemple et cite le constructeur GBIF ; revérifié dans le SDK `7fddbbf` (`InPredicate.kt:49,55`, `PredicateDownloadRequest.kt:72`). Preuve de forme documentaire, pas d’appel réseau d’écriture.
- [x] CHK020 - [Modèle §Mutualisation](../data-model.md) : gel atomique = instant logique d’envoi, corps immuable ; nouvelle espèce au prochain lot, espèce déjà active seulement rattachée. [Quickstart §Couverture](../quickstart.md) teste {B,D} après le premier gel.
- [x] CHK021 - [FR-003](../spec.md), [modèle §Mutualisation](../data-model.md), [contrat §Lot](../contracts/gbif.md) : partition déterministe sous limite seulement, sans doublon/omission/troncature, singleton `OVERSIZE` interne sans boucle ni effet Search.
- [x] CHK022 - [Contrat §Lot](../contracts/gbif.md) : `limit=0`, paramètres répétés, ≤50, 414 réduit la taille, 400 isolé avant POST ; 404 confirmé → `TAXON_NOT_FOUND`, 200 valide sans occurrence → `EMPTY`, invalidité → `INVALID_FILTER`, panne → diagnostic seul. `OVERSIZE` relève du [modèle §Mutualisation](../data-model.md) et ne découle pas d’une subdivision GET.
- [x] CHK023 - [Contrat §request/status](../contracts/gbif.md) et [modèle §Mutualisation/§Archive](../data-model.md) : 201 clé non vide, attente, terminal distant, flux même clé, DOI tardif relu, aucune relance automatique du POST.

## Ingestion, licences, attribution et doublons

- [x] CHK024 - [FR-006](../spec.md), [modèle §Archive](../data-model.md) : identité source/dataset, date, URL, photo et licence, `rightsHolder` puis `creator`, `recordedBy` ; concorde avec le mapping actuel `ImportDwcaUseCase.kt:116–138`.
- [x] CHK025 - [Recherche §Réutilisation](../research.md) explicite trois portées : compteur historique accepte `UNKNOWN` (`License.kt:14`), DWCA `ACCEPTED_LICENSES` exclut `UNKNOWN` et garde SA (`ImportDwcaUseCase.kt:199–200`), [POST](../contracts/gbif.md) filtre trois licences. FR-006 ne les confond pas.
- [x] CHK026 - [Modèle §Archive](../data-model.md) : staging dédoublonné globalement avant blocs, upsert `gbif_id` sous contrainte, URL unique par occurrence ; [quickstart §Lot](../quickstart.md) fournit le doublon à cheval sur blocs et le rejeu.
- [x] CHK027 - [US2.5/FR-006/007 et hypothèses](../spec.md) limitent l’effet aux candidates ; [modèle §Archive](../data-model.md) préserve l’ID et les épingles et ne change ni limites ni tri ; [quickstart](../quickstart.md) distingue candidates et première image rendue.

## Durabilité, concurrence, reprise et crash

- [x] CHK028 - [Modèle §Propriété/§Éligibilité/§Archive](../data-model.md) : PK outbox/réception, ACK du rejeu, unicité membre actif et transitions propres à chaque voie ; clé distante unique, fusion et curseur atomiques, membres clos non rejoués.
- [x] CHK029 - [Modèle §Propriété](../data-model.md) : `SKIP LOCKED`, expiration 60 s, renouvellement 20 s, jeton et validité sous verrou, rollback, ordre clés d’espèces ; [quickstart §Couverture](../quickstart.md) exige deux connexions et le réveil tardif.
- [x] CHK030 - [Modèle §Éligibilité, 4](../data-model.md) : 30 j et 1 h, nouvelle création requise, aucun `taxon_media_refresh` ; [quickstart §Couverture](../quickstart.md) teste les limites temporelles et la non-remise en file.
- [x] CHK031 - [Quickstart §Lot](../quickstart.md) énumère les cinq fenêtres ; [modèle §Mutualisation/§Archive](../data-model.md) impose rapprochement sur soumission incertaine, même clé si connue, reprise au curseur du dernier commit.
- [x] CHK032 - [Modèle §Mutualisation](../data-model.md) et [contrat §request/status](../contracts/gbif.md) : historique authentifié et critères stricts, seul un match vérifié rattache la clé, zéro/multiple ou absence dans l’historique laisse le renvoi ambigu bloqué par défaut, intervention opérateur documentée avec preuve positive suffisante, aucune libération TTL ni réarmement aveugle ; [quickstart §Lot](../quickstart.md) teste 0/1/2 et l’absence de second POST.
- [x] CHK033 - [Modèle §Mutualisation/§Archive](../data-model.md) : cause commune circonscrite aux membres non clos, rollback de bloc seul pour erreur locale, poursuite des autres, compteurs commités conservés sans succès implicite ; [quickstart §Lot](../quickstart.md) injecte panne au deuxième bloc.

## Quotas, configuration et exploitation

- [x] CHK034 - [Recherche §Limites](../research.md) et [modèle §Mutualisation](../data-model.md) distinguent seuil 100 000 paramètres, garde locale 3 M, une demande par compte, retour en attente sur 420/429 explicite et minima `Retry-After` ; [quickstart §Lot](../quickstart.md) teste nombre de POST et échéances.
- [x] CHK035 - [Quickstart §Couverture](../quickstart.md) : seuil 100 et cas O=101 non pris, seuil 10 avec 12/12, 101/25 avec O=30 encore admissible et cible mesurée après import, zéro/négatif invalides indépendamment. [Plan §Contexte](../plan.md) fixe les défauts.
- [x] CHK036 - [Modèle §Archive/§Déploiement](../data-model.md) : ZIP supprimé après succès, orphelins sans bail 24 h, échecs 7 j, lien membres–clé–DOI conservé après purge ; §Mutualisation fixe les issues opérateur sur preuve positive suffisante (clé vérifiée ou décision documentée), jamais une simple absence dans les résultats.

## Contrats, architecture, invisibilité et traçabilité

- [x] CHK037 - [Quickstart §Création](../quickstart.md) : `201` et corps habituel avant GBIF, comparaison opération/réponses/schémas OpenAPI contre témoin et SDK, aucun diff mobile. Chaîne mobile confirmée sur `CreateQuizViewModel.kt:80` et `DefaultQuizCreateRepository.kt:35`.
- [x] CHK038 - [Plan §Carte/§Ordonnancement](../plan.md) : port publié et registre au bord, pilotes entrants, stockage par contexte, workers web prêts hors CLI ; [quickstart §Création](../quickstart.md) exige ArchUnit et zéro bail CLI.
- [x] CHK039 - Les noms canoniques viennent de [spec §Key Entities](../spec.md) ; définitions opérationnelles dans [modèle §Archive/§Mutualisation](../data-model.md) (y compris `OVERSIZE` hors import). [Quickstart §Lot](../quickstart.md) confirme absence de confusion entre `EMPTY`, O local satisfait et `REACHED`.
- [x] CHK040 - [Quickstart](../quickstart.md) : SC-001/002 → seuil/rang/rejet et panne avec `201` ; SC-003/004 → multi-espèces, 32/1000, reprise et candidates ; SC-005/006 → 12→20, source épuisée, 1/3 et URL partagée. [Tâches §Traçabilité](../tasks.md) indique les suites à exécuter.

## Constats de vérification (génération) — réconciliés le 2026-12-14

- **B-1 — Contradiction normative (résolue)** : le constat initial opposait `spec.md:63` (« la voie rapide accompagne donc toujours le lot », exemple 99/30) et l’ancienne précision de `clarify.md` §7 (« ne se déclenche jamais sans le lot ») aux conditions indépendantes du plan et de la recherche. La spec est désormais normative : `spec.md:63` énonce l’indépendance, limite « toujours le lot » au seuil par défaut, remplace l’exemple par **30/30** et fixe **12/12 au seuil 10** en voie rapide seule ; `spec.md:114` enregistre la correction. La trace est alignée (`clarify.md:283-288`), ainsi que `plan.md:34`, `research.md:17` et le jeu d’acceptation (`quickstart.md:31-32,34`). **Vérification : lecture croisée documentaire ; aucun runtime exécuté.**
- **B-2 — Écart de cohérence (résolu)** : `spec.md:76` (FR-003) autorise désormais explicitement une **partition technique** seulement sous limite, sans omission ni doublon, avec `OVERSIZE` interne pour une espèce seule indivisible, sans boucle ni impact sur la voie rapide ; la spec précise qu’aucune espèce omise n’est présentée comme importée. Les artefacts sont alignés : `data-model.md:35` (partition, `OVERSIZE` observable), `contracts/gbif.md:25` (couverture coordonnée et partition), `plan.md:10,51`, `research.md:29`, `clarify.md:14,142-143,189-191`, `quickstart.md:37,50`. **Vérification : lecture croisée documentaire ; aucun POST GBIF exécuté.**
- **A-1 — Identité d’un média (résolue)** : l’identité retenue est le couple **(occurrence source, URL)**, appliqué par le modèle existant : même URL répétée dans une occurrence = un média ; URL identique dans deux occurrences = un média pour chacune, sauf connaissance contraire prouvée du store. Aligné dans `spec.md:62,82`, `data-model.md:21`, `quickstart.md:26` et SC-006 (`spec.md:102`).
- **A-2 — Résultat d’import vide vs cible satisfaite ailleurs (résolue)** : `spec.md:61,99` distinguent désormais le résultat d’import vide de la satisfaction du compteur local par un autre flux ; `data-model.md:56-57` réserve `REACHED` à un import avec au moins une ligne importable et déficit nul, et maintient `EMPTY` même si la voie rapide ou un import antérieur a déjà satisfait la cible. Vérifié aussi dans `quickstart.md:53`.
- **A-3 — Licences (résolue)** : le filtre `LICENSE` du POST reste borné aux **trois licences configurées** et ne fait que réduire la demande source ; l’acceptation effective reste la validation média/occurrence existante à l’import (`ACCEPTED_LICENSES`, SA comprises), sans élargir la demande ni restreindre l’acceptation. Aligné dans `spec.md:79`, `data-model.md:44`, `contracts/gbif.md:25`, `research.md:19`, `quickstart.md:53`.
- **A-4 — Validation de configuration (résolue)** : `spec.md:75,77` fixent des propriétés **indépendantes**, **entières strictement positives**, zéro et négatif refusés au démarrage, **sans plancher 20** ; aligné avec `plan.md:18` et `quickstart.md:36`.
- **A-5 — Vocabulaire des volumes (résolue)** : `spec.md:88,109` fixent les termes canoniques `sourceCount`, `importableCount`, `addedCount`, `deficit`, cohérents avec `data-model.md:50-58` et avec CHK039.
- **C-1 — Précision C1 du lead (résolue, 2026-12-14)** : FR-002 détecte les **candidates** par le seul couple `O < seuil` et rang espèce ; FR-003 couvre les **candidates réellement à soumettre** après la garde FR-005 (demande active ou récente selon le résultat et sa fenêtre : 30 j après succès, partiel ou vide ; 1 h après échec certain) ; une espèce déjà couverte n’est pas redemandée et reste rattachée à sa demande. Aligné dans `spec.md` (FR-002/003/005, entités, SC-001, Clarifications), `contracts/gbif.md:25`, `data-model.md:22,34`, `tasks.md` (T016, T019) et `quickstart.md:39`. La voie rapide reste indépendante ; le dédoublonnage est approuvé. **Vérification : lecture croisée documentaire ; aucun runtime exécuté.**
- **U-1 — Soumission incertaine fail-closed (résolue, 2026-12-14)** : l’absence dans les résultats ou l’historique GBIF ne prouve jamais l’absence de demande ; par défaut le renvoi ambigu reste bloqué faute de preuve positive suffisante, sans second POST ni réarmement aveugle, avec intervention opérateur documentée et tracée. Aligné dans `spec.md` (Clarifications), `contracts/gbif.md:31`, `data-model.md:37`, `tasks.md` (T016, T020, T030) et `quickstart.md:51`. **Vérification : lecture croisée documentaire ; aucun POST GBIF exécuté.**

## Contrôles effectués et portée

- **Contrôlés par lecture croisée documentaire** : cohérence spec ↔ plan ↔ recherche ↔ modèle de données ↔ contrat GBIF ↔ validation ; présence et alignement des décisions Q1–Q5 et voie rapide ; couverture des cas B-1, B-2, A-1 à A-5, C-1 et U-1 ; traçabilité de chaque item CHK vers au moins un artefact. Dernière passe du 2026-12-14 : précision C1 (candidates FR-002, candidates à soumettre FR-003 après garde FR-005) et U-1 (soumission incertaine fail-closed) reportées dans la spec, le contrat, le modèle, les tâches et la validation.
- **Non exécutés** : aucun test, build Maven, runtime Spring, migration Liquibase, téléchargement ou POST GBIF réel, ni écriture Linear. Les contrôles ci-dessus ne constituent pas une validation d’implémentation.
- **Relecture Tasks (2026-12-14)** : 40/40 critères documentaires satisfaits, avec preuve par item ci-dessus. Les formulations vérifiées sont reprises sous forme de constats. Aucun marqueur ne vaut exécution d’un test ; la validation d’implémentation est listée dans [tasks.md](../tasks.md).

## Notes

- Marquer les items `[x]` uniquement après revue confirmant que le critère de qualité des exigences est satisfait.
- Laisser les items non cochés lorsqu’ils demandent encore une clarification, une correction ou l’évaluation du relecteur.
- `/speckit.implement` lit l’état des cases comme une porte et ne doit pas modifier les marqueurs.
- `checklists/requirements.md` a un cycle de vie distinct maintenu par `/speckit.specify` et `/speckit.clarify` ; il n’est pas modifié par cette checklist personnalisée.
- B-1/B-2 et A-1 à A-5 restent tracés comme historique de la réconciliation. La relecture Tasks confirme les preuves documentaires, sans retoucher les sources normatives.
- Aucun code, aucune branche, aucun commit, aucun test, aucun téléchargement ou POST GBIF réel et aucune modification Linear n’ont été effectués ; seuls les documents de la feature API ont été modifiés.
