# Feature Specification: EXP-02A — Tranche API « Support d'optimisation du filtrage par titre (pg_trgm) »

**Feature Branch**: `feat/exp-02a-rechercher-quiz` (existante, push **sans merge**)

**Produit (ID stable)**: `EXP-02A` (partagé avec `mobile`, Notion et claude-mem)

**Created**: 2026-12-01

**Status**: **Implémentée** sur `feat/exp-02a-rechercher-quiz` (2026-12-01 : échappement + `pg_trgm` + index `upper(name)` ; `mvn clean test` 302/0 ; SDK byte-identique) ; **correctifs post-revue utilisateur implémentés** (filtre `name` insensible aux accents via `unaccent`, T100+). Toujours **sans changement de contrat** ; elle remplace le draft conditionnel du kickoff (« paramètre `query` + taxon-api + SDK 0.3.0 »), devenu **obsolète** avec Q1=B.

**Input**: User description: « EXP-02A — Rechercher un quiz, tranche API. Q1=B : la recherche porte sur le titre du quiz seul, via le filtre `name` existant ; aucun changement de contrat. Note utilisateur (directive technique) : "Utiliser Postgres FTS pour mettre en place la recherche. Utilise pg_trgm. Utilise un index optimisé." — interprétation retenue : optimiser le support serveur du filtrage `name` avec l'extension Postgres `pg_trgm` et un index GIN trigram sur la colonne de titre, **sémantique inchangée** (sous-chaîne insensible à la casse, pas de bascule `tsvector` qui changerait la correspondance), et corriger l'échappement des jokers `%`/`_` (dette confirmée par le kickoff). »

**Contexte**: EXP-02A est une feature **transverse** `api` + `mobile`, mais **sans changement de contrat**. Le mobile (`mobile/specs/002-rechercher-quiz/`) consomme le paramètre `name` déjà exposé par le SDK 0.2.0. Cette tranche `api` rend le filtrage par titre **correct** (jokers littéraux) et **indexé** (`pg_trgm`), sans toucher à l'OpenAPI ni au SDK. Elle est **indépendante du mobile** : aucune des deux tranches ne bloque l'autre.

**Correctifs post-revue utilisateur (2026-12-01, à implémenter — T100+)** : l'utilisateur a revu l'implémentation et demandé « Utiliser unaccent dans la recherche » : le filtre `name` devient **insensible aux accents** (« espece » DOIT trouver « espèce »). Décisions de plan (contestables à la relecture) : extension **`unaccent`** (de confiance, même politique de repli prod que `pg_trgm` — jamais bloquer un déploiement) ; `unaccent` étant **STABLE** (pas IMMUTABLE), il n'est pas indexable tel quel → **fonction wrapper IMMUTABLE** avec `search_path` épinglé, et **prédicat + index trigram réalignés sur la même expression** `plantaludum_unaccent(upper(name))` ; le prédicat dérivé Spring Data ne pouvant plus exprimer l'appel de fonction, le filtre `name` passe en **pré-requête SQL brute** (motif déjà établi par `taxonId` dans le même adapter) ; le terme utilisateur est désaccentué **du même côté que la colonne** (les deux dans le SQL) ; l'échappement des jokers `%`/`_` est **conservé** ; le contrat HTTP reste **inchangé** (aucune régénération SDK) ; changeSets **additifs**, consolidés en `quiz-3..5` le 2026-12-02 (branche non mergée, base dev réconciliée par rollback puis update), rollbacks dans l'ordre **index → fonction → extension**, jamais `CASCADE`.

## État des lieux (lecture seule, 2026-12-01)

