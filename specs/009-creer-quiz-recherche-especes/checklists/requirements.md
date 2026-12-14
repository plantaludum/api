# Specification Quality Checklist: 009-creer-quiz-recherche-especes — Tranche API « Langue de l'utilisateur, recherche mots + fragments, médias progressifs »

**Purpose**: Validate specification completeness and quality before proceeding to tasks
**Created**: 2026-12-14
**Updated**: 2026-12-14 (phase `speckit-checklist`, Spec Kit light — **vérification seule** : aucun `spec.md`/`plan.md` modifié, aucun code, aucune branche, aucun commit, aucun build ni test lancé)
**Feature**: [spec.md](../spec.md)
**Plan**: [plan.md](../plan.md) | **Miroir mobile**: [mobile/specs/009-creer-quiz-recherche-especes/checklists/requirements.md](../../../../mobile/specs/009-creer-quiz-recherche-especes/checklists/requirements.md)
**Statut**: spec **Approved** (Q1..Q12, 2026-12-14) et plan approuvé par le lead le 2026-12-14 (l'en-tête du `plan.md` dit encore « Draft », A-10). Les **15 FR** sont couvertes par le plan et par un test ou une gate. **Aucune divergence bloquante sur le fond** ; **2 écarts majeurs d'exécution** (A-1 : deux fichiers de test/production manquants à la liste, casse de compilation ; A-2 : le contrat `feed-api` qui porte la langue manque à la liste et à FR-001) et **1 contradiction interne à trancher avant `tasks`** (A-3 : OQ5 contre §F sur l'emplacement du disjoncteur et de l'intervalle GBIF).

## Content Quality

- [x] Focus sur le contrat observable (`Accept-Language` + repli, `GET /api/v1/taxons/search` combinée, `includePreview`, `previewStatus`, `GET /api/v1/observations/taxa/previews`, `basisOfRecord`, aucun appel GBIF in-request) et sur les livrables réels (2 changesets, SDK 0.9.0 sans release, 3 docs, tests Testcontainers/ArchUnit)
- [x] Sections obligatoires complétées (Contexte, État des lieux, Verdict de contrat, US1..US3, FR-001..FR-015, Success Criteria SC-001..SC-004, Hors périmètre, Risques et dépendances, Q1..Q12, Flow-back) — les SC numérotés existent ici, contrairement à 008
- [x] Décisions utilisateur Q1..Q12 **et** décisions de plan OQ1..OQ6 intégrées et écrites comme telles (tableau §Questions clarify + §Open questions du plan)
- [x] Aucun marqueur `[NEEDS CLARIFICATION]` ; les 10 points ouverts sont tranchés par une recommandation (OQ1..OQ6 API, OQ7..OQ10 mobile)
- [x] Exigences testables et non ambiguës ; FR-014 (contrat/SDK) et FR-015 (docs) sont des exigences de livraison suivies par une gate, pas des FR sans preuve
- [x] Détail d'implémentation borné aux artefacts explicitement normés (`LanguagePreference`, `displayNameIn`, `FullTextSearch`, `MediaFillPort`, `operationId`, noms d'index et de changesets) — assumé pour une tranche de contrat + requête
- [x] Périmètre borné (Hors périmètre : ingestion/traduction de noms, segmentation CJK, tolérance aux fautes, synonymes/famille, SSE/WebSocket, read-through du détail, purge du cache, préférence de langue stockée en profil, release SDK)
- [x] Aucun secret ni configuration locale dans `specs/`

## Requirement Completeness

