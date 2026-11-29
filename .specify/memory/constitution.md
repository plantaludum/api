# Plantaludum API — Constitution Spec Kit

Cette constitution est la source normative du dépôt `api` (backend). Elle est versionnée. Toute feature, plan ou tâche doit s'y conformer.

## Core Principles

### I. Sources versionnées et normatives
Les specs vivent dans le dépôt et sont versionnées : `specs/` (spec, plan, tâches, checklists) et `.specify/memory/constitution.md` sont la source normative vivante du comportement et des contrats. Les documents de `docs/archive/pre-speckit/` et les artefacts BMad/Superpowers sont non normatifs. En cas de contradiction, la priorité est : constitution → spec de la feature → plan → tâches → code. Un code qui diverge doit être réconcilié (flow-back), jamais une spec ignorée silencieusement.

### II. Chaîne Spec Kit obligatoire
Toute feature produit suit, dans l'ordre : `/speckit.specify` → `/speckit.clarify` → `/speckit.plan` → `/speckit.checklist` → `/speckit.tasks` → `/speckit.analyze` → `/speckit.implement`. Aucune implémentation ni activation « En cours » tant que `/speckit.analyze` ne passe pas sans divergence critique ou élevée.

### III. `analyze` = cohérence des artefacts, pas conformité du code
`/speckit.analyze` vérifie la cohérence entre constitution, spec, plan et tâches. Il ne prouve PAS que le code est conforme à la spec. La conformité du code est démontrée par trois moyens obligatoires et complémentaires : les tests (unitaires/intégration selon le dépôt), la revue du diff, et le flow-back. Aucun de ces trois moyens n'est remplaçable par `analyze` seul.

### IV. Flow-back obligatoire
Après implémentation, réconcilier specs et code : toute découverte qui modifie un comportement ou un contrat est réinjectée dans la spec/le plan/les tâches de la feature avant clôture, puis `/speckit.analyze` est relancé. Aucune dérive silencieuse entre la spec et le code. Une feature n'est « terminée » qu'après tests du périmètre touché, revue du diff, flow-back et `analyze` final.

### V. Mémoire et pilotage
claude-mem (projet `plantaludum`) enregistre les décisions, découvertes, blocages et passations. Notion ne porte que l'état, les liens et le sprint — jamais une copie des specs ni des critères d'acceptation. Chaque feature porte un identifiant produit stable (`EXP-01`, `JOU-02`, …) réutilisé dans les deux dépôts, Notion et claude-mem. Aucun secret, token ni configuration locale dans `specs/`, `.specify/`, Notion ou claude-mem.

### VI. Périmètre MVP validé
Le MVP validé comprend : un cache local de consultation seul (lecture best-effort, sans promesse de fonctionnement hors ligne complet), un profil privé, et une création de quiz privée par défaut. Sont HORS MVP et ne doivent pas être introduits implicitement : classement, classification d'organe, FSRS/répétition espacée, niveau global, gamification serveur, relations Amis, partage de résultat. Chacun de ces sujets requiert une nouvelle décision produit et une nouvelle spec post-MVP.

## Règles spécifiques à l'API

### Stack et modules
- Backend Kotlin / Spring Boot 4 (Maven multi-modules), Java 21, hexagonal + CQRS + DDD + programmation fonctionnelle (Arrow).
- Modules Maven réels : `common`, `server`, `user`/`user-api`, `taxon`/`taxon-api`, `observation`/`observation-api`, `quiz`/`quiz-api`, `feed`/`feed-api`. Aucun module `booking` ni `payment` n'existe ; ces noms sont proscrits sauf création future explicitement spécifiée dans une spec.

### Frontières d'architecture
- Chaque module Maven est une frontière d'architecture : aucune dépendance d'implémentation directe d'un contexte vers un autre. Les échanges inter-contextes passent par les modules `*-api` (contrats publiés) et les adapters `adapter.out.module`, câblés dans `config`.
- Respecter les couches existantes : `domain`, `application.workflows`, `application.port.in`, `application.port.out`, `application.service`, `adapter.in.web`, `adapter.out.persistence`, `adapter.out.module`, `config`. Ne pas introduire de framework ni de style d'architecture concurrent dans une feature produit.
- Conserver et renforcer les règles ArchUnit existantes ; en ajouter quand de nouvelles zones ou règles de modules apparaissent.

### Persistance, migration et seeders
- Schéma géré par Liquibase, données par les seeders. Toute migration de schéma documente son rollback et sa compatibilité avec la version déployée.
- Les seeders sont CLI-only, orchestrés depuis `server`, exécutés via `./seed` ; pas d'exécution automatique au boot.

### Contrats OpenAPI et SDK
- Le contrat public est décrit dans la spec et vérifié via l'OpenAPI. `sdk/specs/api-docs.json` et le code généré du SDK (`api/sdk`) sont régénérés ensemble quand le contrat change.
- Le SDK publié précède la validation mobile : un contrat modifié est publié avant que le mobile ne le consomme en validation finale. Une rupture de contrat exige une décision de versionnement, pas une régénération silencieuse.
- La pagination, le tri par défaut, les permissions et les erreurs d'un endpoint modifié sont des éléments de contrat à préciser — en particulier pour l'exploration, où le runtime renvoie déjà une enveloppe `PagedResult` (`items`, `page`, `size`, `totalElements`, `totalPages`) alors que l'OpenAPI n'annonçait que l'élément : l'écart était dans le contrat publié et le SDK, jamais dans le runtime (corrigé par EXP-01).

### Tests
- Tests unitaires, d'intégration et ArchUnit obligatoires (Kotest, AssertK, Testcontainers). Vérification ciblée par contexte : `mvn -pl quiz -am test`, `mvn -pl taxon -am test`, `mvn -pl user -am test`, `mvn -pl feed -am test`, `mvn -pl observation -am test`. Avant merge d'une feature transverse : `mvn test` depuis `api/`.

## Gouvernance

- Une session opencode par dépôt ; les commandes `/speckit.*` s'exécutent avec le dépôt comme cwd, jamais depuis la racine `plantaludum`.
- Cette constitution prime sur les autres pratiques du dépôt. Toute modification est documentée (version, date, raison) et ne crée pas de standard fictif absent du dépôt.
- Les commandes Spec Kit ne remplacent ni les tests ni la revue de diff : elles les complètent.

**Version**: 1.0.1 | **Ratified**: 2026-11-29 | **Last Amended**: 2026-11-29

**Amendements**: 1.0.1 (2026-11-29) — correction factuelle de la règle de pagination : le runtime renvoie déjà `PagedResult`, l'écart était dans l'OpenAPI et le SDK (flow-back EXP-01, `specs/EXP-01-parcourir-quiz/`).