- `GET /api/v1/quizzes/search` est `permitAll` (anonyme = GLOBAL) et expose déjà `name` dans l'OpenAPI (`sdk/specs/api-docs.json`) et le SDK publié **0.2.0** (`QuizzesApi.searchQuizzes(name = …)`).
- `name` fait une correspondance **sous-chaîne insensible à la casse sur le seul titre** : `QuizPersistenceAdapter.buildCriteria` → `where("name").like("%$it%").ignoreCase(true)`.
- **Dette confirmée** : `%` et `_` saisis dans `name` sont interpolés tels quels dans le motif `LIKE` → traités comme des jokers SQL, pas comme du texte littéral.
- **Aucun index texte** : `quiz-2-search-indexes` crée `idx_quiz_created_at`, `idx_quiz_visibility`, `idx_quiz_author`, `idx_quiz_species_taxon_id` ; la colonne `quiz.name` n'a aucun index utilisable pour un motif `%terme%`.
- Les migrations Liquibase ne tournent **jamais au boot** : elles sont appliquées par la commande existante (`mvn -N liquibase:update` depuis `api/`, cf. `liquibase.properties`) et par les tests Testcontainers qui appliquent le changelog eux-mêmes.
- Dev : le conteneur `plantaludum-postgres` (postgres:17) crée `POSTGRES_USER` → l'utilisateur Liquibase (`plantaludum`) est **superuser** du conteneur, donc `CREATE EXTENSION` passe. `pg_trgm` est une extension **de confiance** depuis PostgreSQL 13 : un simple **propriétaire de base** peut l'installer — aucun superuser requis sur un Postgres standard ≥ 13.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Le filtre titre devient littéral, sans changer de sémantique (Priority: P1)

Un client envoie `name=100% fleurs` et reçoit les quiz dont le titre contient littéralement « 100% fleurs » — pas tous les quiz dont le titre contient « 100 » suivi de n'importe quoi. La correspondance reste une sous-chaîne insensible à la casse, exactement comme avant pour un terme sans caractère spécial.

**Why this priority**: c'est le seul **comportement** livré par cette tranche (correctif de dette) ; l'index est invisible pour le client. Sans lui, un terme contenant `%` ou `_` fausse les résultats.

**Independent Test**: créer des quiz titrés « 100% fleurs » et « 100 fleurs » ; appeler `GET /api/v1/quizzes/search?name=100%25%20fleurs` et vérifier que seul « 100% fleurs » revient ; appeler `?name=fleurs` et vérifier que les deux reviennent (sous-chaîne inchangée).

**Acceptance Scenarios**:

