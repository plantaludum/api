# Synchronisation des profils avec Keycloak — guide de mise en place

> Recherche par auteur (PLANT-50 / PLANT-52). Ce guide se suit **sans lire le code**. Libellés de console
> vérifiés sur **Keycloak 26.0.1** (instance dev de `dev/docker-compose.yaml`, essai du
> 2026-12-07).

## 0. À quoi ça sert

L'API garde une copie locale du **nom d'utilisateur** (`username`) de chaque compte Keycloak, dans
la table `user_profile` du module `user`. Cette copie permet de **chercher un quiz par le nom de son
auteur** et d'afficher ce nom sur les cartes, sans jamais interroger Keycloak pendant une recherche.

Deux mécanismes la tiennent à jour :

| Voie | Quand | Délai | Configuration |
|---|---|---|---|
| **Jeton** (voie 1) | à chaque requête authentifiée, l'API recopie `sub` + `preferred_username` du jeton | **immédiat** pour l'utilisateur qui appelle (dès que son jeton est renouvelé) | **aucune** : actif d'office |
| **Rattrapage** (voie 2) | toutes les 15 s, l'API lit les événements Keycloak puis relit chaque compte concerné ; une réconciliation complète tourne au démarrage puis toutes les 6 h | **15 à 20 s** pour un changement fait par un tiers (admin) ou dans la console de compte | **les étapes 1 à 5 ci-dessous** |

**Sans configuration**, seule la voie jeton fonctionne : la recherche par auteur marche pour tous les
comptes qui ont déjà appelé l'API, mais un renommage fait hors de l'application n'est vu qu'au
prochain appel de l'intéressé.

**Prérequis**

- un accès administrateur au royaume `plantaludum` (dev : <http://localhost:8095/admin/>, royaume
  `plantaludum`) ;
- la migration de la tranche passée (`mvn -N liquibase:update`, changesets `user-profile-1..4`) ;
- **API déployée avant la migration, dans la même fenêtre** (voir `docs/liquibase-notes.md`).

> **Réglages du royaume.** Le royaume `plantaludum` versionné dans `dev/keycloak/plantaludum-realm.json`
> contient déjà tout ce que décrivent les étapes 1 à 4 : événements enregistrés, client
> `plantaludum-sync`, compte de service et ses deux rôles de lecture, et *Edit username* activé. Un
> Keycloak vide démarré avec `dev/docker-compose.yaml` le charge : il ne reste alors que l'étape 5
> (le secret). Les étapes 1 à 4 servent pour un royaume créé à la main ou plus ancien. Le guide
> [keycloak-realm.md](keycloak-realm.md) décrit chaque réglage du royaume et la mise en production.

> **Renommer un compte doit être autorisé.** *Realm settings → Login → Edit username* est
> **activé** dans le royaume versionné. S'il est désactivé, un renommage est refusé par Keycloak
> (`error-user-attribute-read-only`) et seules les créations / suppressions de comptes se
> synchronisent.

## 1. Activer les événements

Console d'administration, royaume `plantaludum` :

1. *Realm settings* → onglet *Events*.
2. Sous-onglet *User events settings* : activer *Save events*. Dans la liste *Event saved type*,
   vérifier que **`UPDATE_PROFILE`** et **`DELETE_ACCOUNT`** sont présents (sinon *Add saved types*
   et les ajouter). Cliquer *Save*.
3. Sous-onglet *Admin events settings* : activer *Save events* (*Include representation* n'est **pas**
   nécessaire : l'API relit l'état du compte, elle n'utilise pas le contenu de l'événement). Cliquer
   *Save*.

Laissez une *Expiration* d'au moins une journée : le rattrapage relit les événements de la veille et
du jour.

## 2. Créer le client de synchronisation

1. *Clients* → *Create client*.
2. *Client type* : **OpenID Connect** ; *Client ID* : **`plantaludum-sync`**. *Next*.
3. *Capability config* : *Client authentication* **On** (client confidentiel). Dans *Authentication
   flow*, **décocher** *Standard flow* et *Direct access grants*. *Next*, puis *Save*.

