# Feature Specification: EXP-02A — Tranche API « Support d'optimisation du filtrage par titre (pg_trgm) »

**Feature Branch**: `feat/exp-02a-rechercher-quiz` (existante, push **sans merge**)

**Produit (ID stable)**: `EXP-02A` (partagé avec `mobile`, Notion et claude-mem)

**Created**: 2026-12-01

**Status**: **Implémentée** sur `feat/exp-02a-rechercher-quiz` (2026-12-01 : échappement + `pg_trgm` ; 2026-12-02 : `unaccent` + consolidation `quiz-3..5`, `mvn clean test` 305/305, dev réconciliée) ; **remplacement de la recherche par le FTS natif PostgreSQL en plan d'exécution (décision user 2026-12-02, T140+)**. Toujours **sans changement de contrat** ; elle remplace le draft conditionnel du kickoff (« paramètre `query` + taxon-api + SDK 0.3.0 »), devenu **obsolète** avec Q1=B.

**Input**: User description: « EXP-02A — Rechercher un quiz, tranche API. Q1=B : la recherche porte sur le titre du quiz seul, via le filtre `name` existant ; aucun changement de contrat. Note utilisateur (directive technique) : "Utiliser Postgres FTS pour mettre en place la recherche. Utilise pg_trgm. Utilise un index optimisé." — interprétation retenue : optimiser le support serveur du filtrage `name` avec l'extension Postgres `pg_trgm` et un index GIN trigram sur la colonne de titre, **sémantique inchangée** (sous-chaîne insensible à la casse, pas de bascule `tsvector` qui changerait la correspondance), et corriger l'échappement des jokers `%`/`_` (dette confirmée par le kickoff). »

**Contexte**: EXP-02A est une feature **transverse** `api` + `mobile`, mais **sans changement de contrat**. Le mobile (`mobile/specs/002-rechercher-quiz/`) consomme le paramètre `name` déjà exposé par le SDK 0.2.0. Cette tranche `api` rend le filtrage par titre **correct** (jokers littéraux) et **indexé** (`pg_trgm`), sans toucher à l'OpenAPI ni au SDK. Elle est **indépendante du mobile** : aucune des deux tranches ne bloque l'autre.

**Correctifs post-revue utilisateur (2026-12-01, implémentés — T100..T110)** : l'utilisateur a revu l'implémentation et demandé « Utiliser unaccent dans la recherche » : le filtre `name` devient **insensible aux accents** (« espece » DOIT trouver « espèce »). Décisions de plan (contestables à la relecture) : extension **`unaccent`** (de confiance, même politique de repli prod que `pg_trgm` — jamais bloquer un déploiement) ; `unaccent` étant **STABLE** (pas IMMUTABLE), il n'est pas indexable tel quel → **fonction wrapper IMMUTABLE** avec `search_path` épinglé, et **prédicat + index trigram réalignés sur la même expression** `plantaludum_unaccent(upper(name))` ; le prédicat dérivé Spring Data ne pouvant plus exprimer l'appel de fonction, le filtre `name` passe en **pré-requête SQL brute** (motif déjà établi par `taxonId` dans le même adapter) ; le terme utilisateur est désaccentué **du même côté que la colonne** (les deux dans le SQL) ; l'échappement des jokers `%`/`_` est **conservé** ; le contrat HTTP reste **inchangé** (aucune régénération SDK) ; changeSets **additifs**, consolidés en `quiz-3..5` le 2026-12-02 (branche non mergée, base dev réconciliée par rollback puis update), rollbacks dans l'ordre **index → fonction → extension**, jamais `CASCADE`.

