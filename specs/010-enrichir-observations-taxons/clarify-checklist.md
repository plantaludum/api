# Autocontrôle Clarify — PLANT-66

**Objet** : contrôler l’intégration des décisions du lead dans [spec.md](spec.md) et la tenue du brouillon
[clarify.md](clarify.md) contre les règles Spec Kit locales (`.opencode/commands/speckit.clarify.md`), la constitution
du dépôt et le périmètre demandé.
**Date** : 2026-12-14 · **Statut** : Clarify terminé, spec prête pour `/speckit.plan`.

## Règles de la commande Clarify

- [x] Maximum de 5 questions au total : **5** (Q1–Q3 du brouillon + Q4–Q5 ajoutées).
- [x] Chaque question est répondue par une sélection courte (2 à 5 options exclusives) ; aucune question ouverte.
- [x] Une seule ambiguïté par question ; Q4 (demande GBIF) et Q5 (rang) sont distinctes.
- [x] Les options sont mutuellement exclusives : A/B/C décrivent des comportements incompatibles.
- [x] Aucune question ne porte sur une méthode d’implémentation, une comparaison de stack ou un découpage de tâches.
- [x] Une recommandation est formulée par question, avec sa raison en une phrase.
- [x] Les recommandations non retenues sont marquées comme telles dans `clarify.md`.
- [x] La section `## Clarifications` de `spec.md` consigne les décisions du lead et les capacités GBIF vérifiées.
- [x] Aucune décision du lead n’est laissée ouverte ; aucune recommandation n’est présentée comme acquise.

## Effet observable des décisions

- [x] Q1 : ensemble des espèces déclenchées, nombre de demandes (US1.1–2, SC-001).
- [x] Q2 : volumes importés et distinction atteint/partiel/vide (US2.3, SC-003).
- [x] Q3 : contrat et écrans (US1.4–5, US3.4, SC-002).
- [x] Q4 : prédicat groupé, dédoublonnage, DOI et granularité des échecs (US2.1–2, SC-004).
- [x] Q5 : identifiant non-espèce ignoré, pas de boucle (US1.3, SC-001).
- [x] Voie rapide : délai de première image visible, volume de médias (US3.1–5, SC-005, SC-006).

## Tenue des contraintes par option retenue

- [x] Aucun sujet hors MVP (classement, gamification, amis, partage) — constitution VI.
- [x] Aucun changement de contrat HTTP, SDK ou mobile : Q3 = parcours actuel (FR-007), l’out of scope le confirme.
- [x] Aucune dépendance d’implémentation entre contextes : le déclencheur inter-contextes reste au plan.
- [x] Téléchargements GBIF authentifiés, avec clé et DOI (F14) ; aucun téléchargement réel effectué.
- [x] Règle « observation stockée = au moins une image réutilisable » (F2/F3) respectée, et son effet sur le
      déclenchement de la voie rapide est documenté.
- [x] PLANT-72 reste non bloquante (F15) ; la reprise repose sur un état de job persisté, pas sur la file mutualisée.
- [x] Aucun quota par espèce n’est présenté comme une capacité GBIF : la cible est locale (F5).

## Vérifications factuelles de cette passe

- [x] **F8 corrigé** : la recherche de taxons ne rend que le rang `species` (`TaxonPersistenceAdapter.kt:244,274` ;
      `TaxonDtos.kt:15-19`). La création de quiz ne valide pas le rang (`CreateQuizUseCase.kt:67`), d’où la règle
      « identifiant non-espèce ignoré » plutôt qu’un comptage de descendants.
- [x] **Cas limite corrigé** : une espèce à moins de 20 médias a moins de 20 observations (F2), donc la voie rapide
      accompagne toujours le lot ; l’exemple impossible « 150 observations et 10 médias » est supprimé.
- [x] **FR-003 précisé** : le règne Plantae est assuré par les identifiants d’espèces retenus, aucun prédicat de règne
      supplémentaire n’est supposé.
- [x] **GBIF `in`** : `in` accepte plusieurs valeurs et plusieurs taxonomies via `checklistKey` ; la forme exacte
      (`value` tableau vs `values`) reste une réserve de forme documentée, à trancher au plan.
- [x] **Recherche GBIF** : `mediaType` répétable, `StillImage` accepté, `taxonKey`/`datasetKey`/`license` multi-valués,
      `limit` plafonné à 300, `offset` à 100 000 (`SearchingOccurrencesApi.kt:2388,2453-2454,2548`).
- [x] **Compteurs** : `countByTaxonId` reste interne (F1) ; FR-009 distingue seuil/cible en observations et voie rapide
      en médias.

## Traçabilité

- [x] Chaque fait F1–F15 du brouillon renvoie à un fichier, une ligne ou une source consultée en lecture seule.
- [x] Linear PLANT-66 et PLANT-72 consultés en lecture seule ; aucun commentaire, aucune relation bloquante, aucune
      modification.
- [x] Documentation GBIF consultée en lecture seule (`techdocs.gbif.org`, OpenAPI occurrence) et SDK généré du dépôt.

## Périmètre de l’étape

- [x] Aucun changement de code source.
- [x] Aucune branche, aucun commit, aucun push, aucun merge, aucune release.
- [x] Aucun téléchargement GBIF réel ; aucune écriture en base.
- [x] Aucune modification du ticket Linear.
- [x] Livrables limités à `spec.md` (intégration), `clarify.md` (trace), `checklists/requirements.md` et ce fichier.

## Points restés ouverts (renvoyés au Plan, assumés)

- [ ] Modalités de coordination et fenêtre de regroupement, clé et cycle de vie de la demande, forme exacte du prédicat
      `in`.
- [ ] Persistance de l’état de job, ordonnanceur et reprise après redémarrage.
- [ ] Quotas et temporisation GBIF, volume et rétention des archives, stockage et citation des DOI.
- [ ] Levée ou adaptation du plafond de 10 observations par taxon pour la voie rapide (F11).
- [ ] Vérification du rang espèce des identifiants reçus (résolution existante `TaxonApi.resolveObservationTaxa`).