## 3. Activer le compte de service

Toujours dans *Capability config* (onglet *Settings* du client) : cocher **Service accounts roles**,
puis *Save*. Un onglet *Service accounts roles* apparaît sur le client.

## 4. Donner les rôles (lecture seule)

1. Onglet *Service accounts roles* → *Assign role*.
2. Choisir *Filter by clients*, chercher `realm-management`.
3. Cocher **`view-users`** et **`view-events`**, puis *Assign*.

N'attribuez **aucun** rôle d'écriture (`manage-users`, `manage-events`, `realm-admin`…) : l'API ne
modifie jamais Keycloak.

## 5. Fournir le secret à l'API

1. Onglet *Credentials* du client `plantaludum-sync` : copier le *Client Secret*.
2. **En local**, le mettre dans le fichier `api/.env`, jamais dans un fichier committé :
   ```bash
   cd api
   cp .env.example .env        # une seule fois ; .env est ignoré par git
   # puis éditer .env :
   #   KEYCLOAK_SYNC_CLIENT_SECRET=<le secret copié>
   #   KEYCLOAK_BASE_URL=http://localhost:8095   (URL de Keycloak vue depuis l'API)
   #   SERVER_PORT=8081
   ```
   Le serveur lit `api/.env` au démarrage (`spring.config.import: optional:file:.env[.properties]`)
   quand il est lancé depuis `api/` : `mvn -pl server spring-boot:run`, `java -jar
   server/target/server-*.jar`, `./seed`. Aucune variable à exporter. Une vraie variable
   d'environnement reste prioritaire sur le fichier ; sans fichier, le serveur démarre quand même.