**Remplacement par le FTS natif PostgreSQL (2026-12-02, à implémenter — T140+ ; décision user, REVENu de l'approche LIKE/trigram)** : « Utilise le FTS natif de PostgreSQL pour effectuer la recherche, on aura de meilleurs résultats, même si c'est que sur le champ titre, la recherche sera plus précise. Actuellement, si je recherche "pres fleur" le quiz "Les fleurs des prés" ne ressort pas. Ne pas choisir de langue (ex : 'french', 'english') dans la création des vecteurs. » Décisions user fixées : **correspondance = ET** (tous les mots requis, n'importe où dans le titre) avec **préfixe par mot** (« fleur:* » trouve « fleurs », « de:* » trouve « des ») ; **ordre = pertinence `ts_rank` décroissant, `created_at` décroissant en départage** ; **tolérance aux fautes = NON** (`pg_trgm` et l'index trigram quittent le changelog consolidé) ; **`unaccent` conservé** dans la chaîne du vecteur (V12 acquis : « pres » doit toujours trouver « prés »). Configuration **`simple`** (neutre : ni stemming ni mots vides — d'où « de » est indexé et matchable). Critère d'acceptation user : **« pres fleur » DOIT retourner « Les fleurs des prés »**. Contrat HTTP **inchangé** (SDK byte-identique, aucune régénération). Décisions de plan (contestables, voir §Requirements « Remplacement FTS ») : colonne **`tsvector` générée STOCKÉE** + index GIN ; construction de la `tsquery` **en SQL** depuis le terme (tokenisation `[[:alnum:]]+` sur `lower(plantaludum_unaccent(:term))`, `string_agg(token || ':*', ' & ')`, puis `to_tsquery('simple', :q)` — jamais de concaténation brute, tokens purs donc sans métacaractère) ; branche **native** (filtre + authz + tri + pagination) quand `name` est présent, chemin Criteria inchangé sinon ; `escapeLike` **disparaît** du chemin FTS (%/_/ponctuation inert par tokenisation).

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
5. **Given** `name` sans aucun mot utile (vide, blanc, ponctuation seule), **When** la recherche aboutit, **Then** la réponse est une **page vide** (`items` vide, `totalElements = 0`) — comportement FTS documenté (FR-025, supersède « aucun filtrage » de l'ère sous-chaîne).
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

- **`name` vide/blanc/ponctuation seule** : aucun mot après tokenisation → **page vide documentée** (`totalElements = 0`), jamais une erreur SQL et jamais « tout le catalogue » (comportement FTS, FR-025).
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
- **FR-002**: Les caractères `%`, `_` et `\` fournis dans `name` DOIVENT être traités comme du **texte littéral** : échappement appliqué au moment de la construction du motif, dans la couche persistance (adapter), sans toucher au contrôleur ni au contrat. *(Supersédé le 2026-12-02 par FR-025 : plus d'échappement — `%`/`_`/ponctuation deviennent **inert** par tokenisation FTS ; `escapeLike` disparaît.)*
- **FR-003**: Le système DOIT installer l'extension **`pg_trgm`** via un changeSet Liquibase idempotent (`CREATE EXTENSION IF NOT EXISTS pg_trgm`), exécuté par la commande de migration existante (`mvn -N liquibase:update`), jamais au boot ; rollback `DROP EXTENSION IF EXISTS pg_trgm` documenté. *(Supersédé le 2026-12-02 : `pg_trgm` quitte le changelog — FR-029.)*
- **FR-004**: Le système DOIT créer un **index GIN trigram** sur la colonne de titre `quiz.name`, dans un changeSet séparé et postérieur à l'extension, avec rollback `DROP INDEX` documenté ; l'**expression d'index DOIT être alignée sur le prédicat réellement émis** — l'alignement est **vérifié** dans la tâche de validation, pas supposé. Vérification faite : Spring Data émet `UPPER("quiz"."name") LIKE UPPER(?)`, l'index porte donc sur `upper(name) gin_trgm_ops` (et non `lower(name)`). *(Supersédé le 2026-12-02 : l'index trigram quitte le changelog — FR-022/FR-023/FR-029.)*
- **FR-005**: Le rollback DOIT retirer l'index **avant** l'extension (ordre inverse des changeSets) afin de ne jamais nécessiter `DROP EXTENSION … CASCADE`.
- **FR-006**: Le contrat public NE DOIT PAS changer : aucun nouveau paramètre, aucune modification d'`sdk/specs/api-docs.json`, aucune régénération/publication SDK (0.2.0 reste la référence) ; l'arbre `api/sdk/` reste **intact**.
- **FR-007**: `PageQuery`/`PagedResult`, les permissions de visibilité, le tri (`CREATED_AT DESC, id ASC`) et la pagination DOIVENT rester inchangés.
- **FR-008**: Les tests DOIVENT couvrir : échappement des jokers (`%`, `_`, `\`) au niveau adapter ; sémantique titre inchangée (cas d'insensibilité à la casse conservé) ; présence de l'extension et de l'index après migration (test d'intégration sur Testcontainers). *(Supersédée le 2026-12-02 par FR-031.)*
- **FR-009**: Une vérification `EXPLAIN` DOIT être documentée sur un jeu réaliste (dev), incluant le cas « plan générique paramétré » et sa mitigation tranchée (acceptation au volume MVP ou `plan_cache_mode = force_custom_plan` local). *(Supersédée sur la forme le 2026-12-02 : l'EXPLAIN est refait sur le chemin FTS — GIN sur `name_search @@` — FR-031.)*
- **FR-010**: Si `CREATE EXTENSION` est refusé sur l'environnement cible, le repli DOIT être explicite : échappement conservé, changeSets extension/index non appliqués, parcours séquentiel assumé au volume MVP ; aucune erreur silencieuse, aucune dégradation fonctionnelle.
- **FR-011**: L'échappement DOIT vivre dans l'adapter de persistance (seul endroit où le motif est construit) ; les couches web, workflows et contrat ne changent pas.

**Correctifs post-revue (2026-12-01) — filtre insensible aux accents**

- **FR-012**: Le filtre `name` DOIT être **insensible aux accents** : « espece » DOIT trouver « espèce », « pres » DOIT trouver « prés », combiné à l'insensibilité de casse déjà en place. C'est un **comportement attendu** (décision utilisateur post-revue), plus une limitation.
- **FR-013**: Le système DOIT installer l'extension **`unaccent`** via un changeSet Liquibase idempotent (`CREATE EXTENSION IF NOT EXISTS unaccent`, installée avec `pg_trgm` par le changeSet consolidé **`quiz-3-search-extensions`**), exécuté par la commande de migration existante, jamais au boot ; rollback documenté. `unaccent` est une extension **de confiance** ; si elle est refusée, le schéma DOIT tout de même fournir `plantaludum_unaccent` (fonction identité, repli documenté dans `docs/liquibase-notes.md`) car le prédicat l'appelle — jamais bloquer un déploiement sans ce choix explicite.
- **FR-014**: Parce que `unaccent` est **STABLE** (pas IMMUTABLE) et donc non indexable tel quel, le système DOIT créer une **fonction wrapper IMMUTABLE** (ex. `plantaludum_unaccent(text)`) appelant le dictionnaire **qualifié** avec un **`search_path` épinglé** (changeSet consolidé **`quiz-4-quiz-name-unaccent-function`**, rollback `DROP FUNCTION` documenté) ; le dictionnaire ne DOIT plus être modifié sans revoir l'index (documenté).
- **FR-015**: Le prédicat et l'index trigram DOIVENT porter sur la **même expression** : le filtre `name` passe en **pré-requête SQL brute** `WHERE plantaludum_unaccent(upper(name)) LIKE '%' || plantaludum_unaccent(upper(:pattern)) || '%'` (motif de pré-requête déjà établi par `taxonId` dans le même adapter ; le terme est désaccentué **du même côté que la colonne**, dans le SQL) ; l'index trigram est **réaligné** sur `plantaludum_unaccent(upper(name)) gin_trgm_ops` (changeSet consolidé **`quiz-5-quiz-name-trgm-index`**, rollback `DROP INDEX` documenté). L'échappement des jokers est **conservé** (motif construit par `escapeLike` avant liaison). *(Implémentée le 2026-12-02 ; **supersédée le jour même par le remplacement FTS** — FR-019..FR-031 : plus de LIKE ni de trigram ; ce qui reste valable, c'est le principe « terme désaccentué du même côté que la colonne », désormais porté par la colonne générée et la tokenisation SQL.)*
- **FR-016**: L'absence de correspondance du filtre `name` DOIT court-circuiter (page vide sans toucher la requête principale, comme `taxonId`) ; `totalElements` reste exact (le comptage principal reçoit `id IN (correspondances)` avec l'authz inchangée) ; un très grand ensemble de correspondances reste le compromis documenté du motif pré-requête (reliquat du commentaire « swap pour EXISTS si l'ensemble grandit » déjà présent dans l'adapter). *(Supersédée sur la forme par FR-027 : la page vide documentée demeure, mais la pagination se fait désormais en SQL natif — plus de chargement complet des correspondances.)*
- **FR-017**: Les tests DOIVENT couvrir : « espece » → « espèce » ; « pres » → « prés » ; casse + accents combinés ; jokers littéraux **conservés avec les accents** ( `%`, `_`, `\` dans un terme accentué) ; absence de correspondance → page vide ; présence après migration de l'extension `unaccent`, de la fonction wrapper et de l'index réaligné (Testcontainers) ; le test de migration existant est mis à jour vers la nouvelle expression d'index (flow-back, assertions de jokers inchangées). *(Supersédée le 2026-12-02 par FR-031 : mêmes familles de cas, sémantique FTS.)*
- **FR-018**: Une vérification `EXPLAIN` DOIT être **refaite sur la nouvelle expression** (jeu de mesure 200 000 lignes, comme la première passe) et la décision « plans génériques » reconsignée ; le contrat HTTP reste inchangé (`sdk/` byte-identique, aucune régénération). *(Implémentée le 2026-12-02 ; supersédée le même jour par FR-019..FR-031 pour ce qui concerne le prédicat LIKE et l'index trigram — voir bloc « Remplacement FTS » ci-dessous.)*

**Remplacement par le FTS natif (2026-12-02, décision user — T140+)**

> Ce bloc **supersède** pour la recherche par titre : FR-003/FR-004 (extension `pg_trgm` + index trigram — quittent le changelog), FR-008/FR-009 (vérifications de l'ère LIKE), FR-015 (prédicat LIKE pré-requête + index trigram), FR-017/FR-018 (tests/EXPLAIN de l'ère trigram). Les FR-001/FR-002/FR-005/FR-006/FR-007/FR-010/FR-011/FR-012/FR-013/FR-014 restent en vigueur dans la mesure où elles portent sur l'authz, le contrat, les rollbacks et le wrapper `unaccent` — la sémantique de correspondance est réécrite ci-dessous.

- **FR-019** : La recherche par titre (`name`) DOIT être une recherche **par mots** : chaque mot du terme (séquences alphanumériques, après désaccentuation et mise en minuscules) DOIT être présent dans le titre, **n'importe où** (ET logique) ; plus de correspondance « sous-chaîne ». **Critère d'acceptation user : « pres fleur » DOIT retourner « Les fleurs des prés ».**
- **FR-020** : Chaque mot du terme DOIT correspondre en **préfixe** (`token:*`) : « fleur » trouve « fleurs », « de » trouve « des » — y compris les mots très courts, car la configuration **`simple`** n'a **ni stemming ni mots vides** (aucune langue choisie, décision user ; c'est ce qui rend « de » indexé et recherchable).
- **FR-021** : La configuration textuelle DOIT être **`simple`**, passée **explicitement** dans chaque appel (`to_tsvector('simple', …)`, `to_tsquery('simple', …)`) ; l'argument de configuration DOIT être une constante littérale (forme deux arguments **IMMUTABLE**, seule indexable/générable ; la forme un argument dépend de la config par défaut et est STABLE).
- **FR-022** : Le vecteur de titre DOIT être `to_tsvector('simple', plantaludum_unaccent(name))` — `unaccent` **conservé** (V12 acquis : « pres » DOIT toujours trouver « prés »), **pas de `upper()`** (FTS normalise la casse) — et DOIT être matérialisé en **colonne `tsvector` générée STOCKÉE** `quiz.name_search` (décision plan, contestable : toujours synchronisée avec `name`, prédicat simple `name_search @@ tsquery`, `EXPLAIN` lisible ; alternative rejetée : index d'expression, qui exige de répéter l'expression dans chaque requête et dérive plus facilement).
- **FR-023** : Un index **GIN** DOIT exister sur la colonne générée (`idx_quiz_name_search` sur `quiz.name_search`), servant le prédicat `@@` ; rollback documenté (index puis colonne).
- **FR-024** : La `tsquery` DOIT être construite **en SQL depuis le terme brut** : tokenisation `regexp_matches(lower(plantaludum_unaccent(:term)), '[[:alnum:]]+', 'g')`, assemblage `string_agg(token || ':*', ' & ')`, puis `to_tsquery('simple', :q)` avec **paramètre lié**. Les tokens étant des suites purement alphanumériques, **aucun métacaractère tsquery ne peut venir du terme** (sécurité anti-injection par construction, jamais de concaténation brute de texte utilisateur vers la syntaxe tsquery). *Décision plan, contestable* : tokenisation en SQL (le terme est désaccentué **du même côté que la colonne**, une seule définition de « désaccentué » ; alternative rejetée : tokenisation applicative, qui exigerait une désaccentuation en Kotlin et donc une seconde définition).
- **FR-025** : La ponctuation et les jokers `%`/`_` fournis dans `name` DOIVENT être **inertes** : ils sont éliminés par la tokenisation (plus d'échappement `LIKE`). L'ancien `escapeLike` **disparaît du chemin FTS** (consigné : il ne servait que le prédicat `LIKE`, supprimé). Un terme sans aucun mot valide (ex. `%_!` ou espaces) DOIT retourner une **page vide documentée** (`items` vide, `totalElements = 0`).
- **FR-026** : L'ordre des résultats d'une recherche par titre DOIT être **pertinence d'abord** : `ts_rank(name_search, to_tsquery('simple', :q)) DESC`, **départage** `created_at DESC`, clé finale `id ASC` (ordre total → pages stables, aucun doublon ni perte entre pages). Les paramètres `sort`/`direction` de la requête SONT **ignorés quand `name` est présent** (l'ordre de pertinence prime, décision user) et gardent leur comportement actuel pour les recherches sans `name` (chemin Criteria inchangé). *Décision plan, contestable* : `ts_rank` (poids par défaut) ; alternative rejetée `ts_rank_cd` (densité de couverture, sans besoin identifié).
- **FR-027** : Quand `name` est présent, la recherche DOIT s'exécuter en **branche SQL native** (filtre `@@` + authz + filtres annexes + `taxonId` + tri par pertinence + pagination `LIMIT/OFFSET`), puis charger les entités de la page par `id IN (ids de page)` via la machinerie existante, **réordonnées en mémoire** sur l'ordre de la page ; `totalElements` DOIT venir d'un **`SELECT COUNT(*)` natif** sur le même `WHERE` (exact, authz appliquée). *Décision plan, contestable* : deux instructions natives (count + page) plutôt qu'une fenêtre `COUNT(*) OVER()` (bord « page au-delà de la dernière » sans rows évité) ; alternative rejetée : pré-requête ordonnée d'ids + requête Criteria sans pagination puis tri mémoire — chargerait **toutes** les entités correspondantes (le jeu de mesure précédent avait un terme à 40 000 correspondances) ; autre alternative rejetée : tri par pertinence dans le `Sort` Spring Data — le Criteria ne peut pas exprimer `ts_rank`.
- **FR-028** : La branche native DOIT répliquer **exactement** l'authz du chemin Criteria (`GLOBAL OR author = caller OR (FRIEND AND author IN amis)`) et les filtres annexes (`visibility`, `type`, `authorId`, `createdAfter`/`createdBefore`, `taxonId`) ; le risque de dérive est couvert par des tests croisés (authz × name) et l'entité de la page est rechargée **avec l'authz Criteria en défense en profondeur** (coût nul, même adapter).
- **FR-029** : Le changelog consolidé DOIT être reconsolidé : `quiz-3` = extension **`unaccent` seule** (`pg_trgm` quitte le changelog), `quiz-4` = fonction `plantaludum_unaccent` (inchangée), `quiz-5` = **colonne générée + index GIN** (`ALTER TABLE quiz ADD COLUMN name_search tsvector GENERATED ALWAYS AS (to_tsvector('simple', plantaludum_unaccent(name))) STORED;` + `CREATE INDEX idx_quiz_name_search ON quiz USING gin (name_search);`). Rollbacks **sans `CASCADE`** : `quiz-5` (index puis colonne) → `quiz-4` (fonction) → `quiz-3` (extension). Base dev réconciliée par **rollback des changeSets actuels puis update** (autorisation user permanente de reconsolider sur cette branche non mergée).
- **FR-030** : Si l'extension `unaccent` est refusée sur l'environnement cible, le repli DOIT rester la **fonction identité** (`plantaludum_unaccent(value) = value`, IMMUTABLE) : la recherche par mots reste **fonctionnelle et casse-insensible**, seule l'insensibilité aux accents est perdue sur cet environnement ; jamais bloquer un déploiement (repli documenté dans `docs/liquibase-notes.md` — mise à jour planifiée en tâche, non éditée ici). **Le FTS est un noyau PostgreSQL : aucune extension supplémentaire n'est requise** pour la recherche elle-même.
- **FR-031** : Les tests DOIVENT couvrir : le **critère user** (« pres fleur » → « Les fleurs des prés ») ; accents (« pres » → « prés », « espece » → « Espèces ») ; casse ; **ET multi-mots** (un titre ne contenant qu'un des mots n'est PAS retourné) ; **préfixe** (« fleur » → « fleurs », « de » → « des ») ; **aucun mot valide** (`%_!` → page vide, `totalElements = 0`) ; **ordre** (pertinence d'abord, `created_at` départage, `id` final) ; pagination stable sur l'ordre de pertinence ; authz × name (anonyme = GLOBAL uniquement) ; `taxonId` + `name` combinés ; migration (extension `unaccent` **seule** — `pg_trgm` absent, fonction, colonne générée, index GIN, **aucun index trigram**) ; `EXPLAIN` sur le chemin FTS (GIN servi). Les tests de l'ère LIKE (jokers littéraux, index trigram) sont **remplacés** : `%`/`_` deviennent inert par tokenisation (ex. « 100% fleurs » est trouvé par « 100 fleurs » et par « 100% fleurs »).

### Key Entities

- **Terme de filtrage (`name`)** : chaîne optionnelle du contrat existant ; interprétée comme **recherche par mots** (ET, préfixes, casse et accents ignorés, sans stemming — config `simple`) sur `quiz.name`. Plus de correspondance « sous-chaîne » ni de jokers.
- **Extension `unaccent`** : module PostgreSQL de confiance fournissant la désaccentuation ; **STABLE**, donc enveloppée dans une fonction IMMUTABLE pour être utilisable dans la colonne générée.
- **Fonction wrapper `plantaludum_unaccent(text)`** : wrapper IMMUTABLE, `search_path` épinglé, dictionnaire qualifié ; la seule définition de « désaccentué », partagée par la colonne générée **et** par la tokenisation du terme.
- **Colonne générée `quiz.name_search`** : `tsvector GENERATED ALWAYS AS (to_tsvector('simple', plantaludum_unaccent(name))) STORED` — toujours synchronisée avec `name`, matérialisée en données.
- **Index GIN `idx_quiz_name_search`** : sur `quiz.name_search`, sert le prédicat `@@` et le tri par pertinence.
- **`tsquery` de la requête** : `to_tsquery('simple', 'tok1:* & tok2:* & …')` construite en SQL depuis le terme (tokens `[[:alnum:]]+` uniquement — injection impossible par construction).
- **`ts_rank(name_search, query)`** : pertinence (poids par défaut) ; critère d'ordre principal de la recherche par titre, départagé par `created_at DESC` puis `id ASC`.
- **Enveloppe de page** : `QuizSearchPageDtoOut`, inchangée.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: 100 % des termes de test contenant `%`, `_` ou `\` retournent des correspondances **littérales** (plus aucun « match everything »). *(Ère LIKE — supersédé par SC-009 pour le comportement FTS : `%`/`_` inert par tokenisation.)*
- **SC-002**: 0 régression de sémantique : tous les tests existants de recherche (`QuizSearchControllerTest`, `SearchQuizzesUseCaseTest`, `QuizPersistenceAdapterArrowContractTest`) restent verts sans modification de leurs assertions d'origine.
- **SC-003**: Sur toute base migrée (dev ou Testcontainers), `pg_extension` contient `pg_trgm` et `pg_indexes` contient l'index trigram du titre. *(Supersédé par SC-010 : `pg_trgm` quitte le changelog.)*
- **SC-004**: `git status --porcelain` sous `api/sdk/` est vide après la tranche : contrat inchangé, aucune régénération nécessaire.
- **SC-005**: `mvn -pl quiz -am test` et `mvn test` sont verts.
- **SC-006**: Le livrable de validation documente le plan `EXPLAIN` réel (index utilisé ou parcours séquentiel assumé à petit volume) et la décision sur les plans génériques.
- **SC-007**: 100 % des termes de test sans accent trouvent les titres accentués correspondants (« espece » → « espèce », « pres » → « prés »), y compris combinés à la casse ; les tests de jokers restent verts (littéral préservé avec la désaccentuation).
- **SC-008**: Sur toute base migrée (dev ou Testcontainers) : `pg_extension` contient `unaccent`, la fonction wrapper existe, et `pg_indexes` contient l'index trigram sur `plantaludum_unaccent(upper(name))`. *(Supersédé par SC-010.)*
- **SC-009** (FTS, 2026-12-02) : le **critère user** passe dans 100 % des exécutions de test — « pres fleur » retourne « Les fleurs des prés » ; « pres » seul le retourne aussi ; un titre ne contenant qu'un des mots n'est **jamais** retourné.
- **SC-010** (FTS) : sur toute base migrée, `pg_extension` contient **`unaccent` seulement** (plus `pg_trgm`), la fonction wrapper existe, la colonne générée `name_search` existe et `idx_quiz_name_search` (GIN) est présent — aucun index trigram.
- **SC-011** (FTS) : l'ordre des résultats est **pertinence décroissante** (`ts_rank`), départagé par `created_at` décroissant puis `id` ; les pages sont stables (aucun doublon ni perte entre pages) ; `EXPLAIN` documente que le GIN sert le prédicat `@@`.

## Assumptions

- **Dev/CI** : l'utilisateur `plantaludum` du conteneur dev et des conteneurs Testcontainers est superuser → `CREATE EXTENSION` réussit ; `pg_trgm` est de toute façon une extension de confiance (propriétaire de base suffit sur PostgreSQL ≥ 13 ; la stack est sur 17).
- **Production** : hébergement non vérifié depuis ce dépôt ; `pg_trgm` est largement supporté (Heroku Postgres, RDS, Cloud SQL). Si l'environnement refuse l'installation, le repli FR-010 s'applique — la tranche ne doit **jamais bloquer un déploiement** pour un index.
- **Pas de `tsvector`** : la note utilisateur mentionne « Postgres FTS » ; l'interprétation retenue (avec Q1=B) est `pg_trgm` seul, parce qu'une bascule `tsvector` changerait la sémantique de correspondance (mots, stemming) et donc le contrat de comportement du filtre existant. Le choix est explicité pour relecture.
- **Expression d'index** : le prédicat réellement rendu par Spring Data JDBC avec `ignoreCase` a été **tracé** à l'implémentation : `UPPER("quiz"."name") LIKE UPPER(?)`. L'index est donc créé sur `upper(name)`, pas `lower(name)` — la supposition initiale du plan (`LOWER`) était fausse et l'exigence FR-004 (« vérifié, pas supposé ») a évité un index jamais candidat.
- **Plans génériques** : un motif `LIKE` paramétré ne permet pas toujours l'extraction des trigrammes au moment de la planification. Mesure faite sur 200 000 lignes : un terme sélectif utilise `Bitmap Index Scan on idx_quiz_name_trgm` **même en plan générique forcé** (`plan_cache_mode = force_generic_plan`), et un terme non sélectif choisit légitimement un `Seq Scan`. **Décision : acceptation au volume MVP**, pas de `force_custom_plan` local (coût d'une transaction explicite pour aucun gain mesuré).
- **Aucune migration de données** : changeSets additifs uniquement ; aucune ligne modifiée ; compatible avec la version déployée.
- **Aucun index taxon/vernaculaire** : Q1=B limite la recherche au titre ; les index sur `taxon.scientific_name_full`/`taxon_vernacular_name.name` attendront une tranche non planifiée.
- **Échappement = changement de comportement assumé** : avant la tranche, `%`/`_` agissaient comme des jokers ; c'était un défaut, pas un contrat. Le correctif est documenté ici (FR-002) pour éviter toute divergence silencieuse spec↔code (flow-back).
- **Accents = changement de comportement ordonné par l'utilisateur** (post-revue) : avant le correctif, « espece » ne trouvait pas « espèce » (limitation documentée, sémantique héritée d'EXP-01) ; après, c'est un **comportement attendu** (FR-012). Flow-back consigné dans les deux specs (mobile + api) et dans le contrat mobile.
- **`unaccent` STABLE → wrapper IMMUTABLE** : le contournement standard est retenu (fonction wrapper avec `search_path` épinglé et dictionnaire qualifié) ; il suppose que le dictionnaire `unaccent` **n'est plus modifié** après la création de l'index (sinon l'index doit être revu) — documenté dans `docs/liquibase-notes.md`.
- **Pré-requête SQL brute pour `name`** : Spring Data JDBC Criteria ne peut pas exprimer un appel de fonction (`plantaludum_unaccent(upper(name)) LIKE …`) ; le filtre suit donc le motif de pré-requête déjà établi par `taxonId` dans le même adapter (compromis `id IN (…)` documenté en commentaire existant). Alternatives rejetées : réécriture native de toute la requête de recherche (refactor large, mélange avec l'authz Criteria) ; colonne persistée désaccentuée (migration de données + duplication de la règle côté application, risque de divergence) ; désaccentuation du terme uniquement côté Kotlin (la colonne resterait accentuée → sémantique incomplète).
- **Le seed éditorial contient déjà des accents** (« Les fleurs des **prés** ») : la vérification manuelle de `unaccent` est possible sans nouvelle fixture ; une fixture de test avec « Espèces du jardin » est tout de même ajoutée pour couvrir `è` + `É` majuscule.
- **ChangeSets consolidés (2026-12-02)** : la branche n'étant pas mergée, les cinq changeSets intermédiaires ont été fusionnés en trois (`quiz-3-search-extensions`, `quiz-4-quiz-name-unaccent-function`, `quiz-5-quiz-name-trgm-index`) après rollback de la base dev ; rollbacks dans l'ordre index → fonction → extensions, jamais de `CASCADE`.

**Remplacement FTS (2026-12-02) — décisions de plan, contestables à la relecture**

- **Colonne générée STOCKÉE (vs index d'expression)** : toujours synchronisée avec `name`, prédicat simple (`name_search @@ tsquery`), `EXPLAIN` lisible sans répéter l'expression ; l'index GIN porte sur une vraie colonne. Coût assumé : l'`ALTER TABLE … ADD COLUMN … GENERATED … STORED` **réécrit la table** à la migration (catalogue MVP petit ; reconsolidation autorisée sur branche non mergée). Alternative rejetée : index d'expression `gin (to_tsvector('simple', plantaludum_unaccent(name)))` — aucune réécriture de table, mais l'expression doit être répétée dans chaque requête (dérive potentielle).
- **`simple`, pas de langue** (décision user) : ni stemming ni mots vides → « de » est indexé et « de:* » matche « des » ; c'est ce qui rend le critère « pres fleur » → « Les fleurs des prés » tenable **sans** indexation de mots vides. La config est passée en **constante littérale** (forme deux arguments IMMUTABLE, seule compatible colonne générée/index ; la forme un argument dépend de `default_text_search_config` et est STABLE).
- **Tokenisation en SQL** (vs applicative) : `regexp_matches(lower(plantaludum_unaccent(:term)), '[[:alnum:]]+', 'g')` — le terme est désaccentué **du même côté que la colonne** (une seule définition de « désaccentué », la fonction `plantaludum_unaccent`) ; tokens purement alphanumériques → **aucun métacaractère tsquery ne peut venir du terme** (anti-injection par construction) ; `%`/`_`/ponctuation **inert** (éliminés par la tokenisation, plus d'échappement).
- **Branche native quand `name` est présent** (vs pré-requête d'ids + Criteria) : le tri par pertinence (`ts_rank`) ne peut pas s'exprimer dans un `Sort` Spring Data ; une pré-requête ordonnée d'ids suivie du chargement Criteria **sans pagination** chargerait toutes les entités correspondantes (la maquette de mesure précédente avait un terme à 40 000 correspondances). Deux instructions natives (`COUNT` + page `LIMIT/OFFSET`), entités de la page rechargées via la machinerie existante **avec authz en défense en profondeur**, réordonnées en mémoire. Risque assumé et testé : le `WHERE` natif **duplique l'authz** du chemin Criteria (même fichier, mêmes tests croisés).
- **`ts_rank` (poids par défaut), départage `created_at DESC, id ASC`** (décision user : pertinence d'abord) : ordre total déterministe → pages stables. `sort`/`direction` **ignorés** quand `name` est présent (l'ordre de pertinence prime) ; comportement inchangé pour les recherches sans `name` (feed).
- **Tolérance aux fautes : NON** (décision user) : pas de trigram/Levenshtein ; `pg_trgm` et l'index trigram **quittent le changelog** consolidé. V12 reste acquis par `unaccent` dans la chaîne du vecteur.
- **Repli identité conservé** : si `unaccent` est refusé, `plantaludum_unaccent` devient identité → recherche par mots **fonctionnelle**, casse-insensible ; seuls les accents ne sont plus ignorés sur cet environnement. Le FTS est un **noyau PostgreSQL** : aucune extension supplémentaire pour la recherche.
- **`docs/liquibase-notes.md` à mettre à jour par l'implémentation** (dictionnaire gelé, repli identité, colonne générée, `pg_trgm` retiré des notes) — planifié en tâche ; ce fichier n'est pas sous `specs/` et n'est **pas édité** dans ce plan de révision (lecture seule hors `specs/*.md`).

## Clarifications

### Session 2026-12-01 — héritées du mobile, aucune question ouverte côté API

- **Q1=B** : recherche sur le titre seul via `name` existant → aucun changement de contrat ; le draft « `query` + taxon-api + SDK 0.3.0 » du kickoff est retiré.
- **Q3/Q5/Q6** : aucun impact API (debounce, cache, UI sont mobile) ; l'API garantit seulement la sémantique, la pagination et les permissions.
- **Note utilisateur (pg_trgm)** : intégrée comme exigence FR-003/FR-004/FR-009 avec interprétation explicite (`pg_trgm` sans `tsvector`, sémantique inchangée).

### Session 2026-12-01 (post-revue) — correctifs ordonnés par l'utilisateur

- **« Utiliser unaccent dans la recherche »** : le filtre `name` devient insensible aux accents — **comportement attendu** (FR-012), plus une limitation. Implémentation : extension `unaccent` + wrapper IMMUTABLE + réalignement index/prédicat sur `plantaludum_unaccent(upper(name))` + pré-requête SQL brute (FR-013..FR-018) ; contrat HTTP inchangé ; changeSets additifs `quiz-5+`. Décisions de plan contestables : wrapper IMMUTABLE avec `search_path` épinglé (vs désaccentuation applicative, rejetée pour garder une seule définition de « désaccentué ») ; pré-requête `id IN` (vs réécriture native complète, rejetée *à l'époque*).

### Session 2026-12-02 — REVENu de décision : remplacement par le FTS natif (user)

- **Directive user (termes exacts)** : « Utilise le FTS natif de PostgreSQL pour effectuer la recherche, on aura de meilleurs résultats, même si c'est que sur le champ titre, la recherche sera plus précise. Actuellement, si je recherche "pres fleur" le quiz "Les fleurs des prés" ne ressort pas. Ne pas choisir de langue (ex : 'french', 'english') dans la création des vecteurs. » → configuration **`simple`** (neutre).
- **Décisions user fixées** : correspondance **ET** (tous les mots requis, n'importe où) avec **préfixe par mot** ; ordre **pertinence `ts_rank` décroissante**, `created_at` décroissant en départage ; **tolérance aux fautes NON** (trigram quitte le changelog) ; **`unaccent` conservé** dans la chaîne du vecteur (V12 acquis).
- **Critère d'acceptation user** : « pres fleur » DOIT retourner « Les fleurs des prés ».
- Conséquence : l'interprétation « `pg_trgm` **sans** `tsvector` » du 2026-12-01 est **supersédée** pour la sémantique de recherche ; le contrat HTTP reste inchangé dans tous les cas.

## Out of Scope

- Nouveau paramètre de contrat (`query`), recherche multi-champs (titre + espèces) : **rejetés par Q1=B** (l'ancien draft est obsolète).
- Recherche de taxon / endpoint public d'espèce (non planifiée) ; index/vecteurs sur les tables `taxon`.
- Filtres et tri contrôlables (EXP-02B / 041) ; détail de quiz et contrôle de visibilité de `GET /api/v1/quizzes/{id}` (dette EXP-04 **éteinte** le 2026-12-09 : lecture bornée par `Quiz.isReadableBy`, 404 non révélateur, et endpoint public `GET /api/v1/quizzes/{id}/detail` — voir `specs/EXP-04-detail-quiz/`) ; favoris (EXP-05).
- **Tolérance aux fautes / fuzzy** (trigram, Levenshtein, `pg_trgm`) : rejetée par décision user du 2026-12-02 — `pg_trgm` et l'index trigram quittent le changelog.
- Stemming, mots vides, langue (`french`/`english`) : rejetés par décision user (config `simple`).
- Autocomplétion, surlignage (`ts_headline`), suggestions.
- Régénération/publication SDK ; `api-docs.json` reste inchangé.
- Migration exécutée au boot ; seed. *(NB : la colonne générée `name_search` est bien une **migration de schéma** — table réécrite à l'application, données recalculées par le moteur ; c'est dans le périmètre.)*

## Traçabilité

- Spec mobile : `mobile/specs/002-rechercher-quiz/spec.md` (Q1=B, Q2–Q6=A ; FR-007/FR-017 mobile).
- Contrat de référence : `mobile/specs/001-parcourir-quiz-disponibles/contracts/api-contract.md` (paramètres `name`, enveloppe, permissions — inchangés).
- Spec API EXP-01 : `api/specs/EXP-01-parcourir-quiz/spec.md` (enveloppe, permissions, SDK 0.2.0).
- Backlog : `~/.claude-mem/deliverables/plantaludum/plan-adoption-speckit.md` §4.2 (EXP-02A).
- Constitution API : `.specify/memory/constitution.md` (Liquibase + rollback, pas d'exécution au boot, contrats régénérés seulement si le contrat change, tests, flow-back).
- Correctifs post-revue (round 1) : `~/.claude-mem/deliverables/plantaludum/exp02a-fix-plan.md` ; **remplacement FTS (round 2)** : `~/.claude-mem/deliverables/plantaludum/exp02a-fts-plan.md`.
- Diagnostic V12 (instance 8081 périmée, procédure de relance) : `specs/EXP-02A-rechercher-quiz/diagnostic-v12-unaccent.md`.


## Révision — flow-back EXP-02C (2026-12-07, PLANT-50/PLANT-52)

- La décision Q1=B « titre seul » est **élargie** par une décision produit nouvelle (PLANT-50, Q1=A d'EXP-02C) : `name` est une recherche **titre OU `username` de l'auteur**. Chaque mot doit être présent (préfixe) dans le titre, **ou** chaque mot dans le `username` (ET au sein d'un champ, OU entre champs) ; casse et accents ignorés comme ici. Les quiz officiels n'ont pas de nom d'auteur.
- La note « recherche multi-champs rejetée » ci-dessus visait **titre + espèces** ; elle reste valable pour les espèces.
- Ordre sans `sort` : correspondances titre d'abord (`ts_rank`), puis correspondances auteur seul par `created_at DESC, id ASC`. Sans auteur correspondant, le SQL est identique à celui de cette spec (« pres fleur » inchangé, testé).
- La tokenisation SQL de cette tranche est désormais la **source unique** `common.persistence.FullTextSearch`, partagée avec le miroir des profils (refactor neutre).
- Détail : `specs/EXP-02C-rechercher-quiz-par-auteur/` (spec, plan, tasks).

## Révision — flow-back EXP-05 (2026-12-09, PLANT-18/PLANT-53)

- `GET /api/v1/quizzes/search` accepte un filtre booléen **`liked`** (défaut `false`, identité requise, 401 sinon) : seuls les quiz likés par l'appelant, ANDés au groupe d'autorisation. Avec `liked=true` et sans `sort`, l'ordre est **`LIKED_AT DESC`, y compris avec `name`** : la pertinence FTS ne s'applique pas à la liste des favoris. Sans `liked`, la recherche par mots et sa pertinence sont inchangées.
- Détail : `specs/EXP-05-quiz-favoris/`.