- [x] **PLANT-48 — noms vernaculaires de toutes les langues selon la langue de l'utilisateur** couvert : US1 #1..#4, FR-001 (transport), FR-002 (codes), FR-003 (repli) ; preuve par `LanguagePreferenceTest` et les 5 tests web
- [x] **PLANT-65 — FTS + fragments dans la langue de l'utilisateur** couvert : US2 #1..#6, FR-004 (mots + fragment), FR-005 (périmètre), FR-006 (invariants) ; preuve par `TaxonPersistenceAdapterArrowContractTest` (« quelicot », « pres fleur », « papav rho »)
- [x] **PLANT-65 — médias GBIF pour les taxons sans média, livrés après les données** couvert : US3 #1..#6, FR-008 (`previewStatus`), FR-009 (mise en file de la page servie), FR-010 (lecture groupée), FR-011 (file), FR-012 (persistance)
- [x] **PLANT-65 — occurrences et médias persistés** couvert : FR-012 (refresh existant, `top-up-target` 20, aucune table nouvelle) ; non-régression du refresh pour preuve
- [x] **PLANT-69** — volet mobile seul, déclaré exclu côté API avec renvoi au miroir
- [x] **Renversements de décisions antérieures explicites** : 008 Q3 (aucun GBIF in-request) complété par le remplissage en arrière-plan, REF-01 Q10=B (read-through off) complété par `search.enabled` — les deux sont écrits dans le §Contexte et Q7, donc pas découverts en implement
- [x] **Langue** : transport (`Accept-Language`, jamais `400`), équivalences BCP 47 → ISO 639-3 vérifiées sur les données (nob/nor/nno, zho, yue, msa/zsm), repli `eng`, `und` jamais servi, `preferredFrench()` remplacé — FR-001..FR-003, plan §A (réserve A-5 sur `cmn`)
- [x] **Recherche** : union mots + fragment, seuil de 3 caractères, périmètre canonique + langues demandées + anglais, tri par paliers, aucun `ts_rank` — FR-004/FR-005, US2, plan §C.2 (réserve A-4 sur la tokenisation du chemin fragment)
- [x] **Aucun appel GBIF ni attente dans une requête de lecture** : FR-008, FR-010 (« fake GBIF qui échoue s'il est appelé »), FR-009 (mise en file sans attente)
- [x] **Migrations** : 2 changesets `taxon-8`/`taxon-9` numériquement libres (vérifié : le changeset courant est `taxon-7-search`), rollbacks écrits, compatibilité `TaxonBulkLoader` (vérifié : `dropSecondaryIndexes` lit `pg_indexes` et rejoue les définitions, `TaxonBulkLoader.kt` l. 303-316)
- [x] **Sécurité** : nouvel endpoint sous `/api/**` → `authenticated()`, aucun `permitAll` ajouté, `401` anonyme testé (FR-010)
- [x] **Contrat et SDK solidaires** : FR-014 (régénération ensemble, 0.9.0, `includeBuild`), plan §I ; aucune release, conforme au hors-périmètre
- [x] **SDK GBIF 0.3.0** : `basisOfRecord` est bien un paramètre de `searchOccurrence` (vérifié dans le jar `gbif-api-kotlin-sdk-jvm-0.3.0`, 3ᵉ paramètre typé `List<BasisOfRecordSearchOccurrence>`), et `Occurrence.BasisOfRecord` existe pour le garde-fou — FR-013
- [x] Scénarios d'acceptation définis (US1 4, US2 6, US3 6) avec Independent Test pour chaque US
- [x] Cas limites identifiés : en-tête absent/illisible/`*`/langue inconnue, taxon sans nom dans la langue, terme sans token (ponctuation), terme de 2 caractères, CJK, garde 30 j / échec 1 h, disjoncteur, file pleine, GBIF lent ou en panne, id inconnu dans la lecture groupée, `includePreview=false`
- [x] Dépendances/assumptions identifiées : REF-01 mergé (`main@b0d9182`), `taxon → observation-api` préexistante, `MediaDtoOut` déjà consommé par `taxon`, Testcontainers, `plantaludum_unaccent` immuable

## Feature Readiness

- [x] Chaque FR a un scénario et un test/une gate planifiés — matrice §1 ; FR-014 et la partie docs de FR-015 sont `traceable`, les 13 autres `covered`
- [x] Les scénarios couvrent les flux principaux : nom dans la langue, repli, recherche par mot/fragment/accents/langue, statuts et remplissage, lecture groupée, source d'images
- [x] Les invariants de constitution sont respectés (matrice §6), y compris les deux décisions explicites (objet valeur dans `common`, `taxon → observation-api`)
- [x] Les flow-backs sont consignés (008, REF-01, EXP-04, docs) — exécution planifiée en implement
- [x] Les décisions Q1..Q12 et OQ1..OQ6 sont reflétées sans contradiction de fond ; l'unique contradiction est l'emplacement du disjoncteur (A-3)
- [x] Le miroir mobile est cohérent : même `Accept-Language`, même `previewStatus`, même lecture groupée, `includePreview`, SDK 0.9.0 par `includeBuild`, 1 image des deux côtés (matrice §4)
- [x] Les risques du plan couvrent les points sensibles (p95, ingestion ralentie, file en mémoire, rafales, perte de stock d'images, en-tête Darwin, paramètre SDK)

## Phase checklist — vérification des exigences (2026-12-14)

### 0. Vocabulaire des statuts

| Statut | Sens |
|---|---|
| `covered` | au moins un scénario d'acceptation **et** au moins un cas de test planifié nommé (plan §Tests) |
| `testable` | scénario présent, preuve planifiée **partielle** ou **manuelle** (mesure, lecture de diff) |
| `traceable` | pas de scénario direct ; exigence de livraison/documentation suivie par une gate, un diff ou un flow-back |

### 1. Matrice FR → décision → scénario → test planifié

| FR | Décision / défaut | Scénario(s) | Test / gate planifié | Statut |
|---|---|---|---|---|
| FR-001 `Accept-Language` sur les 5 lectures + `Vary` + OpenAPI | Q1=A ; plan §A | US1 #1..#3 | `TaxonSearchTest` (de-DE, absent, illisible, `it` ⇒ eng), `TaxonGetTest`, `QuizDetailTest`, `QuizSearchTest`, `FeedTest` étendus ; `Vary` asserté ; ArchUnit « seul `adapter.in.web` lit l'en-tête » | **covered** (+ A-2, A-6) |
| FR-002 BCP 47 → ISO 639-3, région/écriture ignorées, équivalences | Q1 ; données du §État des lieux | US1 #4 | `LanguagePreferenceTest` (q-values, `*`, `q=0`, `nb`/`no`/`nn`, `zh-Hans-CN`, `cmn`, `yue`, `ms`, `he`/`iw`, plafond 3 + `eng`, `und` exclu, propriété « ne lève jamais ») | **covered** (+ A-5) |
| FR-003 repli demandée → `eng` → `null`, `preferred` puis alphabétique, `und` jamais | Q2=A ; plan §A | US1 Independent Test, #2 | `VernacularNameSelectionTest` ; web `it` sans nom italien ⇒ anglais ; `preferredFrench` remplacé (diff) | **covered** |
| FR-004 recherche combinée mots + fragment, union, pas de similarité | Q5 ; plan §C.2 | US2 #1..#4, #6 | `TaxonPersistenceAdapterArrowContractTest` : « quelicot », « pres fleur », « papav rho », accents, `co` (début de mot seulement), ponctuation ⇒ page vide, paliers et longueur | **covered** (+ A-4) |
| FR-005 périmètre des noms (canonique + ≤ 3 langues + anglais, jamais `und`) | Q3 ; plan §C.2/§C.3 | US2 #4 | même test : nom `deu` trouvé seulement avec `deu` ; taxon sans `deu` trouvé par `eng` ; `und` jamais interrogé | **covered** |
| FR-006 invariants 008 (`q` ≥ 2, page/size, ≤ 10 exclus, espèces seules, `400`/`401`, tri remplacé) | Q5 ; plan §C.2 | US2 #5/#6 | `TaxonSearchTest` non régressé (400 `q`, 401, pagination/clamp, exclusion avant pagination et `totalElements`) ; ordre des paliers asserté | **covered** |
| FR-007 migrations `taxon-8`/`taxon-9` + rollback + périmètre `TaxonBulkLoader` | plan §C.1 | — | Gate 3 (update + rollback Testcontainers, drift `plantaludum_unaccent`), test du bulk loader (3 index présents après chargement initial, `search_vector` rempli) | **covered** |
| FR-008 `previewStatus` sur `TaxonSearchDtoOut`, aucun GBIF ni attente | Q6=A, Q7=A ; plan §D | US3 #1..#4 | `SearchTaxaUseCaseTest` (`includePreview=false` ⇒ port non appelé, `UNAVAILABLE` ; port en erreur ⇒ dégradé + `WARN`) ; `TaxonSearchTest` (statuts, GBIF lent 3 s ⇒ recherche < 1 s) | **covered** |
| FR-009 mise en file des taxons de la page servie sans image, réglage dédié | Q7=A, Q8=A ; plan §D | US3 #1, #3, #4, #6 | `GetSearchPreviewsUseCaseTest` (cache ⇒ READY ; garde ⇒ UNAVAILABLE sans file ; disjoncteur/refus ⇒ UNAVAILABLE ; file ⇒ PENDING sans attente) | **covered** (+ A-1 câblage) |
| FR-010 lecture groupée `GET /observations/taxa/previews`, 1..20, aucun GBIF, aucun enqueue | Q6=A ; plan §E | US3 Independent Test, #2, #5 | `ObservationPreviewsTest` (200, ordre demandé, doublons retirés, `401`, `400` 0/21 ids) ; `GetTaxaPreviewsUseCaseTest` (fake GBIF qui échoue si appelé, inconnu ⇒ UNAVAILABLE) | **covered** (+ A-8) |
| FR-011 file à voies : LIFO recherche, remplacement par utilisateur, anti-famine, limiteur/single-flight/disjoncteur conservés | Q7 ; plan §F | US3 #6 | `MediaFillSchedulerTest` (LIFO, `superseded` par `requesterKey`, éviction, anti-famine 3:1, single-flight entre voies, disjoncteur partagé, voie détail coupée n'affecte pas la recherche) | **covered** |
| FR-012 persistance via le refresh existant, `top-up-target` 20, aucune table/colonne | plan §F | US3 #3 | `RefreshTaxonMediaUseCase` inchangé + non-régression ; upsert `./ingest gbif` par `gbif_id` | **covered** (non-régression) |
| FR-013 `basisOfRecord = HUMAN_OBSERVATION` (filtre serveur SDK 0.3.0) | Q9=A ; plan §G | US3 #4 | test MockEngine (paramètre envoyé) + garde-fou `Occurrence.basisOfRecord` (une `PRESERVED_SPECIMEN` est écartée) | **covered** |
| FR-014 OpenAPI + SDK régénérés ensemble (0.9.0), `includeBuild`, aucune release | plan §I | — | Gate 5 (`./sdk/scripts/generate.sh`, `git diff sdk/`, `searchTaxons(..., includePreview, acceptLanguage?)`, `getTaxaPreviews`, `ObservationsAvailability`) ; aucun tag | **traceable** |
| FR-015 tests + docs (3 fichiers) | plan §Tests/§J | — | Gates 1-3 (Maven par module + server), gate 6 (revue du diff docs) | **covered** (tests) / `traceable` (docs) |

**Success criteria** : la spec 009 définit **4 SC numérotés**, tous adossés à une preuve : SC-001 → gate 4 (mesure p95 par cas, `dev/bench-taxon-search.sh`, **A-9** : script local non versionné) ; SC-002 → gate 4 (5 taxons froids, GBIF réel) ; SC-003 → test web (seconde recherche sans appel GBIF) ; SC-004 → test adapter (« quelicot ») + validation appareil mobile. Sur les 15 FR : **13 `covered`**, **1 `traceable`** (FR-014), FR-015 mixte.

**Revue FR par FR (spec ↔ plan)** : FR-001 ↔ plan §A/§B — les 5 endpoints, `Vary` et la traversée par les queries sont décrits ; **le contrat `feed-api` qui doit porter la préférence n'est ni dans FR-001 ni dans la liste de fichiers (A-2)**, et le test `Vary` doit couvrir les 5 builders (A-6). FR-002 ↔ plan §A — table d'équivalences vérifiée sur les données ; l'ordre « `isO3Language` d'abord » peut perdre `cmn` (A-5). FR-003 ↔ plan §A/§B — `displayNameIn` et le remplacement de `preferredFrench()` sont cohérents ; `VernacularName.FRENCH` reste pour le seul `POST /taxons`. FR-004 ↔ plan §C.2 — le SQL, les paliers et le choix « fragment contient FTS » sont argumentés ; la production des motifs par token n'est pas spécifiée (A-4). FR-005 ↔ plan §C.2/§C.3 — périmètre identique aux deux chemins. FR-006 ↔ plan §C.2 — invariants conservés, tri remplacé, `count` inchangé. FR-007 ↔ plan §C.1 — namesets libres, rollbacks ordonnés, loader compatible (vérifié au code). FR-008 ↔ plan §D — `previewStatus` non nul, `includePreview=false` ⇒ port non appelé ; le DTO reste `internal` dans `taxon` (aucune arête `taxon-api → observation-api`, contrairement au risque B-1 de 008). FR-009 ↔ plan §D — mise en file sans attente ; le port `MediaFillPort` change de signature et casse un appelant non listé (A-1). FR-010 ↔ plan §E — ordre, doublons, `400`/`401`, aucun GBIF. FR-011 ↔ plan §F — voies, capacités, anti-famine ; contradiction avec OQ5 sur la config (A-3). FR-012 ↔ plan §F — refresh inchangé. FR-013 ↔ plan §G — paramètre SDK vérifié dans le jar 0.3.0. FR-014 ↔ plan §I — régénération, 0.9.0, pas de release. FR-015 ↔ plan §Tests/§J — cas nommés ; deux preuves restent manuelles (p95, docs).

### 2. Critères Linear

| Issue | Critère | Couverture API | Verdict |
|---|---|---|---|
| PLANT-48 | « fournir les noms vernaculaires de n'importe quelle langue selon la langue de l'utilisateur » | US1, FR-001..FR-003 ; `LanguagePreferenceTest` + 5 tests web | couvert (contrat + domaine) |
| PLANT-65 | « recherche FTS sur le nom scientifique et les vernaculaires dans la langue de l'utilisateur (anglais si non renseignée) » | US2, FR-004/FR-005 ; adapter test | couvert, avec Q2=A (repli aussi quand le nom manque) et Q5 (fragment en plus) |
| PLANT-65 | « médias GBIF récupérés pour les taxons sans média, envoyés après les données du taxon » | US3, FR-008/FR-009/FR-010 ; use cases + web | couvert |
| PLANT-65 | « occurrences et médias persistés » | FR-012 ; refresh existant | couvert (non-régression) |
| PLANT-69 | « UI/UX (search bar, toggle) » | hors tranche API, miroir mobile FR-008/FR-009/FR-010 | exclu, assumé |

### 3. Décisions actées Q1..Q12 et OQ1..OQ6 — reflètement et contradictions

| Décision | Où (api) | Contradiction ? |
|---|---|---|
| Q1=A — `Accept-Language` | FR-001, plan §A, Verdict, tests web | aucune ; A-2/A-6 sur les fichiers et le test |
| Q2=A — repli aussi quand le nom manque | FR-003, US1 #1, plan §A | aucune |
| Q3 — canonique + langue demandée + anglais | FR-005, US2 #4, plan §C.2/§C.3 | aucune |
| Q4=A — portée (feed, recherche/détail de quiz, `/taxons/{id}`, recherche d'espèces) | FR-001, plan §A/§B | aucune sur le fond ; le contrat feed manque à la liste (A-2) |
| Q5 — FTS **et** fragment | FR-004, US2, plan §C.2 | aucune ; la tokenisation du fragment reste à préciser (A-4) |
| Q6=A — `previewStatus` + lecture groupée | FR-008/FR-010, plan §D/§E | aucune |
| Q7=A — remplissage pendant la recherche, réglage dédié actif | FR-009, plan §D/§F | aucune ; OQ5 contredit §F sur la config (A-3) |
| Q8=A — taxons de la page servie | FR-009, US3 #1 | aucune |
| Q9=A — observations humaines seules | FR-013, plan §G | aucune ; `basisOfRecord` vérifié dans le SDK 0.3.0 |
| Q10=A — `includePreview=false` ne charge rien | FR-008, US3 #5, plan §D | aucune |
| Q11=A — 1 photo | plan §D (`findDisplayCandidates(ids, perTaxon = 1)`), `TaxonSearchDtoOut.previewMedia` déjà singulier | aucune ; le contrat n'expose qu'un `MediaDtoOut?` (vérifié) |
| Q12=A — en-tête mobile | miroir mobile | aucune |
| OQ1/OQ2 — seuil 3, pas de tolérance aux fautes | FR-004, US2 #3, Hors périmètre | aucune |
| OQ3/OQ4 — `basisOfRecord` sur tous les remplissages, pas de purge | FR-013, plan §G, Hors périmètre | aucune |
| OQ5 — déplacer disjoncteur + intervalle de `detail` vers `media` | OQ5 « **Oui** » ; §F « restent sous `detail` (… non requis) » | **contradiction (A-3)** |
| OQ6 — supprimer l'index trigram `fra` | FR-007, plan §C.1 (`taxon-9`) | aucune ; nom d'index exact vérifié (`idx_taxon_vernacular_name_search_name_fra`) |

### 4. Cohérence inter-dépôts (contrat ↔ SDK ↔ mobile)

| Point | API (source) | Mobile (miroir) | Verdict |
|---|---|---|---|
| Langue | `Accept-Language` (BCP 47), jamais `400` (FR-001) | tag brut posé par un plugin Ktor à chaque requête (FR-002) | cohérent |
| Correspondance des codes | côté API seule (FR-002) | aucune table côté app (FR-001/FR-002) | cohérent |
| Repli | demandée → `eng` → `null` (FR-003) | aucun repli, `vernacularName` sinon scientifique (FR-004) | cohérent |
| Recherche | `GET /api/v1/taxons/search`, `operationId=searchTaxons` (FR-004..FR-006) | `TaxaApi.searchTaxons(..., includePreview)` | cohérent ; `includePreview`/`acceptLanguage?` arrivent en 0.9.0 |
| `includePreview` | défaut `true` (Q10, FR-008) | toggle « Photo » actif par défaut (FR-009) | cohérent ; défauts couplés (M-9 mobile) |
| `previewStatus` | `READY`/`PENDING`/`UNAVAILABLE` = `ObservationsAvailability` (FR-008) | `PreviewStatus` au même vocabulaire, inconnu ⇒ `UNAVAILABLE` (plan §D) | cohérent |
| Lecture groupée | `GET /api/v1/observations/taxa/previews`, 1..20 ids, `400` sinon (FR-010) | `ObservationsApi.getTaxaPreviews(taxonIds)`, ≤ 5 par lot (plan §D) | cohérent |
| Remplissage | page servie, sans attente (FR-009) | aucune requête de remplissage (FR-006) | cohérent (asymétrie assumée) |
| Images par carte | 1 (`previewMedia` singulier) | 1 photo (FR-005, Q11) | cohérent |
| Persistance | `observation*` existantes, aucune table nouvelle (FR-012) | Room v6, une colonne de fraîcheur (FR-003) | cohérent (sujets distincts) |
| SDK | régénéré 0.9.0, `includeBuild`, aucune release (FR-014) | catalogue 0.8.0 → 0.9.0, `includeBuild("../api/sdk")` | cohérent |
| Accès | `/api/**` authentifié, `401` anonyme (FR-010) | Bearer automatique | cohérent |
| Chemins | `/api/v1/taxons/search`, `/api/v1/observations/taxa/previews` | mêmes chemins via le SDK généré du même OpenAPI | cohérent |

### 5. Flow-backs

| Flow-back | Consigné côté nouvel artefact (api) | État du document amont |
|---|---|---|
| `specs/008-creer-quiz-selection-especes/` : préview cache seul (FR-003), `ILIKE` sur `fra` (FR-002), tri canonique | spec §Flow-back, plan §C/§D | **non appliqué** — vérifié : l'adapter cherche toujours `v.language = 'fra'` et `LIKE '%…%'` (`TaxonPersistenceAdapter.kt` l. 218-227) |
| `specs/REF-01-…/` : FR-007 recherche, Q6 « exposition FR seule », Q10 read-through | spec §Flow-back, plan §Gates (6) | **non appliqué** — le read-through du détail reste `detail.enabled=false` (vérifié `application.yml` l. 49) |
| `specs/EXP-04-detail-quiz/` : noms dans la langue demandée | spec §Flow-back, plan §B | **non appliqué** |
| `docs/roles-and-permissions.md`, `docs/enrichment.md`, `docs/modulith.md` | FR-015, plan §J | **non appliqué** (3 fichiers existent, vérifié) — prévu en implement |
| Descriptions Linear PLANT-48/PLANT-65/PLANT-69 | spec §Améliorations proposées | **signalé, non appliqué** (le lead gère) |

### 6. Invariants de constitution

| Invariant | Où | Verdict |
|---|---|---|
| Chaîne Spec Kit (`specify → clarify → plan → checklist → tasks → analyze → implement`) | Statut spec/plan ; checklist avant `tasks.md` (absent, vérifié) | **respecté** |
| Frontières de modules Maven / ArchUnit | plan §Constitution/§H ; `LanguagePreference` dans `common` (déjà dépendu par tous), `taxon → observation-api` préexistante, `MediaDtoOut` déjà importé par `taxon` | **respecté** ; A-2 ne crée aucune arête (le champ va dans `feed-api`, déjà dépendu par `feed`) |
| Couches hexagonales (web → port in → workflow → port out → adapter) | plan §Design A..G | **respecté** (parse d'en-tête en `adapter.in.web`, file en `adapter.out.async` derrière `MediaFillPort`) |
| Aucune exception dans domaine/workflows | plan §Technical Context, §D/§E (`fold`, `Either`) | **respecté** |
| Liquibase : 2 changesets + rollback + loader | plan §C.1, gate 3 ; `taxon-7` est le dernier (vérifié) | **respecté** |
| Contrat OpenAPI + SDK régénérés **ensemble**, aucune release | FR-014, plan §I | **respecté** (app non déployée, 0.9.0 par `includeBuild`) |
| Permissions (`/api/**` authenticated, aucun `permitAll`) | FR-010, plan §Constitution, `SecurityConfig` | **respecté** |
| Tests : unitaires, adapter, web, ArchUnit, gates Maven ciblées | FR-015, plan §Tests/§Gates | **respecté** ; A-1 (casse de compilation), A-7 (fixture multilingue), A-8 (cas 400) à porter |
| Aucun appel GBIF ni attente dans une lecture | FR-008/FR-010, plan §Test | **respecté** (fake GBIF qui échoue si appelé) |
| Périmètre MVP | §Hors périmètre | **respecté** (pas de SSE, pas de release, pas de table) |
| Aucun code, commit, branche en phase checklist ; fichiers non commités préservés | cette checklist | **respecté** (voir §9) |

### 7. Couverture des tests planifiés — points non couverts

- [x] Langue : q-values, `*`, `q=0`, illisible, `nb`/`no`/`nn`, `zh-Hans-CN`, `cmn`, `yue`, `ms`, `he`/`iw`, plafond, `und`, propriété « ne lève jamais »
- [x] Repli : langue 1 → 2 → `eng` → `null`, `preferred` puis alphabétique, `und` jamais
- [x] Recherche : « quelicot », « pres fleur », « papav rho », accents, préfixe 2 caractères, ponctuation ⇒ vide, paliers/longueur, exclusion avant pagination
- [x] Statuts : cache ⇒ `READY`, garde ⇒ `UNAVAILABLE` sans file, disjoncteur/refus ⇒ `UNAVAILABLE`, file ⇒ `PENDING` sans attente, inconnu ⇒ `UNAVAILABLE`, GBIF lent/panne
- [x] File : LIFO, `superseded` par `requesterKey`, éviction, anti-famine 3:1, single-flight entre voies, disjoncteur partagé, voie détail coupée
- [x] **Aucun test ne vérifie que le second plan d'exécution utilise réellement les 3 nouveaux index** : la preuve est une mesure `EXPLAIN (ANALYZE, BUFFERS)` manuelle, script local non versionné. À écrire ainsi en `tasks` et à consigner dans le flow-back (**A-9**)
- [x] **Mesure SC-002 (≤ 6 s, 5 taxons froids) avec GBIF réel** : manuelle, dépendante du débit GBIF — assumé, gate 4
- [x] **Fixture multilingue des tests web** : `TaxonSearchTest.insertTaxon` écrit `'fra'` en dur (vérifié l. 66) ; les tests `de-DE`/`zho` exigent un paramètre `language` (l'équivalent existe déjà dans l'adapter test : `addVernacular(taxonId, language, name, preferred)`, l. 186) — **A-7**
- [x] **`taxonIds` vide / blanc / 21** : le binding d'un tableau en query Spring transforme `?taxonIds=` en liste à un élément vide ; figer les trois cas et la déduplication dans `ObservationPreviewsTest` — **A-8**
- [x] **Docs (FR-015)** : preuve par lecture du diff (gate 6), aucun test automatisé de contenu — assumé
- [x] **SDK (FR-014)** : preuve par régénération + diff + build, aucun test de consommation côté API — assumé
- [x] **Ingestion** : surcoût des colonnes générées mesuré par `./ingest coldp` sur base vide, manuel — assumé (risque du plan)

### 8. Divergences constatées

- **A-1 — Majeure (fichiers manquants, casse de compilation) — `MediaFillPort.request` change de signature, mais deux de ses implémentations/appelants ne sont pas dans la liste.** Plan §F : `mediaFillPort.request(ids, FillLane.Search(requesterKey))` et `isInFlight`. Or `GetObservationsForTaxaUseCase.kt` l. 55 appelle `mediaFillPort.request(ticketed)` et `GetObservationsForTaxaUseCaseTest.kt` l. 49 implémente `MediaFillPort`. Ni l'un ni l'autre n'apparaît en §Fichiers touchés : la gate 1 (`mvn -pl observation -am test`) échoue à la compilation. **Correction recommandée** : ajouter les deux fichiers (l'appelant passe `FillLane.Detail`, le fake implémente la nouvelle signature), ou donner une valeur par défaut au paramètre `lane` pour ne pas toucher l'appelant.
- **A-2 — Majeure (contrat manquant) — la préférence de langue doit traverser `feed-api`, qui n'est ni dans FR-001 ni dans la liste de fichiers.** FR-001 dit « traverse les modules par les queries (`taxon-api`, `quiz-api`) » ; mais le feed lit les quiz par `GetFeedQuery` (`feed-api/.../FeedDtos.kt` l. 46), que `GetFeedUseCase` relaie à `SearchQuizzesQuery` (vérifié plan §A/§B et code). Sans champ dans ce type (ou sans second paramètre sur `FeedApi.getFeed`), le feed ne peut pas servir la langue. Plan §Fichiers touchés ne liste que `feed/... (GetFeedUseCase, FeedController.kt)`. **Correction recommandée** : ajouter `feed-api/.../FeedDtos.kt` (`language: LanguagePreference = LanguagePreference.DEFAULT`) et corriger FR-001 pour citer `feed-api` ; mettre à jour `FeedApi.getFeed` si le choix est un paramètre plutôt qu'un champ.
- **A-3 — Moyenne (contradiction interne, à trancher avant `tasks`) — emplacement du disjoncteur et de l'intervalle GBIF.** OQ5 recommande « **Oui** » au déplacement de `breaker-failures`, `breaker-cooldown` et `gbif-min-interval` de `detail` vers `media` ; §F écrit l'inverse : « Disjoncteur et intervalle restent sous `detail` (déplacement vers `media` signalé en open question, non requis) », et le snippet YAML ne montre que `search.*`. Le lead ayant accepté les recommandations, OQ5 fait foi : le plan se contredit. **Correction recommandée** : appliquer OQ5 (trois clés sous `observation.enrichment.media.*`, valeurs inchangées 3 / 60 s / 350 ms), lister `application.yml` + `ObservationEnrichmentProperties` + les tests de config ; sinon marquer OQ5 « rejetée » pour lever l'ambiguïté.
- **A-4 — Moyenne (faisabilité) — le chemin fragment exige un `LIKE` littéral par token, alors que la tokenisation est annoncée comme unique.** Plan §C.2 : « `tokens` et tsquery par `FullTextSearch.tsQuerySql` (une seule source de tokenisation) », puis « `search_name LIKE '%tok1%' AND search_name LIKE '%tok2%' …` ». `tsQuerySql` rend une chaîne tsquery, pas une liste de tokens ; avec un nombre de tokens inconnu à l'avance, un `LIKE` littéral par token impose d'extraire les tokens côté Kotlin, avec une normalisation (accents, casse, `[[:alnum:]]+`) qui n'est pas garantie identique à `plantaludum_unaccent(lower())`. Le SQL ne peut pas non plus indexer un `bool_and` sur des lignes. **Correction recommandée** : nommer la stratégie — soit une seconde fonction SQL/Kotlin de découpage documentée avec un test de parité (accents, `ß`, `ł`, apostrophes, CJK) et l'assertion `EXPLAIN` que l'index trigram est utilisé, soit un `LIKE ALL (ARRAY(SELECT …))` calculé en SQL et vérifié indexable ; dans les deux cas, dire pourquoi la règle « une seule source de tokenisation » tient encore.
- **A-5 — Faible (ordre des règles) — `cmn` peut être éliminé avant la table d'équivalences.** Plan §A applique d'abord `Locale.forLanguageTag(tag).isO3Language` et « `MissingResourceException` ⇒ langue ignorée », puis la table qui contient `cmn → [zho]`. Un code primaire absent du bundle ISO 639 du JDK (`cmn`, peut-être `yue`/`zsm` selon la version) est donc ignoré avant d'atteindre la table, ce qui casse FR-002 / US1 #4. **Correction recommandée** : consulter la table d'équivalences explicite avant `isO3Language` (et garder le test `cmn` dans `LanguagePreferenceTest` comme filet).
- **A-6 — Faible (couverture du test `Vary`) — les 5 réponses ne sont pas nommées.** FR-001 impose `Vary: Accept-Language` sur les 5 lectures ; le plan §Tests cite le test web sans énumérer les contrôleurs. Un `varyByLanguage()` oublié sur feed ou recherche de quiz passe les tests actuels. **Correction recommandée** : une assertion `Vary` par endpoint (`TaxonController.search`, `TaxonController.getById`, `QuizController.search`, `QuizController.detail`, `FeedController.getFeed`).
- **A-7 — Faible (fixture de test) — l'insertion SQL des tests web code `'fra'`.** `server/.../taxon/TaxonSearchTest.kt` l. 60-68 : `insertTaxon` écrit `taxon` puis un nom `'fra'`. Les cas `de-DE`, `zho` et « taxon sans nom `deu` trouvé par `eng` » exigent plusieurs langues. L'équivalent existe déjà dans l'adapter test (`addVernacular(taxonId, language, name, preferred)`). **Correction recommandée** : généraliser `insertTaxon` avec un `language` (ou un helper `insertVernacular`), et le dire en `tasks`.
- **A-8 — Faible (cas 400 non figés) — `taxonIds` vide, blanc et 21.** FR-010 dit « 1..20 ids, `400` au-delà ou vide » ; le binding d'un tableau en query rend `?taxonIds=` comme une liste à un élément vide, et les doublons sont retirés avant validation ou après, sans que le plan le dise. **Correction recommandée** : nommer les trois cas de `ObservationPreviewsTest` (0, valeur vide, 21) et fixer que la déduplication a lieu avant la borne de 20.
- **A-9 — Info (preuve non reproductible) — la mesure p95 repose sur un script local non versionné.** Plan §C.4 : « script `dev/bench-taxon-search.sh` (non versionné si local) ». La preuve de SC-001 n'est donc vérifiable que par celui qui l'a lancée. **Recommandation** : consigner dans le flow-back la commande, la taille de base et les chiffres par cas (le plan le demande déjà), et versionner le script si le dépôt accepte `dev/`.
- **A-10 — Info (forme) — l'en-tête du plan dit « Statut: Draft (plan light, à valider) »** alors que le plan est approuvé, et `plan.md` §Gates annonce un `analyze` final. Aligner l'en-tête (`Approved`, 2026-12-14) évite qu'un lecteur (ou `analyze`) traite le plan comme non validé.

### 9. Ce qui a été lu pour vérifier

- `api/specs/009-…/{spec.md (141 l.), plan.md (279 l.)}` intégralement ; `mobile/specs/009-…/{spec.md (99 l.), plan.md (189 l.)}` intégralement.
- Convention de forme : `api/specs/008-creer-quiz-selection-especes/checklists/requirements.md` et `mobile/specs/008-…/checklists/requirements.md` (intégralement).
- Constitutions : `api/.specify/memory/constitution.md`, `api/AGENTS.md`, `mobile/.specify/memory/constitution.md`.
- Code recoupé en lecture seule, `api` `main@b0d9182` :
  - `taxon/.../application/port/in/{TaxonSearchDtos,SearchTaxaQuery}.kt` (`previewMedia` singulier, `MAX_EXCLUDED_TAXA`, DTO `internal` du module `taxon`) ;
  - `taxon/.../application/workflows/{SearchTaxaUseCase,TaxonDtoMappers}.kt` (`preferredFrench()` aux l. 78 / 21) ;
  - `taxon/.../adapter/out/persistence/TaxonPersistenceAdapter.kt` l. 50-81 et l. 218-227 (SQL `LIKE` + `fra`, `UNION`) ;
  - `taxon/.../adapter/out/persistence/TaxonBulkLoader.kt` l. 303-316 (`pg_indexes`, `DROP INDEX` puis rejeu des définitions) ;
  - `taxon/.../adapter/out/module/ObservationMediaAdapter.kt`, `taxon/.../application/port/out/TaxonMediaPort.kt`, `taxon/.../config/{TaxonApiConfig,TaxonModuleAdapterConfig}.kt` ;
  - `taxon/.../adapter/in/web/api/v1/TaxonController.kt` (search sans `@CurrentUser`, `getById`), `taxon-api/.../TaxonApi.kt` (`GetTaxonWithIdQuery`, `GetTaxaWithIdsQuery`) ;
  - `common/.../persistence/FullTextSearch.kt` (`CONFIG`, `VECTOR_TOKEN_SEPARATOR`, `QUERY_TOKEN`, `tsQuerySql`) ;
  - `observation-api/.../port/in/{ObservationApi,ObservationDtos}.kt` (`ObservationsAvailability`, `MediaDtoOut`) ; `observation/.../config/ObservationEnrichmentProperties.kt` (media/detail, `maxQueue`, breaker, `gbifMinInterval`) ; `server/src/main/resources/application.yml` l. 38-62 ;
  - `observation/.../adapter/out/async/MediaFillScheduler.kt` (single-flight, breaker, une coroutine par taxon), `.../port/out/{MediaFillPort,MediaRefreshStatePort}.kt`, `.../application/workflows/GetObservationsForTaxaUseCase.kt` l. 55, `.../adapter/out/persistence/MediaRefreshStateAdapter.kt` ;
  - `observation/.../adapter/out/gbif/GbifOccurrenceClientAdapter.kt` (`searchOccurrence(taxonKey, checklistKey, mediaType, license, occurrenceStatus, …)`) ; jar `gbif-api-kotlin-sdk-jvm-0.3.0` (paramètre `basisOfRecord`, `Occurrence.BasisOfRecord`) ;
  - `feed-api/.../FeedDtos.kt` l. 46 (`GetFeedQuery`), `feed/.../workflows/GetFeedUseCase.kt` (relais vers `SearchQuizzesQuery`), `feed/.../FeedController.kt` ;
  - `quiz-api/.../QuizApi.kt` (`SearchQuizzesQuery`, `GetQuizDetailQuery`), `quiz/.../QuizController.kt` ;
  - `taxon/src/main/resources/db/changelog/taxon/db.changelog-taxon.yaml` (`taxon-7-search` dernier ; noms d'index) ;
  - tests : `server/.../taxon/TaxonSearchTest.kt` (helper `insertTaxon` à `'fra'`), `taxon/.../TaxonPersistenceAdapterArrowContractTest.kt` (`addVernacular(…, language, …)`), `taxon/.../SearchTaxaUseCaseTest.kt`, `observation/.../GetObservationsForTaxaUseCaseTest.kt` ;
  - `sdk/build.gradle.kts` (littéral `0.5.0` + `releaseVersion`), `sdk/scripts/generate.sh`, `sdk/specs/api-docs.json`, `sdk/.../api/{TaxaApi,ObservationsApi}.kt` (`searchTaxons` sans `includePreview` aujourd'hui) ;
  - `docs/{roles-and-permissions,enrichment,modulith}.md` (présents).
- État git : `api` sur `main@b0d9182`, seuls non trackés `.specify/presets/`, `.specify/workflows/.cache/` et `specs/009-…/` — conforme à l'état des lieux ; aucun fichier modifié.

## Notes

- Vérification faite par lecture croisée spec ↔ plan ↔ miroir mobile ↔ code (lecture seule). **Aucun fichier hors `checklists/` écrit** ; aucun code, aucune branche, aucun commit, aucun build ni test lancé ; issues Linear non modifiées.
- **Aucune divergence bloquante sur le fond** : les 15 FR sont couvertes et Q1..Q12 sont reflétées. À traiter avant `tasks` : A-1 et A-2 (fichiers/contrat manquants, casse de compilation), A-3 (contradiction OQ5/§F). A-4 est la seule interrogation de faisabilité qui peut changer la forme du SQL de recherche.
- Les points A-5..A-8 sont des précisions de règle ou de test à porter en `tasks` ; A-9/A-10 sont des preuves et de la forme.
- Points vérifiés **positifs** (à ne pas « corriger » en implement) : `taxon-8`/`taxon-9` sont libres ; le bulk loader lit bien `pg_indexes` ; `previewMedia` est déjà singulier (Q11 sans changement de contrat) ; `basisOfRecord` existe dans le SDK 0.3.0 ; `MediaDtoOut` est déjà importé par `taxon` (aucune arête `taxon-api → observation-api`, contrairement au risque B-1 de 008) ; `ObservationsAvailability` existe déjà dans `observation-api`.

**Implement (2026-12-14)** : les sept limites ci-dessus sont traitées. Index prouvés par un test `EXPLAIN` (A-4/A-9), SC-002 mesuré, fixtures multilingues, cas `taxonIds`, docs relues sur le diff, SDK régénéré et compilé, surcoût d'ingestion mesuré (plan §Implémentation).