3. **En production** : écrire `KEYCLOAK_SYNC_CLIENT_SECRET` dans `/etc/plantaludum/api.env` sur la
   machine, puis lancer `deploy/stack.sh up -d`. `KEYCLOAK_BASE_URL` est déjà fixé par
   `deploy/compose.yaml` (`http://keycloak:8080`). Voir
   [First deployment](deployment/first-deployment.md#7-realm-settings) et
   [Configuration](deployment/configuration.md#apienv).
4. Redémarrer l'API.

Les autres réglages ont des valeurs par défaut (`server/src/main/resources/application.yml`, préfixe
`plantaludum.user.profile-sync`) : `events-poll-interval: PT15S`, `events-overlap: PT2M`,
`full-scan-interval: PT6H`, `enabled: true` (mettre `false` coupe le rattrapage).

## 6. Vérifier que la synchronisation tourne

**Droits du client** (remplacer `<secret>`) :

```bash
TOKEN=$(curl -s -X POST http://localhost:8095/realms/plantaludum/protocol/openid-connect/token \
  -d grant_type=client_credentials -d client_id=plantaludum-sync --data-urlencode "client_secret=<secret>" \
  | python3 -c 'import sys,json; print(json.load(sys.stdin)["access_token"])')
for p in 'admin-events?max=1' 'events?max=1' 'users?max=1'; do
  curl -s -o /dev/null -w "$p -> %{http_code}\n" -H "Authorization: Bearer $TOKEN" \
    "http://localhost:8095/admin/realms/plantaludum/$p"
done   # attendu : 200 pour les trois
```

**Logs de l'API au démarrage**

- attendu : `profile sync: Keycloak catch-up active (realm 'plantaludum' …, poll every PT15S, full scan every PT6H)` ;
- puis, quelques secondes après : `profile sync: full reconciliation done (seen N, written W, deleted D)` ;
- ensuite, à chaque sondage qui a changé quelque chose : `profile sync: catch-up applied …` ;
- **aucun** `WARN profile sync: …` répété.

**Santé** : `GET /actuator/health` ⇒ `UP` prouve que l'API tourne, **pas** que la synchronisation
tourne. L'état de la synchronisation se lit en base :

```sql
SELECT events_cursor, last_full_scan_at FROM user_profile_sync_state;
```

`events_cursor` avance **toutes les 15 s environ, même sans événement** (témoin de vie) ;
`last_full_scan_at` date de la dernière réconciliation complète.

**Test de bout en bout**

1. Console d'administration : renommer un compte de test (*Users* → le compte → *Username* → *Save*).
2. Dans les 15 à 20 s : `SELECT username, source FROM user_profile WHERE id = '<id du compte>';`
   ⇒ nouveau nom, `source = KEYCLOAK`.
3. Console de compte (<http://localhost:8095/realms/plantaludum/account>), connecté avec ce compte :
   changer le nom d'utilisateur ⇒ même résultat dans le même délai.
4. Requête API avec un **jeton renouvelé** de ce compte ⇒ la ligne est à jour immédiatement
   (`source = JWT` si c'est cette requête qui l'a écrite).

## 7. Dépannage

| Symptôme | Cause probable | Correction |
|---|---|---|
| `WARN profile sync: Keycloak catch-up inactive — no secret …` au démarrage | `KEYCLOAK_SYNC_CLIENT_SECRET` absent ou vide dans `api/.env` (ou serveur lancé depuis un autre répertoire que `api/`) | étape 5, puis redémarrer depuis `api/` |
| `… token endpoint answered HTTP 401 (check client id/secret)` | secret faux, client inexistant, ou *Client authentication* désactivé | étapes 2 et 5 |
| `… admin API /admin/realms/plantaludum/… answered HTTP 403` | rôle `view-users` ou `view-events` manquant | étape 4 |
| `… unreachable` | `KEYCLOAK_BASE_URL` faux ou Keycloak arrêté | vérifier l'URL depuis la machine de l'API |
| curseur qui avance mais renommages jamais vus | événements non enregistrés, ou types `UPDATE_PROFILE`/`DELETE_ACCOUNT` absents | étape 1 |
| renommage refusé dans la console (`read-only`) | *Edit username* désactivé | *Realm settings → Login → Edit username* |
| `events_cursor` figé | rattrapage en échec à chaque passage | lire les `WARN profile sync` ; l'API continue de servir les recherches |
| `relation "user_profile" does not exist` dans les WARN | API déployée, migration pas encore passée | `mvn -N liquibase:update` |

## 8. Limites assumées

- **Pas de push** : Keycloak ne prévient pas l'API. Un changement fait par un tiers (admin) ou dans
  la console de compte est visible **15 à 20 s** plus tard (intervalle de sondage + traitement).
  Réductible plus tard par un SPI `EventListener` Keycloak (non retenu pour la v1).
- **Côté appelant**, la voie jeton est immédiate, mais seulement avec un **jeton renouvelé** : les
  informations d'un jeton sont figées à son émission (durée de vie Keycloak, quelques minutes). Un
  jeton plus ancien qu'une valeur déjà connue n'écrase jamais cette valeur.
- **Sans compte de service** (étapes 1 à 5 non faites) : démarrage normal, un `WARN` au démarrage,
  voie jeton seule ; la recherche par auteur reste fonctionnelle sur les noms déjà connus, seule la
  fraîcheur est dégradée.
- **Suppression de compte** : la ligne est supprimée au rattrapage suivant ; les quiz de l'auteur
  perdent leur nom (pas d'erreur). Un jeton encore valide d'un compte supprimé peut réécrire la ligne
  jusqu'à son expiration ; la réconciliation complète suivante la retire.
- **Parité complète** (tous les comptes Keycloak présents dans la copie) : garantie après la première
  réconciliation complète (démarrage), pas avant. Une réconciliation ne supprime rien si la lecture
  de Keycloak a échoué en cours de route, ni si elle devait supprimer plus de la moitié des lignes
  (garde contre une réponse tronquée).
- **Horloges** : l'API et Keycloak doivent être à l'heure (NTP).
- **Seul le `username` est copié** (ni e-mail, ni prénom, ni nom).
- Les comptes de démonstration du seeder dev (`source = SEED`) ne sont jamais supprimés par la
  synchronisation.