1. **Given** un quiz titré « Flore des Alpes », **When** `name=flore` est appelé, **Then** le quiz revient (sémantique sous-chaîne, casse ignorée — inchangée).
2. **Given** un quiz titré « 100% fleurs » et un quiz titré « 100 fleurs », **When** `name=100% fleurs` est appelé, **Then** seul « 100% fleurs » revient ; le `%` est littéral.
3. **Given** un quiz titré « Flegère_des prés », **When** `name=_des` est appelé, **Then** le résultat correspond au texte littéral « _des », pas à « …des » sur un seul caractère quelconque.
4. **Given** un terme contenant une barre oblique inverse (`\`), **When** la recherche aboutit, **Then** elle ne provoque ni erreur SQL ni correspondance élargie (échappement cohérent).
5. **Given** `name` vide ou blanc, **When** la recherche aboutit, **Then** aucun filtrage n'est appliqué (comportement inchangé).
6. **Given** la réponse de `search`, **When** le contrat est inspecté, **Then** les paramètres, la forme de réponse, le tri, la pagination et les permissions sont **strictement inchangés** par rapport à EXP-01.
7. **Given** (correctif post-revue) un quiz titré « Espèces du jardin », **When** `name=espece` ou `name=ESPECES` est appelé, **Then** le quiz revient (insensible aux accents, combinée à la casse) ; « espèce » accentué le trouve aussi.

---

### User Story 2 - Le filtrage par titre est indexé et la migration est propre (Priority: P1)

Un administrateur applique la migration sur une base existante : l'extension `pg_trgm` est installée, l'index GIN trigram du titre est créé, l'opération est **idempotente** et **réversible** (rollback : index, puis extension), et ne change aucune ligne de données.

**Why this priority**: la note utilisateur exige un support indexé ; une migration sale (non idempotente, rollback CASCADE, exécutée au boot) violerait la constitution API.

**Independent Test**: sur une base migrée, `SELECT * FROM pg_extension WHERE extname='pg_trgm'` renvoie une ligne et `pg_indexes` contient l'index trigram du titre ; rejouer la migration → aucun changement ; exécuter le rollback → l'index puis l'extension disparaissent sans `CASCADE` implicite.

**Acceptance Scenarios**:

1. **Given** une base PostgreSQL 17 sans `pg_trgm`, **When** la migration est appliquée, **Then** l'extension est installée **et** l'index GIN trigram sur la colonne de titre existe.
2. **Given** une base déjà migrée, **When** la migration est rejouée, **Then** rien ne change (`CREATE EXTENSION IF NOT EXISTS`, changeSet déjà exécuté).
3. **Given** un rollback demandé, **When** il s'exécute, **Then** l'index est supprimé **avant** l'extension (ordre inverse des changeSets), sans `DROP EXTENSION … CASCADE`.
4. **Given** la migration appliquée sur une base avec des quiz existants, **When** les recherches continuent, **Then** aucune donnée n'a changé (migration additive, aucun `UPDATE`).
5. **Given** la migration, **When** elle est exécutée, **Then** elle passe par la **commande de migration existante** (`mvn -N liquibase:update`), jamais au démarrage de l'application (constitution).
6. **Given** les tests d'intégration existants, **When** ils appliquent le changelog sur Testcontainers, **Then** la création d'extension réussit et la recherche fonctionne (l'utilisateur du conteneur en a le droit).

---

### User Story 3 - Le gain est vérifié, le contrat ne bouge pas (Priority: P2)

Un développeur vérifie sur un jeu réaliste que le filtrage par titre peut utiliser l'index (`EXPLAIN`), et prouve que l'arbre du SDK n'a pas changé d'un octet.

**Why this priority**: un index non utilisé est une dette déguisée ; un contrat touché par accident serait une rupture silencieuse interdite par la constitution.

**Independent Test**: sur une base dev peuplée (seed + volume), capturer `EXPLAIN` de la requête de recherche avec un motif `%terme%` ; vérifier `git status --porcelain` sous `api/sdk/` : aucun changement.

**Acceptance Scenarios**:

1. **Given** la base dev peuplée au-delà du seuil où l'index paie, **When** `EXPLAIN` est capturé pour la requête paramétrée de recherche par titre, **Then** le plan est documenté (utilisation de l'index **ou** parcours séquentiel assumé à petit volume) dans le livrable de validation.
2. **Given** le plan générique d'une requête préparée ne peut pas extraire les trigrammes d'un motif paramétré (limite connue de `pg_trgm` avec les prepared statements), **When** la vérification est faite, **Then** la mitigation documentée est tranchée : acceptation (volume MVP) ou `plan_cache_mode = force_custom_plan` local à cette requête — décision consignée, pas laissée implicite.
3. **Given** la tranche livrée, **When** `git status --porcelain` est consulté sous `api/sdk/`, **Then** il est vide : ni `api-docs.json` ni les sources générées n'ont bougé (aucune régénération nécessaire, le contrat n'a pas changé).
4. **Given** les gates du module, **When** `mvn -pl quiz -am test` puis `mvn test` sont exécutés, **Then** elles sont vertes, y compris les tests existants de recherche (0 régression de sémantique).

---

### Edge Cases

- **`name` vide/blanc** : ignoré, comportement inchangé (aucun filtrage).
- **`name` = `%` seul ou `_` seul** : motif littéral, pas de « match everything » ; renvoie les quiz dont le titre contient réellement ce caractère (ou aucun).
- **Échappement** : `\` est doublé puis `%`/`_` préfixés — l'échappement `LIKE` par défaut de PostgreSQL (barre oblique inverse) s'applique ; aucune clause `ESCAPE` custom à maintenir.
- **Sémantique préservée** : un terme sans caractère spécial donne exactement les mêmes résultats qu'avant la tranche (0 régression attendue, testée).
- **Accents normalisés (correctif post-revue)** : « espece » trouve « espèce » et « pres » trouve « prés » ; la désaccentuation est la même des deux côtés (fonction SQL), donc pas de résultat divergent entre la colonne et le terme ; un terme accentué reste trouvable par sa version sans accent et réciproquement.
- **Petit volume** : sur une petite table, le planner peut légitimement préférer le parcours séquentiel ; ce n'est pas un échec de l'index (documenté dans la vérification `EXPLAIN`).
- **Requêtes préparées** : un plan **générique** (motif paramétré inconnu) ne peut pas extraire les trigrammes → parcours séquentiel possible après bascule en plan générique ; mitigation documentée et tranchée en US3.
- **Privilèges insuffisants en production** : si `CREATE EXTENSION` est refusé sur l'environnement cible, le repli est explicite — échappement conservé, changeSet extension+index marqué non exécuté (ou retiré), parcours séquentiel assumé au volume MVP ; **aucune dégradation fonctionnelle** (la sémantique de recherche reste correcte).
- **Rollback sur base partagée** : l'extension `pg_trgm` peut être utilisée par d'autres index à l'avenir ; le rollback documenté ne supprime l'extension que si l'index de cette tranche est le seul dépendant (à re-vérifier au moment du rollback).
- **Testcontainers** : le changelog quiz est appliqué directement par les tests (`QuizPersistenceAdapterArrowContractTest`) ; l'utilisateur du conteneur est superuser → l'extension se crée dans le test comme en dev.
- **Idempotence CI** : deux applications du changelog ne créent qu'une fois l'extension et l'index (`IF NOT EXISTS` + historique Liquibase).

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: La sémantique du filtre `name` DOIT être une **sous-chaîne insensible à la casse sur le titre du quiz** — **et, après le correctif post-revue, insensible aux accents** (« espece » DOIT trouver « espèce ») ; toujours aucun `tsvector`, aucune correspondance par mots (pas de préfixe seul, pas d'opérateur FTS).
- **FR-002**: Les caractères `%`, `_` et `\` fournis dans `name` DOIVENT être traités comme du **texte littéral** : échappement appliqué au moment de la construction du motif, dans la couche persistance (adapter), sans toucher au contrôleur ni au contrat.
- **FR-003**: Le système DOIT installer l'extension **`pg_trgm`** via un changeSet Liquibase idempotent (`CREATE EXTENSION IF NOT EXISTS pg_trgm`), exécuté par la commande de migration existante (`mvn -N liquibase:update`), jamais au boot ; rollback `DROP EXTENSION IF EXISTS pg_trgm` documenté.
- **FR-004**: Le système DOIT créer un **index GIN trigram** sur la colonne de titre `quiz.name`, dans un changeSet séparé et postérieur à l'extension, avec rollback `DROP INDEX` documenté ; l'**expression d'index DOIT être alignée sur le prédicat réellement émis** — l'alignement est **vérifié** dans la tâche de validation, pas supposé. Vérification faite : Spring Data émet `UPPER("quiz"."name") LIKE UPPER(?)`, l'index porte donc sur `upper(name) gin_trgm_ops` (et non `lower(name)`).
- **FR-005**: Le rollback DOIT retirer l'index **avant** l'extension (ordre inverse des changeSets) afin de ne jamais nécessiter `DROP EXTENSION … CASCADE`.
- **FR-006**: Le contrat public NE DOIT PAS changer : aucun nouveau paramètre, aucune modification d'`sdk/specs/api-docs.json`, aucune régénération/publication SDK (0.2.0 reste la référence) ; l'arbre `api/sdk/` reste **intact**.
- **FR-007**: `PageQuery`/`PagedResult`, les permissions de visibilité, le tri (`CREATED_AT DESC, id ASC`) et la pagination DOIVENT rester inchangés.
- **FR-008**: Les tests DOIVENT couvrir : échappement des jokers (`%`, `_`, `\`) au niveau adapter ; sémantique titre inchangée (cas d'insensibilité à la casse conservé) ; présence de l'extension et de l'index après migration (test d'intégration sur Testcontainers).
- **FR-009**: Une vérification `EXPLAIN` DOIT être documentée sur un jeu réaliste (dev), incluant le cas « plan générique paramétré » et sa mitigation tranchée (acceptation au volume MVP ou `plan_cache_mode = force_custom_plan` local).
- **FR-010**: Si `CREATE EXTENSION` est refusé sur l'environnement cible, le repli DOIT être explicite : échappement conservé, changeSets extension/index non appliqués, parcours séquentiel assumé au volume MVP ; aucune erreur silencieuse, aucune dégradation fonctionnelle.
- **FR-011**: L'échappement DOIT vivre dans l'adapter de persistance (seul endroit où le motif est construit) ; les couches web, workflows et contrat ne changent pas.

**Correctifs post-revue (2026-12-01) — filtre insensible aux accents**

- **FR-012**: Le filtre `name` DOIT être **insensible aux accents** : « espece » DOIT trouver « espèce », « pres » DOIT trouver « prés », combiné à l'insensibilité de casse déjà en place. C'est un **comportement attendu** (décision utilisateur post-revue), plus une limitation.
- **FR-013**: Le système DOIT installer l'extension **`unaccent`** via un changeSet Liquibase idempotent (`CREATE EXTENSION IF NOT EXISTS unaccent`, installée avec `pg_trgm` par le changeSet consolidé **`quiz-3-search-extensions`**), exécuté par la commande de migration existante, jamais au boot ; rollback documenté. `unaccent` est une extension **de confiance** ; si elle est refusée, le schéma DOIT tout de même fournir `plantaludum_unaccent` (fonction identité, repli documenté dans `docs/liquibase-notes.md`) car le prédicat l'appelle — jamais bloquer un déploiement sans ce choix explicite.
- **FR-014**: Parce que `unaccent` est **STABLE** (pas IMMUTABLE) et donc non indexable tel quel, le système DOIT créer une **fonction wrapper IMMUTABLE** (ex. `plantaludum_unaccent(text)`) appelant le dictionnaire **qualifié** avec un **`search_path` épinglé** (changeSet consolidé **`quiz-4-quiz-name-unaccent-function`**, rollback `DROP FUNCTION` documenté) ; le dictionnaire ne DOIT plus être modifié sans revoir l'index (documenté).
- **FR-015**: Le prédicat et l'index trigram DOIVENT porter sur la **même expression** : le filtre `name` passe en **pré-requête SQL brute** `WHERE plantaludum_unaccent(upper(name)) LIKE '%' || plantaludum_unaccent(upper(:pattern)) || '%'` (motif de pré-requête déjà établi par `taxonId` dans le même adapter ; le terme est désaccentué **du même côté que la colonne**, dans le SQL) ; l'index trigram est **réaligné** sur `plantaludum_unaccent(upper(name)) gin_trgm_ops` (changeSet consolidé **`quiz-5-quiz-name-trgm-index`**, rollback `DROP INDEX` documenté). L'échappement des jokers est **conservé** (motif construit par `escapeLike` avant liaison).
- **FR-016**: L'absence de correspondance du filtre `name` DOIT court-circuiter (page vide sans toucher la requête principale, comme `taxonId`) ; `totalElements` reste exact (le comptage principal reçoit `id IN (correspondances)` avec l'authz inchangée) ; un très grand ensemble de correspondances reste le compromis documenté du motif pré-requête (reliquat du commentaire « swap pour EXISTS si l'ensemble grandit » déjà présent dans l'adapter).
- **FR-017**: Les tests DOIVENT couvrir : « espece » → « espèce » ; « pres » → « prés » ; casse + accents combinés ; jokers littéraux **conservés avec les accents** ( `%`, `_`, `\` dans un terme accentué) ; absence de correspondance → page vide ; présence après migration de l'extension `unaccent`, de la fonction wrapper et de l'index réaligné (Testcontainers) ; le test de migration existant est mis à jour vers la nouvelle expression d'index (flow-back, assertions de jokers inchangées).
- **FR-018**: Une vérification `EXPLAIN` DOIT être **refaite sur la nouvelle expression** (jeu de mesure 200 000 lignes, comme la première passe) et la décision « plans génériques » reconsignée ; le contrat HTTP reste inchangé (`sdk/` byte-identique, aucune régénération).

### Key Entities

- **Terme de filtrage (`name`)** : chaîne optionnelle du contrat existant ; interprétée comme sous-chaîne insensible à la casse **et aux accents** sur `quiz.name`, avec jokers littéraux.
- **Extension `pg_trgm`** : module PostgreSQL de confiance (≥ 13) fournissant les opclasses `gin_trgm_ops`/`gist_trgm_ops` qui accélèrent `LIKE`/`ILIKE` sur motifs `%terme%`.
- **Extension `unaccent`** : module PostgreSQL de confiance fournissant la désaccentuation ; **STABLE**, donc enveloppée dans une fonction IMMUTABLE pour être indexable.
- **Fonction wrapper `plantaludum_unaccent(text)`** : wrapper IMMUTABLE, `search_path` épinglé, dictionnaire qualifié ; la seule expression utilisée par le prédicat **et** par l'index (une seule définition de « désaccentué »).
- **Index GIN trigram** : index sur `plantaludum_unaccent(upper(name))` (changeSet `quiz-5-quiz-name-trgm-index`) servant le filtrage par titre.
- **Enveloppe de page** : `QuizSearchPageDtoOut`, inchangée.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: 100 % des termes de test contenant `%`, `_` ou `\` retournent des correspondances **littérales** (plus aucun « match everything »).
- **SC-002**: 0 régression de sémantique : tous les tests existants de recherche (`QuizSearchControllerTest`, `SearchQuizzesUseCaseTest`, `QuizPersistenceAdapterArrowContractTest`) restent verts sans modification de leurs assertions d'origine.
- **SC-003**: Sur toute base migrée (dev ou Testcontainers), `pg_extension` contient `pg_trgm` et `pg_indexes` contient l'index trigram du titre.
- **SC-004**: `git status --porcelain` sous `api/sdk/` est vide après la tranche : contrat inchangé, aucune régénération nécessaire.
- **SC-005**: `mvn -pl quiz -am test` et `mvn test` sont verts.
- **SC-006**: Le livrable de validation documente le plan `EXPLAIN` réel (index utilisé ou parcours séquentiel assumé à petit volume) et la décision sur les plans génériques.
- **SC-007**: 100 % des termes de test sans accent trouvent les titres accentués correspondants (« espece » → « espèce », « pres » → « prés »), y compris combinés à la casse ; les tests de jokers restent verts (littéral préservé avec la désaccentuation).
- **SC-008**: Sur toute base migrée (dev ou Testcontainers) : `pg_extension` contient `unaccent`, la fonction wrapper existe, et `pg_indexes` contient l'index trigram sur `plantaludum_unaccent(upper(name))`.

## Assumptions

- **Dev/CI** : l'utilisateur `plantaludum` du conteneur dev et des conteneurs Testcontainers est superuser → `CREATE EXTENSION` réussit ; `pg_trgm` est de toute façon une extension de confiance (propriétaire de base suffit sur PostgreSQL ≥ 13 ; la stack est sur 17).
- **Production** : hébergement non vérifié depuis ce dépôt ; `pg_trgm` est largement supporté (Heroku Postgres, RDS, Cloud SQL). Si l'environnement refuse l'installation, le repli FR-010 s'applique — la tranche ne doit **jamais bloquer un déploiement** pour un index.
- **Pas de `tsvector`** : la note utilisateur mentionne « Postgres FTS » ; l'interprétation retenue (avec Q1=B) est `pg_trgm` seul, parce qu'une bascule `tsvector` changerait la sémantique de correspondance (mots, stemming) et donc le contrat de comportement du filtre existant. Le choix est explicité pour relecture.
- **Expression d'index** : le prédicat réellement rendu par Spring Data JDBC avec `ignoreCase` a été **tracé** à l'implémentation : `UPPER("quiz"."name") LIKE UPPER(?)`. L'index est donc créé sur `upper(name)`, pas `lower(name)` — la supposition initiale du plan (`LOWER`) était fausse et l'exigence FR-004 (« vérifié, pas supposé ») a évité un index jamais candidat.
- **Plans génériques** : un motif `LIKE` paramétré ne permet pas toujours l'extraction des trigrammes au moment de la planification. Mesure faite sur 200 000 lignes : un terme sélectif utilise `Bitmap Index Scan on idx_quiz_name_trgm` **même en plan générique forcé** (`plan_cache_mode = force_generic_plan`), et un terme non sélectif choisit légitimement un `Seq Scan`. **Décision : acceptation au volume MVP**, pas de `force_custom_plan` local (coût d'une transaction explicite pour aucun gain mesuré).
- **Aucune migration de données** : changeSets additifs uniquement ; aucune ligne modifiée ; compatible avec la version déployée.
- **Aucun index taxon/vernaculaire** : Q1=B limite la recherche au titre ; les index sur `taxon.scientific_name_full`/`taxon_vernacular_name.name` attendront EXP-02B.
- **Échappement = changement de comportement assumé** : avant la tranche, `%`/`_` agissaient comme des jokers ; c'était un défaut, pas un contrat. Le correctif est documenté ici (FR-002) pour éviter toute divergence silencieuse spec↔code (flow-back).
- **Accents = changement de comportement ordonné par l'utilisateur** (post-revue) : avant le correctif, « espece » ne trouvait pas « espèce » (limitation documentée, sémantique héritée d'EXP-01) ; après, c'est un **comportement attendu** (FR-012). Flow-back consigné dans les deux specs (mobile + api) et dans le contrat mobile.
- **`unaccent` STABLE → wrapper IMMUTABLE** : le contournement standard est retenu (fonction wrapper avec `search_path` épinglé et dictionnaire qualifié) ; il suppose que le dictionnaire `unaccent` **n'est plus modifié** après la création de l'index (sinon l'index doit être revu) — documenté dans `docs/liquibase-notes.md`.
- **Pré-requête SQL brute pour `name`** : Spring Data JDBC Criteria ne peut pas exprimer un appel de fonction (`plantaludum_unaccent(upper(name)) LIKE …`) ; le filtre suit donc le motif de pré-requête déjà établi par `taxonId` dans le même adapter (compromis `id IN (…)` documenté en commentaire existant). Alternatives rejetées : réécriture native de toute la requête de recherche (refactor large, mélange avec l'authz Criteria) ; colonne persistée désaccentuée (migration de données + duplication de la règle côté application, risque de divergence) ; désaccentuation du terme uniquement côté Kotlin (la colonne resterait accentuée → sémantique incomplète).
- **Le seed éditorial contient déjà des accents** (« Les fleurs des **prés** ») : la vérification manuelle de `unaccent` est possible sans nouvelle fixture ; une fixture de test avec « Espèces du jardin » est tout de même ajoutée pour couvrir `è` + `É` majuscule.
- **ChangeSets consolidés (2026-12-02)** : la branche n'étant pas mergée, les cinq changeSets intermédiaires ont été fusionnés en trois (`quiz-3-search-extensions`, `quiz-4-quiz-name-unaccent-function`, `quiz-5-quiz-name-trgm-index`) après rollback de la base dev ; rollbacks dans l'ordre index → fonction → extensions, jamais de `CASCADE`.

## Clarifications

### Session 2026-12-01 — héritées du mobile, aucune question ouverte côté API

- **Q1=B** : recherche sur le titre seul via `name` existant → aucun changement de contrat ; le draft « `query` + taxon-api + SDK 0.3.0 » du kickoff est retiré.
- **Q3/Q5/Q6** : aucun impact API (debounce, cache, UI sont mobile) ; l'API garantit seulement la sémantique, la pagination et les permissions.
- **Note utilisateur (pg_trgm)** : intégrée comme exigence FR-003/FR-004/FR-009 avec interprétation explicite (`pg_trgm` sans `tsvector`, sémantique inchangée).

### Session 2026-12-01 (post-revue) — correctifs ordonnés par l'utilisateur

- **« Utiliser unaccent dans la recherche »** : le filtre `name` devient insensible aux accents — **comportement attendu** (FR-012), plus une limitation. Implémentation : extension `unaccent` + wrapper IMMUTABLE + réalignement index/prédicat sur `plantaludum_unaccent(upper(name))` + pré-requête SQL brute (FR-013..FR-018) ; contrat HTTP inchangé ; changeSets additifs `quiz-5+`. Décisions de plan contestables : wrapper IMMUTABLE avec `search_path` épinglé (vs désaccentuation applicative, rejetée pour garder une seule définition de « désaccentué ») ; pré-requête `id IN` (vs réécriture native complète, rejetée).

## Out of Scope

- Nouveau paramètre de contrat (`query`), recherche multi-champs (titre + espèces) : **rejetés par Q1=B** (l'ancien draft est obsolète).
- Recherche de taxon / endpoint public d'espèce (EXP-02B) ; index sur les tables `taxon`.
- Filtres et tri contrôlables (EXP-03) ; détail de quiz et contrôle de visibilité de `GET /api/v1/quizzes/{id}` (dette EXP-04) ; favoris (EXP-05).
- Recherche préfixe, autocomplétion, correspondance par mots/FTS (`tsvector`) : tout **autre** changement de sémantique que la désaccentuation ordonnée par l'utilisateur.
- Régénération/publication SDK ; `api-docs.json` reste inchangé.
- Migration exécutée au boot ; migration de données ; seed.

## Traçabilité

- Spec mobile : `mobile/specs/002-rechercher-quiz/spec.md` (Q1=B, Q2–Q6=A ; FR-007/FR-017 mobile).
- Contrat de référence : `mobile/specs/001-parcourir-quiz-disponibles/contracts/api-contract.md` (paramètres `name`, enveloppe, permissions — inchangés).
- Spec API EXP-01 : `api/specs/EXP-01-parcourir-quiz/spec.md` (enveloppe, permissions, SDK 0.2.0).
- Backlog : `~/.claude-mem/deliverables/plantaludum/plan-adoption-speckit.md` §4.2 (EXP-02A).
- Constitution API : `.specify/memory/constitution.md` (Liquibase + rollback, pas d'exécution au boot, contrats régénérés seulement si le contrat change, tests, flow-back).
- Correctifs post-revue : `~/.claude-mem/deliverables/plantaludum/exp02a-fix-plan.md` (état vérifié, plan, risques, décisions).
